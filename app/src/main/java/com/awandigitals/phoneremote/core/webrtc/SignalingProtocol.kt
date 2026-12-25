package com.awandigitals.phoneremote.core.webrtc

import com.awandigitals.phoneremote.core.SavedHost
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Representasi ICE server (STUN / TURN) yang diterima dari backend signaling Rust. */
data class IceServerSpec(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
)

/**
 * Helper protokol signaling WebSocket (`/signal`) antara Android dan backend Rust (`server/`).
 */
object SignalingProtocol {
    const val CONTROL_CHANNEL = "remote-control"
    const val VIDEO_CHANNEL = "remote-video"

    const val TYPE_HOST_REGISTER = "HOST_REGISTER"
    const val TYPE_HOST_REGISTERED = "HOST_REGISTERED"
    const val TYPE_HOST_UPDATE_PIN = "HOST_UPDATE_PIN"
    const val TYPE_CLIENT_CONNECT = "CLIENT_CONNECT"
    const val TYPE_INCOMING_CLIENT = "INCOMING_CLIENT"
    const val TYPE_SESSION_READY = "SESSION_READY"
    const val TYPE_SIGNAL_OFFER = "SIGNAL_OFFER"
    const val TYPE_SIGNAL_ANSWER = "SIGNAL_ANSWER"
    const val TYPE_SIGNAL_ICE = "SIGNAL_ICE"
    const val TYPE_SESSION_END = "SESSION_END"
    const val TYPE_PING = "PING"
    const val TYPE_PONG = "PONG"
    const val TYPE_ERROR = "ERROR"

    /** SHA-256 hex lowercase dari `NORMALIZED_DEVICE_ID:PIN`, dikirim sebagai `pinHash`. */
    fun pinHash(deviceId: String, pin: String): String {
        val cleanId = SavedHost.normalizeDeviceId(deviceId)
        val input = "$cleanId:$pin".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Menormalkan URL server signaling yang diketik user:
     * - `remote.domain.com` -> `wss://remote.domain.com/signal`
     * - `https://remote.domain.com` -> `wss://remote.domain.com/signal`
     * - `http://192.168.1.5:8081` -> `ws://192.168.1.5:8081/signal`
     * - `wss://remote.domain.com/signal` -> tetap utuh
     */
    fun normalizeSignalingUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = when {
            trimmed.startsWith("wss://", ignoreCase = true) -> trimmed
            trimmed.startsWith("ws://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.substring(7)
            else -> "wss://$trimmed"
        }
        val schemeEnd = withScheme.indexOf("://") + 3
        val pathStart = withScheme.indexOf('/', startIndex = schemeEnd)
        return if (pathStart < 0) {
            "$withScheme/signal"
        } else if (pathStart == withScheme.length - 1) {
            "${withScheme}signal"
        } else {
            withScheme
        }
    }

    fun parseIceServers(array: JSONArray?): List<IceServerSpec> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val urlsArr = obj.optJSONArray("urls") ?: continue
                val urls = (0 until urlsArr.length())
                    .mapNotNull { j -> urlsArr.optString(j).takeIf { it.isNotBlank() } }
                if (urls.isEmpty()) continue
                val user = obj.optString("username", "").takeIf { it.isNotBlank() }
                val cred = obj.optString("credential", "").takeIf { it.isNotBlank() }
                add(IceServerSpec(urls = urls, username = user, credential = cred))
            }
        }
    }

    fun hostRegister(deviceId: String, deviceName: String, pin: String, hostSecret: String): String =
        JSONObject()
            .put("type", TYPE_HOST_REGISTER)
            .put("deviceId", SavedHost.normalizeDeviceId(deviceId))
            .put("deviceName", deviceName)
            .put("pinHash", pinHash(deviceId, pin))
            .put("hostSecret", hostSecret)
            .toString()

    fun hostUpdatePin(deviceId: String, pin: String): String =
        JSONObject()
            .put("type", TYPE_HOST_UPDATE_PIN)
            .put("pinHash", pinHash(deviceId, pin))
            .toString()

    fun clientConnect(targetDeviceId: String, pin: String, clientName: String): String =
        JSONObject()
            .put("type", TYPE_CLIENT_CONNECT)
            .put("targetDeviceId", SavedHost.normalizeDeviceId(targetDeviceId))
            .put("pinHash", pinHash(targetDeviceId, pin))
            .put("clientName", clientName)
            .toString()

    fun signalOffer(sessionId: String, sdp: String): String =
        JSONObject()
            .put("type", TYPE_SIGNAL_OFFER)
            .put("sessionId", sessionId)
            .put("sdp", sdp)
            .toString()

    fun signalAnswer(sessionId: String, sdp: String): String =
        JSONObject()
            .put("type", TYPE_SIGNAL_ANSWER)
            .put("sessionId", sessionId)
            .put("sdp", sdp)
            .toString()

    fun signalIce(sessionId: String, candidate: String, sdpMid: String?, sdpMLineIndex: Int): String =
        JSONObject()
            .put("type", TYPE_SIGNAL_ICE)
            .put("sessionId", sessionId)
            .put("candidate", candidate)
            .put("sdpMid", sdpMid)
            .put("sdpMLineIndex", sdpMLineIndex)
            .toString()

    fun sessionEnd(sessionId: String): String =
        JSONObject()
            .put("type", TYPE_SESSION_END)
            .put("sessionId", sessionId)
            .toString()

    fun ping(): String = JSONObject().put("type", TYPE_PING).toString()
}

