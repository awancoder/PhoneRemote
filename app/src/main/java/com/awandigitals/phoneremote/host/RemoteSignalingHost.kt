package com.awandigitals.phoneremote.host

import com.awandigitals.phoneremote.core.tr
import com.awandigitals.phoneremote.R
import android.content.Context
import android.os.Build
import android.util.Log
import com.awandigitals.phoneremote.core.AppPreferences
import com.awandigitals.phoneremote.core.webrtc.DataChannelChunker
import com.awandigitals.phoneremote.core.webrtc.IceServerSpec
import com.awandigitals.phoneremote.core.webrtc.SignalingProtocol
import com.awandigitals.phoneremote.core.webrtc.SimplePeerConnectionObserver
import com.awandigitals.phoneremote.core.webrtc.WebRtcEngine
import com.awandigitals.phoneremote.core.webrtc.createOfferAwait
import com.awandigitals.phoneremote.core.webrtc.setLocalDescriptionAwait
import com.awandigitals.phoneremote.core.webrtc.setRemoteDescriptionAwait
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.pingInterval
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

sealed interface RemoteRelayState {
    data object Disabled : RemoteRelayState
    data class Connecting(val url: String) : RemoteRelayState
    data class Online(val deviceId: String, val turnConfigured: Boolean) : RemoteRelayState
    data class Error(val message: String) : RemoteRelayState
}

/** Abstraksi satu sesi Client jarak jauh (WebRTC P2P / TURN) yang diterima oleh Host. */
class RemoteHostPeer(
    val sessionId: String,
    val clientName: String,
    private val peerConnection: PeerConnection,
    private val controlChannel: DataChannel,
    private val videoChannel: DataChannel,
    private val onCloseRequest: () -> Unit,
) {
    private val closed = AtomicBoolean(false)
    private val videoMsgSeq = AtomicInteger(0)

    val isVideoOpen: Boolean
        get() = !closed.get() && videoChannel.state() == DataChannel.State.OPEN

    val videoBufferedBytes: Long
        get() = if (closed.get()) 0L else runCatching { videoChannel.bufferedAmount() }.getOrDefault(0L)

    fun sendControlText(text: String): Boolean {
        if (closed.get() || controlChannel.state() != DataChannel.State.OPEN) return false
        return runCatching {
            val bytes = text.toByteArray(Charsets.UTF_8)
            controlChannel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
        }.getOrDefault(false)
    }

    /**
     * Mengirim frame video H.264 lewat WebRTC DataChannel biner (dipecah <= 15 KB per chunk).
     * Mengembalikan false jika buffer SCTP sedang penuh (kongesti) atau channel belum terbuka.
     */
    fun sendVideoPacket(encodedPacket: ByteArray): Boolean {
        if (!isVideoOpen) return false
        if (videoBufferedBytes > MAX_VIDEO_BUFFERED_BYTES) return false
        val chunks = DataChannelChunker.split(videoMsgSeq.incrementAndGet(), encodedPacket)
        return runCatching {
            for (chunk in chunks) {
                if (!videoChannel.send(DataChannel.Buffer(ByteBuffer.wrap(chunk), true))) {
                    return false
                }
            }
            true
        }.getOrDefault(false)
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        onCloseRequest()
        runCatching { controlChannel.close() }
        runCatching { videoChannel.close() }
        runCatching { peerConnection.close() }
        runCatching { peerConnection.dispose() }
    }

    private companion object {
        // Batas buffer SCTP (~192 KB) agar antrean video WebRTC tidak menimbulkan bufferbloat.
        const val MAX_VIDEO_BUFFERED_BYTES = 192L * 1024L
    }
}

/**
 * Mengelola koneksi keluar HP Host ke server signaling Rust (`/signal`) dan menegosiasikan
 * sesi WebRTC (P2P STUN + fallback coturn TURN) untuk setiap Client jarak jauh yang masuk.
 */
