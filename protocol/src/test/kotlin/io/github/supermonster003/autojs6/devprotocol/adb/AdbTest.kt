package io.github.supermonster003.autojs6.devprotocol.adb

import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** P2.4: `adb devices -l` parsing, candidate order (T13), forward hooks and the platform-tools installation (D11). */
class AdbTest {

    private val listing = """
        * daemon not running; starting now at tcp:5037
        * daemon started successfully
        List of devices attached
        QV710AF65F             device usb:1-4 product:XQ-AT72 model:XQ_AT72 device:XQ-AT72 transport_id:1
        emulator-5554          offline transport_id:2
        R5CT1234               unauthorized usb:1-3 transport_id:3
        0123456789ABCDEF       no permissions (user in plugdev group; are your udev rules wrong?); see [http://developer.android.com/tools/device.html] usb:1-2 transport_id:4
        192.168.1.8:5555       device product:alioth model:M2012K11AC device:alioth transport_id:5

    """.trimIndent()

    @Test
    fun parsesDeviceListWithAllLineEndings() {
        for (separator in listOf("\n", "\r\n", "\r")) {
            val devices = AdbDevice.parseList(listing.replace("\n", separator))
            assertEquals(listOf("QV710AF65F", "emulator-5554", "R5CT1234", "0123456789ABCDEF", "192.168.1.8:5555"), devices.map { it.serial }, "separator ${separator.length}")
            assertEquals(listOf("device", "offline", "unauthorized", "no permissions", "device"), devices.map { it.state })
            val first = devices.first()
            assertEquals("XQ_AT72", first.model)
            assertEquals("XQ-AT72", first.product)
            assertEquals("1", first.transportId)
            assertTrue(first.isOnline)
            assertFalse(devices[2].isOnline)
        }
    }

    @Test
    fun displayNameUsesBrandAndModel() {
        val device = AdbDevice.parseLine("QV710AF65F device usb:1-4 product:XQ-AT72 model:XQ_AT72 device:XQ-AT72")!!.copy(brand = "Sony")
        assertEquals("Sony XQ AT72 (QV710AF65F)", device.displayName)
        assertEquals("emulator-5554", AdbDevice.parseLine("emulator-5554 offline")!!.displayName)
        assertNull(AdbDevice.parseLine("List of devices attached"))
        assertNull(AdbDevice.parseLine(""))
    }

    @Test
    fun candidatesFollowTheOrderOfT13(@TempDir dir: File) {
        val configured = File(dir, "custom").apply { mkdirs() }
        File(configured, "adb.exe").writeText("")
        val pathA = File(dir, "pathA").apply { mkdirs() }
        val env = mapOf(
            "PATH" to "${pathA.path};${dir.path}\\pathB",
            "ANDROID_HOME" to File(dir, "home").path,
            "ANDROID_SDK_ROOT" to File(dir, "root").path,
            "LOCALAPPDATA" to File(dir, "local").path,
        )
        val locator = AdbLocator(
            configuredPath = { configured.path },
            ideSdkRoots = { listOf(File(dir, "ide")) },
            downloadRoot = { File(dir, "download") },
            environment = { env[it] },
            osName = "Windows 11",
            userHome = dir.path,
        )
        // A configured directory resolves to the adb inside it.
        assertEquals(File(configured, "adb.exe"), locator.configuredCandidate())
        val list = locator.candidates()
        assertEquals(
            listOf(
                AdbSource.SETTINGS, AdbSource.PATH, AdbSource.PATH, AdbSource.ANDROID_HOME, AdbSource.ANDROID_SDK_ROOT,
                AdbSource.IDE_SDK, AdbSource.COMMON_DIRECTORY, AdbSource.DOWNLOADED,
            ),
            list.map { it.source },
        )
        assertEquals(File(File(dir, "home"), "platform-tools/adb.exe"), list[3].file)
        assertEquals(File(File(dir, "download"), "platform-tools/adb.exe"), list.last().file)
        assertTrue(list.all { it.file.name == "adb.exe" })
    }

