package com.awandigitals.phoneremote.client

import com.awandigitals.phoneremote.core.tr
import com.awandigitals.phoneremote.R
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.awandigitals.phoneremote.core.AppPreferences
import com.awandigitals.phoneremote.core.Constants
import com.awandigitals.phoneremote.core.HostConnectionMode
import com.awandigitals.phoneremote.core.SavedHost
import com.awandigitals.phoneremote.core.network.RawVideoClient
import com.awandigitals.phoneremote.core.protocol.ActionResult
import com.awandigitals.phoneremote.core.protocol.AppInfo
import com.awandigitals.phoneremote.core.protocol.ErrorCode
import com.awandigitals.phoneremote.core.protocol.GesturePayload
import com.awandigitals.phoneremote.core.protocol.MessageType
import com.awandigitals.phoneremote.core.protocol.NotificationPayload
import com.awandigitals.phoneremote.core.protocol.RemoteMessage
import com.awandigitals.phoneremote.core.protocol.ScreenStatus
import com.awandigitals.phoneremote.core.protocol.VideoPacket
import com.awandigitals.phoneremote.core.webrtc.DataChannelReassembler
import com.awandigitals.phoneremote.core.webrtc.SignalingProtocol
import com.awandigitals.phoneremote.core.webrtc.SimplePeerConnectionObserver
import com.awandigitals.phoneremote.core.webrtc.WebRtcEngine
import com.awandigitals.phoneremote.core.webrtc.createAnswerAwait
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import kotlin.time.Duration.Companion.seconds

sealed interface ClientState {
    data object Disconnected : ClientState

    /** [attempt] > 0 berarti sedang mencoba menyambung ulang setelah koneksi terputus. */
    data class Connecting(val label: String, val attempt: Int, val lastError: String?) : ClientState

    data class Connected(
        val hostId: String?,
        val hostName: String,
        val address: String,
    ) : ClientState

    /** Kegagalan permanen (mis. PIN salah): tidak ada reconnect otomatis. */
    data class Failed(val message: String) : ClientState
}

/**
 * Sisi Client: menjaga koneksi WebSocket ke Host (dengan auto-reconnect), menerima notifikasi/
 * daftar aplikasi, dan mengirim perintah.
 */
