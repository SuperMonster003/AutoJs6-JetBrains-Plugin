package io.github.supermonster003.autojs6.jetbrains.connection.ui

import com.intellij.ui.SimpleListCellRenderer
import javax.swing.JList

/**
 * List cell renderer from a text function and an optional tooltip. Replaces `SimpleListCellRenderer.create(...)`,
 * which 2026.3 schedules for removal; subclassing [SimpleListCellRenderer] stays supported.
 */
class TextListRenderer<T>(
    private val textOf: (T) -> String,
    private val tooltipOf: (T) -> String? = { null },
) : SimpleListCellRenderer<T>() {

    override fun customize(list: JList<out T>, value: T?, index: Int, selected: Boolean, hasFocus: Boolean) {
        text = value?.let(textOf).orEmpty()
        toolTipText = value?.let(tooltipOf)
    }
}
