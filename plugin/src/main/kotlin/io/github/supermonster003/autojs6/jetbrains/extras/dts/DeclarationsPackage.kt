package io.github.supermonster003.autojs6.jetbrains.extras.dts

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64

/** A release of `@sm003/autojs6-dts` on npm: `integrity` is the `sha512-...` value of the registry. */
data class DeclarationsRelease(val version: String, val integrity: String, val tarball: String, val unpackedSize: Long? = null)

/**
 * The npm package `@sm003/autojs6-dts` (P6.4, D17, T18): where it lives on the registry, which parts the plugin unpacks,
 * and how releases are compared and checked.
 */
object DeclarationsPackage {

    const val NAME: String = "@sm003/autojs6-dts"

    /** Metadata of the newest release (`version`, `dist.tarball`, `dist.integrity`, `dist.unpackedSize`). */
    const val LATEST_URL: String = "https://registry.npmjs.org/@sm003/autojs6-dts/latest"

    /** Tarballs are only taken from the registry itself. */
    const val TARBALL_PREFIX: String = "https://registry.npmjs.org/@sm003/autojs6-dts/-/"

    /** The library root inside an unpacked copy: Rhino declarations, Android classes, bundled libraries. */
    const val ROOT: String = "declarations"

    /** Entry point of the declarations, relative to an unpacked copy (`types` of `package.json`). */
    const val ENTRY: String = "declarations/autojs6/index.d.ts"

    /** `node_modules/@sm003/autojs6-dts` of a project, relative to the folder holding `node_modules`. */
    const val NODE_MODULES_PATH: String = "node_modules/@sm003/autojs6-dts"

    fun tarballUrl(version: String): String = "${TARBALL_PREFIX}autojs6-dts-$version.tgz"

    private val VERSION = Regex("""\d{1,9}\.\d{1,9}\.\d{1,9}(-[0-9A-Za-z]+(\.[0-9A-Za-z]+)*)?""")

    /** A plain version number such as `4.87.0` or `4.88.0-beta.1`: versions name the folders of unpacked copies. */
    fun isValidVersion(version: String): Boolean = VERSION.matches(version)

    private val FILES = setOf("package.json", "LICENSE", "README.md", "declarations/android.d.ts", "declarations/libraries.d.ts")

    private val DIRS = listOf("declarations/autojs6/", "declarations/android/")

    /**
     * Whether a tarball entry is unpacked. The Node.js and Bun declarations, the docs and `jsconfig.json` are left out:
     * AutoJs6 scripts run on Rhino. [entry] may still carry the `package/` prefix of npm tarballs.
     */
    fun isNeeded(entry: String): Boolean {
        val name = entry.replace('\\', '/').trimEnd('/').let { if (it == "package") "" else it.removePrefix("package/") }
        if (name.isEmpty() || name == ROOT) return true
        return name in FILES || DIRS.any { name.startsWith(it) || "$name/" == it }
    }

    /** `sha512-<base64>` of [file], the form of `dist.integrity`. */
    fun integrityOf(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-512")
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return "sha512-" + Base64.getEncoder().encodeToString(digest.digest())
    }

    /** Throws when [file] is not the tarball of [release]. */
    fun checkIntegrity(file: Path, release: DeclarationsRelease) {
        val actual = integrityOf(file)
        if (actual != release.integrity) throw IOException("$NAME ${release.version}: integrity $actual, expected ${release.integrity}")
    }

    /**
     * Semantic version order: numeric parts first, then a release sorts after its pre-releases (`4.88.0-beta.1` <
     * `4.88.0`). Parts that are not numbers compare as text.
     */
    fun compareVersions(a: String, b: String): Int {
        val (mainA, preA) = split(a)
        val (mainB, preB) = split(b)
        val main = compareParts(mainA.split('.'), mainB.split('.'))
        if (main != 0) return main
        return when {
            preA == null && preB == null -> 0
            preA == null -> 1
            preB == null -> -1
            else -> compareParts(preA.split('.'), preB.split('.'))
        }
    }

    private fun split(version: String): Pair<String, String?> {
        val clean = version.trim().removePrefix("v").substringBefore('+')
        val dash = clean.indexOf('-')
        return if (dash < 0) clean to null else clean.substring(0, dash) to clean.substring(dash + 1)
    }

    private fun compareParts(a: List<String>, b: List<String>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i) ?: return -1
            val y = b.getOrNull(i) ?: return 1
            val nx = x.toLongOrNull()
            val ny = y.toLongOrNull()
            val result = when {
                nx != null && ny != null -> nx.compareTo(ny)
                nx != null -> -1
                ny != null -> 1
                else -> x.compareTo(y)
            }
            if (result != 0) return result
        }
        return 0
    }
}