    @Test
    fun linuxCandidatesAndDuplicates(@TempDir dir: File) {
        val sdk = File(dir, "sdk")
        val locator = AdbLocator(environment = { mapOf("PATH" to "/usr/bin:/usr/bin", "ANDROID_HOME" to sdk.path, "ANDROID_SDK_ROOT" to sdk.path)[it] }, osName = "Linux", userHome = "/home/me")
        val files = locator.candidates().map { it.file.path.replace('\\', '/') }
        assertEquals(files.distinct(), files)
        assertTrue(files.first().endsWith("/usr/bin/adb"))
        assertEquals(1, files.count { it == File(sdk, "platform-tools/adb").path.replace(File.separatorChar, '/') })
        assertNull(locator.configuredCandidate())
    }

    @Test
    fun executableProbesCandidatesAndCaches(@TempDir dir: File) {
        val os = System.getProperty("os.name")
        val name = AdbLocator(osName = os).executableName
        val broken = File(dir, "a/$name").apply { parentFile.mkdirs(); writeText("") }
        val working = File(dir, "b/$name").apply { parentFile.mkdirs(); writeText("") }
        val runner = RecordingRunner { command ->
            if (command[0] == working.path && command[1] == "version") ok("Android Debug Bridge version 1.0.41\nVersion 35.0.2-12147458\n") else fail("not adb")
        }
        val path = listOf(File(dir, "missing").path, broken.parent, working.parent).joinToString(File.pathSeparator)
        val adb = Adb(AdbLocator(environment = { mapOf("PATH" to path)[it] }, osName = os, userHome = dir.path), runner)
        val executable = adb.executable()
        assertEquals(working, executable.file)
        assertEquals(AdbSource.PATH, executable.source)
        assertEquals("Android Debug Bridge version 1.0.41", executable.version)
        val probes = runner.commands.size
        adb.executable()
        assertEquals(probes, runner.commands.size, "cached")
        adb.invalidate()
        assertThrows(AdbNotFoundException::class.java) { Adb(AdbLocator(environment = { null }, osName = "Linux", userHome = dir.path), runner).executable() }
    }

    @Test
    fun forwardHooksPrepareAndCleanUp(@TempDir dir: File) {
        val adbFile = File(dir, "adb").apply { writeText("") }
        val runner = RecordingRunner { command ->
            when (command.drop(1).joinToString(" ")) {
                "version" -> ok("Android Debug Bridge version 1.0.41")
                "devices -l" -> ok("List of devices attached\nSERIAL1 device model:A\nSERIAL2 unauthorized\n")
                else -> ok("")
            }
        }
        val adb = Adb(AdbLocator(configuredPath = { adbFile.path }, environment = { null }, osName = "Linux"), runner)
        val hooks = AdbForwardHooks(adb, devicePort = { 7347 }, freePort = { 45678 })
        val target = ConnectionTarget.adb("SERIAL1", "A")
        assertEquals(Endpoint("127.0.0.1", 45678), hooks.prepare(target))
        assertTrue(runner.commands.any { it.drop(1) == listOf("-s", "SERIAL1", "forward", "tcp:45678", "tcp:7347") })
        hooks.cleanup(target, Endpoint("127.0.0.1", 45678))
        assertTrue(runner.commands.any { it.drop(1) == listOf("-s", "SERIAL1", "forward", "--remove", "tcp:45678") })
        val unauthorized = assertThrows(AdbDeviceUnavailableException::class.java) { hooks.prepare(ConnectionTarget.adb("SERIAL2")) }
        assertEquals("unauthorized", unauthorized.state)
        assertNull(assertThrows(AdbDeviceUnavailableException::class.java) { hooks.prepare(ConnectionTarget.adb("GONE")) }.state)
        // LAN targets pass through unchanged.
        val lan = ConnectionTarget.lan("192.168.1.8")
        assertEquals(lan.endpoint, hooks.prepare(lan))
    }