class ClientRepository(
    context: Context,
    private val prefs: AppPreferences,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val presenter = MirroredNotificationPresenter(appContext)

    private val http = HttpClient(CIO) {
        install(WebSockets) {
            pingInterval = 15.seconds
            maxFrameSize = MAX_FRAME_BYTES
        }
        engine {
            requestTimeout = 0 // WebSocket berumur panjang; jangan dipotong timeout request
            endpoint.connectTimeout = 5_000
        }
    }

    private val _state = MutableStateFlow<ClientState>(ClientState.Disconnected)
    val state: StateFlow<ClientState> = _state.asStateFlow()

    private val _apps = MutableStateFlow<List<AppInfo>>(emptyList())
    val apps: StateFlow<List<AppInfo>> = _apps.asStateFlow()

    private val _screenStatus = MutableStateFlow(ScreenStatus())
    val screenStatus: StateFlow<ScreenStatus> = _screenStatus.asStateFlow()

    private val _fullscreenMirror = MutableStateFlow(false)
    /** true ketika Client membuka layar mirror penuh (mis. otomatis saat tap notifikasi Host). */
    val fullscreenMirror: StateFlow<Boolean> = _fullscreenMirror.asStateFlow()

    private val _openingHint = MutableStateFlow<String?>(null)
    /** Keterangan singkat saat membuka aplikasi/notifikasi di Host (mis. "Membuka WhatsApp…"). */
    val openingHint: StateFlow<String?> = _openingHint.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** Pesan singkat untuk ditampilkan UI (hasil perintah dari Host). */
    val events: SharedFlow<String> = _events.asSharedFlow()

    @Volatile
    private var session: DefaultClientWebSocketSession? = null
    @Volatile
    private var rawVideoClient: RawVideoClient? = null
    @Volatile
    private var webRtcPeer: PeerConnection? = null
    @Volatile
    private var webRtcControlChannel: DataChannel? = null
    private var job: Job? = null

    @Volatile
    private var wantsScreenStream = false

    private val viewerLock = Any()
    private val activeViewers = LinkedHashMap<Any, (VideoPacket) -> Unit>()

    @Volatile
    private var viewerSnapshot: List<(VideoPacket) -> Unit> = emptyList()

    @Volatile
    private var lastCodecConfig: VideoPacket? = null

    @Volatile
    private var lastKeyframeRequestMs = 0L

    private data class PendingNotifOpen(
        val notifId: String,
        val packageName: String,
        val appName: String,
        val createdAtMs: Long,
    )

    @Volatile
    private var pendingNotifOpen: PendingNotifOpen? = null

    // ------------------------------------------------------------------- koneksi

    fun connect(
        host: String,
        port: Int,
        pin: String,
        hostId: String? = null,
        displayName: String? = null,
    ) {
        job?.cancel()
        closeWebRtc()
        val label = displayName?.takeIf { it.isNotBlank() }?.let { "$it ($host:$port)" } ?: "$host:$port"
        _screenStatus.value = ScreenStatus()
        _fullscreenMirror.value = false
        _openingHint.value = null
        _state.value = ClientState.Connecting(label, attempt = 0, lastError = null)
        job = scope.launch { connectLoop(host, port, pin, hostId, label) }
    }

    /** Menghubungkan Client ke HP Host jarak jauh lewat Server Signaling Rust + Hybrid WebRTC. */
    fun connectInternet(
        signalingUrl: String,
        targetDeviceId: String,
        pin: String,
        hostId: String? = null,
        displayName: String? = null,
    ) {
        job?.cancel()
        closeWebRtc()
        val normalizedUrl = SignalingProtocol.normalizeSignalingUrl(signalingUrl)
        val cleanId = SavedHost.normalizeDeviceId(targetDeviceId)
        val prettyId = SavedHost.formatDeviceId(cleanId)
        val label = displayName?.takeIf { it.isNotBlank() }?.let { "$it ($prettyId)" } ?: prettyId
        _screenStatus.value = ScreenStatus()
        _fullscreenMirror.value = false
        _openingHint.value = null
        _state.value = ClientState.Connecting(label, attempt = 0, lastError = null)
        job = scope.launch {
            connectInternetLoop(
                signalingUrl = normalizedUrl,
                targetDeviceId = cleanId,
                pin = pin,
                hostId = hostId,
                label = label,
            )
        }
    }

    fun disconnect() {
        job?.cancel()
        job = null
        session = null
        rawVideoClient?.close()
        rawVideoClient = null
        closeWebRtc()
        wantsScreenStream = false
        lastCodecConfig = null
        pendingNotifOpen = null
        _apps.value = emptyList()
        _screenStatus.value = ScreenStatus()
        _fullscreenMirror.value = false
        _openingHint.value = null
        _state.value = ClientState.Disconnected
    }

    private fun closeWebRtc() {
        val dc = webRtcControlChannel
        webRtcControlChannel = null
        runCatching { dc?.close() }
        val pc = webRtcPeer
        webRtcPeer = null
        runCatching { pc?.close() }
        runCatching { pc?.dispose() }
    }

    private suspend fun connectLoop(
        host: String,
        port: Int,
        pin: String,
        hostId: String?,
        label: String,
    ) {
        var attempt = 0
        var lastError: String? = null
        while (scope.isActive) {
            _state.value = ClientState.Connecting(label, attempt, lastError)
            var fatal: String? = null
            try {
                http.webSocket(host = host, port = port, path = Constants.WS_PATH) {
                    session = this
                    try {
                        send(
                            Frame.Text(
                                RemoteMessage(
                                    MessageType.HELLO,
                                    JSONObject()
                                        .put("deviceName", Build.MODEL)
                                        .put("pin", pin)
                                        .put("protocol", Constants.PROTOCOL_VERSION),
                                ).encode()
                            )
                        )
                        for (frame in incoming) {
                            when (frame) {
                                is Frame.Text -> {
                                    val message = RemoteMessage.decode(frame.readText()) ?: continue
                                    fatal = handle(message, host, port, pin, hostId) ?: fatal
                                }

                                is Frame.Binary -> {
                                    val packet = VideoPacket.decode(frame.data) ?: continue
                                    dispatchVideoPacket(packet)
                                }

                                else -> Unit
                            }
                        }
                    } finally {
                        rawVideoClient?.close()
                        rawVideoClient = null
                        if (session === this) session = null
                    }
                }
                if (fatal == null) lastError = appContext.tr(R.string.err_host_closed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Koneksi gagal: ${e.message}")
                lastError = e.message ?: e.javaClass.simpleName
            }

            if (fatal != null) {
                _apps.value = emptyList()
                _screenStatus.value = ScreenStatus()
                lastCodecConfig = null
                _state.value = ClientState.Failed(fatal!!)
                return
            }

            _apps.value = emptyList()
            _screenStatus.value = ScreenStatus()
            lastCodecConfig = null
            attempt++
            _state.value = ClientState.Connecting(label, attempt, lastError)
            delay(minOf(RETRY_BASE_MS * attempt, RETRY_MAX_MS))
        }
    }

    private suspend fun connectInternetLoop(
        signalingUrl: String,
        targetDeviceId: String,
        pin: String,
        hostId: String?,
        label: String,
    ) {
        if (signalingUrl.isBlank() || targetDeviceId.length < 6) {
            _state.value = ClientState.Failed(appContext.tr(R.string.err_invalid_url))
            return
        }
        var attempt = 0
        var lastError: String? = null
        while (scope.isActive) {
            _state.value = ClientState.Connecting(label, attempt, lastError)
            var fatal: String? = null
            try {
                http.webSocket(urlString = signalingUrl) {
                    val ws = this
                    var activeSessionId: String? = null
                    val rtcClosed = CompletableDeferred<String>()
                    val reassembler = DataChannelReassembler()
                    val pendingIce = ArrayList<IceCandidate>()
                    var remoteDescSet = false

                    val heartbeat = launch {
                        while (isActive) {
                            delay(20_000)
                            ws.outgoing.trySend(Frame.Text(SignalingProtocol.ping()))
                        }
                    }

                    try {
                        ws.send(
                            Frame.Text(
                                SignalingProtocol.clientConnect(
                                    targetDeviceId = targetDeviceId,
                                    pin = pin,
                                    clientName = Build.MODEL.ifBlank { "Client" },
                                )
                            )
                        )

                        for (frame in ws.incoming) {
                            if (rtcClosed.isCompleted) break
                            if (frame !is Frame.Text) continue
                            val json = runCatching { JSONObject(frame.readText()) }.getOrNull() ?: continue
                            when (json.optString("type")) {
                                SignalingProtocol.TYPE_SESSION_READY -> {
                                    val sid = json.optString("sessionId", "")
                                    val iceServers = SignalingProtocol.parseIceServers(json.optJSONArray("iceServers"))
                                    activeSessionId = sid
                                    closeWebRtc()
                                    val observer = object : SimplePeerConnectionObserver() {
                                        override fun onIceCandidate(candidate: IceCandidate?) {
                                            val c = candidate ?: return
                                            ws.outgoing.trySend(
                                                Frame.Text(
                                                    SignalingProtocol.signalIce(
                                                        sessionId = sid,
                                                        candidate = c.sdp,
                                                        sdpMid = c.sdpMid,
                                                        sdpMLineIndex = c.sdpMLineIndex,
                                                    )
                                                )
                                            )
                                        }

                                        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                                            Log.d(TAG, "Client ICE ($sid) -> $state")
                                            if (state == PeerConnection.IceConnectionState.FAILED ||
                                                state == PeerConnection.IceConnectionState.CLOSED
                                            ) {
                                                rtcClosed.complete(appContext.tr(R.string.err_webrtc_lost, state.toString()))
                                                ws.outgoing.close()
                                            }
                                        }

                                        override fun onDataChannel(channel: DataChannel?) {
                                            val dc = channel ?: return
                                            when (dc.label()) {
                                                SignalingProtocol.CONTROL_CHANNEL -> {
                                                    webRtcControlChannel = dc
                                                    dc.registerObserver(object : DataChannel.Observer {
                                                        override fun onBufferedAmountChange(p0: Long) = Unit
                                                        override fun onStateChange() {
                                                            if (dc.state() == DataChannel.State.CLOSED) {
                                                                rtcClosed.complete(appContext.tr(R.string.err_webrtc_channel))
                                                                ws.outgoing.close()
                                                            }
                                                        }

                                                        override fun onMessage(buffer: DataChannel.Buffer) {
                                                            if (buffer.binary) return
                                                            val bytes = ByteArray(buffer.data.remaining())
                                                            buffer.data.get(bytes)
                                                            val message = RemoteMessage.decode(String(bytes, Charsets.UTF_8))
                                                                ?: return
                                                            val f = handle(
                                                                message = message,
                                                                host = targetDeviceId,
                                                                port = 0,
                                                                pin = pin,
                                                                hostId = hostId,
                                                                mode = HostConnectionMode.INTERNET,
                                                                deviceId = targetDeviceId,
                                                                signalingUrl = signalingUrl,
                                                            )
                                                            if (f != null) {
                                                                fatal = f
                                                                rtcClosed.complete(f)
                                                                ws.outgoing.close()
                                                            }
                                                        }
                                                    })
                                                }

                                                SignalingProtocol.VIDEO_CHANNEL -> {
                                                    dc.registerObserver(object : DataChannel.Observer {
                                                        override fun onBufferedAmountChange(p0: Long) = Unit
                                                        override fun onStateChange() = Unit
                                                        override fun onMessage(buffer: DataChannel.Buffer) {
                                                            if (!buffer.binary) return
                                                            val bytes = ByteArray(buffer.data.remaining())
                                                            buffer.data.get(bytes)
                                                            val assembled = reassembler.accept(bytes) ?: return
                                                            val packet = VideoPacket.decode(assembled) ?: return
                                                            dispatchVideoPacket(packet)
                                                        }
                                                    })
                                                }
                                            }
                                        }
                                    }
                                    val pc = WebRtcEngine.createPeerConnection(appContext, iceServers, observer)
                                    if (pc == null) {
                                        lastError = appContext.tr(R.string.err_webrtc_create)
                                        break
                                    }
                                    webRtcPeer = pc
                                }

                                SignalingProtocol.TYPE_SIGNAL_OFFER -> {
                                    val sid = json.optString("sessionId", "")
                                    val sdp = json.optString("sdp", "")
                                    val pc = webRtcPeer ?: continue
                                    if (sid != activeSessionId || sdp.isBlank()) continue
                                    try {
                                        pc.setRemoteDescriptionAwait(
                                            SessionDescription(SessionDescription.Type.OFFER, sdp)
                                        )
                                        remoteDescSet = true
                                        for (cand in pendingIce) {
                                            runCatching { pc.addIceCandidate(cand) }
                                        }
                                        pendingIce.clear()
                                        val answer = pc.createAnswerAwait()
                                        pc.setLocalDescriptionAwait(answer)
                                        ws.send(Frame.Text(SignalingProtocol.signalAnswer(sid, answer.description)))
                                    } catch (e: Exception) {
                                        Log.w(TAG, "Negosiasi SDP WebRTC gagal: ${e.message}")
                                        lastError = e.message ?: appContext.tr(R.string.err_webrtc_negotiate)
                                        break
                                    }
                                }

                                SignalingProtocol.TYPE_SIGNAL_ICE -> {
                                    val sid = json.optString("sessionId", "")
                                    if (sid != activeSessionId) continue
                                    val candStr = json.optString("candidate", "")
                                    val sdpMid = json.optString("sdpMid", "").takeIf { it.isNotEmpty() }
                                    val idx = json.optInt("sdpMLineIndex", 0)
                                    if (candStr.isBlank()) continue
                                    val cand = IceCandidate(sdpMid, idx, candStr)
                                    val pc = webRtcPeer
                                    if (pc != null && remoteDescSet) {
                                        runCatching { pc.addIceCandidate(cand) }
                                    } else {
                                        pendingIce.add(cand)
                                    }
                                }

                                SignalingProtocol.TYPE_SESSION_END -> {
                                    lastError = json.optString("reason", appContext.tr(R.string.err_session_closed))
                                    break
                                }

                                SignalingProtocol.TYPE_ERROR -> {
                                    val code = json.optString("code", "")
                                    val text = json.optString("message", appContext.tr(R.string.err_signaling))
                                    if (code == ErrorCode.AUTH_FAILED || code == ErrorCode.LOCKED_OUT) {
                                        fatal = text
                                        break
                                    }
                                    lastError = text
                                    break
                                }
                            }
                        }
                    } finally {
                        heartbeat.cancel()
                        activeSessionId?.let { sid ->
                            runCatching { ws.outgoing.trySend(Frame.Text(SignalingProtocol.sessionEnd(sid))) }
                        }
                        closeWebRtc()
                    }
                }
                if (fatal == null && lastError == null) lastError = appContext.tr(R.string.err_signaling_lost)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Koneksi Internet gagal: ${e.message}")
                lastError = e.message ?: e.javaClass.simpleName
            }

            if (fatal != null) {
                _apps.value = emptyList()
                _screenStatus.value = ScreenStatus()
                lastCodecConfig = null
                _state.value = ClientState.Failed(fatal!!)
                return
            }

            _apps.value = emptyList()
            _screenStatus.value = ScreenStatus()
            lastCodecConfig = null
            attempt++
            _state.value = ClientState.Connecting(label, attempt, lastError)
            delay(minOf(RETRY_BASE_MS * attempt, RETRY_MAX_MS))
        }
    }

    /** Mengembalikan pesan error jika kegagalan bersifat permanen (tidak perlu reconnect). */
    private fun handle(
        message: RemoteMessage,
        host: String,
        port: Int,
        pin: String,
        hostId: String?,
        mode: HostConnectionMode = HostConnectionMode.LAN,
        deviceId: String = "",
        signalingUrl: String = "",
    ): String? {
        val p = message.payload
        when (message.type) {
            MessageType.HELLO_ACK -> {
                val resolvedName = p.optString("deviceName", "Host").ifBlank { "Host" }
                val saved = prefs.markHostConnected(
                    hostId = hostId,
                    address = host,
                    port = port,
                    resolvedHostName = resolvedName,
                    pin = pin,
                    mode = mode,
                    deviceId = deviceId,
                    signalingUrl = signalingUrl,
                )
                _state.value = ClientState.Connected(
                    hostId = saved.id,
                    hostName = saved.name,
                    address = saved.endpointLabel,
                )
                if (mode == HostConnectionMode.LAN) {
                    val videoPort = p.optInt("videoPort", 0)
                    val videoToken = p.optString("videoToken", "")
                    rawVideoClient?.close()
                    rawVideoClient = null
                    if (videoPort in 1..65535 && videoToken.isNotBlank()) {
                        rawVideoClient = RawVideoClient(
                            host = host,
                            port = videoPort,
                            token = videoToken,
                            onPacket = ::dispatchVideoPacket,
                        ).also { it.start() }
                    }
                }
                if (wantsScreenStream) {
                    send(MessageType.SCREEN_START)
                }
                val pending = pendingNotifOpen
                pendingNotifOpen = null
                if (pending != null && System.currentTimeMillis() - pending.createdAtMs <= PENDING_NOTIF_TTL_MS) {
                    openNotification(pending.notifId, pending.packageName)
                }
            }

            MessageType.SCREEN_STATUS -> {
                _screenStatus.value = ScreenStatus.fromJson(p)
                requestMirrorIfNeeded()
            }

            MessageType.APP_LIST -> _apps.value = AppInfo.listFromJson(p)

            MessageType.NOTIFICATION_POSTED ->
                NotificationPayload.fromJson(p)?.let(presenter::show)

            MessageType.NOTIFICATION_REMOVED -> presenter.cancel(p.optString("notifId", ""))

            MessageType.ACTION_RESULT -> {
                val r = ActionResult.fromJson(p)
                // Saat mirroring layar aktif, hasil gesture/navigasi/buka app sudah terlihat langsung
                // di layar video; hanya tampilkan notifikasi snackbar jika terjadi kegagalan agar tidak
                // menutupi layar (mis. kolom ketik WhatsApp).
                val showMessage = when {
                    r.message.isBlank() -> false
                    !r.success -> true
                    r.action == MessageType.ACTION_WAKE_AND_UNLOCK && !_fullscreenMirror.value -> true
                    else -> false
                }
                if (showMessage) _events.tryEmit(r.message)
            }

            MessageType.ERROR -> {
                val code = p.optString("code")
                val text = p.optString("message", appContext.tr(R.string.err_from_host))
                if (code == ErrorCode.AUTH_FAILED || code == ErrorCode.LOCKED_OUT) return text
                _events.tryEmit(text)
            }
        }
        return null
    }

    // -------------------------------------------------------------------- perintah

    fun send(type: String, payload: JSONObject = JSONObject()): Boolean {
        val encoded = RemoteMessage(type, payload).encode()
        val dc = webRtcControlChannel
        if (dc != null && dc.state() == DataChannel.State.OPEN) {
            return runCatching {
                val bytes = encoded.toByteArray(Charsets.UTF_8)
                dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
            }.getOrDefault(false)
        }
        val s = session ?: return false
        return s.outgoing.trySend(Frame.Text(encoded)).isSuccess
    }

    fun wakeAndUnlock() {
        send(MessageType.ACTION_WAKE_AND_UNLOCK)
        if (!_screenStatus.value.available) startHostMirror()
    }

    fun startHostMirror() {
        send(MessageType.ACTION_START_MIRROR)
    }

    /** Sekali per pembukaan layar penuh, agar mirror yang sengaja dimatikan Host tidak dipaksa nyala lagi. */
    private var mirrorRequested = false

    private fun requestMirrorIfNeeded() {
        if (mirrorRequested || !_fullscreenMirror.value) return
        if (_state.value !is ClientState.Connected) return
        mirrorRequested = true
        if (!_screenStatus.value.available) startHostMirror()
    }

    fun openNotification(notifId: String, packageName: String) = send(
        MessageType.ACTION_OPEN_NOTIF,
        JSONObject().put("notifId", notifId).put("packageName", packageName),
    )

    fun launchApp(packageName: String) =
        send(MessageType.ACTION_LAUNCH_APP, JSONObject().put("packageName", packageName))

    fun gesture(g: GesturePayload) = send(MessageType.ACTION_GESTURE, g.toJson())

    fun touch(phase: String, x: Float, y: Float) = send(
        MessageType.ACTION_TOUCH,
        JSONObject().put("phase", phase).put("x", x.toDouble()).put("y", y.toDouble()),
    )

    fun globalAction(name: String) =
        send(MessageType.ACTION_GLOBAL, JSONObject().put("name", name))

    fun requestAppList() = send(MessageType.REQUEST_APP_LIST)

    // ------------------------------------------------------------ screen mirror

    private fun dispatchVideoPacket(packet: VideoPacket) {
        if (packet.isCodecConfig) {
            lastCodecConfig = packet
        }
        val sinks = viewerSnapshot
        for (i in sinks.indices) {
            sinks[i](packet)
        }
    }

    /**
     * Mendaftarkan viewer layar mirror (aman terhadap transisi tab <-> layar penuh).
     * Otomatis mengirim `SCREEN_START` ke Host saat viewer pertama bergabung.
     */
    fun attachMirrorViewer(sink: (VideoPacket) -> Unit): Any {
        val token = Any()
        val shouldStart: Boolean
        synchronized(viewerLock) {
            shouldStart = activeViewers.isEmpty()
            activeViewers[token] = sink
            viewerSnapshot = activeViewers.values.toList()
            wantsScreenStream = true
        }
        lastCodecConfig?.let(sink::invoke)
        if (shouldStart) {
            lastKeyframeRequestMs = SystemClock.elapsedRealtime()
            send(MessageType.SCREEN_START)
        } else {
            requestKeyframe(force = true)
        }
        return token
    }

    /** Melepas viewer; mengirim `SCREEN_STOP` hanya jika tidak ada viewer lain yang tersisa. */
    fun detachMirrorViewer(token: Any) {
        val shouldStop: Boolean
        synchronized(viewerLock) {
            activeViewers.remove(token)
            viewerSnapshot = activeViewers.values.toList()
            shouldStop = activeViewers.isEmpty()
            if (shouldStop) wantsScreenStream = false
        }
        if (shouldStop) {
            send(MessageType.SCREEN_STOP)
        }
    }

    fun requestKeyframe(force: Boolean = false) {
        if (!wantsScreenStream) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastKeyframeRequestMs < KEYFRAME_REQUEST_COOLDOWN_MS) return
        lastKeyframeRequestMs = now
        send(MessageType.SCREEN_REQUEST_KEYFRAME, JSONObject().put("force", force))
    }

    fun openAppMirror(appName: String) =
        enterFullscreenMirror(appContext.tr(R.string.opening_on_host, appName))

    fun enterFullscreenMirror(hint: String? = null) {
        _openingHint.value = hint
        _fullscreenMirror.value = true
        mirrorRequested = false
        requestMirrorIfNeeded()
    }

    fun exitFullscreenMirror() {
        _fullscreenMirror.value = false
        _openingHint.value = null
    }

    fun clearOpeningHint() {
        _openingHint.value = null
    }

    /**
     * Dipanggil saat pengguna mengetuk notifikasi mirror dari system tray HP Client:
     * membuka tampilan layar mirror penuh di aplikasi Client sekaligus memerintahkan Host
     * bangun/unlock dan membuka ruang chat/aplikasi pengirim notifikasi tersebut.
     */
    fun handleNotificationLaunch(notifId: String, packageName: String, appName: String) {
        val label = appName.ifBlank { packageName.ifBlank { appContext.tr(R.string.generic_app) } }
        val hint = appContext.tr(R.string.opening_on_host, label)
        when (_state.value) {
            is ClientState.Connected -> {
                enterFullscreenMirror(hint)
                openNotification(notifId, packageName)
            }

            is ClientState.Connecting -> {
                pendingNotifOpen = PendingNotifOpen(notifId, packageName, appName, System.currentTimeMillis())
                enterFullscreenMirror(hint)
            }

            else -> {
                _events.tryEmit(appContext.tr(R.string.err_not_connected, label))
            }
        }
    }

    private companion object {
        const val TAG = "ClientRepository"
        const val MAX_FRAME_BYTES = 4L * 1024 * 1024
        const val RETRY_BASE_MS = 2_000L
        const val RETRY_MAX_MS = 10_000L
        const val PENDING_NOTIF_TTL_MS = 15_000L
        const val KEYFRAME_REQUEST_COOLDOWN_MS = 800L
    }
}
