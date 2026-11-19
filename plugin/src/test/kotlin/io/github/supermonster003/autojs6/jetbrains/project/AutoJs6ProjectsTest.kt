package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.run.ScriptSources
import java.nio.file.Files
import java.nio.file.Path

/** The project model (P4.1, T130): parsing `project.json`, which project a file belongs to, errors, ignore. */
class AutoJs6ProjectsTest : BasePlatformTestCase() {

    private val tempDirs = ArrayList<Path>()

    override fun tearDown() {
        try {
            tempDirs.forEach { it.toFile().deleteRecursively() }
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun tempDir(): Path = Files.createTempDirectory("autojs6-project").toRealPath().also { tempDirs.add(it) }

    /** Writes [files] (relative path to text) below [root] and returns the refreshed VFS directory. */
    private fun tree(root: Path, vararg files: Pair<String, String>): VirtualFile {
        for ((relative, text) in files) {
            val file = root.resolve(relative)
            Files.createDirectories(file.parent)
            Files.writeString(file, text)
        }
        val dir = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root)!!
        VfsUtil.markDirtyAndRefresh(false, true, true, dir)
        return dir
    }

    private fun VirtualFile.child(relative: String): VirtualFile = findFileByRelativePath(relative)!!

    private fun resolveError(file: VirtualFile): InvalidProjectException = invalid { AutoJs6Projects.resolve(file) }

    private fun invalid(block: () -> Unit): InvalidProjectException {
        try {
            block()
        } catch (e: InvalidProjectException) {
            return e
        }
        throw AssertionError("No InvalidProjectException")
    }

    fun testResolvesTheDirectoryItsConfigAndNestedFiles() {
        val dir = tree(
            tempDir().resolve("demo"),
            "project.json" to """{"name": "Demo App", "main": "src/main.js", "packageName": "org.autojs.demo", "ignore": ["build"]}""",
            "src/main.js" to "toast(1)",
            "src/lib/util.js" to "module.exports = 1",
        )
        val fromDir = AutoJs6Projects.resolve(dir)
        assertEquals(dir, fromDir.dir)
        assertEquals("Demo App", fromDir.name)
        assertEquals("demo", fromDir.folderName)
        assertEquals("src/main.js", fromDir.config.main)
        assertEquals(dir.child("src/main.js"), fromDir.mainFile())
        assertEquals(listOf("build"), fromDir.config.ignore)
        assertEquals(ScriptSources.scriptId(dir), fromDir.id)
        assertEquals(dir.child("project.json"), fromDir.configFile)
        assertEquals(fromDir, AutoJs6Projects.resolve(dir.child("project.json")))
        assertEquals(fromDir, AutoJs6Projects.resolve(dir.child("src/lib/util.js")))
        assertEquals(fromDir, AutoJs6Projects.resolve(dir.child("src/lib")))
        assertEquals(fromDir, AutoJs6Projects.resolve(dir.toNioPath().resolve("src")))
        assertEquals("src/lib/util.js", fromDir.relativePath(dir.child("src/lib/util.js")))
        assertEquals("", fromDir.relativePath(dir))
        assertTrue(AutoJs6Projects.isProjectConfig(dir.child("project.json")))
        assertEquals(dir, AutoJs6Projects.projectDirOf(dir.child("src/main.js")))
        assertEquals("Demo App", AutoJs6Projects.projectName(dir))
    }

    fun testNameFallsBackToTheDirectoryAndDefaultsApply() {
        val dir = tree(tempDir().resolve("plain"), "project.json" to """{"versionCode": 3}""")
        val project = AutoJs6Projects.resolve(dir)
        assertEquals("plain", project.name)
        assertEquals("main.js", project.config.main)
        assertNull(project.mainFile())
        assertEquals("plain", AutoJs6Projects.projectName(dir))
    }

    fun testIgnoredFilesAndDirectoriesAreNotIncluded() {
        val dir = tree(
            tempDir().resolve("ignoring"),
            "project.json" to """{"main": "main.js", "ignore": ["build", "assets/big.bin", "/docs/"]}""",
            "main.js" to "",
            "build/out.js" to "",
            "assets/big.bin" to "x",
            "assets/small.png" to "x",
            "docs/readme.md" to "",
            "builder.js" to "",
        )
        val project = AutoJs6Projects.resolve(dir)
        assertTrue(project.includes(dir))
        assertTrue(project.includes(dir.child("main.js")))
        assertFalse(project.includes(dir.child("build")))
        assertFalse(project.includes(dir.child("build/out.js")))
        assertFalse(project.includes(dir.child("assets/big.bin")))
        assertTrue(project.includes(dir.child("assets/small.png")))
        assertFalse(project.includes(dir.child("docs/readme.md")))
        // An entry is a path, not a prefix of names.
        assertTrue(project.includes(dir.child("builder.js")))
        // Ignored files still belong to the project.
        assertEquals(project, AutoJs6Projects.resolve(dir.child("build/out.js")))
        // Outside the project.
        val other = tree(tempDir(), "other.js" to "")
        assertFalse(project.includes(other.child("other.js")))
    }

    fun testNestedProjectWins() {
        val root = tempDir()
        val outer = tree(root.resolve("outer"), "project.json" to """{"main": "main.js"}""", "inner/project.json" to """{"main": "a.js"}""", "inner/a.js" to "")
        assertEquals(outer.child("inner"), AutoJs6Projects.resolve(outer.child("inner/a.js")).dir)
        assertEquals(outer, AutoJs6Projects.resolve(outer).dir)
    }

    fun testBrokenConfigStopsTheSearch() {
        val outer = tree(
            tempDir().resolve("outer"),
            "project.json" to """{"main": "main.js"}""",
            "nested/project.json" to """{"main": "main.js",""",
            "nested/main.js" to "",
        )
        val error = resolveError(outer.child("nested/main.js"))
        assertEquals(InvalidProjectException.Kind.INVALID_CONFIG, error.kind)
        val config = outer.child("nested/project.json").presentableUrl
        assertTrue(error.message, error.message!!.startsWith(AutoJs6Bundle.message("project.error.invalid.config", config, "").trimEnd()))
        assertFalse(error.message, error.message!!.contains("MalformedJsonException"))
        assertNull(AutoJs6Projects.of(outer.child("nested/main.js")))
        assertFalse(AutoJs6Projects.isProjectConfig(outer.child("nested/project.json")))
        // The outer project itself is fine.
        assertEquals(outer, AutoJs6Projects.resolve(outer.child("project.json")).dir)
    }

    fun testConfigThatIsNotAnObject() {
        val dir = tree(tempDir().resolve("array"), "project.json" to "[1, 2]", "main.js" to "")
        val error = resolveError(dir.child("main.js"))
        assertEquals(InvalidProjectException.Kind.INVALID_CONFIG, error.kind)
        val expected = AutoJs6Bundle.message("project.error.invalid.config", dir.child("project.json").presentableUrl, AutoJs6Bundle.message("project.error.not.object"))
        assertEquals(expected, error.message)
    }

    fun testProjectFilesOfOtherToolsAreSkipped() {
        val root = tempDir()
        // An Nx library inside an AutoJs6 project: the AutoJs6 project around it counts.
        val outer = tree(
            root.resolve("app"),
            "project.json" to """{"main": "main.js"}""",
            "libs/ui/project.json" to """{"name": "ui", "sourceRoot": "libs/ui/src", "targets": {}}""",
            "libs/ui/index.js" to "",
        )
        assertEquals(outer, AutoJs6Projects.resolve(outer.child("libs/ui/index.js")).dir)
        assertFalse(AutoJs6Projects.isProjectConfig(outer.child("libs/ui/project.json")))
        assertNull(AutoJs6Projects.configOf(outer.child("libs/ui")))

        // Only an Nx project: the message says why the file does not count.
        val nx = tree(root.resolve("nx"), "project.json" to """{"name": "web", "targets": {}}""", "index.js" to "")
        val error = resolveError(nx.child("index.js"))
        assertEquals(InvalidProjectException.Kind.NOT_AUTOJS6, error.kind)
        val expected = AutoJs6Bundle.message("project.error.not.autojs6", nx.child("project.json").presentableUrl, AutoJs6Projects.KEYS.joinToString(", "))
        assertEquals(expected, error.message)
    }

    fun testNoProjectAndMissingPath() {
        val dir = tree(tempDir().resolve("loose"), "script.js" to "")
        val error = resolveError(dir.child("script.js"))
        assertEquals(InvalidProjectException.Kind.NO_CONFIG, error.kind)
        assertEquals(AutoJs6Bundle.message("project.error.no.config", dir.child("script.js").presentableUrl), error.message)
        assertNull(AutoJs6Projects.of(dir.child("script.js")))
        assertNull(AutoJs6Projects.of(null))

        val missing = dir.toNioPath().resolve("gone")
        val notFound = invalid { AutoJs6Projects.resolve(missing) }
        assertEquals(InvalidProjectException.Kind.MISSING, notFound.kind)
        assertTrue(notFound.message, notFound.message!!.contains("gone"))
    }

    fun testEditedConfigIsParsedAgain() {
        val dir = tree(tempDir().resolve("edited"), "project.json" to """{"name": "web", "targets": {}}""", "main.js" to "")
        assertNull(AutoJs6Projects.of(dir))
        val config = dir.child("project.json")
        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(config, """{"name": "Edited", "main": "main.js", "ignore": ["tmp"]}""") }
        val project = AutoJs6Projects.resolve(dir)
        assertEquals("Edited", project.name)
        assertEquals(listOf("tmp"), project.config.ignore)
        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(config, """{"name": "Edited",""") }
        assertEquals(InvalidProjectException.Kind.INVALID_CONFIG, resolveError(dir).kind)
    }
}
