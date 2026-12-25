package com.awandigitals.phoneremote.client

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.awandigitals.phoneremote.MainActivity
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.core.notification.NotificationChannels
import com.awandigitals.phoneremote.core.protocol.NotificationPayload

/**
 * Menampilkan notifikasi Host sebagai notifikasi lokal di system tray Client.
 * Saat diketuk, langsung membuka [MainActivity] ke mode layar mirror penuh sekaligus
 * memerintahkan Host membuka notifikasi / aplikasi pengirimnya.
 */
class MirroredNotificationPresenter(context: Context) {

    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    private fun canNotify(): Boolean {
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return granted && manager.areNotificationsEnabled()
    }

    // MissingPermission: sudah dicek lewat canNotify().
    @SuppressLint("MissingPermission")
    fun show(payload: NotificationPayload) {
        if (!canNotify()) {
            Log.w(TAG, "Notifikasi mirror tidak ditampilkan: izin notifikasi HP Client belum aktif")
            return
        }
        Log.i(TAG, "Menampilkan notifikasi mirror dari ${payload.appName}")
        NotificationChannels.ensure(context)

        // PendingIntent dibedakan lewat `data` (extras tidak ikut dibandingkan oleh sistem),
        // kalau tidak semua notifikasi akan memakai notifId milik notifikasi terakhir.
        val tapIntent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_OPEN_MIRRORED_NOTIF)
            .setData(Uri.Builder().scheme("phoneremote").authority("notif").appendPath(payload.notifId).build())
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            .putExtra(MainActivity.EXTRA_NOTIF_ID, payload.notifId)
            .putExtra(MainActivity.EXTRA_PACKAGE, payload.packageName)
            .putExtra(MainActivity.EXTRA_APP_NAME, payload.appName)

        val tap = PendingIntent.getActivity(
            context,
            payload.notifId.hashCode(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = payload.title.ifBlank { payload.appName }
        val notification = NotificationCompat.Builder(context, NotificationChannels.MIRRORED)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(title)
            .setContentText(payload.text)
            .setSubText(payload.appName)
            .setStyle(NotificationCompat.BigTextStyle().bigText(payload.text))
            .setWhen(payload.postTime)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build()

        manager.notify(payload.notifId, NOTIFICATION_ID, notification)
    }

    fun cancel(notifId: String) {
        if (notifId.isNotEmpty()) manager.cancel(notifId, NOTIFICATION_ID)
    }

    private companion object {
        const val TAG = "MirroredNotif"
        /** Notifikasi dibedakan lewat tag (= notifId Host), id-nya konstan. */
        const val NOTIFICATION_ID = 0
    }
}
