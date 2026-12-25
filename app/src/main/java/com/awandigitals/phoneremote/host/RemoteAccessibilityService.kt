package com.awandigitals.phoneremote.host

import com.awandigitals.phoneremote.core.tr
import com.awandigitals.phoneremote.R
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Path
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.awandigitals.phoneremote.core.protocol.TouchPhase
import org.json.JSONObject
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.awandigitals.phoneremote.PhoneRemoteApp
import com.awandigitals.phoneremote.core.protocol.ActionResult
import com.awandigitals.phoneremote.core.protocol.GestureKind
import com.awandigitals.phoneremote.core.protocol.GesturePayload
import com.awandigitals.phoneremote.core.protocol.GlobalActionName
import com.awandigitals.phoneremote.core.protocol.MessageType
import com.awandigitals.phoneremote.core.protocol.RemoteMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Pelaksana perintah jarak jauh di HP Host:
 * wake + unlock (swipe up), buka notifikasi (PendingIntent), buka aplikasi, tap/swipe, dan
 * tombol global (Back/Home/Recents). Hanya aktif setelah pengguna mengaktifkannya di
 * Pengaturan > Aksesibilitas.
 */
class RemoteAccessibilityService : AccessibilityService() {

    /** Menjamin urutan wake -> unlock -> buka aplikasi tidak saling menimpa. */
    private val sequenceMutex = Mutex()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var liveTouch: LiveTouch? = null
    private var legacyStart: PointF? = null
    private var legacyStartMs = 0L

