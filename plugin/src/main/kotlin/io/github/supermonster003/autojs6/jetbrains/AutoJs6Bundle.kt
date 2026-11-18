package io.github.supermonster003.autojs6.jetbrains

import com.intellij.DynamicBundle
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.NonNls
import org.jetbrains.annotations.PropertyKey
import java.util.function.Supplier

@NonNls
private const val BUNDLE = "messages.AutoJs6Bundle"

/**
 * User-visible texts of the plugin (T16): `messages/AutoJs6Bundle.properties` (English) and
 * `messages/AutoJs6Bundle_zh_CN.properties` (Simplified Chinese), following the IDE language.
 * The explicit language setting (auto / en / zh-cn) is added with the settings page (P2.2, P6.7).
 */
object AutoJs6Bundle : DynamicBundle(AutoJs6Bundle::class.java, BUNDLE) {

    @JvmStatic
    @Nls
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): String =
        getMessage(key, *params)

    @JvmStatic
    fun lazyMessage(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): Supplier<@Nls String> =
        getLazyMessage(key, *params)
}
