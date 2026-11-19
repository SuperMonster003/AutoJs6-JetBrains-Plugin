package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.intellij.openapi.progress.ProgressIndicator
import io.github.supermonster003.autojs6.jetbrains.TextConventions
import io.github.supermonster003.autojs6.jetbrains.extras.dts.DeclarationsStore.Origin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.util.Properties
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** P6.4 (D17, Q89): the plugin's copies of the declarations under the IDE system directory, and their update. */
class DeclarationsStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val base: Path get() = temp.root.toPath().resolve("autojs6-dts")

    @After
    fun resetHttp() = DeclarationsUpdater.setHttpForTests(null)

    private fun names(dir: Path): Set<String> = if (dir.isDirectory()) dir.listDirectoryEntries().map { it.name }.toSet() else emptySet()

    private fun tarball(name: String, entries: Map<String, String> = DeclarationsTestTarballs.ENTRIES): Path =
        DeclarationsTestTarballs.write(temp.root.toPath().resolve(name), entries)

    @Test
    fun theBuildBundlesTheVersionPinnedInGradleProperties() {
        val properties = Properties().apply { File(TextConventions.resourcesDir, "../../../../gradle.properties").reader().use { load(it) } }
        val bundled = DeclarationsStore(base).bundled
        assertNotNull("the build bundles the package (downloadDeclarations)", bundled)
        assertEquals(properties.getProperty("autojs6DtsVersion").trim(), bundled!!.version)
        assertEquals(properties.getProperty("autojs6DtsIntegrity").trim(), bundled.integrity)
        val copy = temp.root.toPath().resolve("bundled.tgz")
        val resource = DeclarationsStore::class.java.getResourceAsStream(DeclarationsStore.BUNDLED_TARBALL)
        assertNotNull(DeclarationsStore.BUNDLED_TARBALL, resource)
        resource!!.use { Files.copy(it, copy, StandardCopyOption.REPLACE_EXISTING) }
        DeclarationsPackage.checkIntegrity(copy, bundled)
    }

    @Test
    fun theBundledPackageIsUnpackedOnceWithItsRhinoPartsOnly() {
        val store = DeclarationsStore(base)
        assertNull(store.current())
        val copy = store.ensureBundled()
        assertNotNull(copy)
        assertEquals(store.bundled!!.version, copy!!.version)
        assertEquals(Origin.BUNDLED, copy.origin)
        val entry = copy.dir.resolve(DeclarationsPackage.ENTRY)
        assertTrue(Files.isRegularFile(entry))
        assertTrue(Files.isRegularFile(copy.root.resolve("autojs6/aj6-int-images.d.ts")))
        assertTrue(Files.isRegularFile(copy.root.resolve("autojs6/aj6-int-init.d.ts")))
        assertTrue(copy.root.resolve("android").isDirectory())
        assertFalse(copy.root.resolve("autojs6-node").exists())
        assertFalse(copy.root.resolve("autojs6-bun").exists())
        assertFalse(copy.dir.resolve("docs").exists())
        assertEquals(setOf(copy.version), names(base))
        val modified = Files.getLastModifiedTime(entry)
        assertEquals(copy, store.ensureBundled())
        assertEquals(copy, store.current())
        assertEquals(modified, Files.getLastModifiedTime(entry))
        assertEquals(setOf(copy.version), names(base))
    }

    @Test
    fun tarballsThatDoNotMatchAreRefusedWithoutLeftovers() {
        val store = DeclarationsStore(base)
        val tarball = tarball("a.tgz")
        assertThrows(IOException::class.java) {
            store.install(tarball, DeclarationsRelease("1.0.0", "sha512-AAAA", DeclarationsPackage.tarballUrl("1.0.0")), Origin.DOWNLOADED)
        }
        assertThrows(IOException::class.java) { store.install(tarball, DeclarationsTestTarballs.release(tarball, "../1.0.0"), Origin.DOWNLOADED) }
        val incomplete = tarball("b.tgz", DeclarationsTestTarballs.ENTRIES - "package/declarations/autojs6/index.d.ts")
        assertThrows(IOException::class.java) { store.install(incomplete, DeclarationsTestTarballs.release(incomplete, "1.0.0"), Origin.DOWNLOADED) }
        assertEquals(emptySet<String>(), names(base))
        assertFalse(temp.root.toPath().resolve("1.0.0").exists())
        assertNull(store.current())
    }

    @Test
    fun newerCopiesTakeOverAndOlderOnesGoExceptTheBundledVersion() {
        val store = DeclarationsStore(base)
        val bundled = store.bundled!!.version
        val tarball = tarball("a.tgz")
        val old = store.install(tarball, DeclarationsTestTarballs.release(tarball, "1.0.0"), Origin.DOWNLOADED)
        assertEquals(old, store.current())
        assertFalse(Files.exists(old.root.resolve("autojs6-node")))
        assertTrue(Files.exists(old.root.resolve("android/android-test.d.ts")))
        // Leftovers of interrupted runs, a download that may still be running, and a newer copy that was never completed.
        val hourAgo = FileTime.fromMillis(System.currentTimeMillis() - 60 * 60 * 1000L)
        Files.setLastModifiedTime(Files.createDirectories(base.resolve(".unpack-1")), hourAgo)
        Files.setLastModifiedTime(Files.writeString(base.resolve(".download-1.tgz"), "x"), hourAgo)
        Files.writeString(base.resolve(".download-2.tgz"), "x")
        Files.createDirectories(base.resolve("100.0.0/declarations/autojs6"))
        Files.writeString(base.resolve("100.0.0/" + DeclarationsPackage.ENTRY), "")
        store.install(tarball, DeclarationsTestTarballs.release(tarball, bundled), Origin.BUNDLED)
        assertEquals(listOf(bundled), store.copies().map { it.version })
        assertEquals(setOf(bundled, "100.0.0", ".download-2.tgz"), names(base))
        Files.delete(base.resolve(".download-2.tgz"))
        val newer = store.install(tarball, DeclarationsTestTarballs.release(tarball, "99.0.0"), Origin.DOWNLOADED)
        assertEquals(newer, store.current())
        assertEquals(listOf("99.0.0" to Origin.DOWNLOADED, bundled to Origin.BUNDLED), store.copies().map { it.version to it.origin })
        assertEquals(newer, store.ensureBundled())
        assertEquals("99.0.0", DeclarationsUpdater.installedVersion(store))
    }

    @Test
    fun updatesComeFromTheRegistryAndTheirTemporaryFilesAreRemoved() {
        val tarball = tarball("a.tgz")
        val release = DeclarationsTestTarballs.release(tarball, "99.0.0")
        val urls = mutableListOf<String>()
        DeclarationsUpdater.setHttpForTests(object : DeclarationsUpdater.Http {
            override fun readString(url: String, indicator: ProgressIndicator?): String {
                urls += url
                return """{"version": "99.0.0", "dist": {"tarball": "${release.tarball}", "integrity": "${release.integrity}"}}"""
            }

            override fun download(url: String, target: Path, indicator: ProgressIndicator?) {
                urls += url
                Files.copy(tarball, target, StandardCopyOption.REPLACE_EXISTING)
            }
        })
        val store = DeclarationsStore(base)
        assertEquals(store.bundled!!.version, DeclarationsUpdater.installedVersion(store))
        val latest = DeclarationsUpdater.fetchLatest(null)
        assertEquals(release, latest)
        val copy = DeclarationsUpdater.downloadAndInstall(latest, store, null)
        assertEquals(listOf(DeclarationsPackage.LATEST_URL, release.tarball), urls)
        assertEquals(Origin.DOWNLOADED, copy.origin)
        assertEquals(setOf("99.0.0"), names(base))
        assertThrows(IOException::class.java) {
            DeclarationsUpdater.downloadAndInstall(release.copy(version = "99.1.0", integrity = "sha512-AAAA"), store, null)
        }
        assertEquals(setOf("99.0.0"), names(base))
        assertEquals("99.0.0", DeclarationsUpdater.installedVersion(store))
    }
}
