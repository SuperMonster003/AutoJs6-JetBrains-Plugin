package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.wm.StatusBar
import com.intellij.util.Alarm
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.command.ScriptCommand
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteFiles
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunService
import io.github.supermonster003.autojs6.jetbrains.run.ScriptSources
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.util.concurrent.atomic.AtomicInteger

/**
 * Save to the device after saving (P4.6, D9 (c), T20, T138), off by default (`autoSyncOnSave`). Files written by a
 * document save are collected; [DELAY_MILLIS] after the last one, a file of an AutoJs6 project saves that project
 * (changed files only, P4.3), a script outside projects is saved to the device (`save`), files the project ignores and
 * other files are left out. Only devices that are connected and selected as targets (D15) get them; without any, nothing
 * happens. Local copies of device files are left to their own upload (P5). The status bar tells the outcome; a failure
 * is also notified, once until a sync works again.
 *
 * Seams for tests: [delayMillis], [status].
 */
@Service(Service.Level.PROJECT)
class AutoJs6AutoSync(private val project: Project) : Disposable {

    @Volatile
    var delayMillis: Long = DELAY_MILLIS

    /** Shows a short text in the status bar of the project's frame. */
    @Volatile
    var status: (String) -> Unit = { text -> StatusBar.Info.set(text, project) }

    private val lock = Any()

    private val pending = LinkedHashSet<VirtualFile>()

    private val alarm = Alarm(Alarm.ThreadToUse.POOLED_THREAD, this)

    @Volatile
    private var failureNotified = false

    /** Flushes that found something to send (tests). */
    internal val syncs = AtomicInteger()

    /** Flushes, whether or not they sent anything (tests). */
    internal val flushes = AtomicInteger()

    /** Flushes running now (tests). */
    private val running = AtomicInteger()

    /**
     * No saved file is waiting and no flush is running (tests): a save adds its file before it schedules the flush, and
     * only a running flush takes the files. The status text may still be on its way to the EDT.
     */
    internal fun idle(): Boolean = running.get() == 0 && synchronized(lock) { pending.isEmpty() }

    /** [file] was saved: sent after [delayMillis] without another save. */
    fun saved(file: VirtualFile) {
        if (!AutoJs6Settings.getInstance().state.autoSyncOnSave || project.isDisposed) return
        synchronized(lock) { pending += file }
        alarm.cancelAllRequests()
        alarm.addRequest({ flush() }, delayMillis)
    }

    /** What the saved files need: projects to save, scripts outside projects to save. */
    class Plan(val projects: List<AutoJs6Project>, val scripts: List<VirtualFile>)

    /**
     * Sorts [files] (in a read action). A broken `project.json` leaves its files out: they belong to no project yet.
     * Local copies of device files are left out too: saving one uploads it already (P5).
     */
    fun plan(files: Collection<VirtualFile>): Plan = ApplicationManager.getApplication().runReadAction(Computable {
        val projects = LinkedHashMap<VirtualFile, AutoJs6Project>()
        val scripts = ArrayList<VirtualFile>()
        for (file in files) {
            if (!file.isValid || file.isDirectory || !file.isInLocalFileSystem) continue
            if (RemoteFiles.copyOf(file, create = false) != null) continue
            try {
                val target = AutoJs6Projects.resolve(file)
                if (target.includes(file)) projects.putIfAbsent(target.dir, target)
            } catch (e: InvalidProjectException) {
                if (e.kind != InvalidProjectException.Kind.INVALID_CONFIG && ScriptSources.isRunnableScript(file)) scripts += file
            }
        }
        Plan(projects.values.toList(), scripts)
    })

    private fun flush() {
        running.incrementAndGet()
        try {
            flushFiles()
        } finally {
            running.decrementAndGet()
        }
    }

