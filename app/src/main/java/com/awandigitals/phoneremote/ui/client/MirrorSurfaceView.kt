package com.awandigitals.phoneremote.ui.client

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.core.protocol.TouchPhase
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.awandigitals.phoneremote.client.ClientViewModel
import com.awandigitals.phoneremote.client.ScreenVideoDecoder
import kotlinx.coroutines.delay

/**
 * Menampilkan siaran layar HP Host secara fullscreen lewat hardware decoder H.264 di atas
 * [SurfaceView] (zero-copy Hardware Composer overlay untuk latensi terendah & 60fps mulus),
 * sekaligus meneruskan sentuhan (ketuk, tahan, geser) dengan pemetaan koordinat 0..1 yang
 * presisi mengikuti rasio aspek layar Host yang sebenarnya.
 */
@Composable
fun MirrorSurfaceView(
    vm: ClientViewModel,
    modifier: Modifier = Modifier,
) {
    val screenStatus by vm.screenStatus.collectAsStateWithLifecycle()
    val openingHint by vm.openingHint.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var hasRenderedFrame by remember { mutableStateOf(false) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }

    val onTap by rememberUpdatedState(vm::tap)
    val onLongPress by rememberUpdatedState(vm::longPress)
    val onTouch by rememberUpdatedState(vm::touch)

    val decoder = remember(vm) {
        ScreenVideoDecoder(
            onFirstFrame = {
                mainHandler.post { hasRenderedFrame = true }
            },
            onVideoSize = { w, h ->
                mainHandler.post {
                    videoWidth = w
                    videoHeight = h
                }
            },
            onNeedKeyframe = { force ->
                vm.requestKeyframe(force)
            },
        )
    }

    LaunchedEffect(screenStatus.available) {
        if (!screenStatus.available) {
            hasRenderedFrame = false
            decoder.reset()
        }
    }

    LaunchedEffect(openingHint, hasRenderedFrame) {
        if (openingHint != null && hasRenderedFrame) {
            delay(2_200)
            vm.clearOpeningHint()
        }
    }

    DisposableEffect(vm, lifecycleOwner, decoder) {
        var viewerToken: Any? = null
        val start = {
            if (viewerToken == null) {
                decoder.markAwaitingFirstFrame()
                viewerToken = vm.attachMirrorViewer(decoder::submitPacket)
            }
        }
        val stop = {
            viewerToken?.let { vm.detachMirrorViewer(it) }
            viewerToken = null
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> start()
                Lifecycle.Event.ON_STOP -> {
                    hasRenderedFrame = false
                    stop()
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            start()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            stop()
            decoder.release()
        }
    }

    val effectiveW = when {
        videoWidth > 0 -> videoWidth
        screenStatus.width > 0 -> screenStatus.width
        else -> 9
    }
    val effectiveH = when {
        videoHeight > 0 -> videoHeight
        screenStatus.height > 0 -> screenStatus.height
        else -> 20
    }
    val aspect = effectiveW.toFloat() / effectiveH.toFloat()

    BoxWithConstraints(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val containerW = maxWidth
        val containerH = maxHeight
        val containerAspect = if (containerH.value > 0f) containerW.value / containerH.value else aspect

        val (targetW, targetH) = if (containerAspect > aspect) {
            (containerH * aspect) to containerH
        } else {
            containerW to (containerW / aspect)
        }

        Box(
            modifier = Modifier
                .size(width = targetW, height = targetH)
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        keepScreenOn = true
                        holder.addCallback(
                            object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) {
                                    val s = holder.surface
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        // Minta SurfaceFlinger Client mengunci pacing minimal 60Hz agar
                                        // layar tidak turun ke 30/45Hz saat mirror berjalan.
                                        runCatching {
                                            s.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                                        }
                                    }
                                    decoder.attachSurface(s)
                                }

                                override fun surfaceChanged(
                                    holder: SurfaceHolder,
                                    format: Int,
                                    width: Int,
                                    height: Int,
                                ) = Unit

                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    decoder.detachSurface()
                                }
                            }
                        )
                    }
                },
            )

            // Lapisan sentuhan 1:1 di atas permukaan video Host.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { o -> onTap(o.x.norm(size.width), o.y.norm(size.height)) },
                            onLongPress = { o -> onLongPress(o.x.norm(size.width), o.y.norm(size.height)) },
                        )
                    }
                    .pointerInput(Unit) {
                        // Geser dikirim langsung selagi jari bergerak, bukan setelah diangkat.
                        var last = Offset.Zero
                        var lastSentMs = 0L
                        fun sendTouch(phase: String, o: Offset) {
                            onTouch(phase, o.x.norm(size.width), o.y.norm(size.height))
                        }
                        detectDragGestures(
                            onDragStart = {
                                last = it
                                lastSentMs = SystemClock.uptimeMillis()
                                sendTouch(TouchPhase.DOWN, it)
                            },
                            onDrag = { change, _ ->
                                last = change.position
                                val now = SystemClock.uptimeMillis()
                                if (now - lastSentMs >= TOUCH_SEND_INTERVAL_MS) {
                                    lastSentMs = now
                                    sendTouch(TouchPhase.MOVE, last)
                                }
                            },
                            onDragEnd = { sendTouch(TouchPhase.UP, last) },
                            onDragCancel = { sendTouch(TouchPhase.UP, last) },
                        )
                    },
            )

            if (!screenStatus.available) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        stringResource(R.string.mirror_inactive),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.mirror_inactive_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    FilledTonalButton(onClick = vm::startHostMirror) {
                        Text(stringResource(R.string.mirror_enable))
                    }
                }
            } else if (!hasRenderedFrame) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(34.dp),
                        color = Color.White,
                        strokeWidth = 3.dp,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        openingHint ?: stringResource(R.string.mirror_connecting),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(14.dp))
                    FilledTonalButton(onClick = vm::wakeAndUnlock) {
                        Text(stringResource(R.string.wake_screen))
                    }
                }
            } else if (openingHint != null) {
                ComposeSurface(
                    color = Color.Black.copy(alpha = 0.74f),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 20.dp),
                ) {
                    Text(
                        text = openingHint.orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

private const val TOUCH_SEND_INTERVAL_MS = 12L

private fun Float.norm(max: Int): Float = if (max <= 0) 0f else (this / max).coerceIn(0f, 1f)
