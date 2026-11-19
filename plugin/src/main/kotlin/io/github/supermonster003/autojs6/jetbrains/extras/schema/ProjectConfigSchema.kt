package io.github.supermonster003.autojs6.jetbrains.extras.schema

import com.intellij.DynamicBundle
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile
import com.jetbrains.jsonSchema.extension.JsonSchemaFileProvider
import com.jetbrains.jsonSchema.extension.JsonSchemaProviderFactory
import com.jetbrains.jsonSchema.extension.SchemaType
import com.jetbrains.jsonSchema.ide.JsonSchemaService
import com.jetbrains.jsonSchema.impl.JsonSchemaVersion
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.util.Locale

/**
 * JSON schema of an AutoJs6 `project.json` (P6.5, D9, T19): completion, documentation and checks of its keys, written
 * from the documentation's "project configuration" page. Only `project.json` files that the P4.1 model takes for an
 * AutoJs6 project get it. Descriptions follow the plugin's language: Simplified Chinese or English.
 */
class ProjectConfigSchemaProviderFactory : JsonSchemaProviderFactory, DumbAware {
    override fun getProviders(project: Project): List<JsonSchemaFileProvider> = listOf(ProjectConfigSchemaProvider)
}

object ProjectConfigSchemaProvider : JsonSchemaFileProvider {

    const val ENGLISH: String = "/schemas/autojs6-project.schema.json"
    const val SIMPLIFIED_CHINESE: String = "/schemas/autojs6-project.schema.zh_CN.json"

    override fun isAvailable(file: VirtualFile): Boolean = AutoJs6Projects.isProjectConfig(file)

    /** Identifies the schema in the IDE's caches; [getPresentableName] is the shown name. */
    override fun getName(): String = "autojs6-project"

    override fun getPresentableName(): String = AutoJs6Bundle.message("extras.schema.name")

    override fun getSchemaFile(): VirtualFile? = JsonSchemaProviderFactory.getResourceFile(ProjectConfigSchemaProvider::class.java, resourcePath())

    override fun getSchemaType(): SchemaType = SchemaType.embeddedSchema

    override fun getSchemaVersion(): JsonSchemaVersion = JsonSchemaVersion.SCHEMA_7

    /** The schema in the language of the plugin's texts (the AutoJs6 language setting, else the IDE's). */
    fun resourcePath(locale: Locale = AutoJs6Settings.instanceOrNull()?.explicitLocale() ?: DynamicBundle.getLocale()): String =
        if (locale.language == Locale.SIMPLIFIED_CHINESE.language && locale.country == Locale.SIMPLIFIED_CHINESE.country) SIMPLIFIED_CHINESE else ENGLISH
}

/** Reads the schema again in every open project when the plugin's language changes (P6.7). */
class ProjectConfigSchemaLanguageListener : AutoJs6Settings.Listener {
    override fun settingsChanged(old: AutoJs6Settings.SettingsState, new: AutoJs6Settings.SettingsState) {
        if (old.language == new.language) return
        for (project in ProjectManager.getInstance().openProjects) {
            if (!project.isDisposed) JsonSchemaService.Impl.get(project).reset()
        }
    }
}
