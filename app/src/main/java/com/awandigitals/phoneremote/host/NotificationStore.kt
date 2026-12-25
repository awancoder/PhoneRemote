package com.awandigitals.phoneremote.host

import android.app.PendingIntent
import java.util.concurrent.ConcurrentHashMap

/**
 * Menyimpan PendingIntent asli dari setiap notifikasi yang di-mirror, dikunci oleh `notifId`.
 * Saat Client menekan notifikasi, PendingIntent inilah yang di-`send()` sehingga Host langsung
 * membuka ruang chat yang tepat.
 *
 * Dibatasi [MAX_ENTRIES] entri (yang tertua dibuang) agar memori tidak membengkak.
 */
class NotificationStore {

    private val intents = ConcurrentHashMap<String, PendingIntent>()
    private val packages = ConcurrentHashMap<String, String>()
    private val order = ArrayDeque<String>()

    fun put(notifId: String, packageName: String, pendingIntent: PendingIntent?) {
        if (pendingIntent != null) intents[notifId] = pendingIntent else intents.remove(notifId)
        packages[notifId] = packageName
        synchronized(order) {
            order.remove(notifId)
            order.addLast(notifId)
            while (order.size > MAX_ENTRIES) {
                order.removeFirstOrNull()?.let { old ->
                    intents.remove(old)
                    packages.remove(old)
                }
            }
        }
    }

    fun pendingIntent(notifId: String): PendingIntent? = intents[notifId]

    fun packageName(notifId: String): String? = packages[notifId]

    fun remove(notifId: String) {
        intents.remove(notifId)
        packages.remove(notifId)
        synchronized(order) { order.remove(notifId) }
    }

    fun clear() {
        intents.clear()
        packages.clear()
        synchronized(order) { order.clear() }
    }

    private companion object {
        const val MAX_ENTRIES = 300
    }
}
