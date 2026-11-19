package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.intellij.lang.javascript.library.JSSyntheticLibraryProvider
import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import javax.swing.Icon

/**
 * Makes the plugin's copy of `@sm003/autojs6-dts` a library of the projects that mount it (P6.4, D17): JavaScript
 * completion and type checks read the `.d.ts` files of project libraries. Other projects and IDEs without JavaScript
 * support see nothing; this provider is registered with the JavaScript plugin only (`autojs6-javascript.xml`).
 * [JSSyntheticLibraryProvider] puts its roots into the resolve scope of JavaScript files (`JSLibraryMappings`).
 */
class DeclarationsLibraryProvider : AdditionalLibraryRootsProvider(), JSSyntheticLibraryProvider {

    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> {
        if (project.isDisposed) return emptyList()
        val (root, copy) = ProjectDeclarations.getInstance(project).libraryRoot() ?: return emptyList()
        return listOf(DeclarationsLibrary(root, copy.version))
    }

    override fun getRootsToWatch(project: Project): Collection<VirtualFile> {
        if (project.isDisposed) return emptyList()
        return ProjectDeclarations.getInstance(project).libraryRoot()?.let { listOf(it.first) } ?: emptyList()
    }
}

/** "AutoJs6 declarations 4.87.0" under External Libraries. */
class DeclarationsLibrary(private val root: VirtualFile, val version: String) : SyntheticLibrary(), ItemPresentation {

    override fun getSourceRoots(): Collection<VirtualFile> = listOf(root)

    override fun getPresentableText(): String = "${DeclarationsPackage.NAME} $version"

    override fun getIcon(unused: Boolean): Icon = AutoJs6Icons.AutoJs6

    override fun equals(other: Any?): Boolean = other is DeclarationsLibrary && other.root == root && other.version == version

    override fun hashCode(): Int = root.hashCode() * 31 + version.hashCode()
}
