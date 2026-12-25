package com.awandigitals.phoneremote.host

import com.awandigitals.phoneremote.core.tr
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * Service persisten HP Host: menjalankan Ktor WebSocket server, mengiklankan NSD,
 * dan menahan PARTIAL_WAKE_LOCK + WifiLock agar koneksi tidak putus saat layar mati.
 */
class HostForegroundService : Service() {

    private val container get() = (application as PhoneRemoteApp).container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var locks: PowerLocks
    private var started = false
    private var projectionActive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensure(this)
        locks = PowerLocks(this, "PhoneRemote:host")
        container.hostRepository.setOnProjectionEndedListener {
            scope.launch {
                if (projectionActive) {
                    projectionActive = false
                    updateForegroundType(withMediaProjection = false)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                container.prefs.hostEnabled = false
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_STOP_PROJECTION -> {
                projectionActive = false
                container.hostRepository.stopMediaProjection()
                if (started) {
                    updateForegroundType(withMediaProjection = false)
                    return START_STICKY
                }
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val wantsProjection = intent?.action == ACTION_START_PROJECTION
        val useProjectionType = wantsProjection || projectionActive

        // Harus segera memanggil startForeground (batas 5-10 detik setelah startForegroundService).
        // Untuk MediaProjection di Android 14+, startForeground dengan tipe mediaProjection WAJIB
        // dipanggil sebelum MediaProjectionManager.getMediaProjection().
        if (!updateForegroundType(withMediaProjection = useProjectionType)) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!started) {
            started = true
            container.prefs.hostEnabled = true
            locks.acquire()
            scope.launch { runServer() }
        }

        if (wantsProjection) {
            val token = pendingProjectionToken.getAndSet(null)
            if (token != null) {
                val (resultCode, data) = token
                val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val projection = runCatching { mgr.getMediaProjection(resultCode, data) }
                    .onFailure { Log.e(TAG, "Gagal memperoleh MediaProjection", it) }
                    .getOrNull()
                if (projection != null) {
                    projectionActive = true
                    container.hostRepository.attachMediaProjection(projection)
                } else {
                    projectionActive = false
                    updateForegroundType(withMediaProjection = false)
                }
            }
        }
        return START_STICKY
    }

    private fun updateForegroundType(withMediaProjection: Boolean): Boolean {
        val type = when {
            Build.VERSION.SDK_INT < 29 -> 0
            withMediaProjection ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION

            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        val title = if (started) tr(R.string.host_active) else getString(R.string.app_name)
        val text = currentNotificationText()
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(title, text), type)
            true
        } catch (e: Exception) {
            // Mis. ForegroundServiceStartNotAllowedException pada restart sticky di latar belakang.
            Log.w(TAG, "startForeground ditolak (projection=$withMediaProjection)", e)
            false
        }
    }

    private fun currentNotificationText(): String {
        val repo = container.hostRepository
        return when (val s = repo.state.value) {
            is ServerState.Running -> {
                val mirror = if (repo.screenStatus.value.available) tr(R.string.mirror_suffix_ready) else ""
                tr(R.string.host_status, "${s.ip ?: "?"}:${s.port}", repo.clients.value.size, mirror)
            }

            is ServerState.Failed -> tr(R.string.failed_with, s.message)
            else -> tr(R.string.server_starting_text)
        }
    }

    private suspend fun runServer() {
        val repo = container.hostRepository
        repo.start()

        val state = repo.state.value
        if (state !is ServerState.Running) {
            // Gagal bind (mis. port dipakai). UI membaca ServerState.Failed dari repository.
            container.prefs.hostEnabled = false
            stopSelf()
            return
        }

        container.nsdAdvertiser.register(Build.MODEL.ifBlank { "Phone Host" }, state.port)
        requestListenerRebind()

        combine(repo.state, repo.clients, repo.screenStatus) { s, c, screen ->
            Triple(s, c, screen)
        }.collect { (s, c, screen) ->
            val text = when (s) {
                is ServerState.Running -> {
                    val mirror = when {
                        screen.streaming -> tr(R.string.mirror_suffix_active)
                        screen.available -> tr(R.string.mirror_suffix_ready)
                        else -> ""
                    }
                    tr(R.string.host_status, "${s.ip ?: "?"}:${s.port}", c.size, mirror)
                }

                is ServerState.Failed -> tr(R.string.failed_with, s.message)
                else -> tr(R.string.preparing)
            }
            NotificationManagerCompat.from(this@HostForegroundService).let {
                if (it.areNotificationsEnabled()) {
                    @Suppress("MissingPermission")
                    it.notify(NOTIFICATION_ID, buildNotification(tr(R.string.host_active), text))
                }
            }
        }
    }

    /** Setelah update/crash, sistem kadang tidak mem-bind ulang NotificationListener. */
    private fun requestListenerRebind() {
        if (container.permissionChecker.isNotificationListenerEnabled() &&
            !RemoteNotificationListener.isConnected.value
        ) {
            RemoteNotificationListener.requestRebindService(this, forceToggle = true)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, HostForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, NotificationChannels.HOST_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, tr(R.string.action_stop), stop)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        container.hostRepository.setOnProjectionEndedListener(null)
        container.hostRepository.stopMediaProjection()
        container.nsdAdvertiser.unregister()
        // scope service sudah dibatalkan; hentikan server memakai scope aplikasi.
        container.appScope.launch { container.hostRepository.stop() }
        locks.release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "HostService"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.awandigitals.phoneremote.action.STOP_HOST"
        private const val ACTION_START_PROJECTION = "com.awandigitals.phoneremote.action.START_PROJECTION"
        private const val ACTION_STOP_PROJECTION = "com.awandigitals.phoneremote.action.STOP_PROJECTION"

        private val pendingProjectionToken = AtomicReference<Pair<Int, Intent>?>(null)

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, HostForegroundService::class.java))
        }

        fun startScreenMirror(context: Context, resultCode: Int, data: Intent) {
            pendingProjectionToken.set(resultCode to data)
            ContextCompat.startForegroundService(
                context,
                Intent(context, HostForegroundService::class.java).setAction(ACTION_START_PROJECTION),
            )
        }

        fun stopScreenMirror(context: Context) {
            pendingProjectionToken.set(null)
            context.startService(
                Intent(context, HostForegroundService::class.java).setAction(ACTION_STOP_PROJECTION),
            )
        }

        fun stop(context: Context) {
            pendingProjectionToken.set(null)
            context.stopService(Intent(context, HostForegroundService::class.java))
            PhoneRemoteApp.from(context).container.prefs.hostEnabled = false
        }
    }
}
