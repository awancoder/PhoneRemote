package com.awandigitals.phoneremote.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.awandigitals.phoneremote.core.Constants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Mengiklankan server Host di LAN via mDNS agar Client menemukannya tanpa input IP. */
class NsdAdvertiser(context: Context) {

    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    private val _registeredName = MutableStateFlow<String?>(null)
    /** Nama layanan final (sistem bisa menambahkan "(2)" jika bentrok). Null = belum terdaftar. */
    val registeredName: StateFlow<String?> = _registeredName.asStateFlow()

    @Synchronized
    fun register(serviceName: String, port: Int) {
        unregister()
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            serviceType = Constants.NSD_SERVICE_TYPE
            this.port = port
            setAttribute("proto", Constants.PROTOCOL_VERSION.toString())
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "NSD terdaftar: ${serviceInfo.serviceName}")
                _registeredName.value = serviceInfo.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD gagal mendaftar: error=$errorCode")
                _registeredName.value = null
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                _registeredName.value = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD gagal unregister: error=$errorCode")
            }
        }
        listener = l
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "registerService ditolak", e)
            listener = null
        }
    }

    @Synchronized
    fun unregister() {
        listener?.let {
            try {
                nsd.unregisterService(it)
            } catch (_: IllegalArgumentException) {
                // sudah tidak terdaftar
            }
        }
        listener = null
        _registeredName.value = null
    }

    private companion object {
        const val TAG = "NsdAdvertiser"
    }
}
