package com.awandigitals.phoneremote.discovery

import com.awandigitals.phoneremote.core.tr
import com.awandigitals.phoneremote.R
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.awandigitals.phoneremote.core.Constants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor

data class DiscoveredHost(val name: String, val address: String, val port: Int)

/**
 * Mencari HP Host (`_localremote._tcp.`) di LAN dan me-resolve IP + port-nya.
 *
 * - API 34+: memakai `registerServiceInfoCallback` (resolveService sudah deprecated).
 * - API 23..33: memakai `resolveService` yang DISERIALKAN (hanya satu resolve aktif sekaligus,
 *   kalau tidak sistem membalas FAILURE_ALREADY_ACTIVE).
 */
class NsdDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val lock = Any()
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    // Hanya dipakai API < 34
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    // Hanya dipakai API >= 34
    private val infoCallbacks = HashMap<String, Any>()

    private val _hosts = MutableStateFlow<List<DiscoveredHost>>(emptyList())
    val hosts: StateFlow<List<DiscoveredHost>> = _hosts.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun start() {
        synchronized(lock) {
            if (discoveryListener != null) return
            _error.value = null

            // Asuransi: sebagian perangkat/router memblokir paket multicast tanpa lock ini.
            multicastLock = wifi.createMulticastLock("PhoneRemote:mdns").apply {
                setReferenceCounted(false)
                runCatching { acquire() }
            }

            val l = createListener()
            discoveryListener = l
            try {
                nsd.discoverServices(Constants.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
                _isDiscovering.value = true
            } catch (e: Exception) {
                Log.w(TAG, "discoverServices gagal", e)
                discoveryListener = null
                _error.value = appContext.tr(R.string.err_discovery_start, e.message.orEmpty())
                releaseMulticast()
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            discoveryListener?.let {
                try {
                    nsd.stopServiceDiscovery(it)
                } catch (_: IllegalArgumentException) {
                    // belum/sudah berhenti
                }
            }
            discoveryListener = null
            resolveQueue.clear()
            resolving = false
            if (Build.VERSION.SDK_INT >= 34) unregisterAllInfoCallbacks()
            releaseMulticast()
            _isDiscovering.value = false
            _hosts.value = emptyList()
        }
    }

    fun restart() {
        stop()
        start()
    }

    private fun releaseMulticast() {
        multicastLock?.let { if (it.isHeld) runCatching { it.release() } }
        multicastLock = null
    }

    // ---------------------------------------------------------------- listener

    private fun createListener() = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            Log.i(TAG, "Discovery dimulai: $serviceType")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (!serviceInfo.serviceType.startsWith(Constants.NSD_SERVICE_TYPE_PREFIX)) return
            synchronized(lock) {
                if (Build.VERSION.SDK_INT >= 34) resolveModern(serviceInfo) else enqueueResolve(serviceInfo)
            }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            synchronized(lock) {
                removeHost(serviceInfo.serviceName)
                if (Build.VERSION.SDK_INT >= 34) unregisterInfoCallback(serviceInfo.serviceName)
            }
        }

        override fun onDiscoveryStopped(serviceType: String) {
            Log.i(TAG, "Discovery berhenti")
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "Start discovery gagal: $errorCode")
            synchronized(lock) {
                discoveryListener = null
                _isDiscovering.value = false
                _error.value = appContext.tr(R.string.err_discovery_code, errorCode)
                releaseMulticast()
            }
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "Stop discovery gagal: $errorCode")
        }
    }

    // ------------------------------------------------------- resolve (API 34+)

    private fun resolveModern(found: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT < 34) return
        val name = found.serviceName
        unregisterInfoCallback(name)
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                Log.w(TAG, "ServiceInfoCallback gagal untuk $name: $errorCode")
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                addResolved(serviceInfo)
            }

            override fun onServiceLost() {
                removeHost(name)
            }

            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        try {
            nsd.registerServiceInfoCallback(found, DirectExecutor, callback)
            infoCallbacks[name] = callback
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "registerServiceInfoCallback ditolak", e)
        }
    }

    private fun unregisterInfoCallback(name: String) {
        if (Build.VERSION.SDK_INT < 34) return
        (infoCallbacks.remove(name) as? NsdManager.ServiceInfoCallback)?.let {
            try {
                nsd.unregisterServiceInfoCallback(it)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    private fun unregisterAllInfoCallbacks() {
        infoCallbacks.keys.toList().forEach(::unregisterInfoCallback)
    }

    // ----------------------------------------------------- resolve (API 23..33)

    private fun enqueueResolve(info: NsdServiceInfo) {
        resolveQueue.addLast(info)
        resolveNextLocked()
    }

    private fun resolveNextLocked() {
        if (resolving) return
        val next = resolveQueue.removeFirstOrNull() ?: return
        resolving = true
        @Suppress("DEPRECATION")
        try {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "Resolve gagal ${serviceInfo.serviceName}: $errorCode")
                    synchronized(lock) {
                        resolving = false
                        resolveNextLocked()
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    addResolved(serviceInfo)
                    synchronized(lock) {
                        resolving = false
                        resolveNextLocked()
                    }
                }
            })
        } catch (e: IllegalArgumentException) {
            resolving = false
            resolveNextLocked()
        }
    }

    // ------------------------------------------------------------------ hasil

    private fun addResolved(info: NsdServiceInfo) {
        val address: InetAddress? = if (Build.VERSION.SDK_INT >= 34) {
            info.hostAddresses.firstOrNull { it is Inet4Address }
        } else {
            @Suppress("DEPRECATION")
            info.host?.takeIf { it is Inet4Address }
        }
        val ip = address?.hostAddress ?: return
        val host = DiscoveredHost(info.serviceName, ip, info.port)
        synchronized(lock) {
            if (discoveryListener == null) return // sudah di-stop
            _hosts.value = _hosts.value.filterNot { it.name == host.name } + host
        }
    }

    private fun removeHost(name: String) {
        synchronized(lock) { _hosts.value = _hosts.value.filterNot { it.name == name } }
    }

    private object DirectExecutor : Executor {
        override fun execute(command: Runnable) = command.run()
    }

    private companion object {
        const val TAG = "NsdDiscovery"
    }
}
