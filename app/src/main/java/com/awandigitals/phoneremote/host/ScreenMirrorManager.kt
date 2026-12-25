package com.awandigitals.phoneremote.host

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import com.awandigitals.phoneremote.core.protocol.ScreenStatus
import com.awandigitals.phoneremote.core.protocol.VideoPacket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream

/**
 * Mengelola capture layar HP Host memakai [MediaProjection] + [VirtualDisplay] dan meng-encode
 * menjadi stream H.264 (AVC) low-latency memakai hardware [MediaCodec].
 *
 * Desain hemat daya & ramah Android 14+:
 * - [VirtualDisplay] dibuat sekali saat izin [MediaProjection] diberikan dan tetap hidup selama
 *   sesi aktif, sehingga izin tidak perlu diminta ulang saat Client bolak-balik membuka/menutup mirror.
 * - [MediaCodec] encoder hanya berjalan saat ada minimal 1 Client yang menonton (`watcherCount > 0`);
 *   ketika tidak ada penonton, surface di-detach (`virtualDisplay.surface = null`) sehingga beban
 *   CPU & baterai 0%.
 */
class ScreenMirrorManager(
    context: Context,
    private val onPacket: (VideoPacket, ByteArray) -> Unit,
    private val onProjectionEnded: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val lock = Any()

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureWidth = 0
    private var captureHeight = 0
    private var densityDpi = DisplayMetrics.DENSITY_DEFAULT

    private var watcherCount = 0

    @Volatile
    private var encoder: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var encoderThread: Thread? = null

    @Volatile
    private var encoding = false

    @Volatile
    private var lastCodecConfigPacket: Pair<VideoPacket, ByteArray>? = null

    @Volatile
    private var lastSyncFrameRequestMs = 0L

    @Volatile
    private var currentBitrateBps = BITRATE_BPS

    @Volatile
    private var lastBitrateAdjustMs = 0L

    private val _status = MutableStateFlow(ScreenStatus())
    val status: StateFlow<ScreenStatus> = _status.asStateFlow()

    val isAvailable: Boolean get() = _status.value.available

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection dihentikan oleh sistem")
            releaseProjection(notifyExternal = true)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                handlePossibleDisplayChange()
            }
        }
    }

    fun attachProjection(newProjection: MediaProjection) {
        synchronized(lock) {
            releaseProjectionLocked(notifyExternal = false)

            val (w, h, dpi) = computeCaptureDimensions()
            captureWidth = w
            captureHeight = h
            densityDpi = dpi
            projection = newProjection

            // Android 14+ WAJIB mendaftarkan callback sebelum createVirtualDisplay().
            newProjection.registerCallback(projectionCallback, mainHandler)

            val vd = try {
                newProjection.createVirtualDisplay(
                    "PhoneRemoteMirror",
                    captureWidth,
                    captureHeight,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    null,
                    null,
                    mainHandler,
                )
            } catch (e: Exception) {
                Log.e(TAG, "Gagal membuat VirtualDisplay", e)
                runCatching { newProjection.unregisterCallback(projectionCallback) }
                runCatching { newProjection.stop() }
                projection = null
                _status.value = ScreenStatus()
                return
            }
            virtualDisplay = vd
            displayManager.registerDisplayListener(displayListener, mainHandler)

            _status.value = ScreenStatus(
                available = true,
                streaming = false,
                width = captureWidth,
                height = captureHeight,
            )
            Log.i(TAG, "MediaProjection siap: ${captureWidth}x${captureHeight} (${densityDpi}dpi)")

            if (watcherCount > 0) {
                startEncodingLocked()
            }
        }
    }

    fun setWatcherCount(count: Int) {
        synchronized(lock) {
            watcherCount = count.coerceAtLeast(0)
            if (projection == null) return
            if (watcherCount > 0 && !encoding) {
                startEncodingLocked()
            } else if (watcherCount == 0 && encoding) {
                stopEncodingLocked()
            }
        }
    }

    fun latestCodecConfig(): Pair<VideoPacket, ByteArray>? = lastCodecConfigPacket

    /**
     * Meminta encoder menghasilkan IDR/keyframe baru.
     *
     * Menggunakan cooldown ([SYNC_FRAME_COOLDOWN_MS]) untuk permintaan recovery agar jitter
     * jaringan sesaat tidak memicu "keyframe storm" yang membebani VPU Host & menyumbat Wi-Fi.
     * Gunakan `force = true` saat Client baru mulai menonton (`SCREEN_START`).
     */
    fun requestSyncFrame(force: Boolean = false) {
        val codec = encoder ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastSyncFrameRequestMs < SYNC_FRAME_COOLDOWN_MS) {
            return
        }
        lastSyncFrameRequestMs = now
        runCatching {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            codec.setParameters(params)
        }.onFailure {
            Log.w(TAG, "Gagal request sync frame: ${it.message}")
        }
    }

    /**
     * Adaptive Bitrate (ABR) ringan tanpa me-restart encoder:
     * saat jaringan Wi-Fi padat/terjadi drop, turunkan bitrate seketika agar latensi tidak menumpuk;
     * saat jaringan kembali lancar, naikkan perlahan ke [BITRATE_BPS] agar tampilan tetap tajam.
     */
    fun notifyNetworkCongestion() {
        val codec = encoder ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBitrateAdjustMs < BITRATE_DOWN_COOLDOWN_MS) return
        val next = (currentBitrateBps * 2 / 3).coerceAtLeast(MIN_BITRATE_BPS)
        if (next == currentBitrateBps) return
        applyDynamicBitrate(codec, next, now, "kongesti")
    }

    fun notifyNetworkHealthy() {
        val codec = encoder ?: return
        if (currentBitrateBps >= BITRATE_BPS) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBitrateAdjustMs < BITRATE_UP_COOLDOWN_MS) return
        val next = (currentBitrateBps + 400_000).coerceAtMost(BITRATE_BPS)
        applyDynamicBitrate(codec, next, now, "pulih")
    }

    private fun applyDynamicBitrate(codec: MediaCodec, targetBps: Int, nowMs: Long, reason: String) {
        lastBitrateAdjustMs = nowMs
        currentBitrateBps = targetBps
        runCatching {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, targetBps)
            }
            codec.setParameters(params)
            Log.d(TAG, "ABR ($reason): bitrate -> ${targetBps / 1000} kbps")
        }
    }

    fun releaseProjection(notifyExternal: Boolean = false) {
        val shouldNotify = synchronized(lock) {
            val hadProjection = projection != null
            releaseProjectionLocked(notifyExternal = false)
            notifyExternal && hadProjection
        }
        if (shouldNotify) onProjectionEnded()
    }

    private fun releaseProjectionLocked(notifyExternal: Boolean) {
        stopEncodingLocked()
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        val old = projection
        projection = null
        if (old != null) {
            runCatching { old.unregisterCallback(projectionCallback) }
            runCatching { old.stop() }
        }
        lastCodecConfigPacket = null
        captureWidth = 0
        captureHeight = 0
        _status.value = ScreenStatus()
        if (notifyExternal) onProjectionEnded()
    }

    private fun handlePossibleDisplayChange() {
        synchronized(lock) {
            if (projection == null || virtualDisplay == null) return
            val (w, h, dpi) = computeCaptureDimensions()
            if (w == captureWidth && h == captureHeight) return

            Log.i(TAG, "Orientasi/ukuran layar berubah: ${captureWidth}x${captureHeight} -> ${w}x${h}")
            captureWidth = w
            captureHeight = h
            densityDpi = dpi
            val wasEncoding = encoding
            if (wasEncoding) stopEncodingLocked()
            runCatching { virtualDisplay?.resize(captureWidth, captureHeight, densityDpi) }
            _status.value = ScreenStatus(
                available = true,
                streaming = false,
                width = captureWidth,
                height = captureHeight,
            )
            if (wasEncoding && watcherCount > 0) {
                startEncodingLocked()
            }
        }
    }

    private fun startEncodingLocked() {
        val vd = virtualDisplay ?: return
        if (encoding) return

        val w = captureWidth
        val h = captureHeight
        if (w <= 0 || h <= 0) return

        val codec = try {
            createConfiguredEncoder(w, h)
        } catch (e: Exception) {
            Log.e(TAG, "Gagal mengonfigurasi encoder H.264 ${w}x${h}", e)
            return
        }

        val surface = try {
            codec.createInputSurface()
        } catch (e: Exception) {
            Log.e(TAG, "Gagal membuat input surface", e)
            runCatching { codec.release() }
            return
        }

        try {
            codec.start()
            vd.surface = surface
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menjalankan encoder", e)
            runCatching { vd.surface = null }
            runCatching { surface.release() }
            runCatching { codec.release() }
            return
        }

        lastCodecConfigPacket = null
        lastSyncFrameRequestMs = 0L
        currentBitrateBps = BITRATE_BPS
        lastBitrateAdjustMs = SystemClock.elapsedRealtime()
        encoder = codec
        inputSurface = surface
        encoding = true
        _status.value = ScreenStatus(available = true, streaming = true, width = w, height = h)

        val thread = Thread({ drainLoop(codec, w, h) }, "ScreenEncoder")
        encoderThread = thread
        thread.start()
        Log.i(TAG, "Encoder H.264 berjalan (${w}x${h} @ ${FRAME_RATE}fps, codec=${codec.name})")
    }

    private fun stopEncodingLocked() {
        encoding = false
        runCatching { virtualDisplay?.surface = null }
        val thread = encoderThread
        encoderThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            thread.interrupt()
            runCatching { thread.join(600) }
        }
        val codec = encoder
        encoder = null
        if (codec != null) {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
        runCatching { inputSurface?.release() }
        inputSurface = null
        lastCodecConfigPacket = null
        if (projection != null) {
            _status.value = ScreenStatus(
                available = true,
                streaming = false,
                width = captureWidth,
                height = captureHeight,
            )
        }
    }

    private fun createConfiguredEncoder(width: Int, height: Int): MediaCodec {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val candidates = listOf(
            "vbr-cabac-60" to buildEncoderFormat(
                width, height, BITRATE_BPS, FRAME_RATE,
                useOperatingRate = true, fullTuning = true,
            ),
            "plain-60" to buildEncoderFormat(
                width, height, BITRATE_BPS, FRAME_RATE,
                useOperatingRate = false, fullTuning = false,
            ),
            "fallback-30" to buildEncoderFormat(
                width, height, FALLBACK_BITRATE_BPS, FALLBACK_FRAME_RATE,
                useOperatingRate = false, fullTuning = false,
            ),
        )
        var lastError: Exception? = null
        for ((label, format) in candidates) {
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                Log.i(TAG, "Encoder ${codec.name} terkonfigurasi dengan profil $label")
                return codec
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Konfigurasi encoder profil $label ditolak: ${e.message}")
                runCatching { codec.reset() }
            }
        }
        runCatching { codec.release() }
        throw lastError ?: IllegalStateException("Semua profil konfigurasi encoder gagal")
    }

    private fun buildEncoderFormat(
        width: Int,
        height: Int,
        bitrateBps: Int,
        fps: Int,
        useOperatingRate: Boolean,
        fullTuning: Boolean,
    ): MediaFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SEC)
        if (useOperatingRate) {
            setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
        }
        if (fullTuning) {
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, REPEAT_FRAME_US)
            // Baseline = tanpa B-frame/reorder, sehingga decoder Client tidak menahan frame
            // sambil menunggu frame berikutnya. Level 4 cukup untuk 1080p dan 60 fps di ukuran ini.
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel4)
            // Prioritas 0 = realtime agar VPU Host tidak di-throttle saat juga memutar video.
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            // Gunakan VBR (bukan CBR) dan biarkan profil CABAC (Main/High) aktif agar perpindahan
            // halaman / aplikasi tetap tajam (tidak buram/kotak-kotak), sambil tetap mematikan B-frame.
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
        }
    }

    private fun drainLoop(codec: MediaCodec, width: Int, height: Int) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) }
        val info = MediaCodec.BufferInfo()
        var statWindowStartMs = SystemClock.elapsedRealtime()
        var statFrames = 0
        var statBytes = 0L
        var lastFrameMs = 0L
        var statMaxGapMs = 0L
        while (encoding) {
            val outIndex = try {
                codec.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US)
            } catch (e: IllegalStateException) {
                if (encoding) Log.w(TAG, "Encoder berhenti tak terduga: ${e.message}")
                break
            }

            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    emitConfigFromOutputFormatIfMissing(codec.outputFormat, width, height)
                }

                outIndex >= 0 -> {
                    var readyPacket: Pair<VideoPacket, ByteArray>? = null
                    var isConfig = false
                    val payloadSize = info.size
                    try {
                        val buffer = codec.getOutputBuffer(outIndex)
                        if (buffer != null && payloadSize > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + payloadSize)

                            isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            val packetFlags = when {
                                isConfig -> VideoPacket.FLAG_CODEC_CONFIG
                                isKey -> VideoPacket.FLAG_KEY_FRAME
                                else -> 0
                            }
                            val encoded = VideoPacket.encodeFromBuffer(
                                flags = packetFlags,
                                width = width,
                                height = height,
                                ptsUs = info.presentationTimeUs,
                                source = buffer,
                                payloadSize = payloadSize,
                            )
                            val packet = VideoPacket(
                                flags = packetFlags,
                                width = width,
                                height = height,
                                ptsUs = info.presentationTimeUs,
                                data = encoded,
                                offset = VideoPacket.HEADER_SIZE,
                                length = payloadSize,
                            )
                            readyPacket = packet to encoded
                        }
                    } finally {
                        // Bebaskan output buffer SEGERA sebelum memanggil callback jaringan agar
                        // SurfaceFlinger / VPU Host tidak pernah tertahan backpressure.
                        runCatching { codec.releaseOutputBuffer(outIndex, false) }
                    }

                    if (readyPacket != null) {
                        val (packet, encoded) = readyPacket
                        if (isConfig) {
                            lastCodecConfigPacket = readyPacket
                        } else {
                            statFrames++
                            statBytes += payloadSize
                            val now = SystemClock.elapsedRealtime()
                            if (lastFrameMs != 0L) statMaxGapMs = maxOf(statMaxGapMs, now - lastFrameMs)
                            lastFrameMs = now
                            val elapsed = now - statWindowStartMs
                            if (elapsed >= STATS_INTERVAL_MS) {
                                val fps = statFrames * 1000.0 / elapsed
                                val kbps = (statBytes * 8.0) / elapsed
                                Log.d(TAG, String.format("Stats enc: %.1f fps, %.0f kbps (%d frame), jedaMaks=%d ms", fps, kbps, statFrames, statMaxGapMs))
                                statMaxGapMs = 0L
                                statWindowStartMs = now
                                statFrames = 0
                                statBytes = 0L
                            }
                        }
                        onPacket(packet, encoded)
                    }
                }
            }
        }
    }

    private fun emitConfigFromOutputFormatIfMissing(format: MediaFormat, width: Int, height: Int) {
        if (lastCodecConfigPacket != null) return
        val csd0 = format.getByteBuffer("csd-0")
        val csd1 = format.getByteBuffer("csd-1")
        if (csd0 == null && csd1 == null) return

        val stream = ByteArrayOutputStream()
        csd0?.duplicate()?.let { buf ->
            val arr = ByteArray(buf.remaining())
            buf.get(arr)
            stream.write(arr)
        }
        csd1?.duplicate()?.let { buf ->
            val arr = ByteArray(buf.remaining())
            buf.get(arr)
            stream.write(arr)
        }
        val bytes = stream.toByteArray()
        if (bytes.isEmpty()) return

        val packet = VideoPacket(
            flags = VideoPacket.FLAG_CODEC_CONFIG,
            width = width,
            height = height,
            ptsUs = 0L,
            data = bytes,
        )
        val encoded = packet.encode()
        lastCodecConfigPacket = packet to encoded
        onPacket(packet, encoded)
    }

    private fun computeCaptureDimensions(): Triple<Int, Int, Int> {
        val rawW: Int
        val rawH: Int
        val dpi = appContext.resources.displayMetrics.densityDpi

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            rawW = bounds.width()
            rawH = bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            rawW = metrics.widthPixels
            rawH = metrics.heightPixels
        }

        val maxSide = maxOf(rawW, rawH).coerceAtLeast(1)
        val scale = if (maxSide > MAX_DIMENSION) MAX_DIMENSION.toFloat() / maxSide else 1f
        val w = align16((rawW * scale).toInt())
        val h = align16((rawH * scale).toInt())
        return Triple(w, h, dpi)
    }

    private fun align16(value: Int): Int = ((value / 16) * 16).coerceAtLeast(160)

    private companion object {
        const val TAG = "ScreenMirrorHost"
        // Sweet-spot Wi-Fi 2.4 GHz & 5 GHz: 1080px (480x1072) + 2.8 Mbps VBR CABAC
        // tetap tajam saat pindah halaman tanpa memacetkan Wi-Fi (seperti spike 9.6 Mbps sebelumnya).
        const val MAX_DIMENSION = 1080
        const val BITRATE_BPS = 2_800_000
        const val MIN_BITRATE_BPS = 1_400_000
        const val FALLBACK_BITRATE_BPS = 2_000_000
        const val FRAME_RATE = 60
        const val FALLBACK_FRAME_RATE = 30
        const val I_FRAME_INTERVAL_SEC = 4
        const val REPEAT_FRAME_US = 100_000L
        const val DEQUEUE_TIMEOUT_US = 10_000L
        const val SYNC_FRAME_COOLDOWN_MS = 1_000L
        const val BITRATE_DOWN_COOLDOWN_MS = 1_200L
        const val BITRATE_UP_COOLDOWN_MS = 3_000L
        const val STATS_INTERVAL_MS = 2_000L
    }
}