    private fun flushFiles() {
        flushes.incrementAndGet()
        val files = synchronized(lock) { pending.toList().also { pending.clear() } }
        if (files.isEmpty() || project.isDisposed || !AutoJs6Settings.getInstance().state.autoSyncOnSave) return
        val runService = AutoJs6RunService.getInstance(project)
        val connections = runService.connections()
        if (connections.isEmpty()) return
        val devices = runService.targets(connections).filter { it.isAttached }
        if (devices.isEmpty()) return
        val plan = plan(files)
        if (plan.projects.isEmpty() && plan.scripts.isEmpty()) return
        syncs.incrementAndGet()

        val done = ArrayList<String>()
        val failures = ArrayList<String>()
        val projects = AutoJs6ProjectService.getInstance(project)
        for (target in plan.projects) {
            val outcome = projects.sendNow(ProjectCommand.SAVE_PROJECT, target, devices)
            outcome.error?.let { failures += AutoJs6Bundle.message("run.project.failed", target.name, runService.projectFailure(it)) }
            if (outcome.notSent.isNotEmpty()) failures += notSent(outcome.notSent)
            if (outcome.sent.isNotEmpty()) done += AutoJs6Bundle.message("project.autosync.status.project", target.name, devicesText(outcome.sent))
        }
        if (plan.scripts.isNotEmpty()) {
            val payloads = plan.scripts.map { ScriptSources.payload(project, it) }
            val sent = devices.filter { device -> payloads.all { runService.send(ScriptCommand.SAVE, it, device) } }
            plan.scripts.forEach { runService.rememberSource(it) }
            if (sent.size < devices.size) failures += notSent(devices - sent.toSet())
            if (sent.isNotEmpty()) {
                val what = if (plan.scripts.size == 1) plan.scripts[0].name else AutoJs6Bundle.message("project.autosync.files", plan.scripts.size)
                done += AutoJs6Bundle.message("project.autosync.status.scripts", what, devicesText(sent))
            }
        }
        report(done, failures)
    }

    private fun report(done: List<String>, failures: List<String>) {
        ApplicationManager.getApplication().invokeLater({
            if (failures.isEmpty()) {
                failureNotified = false
                status(done.joinToString("; "))
                return@invokeLater
            }
            val reason = failures.joinToString("; ")
            status(AutoJs6Bundle.message("project.autosync.status.failed", reason))
            if (!failureNotified) {
                failureNotified = true
                ConnectionNotifications.error(project, AutoJs6Bundle.message("project.autosync.failed", reason))
            }
        }, project.disposed)
    }

    private fun notSent(devices: Collection<DeviceConnection>): String =
        AutoJs6Bundle.message("project.autosync.not.sent", devices.joinToString { it.deviceName })

    private fun devicesText(devices: List<DeviceConnection>): String =
        if (devices.size == 1) devices[0].deviceName else AutoJs6Bundle.message("project.notify.devices", devices.size)

    override fun dispose() = Unit

    companion object {
        /** Debounce after the last save (D9 (c), T20). */
        const val DELAY_MILLIS: Long = 500

        @JvmStatic
        fun getInstance(project: Project): AutoJs6AutoSync = project.getService(AutoJs6AutoSync::class.java)
    }
}

/**
 * Passes files written by document saves to [AutoJs6AutoSync] of each open project that has them in its content or open
 * in an editor (P4.6). Writes that are not saves (pulled files, external changes, refreshes) are not passed on.
 */
class AutoSyncSaveListener : BulkFileListener {
    override fun after(events: List<VFileEvent>) {
        if (!AutoJs6Settings.getInstance().state.autoSyncOnSave) return
        for (event in events) {
            if (event !is VFileContentChangeEvent || !event.isFromSave) continue
            val file = event.file
            for (project in ProjectManager.getInstance().openProjects) {
                if (project.isDisposed || project.isDefault) continue
                if (FileEditorManager.getInstance(project).isFileOpen(file) || ProjectFileIndex.getInstance(project).isInContent(file)) {
                    AutoJs6AutoSync.getInstance(project).saved(file)
                }
            }
        }
    }
}
