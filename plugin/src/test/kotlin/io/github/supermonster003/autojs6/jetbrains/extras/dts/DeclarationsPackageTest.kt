package io.github.supermonster003.autojs6.jetbrains.extras.dts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files

/** P6.4 without an IDE: which parts of the npm package are unpacked, version order, and the registry's metadata. */
class DeclarationsPackageTest {

    @Test
    fun onlyTheRhinoDeclarationsAndTheirReferencesAreUnpacked() {
        for (entry in listOf(
            "package/", "package", "package/declarations/", "package/package.json", "package/LICENSE", "package/README.md",
            "package/declarations/autojs6/", "package/declarations/autojs6/index.d.ts", "package/declarations/autojs6/aj6-int-images.d.ts",
            "package/declarations/android.d.ts", "package/declarations/android/android-platform-35.d.ts", "package/declarations/libraries.d.ts",
            "declarations/autojs6/index.d.ts",
        )) {
            assertTrue(entry, DeclarationsPackage.isNeeded(entry))
        }
        for (entry in listOf(
            "package/declarations/autojs6-node/index.d.ts", "package/declarations/autojs6-bun/", "package/docs/README.md", "package/jsconfig.json",
            "package/declarations/runtime-declarations.json", "package/declarations/autojs6x/a.d.ts", "package/other/package.json",
        )) {
            assertFalse(entry, DeclarationsPackage.isNeeded(entry))
        }
    }

    @Test
    fun versionsCompareLikeSemver() {
        val ordered = listOf("4.9.0", "4.87.0-beta.1", "4.87.0-beta.2", "4.87.0", "4.87.1", "4.88.0", "10.0.0")
        for (i in ordered.indices) {
            for (j in ordered.indices) {
                assertEquals("${ordered[i]} vs ${ordered[j]}", i.compareTo(j).coerceIn(-1, 1), DeclarationsPackage.compareVersions(ordered[i], ordered[j]).coerceIn(-1, 1))
            }
        }
        assertEquals(0, DeclarationsPackage.compareVersions("v4.87.0", "4.87.0+build.5"))
    }

    @Test
    fun versionsNameFoldersSoOnlyPlainVersionsAreAccepted() {
        for (version in listOf("4.87.0", "4.88.0-beta.1", "10.0.0-rc1")) assertTrue(version, DeclarationsPackage.isValidVersion(version))
        for (version in listOf("", "4.87", "../4.87.0", "4.87.0/..", "4.87.0-", "4.87.0-a..b", "4.87.0 ", "v4.87.0", ".unpack-1")) {
            assertFalse(version, DeclarationsPackage.isValidVersion(version))
        }
    }

    @Test
    fun integrityIsTheSha512OfTheFile() {
        val file = Files.createTempFile("jb-p6-dts", ".bin")
        try {
            Files.writeString(file, "abc")
            // printf abc | openssl dgst -sha512 -binary | base64
            val expected = "sha512-3a81oZNherrMQXNJriBBMRLm+k6JqX6iCp7u5ktV05ohkpkqJ0/BqDa6PCOj/uu9RU1EI2Q86A4qmslPpUyknw=="
            assertEquals(expected, DeclarationsPackage.integrityOf(file))
            DeclarationsPackage.checkIntegrity(file, DeclarationsRelease("1.0.0", expected, DeclarationsPackage.tarballUrl("1.0.0")))
            assertThrows(IOException::class.java) {
                DeclarationsPackage.checkIntegrity(file, DeclarationsRelease("1.0.0", "sha512-AAAA", DeclarationsPackage.tarballUrl("1.0.0")))
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun latestMetadataOfTheRegistryIsRead() {
        val release = DeclarationsUpdater.parseLatest(latest())
        assertEquals("4.88.0", release.version)
        assertEquals("https://registry.npmjs.org/@sm003/autojs6-dts/-/autojs6-dts-4.88.0.tgz", release.tarball)
        assertEquals("sha512-abc", release.integrity)
        assertEquals(15_000_000L, release.unpackedSize)
        assertNull(DeclarationsUpdater.parseLatest(latest().replace(""""unpackedSize": 15000000""", """"fileCount": 1""")).unpackedSize)
    }

    @Test
    fun tarballsFromElsewhereAndOddValuesAreRefused() {
        val refused = listOf(
            latest().replace("https://registry.npmjs.org/@sm003/autojs6-dts/-/", "https://example.com/@sm003/autojs6-dts/-/"),
            latest().replace("https://registry.npmjs.org/@sm003/autojs6-dts/-/", "https://registry.npmjs.org/other/-/"),
            latest().replace("autojs6-dts-4.88.0.tgz", "autojs6-dts-4.88.0.zip"),
            latest().replace("sha512-abc", "sha1-abc"),
            latest().replace("\"4.88.0\"", "\"../../4.88.0\""),
            latest().replace("\"dist\"", "\"other\""),
            "[]",
            "not json",
        )
        for (json in refused) {
            assertThrows(json, IOException::class.java) { DeclarationsUpdater.parseLatest(json) }
        }
    }

    private fun latest(): String = """
        {
          "name": "@sm003/autojs6-dts",
          "version": "4.88.0",
          "types": "declarations/autojs6/index.d.ts",
          "dist": {
            "tarball": "https://registry.npmjs.org/@sm003/autojs6-dts/-/autojs6-dts-4.88.0.tgz",
            "integrity": "sha512-abc",
            "unpackedSize": 15000000
          }
        }
    """.trimIndent()
}
