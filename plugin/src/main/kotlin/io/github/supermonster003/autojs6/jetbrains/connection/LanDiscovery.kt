package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.openapi.diagnostic.Logger
import com.intellij.util.concurrency.AppExecutorUtil
import io.github.supermonster003.autojs6.devprotocol.discovery.DiscoveredDevice
import io.github.supermonster003.autojs6.devprotocol.discovery.DiscoveryRegistry
import io.github.supermonster003.autojs6.devprotocol.net.LocalInterfaces
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

/**
 * Browses `_autojs6._tcp` on the LAN while the LAN connect dialog is open (P2.5, T14). One JmDNS instance per IPv4
 * interface, like the extension's one socket per interface: on Windows a single socket sends its multicast through one
 * (often virtual) adapter only. Failures (no multicast, sandboxed network) just leave the list empty.
 * Start and stop run on a pooled thread; [onChange] is called on JmDNS threads.
 */
class LanDiscovery(private val onChange: (List<DiscoveredDevice>) -> Unit) {

    private val registry = DiscoveryRegistry()
    private val instances = CopyOnWriteArrayList<JmDNS>()

    @Volatile
    private var stopped = false

    fun start() {
        AppExecutorUtil.getAppExecutorService().execute {
            val addresses = LocalInterfaces.list().map { it.address }
            for (address in addresses) {
                if (stopped) break
                try {
                    val jmdns = JmDNS.create(InetAddress.getByName(address), "autojs6-ide")
                    instances.add(jmdns)
                    jmdns.addServiceListener(DiscoveredDevice.SERVICE_TYPE, Listener(address))
                } catch (e: Exception) {
                    LOG.debug("mDNS unavailable on $address: ${e.message}")
                }
            }
            if (stopped) closeAll()
        }
    }

    fun list(): List<DiscoveredDevice> = registry.list()

    fun stop() {
        stopped = true
        AppExecutorUtil.getAppExecutorService().execute { closeAll() }
    }

    private fun closeAll() {
        for (jmdns in instances.toList()) {
            instances.remove(jmdns)
            try {
                jmdns.close()
            } catch (e: Exception) {
                LOG.debug("cannot close an mDNS instance: ${e.message}")
            }
        }
    }

    private inner class Listener(private val address: String) : ServiceListener {
        override fun serviceAdded(event: ServiceEvent) {
            // Ask for SRV, TXT and A; the answer arrives in serviceResolved.
            event.dns.requestServiceInfo(event.type, event.name)
        }

        override fun serviceRemoved(event: ServiceEvent) {
            if (registry.down(event.info?.qualifiedName?.lowercase() ?: "${event.name}.${event.type}".lowercase())) onChange(registry.list())
        }

        override fun serviceResolved(event: ServiceEvent) {
            val info = event.info ?: return
            val txt = info.propertyNames.toList().associateWith { info.getPropertyString(it) }
            val device = DiscoveredDevice.fromService(
                instanceName = info.name,
                ipv4Addresses = info.inet4Addresses.map { it.hostAddress },
                port = info.port,
                txt = txt,
                key = info.qualifiedName.lowercase(),
            ) ?: return
            if (stopped) return
            LOG.debug("mDNS ($address): ${device.name} at ${device.host}:${device.port}")
            if (registry.up(device)) onChange(registry.list())
        }
    }

    companion object {
        private val LOG = Logger.getInstance(LanDiscovery::class.java)
    }
}
