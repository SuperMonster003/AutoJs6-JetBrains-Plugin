package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.nodes.PsiDirectoryNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.ui.TestInputDialog
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.projectView.TestProjectTreeStructure
import com.intellij.psi.PsiManager
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.ui.SimpleTextAttributes
import io.github.supermonster003.autojs6.devprotocol.RemoteAccessDeniedException
import io.github.supermonster003.autojs6.devprotocol.RemoteAlreadyExistsException
import io.github.supermonster003.autojs6.devprotocol.RemoteIsADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotFoundException
import io.github.supermonster003.autojs6.devprotocol.RemoteRequestException
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6ConnectionStore
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.freePort
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.CopyDevicePathAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.DeleteDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.NewDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.NewDeviceFolderAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RemoteFsTasks
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RenameDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RunDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopies
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopy
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyBannerState
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.UploadPlan
import io.github.supermonster003.autojs6.jetbrains.remotefs.projectview.DeviceEntryKey
import io.github.supermonster003.autojs6.jetbrains.remotefs.projectview.DeviceEntryNode
import io.github.supermonster003.autojs6.jetbrains.remotefs.projectview.DeviceMachineNode
import io.github.supermonster003.autojs6.jetbrains.remotefs.projectview.DeviceRootNode
import io.github.supermonster003.autojs6.jetbrains.remotefs.projectview.DevicesGroupNode
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunService
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.swing.tree.DefaultMutableTreeNode
import kotlin.random.Random

/**
 * E3 of P5 (device files) against a real device with AutoJs6 6.8.0+ (a debuggable host takes the helper script through `run-as`, a release host from the shared
 * Download folder). Skipped unless
 * `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT` (optional) receives one PASS / FAIL line per check.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*RemoteFsRealDeviceE3Test*" --rerun
 *
 * No taps on the phone: when server mode is off, the helper script of the P2 E3 (started through `RunIntentActivity`)
 * switches it on for the test and off again afterwards; the plugin connects through `adb forward`. Everything on the
 * device is made in two folders `jb-p5-e3-<random>` (in the working directory and in the external storage), deleted at
 * the end and checked to be gone. The IDE side is a device service and device file service of the test's own (copies in
 * a temporary folder). Device ids are not printed.
 */
class RemoteFsRealDeviceE3Test : BasePlatformTestCase() {

