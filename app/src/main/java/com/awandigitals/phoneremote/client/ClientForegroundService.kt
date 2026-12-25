package com.awandigitals.phoneremote.client

import com.awandigitals.phoneremote.core.tr
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.awandigitals.phoneremote.PhoneRemoteApp
import com.awandigitals.phoneremote.MainActivity
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.core.notification.NotificationChannels
import com.awandigitals.phoneremote.core.power.PowerLocks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Menjaga proses + koneksi WebSocket HP Client tetap hidup di latar belakang agar notifikasi
 * dari Host tetap sampai walau layar Client mati. Berhenti otomatis saat koneksi diputus.
 */
class ClientForegroundService : Service() {

    private val container get() = (application as PhoneRemoteApp).container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var locks: PowerLocks
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensure(this)
        locks = PowerLocks(this, "PhoneRemote:client")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            container.clientRepository.disconnect()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(tr(R.string.connecting)),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
            )
        } catch (e: Exception) {
            Log.w(TAG, "startForeground ditolak", e)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!started) {
            started = true
            locks.acquire()
            scope.launch {
                container.clientRepository.state.collect { state ->
                    when (state) {
                        is ClientState.Connected -> update(tr(R.string.connected_to, state.hostName, state.address))
                        is ClientState.Connecting ->
                            update(if (state.attempt == 0) tr(R.string.connecting_to, state.label) else tr(R.string.reconnecting_to, state.label))

                        // Putus manual / gagal permanen: tidak ada alasan lagi menahan service.
                        ClientState.Disconnected, is ClientState.Failed -> stopSelf()
                    }
                }
            }
        }
        // Koneksi tidak bisa dipulihkan otomatis setelah proses dimatikan (butuh PIN dari UI).
        return START_NOT_STICKY
    }

    private fun update(text: String) {
        val nm = NotificationManagerCompat.from(this)
        if (nm.areNotificationsEnabled()) {
            @Suppress("MissingPermission")
            nm.notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnect = PendingIntent.getService(
            this, 1,
            Intent(this, ClientForegroundService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, NotificationChannels.CLIENT_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle("Phone Remote – Client")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, tr(R.string.action_disconnect), disconnect)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        locks.release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ClientService"
        private const val NOTIFICATION_ID = 2001
        private const val ACTION_DISCONNECT = "com.awandigitals.phoneremote.action.DISCONNECT"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, ClientForegroundService::class.java))
        }
    }
}
