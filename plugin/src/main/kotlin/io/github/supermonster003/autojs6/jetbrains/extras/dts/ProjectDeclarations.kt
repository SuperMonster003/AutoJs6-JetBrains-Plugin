package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.google.gson.JsonParser
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.RootsChangeRescanningInfo
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ex.ProjectRootManagerEx
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.EmptyRunnable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import io.github.supermonster003.autojs6.jetbrains.extras.ExtrasProjects
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import org.jetbrains.annotations.TestOnly
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * The AutoJs6 declarations of one IDE project (P6.4, D9, D17, T18): whether they are mounted, and from where.
 *
 * Mounted when the "declarations" switch of the AutoJs6 settings is on and the project's mode says so: [Mode.AUTO]
 * (the default) mounts them in projects with an AutoJs6 `project.json` (P4.1 model), [Mode.ON] / [Mode.OFF] are the
 * user's choice for this project. A project with `node_modules/@sm003/autojs6-dts` uses that copy, which the IDE indexes
 * with the project's own packages; otherwise the plugin's copy ([DeclarationsStore]) becomes a library of this project
 * only ([DeclarationsLibraryProvider]).
 */
@Service(Service.Level.PROJECT)
@State(name = "AutoJs6Declarations", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class ProjectDeclarations(private val project: Project) :
    SimplePersistentStateComponent<ProjectDeclarations.DeclarationsState>(DeclarationsState()), Disposable {

    enum class Mode { AUTO, ON, OFF }

    class DeclarationsState : BaseState() {
        var mode by enum(Mode.AUTO)
    }

    /** Where the declarations of this project come from. */
    sealed interface Source {
        /** The settings switch is off, the mode is [Mode.OFF], or [Mode.AUTO] found no AutoJs6 `project.json`. */
        data class NotMounted(val reason: Reason) : Source

        /** `node_modules/@sm003/autojs6-dts` of the project; [version] from its `package.json`. */
        data class ProjectCopy(val dir: VirtualFile, val version: String?) : Source

        /** The plugin's copy. */
        data class PluginCopy(val copy: DeclarationsStore.Copy) : Source

        /** Mounted, but the bundled package is not unpacked yet. */
        data object Pending : Source
    }

    enum class Reason { DISABLED, OFF, NOT_AUTOJS6 }

    var mode: Mode
        get() = state.mode
        set(value) {
            state.mode = value
            recheckAsync()
        }

    private val lastKey = AtomicReference<String?>(null)

    /** Whether the project has an AutoJs6 `project.json` (content roots and their direct subfolders). */
    fun isAutoJs6Project(): Boolean = ExtrasProjects.projectDirs(project).isNotEmpty()

    fun isMounted(): Boolean = source() !is Source.NotMounted

    fun source(): Source {
        if (project.isDisposed) return Source.NotMounted(Reason.OFF)
        if (AutoJs6Settings.instanceOrNull()?.state?.mountDeclarations == false) return Source.NotMounted(Reason.DISABLED)
        when (mode) {
            Mode.OFF -> return Source.NotMounted(Reason.OFF)
            Mode.AUTO -> if (!isAutoJs6Project()) return Source.NotMounted(Reason.NOT_AUTOJS6)
            Mode.ON -> Unit
        }
        projectCopy()?.let { return it }
        val copy = DeclarationsStore.getInstance().current() ?: return Source.Pending
        return Source.PluginCopy(copy)
    }

    /** The plugin's copy as a library root of this project, when it is mounted and already known to the VFS. */
    fun libraryRoot(): Pair<VirtualFile, DeclarationsStore.Copy>? {
        val copy = (source() as? Source.PluginCopy)?.copy ?: return null
        val root = LocalFileSystem.getInstance().findFileByNioFile(copy.root)?.takeIf { it.isValid && it.isDirectory } ?: return null
        return root to copy
    }

    /** `node_modules/@sm003/autojs6-dts` next to a content root, the project folder or an AutoJs6 project folder. */
    private fun projectCopy(): Source.ProjectCopy? {
        val folders = LinkedHashSet<VirtualFile>()
        folders += ProjectRootManager.getInstance(project).contentRoots
        project.guessProjectDir()?.let { folders += it }
        folders += ExtrasProjects.projectDirs(project)
        for (folder in folders) {
            val dir = folder.findFileByRelativePath(DeclarationsPackage.NODE_MODULES_PATH)?.takeIf { it.isDirectory } ?: continue
            return Source.ProjectCopy(dir, packageVersion(dir))
        }
        return null
    }

    private fun packageVersion(dir: VirtualFile): String? = try {
        val json = dir.findChild("package.json")?.let { String(it.contentsToByteArray(), Charsets.UTF_8) } ?: return null
        JsonParser.parseString(json).asJsonObject.get("version")?.asString
    } catch (e: Exception) {
        null
    }

    /**
     * Unpacks the bundled package when this project needs it, then updates the project roots if what is mounted
     * changed. Blocks; call it off the EDT.
     */
    fun prepare() {
        if (project.isDisposed) return
        if (ApplicationManager.getApplication().runReadAction(Computable<Source> { source() }) is Source.Pending) {
            try {
                DeclarationsStore.getInstance().ensureBundled()
            } catch (e: Exception) {
                LOG.warn("Cannot unpack the bundled declarations", e)
            }
        }
        recheck()
    }

    /** Updates the project roots when what is mounted changed since the last check. Blocks; call it off the EDT. */
    fun recheck() {
        if (project.isDisposed) return
        val source = ApplicationManager.getApplication().runReadAction(Computable<Source> { if (project.isDisposed) Source.NotMounted(Reason.OFF) else source() })
        if (source is Source.PluginCopy) {
            // A copy unpacked or downloaded in this session is not in the VFS yet.
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source.copy.root)
        }
        val key = when (source) {
            is Source.PluginCopy -> "plugin:${source.copy.dir}"
            is Source.ProjectCopy -> "project:${source.dir.path}"
            is Source.NotMounted, Source.Pending -> "none"
        }
        val previous = lastKey.getAndSet(key)
        if (previous != key && (previous != null || key.startsWith("plugin:"))) refreshRoots()
    }

    @Volatile
    private var lastCheck: Future<*>? = null

    fun recheckAsync() {
        lastCheck = ApplicationManager.getApplication().executeOnPooledThread { prepare() }
    }

    /** Waits for the check started last by [recheckAsync]. */
    @TestOnly
    fun waitForChecks() {
        lastCheck?.get(2, TimeUnit.MINUTES)
    }

    /** Asks the IDE to read [DeclarationsLibraryProvider] again; it rescans only what changed. */
    private fun refreshRoots() {
        val application = ApplicationManager.getApplication()
        application.invokeLater({
            WriteAction.run<RuntimeException> {
                ProjectRootManagerEx.getInstanceEx(project).makeRootsChange(EmptyRunnable.getInstance(), RootsChangeRescanningInfo.RESCAN_DEPENDENCIES_IF_NEEDED)
            }
        }, project.disposed)
    }

    /**
     * Checks again when a `project.json` or the project's own copy appears, changes or goes away, and when the
     * "declarations" switch of the AutoJs6 settings changes. Called once per project by [DeclarationsStartupActivity].
     */
    fun startWatching() {
        if (!watching.compareAndSet(false, true)) return
        project.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                if (events.any { isRelevant(it.path) }) recheckAsync()
            }
        })
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(AutoJs6Settings.TOPIC, AutoJs6Settings.Listener { old, new ->
            if (old.mountDeclarations != new.mountDeclarations) recheckAsync()
        })
    }

    private val watching = AtomicBoolean(false)

    private fun isRelevant(path: String): Boolean =
        path.endsWith("/${AutoJs6Projects.CONFIG}") || path.contains("/node_modules/@sm003/autojs6-dts") || path.endsWith("/node_modules") ||
            path.endsWith("/node_modules/@sm003")

    override fun dispose() = Unit

    companion object {
        private val LOG = logger<ProjectDeclarations>()

        fun getInstance(project: Project): ProjectDeclarations = project.getService(ProjectDeclarations::class.java)

        /** After a download or a change of the settings switch. */
        fun recheckAllProjects() {
            for (project in ProjectManager.getInstance().openProjects) {
                if (!project.isDisposed) getInstance(project).recheckAsync()
            }
        }
    }
}
