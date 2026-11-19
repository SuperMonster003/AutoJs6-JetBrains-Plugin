package io.github.supermonster003.autojs6.devprotocol.adb

import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.connection.TargetHooks
import java.net.InetAddress
import java.net.ServerSocket

/**
 * Prepares ADB targets (AutoJs6 server mode over USB): checks that the device is online, forwards a free local port to
 * the device port (`adb forward tcp:<free> tcp:7347`) before every attempt and removes the forward when the connection
 * ends (VSCode extension `createAdbTarget`). Other targets pass through [delegate].
 */
class AdbForwardHooks(
    private val adb: Adb,
    /** Port of AutoJs6 server mode on the device (settings, default 7347). */
    private val devicePort: () -> Int,
    private val delegate: TargetHooks = TargetHooks.NONE,
    private val freePort: () -> Int = ::findFreePort,
) : TargetHooks {

    override fun prepare(target: ConnectionTarget): Endpoint {
        if (target.type != ConnectionType.SERVER_ADB) return delegate.prepare(target)
        val serial = target.adbSerial!!
        // Fail fast (and cheaply) while the device is unplugged or unauthorized.
        val device = adb.listDevices(withBrand = false).firstOrNull { it.serial == serial } ?: throw AdbDeviceUnavailableException(serial, null)
        if (!device.isOnline) throw AdbDeviceUnavailableException(serial, device.state)
        val localPort = freePort()
        adb.forward(serial, localPort, devicePort())
        return Endpoint("127.0.0.1", localPort)
    }

    override fun cleanup(target: ConnectionTarget, endpoint: Endpoint) {
        if (target.type != ConnectionType.SERVER_ADB) return delegate.cleanup(target, endpoint)
        adb.removeForward(target.adbSerial!!, endpoint.port)
    }

    companion object {
        fun findFreePort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
    }
}
