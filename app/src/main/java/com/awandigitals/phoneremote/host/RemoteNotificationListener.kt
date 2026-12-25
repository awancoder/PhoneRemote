package com.awandigitals.phoneremote.host

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.awandigitals.phoneremote.PhoneRemoteApp
import com.awandigitals.phoneremote.core.protocol.NotificationPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Menangkap notifikasi di HP Host, menyimpan PendingIntent aslinya di [NotificationStore],
 * lalu mengirim metadata-nya ke semua Client lewat WebSocket.
 */
class RemoteNotificationListener : NotificationListenerService() {

    private val container get() = (application as PhoneRemoteApp).container
    private val appsProvider by lazy { InstalledAppsProvider(this) }

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        Log.i(TAG, "NotificationListener terhubung ke sistem")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isConnected.value = false
        Log.w(TAG, "NotificationListener terputus dari sistem; meminta bind ulang")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            requestRebind(ComponentName(this, RemoteNotificationListener::class.java))
        }
    }

    override fun onDestroy() {
        _isConnected.value = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        if (sbn.packageName == packageName) return

        // Ringkasan grup (mis. "3 pesan dari 2 chat") dan notifikasi ongoing (panggilan,
        // "WhatsApp Web aktif", media player) hanya noise bila di-mirror.
        val flags = notification.flags
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (flags and Notification.FLAG_ONGOING_EVENT != 0) return

        val prefs = container.prefs
        if (!prefs.shouldMirror(sbn.packageName)) return

        val host = container.hostRepository
        if (!host.isRunning) return

        val (title, text) = extractTitleAndText(notification)
        if (title.isBlank() && text.isBlank()) return

        Log.i(TAG, "Meneruskan notifikasi dari ${sbn.packageName}")
        host.onNotificationPosted(
            payload = NotificationPayload(
                notifId = sbn.key,
                packageName = sbn.packageName,
                appName = appsProvider.appName(sbn.packageName),
                title = title,
                text = text,
                postTime = sbn.postTime,
            ),
            pendingIntent = notification.contentIntent,
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        container.hostRepository.onNotificationRemoved(sbn.key)
    }

    private fun extractTitleAndText(notification: Notification): Pair<String, String> {
        val extras = notification.extras ?: Bundle.EMPTY

        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty()
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
            ?: conversationTitle

        // MessagingStyle (WhatsApp, Telegram, Messages): ambil pesan terbaru dari EXTRA_MESSAGES jika ada.
        val messagingText = extractLatestMessagingText(extras)
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
            ?: messagingText
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.joinToString("\n") { it.toString() }
                ?.takeIf { it.isNotBlank() }
            ?: notification.tickerText?.toString().orEmpty()

        val title = rawTitle.ifBlank { conversationTitle }
        return title to rawText
    }

    private fun extractLatestMessagingText(extras: Bundle): String? {
        val parcels = if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        } ?: return null

        for (i in parcels.lastIndex downTo 0) {
            val bundle = parcels[i] as? Bundle ?: continue
            val text = bundle.getCharSequence("text")?.toString()?.takeIf { it.isNotBlank() } ?: continue
            val sender = bundle.getCharSequence("sender")?.toString()?.takeIf { it.isNotBlank() }
            return if (sender != null) "$sender: $text" else text
        }
        return null
    }

    companion object {
        private const val TAG = "RemoteNotifListener"

        private val _isConnected = MutableStateFlow(false)
        /** true hanya jika sistem benar-benar sudah mem-bind service ini (bukan sekadar izin ON). */
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        /** Meminta sistem melakukan bind ulang, termasuk toggle komponen untuk mengatasi OEM yang menahan bind. */
        fun requestRebindService(context: Context, forceToggle: Boolean = false) {
            val appCtx = context.applicationContext
            val component = ComponentName(appCtx, RemoteNotificationListener::class.java)
            if (forceToggle) {
                runCatching {
                    val pm = appCtx.packageManager
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }.onFailure { Log.w(TAG, "Toggle komponen listener gagal: ${it.message}") }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching { requestRebind(component) }
                    .onFailure { Log.w(TAG, "requestRebind gagal: ${it.message}") }
            }
        }
    }
}
