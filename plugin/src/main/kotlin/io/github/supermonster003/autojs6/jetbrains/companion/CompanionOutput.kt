package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import javax.swing.JComponent

/**
 * The tab "Companion Pack" of `AutoJs6 Log` (P9.2, T162; the output panel "AutoJs6 Companion Pack" of the VSCode
 * extension): the commands, the stderr lines of the command line as they are and the summaries. The console lives as long
 * as the project; closing the tab keeps it, and the next output shows it again. [text] keeps what was printed (bounded)
 * for a console created later and for tests. Passwords never reach this class (T46).
 */
@Service(Service.Level.PROJECT)
class CompanionOutput(private val project: Project) : Disposable {

    enum class Kind(val type: ConsoleViewContentType) {
        NORMAL(ConsoleViewContentType.NORMAL_OUTPUT),
        STDERR(ConsoleViewContentType.LOG_INFO_OUTPUT),
        SYSTEM(ConsoleViewContentType.SYSTEM_OUTPUT),
        ERROR(ConsoleViewContentType.ERROR_OUTPUT),
    }

    private val history = StringBuilder()
    private val pending = ArrayList<Pair<String, Kind>>()

    /** EDT only. */
    private var console: ConsoleView? = null

    /** What was printed, at most [MAX_HISTORY] characters (the oldest are dropped). */
    val text: String get() = synchronized(history) { history.toString() }

    /** Prints [line] and a line break (any thread). */
    fun print(line: String, kind: Kind = Kind.NORMAL) {
        val text = line.trimEnd('\r', '\n') + "\n"
        synchronized(history) {
            history.append(text)
            if (history.length > MAX_HISTORY) history.delete(0, history.length - MAX_HISTORY)
            pending.add(text to kind)
        }
        ApplicationManager.getApplication().invokeLater({ flush() }, project.disposed)
    }

    /** Shows the tab (any thread). */
    fun show(focus: Boolean = false) {
        if (project.isDisposed || ApplicationManager.getApplication().isHeadlessEnvironment) return
        AutoJs6LogService.getInstance(project).showTab(TAB_KEY, AutoJs6Bundle.message("companion.tab"), { component() }, focus)
    }

    private fun component(): JComponent {
        console?.let { return it.component }
        val created = TextConsoleBuilderFactory.getInstance().createBuilder(project).apply { setViewer(true) }.console
        Disposer.register(this, created)
        console = created
        val snapshot = synchronized(history) { pending.clear(); history.toString() }
        created.print(snapshot, ConsoleViewContentType.NORMAL_OUTPUT)
        return created.component
    }

    private fun flush() {
        val lines = synchronized(history) { pending.toList().also { pending.clear() } }
        val target = console ?: return
        lines.forEach { (line, kind) -> target.print(line, kind.type) }
    }

    override fun dispose() {
        console = null
    }

    companion object {
        const val TAB_KEY: String = "companion"
        const val MAX_HISTORY: Int = 1 shl 20

        fun getInstance(project: Project): CompanionOutput = project.getService(CompanionOutput::class.java)
    }
}
