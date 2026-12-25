package com.awandigitals.phoneremote.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Mode koneksi untuk satu entri Host tersimpan. */
enum class HostConnectionMode { LAN, INTERNET }

/**
 * Representasi satu HP Host yang disimpan oleh HP Client.
 * Mendukung dua mode:
 * - [HostConnectionMode.LAN]: koneksi langsung IP:port di Wi-Fi lokal.
 * - [HostConnectionMode.INTERNET]: koneksi Hybrid WebRTC lewat server signaling Rust + [deviceId].
 */
data class SavedHost(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val port: Int = Constants.SERVER_PORT,
    val pin: String,
    val lastConnectedAt: Long = 0L,
    val mode: HostConnectionMode = HostConnectionMode.LAN,
    val deviceId: String = "",
    val signalingUrl: String = "",
) {
    val endpointLabel: String
        get() = when (mode) {
            HostConnectionMode.LAN -> "$address:$port"
            HostConnectionMode.INTERNET -> "Internet • ${formatDeviceId(deviceId)}"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("address", address)
        .put("port", port)
        .put("pin", pin)
        .put("lastConnectedAt", lastConnectedAt)
        .put("mode", mode.name)
        .put("deviceId", deviceId)
        .put("signalingUrl", signalingUrl)

    companion object {
        fun formatDeviceId(raw: String): String {
            val clean = raw.filter { it.isLetterOrDigit() }.uppercase()
            return clean.chunked(3).joinToString(" ")
        }

        fun normalizeDeviceId(raw: String): String =
            raw.filter { it.isLetterOrDigit() }.uppercase()

        fun fromJson(json: JSONObject): SavedHost? {
            val mode = json.optString("mode", HostConnectionMode.LAN.name)
                .let { runCatching { HostConnectionMode.valueOf(it) }.getOrDefault(HostConnectionMode.LAN) }
            val address = json.optString("address", "").trim()
            val deviceId = normalizeDeviceId(json.optString("deviceId", ""))
            val signalingUrl = json.optString("signalingUrl", "").trim()

            when (mode) {
                HostConnectionMode.LAN -> if (address.isEmpty()) return null
                HostConnectionMode.INTERNET -> if (deviceId.length < 6 || signalingUrl.isEmpty()) return null
            }

            val id = json.optString("id", "").ifBlank { UUID.randomUUID().toString() }
            val port = json.optInt("port", Constants.SERVER_PORT).takeIf { it in 1..65535 }
                ?: Constants.SERVER_PORT
            val fallbackName = if (mode == HostConnectionMode.INTERNET) formatDeviceId(deviceId) else address
            val name = json.optString("name", "").ifBlank { fallbackName }
            val pin = json.optString("pin", "")
            val lastConnectedAt = json.optLong("lastConnectedAt", 0L)
            return SavedHost(
                id = id,
                name = name,
                address = address,
                port = port,
                pin = pin,
                lastConnectedAt = lastConnectedAt,
                mode = mode,
                deviceId = deviceId,
                signalingUrl = signalingUrl,
            )
        }

        fun encodeList(hosts: List<SavedHost>): String =
            JSONArray().also { arr -> hosts.forEach { arr.put(it.toJson()) } }.toString()

        fun decodeList(raw: String?): List<SavedHost> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::fromJson) }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
