package io.github.supermonster003.autojs6.jetbrains.remotefs.projectview

import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.nodes.PsiDirectoryNode
import com.intellij.ide.projectView.impl.nodes.PsiFileNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.projectView.TestProjectTreeStructure
import com.intellij.psi.PsiManager
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.tree.LeafState
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFileCache
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesService
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceRoot
import io.github.supermonster003.autojs6.jetbrains.remotefs.DirState
import io.github.supermonster003.autojs6.jetbrains.remotefs.FileTreeItem
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsTestDevices
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.CopyDevicePathAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.DeleteDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.DownloadAsProjectAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.DownloadDeviceFilesAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.NewDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.ProjectViewDeviceFilesGroup
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RefreshDeviceFilesAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RenameDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RunDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.UploadFilesAction
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.tree.DefaultMutableTreeNode

/**
 * P5.7 / P5.8 with `TestProjectTreeStructure` against a fake AutoJs6 device: the "AutoJs6 devices" node (only with a
 * known device, hidden by the setting), devices, roots and entries below it, lazy listing from the directory cache
 * ("Loading..." first, collapsed folders never listed), `contains` / `canRepresent` for local copies, a disconnected
 * device greyed, the device file actions on a Project view selection and dropping local files on a device folder.
 */
class DeviceProjectViewTest : BasePlatformTestCase() {

    private lateinit var devices: RemoteFsTestDevices
    private lateinit var files: DeviceFilesService
    private lateinit var cache: DeviceFileCache
    private lateinit var root: Path
    private lateinit var structure: TestProjectTreeStructure
    private lateinit var fake: FakeAutoJs6
    private lateinit var dir: String

    /** While set, `fs.list` answers only after it opens (to see "Loading..." before the listing). */
    @Volatile
    private var listGate: CountDownLatch? = null

    override fun setUp() {
        super.setUp()
        devices = RemoteFsTestDevices(testRootDisposable)
        root = FileUtil.createTempDirectory("autojs6-project-view", null).toPath()
        files = DeviceFilesService(devices.service, root.resolve("copies"))
        Disposer.register(testRootDisposable, files)
        ApplicationManager.getApplication().replaceService(DeviceFilesService::class.java, files, testRootDisposable)
        cache = files.cache
        structure = TestProjectTreeStructure(project, testRootDisposable)
        fake = devices.fake(DEVICE, NAME) {
            requestHook = { method, _ ->
                if (method == "fs.list") listGate?.await(10, TimeUnit.SECONDS)
                null
            }
        }
        dir = fake.fs.workingDir
        fake.fs.writeText("$dir/main.js", "toast(1)")
        fake.fs.writeText("$dir/中.js", "1")
        fake.fs.writeText("$dir/啊.js", "2")
        fake.fs.writeText("$dir/lib/util.js", "exports.a = 1")
        fake.fs.mkdirs("$dir/zoo")
    }

