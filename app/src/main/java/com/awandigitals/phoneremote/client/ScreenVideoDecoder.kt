package com.awandigitals.phoneremote.client

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import kotlin.math.abs
import android.util.Log
import android.view.Surface
import com.awandigitals.phoneremote.core.protocol.VideoPacket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware H.264 (AVC) video decoder di sisi Client memakai mode Asynchronous [MediaCodec.Callback]
 * di atas satu [HandlerThread] prioritas tinggi (`THREAD_PRIORITY_URGENT_DISPLAY`).
 *
 * Keunggulan dibanding polling sinkron:
 * - Output frame langsung dirender ke [Surface] (`releaseOutputBuffer(idx, true)`) begitu VPU
 *   selesai men-decode (<1 ms), tanpa menunggu paket jaringan berikutnya dan tanpa frame nyangkut.
 * - Tidak pernah memblokir dengan `dequeueInputBuffer(timeout)` atau salah memicu keyframe storm.
 * - Antrean paket dibatasi ([MAX_PENDING_PACKETS]) sehingga latensi tidak pernah menumpuk.
 */
class ScreenVideoDecoder(
    private val onFirstFrame: () -> Unit,
    private val onVideoSize: (width: Int, height: Int) -> Unit,
    private val onNeedKeyframe: (force: Boolean) -> Unit,
) {
    private val handlerThread = HandlerThread(
        "ScreenDecoder",
        Process.THREAD_PRIORITY_URGENT_DISPLAY,
    ).apply { start() }
    private val codecHandler = Handler(handlerThread.looper)

    private val released = AtomicBoolean(false)

    // Antrean masuk dari thread WebSocket -> thread decoder (terbatas, bebas alokasi Runnable per frame).
    private val incomingLock = Any()
    private val incomingQueue = ArrayDeque<VideoPacket>(MAX_PENDING_PACKETS + 2)
    private var incomingOverflowed = false

    // Semua state di bawah HANYA diakses dari thread `handlerThread` (codecHandler).
    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private var codecGeneration = 0L
    private var configuredWidth = 0
    private var configuredHeight = 0
    private var awaitingKeyFrame = true
    private var renderedFirstFrame = false
    private var lastConfig: VideoPacket? = null
    private var pendingCodecConfig: VideoPacket? = null

    private val availableInputIndices = ArrayDeque<Int>(8)
    private val readyPackets = ArrayDeque<VideoPacket>(MAX_PENDING_PACKETS + 2)

    // Telemetry ringan & pacing di thread decoder (log tiap 2 detik).
    private var lastLocalPtsUs = 0L
    private var lastRenderNs = 0L
    private var statWindowStartMs = 0L
    private var statQueuedFrames = 0
    private var statRenderedFrames = 0
    private var statSkippedFrames = 0
    private var statDecodeMsSum = 0L
    private val ptsToEnqueueMs = LinkedHashMap<Long, Long>(32)


    fun attachSurface(newSurface: Surface) {
        if (released.get()) return
        codecHandler.post {
            if (released.get()) return@post
            releaseCodecLocked()
            surface = newSurface
            renderedFirstFrame = false
            awaitingKeyFrame = true
            val cfg = lastConfig
            if (cfg != null) {
                configureAndStartLocked(cfg)
            }
            onNeedKeyframe(true)
        }
    }

    /**
     * Melepas surface dan menunggu sebentar secara sinkron agar [MediaCodec] benar-benar berhenti
     * merender sebelum sistem menghancurkan native Surface (wajib untuk [android.view.SurfaceView]).
     */
    fun detachSurface() {
        if (released.get()) return
        if (Thread.currentThread() === handlerThread) {
            releaseCodecLocked()
            surface = null
            renderedFirstFrame = false
            awaitingKeyFrame = true
            return
        }
        val latch = CountDownLatch(1)
        val posted = codecHandler.post {
            try {
                releaseCodecLocked()
                surface = null
                renderedFirstFrame = false
                awaitingKeyFrame = true
            } finally {
                latch.countDown()
            }
        }
        if (posted) {
            runCatching { latch.await(DETACH_SYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        }
    }

    // Diagnostik patah-patah: jeda terpanjang antar paket tiba dalam satu jendela statistik.
    private var lastArrivalMs = 0L
    @Volatile private var maxArrivalGapMs = 0L
    private val ptsToHostUs = LinkedHashMap<Long, Long>()
    private var lastShownHostUs = 0L
    private var lastShownMs = 0L
    private var statStutter = 0
    private var statContinuous = 0

    // Penyangga jitter: paket ditahan sebentar lalu diputar mengikuti irama timestamp Host, sehingga
    // jeda kirim-ulang TCP di Wi-Fi tidak langsung terlihat sebagai patah-patah.
    private val jitterToken = Any()
    private var baseTransitMs = Double.NaN
    private var lastDueMs = 0L

    /** Hanya dipanggil dari thread penerima jaringan. */
    fun submitPacket(packet: VideoPacket) {
        if (released.get()) return
        val now = SystemClock.uptimeMillis()
        var due = now
        if (!packet.isCodecConfig) {
            if (lastArrivalMs != 0L) {
                maxArrivalGapMs = maxOf(maxArrivalGapMs, SystemClock.elapsedRealtime() - lastArrivalMs)
            }
            lastArrivalMs = SystemClock.elapsedRealtime()

            // Selisih jam Host-Client = transit tercepat yang pernah terlihat (dinaikkan pelan
            // agar ikut pergeseran jam). Lompatan besar berarti stream baru.
            val ptsMs = packet.ptsUs / 1_000.0
            val transit = now - ptsMs
            baseTransitMs = if (baseTransitMs.isNaN() || abs(transit - baseTransitMs) > RESYNC_MS) {
                transit
            } else {
                minOf(baseTransitMs + CLOCK_DRIFT_MS, transit)
            }
            due = (ptsMs + baseTransitMs + JITTER_BUFFER_MS).toLong().coerceIn(now, now + JITTER_BUFFER_MS)
        }
        lastDueMs = maxOf(due, lastDueMs)
        codecHandler.postAtTime(
            {
                if (!released.get()) {
                    enqueue(packet)
                    drainIncomingAndPumpLocked()
                }
            },
            jitterToken,
            lastDueMs,
        )
    }

    private fun enqueue(packet: VideoPacket) {
        synchronized(incomingLock) {
            when {
                packet.isCodecConfig -> {
                    incomingQueue.addLast(packet)
                }

                packet.isKeyFrame -> {
                    // Keyframe baru menggantikan delta lama yang belum sempat ter-decode agar latensi tetap nol.
                    while (incomingQueue.isNotEmpty() && !incomingQueue.last().isCodecConfig) {
                        incomingQueue.removeLast()
                    }
                    incomingQueue.addLast(packet)
                }

                incomingQueue.size >= MAX_PENDING_PACKETS -> {
                    // Decoder tertinggal cukup jauh: buang delta tertunda dan minta keyframe segar.
                    incomingQueue.removeAll { !it.isCodecConfig }
                    incomingOverflowed = true
                }

                else -> {
                    incomingQueue.addLast(packet)
                }
            }
        }
    }

    fun reset() {
        if (released.get()) return
        codecHandler.removeCallbacksAndMessages(jitterToken)
        synchronized(incomingLock) {
            incomingQueue.clear()
            incomingOverflowed = false
        }
        codecHandler.post {
            releaseCodecLocked()
            readyPackets.clear()
            lastConfig = null
            renderedFirstFrame = false
            awaitingKeyFrame = true
        }
    }

    /** Dipanggil saat stream dimulai ulang (mis. kembali dari background) agar callback frame pertama aktif lagi. */
    fun markAwaitingFirstFrame() {
        if (released.get()) return
        codecHandler.post {
            renderedFirstFrame = false
            awaitingKeyFrame = true
            onNeedKeyframe(true)
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        codecHandler.removeCallbacksAndMessages(jitterToken)
        synchronized(incomingLock) {
            incomingQueue.clear()
            incomingOverflowed = false
        }
        codecHandler.post {
            releaseCodecLocked()
            readyPackets.clear()
            surface = null
            lastConfig = null
            handlerThread.quitSafely()
        }
    }

    // ------------------------------------------------------------------ codec thread

    private fun drainIncomingAndPumpLocked() {
        var overflowed = false
        synchronized(incomingLock) {
            if (incomingOverflowed) {
                overflowed = true
                incomingOverflowed = false
            }
            while (incomingQueue.isNotEmpty()) {
                val p = incomingQueue.removeFirst()
                if (p.isKeyFrame) {
                    while (readyPackets.isNotEmpty() && !readyPackets.last().isCodecConfig) {
                        readyPackets.removeLast()
                    }
                }
                readyPackets.addLast(p)
            }
        }
        if (overflowed) {
            readyPackets.removeAll { !it.isCodecConfig && !it.isKeyFrame }
            awaitingKeyFrame = true
            onNeedKeyframe(false)
        }
        pumpInputLocked()
    }

    private fun pumpInputLocked() {
        // 1) Jika baru saja configure codec, kirim paket CSD (SPS/PPS) lebih dulu.
        while (pendingCodecConfig != null && availableInputIndices.isNotEmpty()) {
            val decoder = codec ?: break
            val cfg = pendingCodecConfig ?: break
            val inIndex = availableInputIndices.removeFirst()
            pendingCodecConfig = null
            queueBufferLocked(decoder, inIndex, cfg, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
            if (codec == null) return
        }

        // 2) Proses paket video dalam antrean.
        while (readyPackets.isNotEmpty()) {
            val packet = readyPackets.first()

            if (packet.isCodecConfig) {
                readyPackets.removeFirst()
                lastConfig = packet
                if (surface == null) continue
                if (codec == null || configuredWidth != packet.width || configuredHeight != packet.height) {
                    configureAndStartLocked(packet)
                    return
                } else {
                    pendingCodecConfig = packet
                    if (availableInputIndices.isNotEmpty()) {
                        val decoder = codec ?: return
                        val inIndex = availableInputIndices.removeFirst()
                        pendingCodecConfig = null
                        queueBufferLocked(decoder, inIndex, packet, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
                        if (codec == null) return
                    }
                }
                continue
            }

            if (surface == null) {
                readyPackets.removeFirst()
                continue
            }

            if (codec == null) {
                val cfg = lastConfig
                if (cfg != null && cfg.width == packet.width && cfg.height == packet.height) {
                    configureAndStartLocked(cfg)
                    // Tunggu onInputBufferAvailable untuk memproses CSD lalu paket ini.
                    return
                } else {
                    readyPackets.removeFirst()
                    onNeedKeyframe(false)
                    continue
                }
            }

            if (packet.width != configuredWidth || packet.height != configuredHeight) {
                // Orientasi/ukuran berubah sebelum CSD baru tiba; reset & tunggu CSD baru.
                releaseCodecLocked()
                readyPackets.removeFirst()
                awaitingKeyFrame = true
                onNeedKeyframe(true)
                continue
            }

            if (awaitingKeyFrame) {
                if (!packet.isKeyFrame) {
                    readyPackets.removeFirst()
                    continue
                }
                awaitingKeyFrame = false
            }

            if (pendingCodecConfig != null || availableInputIndices.isEmpty()) {
                // Tidak ada input buffer kosong saat ini; tunggu onInputBufferAvailable (jangan buang!).
                return
            }

            val decoder = codec ?: return
            val inIndex = availableInputIndices.removeFirst()
            readyPackets.removeFirst()
            val flags = if (packet.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            queueBufferLocked(decoder, inIndex, packet, flags)
            if (codec == null) return
        }
    }

    private fun nextLocalPtsUs(): Long {
        val nowUs = System.nanoTime() / 1_000L
        val next = if (nowUs > lastLocalPtsUs) nowUs else lastLocalPtsUs + 1L
        lastLocalPtsUs = next
        return next
    }

    private fun hasQueuedBacklog(): Boolean {
        if (readyPackets.size >= 2) return true
        return synchronized(incomingLock) { incomingQueue.size >= 2 }
    }

    private fun queueBufferLocked(
        decoder: MediaCodec,
        inIndex: Int,
        packet: VideoPacket,
        flags: Int,
    ) {
        try {
            val buf = decoder.getInputBuffer(inIndex)
            if (buf == null) {
                decoder.queueInputBuffer(inIndex, 0, 0, 0L, 0)
                return
            }
            buf.clear()
            if (packet.length > buf.capacity()) {
                Log.w(TAG, "Paket (${packet.length}B) melebihi kapasitas input buffer (${buf.capacity()}B)")
                decoder.queueInputBuffer(inIndex, 0, 0, 0L, 0)
                if (!packet.isCodecConfig) {
                    awaitingKeyFrame = true
                    onNeedKeyframe(false)
                }
                return
            }
            // Jangan kirim ptsUs mentah dari jam HP Host (uptime antar HP bisa beda berhari-hari
            // dan membuat SurfaceView BLASTBufferQueue error/stall). Pakai jam lokal Client.
            val localPtsUs = if (packet.isCodecConfig) 0L else nextLocalPtsUs()
            buf.put(packet.data, packet.offset, packet.length)
            decoder.queueInputBuffer(inIndex, 0, packet.length, localPtsUs, flags)
            if (!packet.isCodecConfig) {
                statQueuedFrames++
                ptsToEnqueueMs[localPtsUs] = SystemClock.elapsedRealtime()
                ptsToHostUs[localPtsUs] = packet.ptsUs
                if (ptsToHostUs.size > 32) ptsToHostUs.remove(ptsToHostUs.keys.first())
                if (ptsToEnqueueMs.size > 32) {
                    val oldest = ptsToEnqueueMs.entries.iterator().next().key
                    ptsToEnqueueMs.remove(oldest)
                }
            }
        } catch (e: Exception) {
            handleCodecErrorLocked("queueInputBuffer gagal: ${e.message}")
        }
    }

    private fun configureAndStartLocked(configPacket: VideoPacket) {
        val targetSurface = surface ?: return
        releaseCodecLocked()

        val w = configPacket.width
        val h = configPacket.height
        val decoder = try {
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        } catch (e: Exception) {
            Log.e(TAG, "Gagal membuat decoder AVC", e)
            return
        }

        val gen = ++codecGeneration
        val callback = object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(mc: MediaCodec, index: Int) {
                if (released.get() || gen != codecGeneration || mc !== codec) return
                availableInputIndices.addLast(index)
                pumpInputLocked()
            }

            override fun onOutputBufferAvailable(
                mc: MediaCodec,
                index: Int,
                info: MediaCodec.BufferInfo,
            ) {
                if (released.get() || gen != codecGeneration || mc !== codec) return
                try {
                    // Pada mode output-to-Surface, beberapa chipset melaporkan info.size == 0
                    // untuk frame valid karena data tidak disalin ke memori CPU.
                    val isEosOnly = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 && info.size == 0
                    val nowMs = SystemClock.elapsedRealtime()
                    ptsToEnqueueMs.remove(info.presentationTimeUs)?.let { enqMs ->
                        statDecodeMsSum += (nowMs - enqMs).coerceAtLeast(0L)
                    }

                    val nowNs = System.nanoTime()
                    // Hanya lewati frame jika benar-benar terjadi burst sangat rapat (< 2 ms)
                    // DAN masih ada backlog >= 2 paket baru di antrean agar tidak membuang frame scroll normal.
                    val skipBurstFrame = renderedFirstFrame &&
                        (nowNs - lastRenderNs) < MIN_RENDER_INTERVAL_NS &&
                        hasQueuedBacklog()

                    if (isEosOnly || skipBurstFrame) {
                        mc.releaseOutputBuffer(index, false)
                        if (skipBurstFrame) statSkippedFrames++
                    } else {
                        // Beri timestamp jam lokal Client saat ini agar SurfaceFlinger langsung
                        // menampilkan frame pada vsync terdekat tanpa error timestamp lintas HP.
                        mc.releaseOutputBuffer(index, nowNs)
                        lastRenderNs = nowNs
                        if (!renderedFirstFrame) {
                            renderedFirstFrame = true
                            onFirstFrame()
                        }
                        statRenderedFrames++
                        // "Tersendat" = tampil >33 ms lebih lambat dari irama Host (layar diam diabaikan).
                        ptsToHostUs.remove(info.presentationTimeUs)?.let { hostUs ->
                            val sourceGapMs = (hostUs - lastShownHostUs) / 1_000L
                            if (lastShownHostUs != 0L && sourceGapMs in 1..50) {
                                statContinuous++
                                if (nowMs - lastShownMs > sourceGapMs + STUTTER_MS) statStutter++
                            }
                            lastShownHostUs = hostUs
                            lastShownMs = nowMs
                        }
                    }

                    if (statWindowStartMs == 0L) {
                        statWindowStartMs = nowMs
                    } else {
                        val elapsed = nowMs - statWindowStartMs
                        if (elapsed >= STATS_INTERVAL_MS) {
                            val totalOut = statRenderedFrames + statSkippedFrames
                            val inFps = statQueuedFrames * 1000.0 / elapsed
                            val outFps = statRenderedFrames * 1000.0 / elapsed
                            val avgDecMs = if (totalOut > 0) statDecodeMsSum.toDouble() / totalOut else 0.0
                            Log.d(
                                TAG,
                                String.format(
                                    "Stats dec: in=%.1f fps, render=%.1f fps, skip=%d, avgDec=%.1f ms (pending=%d), jedaMaks=%d ms, tersendat=%d/%d",
                                    inFps, outFps, statSkippedFrames, avgDecMs, ptsToEnqueueMs.size, maxArrivalGapMs, statStutter, statContinuous,
                                ),
                            )
                            statWindowStartMs = nowMs
                            statQueuedFrames = 0
                            statRenderedFrames = 0
                            statSkippedFrames = 0
                            statDecodeMsSum = 0L
                            maxArrivalGapMs = 0L
                            statStutter = 0
                            statContinuous = 0
                        }
                    }
                } catch (e: Exception) {
                    handleCodecErrorLocked("releaseOutputBuffer gagal: ${e.message}")
                }
            }

            override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                if (released.get() || gen != codecGeneration || mc !== codec) return
                handleCodecErrorLocked("MediaCodec onError: ${e.diagnosticInfo}")
            }

            override fun onOutputFormatChanged(mc: MediaCodec, format: MediaFormat) {
                if (released.get() || gen != codecGeneration || mc !== codec) return
                val outW = resolveDimension(format, "crop-left", "crop-right", MediaFormat.KEY_WIDTH)
                val outH = resolveDimension(format, "crop-top", "crop-bottom", MediaFormat.KEY_HEIGHT)
                if (outW > 0 && outH > 0) onVideoSize(outW, outH)
            }
        }

        try {
            val profiles = listOf(
                "max-low-latency" to buildDecoderFormat(w, h, operatingRate = Short.MAX_VALUE.toInt(), vendorHints = true),
                "high-fps" to buildDecoderFormat(w, h, operatingRate = TARGET_FPS, vendorHints = false),
                "plain" to MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h),
            )
            var configuredLabel: String? = null
            var lastError: Exception? = null
            for ((label, format) in profiles) {
                try {
                    decoder.setCallback(callback, codecHandler)
                    decoder.configure(format, targetSurface, null, 0)
                    configuredLabel = label
                    break
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "Configure decoder profil $label ditolak: ${e.message}")
                    runCatching { decoder.reset() }
                }
            }
            if (configuredLabel == null) {
                throw lastError ?: IllegalStateException("Semua profil decoder gagal")
            }
            decoder.start()
            Log.i(TAG, "Decoder H.264 async aktif (${w}x${h}, codec=${decoder.name}, profil=$configuredLabel)")
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menjalankan decoder ${w}x${h}", e)
            runCatching { decoder.release() }
            return
        }

        codec = decoder
        configuredWidth = w
        configuredHeight = h
        awaitingKeyFrame = true
        pendingCodecConfig = configPacket
        statWindowStartMs = SystemClock.elapsedRealtime()
        lastRenderNs = 0L
        statQueuedFrames = 0
        statRenderedFrames = 0
        statSkippedFrames = 0
        statDecodeMsSum = 0L
        ptsToEnqueueMs.clear()
        onVideoSize(w, h)
    }

    private fun buildDecoderFormat(
        width: Int,
        height: Int,
        operatingRate: Int,
        vendorHints: Boolean,
    ): MediaFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
        // Beritahu HAL/ResourceManager bahwa stream adalah 60fps (bukan default 30fps) dan
        // jalankan VPU pada frekuensi tinggi agar latensi decode minimal.
        setInteger(MediaFormat.KEY_FRAME_RATE, TARGET_FPS)
        setInteger(MediaFormat.KEY_OPERATING_RATE, operatingRate)
        setInteger(MediaFormat.KEY_PRIORITY, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        if (vendorHints) {
            // Hint low-latency khusus decoder MediaTek (Helio/Dimensity) & Qualcomm lama.
            setInteger("vdec-lowlatency", 1)
            setInteger("vendor.low-latency.enable", 1)
        }
    }

    private fun resolveDimension(
        format: MediaFormat,
        cropStartKey: String,
        cropEndKey: String,
        sizeKey: String,
    ): Int {
        if (format.containsKey(cropStartKey) && format.containsKey(cropEndKey)) {
            val cropped = format.getInteger(cropEndKey) - format.getInteger(cropStartKey) + 1
            if (cropped > 0) return cropped
        }
        return if (format.containsKey(sizeKey)) format.getInteger(sizeKey) else 0
    }

    private fun handleCodecErrorLocked(reason: String) {
        Log.w(TAG, "Reset decoder karena error: $reason")
        releaseCodecLocked()
        readyPackets.removeAll { !it.isCodecConfig }
        awaitingKeyFrame = true
        onNeedKeyframe(false)
    }

    private fun releaseCodecLocked() {
        codecGeneration++
        availableInputIndices.clear()
        pendingCodecConfig = null
        val old = codec
        codec = null
        configuredWidth = 0
        configuredHeight = 0
        if (old != null) {
            runCatching { old.stop() }
            runCatching { old.release() }
        }
    }

    private companion object {
        const val TAG = "ScreenVideoDecoder"
        const val MAX_PENDING_PACKETS = 6
        const val DETACH_SYNC_TIMEOUT_MS = 300L
        const val TARGET_FPS = 60
        const val MIN_RENDER_INTERVAL_NS = 2_000_000L // 2 ms: hanya cegah burst mikro, tidak membuang frame scroll normal
        const val JITTER_BUFFER_MS = 30L
        const val CLOCK_DRIFT_MS = 0.02
        const val RESYNC_MS = 3_000.0
        const val STUTTER_MS = 33L
        const val STATS_INTERVAL_MS = 2_000L
    }
}
