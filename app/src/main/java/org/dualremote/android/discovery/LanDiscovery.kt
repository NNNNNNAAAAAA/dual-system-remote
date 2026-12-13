package org.dualremote.android.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.dualremote.android.core.FoundService
import org.dualremote.android.core.SystemKind
import java.net.Inet4Address

@Suppress("DEPRECATION")
internal class LanDiscovery(
    context: Context,
    private val onChange: (List<FoundService>) -> Unit
) {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val found = mutableMapOf<ServiceKey, FoundService>()
    private val pending = linkedMapOf<ServiceKey, NsdServiceInfo>()
    private val present = mutableSetOf<ServiceKey>()
    private var resolving = false
    private var generation = 0

    fun start() {
        if (listeners.isNotEmpty() || manager == null) return
        val current = generation
        val types = mapOf("_androidtvremote2._tcp" to SystemKind.TV, "_xbmc-jsonrpc-h._tcp" to SystemKind.KODI)
        for ((type, kind) in types) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    handler.post {
                        if (current == generation) {
                            listeners.remove(this)
                            runCatching { manager.stopServiceDiscovery(this) }
                        }
                    }
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onServiceFound(info: NsdServiceInfo) {
                    handler.post {
                        if (current == generation) {
                            val key = ServiceKey(kind, info.serviceName)
                            present.add(key)
                            pending[key] = info
                            resolveNext()
                        }
                    }
                }
                override fun onServiceLost(info: NsdServiceInfo) {
                    handler.post {
                        if (current == generation) {
                            val key = ServiceKey(kind, info.serviceName)
                            present.remove(key)
                            pending.remove(key)
                            if (found.remove(key) != null) publish()
                        }
                    }
                }
            }
            runCatching { manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onSuccess { listeners.add(listener) }
        }
    }

    fun stop() {
        generation++
        listeners.forEach { runCatching { manager?.stopServiceDiscovery(it) } }
        listeners.clear()
        pending.clear()
        present.clear()
        found.clear()
        publish()
    }

    private fun resolveNext() {
        if (resolving || manager == null) return
        val (key, info) = pending.entries.firstOrNull() ?: return
        pending.remove(key)
        resolving = true
        val current = generation
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = complete(null)
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) = complete(serviceInfo)
            private fun complete(result: NsdServiceInfo?) {
                handler.post {
                    resolving = false
                    if (current == generation && key in present && result != null) {
                        val addresses = if (Build.VERSION.SDK_INT >= 34) result.hostAddresses else listOfNotNull(result.host)
                        val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
                        address?.hostAddress?.let { host ->
                            found[key] = FoundService(key.kind, key.name, host, result.port)
                            publish()
                        }
                    }
                    resolveNext()
                }
            }
        }
        try {
            manager.resolveService(info, listener)
        } catch (_: IllegalArgumentException) {
            resolving = false
            resolveNext()
        }
    }

    private fun publish() = onChange(found.values.sortedWith(compareBy({ it.kind }, { it.name })))
    private data class ServiceKey(val kind: SystemKind, val name: String)
}
