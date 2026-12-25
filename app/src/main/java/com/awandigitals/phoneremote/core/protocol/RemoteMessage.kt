package com.awandigitals.phoneremote.core.protocol

import org.json.JSONException
import org.json.JSONObject

/** Daftar tipe pesan yang dipertukarkan Host <-> Client. */
object MessageType {
    // Handshake
    const val HELLO = "HELLO"                       // Client -> Host: {deviceName, pin, protocol}
    const val HELLO_ACK = "HELLO_ACK"               // Host -> Client: {deviceName, protocol}
    const val ERROR = "ERROR"                       // Host -> Client: {code, message}

    // Data dari Host
    const val APP_LIST = "APP_LIST"                 // Host -> Client: {apps:[{packageName, appName}]}
    const val NOTIFICATION_POSTED = "NOTIFICATION_POSTED"
    const val NOTIFICATION_REMOVED = "NOTIFICATION_REMOVED" // {notifId}
    const val ACTION_RESULT = "ACTION_RESULT"       // {action, success, message}
    const val SCREEN_STATUS = "SCREEN_STATUS"       // Host -> Client: {available, streaming, width, height}

    // Permintaan dari Client
    const val REQUEST_APP_LIST = "REQUEST_APP_LIST"
    const val SCREEN_START = "SCREEN_START"         // Client -> Host: mulai terima stream layar
    const val SCREEN_STOP = "SCREEN_STOP"           // Client -> Host: hentikan stream layar
    const val SCREEN_REQUEST_KEYFRAME = "SCREEN_REQUEST_KEYFRAME" // Client -> Host: minta CSD + IDR frame

    // Perintah dari Client
    const val ACTION_START_MIRROR = "ACTION_START_MIRROR" // minta Host menyalakan mirror layar
    const val ACTION_WAKE_AND_UNLOCK = "ACTION_WAKE_AND_UNLOCK"
    const val ACTION_OPEN_NOTIF = "ACTION_OPEN_NOTIF"   // {notifId, packageName}
    const val ACTION_LAUNCH_APP = "ACTION_LAUNCH_APP"   // {packageName}
    const val ACTION_GESTURE = "ACTION_GESTURE"         // {kind, x, y, x2, y2, durationMs}
    const val ACTION_TOUCH = "ACTION_TOUCH"             // {phase: DOWN|MOVE|UP, x, y}, tanpa balasan
    const val ACTION_GLOBAL = "ACTION_GLOBAL"           // {name: BACK|HOME|RECENTS|NOTIFICATIONS}

    val COMMANDS = setOf(
        ACTION_WAKE_AND_UNLOCK,
        ACTION_OPEN_NOTIF,
        ACTION_LAUNCH_APP,
        ACTION_GESTURE,
        ACTION_GLOBAL,
    )
}

object TouchPhase {
    const val DOWN = "DOWN"
    const val MOVE = "MOVE"
    const val UP = "UP"
}

object ErrorCode {
    const val AUTH_FAILED = "AUTH_FAILED"
    const val LOCKED_OUT = "LOCKED_OUT"
    const val BAD_REQUEST = "BAD_REQUEST"
}

/**
 * Amplop semua pesan WebSocket:
 * `{"type":"...","payload":{...},"timestamp":1700000000000}`
 */
data class RemoteMessage(
    val type: String,
    val payload: JSONObject = JSONObject(),
    val timestamp: Long = System.currentTimeMillis(),
) {
    fun encode(): String = JSONObject()
        .put("type", type)
        .put("payload", payload)
        .put("timestamp", timestamp)
        .toString()

    companion object {
        /** Mengembalikan null jika teks bukan JSON valid atau tidak memiliki `type`. */
        fun decode(text: String): RemoteMessage? = try {
            val json = JSONObject(text)
            val type = json.optString("type", "")
            if (type.isEmpty()) null
            else RemoteMessage(
                type = type,
                payload = json.optJSONObject("payload") ?: JSONObject(),
                timestamp = json.optLong("timestamp", System.currentTimeMillis()),
            )
        } catch (_: JSONException) {
            null
        }
    }
}
