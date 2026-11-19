package io.github.supermonster003.autojs6.jetbrains.extras.dts

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPOutputStream

/** Small npm-style tarballs (`package/...`) standing in for `@sm003/autojs6-dts` in the P6.4 tests. */
object DeclarationsTestTarballs {

    const val IMAGES: String = "package/declarations/autojs6/aj6-int-images.d.ts"

    val ENTRIES: Map<String, String> = linkedMapOf(
        "package/package.json" to """{"name": "@sm003/autojs6-dts", "version": "0.0.0", "types": "declarations/autojs6/index.d.ts"}""",
        "package/declarations/autojs6/index.d.ts" to """/// <reference path="./aj6-int-images.d.ts" />""",
        IMAGES to "declare let images: { requestScreenCapture(landscape?: boolean): boolean; captureScreen(): object; };",
        "package/declarations/android/android-test.d.ts" to "declare namespace android { }",
        "package/declarations/autojs6-node/index.d.ts" to "declare let nodeOnlyGlobal: number;",
        "package/docs/README.md" to "docs",
    )

    fun write(file: Path, entries: Map<String, String> = ENTRIES): Path {
        TarArchiveOutputStream(GZIPOutputStream(Files.newOutputStream(file))).use { tar ->
            for ((name, text) in entries) {
                val bytes = text.toByteArray(Charsets.UTF_8)
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return file
    }

    fun release(tarball: Path, version: String): DeclarationsRelease =
        DeclarationsRelease(version, DeclarationsPackage.integrityOf(tarball), DeclarationsPackage.tarballUrl(version))
}