/**
 * Memecah paket biner video (`VideoPacket`) menjadi potongan <= [MAX_CHUNK_PAYLOAD] byte agar
 * 100% aman dikirim lewat WebRTC SCTP DataChannel di semua versi Android & NAT/TURN.
 *
 * Header 8 byte (Big-Endian):
 * - `[0..3]`: messageId (Int)
 * - `[4..5]`: chunkIndex (Unsigned Short)
 * - `[6..7]`: totalChunks (Unsigned Short)
 * - `[8..]` : payload chunk
 */
object DataChannelChunker {
    const val HEADER_SIZE = 8
    const val MAX_CHUNK_PAYLOAD = 15_000

    fun split(messageId: Int, payload: ByteArray): List<ByteArray> {
        if (payload.isEmpty()) return emptyList()
        val totalChunks = (payload.size + MAX_CHUNK_PAYLOAD - 1) / MAX_CHUNK_PAYLOAD
        require(totalChunks in 1..65_535) { "Payload terlalu besar untuk DataChannel: ${payload.size}" }
        val result = ArrayList<ByteArray>(totalChunks)
        var offset = 0
        for (idx in 0 until totalChunks) {
            val len = minOf(MAX_CHUNK_PAYLOAD, payload.size - offset)
            val chunk = ByteArray(HEADER_SIZE + len)
            val buf = ByteBuffer.wrap(chunk, 0, HEADER_SIZE)
            buf.putInt(messageId)
            buf.putShort(idx.toShort())
            buf.putShort(totalChunks.toShort())
            System.arraycopy(payload, offset, chunk, HEADER_SIZE, len)
            result.add(chunk)
            offset += len
        }
        return result
    }
}

/** Menyusun kembali potongan biner dari [DataChannelChunker] secara berurutan pada satu channel. */
class DataChannelReassembler {
    private var activeId = -1
    private var expectedTotal = 0
    private var nextIndex = 0
    private val chunks = ArrayList<ByteArray>()
    private var totalBytes = 0

    fun accept(raw: ByteArray): ByteArray? {
        if (raw.size < DataChannelChunker.HEADER_SIZE) return null
        val buf = ByteBuffer.wrap(raw, 0, DataChannelChunker.HEADER_SIZE)
        val msgId = buf.int
        val index = buf.short.toInt() and 0xFFFF
        val total = buf.short.toInt() and 0xFFFF
        if (total <= 0 || index >= total) return null

        val payloadLen = raw.size - DataChannelChunker.HEADER_SIZE
        if (total == 1 && index == 0) {
            reset()
            val single = ByteArray(payloadLen)
            System.arraycopy(raw, DataChannelChunker.HEADER_SIZE, single, 0, payloadLen)
            return single
        }

        if (msgId != activeId || index != nextIndex || total != expectedTotal) {
            if (index != 0) {
                reset()
                return null
            }
            activeId = msgId
            expectedTotal = total
            nextIndex = 0
            chunks.clear()
            totalBytes = 0
        }

        val part = ByteArray(payloadLen)
        System.arraycopy(raw, DataChannelChunker.HEADER_SIZE, part, 0, payloadLen)
        chunks.add(part)
        totalBytes += payloadLen
        nextIndex++

        if (nextIndex == expectedTotal) {
            val out = ByteArray(totalBytes)
            var pos = 0
            for (c in chunks) {
                System.arraycopy(c, 0, out, pos, c.size)
                pos += c.size
            }
            reset()
            return out
        }
        return null
    }

    fun reset() {
        activeId = -1
        expectedTotal = 0
        nextIndex = 0
        chunks.clear()
        totalBytes = 0
    }
}
