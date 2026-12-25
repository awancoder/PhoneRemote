package com.awandigitals.phoneremote.core.network

import android.os.Process
import android.util.Log
import com.awandigitals.phoneremote.core.protocol.VideoPacket
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pengirim frame video mentah di atas TCP dengan `TCP_NODELAY = true` dan `IPTOS_LOWDELAY`,
 * menghilangkan overhead framing WebSocket, channel hop coroutine, dan delay 40ms Nagle/Delayed-ACK.
 */
class RawVideoSender(private val socket: Socket) {
    private val closed = AtomicBoolean(false)
    private val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), SEND_BUF_BYTES))

    /** Mengembalikan false jika socket putus/error sehingga pemanggil dapat fallback/cleanup. */
    fun sendFrame(encodedPacket: ByteArray): Boolean {
        if (closed.get()) return false
        return try {
            out.writeInt(encodedPacket.size)
            out.write(encodedPacket)
            out.flush()
            true
        } catch (e: Exception) {
            Log.d(TAG, "Raw TCP send berakhir: ${e.message}")
            close()
            false
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { out.close() }
        runCatching { socket.close() }
    }

    private companion object {
        const val TAG = "RawVideoSender"
        // Terlalu kecil membatasi throughput (≈ buffer / RTT) saat latensi Wi-Fi melonjak >100 ms;
        // terlalu besar menumpuk frame basi. 128 KB ≈ 0,4 detik pada 2,8 Mbps.
        const val SEND_BUF_BYTES = 128 * 1024
    }
}

/**
 * Server TCP khusus video di sisi Host (port dinamis, autentikasi token dari WebSocket HELLO_ACK).
 */
class RawVideoServer(
    private val onAuthenticated: (token: String, sender: RawVideoSender) -> Boolean,
) {
    private val running = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    val port: Int get() = serverSocket?.localPort ?: 0

    fun start(): Int {
        stop()
        val ss = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress("0.0.0.0", 0))
        }
        serverSocket = ss
        running.set(true)
        val t = Thread({ acceptLoop(ss) }, "RawVideoAccept").apply { isDaemon = true }
        acceptThread = t
        t.start()
        Log.i(TAG, "Raw TCP video server aktif di port ${ss.localPort}")
        return ss.localPort
    }

    fun stop() {
        running.set(false)
        val ss = serverSocket
        serverSocket = null
        runCatching { ss?.close() }
        acceptThread?.interrupt()
        acceptThread = null
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            val client = try {
                ss.accept()
            } catch (_: Exception) {
                break
            }
            // Autentikasi cepat di thread terpisah agar tidak memblokir accept berikutnya.
            Thread({ handleHandshake(client) }, "RawVideoAuth").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handleHandshake(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            runCatching { socket.trafficClass = TOS_VIDEO }
            runCatching { socket.sendBufferSize = 128 * 1024 }
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS

            val dis = DataInputStream(socket.getInputStream())
            val tokenLen = dis.readUnsignedShort()
            if (tokenLen <= 0 || tokenLen > MAX_TOKEN_BYTES) {
                socket.close()
                return
            }
            val tokenBytes = ByteArray(tokenLen)
            dis.readFully(tokenBytes)
            val token = String(tokenBytes, StandardCharsets.UTF_8)

            socket.soTimeout = 0
            val sender = RawVideoSender(socket)
            if (!onAuthenticated(token, sender)) {
                Log.w(TAG, "Token raw TCP video tidak dikenal dari ${socket.inetAddress?.hostAddress}")
                sender.close()
            } else {
                Log.i(TAG, "Raw TCP video terhubung dari ${socket.inetAddress?.hostAddress} (TCP_NODELAY=true)")
            }
        } catch (e: Exception) {
            Log.d(TAG, "Handshake raw TCP gagal: ${e.message}")
            runCatching { socket.close() }
        }
    }

    private companion object {
        const val TAG = "RawVideoServer"
        const val HANDSHAKE_TIMEOUT_MS = 5_000
        const val MAX_TOKEN_BYTES = 128
        // DSCP AF41: router/AP ber-WMM memprioritaskannya di antrean video.
        const val TOS_VIDEO = 0x88
    }
}

/**
 * Penerima frame video mentah di sisi Client pada thread prioritas tinggi (`THREAD_PRIORITY_URGENT_DISPLAY`).
 */
class RawVideoClient(
    private val host: String,
    private val port: Int,
    private val token: String,
    private val onPacket: (VideoPacket) -> Unit,
) {
    private val closed = AtomicBoolean(false)
    @Volatile
    private var socket: Socket? = null
    private var thread: Thread? = null

    fun start() {
        if (closed.get()) return
        val t = Thread({ readLoop() }, "RawVideoReader").apply { isDaemon = true }
        thread = t
        t.start()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket?.close() }
        socket = null
        thread?.interrupt()
        thread = null
    }

    private fun readLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) }
        val sock = Socket()
        socket = sock
        try {
            sock.tcpNoDelay = true
            runCatching { sock.trafficClass = TOS_VIDEO }
            runCatching { sock.receiveBufferSize = 256 * 1024 }
            sock.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)

            // Kirim token autentikasi sekali pakai dari HELLO_ACK.
            val tokenBytes = token.toByteArray(StandardCharsets.UTF_8)
            val dos = DataOutputStream(sock.getOutputStream())
            dos.writeShort(tokenBytes.size)
            dos.write(tokenBytes)
            dos.flush()

            Log.i(TAG, "Raw TCP video tersambung ke $host:$port (TCP_NODELAY=true)")
            val dis = DataInputStream(BufferedInputStream(sock.getInputStream(), RECV_BUF_BYTES))
            while (!closed.get()) {
                val len = dis.readInt()
                if (len <= 0 || len > MAX_FRAME_BYTES) {
                    Log.w(TAG, "Ukuran frame raw TCP tidak valid: $len")
                    break
                }
                val bytes = ByteArray(len)
                dis.readFully(bytes)
                val packet = VideoPacket.decode(bytes) ?: continue
                onPacket(packet)
            }
        } catch (e: Exception) {
            if (!closed.get()) {
                Log.w(TAG, "Raw TCP video berhenti: ${e.message}")
            }
        } finally {
            runCatching { sock.close() }
        }
    }

    private companion object {
        const val TAG = "RawVideoClient"
        const val CONNECT_TIMEOUT_MS = 4_000
        const val RECV_BUF_BYTES = 256 * 1024
        const val MAX_FRAME_BYTES = 4 * 1024 * 1024
        // DSCP AF41: router/AP ber-WMM memprioritaskannya di antrean video.
        const val TOS_VIDEO = 0x88
    }
}
