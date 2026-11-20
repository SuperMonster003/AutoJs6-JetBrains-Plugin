package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import javax.swing.Icon

/**
 * The companion pack `.aj6pack` (P9.2): a binary file (a ZIP archive), so the IDE does not open it in a text editor. Its
 * context menu has "Companion Pack" with "Inspect" and "Deploy to Devices" ([CompanionPopupGroup]).
 */
object CompanionPackFileType : FileType {

    const val EXTENSION: String = "aj6pack"

    override fun getName(): String = "AutoJs6 Companion Pack"

    override fun getDisplayName(): String = AutoJs6Bundle.message("companion.filetype.name")

    override fun getDescription(): String = AutoJs6Bundle.message("companion.filetype.description")

    override fun getDefaultExtension(): String = EXTENSION

    override fun getIcon(): Icon = AutoJs6Icons.CompanionPack

    override fun isBinary(): Boolean = true

    override fun isReadOnly(): Boolean = true

    override fun getCharset(file: VirtualFile, content: ByteArray): String? = null

    /** Whether [file] is a companion pack (by its extension, like the command line). */
    fun matches(file: VirtualFile?): Boolean = file != null && !file.isDirectory && file.extension.equals(EXTENSION, ignoreCase = true)
}
