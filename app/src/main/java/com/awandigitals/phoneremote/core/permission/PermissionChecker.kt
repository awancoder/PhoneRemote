package com.awandigitals.phoneremote.core.permission

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.awandigitals.phoneremote.host.RemoteAccessibilityService
import com.awandigitals.phoneremote.host.RemoteNotificationListener

/** Izin runtime baru di Android 17 untuk trafik jaringan lokal (mDNS, koneksi LAN). */
const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

/** Android 17 = API 37. */
val localNetworkPermissionRequired: Boolean get() = Build.VERSION.SDK_INT >= 37

data class HostPermissionState(
    val notificationAccess: Boolean = false,
    val notificationListenerBound: Boolean = false,
    val accessibility: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val postNotifications: Boolean = false,
    val localNetwork: Boolean = false,
) {
    val allGranted: Boolean
        get() = notificationAccess && notificationListenerBound && accessibility &&
            batteryOptimizationIgnored && postNotifications && localNetwork
}

class PermissionChecker(context: Context) {
    private val context = context.applicationContext

    fun hostState() = HostPermissionState(
        notificationAccess = isNotificationListenerEnabled(),
        notificationListenerBound = RemoteNotificationListener.isConnected.value,
        accessibility = isAccessibilityServiceEnabled(),
        batteryOptimizationIgnored = isIgnoringBatteryOptimizations(),
        postNotifications = hasPostNotifications(),
        localNetwork = hasLocalNetwork(),
    )

    fun isNotificationListenerEnabled(): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun isAccessibilityServiceEnabled(): Boolean {
        val expected = ComponentName(context, RemoteAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
        while (splitter.hasNext()) {
            // Beberapa OEM menyimpan bentuk singkat "pkg/.Class"; unflatten menanganinya.
            if (ComponentName.unflattenFromString(splitter.next()) == expected) return true
        }
        return false
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun hasPostNotifications(): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun hasLocalNetwork(): Boolean =
        !localNetworkPermissionRequired ||
            ContextCompat.checkSelfPermission(context, PERMISSION_ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
}

/** Intent shortcut ke layar pengaturan sistem. */
object SettingsIntents {
    fun notificationListener() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    fun accessibility() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    fun ignoreBatteryOptimizations(context: Context) =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${context.packageName}"))

    fun batteryOptimizationList() = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    fun appDetails(context: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${context.packageName}"))

    fun appNotificationSettings(context: Context) =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    /** Pengaturan Autostart / Mulai otomatis di latar belakang (Xiaomi/Redmi/POCO HyperOS & MIUI). */
    fun xiaomiAutostart(): Intent = Intent().setComponent(
        ComponentName(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity",
        )
    )
}