class RemoteSignalingHost(
    private val context: Context,
    private val prefs: AppPreferences,
    private val scope: CoroutineScope,
    private val onPeerConnected: (RemoteHostPeer) -> Unit,
    private val onPeerMessage: (sessionId: String, text: String) -> Unit,
    private val onPeerDisconnected: (sessionId: String) -> Unit,
) {
    private val http = HttpClient(CIO) {
        install(WebSockets) {
            pingInterval = 20.seconds
            maxFrameSize = 512 * 1024
        }
        engine {
            requestTimeout = 0
            endpoint.connectTimeout = 8_000
        }
    }

    private val _state = MutableStateFlow<RemoteRelayState>(RemoteRelayState.Disabled)
    val state: StateFlow<RemoteRelayState> = _state.asStateFlow()

    @Volatile
    private var wsSession: DefaultClientWebSocketSession? = null
    private var runnerJob: Job? = null

    private data class ActiveRtc(
        val sessionId: String,
        val pc: PeerConnection,
        val peer: RemoteHostPeer,
        val notifiedConnected: AtomicBoolean = AtomicBoolean(false),
    )

    private val rtcSessions = ConcurrentHashMap<String, ActiveRtc>()

    fun start(rawUrl: String) {
        stop()
        val url = SignalingProtocol.normalizeSignalingUrl(rawUrl)
        if (url.isBlank()) {
            _state.value = RemoteRelayState.Error(context.tr(R.string.err_url_empty))
            return
        }
        runnerJob = scope.launch { connectLoop(url) }
    }

    fun stop() {
        runnerJob?.cancel()
        runnerJob = null
        wsSession = null
        closeAllRtcSessions()
        _state.value = RemoteRelayState.Disabled
    }

    fun notifyPinUpdated() {
        val ws = wsSession ?: return
        val payload = SignalingProtocol.hostUpdatePin(prefs.hostDeviceId.value, prefs.hostPin.value)
        ws.outgoing.trySend(Frame.Text(payload))
    }

    private suspend fun connectLoop(url: String) {
        var attempt = 0
        while (scope.isActive) {
            _state.value = RemoteRelayState.Connecting(url)
            var fatalError: String? = null
            try {
                http.webSocket(urlString = url) {
                    wsSession = this
                    attempt = 0
                    val heartbeat = launch {
                        while (isActive) {
                            delay(20_000)
                            outgoing.trySend(Frame.Text(SignalingProtocol.ping()))
                        }
                    }
                    try {
                        send(
                            Frame.Text(
                                SignalingProtocol.hostRegister(
                                    deviceId = prefs.hostDeviceId.value,
                                    deviceName = Build.MODEL.ifBlank { "Phone Host" },
                                    pin = prefs.hostPin.value,
                                    hostSecret = prefs.hostSecret,
                                )
                            )
                        )
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val err = handleSignalMessage(frame.readText())
                            if (err != null) {
                                fatalError = err
                                break
                            }
                        }
                    } finally {
                        heartbeat.cancel()
                        if (wsSession === this) wsSession = null
                        closeAllRtcSessions()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Koneksi signaling Rust gagal: ${e.message}")
                _state.value = RemoteRelayState.Error(e.message ?: context.tr(R.string.err_signaling_connect))
            }

            if (fatalError != null) {
                _state.value = RemoteRelayState.Error(fatalError!!)
                return
            }

            attempt++
            delay(minOf(2_000L * attempt, 15_000L))
        }
    }

    /** Mengembalikan pesan error fatal jika tidak perlu reconnect otomatis. */
    private fun handleSignalMessage(raw: String): String? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        when (json.optString("type")) {
            SignalingProtocol.TYPE_HOST_REGISTERED -> {
                val deviceId = json.optString("deviceId", prefs.hostDeviceId.value)
                val ice = SignalingProtocol.parseIceServers(json.optJSONArray("iceServers"))
                val hasTurn = ice.any { spec -> spec.urls.any { it.startsWith("turn", ignoreCase = true) } }
                _state.value = RemoteRelayState.Online(deviceId, hasTurn)
                Log.i(TAG, "Host online di server Rust (deviceId=$deviceId, turn=$hasTurn)")
            }

            SignalingProtocol.TYPE_INCOMING_CLIENT -> {
                val sessionId = json.optString("sessionId", "")
                val clientName = json.optString("clientName", "Client").ifBlank { "Client" }
                val ice = SignalingProtocol.parseIceServers(json.optJSONArray("iceServers"))
                if (sessionId.isNotBlank()) {
                    scope.launch { startWebRtcForClient(sessionId, clientName, ice) }
                }
            }

            SignalingProtocol.TYPE_SIGNAL_ANSWER -> {
                val sessionId = json.optString("sessionId", "")
                val sdp = json.optString("sdp", "")
                val active = rtcSessions[sessionId] ?: return null
                scope.launch {
                    runCatching {
                        active.pc.setRemoteDescriptionAwait(
                            SessionDescription(SessionDescription.Type.ANSWER, sdp)
                        )
                    }.onFailure {
                        Log.w(TAG, "Gagal setRemoteDescription answer ($sessionId): ${it.message}")
                        closeRtcSession(sessionId)
                    }
                }
            }

            SignalingProtocol.TYPE_SIGNAL_ICE -> {
                val sessionId = json.optString("sessionId", "")
                val active = rtcSessions[sessionId] ?: return null
                val candidate = json.optString("candidate", "")
                val sdpMid = json.optString("sdpMid", "").takeIf { it.isNotEmpty() }
                val sdpMLineIndex = json.optInt("sdpMLineIndex", 0)
                if (candidate.isNotBlank()) {
                    runCatching {
                        active.pc.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
                    }
                }
            }

            SignalingProtocol.TYPE_SESSION_END -> {
                val sessionId = json.optString("sessionId", "")
                if (sessionId.isNotBlank()) closeRtcSession(sessionId)
            }

            SignalingProtocol.TYPE_ERROR -> {
                val code = json.optString("code", "")
                val message = json.optString("message", context.tr(R.string.err_signaling_server))
                Log.w(TAG, "Signaling error ($code): $message")
                if (code == "DEVICE_ID_TAKEN") return message
            }
        }
        return null
    }

    private suspend fun startWebRtcForClient(
        sessionId: String,
        clientName: String,
        iceServers: List<IceServerSpec>,
    ) {
        closeRtcSession(sessionId)
        val observer = object : SimplePeerConnectionObserver() {
            override fun onIceCandidate(candidate: IceCandidate?) {
                val c = candidate ?: return
                sendSignal(
                    SignalingProtocol.signalIce(
                        sessionId = sessionId,
                        candidate = c.sdp,
                        sdpMid = c.sdpMid,
                        sdpMLineIndex = c.sdpMLineIndex,
                    )
                )
            }

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                Log.d(TAG, "Host ICE ($sessionId) -> $state")
                if (state == PeerConnection.IceConnectionState.FAILED ||
                    state == PeerConnection.IceConnectionState.CLOSED
                ) {
                    closeRtcSession(sessionId)
                }
            }
        }

        val pc = WebRtcEngine.createPeerConnection(context, iceServers, observer)
        if (pc == null) {
            Log.e(TAG, "Gagal membuat PeerConnection untuk sesi $sessionId")
            sendSignal(SignalingProtocol.sessionEnd(sessionId))
            return
        }

        val controlInit = DataChannel.Init().apply { ordered = true }
        val videoInit = DataChannel.Init().apply { ordered = true }
        val controlDc = pc.createDataChannel(SignalingProtocol.CONTROL_CHANNEL, controlInit)
        val videoDc = pc.createDataChannel(SignalingProtocol.VIDEO_CHANNEL, videoInit)

        lateinit var active: ActiveRtc
        val peer = RemoteHostPeer(
            sessionId = sessionId,
            clientName = clientName,
            peerConnection = pc,
            controlChannel = controlDc,
            videoChannel = videoDc,
            onCloseRequest = { sendSignal(SignalingProtocol.sessionEnd(sessionId)) },
        )
        active = ActiveRtc(sessionId, pc, peer)
        rtcSessions[sessionId] = active

        controlDc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() {
                when (controlDc.state()) {
                    DataChannel.State.OPEN -> {
                        if (active.notifiedConnected.compareAndSet(false, true)) {
                            Log.i(TAG, "WebRTC control channel terbuka untuk $clientName ($sessionId)")
                            onPeerConnected(peer)
                        }
                    }

                    DataChannel.State.CLOSED -> closeRtcSession(sessionId)
                    else -> Unit
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                if (buffer.binary) return
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                onPeerMessage(sessionId, String(bytes, Charsets.UTF_8))
            }
        })

        try {
            val offer = pc.createOfferAwait()
            pc.setLocalDescriptionAwait(offer)
            sendSignal(SignalingProtocol.signalOffer(sessionId, offer.description))
        } catch (e: Exception) {
            Log.e(TAG, "Gagal membuat SDP offer ($sessionId): ${e.message}")
            closeRtcSession(sessionId)
        }
    }

    private fun sendSignal(text: String) {
        wsSession?.outgoing?.trySend(Frame.Text(text))
    }

    private fun closeRtcSession(sessionId: String) {
        val removed = rtcSessions.remove(sessionId) ?: return
        removed.peer.close()
        if (removed.notifiedConnected.get()) {
            onPeerDisconnected(sessionId)
        }
    }

    private fun closeAllRtcSessions() {
        val ids = rtcSessions.keys.toList()
        ids.forEach(::closeRtcSession)
    }

    private companion object {
        const val TAG = "RemoteSignalingHost"
    }
}
