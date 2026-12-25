package com.awandigitals.phoneremote.host

import com.awandigitals.phoneremote.core.tr
import com.awandigitals.phoneremote.R
import android.app.PendingIntent
import android.content.Context
import android.media.projection.MediaProjection
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.awandigitals.phoneremote.core.AppPreferences
import com.awandigitals.phoneremote.core.Constants
import com.awandigitals.phoneremote.core.network.NetworkUtils
import com.awandigitals.phoneremote.core.network.RawVideoSender
import com.awandigitals.phoneremote.core.network.RawVideoServer
import com.awandigitals.phoneremote.core.protocol.ActionResult
import com.awandigitals.phoneremote.core.protocol.AppInfo
import com.awandigitals.phoneremote.core.protocol.ErrorCode
import com.awandigitals.phoneremote.core.protocol.MessageType
import com.awandigitals.phoneremote.core.protocol.NotificationPayload
import com.awandigitals.phoneremote.core.protocol.RemoteMessage
import com.awandigitals.phoneremote.core.protocol.ScreenStatus
import com.awandigitals.phoneremote.core.protocol.VideoPacket
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.origin
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState
    data class Running(val ip: String?, val port: Int) : ServerState
    data class Failed(val message: String) : ServerState
}

data class ConnectedClient(val id: String, val name: String, val address: String)

/**
 * Jantung sisi Host: menjalankan Ktor CIO WebSocket server, mengautentikasi Client (PIN),
 * mem-broadcast notifikasi, dan meneruskan perintah ke [RemoteAccessibilityService].
 */
