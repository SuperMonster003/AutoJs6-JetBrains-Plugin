package io.github.supermonster003.autojs6.jetbrains

import com.intellij.DynamicBundle
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.NonNls
import org.jetbrains.annotations.PropertyKey
import java.text.MessageFormat
import java.util.Locale
import java.util.MissingResourceException
import java.util.ResourceBundle
import java.util.function.Supplier

@NonNls
private const val BUNDLE = "messages.AutoJs6Bundle"

/**
 * User-visible texts of the plugin (T16): `messages/AutoJs6Bundle.properties` (English) and
 * `messages/AutoJs6Bundle_zh_CN.properties` (Simplified Chinese). They follow the IDE language unless the language
 * setting (Settings > Tools > AutoJs6, `auto` / `en` / `zh-cn`) names one explicitly; texts that the platform reads from
 * plugin.xml (action names, tool window titles) always follow the IDE, like `autojs6.language` in the VSCode extension.
 */
object AutoJs6Bundle : DynamicBundle(AutoJs6Bundle::class.java, BUNDLE) {

    @JvmStatic
    @Nls
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): String {
        val locale = AutoJs6Settings.instanceOrNull()?.explicitLocale() ?: return getMessage(key, *params)
        return messageIn(locale, key, *params)
    }

    @JvmStatic
    fun lazyMessage(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): Supplier<@Nls String> =
        Supplier { message(key, *params) }

    /** [key] in the IDE language, ignoring the plugin's language setting (to name what "follow the IDE" means). */
    @JvmStatic
    @Nls
    fun ideMessage(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): String = getMessage(key, *params)

    /** [key] in [locale] (`Locale.ROOT` = English) regardless of the IDE language. */
    @JvmStatic
    @Nls
    fun messageIn(locale: Locale, @PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): String {
        val bundle = ResourceBundle.getBundle(
            BUNDLE, locale, AutoJs6Bundle::class.java.classLoader,
            ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES),
        )
        val pattern = try {
            bundle.getString(key)
        } catch (e: MissingResourceException) {
            return "!$key!"
        }
        return if (params.isEmpty()) pattern else MessageFormat(pattern, locale).format(params)
    }
}
