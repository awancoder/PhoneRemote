package com.awandigitals.phoneremote.core.network

import android.content.Context
import android.net.ConnectivityManager
import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {

    /**
     * Alamat IPv4 lokal perangkat (Wi-Fi atau hotspot). Null jika tidak terhubung ke jaringan.
     */
    fun localIpv4(context: Context): String? {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val fromActive = runCatching {
            val network = cm?.activeNetwork
            cm?.getLinkProperties(network)?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?.hostAddress
        }.getOrNull()
        if (fromActive != null) return fromActive

        // Fallback (mis. HP Host menjadi hotspot sehingga tidak ada "active network" Wi-Fi).
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
