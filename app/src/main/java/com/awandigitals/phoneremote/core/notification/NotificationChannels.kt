package com.awandigitals.phoneremote.core.notification

import com.awandigitals.phoneremote.core.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.awandigitals.phoneremote.R

object NotificationChannels {
    const val HOST_SERVICE = "host_service"
    const val CLIENT_SERVICE = "client_service"
    const val MIRRORED = "mirrored_notifications"

    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                HOST_SERVICE,
                context.tr(R.string.channel_host_service),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CLIENT_SERVICE,
                context.tr(R.string.channel_client_service),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        nm.createNotificationChannel(
            NotificationChannel(
                MIRRORED,
                context.tr(R.string.channel_mirrored),
                NotificationManager.IMPORTANCE_HIGH,
            )
        )
    }
}
