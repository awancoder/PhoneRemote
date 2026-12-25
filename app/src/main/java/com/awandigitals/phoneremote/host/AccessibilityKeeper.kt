package com.awandigitals.phoneremote.host

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * Android mematikan layanan aksesibilitas setiap kali aplikasi di-force stop. Bila pengguna
 * sebelumnya menyalakannya, layanan dipulihkan saat proses aplikasi hidup lagi. Butuh izin yang
 * hanya bisa diberikan lewat ADB (tanpa izin ini fungsi ini tidak melakukan apa pun):
 *
 * `adb shell pm grant com.awandigitals.phoneremote android.permission.WRITE_SECURE_SETTINGS`
 */
object AccessibilityKeeper {

    fun restore(context: Context) {
        val granted = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
        if (granted != PackageManager.PERMISSION_GRANTED) return

        val resolver = context.contentResolver
        val ours = ComponentName(context, RemoteAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty()
            .split(':')
            .filter { it.isNotBlank() }
        if (enabled.any { ComponentName.unflattenFromString(it) == ours }) return

        runCatching {
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                (enabled + ours.flattenToString()).joinToString(":"),
            )
            Settings.Secure.putString(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, "1")
            Log.i(TAG, "Layanan aksesibilitas dinyalakan kembali")
        }.onFailure { Log.w(TAG, "Gagal menyalakan kembali aksesibilitas", it) }
    }

    private const val TAG = "A11yKeeper"
}