    override fun tearDown() {
        try {
            listGate?.countDown()
            FileUtil.delete(root)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun children(node: Any): List<AbstractTreeNode<*>> = structure.getChildElements(node).map { it as AbstractTreeNode<*> }

    private fun label(node: AbstractTreeNode<*>): String {
        node.update()
        return node.presentation.presentableText ?: node.toString()
    }

    private fun labels(node: Any): List<String> = children(node).map(::label)

    private fun top(): List<AbstractTreeNode<*>> = children(structure.rootElement)

    private fun group(): DevicesGroupNode = top().filterIsInstance<DevicesGroupNode>().single()

    private fun connect() {
        devices.connect(fake)
        waitUntil("the cache to know $DEVICE") { cache.connection(DEVICE) != null }
    }

    private fun machine(): DeviceMachineNode = children(group()).single() as DeviceMachineNode

    /** The two roots of the device, once the device told them. */
    private fun roots(): List<DeviceRootNode> {
        val machine = machine()
        waitUntil("the roots of $DEVICE") { children(machine).let { nodes -> nodes.isNotEmpty() && nodes.all { it is DeviceRootNode } } }
        return children(machine).map { it as DeviceRootNode }
    }

    private fun working(): DeviceRootNode = roots().first()

    /** Children of the device folder [node] once listed. */
    private fun listed(node: AbstractTreeNode<*>, path: String): List<AbstractTreeNode<*>> {
        children(node)
        waitUntil("$path to be listed") { cache.state(DEVICE, path) is DirState.Loaded }
        return children(node)
    }

    private fun entry(nodes: List<AbstractTreeNode<*>>, name: String): DeviceEntryNode =
        nodes.filterIsInstance<DeviceEntryNode>().single { it.value.name == name }

    fun testNodeOnlyWithKnownDevicesAndWhenEnabled() {
        assertEmpty(top().filterIsInstance<DevicesGroupNode>())
        connect()
        val top = top()
        // Appended after the project's own top rows; sorting by the Project view keeps it before the libraries.
        assertTrue(top.last() is DevicesGroupNode)
        assertEquals(AutoJs6Bundle.message("remotefs.project.view.node"), label(group()))
        assertEquals(LeafState.NEVER, group().leafState)
        ConnectionTestSupport.withSettings({ showDevicesInProjectView = false }) {
            assertEmpty(top().filterIsInstance<DevicesGroupNode>())
            assertFalse(DeviceProjectView.isShown())
        }
        assertTrue(DeviceProjectView.isShown())
        assertEquals(1, top().filterIsInstance<DevicesGroupNode>().size)
    }

    fun testDevicesRootsAndLazyListing() {
        connect()
        assertEquals(listOf(NAME), labels(group()))
        val roots = roots()
        assertEquals(listOf(DeviceRoot.Kind.WORKING_DIR, DeviceRoot.Kind.EXTERNAL_STORAGE), roots.map { it.value.kind })
        assertEquals(listOf(FileTreeItem.rootText(roots[0].value), FileTreeItem.rootText(roots[1].value)), roots.map(::label))
        assertEquals(dir, roots[0].value.path)
        assertEquals(dir, roots[0].presentation.locationString)
        assertTrue((roots[0].sortKey as DeviceSortKey) < (roots[1].sortKey as DeviceSortKey))
        // Nothing is listed before a root is expanded.
        assertEquals(0, devices.listRequests(dir))

        // A folder never listed shows "Loading..." and is listed in the background; the listing then replaces it.
        val gate = CountDownLatch(1)
        listGate = gate
        val loading = children(roots[0])
        assertEquals(listOf(AutoJs6Bundle.message("remotefs.tree.loading")), loading.map(::label))
        assertTrue(loading.single() is DevicePlaceholderNode)
        assertEquals(LeafState.ALWAYS, loading.single().leafState)
        assertTrue(cache.state(DEVICE, dir) is DirState.Loading)
        gate.countDown()
        listGate = null
        val entries = listed(roots[0], dir)
        // Folders first, Chinese names by pinyin (the order of the tool window, P5.1).
        assertEquals(listOf("lib", "zoo", "main.js", "啊.js", "中.js"), entries.map(::label))
        assertEquals(entries, entries.sortedWith(compareBy<AbstractTreeNode<*>> { (it as DeviceTreeNode<*>).sortKey as DeviceSortKey }))
        assertEquals(1, devices.listRequests(dir))
        // Asking again uses the cache; collapsed folders are never listed.
        assertEquals(entries, children(roots[0]))
        assertEquals(1, devices.listRequests(dir))
        assertEquals(0, devices.listRequests("$dir/lib"))
        assertEquals(0, devices.listRequests("$dir/zoo"))

        val lib = entry(entries, "lib")
        val main = entry(entries, "main.js")
        assertEquals(LeafState.NEVER, lib.leafState)
        assertEquals(LeafState.ALWAYS, main.leafState)
        assertEmpty(children(main))
        assertEquals(listOf("util.js"), listed(lib, "$dir/lib").map(::label))
        assertEquals(1, devices.listRequests("$dir/lib"))
        assertEquals("$dir/main.js", main.presentation.tooltip)

        // A folder that cannot be listed says why and is not asked again by the Project view.
        fake.behavior.requestFailures["fs.list"] = "Access denied: $dir/zoo"
        val zoo = entry(entries, "zoo")
        children(zoo)
        waitUntil("the failed listing") { cache.state(DEVICE, "$dir/zoo") is DirState.Failed }
        val failed = children(zoo).single()
        assertTrue(failed is DevicePlaceholderNode)
        failed.update()
        assertEquals(SimpleTextAttributes.ERROR_ATTRIBUTES.fgColor, failed.presentation.forcedTextForeground)
        // (A new listing would be "Loading" again at once.)
        children(zoo)
        assertTrue(cache.state(DEVICE, "$dir/zoo") is DirState.Failed)
    }

    fun testContainsAndCanRepresentLocalCopies() {
        connect()
        val working = working()
        val entries = listed(working, dir)
        val lib = entry(entries, "lib")
        val util = entry(listed(lib, "$dir/lib"), "util.js")
        val copy = files.remoteFiles.fetch(DEVICE, "$dir/lib/util.js")
        val file = files.remoteFiles.localFile(copy)!!

        // The path from the device node down to the file, for selecting it (ProjectView.select, autoscroll).
        assertTrue(group().contains(file))
        assertTrue(machine().contains(file))
        assertTrue(working.contains(file))
        assertTrue(lib.contains(file))
        assertFalse(entry(entries, "zoo").contains(file))
        assertFalse(entry(entries, "main.js").contains(file))
        assertTrue(util.canRepresent(file))
        assertTrue(util.canRepresent(PsiManager.getInstance(project).findFile(file)))
        assertFalse(entry(entries, "main.js").canRepresent(file))
        // Other files are not below the device node.
        val other = LightVirtualFile("other.js", "1")
        assertFalse(group().contains(other))
        assertFalse(util.canRepresent(other))

        // A file opens on double-click / Enter only; selecting it never downloads (no autoscroll to source).
        assertTrue(util.canNavigate())
        assertFalse(util.canNavigateToSource())
        assertFalse(lib.canNavigate())
    }

    fun testSelectingLoadsTheFoldersAbove() {
        connect()
        val copy = files.remoteFiles.fetch(DEVICE, "$dir/lib/util.js")
        assertEquals(DirState.NotLoaded, cache.state(DEVICE, "$dir/lib"))
        DeviceProjectView.loadAncestors(copy.deviceId, copy.remotePath).get(10, TimeUnit.SECONDS)
        assertTrue(cache.state(DEVICE, "$dir/lib") is DirState.Loaded)
        assertTrue(cache.state(DEVICE, dir) is DirState.Loaded)
        // The deepest root holding the file (the working directory), not the external storage above it.
        assertEquals(DirState.NotLoaded, cache.state(DEVICE, fake.fs.storageRoot))
    }

    fun testDisconnectedDeviceIsGreyed() {
        val connection = devices.connect(fake)
        waitUntil("the cache to know $DEVICE") { cache.connection(DEVICE) != null }
        val working = working()
        val entries = listed(working, dir)
        connection.disconnect(ByeReason.USER)
        waitUntil("the device to be shown disconnected") { cache.device(DEVICE)?.isConnected == false }

        // Still shown (remembered in this IDE session), greyed, the listings kept.
        val machine = machine()
        machine.update()
        assertEquals(SimpleTextAttributes.GRAYED_ATTRIBUTES.fgColor, machine.presentation.forcedTextForeground)
        assertEquals(AutoJs6Bundle.message("remotefs.tree.device.disconnected"), machine.presentation.locationString)
        val roots = children(machine).map { it as DeviceRootNode }
        assertEquals(2, roots.size)
        roots[0].update()
        assertEquals(SimpleTextAttributes.GRAYED_ATTRIBUTES.fgColor, roots[0].presentation.forcedTextForeground)
        assertEquals(entries.map(::label), labels(roots[0]))
        // A folder never listed is not asked for.
        assertEquals(listOf(AutoJs6Bundle.message("remotefs.tree.disconnected")), labels(entry(entries, "zoo")))
        assertEquals(0, devices.listRequests("$dir/zoo"))
        // Nothing can be dropped on it.
        val local = localFile("a.js", "1")
        assertFalse(roots[0].canDrop(arrayOf(DefaultMutableTreeNode(fileNode(local)))))
    }

    fun testDeviceFileActionsOnProjectViewSelection() {
        connect()
        val machine = machine()
        val working = working()
        val entries = listed(working, dir)
        val lib = entry(entries, "lib")
        val main = entry(entries, "main.js")
        val local = localFile("local.js", "1")

        // The group of the context menu shows for device rows only.
        val menu = ActionManager.getInstance().getAction(GROUP_ID) as ProjectViewDeviceFilesGroup
        val popup = ActionManager.getInstance().getAction(IdeActions.GROUP_PROJECT_VIEW_POPUP) as DefaultActionGroup
        val ids = popup.childActionsOrStubs.map { ActionManager.getInstance().getId(it) ?: it.javaClass.name }
        assertTrue(ids.take(5).toString(), GROUP_ID in ids)
        assertTrue(enabled(menu, main))
        assertTrue(enabled(menu, lib, main))
        assertTrue(enabled(menu, machine))
        assertTrue(enabled(menu, group()))
        assertFalse(enabled(menu))
        assertFalse(enabled(menu, main, fileNode(local)))
        assertFalse(enabled(menu, fileNode(local)))
        // Node values work as well as nodes (the Project view may give either).
        assertTrue(enabled(menu, main.value))

        // What the selection stands for (T122).
        assertEquals(listOf(RemoteFileRef(DEVICE, "$dir/main.js", false, size = 8)), DeviceProjectView.selectedRefs(arrayOf(main)))
        assertEquals(listOf(RemoteFileRef(DEVICE, dir, true, isRoot = true)), DeviceProjectView.selectedRefs(arrayOf(working)))
        assertEmpty(DeviceProjectView.selectedRefs(arrayOf(main, machine)))
        assertEquals(DEVICE, DeviceProjectView.selectedDeviceId(arrayOf(machine)))

        assertTrue(enabled(RenameDeviceFileAction(), main))
        assertFalse(enabled(RenameDeviceFileAction(), working))
        assertFalse(enabled(RenameDeviceFileAction(), lib, main))
        assertTrue(enabled(DeleteDeviceFileAction(), lib, main))
        assertFalse(enabled(DeleteDeviceFileAction(), working))
        assertTrue(enabled(RunDeviceFileAction(), main))
        assertFalse(enabled(RunDeviceFileAction(), lib))
        assertTrue(enabled(NewDeviceFileAction(), lib))
        assertTrue(enabled(NewDeviceFileAction(), main))
        assertTrue(enabled(UploadFilesAction(), working))
        assertFalse(enabled(UploadFilesAction(), machine))
        assertTrue(enabled(DownloadDeviceFilesAction(), lib, main))
        assertTrue(enabled(DownloadAsProjectAction(), lib))
        assertFalse(enabled(DownloadAsProjectAction(), main))
        assertTrue(enabled(CopyDevicePathAction(), working, main))
        assertFalse(enabled(CopyDevicePathAction(), machine))
        assertTrue(enabled(RefreshDeviceFilesAction(), machine))
    }

    fun testDropLocalFilesOnDeviceFolders() {
        connect()
        val entries = listed(working(), dir)
        val lib = entry(entries, "lib")
        val main = entry(entries, "main.js")
        val a = localFile("drop/a.js", "a")
        localFile("drop/sub/b.js", "b")
        val folder = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve("drop"))!!
        val folderNode = PsiDirectoryNode(project, PsiManager.getInstance(project).findDirectory(folder)!!, ViewSettings.DEFAULT)

        // Local files and folders of the Project view; nothing when a device row is dragged along.
        val sources = arrayOf(DefaultMutableTreeNode(fileNode(a)), DefaultMutableTreeNode(folderNode))
        assertEquals(listOf(Path.of(a.path), Path.of(folder.path)), DeviceDropNode.localPaths(sources))
        assertEmpty(DeviceDropNode.localPaths(arrayOf(DefaultMutableTreeNode(fileNode(a)), DefaultMutableTreeNode(main))))
        assertEmpty(DeviceDropNode.localPaths(arrayOf(DefaultMutableTreeNode(fileNode(LightVirtualFile("x.js", ""))))))
        assertTrue(lib.canDrop(sources))
        assertFalse(lib.canDrop(arrayOf(DefaultMutableTreeNode(main))))

        // Dropped on a folder: into it; dropped on a file: into its folder.
        lib.drop(arrayOf(DefaultMutableTreeNode(folderNode)), SimpleDataContext.getProjectContext(project))
        waitUntil("the folder to be uploaded") { fake.fs.exists("$dir/lib/drop/sub/b.js") }
        assertEquals("a", fake.fs.readText("$dir/lib/drop/a.js"))
        main.drop(arrayOf(DefaultMutableTreeNode(fileNode(a))), SimpleDataContext.getProjectContext(project))
        waitUntil("the file to be uploaded") { fake.fs.exists("$dir/a.js") }
        assertEquals("a", fake.fs.readText("$dir/a.js"))
    }

    /** A file in the local file system (the light test project's files are in memory). */
    private fun localFile(relative: String, text: String): VirtualFile {
        val path = root.resolve(relative)
        Files.createDirectories(path.parent)
        Files.writeString(path, text)
        return LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)!!
    }

    private fun fileNode(file: VirtualFile): AbstractTreeNode<*> = PsiFileNode(project, PsiManager.getInstance(project).findFile(file)!!, ViewSettings.DEFAULT)

    /** Whether [action] is enabled (and visible, for the menu group) for the Project view selection [items]. */
    private fun enabled(action: AnAction, vararg items: Any): Boolean {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(PlatformCoreDataKeys.SELECTED_ITEMS, arrayOf(*items))
            .build()
        val event = TestActionEvent.createTestEvent(action, context)
        action.update(event)
        return event.presentation.isEnabled && event.presentation.isVisible
    }

    private companion object {
        const val DEVICE = "view-1"
        const val NAME = "View Phone"
        const val GROUP_ID = "AutoJs6.ProjectViewDeviceFiles"
    }
}