    /** T315: the forward to the preferred local port (9229) never takes it over from another forward or program. */
    @Test
    fun forwardIfFreeNeverRebinds(@TempDir dir: File) {
        val adbFile = File(dir, "adb").apply { writeText("") }
        val runner = RecordingRunner { command ->
            when (command.drop(1).joinToString(" ")) {
                "version" -> ok("Android Debug Bridge version 1.0.41")
                "-s SERIAL1 forward --no-rebind tcp:9229 tcp:8348" -> ok("")
                else -> fail("adb: error: cannot bind listener: cannot bind to 127.0.0.1:9229")
            }
        }
        val adb = Adb(AdbLocator(configuredPath = { adbFile.path }, environment = { null }, osName = "Linux"), runner)
        assertTrue(adb.forwardIfFree("SERIAL1", 9229, 8348))
        assertFalse(adb.forwardIfFree("SERIAL2", 9229, 8348))
        val forwards = runner.commands.filter { "forward" in it }
        assertEquals(2, forwards.size)
        assertTrue(forwards.all { it.drop(1).take(4).drop(2) == listOf("forward", "--no-rebind") }, "commands: $forwards")
        assertFalse(adb.forwardIfFree("SERIAL1", 0, 8348))
        assertEquals(2, runner.commands.count { "forward" in it })
    }

    @Test
    fun installsPlatformToolsAndRejectsBrokenArchives(@TempDir dir: File) {
        val zip = File(dir, "pt.zip")
        writeZip(zip, mapOf("platform-tools/adb.exe" to "binary", "platform-tools/AdbWinApi.dll" to "dll", "platform-tools/lib64/libc++.so" to "so"))
        val root = File(dir, "autojs6")
        val adb = PlatformTools.install(zip, root, "adb.exe")
        assertEquals(File(root, "platform-tools/adb.exe"), adb)
        assertEquals("binary", adb.readText())
        assertTrue(File(root, "platform-tools/lib64/libc++.so").isFile)
        // Reinstalling replaces the old copy.
        writeZip(zip, mapOf("platform-tools/adb.exe" to "new"))
        PlatformTools.install(zip, root, "adb.exe")
        assertEquals("new", adb.readText())
        assertFalse(File(root, "platform-tools/AdbWinApi.dll").exists())
        // A truncated download fails and keeps the installed copy.
        val truncated = File(dir, "truncated.zip").apply { writeBytes(zip.readBytes().copyOf(zip.length().toInt() / 2)) }
        assertThrows(PlatformToolsArchiveException::class.java) { PlatformTools.install(truncated, root, "adb.exe") }
        assertEquals("new", adb.readText())
        // An archive without adb, and one with an entry outside the target directory.
        writeZip(zip, mapOf("platform-tools/fastboot.exe" to "x"))
        assertThrows(PlatformToolsArchiveException::class.java) { PlatformTools.install(zip, root, "adb.exe") }
        writeZip(zip, mapOf("../evil.txt" to "x", "platform-tools/adb.exe" to "x"))
        assertThrows(PlatformToolsArchiveException::class.java) { PlatformTools.install(zip, root, "adb.exe") }
        assertFalse(File(dir, "evil.txt").exists())
        assertEquals(listOf("platform-tools"), root.list()!!.toList(), "no staging directories left")
        assertTrue(PlatformTools.uninstall(root))
        assertFalse(adb.exists())
    }

    @Test
    fun downloadUrls() {
        assertEquals("windows", PlatformTools.platform("Windows 11"))
        assertEquals("darwin", PlatformTools.platform("Mac OS X"))
        assertEquals("linux", PlatformTools.platform("Linux"))
        assertEquals("https://dl.google.com/android/repository/platform-tools-latest-darwin.zip", PlatformTools.downloadUrl("darwin"))
    }

    private fun writeZip(file: File, entries: Map<String, String>) {
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, text) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
                out.closeEntry()
            }
        }
    }

    private class RecordingRunner(private val answer: (List<String>) -> ProcessResult) : ProcessRunner {
        val commands = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
        override fun run(command: List<String>, timeoutMillis: Long): ProcessResult {
            commands.add(command)
            return answer(command)
        }
    }

    private fun ok(stdout: String) = ProcessResult(emptyList(), 0, stdout, "", false)
    private fun fail(stderr: String) = ProcessResult(emptyList(), 1, "", stderr, false)
}