    private val serial: String? = System.getenv("AUTOJS6_E3_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val results = ArrayList<String>()
    private val logs = CopyOnWriteArrayList<String>()

    private val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
    private val tempName = "jb-p5-e3-$suffix"

    private lateinit var device: E3Device
    private lateinit var devices: AutoJs6DeviceService
    private lateinit var files: DeviceFilesService
    private lateinit var local: Path
    private var label: String? = null
    private var connection: DeviceConnection? = null
    private lateinit var id: String

    /** `<working directory>/jb-p5-e3-<random>` and `<external storage>/jb-p5-e3-<random>`. */
    private var wd: String? = null
    private var ext: String? = null

    private val cache: DeviceFileCache get() = files.cache

    private fun check(name: String, ok: Boolean, detail: String? = null) {
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: ""))
    }

    /** Runs one part; an unexpected error fails it (and the next part still runs). */
    private fun part(name: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            check("$name: no unexpected error", false, e.toString().lines().first().take(300))
        }
    }

    fun testDeviceFiles() {
        val serial = serial ?: return
        val adbService = AutoJs6AdbService.getInstance()
        adbService.detect()
        val adb = adbService.adb
        val listed = adb.listDevices().firstOrNull { it.serial == serial }
        check("adb lists the device", listed?.isOnline == true, listed?.let { "${it.state}, ${it.displayName}" })
        label = listed?.displayName
        device = E3Device(serial, adb)
        device.shell("monkey -p ${E3Device.PKG} -c android.intent.category.LAUNCHER 1")
        Thread.sleep(2_000)
        val before = device.helper("state", expect = Regex("^state "))
        check("host helper script runs", before != null, before)
        if (before == null) return finish()
        val serverBefore = before.contains(" server=true")
        val normallyBefore = Regex(" normally=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val discoveryBefore = Regex(" discovery=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        local = FileUtil.createTempDirectory("aj6-jb-p5-e3", null).toPath()
        try {
            ConnectionTestSupport.withSettings({ serverPort = freePort(); listenOnStartup = false; restoreOnStartup = false }) {
                if (!serverBefore) {
                    val started = device.helper("server-start", expect = Regex("^(server-start|error)"))
                    check("server mode on for the test", started?.contains("listening=true") == true, started)
                }
                devices = ConnectionTestSupport.newService()
                files = DeviceFilesService(devices, local.resolve("copies"))
                Disposer.register(testRootDisposable, files)
                ApplicationManager.getApplication().replaceService(DeviceFilesService::class.java, files, testRootDisposable)
                devices.manager.addListener(object : DeviceManagerListener {
                    override fun onLog(connection: DeviceConnection, line: String) {
                        logs.add(line)
                    }
                })
                try {
                    if (connect()) {
                        part("P5.1") { browse() }
                        part("P5.2") { localCopies() }
                        part("P5.3") { operations() }
                        part("P5.4 / P5.5") { uploadAndDownload() }
                        part("P5.6") { chunked() }
                        part("P5.7 / P5.8") { projectView() }
                    }
                } finally {
                    closeEditors()
                    cleanUpDevice()
                    Disposer.dispose(devices)
                }
            }
        } finally {
            if (!serverBefore) device.helper("server-stop", normallyBefore, discoveryBefore, expect = Regex("^server-stop"))
            val after = device.helper("state", expect = Regex("^state "))
            check("device left as found (server mode, discovery)", after == before, after)
            check("no adb forward left", device.forwards() == 0, "${device.forwards()} forward(s)")
            device.cleanup()
            FileUtil.delete(local)
            val store = AutoJs6ConnectionStore.getInstance()
            if (::id.isInitialized) store.untrust(listOf(id))
            store.load().forEach { store.forget(it) }
        }
        finish()
    }

    /* Connection. */

    private fun connect(): Boolean {
        val future = devices.connect(ConnectionTarget.adb(device.serial, label))
        val attached = await(future, 30_000)
        if (attached != null) {
            connection = attached
            id = attached.deviceId
            pollFor(10_000) { cache.connection(id) }
        }
        check("ADB connection attached", attached != null && attached.isAttached && cache.connection(attached.deviceId) != null,
            attached?.let { "${it.deviceName}, AutoJs6 ${it.device?.appVersion} (${it.device?.appVersionCode})" })
        return attached != null
    }

    private fun disconnect() {
        connection?.disconnect(ByeReason.USER)
        pollFor(10_000) { (cache.connection(id) == null).takeIf { it } }
        connection = null
    }

    private val requests get() = cache.requests(id)

    private fun <T> get(future: CompletableFuture<T>, seconds: Long = 30): T = future.get(seconds, TimeUnit.SECONDS)

    private fun exists(path: String): Boolean = get(requests.stat(path)).exists

    private fun isDirectory(path: String): Boolean = get(requests.stat(path)).let { it.exists && it.isDirectory }

    private fun write(path: String, text: String) {
        get(requests.write(path, text.toByteArray()))
    }

    private fun loaded(path: String, force: Boolean = true): List<String> {
        val state = get(cache.load(id, path, force))
        return (state as? DirState.Loaded)?.entries?.map { it.name } ?: error("$path: $state")
    }

    /* P5.1 */

    private fun browse() {
        get(cache.loadRoots(id))
        val roots = cache.device(id)?.rootPaths.orEmpty()
        check("P5.1 two roots: working directory, external storage",
            roots.map { it.kind } == listOf(DeviceRoot.Kind.WORKING_DIR, DeviceRoot.Kind.EXTERNAL_STORAGE),
            roots.joinToString { "${it.kind}=${it.path}" })
        val working = roots.first { it.kind == DeviceRoot.Kind.WORKING_DIR }.path
        val storage = roots.first { it.kind == DeviceRoot.Kind.EXTERNAL_STORAGE }.path
        wd = RemotePaths.join(working, tempName)
        ext = RemotePaths.join(storage, tempName)
        get(requests.mkdir(wd!!))
        get(requests.mkdir(ext!!))
        val listing = loaded(working)
        check("P5.1 working directory listed (temp folder among ${listing.size} entries)", tempName in listing)
        check("P5.1 external storage listed", tempName in loaded(storage))

        val wd = wd!!
        get(requests.mkdir("$wd/z"))
        write("$wd/b.js", "1")
        write("$wd/中.js", "2")
        write("$wd/啊.js", "3")
        loaded(wd)
        val names = FileTreeItem.directoryChildren(cache, id, wd).map { (it as FileTreeItem.Entry).entry.name }
        check("P5.1 folders first, names by pinyin", names == listOf("z", "b.js", "啊.js", "中.js"), names.joinToString())
    }

    /* P5.2 */

    private fun localCopies() {
        val ext = ext!!
        val path = "$ext/edit.js"
        write(path, "toast(1)")
        val engine = files.remoteFiles
        val copy = engine.fetch(id, path)
        val localPath = Path.of(copy.localPath)
        check("P5.2 open: local copy below remote-copies/<device key>/<device path>",
            Files.readString(localPath) == "toast(1)" && localPath.startsWith(local.resolve("copies").resolve(RemoteCopies.deviceKey(id))) &&
                FileUtil.toSystemIndependentName(copy.localPath).endsWith(path),
            "state ${copy.state}")

        save(copy, "toast(2)")
        val synced = pollFor(15_000) { (copy.state == RemoteCopy.State.SYNCED && device.cat(path) == "toast(2)").takeIf { it } }
        check("P5.2 save: device file updated", synced != null, "device: ${device.cat(path)}, state ${copy.state}")

        // Changed on the device meanwhile: conflict, settled by overwriting.
        device.shell("echo -n 'device edit' > '$path'")
        save(copy, "local edit")
        val conflict = pollFor(15_000) { (copy.state == RemoteCopy.State.CONFLICT).takeIf { it } }
        check("P5.2 changed on the device: conflict, device file kept", conflict != null && device.cat(path) == "device edit",
            "state ${copy.state}, actions ${RemoteCopyBannerState.of(engine, copy)?.actions}")
        engine.overwrite(copy)
        val overwritten = pollFor(15_000) { (copy.state == RemoteCopy.State.SYNCED && device.cat(path) == "local edit").takeIf { it } }
        check("P5.2 conflict: overwrite", overwritten != null, "state ${copy.state}")

        // Saved while disconnected: "not uploaded yet" with Retry, uploaded on reconnect.
        disconnect()
        save(copy, "offline edit")
        val pending = pollFor(10_000) { (copy.state == RemoteCopy.State.PENDING).takeIf { it } }
        val banner = RemoteCopyBannerState.of(engine, copy)
        check("P5.2 disconnected save: pending, banner with Retry",
            pending != null && banner?.actions == listOf(RemoteCopyBannerState.Action.RETRY) &&
                banner.text == AutoJs6Bundle.message(
                    "remotefs.copy.banner.pending", copy.deviceName, copy.error ?: AutoJs6Bundle.message("remotefs.error.not.connected"),
                ),
            banner?.text)
        connect()
        val retried = pollFor(20_000) { (copy.state == RemoteCopy.State.SYNCED && device.cat(path) == "offline edit").takeIf { it } }
        check("P5.2 reconnect: pending save uploaded", retried != null, "device: ${device.cat(path)}, state ${copy.state}")
    }

    private fun save(copy: RemoteCopy, text: String) {
        val document = FileDocumentManager.getInstance().getDocument(files.remoteFiles.localFile(copy)!!)!!
        WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
        FileDocumentManager.getInstance().saveDocument(document)
    }

    /* P5.3 */

    private fun operations() {
        val ext = ext!!
        val ops = files.ops
        val created = ops.createFile(id, ext, "new.js")
        check("P5.3 new file", get(requests.stat(created)).let { it.exists && !it.isDirectory && it.size == 0L })
        expect<RemoteAlreadyExistsException>("P5.3 new file with a name in use: Already exists") { ops.createFile(id, ext, "new.js") }
        val folder = ops.createDirectory(id, ext, "folder")
        check("P5.3 new folder", isDirectory(folder))
        expect<RemoteAlreadyExistsException>("P5.3 new folder with a name in use: Already exists") { ops.createDirectory(id, ext, "folder") }
        val renamed = ops.rename(RemoteFileRef(id, created, false), "renamed.js")
        check("P5.3 rename", exists(renamed) && !exists(created))
        expect<RemoteAlreadyExistsException>("P5.3 rename onto a name in use: Already exists") { ops.rename(RemoteFileRef(id, renamed, false), "folder") }
        expect<RemoteNotFoundException>("P5.3 rename a missing file: Not found") { ops.rename(RemoteFileRef(id, "$ext/missing.js", false), "x.js") }
        // AutoJs6 answers this one with Java's own message ("<path> (Not a directory)"), which gets the same hint (T127).
        val below = try {
            ops.createFile(id, renamed, "child.js")
            null
        } catch (e: Throwable) {
            unwrapProtocolError(e)
        }
        check("P5.3 new file below a file: Not a directory",
            below is RemoteRequestException && RemoteFsErrors.describe(below) == AutoJs6Bundle.message("remotefs.error.not.directory", below.error),
            below?.let { "${it.javaClass.simpleName}: ${RemoteFsErrors.describe(it)}" } ?: "no error")
        expect<RemoteIsADirectoryException>("P5.3 read a folder: Is a directory") { get(requests.read(folder)) }
        expect<RemoteAccessDeniedException>("P5.3 list /data: Access denied") { get(requests.list("/data")) }

        write("$folder/sub/a.js", "1")
        val failures = ops.delete(listOf(RemoteFileRef(id, folder, true), RemoteFileRef(id, renamed, false)))
        check("P5.3 delete (folder recursively, file)", failures.isEmpty() && !exists(folder) && !exists(renamed), failures.values.joinToString { RemoteFsErrors.describe(it) })
        val missing = ops.delete(listOf(RemoteFileRef(id, "$ext/missing.js", false))).values.singleOrNull()
        check("P5.3 delete a missing file: Not found", missing?.let { unwrapProtocolError(it) } is RemoteNotFoundException, missing?.let { RemoteFsErrors.describe(it) })

        val marker = "AJ6P5E3 run $suffix"
        write("$ext/run.js", "console.log('$marker');")
        ops.run(id, "$ext/run.js")
        check("P5.3 run on the device (script.run): log line arrives", pollFor(20_000) { logs.firstOrNull { marker in it } } != null)
    }

    private inline fun <reified T : Throwable> expect(name: String, block: () -> Unit) {
        val error = try {
            block()
            null
        } catch (e: Throwable) {
            unwrapProtocolError(e)
        }
        check(name, error is T, error?.let { "${it.javaClass.simpleName}: ${RemoteFsErrors.describe(it)}" } ?: "no error")
    }

    /* P5.4 / P5.5 */

    private fun uploadAndDownload() {
        val ext = ext!!
        val transfers = files.transfers
        val proj = local.resolve("up/proj")
        val marker = "AJ6P5E3 project $suffix"
        writeLocal(proj.resolve("project.json"), """{"name": "jb-p5-e3", "main": "main.js", "packageName": "org.autojs.jbp5e3", "versionName": "1.0.0", "versionCode": 1}""")
        writeLocal(proj.resolve("main.js"), "console.log('$marker');\n")
        writeLocal(proj.resolve("lib/util.js"), "module.exports = { suffix: '$suffix' };\n")
        writeLocal(proj.resolve("deep/a/b/c.txt"), "c")
        Files.createDirectories(proj.resolve("empty"))
        val link = try {
            Files.createSymbolicLink(proj.resolve("link.js"), proj.resolve("main.js"))
        } catch (e: Exception) {
            null
        }

        val first = transfers.upload(id, UploadPlan.of(listOf(proj), ext), ProgressIndicatorBase())
        check("P5.4 upload a folder", first.failures.isEmpty() && !first.cancelled && first.files == 4,
            "${first.files} files, ${first.directories} folders, ${first.skipped} skipped")
        check("P5.4 symbolic link skipped", if (link != null) first.skipped == 1 else true,
            if (link != null) "skipped ${first.skipped}" else "no link (cannot create symbolic links here)")
        val remote = remoteTree("$ext/proj")
        val localTree = localTree(proj)
        check("P5.4 same structure on the device (md5 of every file, empty folder kept)", remote == localTree, diff(localTree, remote))

        // Again into the same place: folders merged, files replaced, other device files kept.
        write("$ext/proj/lib/device-only.js", "1")
        writeLocal(proj.resolve("main.js"), "console.log('$marker');\nconsole.log('again');\n")
        writeLocal(proj.resolve("lib/new.js"), "2")
        val again = transfers.upload(id, UploadPlan.of(listOf(proj), ext), ProgressIndicatorBase())
        val merged = remoteTree("$ext/proj")
        check("P5.4 upload again: merged, replaced, device file kept",
            again.failures.isEmpty() && merged == localTree(proj) + ("lib/device-only.js" to md5("1")),
            diff(localTree(proj) + ("lib/device-only.js" to md5("1")), merged))

        val down = local.resolve("down")
        val plan = transfers.planDownload(id, listOf(RemoteFileRef(id, "$ext/proj", true)), down, ProgressIndicatorBase())
        val downloaded = transfers.download(id, plan, ProgressIndicatorBase())
        val got = localTree(down.resolve("proj"))
        check("P5.5 download the folder: same md5, empty folder kept", downloaded.failures.isEmpty() && got == merged, diff(merged, got))

        val dir = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(down.resolve("proj"))!!
        check("P5.5 downloaded folder is an AutoJs6 project", AutoJs6Projects.configOf(dir) != null)
        val sent = AutoJs6RunService.getInstance(project).sendProject(ProjectCommand.RUN_PROJECT, dir, connection!!)
        val ran = pollFor(30_000) { logs.firstOrNull { marker in it } }
        check("P5.5 downloaded project runs on the device (run project)", sent && ran != null, "sent $sent")
    }

    /* P5.6 */

    private fun chunked() {
        val ext = ext!!
        val transfers = files.transfers
        check("P5.6 device declares fs.chunked", connection!!.hasFeature(Features.FS_CHUNKED))
        val content = Random(suffix.hashCode()).nextBytes(3 * 1024 * 1024)
        val big = writeLocal(local.resolve("big/big.bin"), content)
        val fractions = ArrayList<Double>()
        val tracking = object : ProgressIndicatorBase() {
            override fun setFraction(fraction: Double) {
                super.setFraction(fraction)
                synchronized(fractions) { fractions.add(fraction) }
            }
        }
        var started = System.currentTimeMillis()
        val up = transfers.upload(id, UploadPlan.of(listOf(big), ext), tracking)
        val upSeconds = (System.currentTimeMillis() - started) / 1000.0
        val steps = synchronized(fractions) { fractions.count { it > 0.0 && it < 1.0 } }
        val deviceMd5 = device.md5("$ext/big.bin")
        check("P5.6 upload 3 MiB in pieces: same md5 on the device", up.failures.isEmpty() && deviceMd5 == md5(content) && steps >= 2,
            "%.1f s, %d progress steps".format(upSeconds, steps))

        started = System.currentTimeMillis()
        val down = local.resolve("bigdown")
        val plan = transfers.planDownload(id, listOf(RemoteFileRef(id, "$ext/big.bin", false, size = content.size.toLong())), down, ProgressIndicatorBase())
        val got = transfers.download(id, plan, ProgressIndicatorBase())
        val downSeconds = (System.currentTimeMillis() - started) / 1000.0
        val back = down.resolve("big.bin").takeIf { Files.isRegularFile(it) }?.let { Files.readAllBytes(it) }
        check("P5.6 download 3 MiB in pieces: same md5", got.failures.isEmpty() && back != null && md5(back) == md5(content), "%.1f s".format(downSeconds))

        // Cancelled after the first piece: stops, says which file is incomplete, nothing left running.
        val upCancel = cancelAfterFirstPiece()
        val cancelled = transfers.upload(id, UploadPlan.of(listOf(big), "$ext/c"), upCancel)
        started = System.currentTimeMillis()
        val answered = get(requests.stat("$ext/c"), 5).exists
        check("P5.6 cancel an upload: cancelled, incomplete file named, device answers at once",
            cancelled.cancelled && cancelled.incomplete == "$ext/c/big.bin" && answered,
            "incomplete ${cancelled.incomplete}, device size ${get(requests.stat("$ext/c/big.bin")).size}, answered in ${System.currentTimeMillis() - started} ms")
        val retry = transfers.upload(id, UploadPlan.of(listOf(big), "$ext/c"), ProgressIndicatorBase())
        check("P5.6 upload again after the cancel", retry.failures.isEmpty() && device.md5("$ext/c/big.bin") == md5(content))

        val downCancel = cancelAfterFirstPiece()
        val target = local.resolve("bigcancel")
        val plan2 = transfers.planDownload(id, listOf(RemoteFileRef(id, "$ext/big.bin", false, size = content.size.toLong())), target, downCancel)
        val stopped = transfers.download(id, plan2, downCancel)
        check("P5.6 cancel a download: cancelled, no half file, device answers at once",
            stopped.cancelled && !Files.exists(target.resolve("big.bin")) && get(requests.stat(ext), 5).exists)
    }

    private fun cancelAfterFirstPiece() = object : ProgressIndicatorBase() {
        override fun setFraction(fraction: Double) {
            super.setFraction(fraction)
            if (fraction > 0.0 && fraction < 1.0) cancel()
        }
    }

    /* P5.7 / P5.8 */

    private fun projectView() {
        val ext = ext!!
        val structure = TestProjectTreeStructure(project, testRootDisposable)
        fun children(node: Any): List<AbstractTreeNode<*>> = structure.getChildElements(node).map { it as AbstractTreeNode<*> }
        fun listed(node: AbstractTreeNode<*>, path: String): List<AbstractTreeNode<*>> {
            children(node)
            pollFor(15_000) { (cache.state(id, path) is DirState.Loaded).takeIf { it } }
            return children(node)
        }
        fun entry(nodes: List<AbstractTreeNode<*>>, name: String): DeviceEntryNode =
            nodes.filterIsInstance<DeviceEntryNode>().single { it.value.name == name }

        val top = children(structure.rootElement)
        check("P5.7 device node after the project's top rows", top.lastOrNull() is DevicesGroupNode, top.map { it.javaClass.simpleName }.toString())
        val group = top.filterIsInstance<DevicesGroupNode>().single()
        val machine = children(group).filterIsInstance<DeviceMachineNode>().single { it.value.deviceId == id }
        val roots = pollFor(15_000) { children(machine).takeIf { nodes -> nodes.size == 2 && nodes.all { it is DeviceRootNode } } }.orEmpty().map { it as DeviceRootNode }
        check("P5.7 device with its two roots", roots.map { it.value.kind } == listOf(DeviceRoot.Kind.WORKING_DIR, DeviceRoot.Kind.EXTERNAL_STORAGE))
        val storage = roots[1]
        val temp = entry(listed(storage, storage.value.path), tempName)
        val inside = listed(temp, ext)
        val names = inside.map { (it as DeviceEntryNode).value.name }
        check("P5.7 expand the external storage and the temp folder (folders first)",
            names.take(2) == listOf("c", "proj") && "edit.js" in names, names.joinToString())

        // Double-click / Enter: opened as a local copy (P5.2); the rows above contain it.
        val edit = entry(inside, "edit.js")
        edit.navigate(true)
        val opened = pollFor(20_000) { FileEditorManager.getInstance(project).openFiles.firstOrNull { files.copies.find(it)?.remotePath == "$ext/edit.js" } }
        check("P5.7 open a device file from the Project view", opened != null && opened.contentsToByteArray().decodeToString() == "offline edit")
        if (opened != null) {
            check("P5.7 contains / canRepresent find the copy (Select In, autoscroll)",
                group.contains(opened) && machine.contains(opened) && storage.contains(opened) && temp.contains(opened) && edit.canRepresent(opened) &&
                    !entry(inside, "proj").contains(opened))
        }

        // P5.8: the device file actions on Project view rows.
        val oldInput = TestDialogManager.setTestInputDialog(TestInputDialog { "act.js" })
        try {
            perform(NewDeviceFileAction(), temp)
            check("P5.8 new file", pollFor(15_000) { exists("$ext/act.js").takeIf { it } } != null)
            TestDialogManager.setTestInputDialog(TestInputDialog { "actdir" })
            perform(NewDeviceFolderAction(), temp)
            check("P5.8 new folder", pollFor(15_000) { isDirectory("$ext/actdir").takeIf { it } } != null)
            TestDialogManager.setTestInputDialog(TestInputDialog { "act2.js" })
            perform(RenameDeviceFileAction(), DeviceEntryKey(id, "$ext/act.js", false))
            check("P5.8 rename", pollFor(15_000) { (exists("$ext/act2.js") && !exists("$ext/act.js")).takeIf { it } } != null)
        } finally {
            TestDialogManager.setTestInputDialog(oldInput)
        }
        perform(CopyDevicePathAction(), DeviceEntryKey(id, "$ext/act2.js", false))
        val copied = CopyPasteManager.getInstance().getContents<String>(DataFlavor.stringFlavor)
        check("P5.8 copy path", copied == "$ext/act2.js", copied)
        val marker = "AJ6P5E3 action $suffix"
        write("$ext/run.js", "console.log('$marker');")
        perform(RunDeviceFileAction(), DeviceEntryKey(id, "$ext/run.js", false))
        check("P5.8 run on the device: log line arrives", pollFor(20_000) { logs.firstOrNull { marker in it } } != null)
        val oldDialog = TestDialogManager.setTestDialog(TestDialog.OK)
        try {
            perform(DeleteDeviceFileAction(), DeviceEntryKey(id, "$ext/act2.js", false), DeviceEntryKey(id, "$ext/actdir", true))
            check("P5.8 delete (confirmed)", pollFor(15_000) { (!exists("$ext/act2.js") && !exists("$ext/actdir")).takeIf { it } } != null)
        } finally {
            TestDialogManager.setTestDialog(oldDialog)
        }

        // Drop a local folder of the Project view on the temp folder: uploaded into it.
        writeLocal(local.resolve("drop/dd/a.js"), "a")
        writeLocal(local.resolve("drop/dd/sub/b.js"), "b")
        val folder = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(local.resolve("drop/dd"))!!
        val folderNode = PsiDirectoryNode(project, PsiManager.getInstance(project).findDirectory(folder)!!, ViewSettings.DEFAULT)
        val sources = arrayOf(DefaultMutableTreeNode(folderNode))
        check("P5.8 drop accepted on a device folder", temp.canDrop(sources))
        temp.drop(sources, SimpleDataContext.getProjectContext(project))
        check("P5.8 drop: folder uploaded", pollFor(20_000) { (exists("$ext/dd/sub/b.js") && device.cat("$ext/dd/a.js") == "a").takeIf { it } } != null)
        // Download (the action after its folder chooser).
        RemoteFsTasks.download(project, listOf(RemoteFileRef(id, "$ext/dd", true)), local.resolve("down2"))
        check("P5.8 download task", pollFor(20_000) { Files.isRegularFile(local.resolve("down2/dd/sub/b.js")).takeIf { it } } != null)

        // Disconnected: greyed, the listings kept.
        disconnect()
        val grey = pollFor(10_000) { (cache.device(id)?.isConnected == false).takeIf { it } }
        machine.update()
        check("P5.7 disconnected device greyed", grey != null && machine.presentation.forcedTextForeground == SimpleTextAttributes.GRAYED_ATTRIBUTES.fgColor &&
            children(temp).map { (it as? DeviceEntryNode)?.value?.name }.containsAll(listOf("proj", "edit.js")))
        connect()
    }

    private fun perform(action: AnAction, vararg items: Any) {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(PlatformCoreDataKeys.SELECTED_ITEMS, arrayOf(*items))
            .build()
        val event = TestActionEvent.createTestEvent(action, context)
        action.update(event)
        assertTrue("${action.javaClass.simpleName} is not enabled", event.presentation.isEnabled)
        action.actionPerformed(event)
    }

    /* Clean-up. */

    private fun closeEditors() {
        val editors = FileEditorManager.getInstance(project)
        editors.openFiles.forEach { editors.closeFile(it) }
    }

    /** Deletes both temp folders (through the plugin, else with adb) and checks that they are gone. */
    private fun cleanUpDevice() {
        val dirs = listOfNotNull(wd, ext)
        if (dirs.isEmpty()) return
        if (connection == null || cache.connection(id) == null) connect()
        for (dir in dirs) {
            try {
                get(requests.delete(dir, recursive = true), 60)
            } catch (e: Throwable) {
                device.shell("rm -rf '$dir'")
            }
        }
        val gone = dirs.all { dir ->
            try {
                !exists(dir)
            } catch (e: Throwable) {
                device.shell("ls -d '$dir' 2>&1").contains("No such file")
            }
        }
        check("temp folders deleted on the device", gone && device.shell("ls -d '$ext' 2>&1").contains("No such file"), "$tempName in both roots")
        disconnect()
    }

    /* Helpers. */

    private fun md5(text: String): String = md5(text.toByteArray())

    private fun md5(bytes: ByteArray): String = RemoteCopies.md5(bytes)

    private fun writeLocal(path: Path, text: String): Path = writeLocal(path, text.toByteArray())

    private fun writeLocal(path: Path, bytes: ByteArray): Path {
        Files.createDirectories(path.parent)
        Files.write(path, bytes)
        return path
    }

    /** Relative path -> md5 of every file, "/" for every folder, below the device folder [root]. */
    private fun remoteTree(root: String): Map<String, String> {
        val result = sortedMapOf<String, String>()
        fun visit(dir: String) {
            for (entry in get(requests.list(dir, hash = true)).entries) {
                val relative = RemotePaths.relativize(root, entry.path)!!
                if (entry.isDirectory) {
                    result[relative] = "/"
                    visit(entry.path)
                } else {
                    result[relative] = entry.md5 ?: "?"
                }
            }
        }
        visit(root)
        return result
    }

    /** Relative path -> md5 of every file, "/" for every folder, below the local folder [root] (symbolic links left out). */
    private fun localTree(root: Path): Map<String, String> {
        val result = sortedMapOf<String, String>()
        Files.walk(root).use { stream ->
            stream.filter { it != root && !Files.isSymbolicLink(it) }.forEach { path ->
                val relative = FileUtil.toSystemIndependentName(root.relativize(path).toString())
                result[relative] = if (Files.isDirectory(path)) "/" else md5(Files.readAllBytes(path))
            }
        }
        return result
    }

    private fun diff(expected: Map<String, String>, actual: Map<String, String>): String {
        if (expected == actual) return "${actual.count { it.value != "/" }} files, ${actual.count { it.value == "/" }} folders"
        val keys = (expected.keys + actual.keys).toSortedSet().filter { expected[it] != actual[it] }
        return keys.take(6).joinToString { "$it: ${expected[it]} / ${actual[it]}" }
    }

    private fun <T> await(future: CompletableFuture<T>, timeoutMillis: Long): T? {
        pollFor(timeoutMillis) { future.isDone.takeIf { it } }
        return if (future.isDone && !future.isCompletedExceptionally) future.join() else null
    }

    /** Polls [value] with the EDT pumped until it is not null (or a check of it fails: `null` after the timeout). */
    private fun <T> pollFor(timeoutMillis: Long, value: () -> T?): T? {
        var result: T? = null
        try {
            ConnectionTestSupport.waitUntil("value", timeoutMillis) {
                result = try {
                    value()
                } catch (e: Exception) {
                    null
                }
                result != null
            }
        } catch (e: AssertionError) {
            return null
        }
        return result
    }

    private fun finish() {
        System.getenv("AUTOJS6_E3_REPORT")?.takeIf { it.isNotBlank() }?.let { File(it).writeText(results.joinToString("\n", postfix = "\n")) }
        val failed = results.filter { it.startsWith("FAIL") }
        assertTrue("E3 failures:\n" + failed.joinToString("\n"), failed.isEmpty())
    }

    /** The device side: adb as the plugin runs it, the helper script of the P2 E3 and logcat. */
    private class E3Device(val serial: String, private val adb: Adb) {
        private val helperSource = E3Device::class.java.getResource("/e3/aj6-jb-e3-helper.js")!!.readText()

        fun adb(vararg args: String): String = adb.exec("-s", serial, *args, timeoutMillis = 30_000).stdout

        fun shell(command: String): String = adb("shell", command)

        fun cat(path: String): String = shell("cat '$path'")

        fun md5(path: String): String = shell("md5sum '$path'").trim().substringBefore(' ')

        /** `adb forward` entries of this device to the server mode port. */
        fun forwards(): Int = adb.exec("forward", "--list", timeoutMillis = 30_000).stdout.lines().count { it.startsWith("$serial ") && it.trim().endsWith("tcp:7347") }

        /** Runs the helper and returns its first marker line that matches [expect] (`null` after 25 s). */
        fun helper(mode: String, arg: String = "", arg2: String = "", expect: Regex): String? {
            val script = helperSource.replace("%MODE%", mode).replace("%ARG%", arg).replace("%ARG2%", arg2).replace("%MARKER%", MARKER)
            val local = FileUtil.createTempFile("aj6-jb-p5-e3", ".js")
            try {
                local.writeText(script)
                adb("push", local.path, TMP_PATH)
            } finally {
                local.delete()
            }
            val path = place()
            adb("logcat", "-c")
            shell("am start -n $RUN_INTENT -e path $path")
            try {
                val deadline = System.currentTimeMillis() + 25_000
                while (System.currentTimeMillis() < deadline) {
                    markerLines().firstOrNull { expect.containsMatchIn(it) }?.let { return it }
                    Thread.sleep(400)
                }
                return null
            } finally {
                if (path == SHARED_PATH) shell("rm -f $SHARED_PATH")
            }
        }

        /**
         * Puts the pushed helper where `RunIntentActivity` runs it from: the host's files directory through `run-as` on a
         * debuggable host, or the shared Download folder on a release host such as the published AutoJs6 6.8.1, which
         * `run-as` refuses (deleted there as soon as the helper has answered).
         */
        private fun place(): String {
            val placed = shell("chmod 644 $TMP_PATH && run-as $PKG sh -c 'mkdir -p files && cp $TMP_PATH files/$NAME && echo $PLACED'")
            val path = if (PLACED in placed) "/data/user/0/$PKG/files/$NAME" else SHARED_PATH.also { shell("cp $TMP_PATH $it") }
            shell("rm -f $TMP_PATH")
            return path
        }

        private fun markerLines(): List<String> = adb("logcat", "-d", "-v", "brief").lines()
            .filter { "$MARKER " in it }
            .map { it.substringAfter("$MARKER ").trim().removeSuffix("\"}}") }

        fun cleanup() {
            shell("run-as $PKG rm -f files/$NAME; rm -f $TMP_PATH $SHARED_PATH")
        }

        companion object {
            const val PKG = "org.autojs.autojs6"
            const val RUN_INTENT = "$PKG/org.autojs.autojs.external.open.RunIntentActivity"
            const val NAME = "aj6-jb-p5-e3-helper.js"
            const val TMP_PATH = "/data/local/tmp/$NAME"
            const val SHARED_PATH = "/sdcard/Download/$NAME"
            const val PLACED = "AJ6JBE3-PLACED"
            const val MARKER = "AJ6JBE3"
        }
    }
}
