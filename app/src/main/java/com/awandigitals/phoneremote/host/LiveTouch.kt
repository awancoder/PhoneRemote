package com.awandigitals.phoneremote.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PointF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * Meneruskan jari Client ke layar Host secara langsung: satu sentuhan yang disambung potongan demi
 * potongan ([GestureDescription.StrokeDescription.continueStroke]) selama jari masih menempel.
 * Titik yang datang saat satu potongan masih berjalan digabung ke potongan berikutnya.
 * Semua pemanggilan harus dari main thread.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal class LiveTouch(private val service: AccessibilityService) {

    private val handler = Handler(Looper.getMainLooper())
    private val pending = ArrayList<PointF>()
    private var stroke: GestureDescription.StrokeDescription? = null
    private val end = PointF()
    private var inFlight = false
    private var released = false
    private var segmentStartMs = 0L
    private var downMs = 0L
    private var segments = 0
    private var session = 0

    /** Jaga-jaga bila Client putus sebelum mengirim "jari diangkat". */
    private val timeout = Runnable { up(null) }

    fun down(x: Float, y: Float) {
        session++
        pending.clear()
        released = false
        inFlight = false
        segments = 0
        downMs = SystemClock.uptimeMillis()
        segmentStartMs = downMs
        end.set(x, y)
        val path = Path().apply { moveTo(x, y) }
        val first = GestureDescription.StrokeDescription(path, 0, MIN_SEGMENT_MS, true)
        stroke = first
        send(first)
        armTimeout()
    }

    fun move(x: Float, y: Float) {
        if (stroke == null || released) return
        pending.add(PointF(x, y))
        armTimeout()
        pump()
    }

    fun up(last: PointF?) {
        if (stroke == null || released) return
        if (last != null) pending.add(last)
        released = true
        handler.removeCallbacks(timeout)
        pump()
    }

    private fun armTimeout() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, IDLE_TIMEOUT_MS)
    }

    private fun pump() {
        val previous = stroke ?: return
        if (inFlight || (pending.isEmpty() && !released)) return

        val path = Path().apply { moveTo(end.x, end.y) }
        for (p in pending) {
            if (p.x != end.x || p.y != end.y) path.lineTo(p.x, p.y)
            end.set(p.x, p.y)
        }
        pending.clear()

        // Durasi potongan mengikuti waktu nyata agar kecepatan geser (fling) terbawa.
        val now = SystemClock.uptimeMillis()
        val duration = (now - segmentStartMs).coerceIn(MIN_SEGMENT_MS, MAX_SEGMENT_MS)
        segmentStartMs = now

        val next = previous.continueStroke(path, 0, duration, !released)
        stroke = if (released) null else next
        send(next)
        if (stroke == null) {
            Log.i(TAG, "Sentuhan langsung selesai: $segments potongan, ${now - downMs} ms")
        }
    }

    private fun send(description: GestureDescription.StrokeDescription) {
        val owner = session
        inFlight = true
        segments++
        val accepted = service.dispatchGesture(
            GestureDescription.Builder().addStroke(description).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (owner != session) return
                    inFlight = false
                    pump()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (owner == session) abort("dibatalkan sistem")
                }
            },
            handler,
        )
        if (!accepted) abort("ditolak sistem")
    }

    private fun abort(reason: String) {
        Log.w(TAG, "Sentuhan langsung $reason setelah $segments potongan")
        handler.removeCallbacks(timeout)
        stroke = null
        inFlight = false
        pending.clear()
    }

    private companion object {
        const val TAG = "LiveTouch"
        const val MIN_SEGMENT_MS = 8L
        const val MAX_SEGMENT_MS = 40L
        const val IDLE_TIMEOUT_MS = 10_000L
    }
}
