package io.github.supermonster003.autojs6.jetbrains.log

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import org.jetbrains.annotations.TestOnly

/**
 * The mapping table of log hyperlinks (P3.5, D9): files run recently from this project, project directories run or
 * synchronized recently, and the names AutoJs6 reported for them (`script` events, `$remote/main.js`). [resolve] turns
 * a path from a log line into a local file: an existing local path as is, then the recent files (longest common path
 * suffix, newest first), then the roots (recent project directories, then the content roots of the project).
 *
 * Run actions call [rememberFile] / [rememberProject]; P4 (project sync) may add its sync roots with [rememberProject].
 */
@Service(Service.Level.PROJECT)
class AutoJs6LogSources(private val project: Project) {

    private val lock = Any()
    private val files = ArrayDeque<VirtualFile>()
    private val projects = ArrayDeque<VirtualFile>()
    private val remoteNames = LinkedHashMap<String, VirtualFile>()

    /** A file was just run (or saved) from this project. */
    fun rememberFile(file: VirtualFile) {
        synchronized(lock) { pushFront(files, file, MAX_FILES) }
    }

    /** A project directory was just run or synchronized. */
    fun rememberProject(dir: VirtualFile) {
        synchronized(lock) { pushFront(projects, dir, MAX_PROJECTS) }
    }

    /** AutoJs6 named the script with local id [file] [remoteName] (`name` of a `script` event). */
    fun rememberRemoteName(remoteName: String, file: VirtualFile) {
        synchronized(lock) {
            remoteNames.remove(remoteName)
            remoteNames[remoteName] = file
            while (remoteNames.size > MAX_FILES) remoteNames.remove(remoteNames.keys.first())
        }
    }

    /** Forgets everything (tests: the light test project is shared by the test classes). */
    @TestOnly
    fun clear() {
        synchronized(lock) {
            files.clear()
            projects.clear()
            remoteNames.clear()
        }
    }

    val recentFiles: List<VirtualFile> get() = synchronized(lock) { files.filter { it.isValid } }

    val recentProjects: List<VirtualFile> get() = synchronized(lock) { projects.filter { it.isValid } }

    fun resolve(path: String): VirtualFile? {
        localFile(path)?.let { return it }
        val segments = LogLocations.segments(path)
        if (segments.isEmpty()) return null
        val (named, recent, recentDirs) = synchronized(lock) {
            Triple(remoteNames[path.replace('\\', '/')], files.toList(), projects.toList())
        }
        named?.takeIf { it.isValid }?.let { return it }

        var best: VirtualFile? = null
        var bestLength = 0
        for (file in recent) {
            if (!file.isValid) continue
            val length = LogLocations.matchLength(file.path.split('/'), segments, SystemInfo.isWindows || SystemInfo.isMac)
            if (length > bestLength) {
                best = file
                bestLength = length
            }
        }
        if (best != null) return best

        val roots = LinkedHashSet<VirtualFile>()
        recentDirs.filterTo(roots) { it.isValid && it.isDirectory }
        ProjectRootManager.getInstance(project).contentRoots.filterTo(roots) { it.isDirectory }
        project.guessProjectDir()?.let { roots.add(it) }
        for (count in segments.size downTo 1) {
            val tail = segments.takeLast(count).joinToString("/")
            for (root in roots) {
                root.findFileByRelativePath(tail)?.takeIf { !it.isDirectory }?.let { return it }
            }
        }
        return null
    }

    private fun localFile(path: String): VirtualFile? {
        val trimmed = path.trim()
        val absolute = WINDOWS_ABSOLUTE.matches(trimmed) || (!SystemInfo.isWindows && trimmed.startsWith("/"))
        if (!absolute) return null
        return LocalFileSystem.getInstance().findFileByPath(trimmed.replace('\\', '/'))?.takeIf { !it.isDirectory }
    }

    private fun pushFront(queue: ArrayDeque<VirtualFile>, file: VirtualFile, max: Int) {
        queue.remove(file)
        queue.addFirst(file)
        while (queue.size > max) queue.removeLast()
    }

    companion object {
        private const val MAX_FILES = 50
        private const val MAX_PROJECTS = 10
        private val WINDOWS_ABSOLUTE = Regex("""^[A-Za-z]:[\\/].*""")

        fun getInstance(project: Project): AutoJs6LogSources = project.getService(AutoJs6LogSources::class.java)
    }
}
