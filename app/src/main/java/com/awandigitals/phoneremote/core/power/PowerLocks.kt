package com.awandigitals.phoneremote.core.power

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager

/**
 * Menahan CPU (PARTIAL_WAKE_LOCK) dan radio Wi-Fi (WifiLock) agar koneksi WebSocket
 * tidak putus dan latensi streaming video tetap rendah (tanpa Wi-Fi power-save sleep).
 * Selalu pasangkan acquire() dengan release().
 */
class PowerLocks(context: Context, tag: String) {

    private val wakeLock: PowerManager.WakeLock
    private val wifiLock: WifiManager.WifiLock

    init {
        val app = context.applicationContext
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$tag:cpu").apply {
            setReferenceCounted(false)
        }

        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        // Android 10+ (API 29+): WIFI_MODE_FULL_HIGH_PERF sudah deprecated dan digantikan
        // WIFI_MODE_FULL_LOW_LATENCY agar chip Wi-Fi tidak masuk mode sleep di sela frame video.
        val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wifi.createWifiLock(wifiMode, "$tag:wifi").apply {
            setReferenceCounted(false)
        }
    }

    @SuppressLint("WakelockTimeout") // sengaja tanpa timeout: dilepas saat service berhenti
    fun acquire() {
        if (!wakeLock.isHeld) wakeLock.acquire()
        if (!wifiLock.isHeld) wifiLock.acquire()
    }

    fun release() {
        if (wakeLock.isHeld) wakeLock.release()
        if (wifiLock.isHeld) wifiLock.release()
    }
}