    /** Sentuhan langsung dari Client; aman dipanggil dari thread mana pun. */
    fun touch(payload: JSONObject) {
        val phase = payload.optString("phase")
        val metrics = resources.displayMetrics
        val x = payload.optDouble("x", 0.0).toFloat().coerceIn(0f, 1f) * (metrics.widthPixels - 1f)
        val y = payload.optDouble("y", 0.0).toFloat().coerceIn(0f, 1f) * (metrics.heightPixels - 1f)
        mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val live = liveTouch ?: LiveTouch(this).also { liveTouch = it }
                when (phase) {
                    TouchPhase.DOWN -> live.down(x, y)
                    TouchPhase.MOVE -> live.move(x, y)
                    TouchPhase.UP -> live.up(PointF(x, y))
                }
            } else {
                legacyTouch(phase, x, y)
            }
        }
    }

    /** Android 7: stroke tidak bisa disambung, jadi dikirim sebagai satu swipe saat jari diangkat. */
    private fun legacyTouch(phase: String, x: Float, y: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        if (phase == TouchPhase.DOWN) {
            legacyStart = PointF(x, y)
            legacyStartMs = SystemClock.uptimeMillis()
        } else if (phase == TouchPhase.UP) {
            val start = legacyStart ?: return
            legacyStart = null
            val path = Path().apply {
                moveTo(start.x, start.y)
                lineTo(x, y)
            }
            val duration = (SystemClock.uptimeMillis() - legacyStartMs).coerceIn(MIN_SWIPE_MS, MAX_SWIPE_MS)
            dispatchGesture(
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
                    .build(),
                null,
                null,
            )
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        PhoneRemoteApp.from(this).container.prefs.keepAccessibility = true
        Log.i(TAG, "Accessibility service terhubung")
    }

    // Layanan ini tidak membaca layar; event diabaikan.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        // Dipanggil saat pengguna mematikannya sendiri (tidak saat force stop): jangan dipulihkan.
        PhoneRemoteApp.from(this).container.prefs.keepAccessibility = false
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    // ----------------------------------------------------------------- entry point

    suspend fun execute(message: RemoteMessage): ActionResult = withContext(Dispatchers.Main) {
        val action = message.type
        val payload = message.payload
        when (action) {
            MessageType.ACTION_WAKE_AND_UNLOCK ->
                sequenceMutex.withLock { wakeAndUnlock(action) }

            MessageType.ACTION_OPEN_NOTIF ->
                sequenceMutex.withLock {
                    openNotification(
                        action,
                        notifId = payload.optString("notifId", ""),
                        packageNameHint = payload.optString("packageName", ""),
                    )
                }

            MessageType.ACTION_LAUNCH_APP ->
                sequenceMutex.withLock { launchApp(action, payload.optString("packageName", "")) }

            MessageType.ACTION_GESTURE -> performGesture(action, GesturePayload.fromJson(payload))

            MessageType.ACTION_GLOBAL -> performGlobal(action, payload.optString("name", ""))

            else -> ActionResult(action, false, tr(R.string.res_unknown_cmd))
        }
    }

    // --------------------------------------------------------- mirror dari Client

    /**
     * Membuka dialog izin rekam layar lalu menekan tombol setujunya. Hanya dipanggil bila pemilik
     * HP Host mengaktifkan opsi "Boleh dinyalakan dari Client".
     */
    suspend fun startScreenMirror(isActive: () -> Boolean): ActionResult = withContext(Dispatchers.Main) {
        val action = MessageType.ACTION_START_MIRROR
        sequenceMutex.withLock {
            if (isActive()) return@withLock ActionResult(action, true, tr(R.string.res_mirror_already))
            val unlock = wakeAndUnlock(action)
            if (!unlock.success) return@withLock unlock
            startActivity(
                Intent(this@RemoteAccessibilityService, MirrorConsentActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            if (!clickCaptureConsent()) {
                return@withLock ActionResult(action, false, tr(R.string.res_consent_failed))
            }
            repeat(CONSENT_POLLS) {
                if (isActive()) return@withLock ActionResult(action, true, tr(R.string.res_mirror_on))
                delay(CONSENT_POLL_MS)
            }
            ActionResult(action, false, tr(R.string.res_mirror_fail))
        }
    }

    /** Hanya menyentuh tombol positif dialog milik System UI, selama permintaan ini berlangsung. */
    private suspend fun clickCaptureConsent(): Boolean {
        repeat(CONSENT_POLLS) {
            delay(CONSENT_POLL_MS)
            val root = rootInActiveWindow ?: return@repeat
            if (root.packageName?.toString() != SYSTEM_UI) return@repeat
            val button = root.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull()
            if (button != null && button.isEnabled &&
                button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            ) {
                return true
            }
        }
        Log.w(TAG, "Tombol izin rekam layar tidak ditemukan: ${rootInActiveWindow?.packageName}")
        return false
    }

    // ------------------------------------------------------------- wake & unlock

    @Suppress("DEPRECATION") // FULL_WAKE_LOCK deprecated, tetapi masih satu-satunya cara tanpa Activity.
    private fun wakeScreen() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE,
            "PhoneRemote:wake",
        )
        wl.acquire(WAKE_HOLD_MS) // otomatis dilepas; ON_AFTER_RELEASE menjaga layar menyala sesuai timeout normal
    }

    private suspend fun wakeAndUnlock(action: String): ActionResult {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager

        // Jika layar sudah menyala dan tidak terkunci, langsung lanjut tanpa delay/swipe.
        if (pm.isInteractive && !keyguard.isKeyguardLocked) {
            return ActionResult(action, true, tr(R.string.res_unlocked))
        }

        if (!pm.isInteractive) {
            wakeScreen()
            delay(KEYGUARD_SETTLE_MS) // beri waktu keyguard muncul setelah layar menyala
        }
        if (!keyguard.isKeyguardLocked) {
            return ActionResult(action, true, tr(R.string.res_unlocked))
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return ActionResult(action, false, tr(R.string.res_need_n))
        }

        swipeUpToUnlock()
        delay(UNLOCK_SETTLE_MS)
        if (keyguard.isKeyguardLocked && !keyguard.isDeviceSecure) {
            // Swipe pertama kadang tiba sebelum keyguard siap menerima sentuhan; ulangi sekali.
            swipeUpToUnlock()
            delay(UNLOCK_SETTLE_MS)
        }

        return when {
            !keyguard.isKeyguardLocked -> ActionResult(action, true, tr(R.string.res_open))
            keyguard.isDeviceSecure -> ActionResult(
                action,
                false,
                tr(R.string.res_secure),
            )

            else -> ActionResult(action, false, tr(R.string.res_still_locked))
        }
    }

    private suspend fun swipeUpToUnlock(): Boolean {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val path = Path().apply {
            moveTo(w * 0.5f, h * 0.88f)
            lineTo(w * 0.5f, h * 0.20f)
        }
        return dispatch(path, UNLOCK_SWIPE_MS)
    }

    // ------------------------------------------------------------- buka notifikasi

    private suspend fun openNotification(
        action: String,
        notifId: String,
        packageNameHint: String,
    ): ActionResult {
        val unlock = wakeAndUnlock(action)
        val store = (application as PhoneRemoteApp).container.hostRepository.notificationStore

        val pendingIntent = store.pendingIntent(notifId)
        val packageName = packageNameHint.ifBlank { store.packageName(notifId).orEmpty() }

        var opened = false
        var how = ""
        if (pendingIntent != null) {
            opened = sendPendingIntent(pendingIntent)
            if (opened) how = tr(R.string.res_notif_open)
        }
        if (!opened && packageName.isNotEmpty()) {
            // PendingIntent kadaluarsa/dibatalkan -> fallback ke halaman utama aplikasi.
            opened = startLaunchIntent(packageName)
            if (opened) how = tr(R.string.res_notif_expired_app)
        }

        if (!opened) {
            return ActionResult(action, false, tr(R.string.res_notif_fail))
        }
        val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        val stillLocked = !unlock.success && keyguard.isKeyguardLocked
        val suffix = if (stillLocked) " (${unlock.message})" else ""
        return ActionResult(action, true, how + suffix)
    }

    private fun sendPendingIntent(pendingIntent: PendingIntent): Boolean = try {
        // Android 14+: pengirim PendingIntent harus opt-in agar boleh memulai Activity dari latar belakang.
        val options = if (Build.VERSION.SDK_INT >= 34) {
            @Suppress("DEPRECATION") // ALLOWED deprecated di API 36 -> ALLOW_ALWAYS
            val mode = if (Build.VERSION.SDK_INT >= 36) {
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
            } else {
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(mode)
                .toBundle()
        } else null
        pendingIntent.send(this, 0, null, null, null, null, options)
        true
    } catch (e: PendingIntent.CanceledException) {
        Log.i(TAG, "PendingIntent sudah dibatalkan")
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "PendingIntent ditolak", e)
        false
    }

    // ---------------------------------------------------------------- buka aplikasi

    private suspend fun launchApp(action: String, packageName: String): ActionResult {
        if (packageName.isBlank()) return ActionResult(action, false, tr(R.string.res_no_package))
        val unlock = wakeAndUnlock(action)
        return if (startLaunchIntent(packageName)) {
            val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
            val stillLocked = !unlock.success && keyguard.isKeyguardLocked
            val suffix = if (stillLocked) " (${unlock.message})" else ""
            ActionResult(action, true, tr(R.string.res_app_open, suffix))
        } else {
            ActionResult(action, false, tr(R.string.res_app_missing, packageName))
        }
    }

    private fun startLaunchIntent(packageName: String): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Gagal membuka $packageName", e)
            false
        }
    }

    // --------------------------------------------------------------------- gesture

    private suspend fun performGesture(action: String, g: GesturePayload): ActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return ActionResult(action, false, tr(R.string.res_gesture_n))
        }
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        fun px(v: Float, max: Float) = v.coerceIn(0f, 1f) * (max - 1f)

        val path = Path().apply { moveTo(px(g.x, w), px(g.y, h)) }
        val duration = when (g.kind) {
            GestureKind.TAP -> TAP_MS
            GestureKind.LONG_PRESS -> LONG_PRESS_MS
            GestureKind.SWIPE -> {
                path.lineTo(px(g.x2, w), px(g.y2, h))
                g.durationMs.coerceIn(MIN_SWIPE_MS, MAX_SWIPE_MS)
            }

            else -> return ActionResult(action, false, tr(R.string.res_gesture_unknown, g.kind))
        }
        val ok = dispatch(path, duration)
        return ActionResult(action, ok, if (ok) tr(R.string.res_gesture_sent, g.kind) else tr(R.string.res_gesture_cancel))
    }

    private suspend fun dispatch(path: Path, durationMs: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        return suspendCancellableCoroutine { cont ->
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null,
            )
            if (!accepted && cont.isActive) cont.resume(false)
        }
    }

    // ----------------------------------------------------------------- tombol global

    private fun performGlobal(action: String, name: String): ActionResult {
        val code = when (name) {
            GlobalActionName.BACK -> GLOBAL_ACTION_BACK
            GlobalActionName.HOME -> GLOBAL_ACTION_HOME
            GlobalActionName.RECENTS -> GLOBAL_ACTION_RECENTS
            GlobalActionName.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            else -> return ActionResult(action, false, tr(R.string.res_global_unknown, name))
        }
        val ok = performGlobalAction(code)
        return ActionResult(action, ok, if (ok) tr(R.string.res_global_ok, name) else tr(R.string.res_global_fail, name))
    }

    companion object {
        private const val TAG = "RemoteA11y"

        private const val SYSTEM_UI = "com.android.systemui"
        private const val CONSENT_POLLS = 30
        private const val CONSENT_POLL_MS = 200L

        private const val WAKE_HOLD_MS = 5_000L
        private const val KEYGUARD_SETTLE_MS = 450L
        private const val UNLOCK_SETTLE_MS = 700L
        private const val UNLOCK_SWIPE_MS = 260L

        private const val TAP_MS = 50L
        private const val LONG_PRESS_MS = 700L
        private const val MIN_SWIPE_MS = 55L
        private const val MAX_SWIPE_MS = 2_000L

        /** Instance aktif selama layanan terhubung; null jika pengguna belum mengaktifkannya. */
        @Volatile
        var instance: RemoteAccessibilityService? = null
            private set
    }
}
