package com.awandigitals.phoneremote.core.protocol

import org.json.JSONArray
import org.json.JSONObject

/** Aplikasi terinstal di Host yang bisa dibuka dari Client. */
data class AppInfo(val packageName: String, val appName: String) {
    fun toJson(): JSONObject = JSONObject()
        .put("packageName", packageName)
        .put("appName", appName)

    companion object {
        fun fromJson(json: JSONObject): AppInfo? {
            val pkg = json.optString("packageName", "")
            if (pkg.isEmpty()) return null
            return AppInfo(pkg, json.optString("appName", pkg))
        }

        fun listToJson(apps: List<AppInfo>): JSONObject =
            JSONObject().put("apps", JSONArray().also { arr -> apps.forEach { arr.put(it.toJson()) } })

        fun listFromJson(payload: JSONObject): List<AppInfo> {
            val arr = payload.optJSONArray("apps") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::fromJson) }
        }
    }
}

/** Metadata notifikasi yang dicerminkan dari Host ke Client. */
data class NotificationPayload(
    val notifId: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val postTime: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("notifId", notifId)
        .put("packageName", packageName)
        .put("appName", appName)
        .put("title", title)
        .put("text", text)
        .put("postTime", postTime)

    companion object {
        fun fromJson(json: JSONObject): NotificationPayload? {
            val id = json.optString("notifId", "")
            if (id.isEmpty()) return null
            return NotificationPayload(
                notifId = id,
                packageName = json.optString("packageName", ""),
                appName = json.optString("appName", ""),
                title = json.optString("title", ""),
                text = json.optString("text", ""),
                postTime = json.optLong("postTime", System.currentTimeMillis()),
            )
        }
    }
}

object GestureKind {
    const val TAP = "TAP"
    const val LONG_PRESS = "LONG_PRESS"
    const val SWIPE = "SWIPE"
}

object GlobalActionName {
    const val BACK = "BACK"
    const val HOME = "HOME"
    const val RECENTS = "RECENTS"
    const val NOTIFICATIONS = "NOTIFICATIONS"
}

/** Koordinat dinormalisasi 0f..1f terhadap lebar/tinggi layar Host. */
data class GesturePayload(
    val kind: String,
    val x: Float,
    val y: Float,
    val x2: Float = x,
    val y2: Float = y,
    val durationMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind)
        .put("x", x.toDouble())
        .put("y", y.toDouble())
        .put("x2", x2.toDouble())
        .put("y2", y2.toDouble())
        .put("durationMs", durationMs)

    companion object {
        fun fromJson(json: JSONObject): GesturePayload {
            val x = json.optDouble("x", 0.5).toFloat()
            val y = json.optDouble("y", 0.5).toFloat()
            return GesturePayload(
                kind = json.optString("kind", GestureKind.TAP),
                x = x,
                y = y,
                x2 = json.optDouble("x2", x.toDouble()).toFloat(),
                y2 = json.optDouble("y2", y.toDouble()).toFloat(),
                durationMs = json.optLong("durationMs", 0L),
            )
        }
    }
}

/** Status screen mirroring dari Host ke Client. */
data class ScreenStatus(
    val available: Boolean = false,
    val streaming: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("available", available)
        .put("streaming", streaming)
        .put("width", width)
        .put("height", height)

    fun toMessage() = RemoteMessage(MessageType.SCREEN_STATUS, toJson())

    companion object {
        fun fromJson(json: JSONObject) = ScreenStatus(
            available = json.optBoolean("available", false),
            streaming = json.optBoolean("streaming", false),
            width = json.optInt("width", 0),
            height = json.optInt("height", 0),
        )
    }
}

/** Hasil eksekusi perintah di Host, dikirim balik ke Client sebagai ACTION_RESULT. */
data class ActionResult(val action: String, val success: Boolean, val message: String) {
    fun toMessage() = RemoteMessage(
        MessageType.ACTION_RESULT,
        JSONObject().put("action", action).put("success", success).put("message", message),
    )

    companion object {
        fun fromJson(json: JSONObject) = ActionResult(
            action = json.optString("action", ""),
            success = json.optBoolean("success", false),
            message = json.optString("message", ""),
        )
    }
}