class HostRepository(
    private val context: Context,
    private val prefs: AppPreferences,
    private val scope: CoroutineScope,
) {
    val notificationStore = NotificationStore()
    private val appsProvider = InstalledAppsProvider(context)

    private val lifecycleMutex = Mutex()
    private var server: EmbeddedServer<*, *>? = null
    private val rawVideoServer = RawVideoServer(::attachRawVideoSender)

    private class VideoSendQueue {
        private val lock = Any()
        private var pendingConfig: ByteArray? = null
        private val frames = ArrayDeque<ByteArray>()
        private var waitingForKeyframe = false
        private val signal = Channel<Unit>(Channel.CONFLATED)

        /** Mengembalikan true jika terjadi drop P-frame dan perlu meminta keyframe baru. */
        fun enqueue(packet: VideoPacket, encoded: ByteArray): Boolean {
            var needKeyframe = false
            synchronized(lock) {
                when {
                    packet.isCodecConfig -> {
                        pendingConfig = encoded
                        signal.trySend(Unit)
                    }

                    packet.isKeyFrame -> {
                        frames.clear()
                        waitingForKeyframe = false
                        frames.addLast(encoded)
                        signal.trySend(Unit)
                    }

                    waitingForKeyframe -> {
                        // Tunggu keyframe baru agar decoder tidak korup.
                    }

                    frames.size >= MAX_QUEUED_VIDEO_FRAMES -> {
                        frames.clear()
                        waitingForKeyframe = true
                        needKeyframe = true
                    }

                    else -> {
                        frames.addLast(encoded)
                        signal.trySend(Unit)
                    }
                }
            }
            return needKeyframe
        }

        suspend fun drainTo(sendBytes: suspend (ByteArray) -> Unit) {
            for (ignored in signal) {
                while (true) {
                    val next = synchronized(lock) {
                        val cfg = pendingConfig
                        if (cfg != null) {
                            pendingConfig = null
                            cfg
                        } else {
                            frames.removeFirstOrNull()
                        }
                    } ?: break
                    sendBytes(next)
                }
            }
        }

        fun close() {
            synchronized(lock) {
                pendingConfig = null
                frames.clear()
            }
            signal.close()
        }
    }

    private class LiveSession(
        val id: String,
        val name: String,
        val address: String,
        val videoToken: String,
        val outbox: Channel<String>,
        val videoQueue: VideoSendQueue = VideoSendQueue(),
        @Volatile var watchingScreen: Boolean = false,
        @Volatile var rawSender: RawVideoSender? = null,
        @Volatile var remotePeer: RemoteHostPeer? = null,
        @Volatile var writerJob: Job? = null,
        @Volatile var videoWriterJob: Job? = null,
    ) {
        fun attachRawSender(sender: RawVideoSender) {
            val prev = rawSender
            rawSender = sender
            prev?.close()
        }

        fun clearRawSender(target: RawVideoSender? = null) {
            val cur = rawSender
            if (target == null || cur === target) {
                rawSender = null
                cur?.close()
            }
        }
    }

    private val sessions = ConcurrentHashMap<String, LiveSession>()
    private val sessionsByVideoToken = ConcurrentHashMap<String, LiveSession>()

    private var onProjectionEndedListener: (() -> Unit)? = null

    private val screenMirror = ScreenMirrorManager(
        context = context,
        onPacket = ::onEncodedVideoPacket,
        onProjectionEnded = { onProjectionEndedListener?.invoke() },
    )

    private val remoteSignaling = RemoteSignalingHost(
        context = context,
        prefs = prefs,
        scope = scope,
        onPeerConnected = ::onRemoteWebRtcPeerConnected,
        onPeerMessage = ::onRemoteWebRtcPeerMessage,
        onPeerDisconnected = ::onRemoteWebRtcPeerDisconnected,
    )

    val screenStatus: StateFlow<ScreenStatus> = screenMirror.status
    val remoteRelayState: StateFlow<RemoteRelayState> = remoteSignaling.state

    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _clients = MutableStateFlow<List<ConnectedClient>>(emptyList())
    val clients: StateFlow<List<ConnectedClient>> = _clients.asStateFlow()

    val isRunning: Boolean get() = _state.value is ServerState.Running

    init {
        scope.launch {
            screenMirror.status.collect { status ->
                broadcast(status.toMessage())
            }
        }
        scope.launch {
            prefs.hostPin.drop(1).collect {
                remoteSignaling.notifyPinUpdated()
            }
        }
        scope.launch {
            combine(_state, prefs.remoteAccessEnabled, prefs.signalingUrl) { st, enabled, url ->
                Triple(st is ServerState.Running, enabled, url.trim())
            }
                .distinctUntilChanged()
                .collect { (running, enabled, url) ->
                    if (running && enabled && url.isNotEmpty()) {
                        remoteSignaling.start(url)
                    } else {
                        remoteSignaling.stop()
                    }
                }
        }
    }

    private class FailedAttempts(var count: Int, var windowStart: Long)

    private val failedAttempts = ConcurrentHashMap<String, FailedAttempts>()

    // ------------------------------------------------------------------ lifecycle

    suspend fun start(port: Int = Constants.SERVER_PORT) = lifecycleMutex.withLock {
        if (server != null) return@withLock
        _state.value = ServerState.Starting
        try {
            val engine = embeddedServer(CIO, port = port, host = "0.0.0.0") {
                install(WebSockets) {
                    pingPeriod = 15.seconds
                    timeout = 30.seconds
                    maxFrameSize = MAX_FRAME_BYTES
                    masking = false
                }
                routing {
                    webSocket(Constants.WS_PATH) { handleSession(this) }
                }
            }
            withContext(Dispatchers.IO) {
                engine.start(wait = false)
                runCatching { rawVideoServer.start() }
                    .onFailure { Log.w(TAG, "Raw TCP video server gagal start, fallback WebSocket: ${it.message}") }
            }
            server = engine
            // Menunggu bind selesai; melempar exception jika port sudah dipakai.
            val actualPort = engine.engine.resolvedConnectors().firstOrNull()?.port ?: port
            _state.value = ServerState.Running(NetworkUtils.localIpv4(context), actualPort)
            Log.i(TAG, "Server berjalan di port $actualPort (videoTcpPort=${rawVideoServer.port})")
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(TAG, "Gagal menjalankan server", t)
            rawVideoServer.stop()
            runCatching { server?.stop(0, 0) }
            server = null
            _state.value = ServerState.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    suspend fun stop() = lifecycleMutex.withLock {
        val running = server
        server = null
        remoteSignaling.stop()
        rawVideoServer.stop()
        sessions.values.forEach {
            it.watchingScreen = false
            it.clearRawSender()
            it.remotePeer?.close()
            it.writerJob?.cancel()
            it.videoWriterJob?.cancel()
            it.outbox.close()
            it.videoQueue.close()
        }
        sessions.clear()
        sessionsByVideoToken.clear()
        screenMirror.setWatcherCount(0)
        _clients.value = emptyList()
        if (running != null) {
            withContext(Dispatchers.IO) { runCatching { running.stop(300, 1_500) } }
        }
        notificationStore.clear()
        // Pertahankan Failed agar UI tetap bisa menampilkan penyebab kegagalan start.
        if (_state.value !is ServerState.Failed) _state.value = ServerState.Stopped
    }

    // ------------------------------------------------------------- screen mirror

    fun setOnProjectionEndedListener(listener: (() -> Unit)?) {
        onProjectionEndedListener = listener
    }

    fun attachMediaProjection(projection: MediaProjection) {
        screenMirror.attachProjection(projection)
        screenMirror.setWatcherCount(countScreenWatchers())
    }

    fun stopMediaProjection() {
        screenMirror.releaseProjection(notifyExternal = false)
    }

    private fun attachRawVideoSender(token: String, sender: RawVideoSender): Boolean {
        val live = sessionsByVideoToken[token] ?: return false
        live.attachRawSender(sender)
        if (live.watchingScreen) {
            screenMirror.latestCodecConfig()?.let { (packet, bytes) ->
                live.videoQueue.enqueue(packet, bytes)
            }
            screenMirror.requestSyncFrame(force = true)
        }
        return true
    }

    // -------------------------------------------------------- WebRTC Internet peers

    private fun onRemoteWebRtcPeerConnected(peer: RemoteHostPeer) {
        val liveId = "rtc:${peer.sessionId}"
        val live = LiveSession(
            id = liveId,
            name = peer.clientName,
            address = "Internet (WebRTC)",
            videoToken = "",
            outbox = Channel(Channel.UNLIMITED),
            remotePeer = peer,
        )
        sessions[liveId] = live
        publishClients()

        live.writerJob = scope.launch(Dispatchers.IO) {
            for (text in live.outbox) {
                if (!peer.sendControlText(text)) break
            }
        }
        live.videoWriterJob = scope.launch(Dispatchers.IO) {
            var statStartMs = SystemClock.elapsedRealtime()
            var statFrames = 0
            live.videoQueue.drainTo { bytes ->
                if (!peer.sendVideoPacket(bytes)) {
                    screenMirror.notifyNetworkCongestion()
                } else {
                    statFrames++
                    val now = SystemClock.elapsedRealtime()
                    val elapsed = now - statStartMs
                    if (elapsed >= 2_000L) {
                        val fps = statFrames * 1000.0 / elapsed
                        val bufKb = peer.videoBufferedBytes / 1024
                        if (bufKb > 96) {
                            screenMirror.notifyNetworkCongestion()
                        } else if (bufKb < 24 && statFrames >= 20) {
                            screenMirror.notifyNetworkHealthy()
                        }
                        Log.d(TAG, String.format("Stats tx(webrtc): %.1f fps, sctpBuf=%d KB", fps, bufKb))
                        statStartMs = now
                        statFrames = 0
                    }
                }
            }
        }

        scope.launch {
            val ack = JSONObject()
                .put("deviceName", Build.MODEL)
                .put("protocol", Constants.PROTOCOL_VERSION)
                .put("transport", "webrtc")
            live.outbox.trySend(RemoteMessage(MessageType.HELLO_ACK, ack).encode())
            live.outbox.trySend(screenMirror.status.value.toMessage().encode())
            live.outbox.trySend(appListMessage().encode())
        }
    }

    private fun onRemoteWebRtcPeerMessage(sessionId: String, text: String) {
        val live = sessions["rtc:$sessionId"] ?: return
        val message = RemoteMessage.decode(text) ?: return
        dispatch(live, message)
    }

    private fun onRemoteWebRtcPeerDisconnected(sessionId: String) {
        val live = sessions.remove("rtc:$sessionId") ?: return
        live.watchingScreen = false
        live.outbox.close()
        live.videoQueue.close()
        live.writerJob?.cancel()
        live.videoWriterJob?.cancel()
        screenMirror.setWatcherCount(countScreenWatchers())
        publishClients()
    }

    private fun countScreenWatchers(): Int = sessions.values.count { it.watchingScreen }

    private fun onEncodedVideoPacket(packet: VideoPacket, encoded: ByteArray) {
        var requestSync = false
        for (session in sessions.values) {
            if (!session.watchingScreen) continue
            if (session.videoQueue.enqueue(packet, encoded)) {
                requestSync = true
            }
        }
        if (requestSync) {
            screenMirror.notifyNetworkCongestion()
            screenMirror.requestSyncFrame(force = false)
        }
    }

    /** Memperbarui IP yang ditampilkan (mis. setelah pindah jaringan). */
    fun refreshAddress() {
        val s = _state.value
        if (s is ServerState.Running) _state.value = s.copy(ip = NetworkUtils.localIpv4(context))
    }

    // ------------------------------------------------------------ notifikasi keluar

    fun onNotificationPosted(payload: NotificationPayload, pendingIntent: PendingIntent?) {
        if (!isRunning) return
        notificationStore.put(payload.notifId, payload.packageName, pendingIntent)
        broadcast(RemoteMessage(MessageType.NOTIFICATION_POSTED, payload.toJson()))
    }

    /** Mengirim 1 notifikasi uji ke semua Client terhubung untuk memverifikasi jalur penerusan. */
    fun sendTestNotification(): Boolean {
        if (!isRunning || sessions.isEmpty()) return false
        val payload = NotificationPayload(
            notifId = "test|${System.currentTimeMillis()}",
            packageName = context.packageName,
            appName = context.tr(R.string.test_app),
            title = context.tr(R.string.test_title, Build.MODEL),
            text = context.tr(R.string.test_text),
            postTime = System.currentTimeMillis(),
        )
        broadcast(RemoteMessage(MessageType.NOTIFICATION_POSTED, payload.toJson()))
        return true
    }

    fun onNotificationRemoved(notifId: String) {
        if (!isRunning) return
        notificationStore.remove(notifId)
        broadcast(RemoteMessage(MessageType.NOTIFICATION_REMOVED, JSONObject().put("notifId", notifId)))
    }

    private fun broadcast(message: RemoteMessage) {
        if (sessions.isEmpty()) return
        val text = message.encode()
        sessions.values.forEach { it.outbox.trySend(text) }
    }

    // ------------------------------------------------------------------- session

    private suspend fun handleSession(ws: DefaultWebSocketServerSession) {
        val remote = ws.call.request.origin.remoteHost

        if (isLockedOut(remote)) {
            rejectAndClose(ws, ErrorCode.LOCKED_OUT, context.tr(R.string.err_locked))
            return
        }

        // 1) Handshake: pesan pertama WAJIB HELLO yang berisi PIN yang benar.
        val hello = withTimeoutOrNull(Constants.HELLO_TIMEOUT_MS) { ws.receiveMessage() }
        if (hello == null || hello.type != MessageType.HELLO) {
            rejectAndClose(ws, ErrorCode.BAD_REQUEST, context.tr(R.string.err_hello))
            return
        }
        val givenPin = hello.payload.optString("pin", "")
        if (!pinMatches(givenPin)) {
            registerFailure(remote)
            rejectAndClose(ws, ErrorCode.AUTH_FAILED, context.tr(R.string.err_pin))
            return
        }
        failedAttempts.remove(remote)

        // 2) Terdaftar. Semua tulisan ke Client lewat satu outbox agar urutan pesan terjaga.
        val live = LiveSession(
            id = UUID.randomUUID().toString(),
            name = hello.payload.optString("deviceName", "Client").ifBlank { "Client" },
            address = remote,
            videoToken = UUID.randomUUID().toString(),
            outbox = Channel(Channel.UNLIMITED),
        )
        sessions[live.id] = live
        sessionsByVideoToken[live.videoToken] = live
        publishClients()

        val writer = ws.launch {
            for (text in live.outbox) ws.send(Frame.Text(text))
        }
        val videoWriter = ws.launch(Dispatchers.IO) {
            var statStartMs = SystemClock.elapsedRealtime()
            var statFrames = 0
            var statSendMs = 0L
            live.videoQueue.drainTo { bytes ->
                val t0 = SystemClock.elapsedRealtime()
                val raw = live.rawSender
                val sentViaRaw = raw != null && raw.sendFrame(bytes)
                if (!sentViaRaw) {
                    if (raw != null) live.clearRawSender(raw)
                    ws.send(Frame.Binary(true, bytes))
                }
                val t1 = SystemClock.elapsedRealtime()
                val sendMs = (t1 - t0).coerceAtLeast(0L)
                if (sendMs >= 20L) {
                    screenMirror.notifyNetworkCongestion()
                }
                statFrames++
                statSendMs += sendMs
                val elapsed = t1 - statStartMs
                if (elapsed >= 2_000L) {
                    val fps = statFrames * 1000.0 / elapsed
                    val avgMs = statSendMs.toDouble() / statFrames.coerceAtLeast(1)
                    if (avgMs > 8.0) {
                        screenMirror.notifyNetworkCongestion()
                    } else if (avgMs < 3.5 && statFrames >= 20) {
                        screenMirror.notifyNetworkHealthy()
                    }
                    val mode = if (sentViaRaw) "raw-tcp" else "ws"
                    Log.d(TAG, String.format("Stats tx(%s): %.1f fps, avgSend=%.1f ms", mode, fps, avgMs))
                    statStartMs = t1
                    statFrames = 0
                    statSendMs = 0L
                }
            }
        }

        try {
            val ack = JSONObject()
                .put("deviceName", Build.MODEL)
                .put("protocol", Constants.PROTOCOL_VERSION)
            val tcpVideoPort = rawVideoServer.port
            if (tcpVideoPort > 0) {
                ack.put("videoPort", tcpVideoPort)
                ack.put("videoToken", live.videoToken)
            }
            live.outbox.trySend(RemoteMessage(MessageType.HELLO_ACK, ack).encode())
            live.outbox.trySend(screenMirror.status.value.toMessage().encode())
            live.outbox.trySend(appListMessage().encode())

            for (frame in ws.incoming) {
                if (frame !is Frame.Text) continue
                val message = RemoteMessage.decode(frame.readText()) ?: continue
                dispatch(live, message)
            }
        } finally {
            live.watchingScreen = false
            sessions.remove(live.id)
            sessionsByVideoToken.remove(live.videoToken)
            live.clearRawSender()
            live.outbox.close()
            live.videoQueue.close()
            writer.cancel()
            videoWriter.cancel()
            screenMirror.setWatcherCount(countScreenWatchers())
            publishClients()
        }
    }

    private fun dispatch(live: LiveSession, message: RemoteMessage) {
        when (message.type) {
            MessageType.REQUEST_APP_LIST -> scope.launch {
                live.outbox.trySend(appListMessage().encode())
            }

            MessageType.SCREEN_START -> {
                live.watchingScreen = true
                live.outbox.trySend(screenMirror.status.value.toMessage().encode())
                screenMirror.setWatcherCount(countScreenWatchers())
                screenMirror.latestCodecConfig()?.let { (packet, bytes) ->
                    live.videoQueue.enqueue(packet, bytes)
                }
                screenMirror.requestSyncFrame(force = true)
            }

            MessageType.SCREEN_STOP -> {
                live.watchingScreen = false
                screenMirror.setWatcherCount(countScreenWatchers())
            }

            MessageType.SCREEN_REQUEST_KEYFRAME -> {
                if (live.watchingScreen) {
                    val force = message.payload.optBoolean("force", false)
                    screenMirror.latestCodecConfig()?.let { (packet, bytes) ->
                        live.videoQueue.enqueue(packet, bytes)
                    }
                    screenMirror.requestSyncFrame(force = force)
                }
            }

            MessageType.ACTION_START_MIRROR -> scope.launch {
                val result = startMirrorForClient()
                Log.i(TAG, "${message.type} dari ${live.name}: success=${result.success} \"${result.message}\"")
                live.outbox.trySend(result.toMessage().encode())
            }

            // Langsung diteruskan tanpa coroutine agar urutan DOWN/MOVE/UP terjaga.
            MessageType.ACTION_TOUCH -> RemoteAccessibilityService.instance?.touch(message.payload)

            in MessageType.COMMANDS -> scope.launch {
                val result = execute(message)
                Log.i(TAG, "${message.type} dari ${live.name}: success=${result.success} \"${result.message}\"")
                live.outbox.trySend(result.toMessage().encode())
            }

            else -> Log.d(TAG, "Pesan diabaikan: ${message.type}")
        }
    }

    private suspend fun startMirrorForClient(): ActionResult {
        val action = MessageType.ACTION_START_MIRROR
        if (!prefs.remoteMirrorStart.value) {
            return ActionResult(action, false, context.tr(R.string.err_remote_start_off))
        }
        val service = RemoteAccessibilityService.instance
            ?: return ActionResult(action, false, context.tr(R.string.err_a11y_off))
        return service.startScreenMirror { screenMirror.status.value.available }
    }

    private suspend fun execute(message: RemoteMessage): ActionResult {
        val service = RemoteAccessibilityService.instance
            ?: return ActionResult(
                message.type,
                false,
                context.tr(R.string.err_a11y_off_long),
            )
        return try {
            service.execute(message)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(TAG, "Eksekusi ${message.type} gagal", t)
            ActionResult(message.type, false, context.tr(R.string.failed_with, t.message ?: t.javaClass.simpleName))
        }
    }

    private suspend fun appListMessage(): RemoteMessage {
        val apps = withContext(Dispatchers.IO) { appsProvider.launchableApps() }
        return RemoteMessage(MessageType.APP_LIST, AppInfo.listToJson(apps))
    }

    private fun publishClients() {
        _clients.value = sessions.values.map { ConnectedClient(it.id, it.name, it.address) }
    }

    // ------------------------------------------------------------------ keamanan

    private fun pinMatches(given: String): Boolean =
        MessageDigest.isEqual(given.toByteArray(), prefs.hostPin.value.toByteArray())

    private fun isLockedOut(remote: String): Boolean {
        val attempts = failedAttempts[remote] ?: return false
        if (System.currentTimeMillis() - attempts.windowStart > Constants.LOCKOUT_MS) {
            failedAttempts.remove(remote)
            return false
        }
        return attempts.count >= Constants.MAX_FAILED_PIN_ATTEMPTS
    }

    private fun registerFailure(remote: String) {
        val now = System.currentTimeMillis()
        val attempts = failedAttempts.compute(remote) { _, old ->
            if (old == null || now - old.windowStart > Constants.LOCKOUT_MS) FailedAttempts(1, now)
            else old.also { it.count++ }
        }
        Log.w(TAG, "PIN salah dari $remote (percobaan ke-${attempts?.count})")
    }

    private suspend fun rejectAndClose(ws: DefaultWebSocketServerSession, code: String, message: String) {
        runCatching {
            ws.send(
                Frame.Text(
                    RemoteMessage(
                        MessageType.ERROR,
                        JSONObject().put("code", code).put("message", message),
                    ).encode()
                )
            )
            ws.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, code))
        }
    }

    private suspend fun DefaultWebSocketServerSession.receiveMessage(): RemoteMessage? {
        for (frame in incoming) {
            if (frame is Frame.Text) return RemoteMessage.decode(frame.readText())
        }
        return null
    }

    private companion object {
        const val TAG = "HostRepository"
        const val MAX_FRAME_BYTES = 4L * 1024 * 1024
        // Batas ketat (~130ms @ 60fps): cukup menyerap jitter singkat tanpa menumpuk delay panjang.
        const val MAX_QUEUED_VIDEO_FRAMES = 8
    }
}
