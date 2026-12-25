package com.awandigitals.phoneremote.client

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.awandigitals.phoneremote.AppContainer
import com.awandigitals.phoneremote.core.Constants
import com.awandigitals.phoneremote.core.HostConnectionMode
import com.awandigitals.phoneremote.core.SavedHost
import com.awandigitals.phoneremote.core.protocol.AppInfo
import com.awandigitals.phoneremote.core.protocol.GestureKind
import com.awandigitals.phoneremote.core.protocol.GesturePayload
import com.awandigitals.phoneremote.core.protocol.ScreenStatus
import com.awandigitals.phoneremote.core.protocol.VideoPacket
import com.awandigitals.phoneremote.discovery.DiscoveredHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class ClientViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.clientRepository
    private val discovery = container.nsdDiscovery
    private val prefs = container.prefs

    val state: StateFlow<ClientState> = repo.state
    val apps: StateFlow<List<AppInfo>> = repo.apps
    val screenStatus: StateFlow<ScreenStatus> = repo.screenStatus
    val fullscreenMirror: StateFlow<Boolean> = repo.fullscreenMirror
    val openingHint: StateFlow<String?> = repo.openingHint
    val events: SharedFlow<String> = repo.events

    val savedHosts: StateFlow<List<SavedHost>> = prefs.savedHosts
    val discoveredHosts: StateFlow<List<DiscoveredHost>> = discovery.hosts
    val isDiscovering: StateFlow<Boolean> = discovery.isDiscovering
    val discoveryError: StateFlow<String?> = discovery.error

    /** true selama layar Client tampil (ViewModel ini hidup selama Activity, bukan per layar). */
    private val screenVisible = MutableStateFlow(false)

    init {
        // Cari Host hanya saat layar Client tampil DAN belum terhubung (hemat baterai & multicast).
        viewModelScope.launch {
            combine(screenVisible, repo.state) { visible, s -> visible && s !is ClientState.Connected }
                .distinctUntilChanged()
                .collect { shouldSearch -> if (shouldSearch) discovery.start() else discovery.stop() }
        }
    }

    fun onScreenShown() {
        screenVisible.value = true
    }

    fun onScreenHidden() {
        screenVisible.value = false
    }

    fun restartDiscovery() {
        if (screenVisible.value && repo.state.value !is ClientState.Connected) discovery.restart()
    }

    // ---- manajemen multi-host ----

    fun saveHost(
        id: String?,
        name: String,
        address: String,
        port: Int,
        pin: String,
        connectImmediately: Boolean,
        mode: HostConnectionMode = HostConnectionMode.LAN,
        deviceId: String = "",
        signalingUrl: String = "",
    ) {
        val cleanAddress = address.trim()
        val cleanDeviceId = SavedHost.normalizeDeviceId(deviceId)
        val cleanSignalingUrl = signalingUrl.trim()
        val cleanPin = pin.filter(Char::isDigit).take(Constants.PIN_LENGTH)
        if (cleanPin.length != Constants.PIN_LENGTH) return
        when (mode) {
            HostConnectionMode.LAN -> if (cleanAddress.isEmpty()) return
            HostConnectionMode.INTERNET -> if (cleanDeviceId.length < 6 || cleanSignalingUrl.isEmpty()) return
        }

        val fallbackName = if (mode == HostConnectionMode.INTERNET) {
            SavedHost.formatDeviceId(cleanDeviceId)
        } else {
            cleanAddress
        }

        val saved = prefs.upsertSavedHost(
            SavedHost(
                id = id ?: java.util.UUID.randomUUID().toString(),
                name = name.trim().ifBlank { fallbackName },
                address = cleanAddress,
                port = port.takeIf { it in 1..65535 } ?: Constants.SERVER_PORT,
                pin = cleanPin,
                mode = mode,
                deviceId = cleanDeviceId,
                signalingUrl = cleanSignalingUrl,
            )
        )
        if (connectImmediately) {
            connectSavedHost(saved)
        }
    }

    fun deleteHost(host: SavedHost) {
        val active = repo.state.value as? ClientState.Connected
        if (active?.hostId == host.id) {
            repo.disconnect()
        }
        prefs.deleteSavedHost(host.id)
    }

    fun connectSavedHost(host: SavedHost, overrideAddress: String? = null, overridePort: Int? = null) {
        when (host.mode) {
            HostConnectionMode.INTERNET -> {
                repo.connectInternet(
                    signalingUrl = host.signalingUrl,
                    targetDeviceId = host.deviceId,
                    pin = host.pin,
                    hostId = host.id,
                    displayName = host.name,
                )
            }

            HostConnectionMode.LAN -> {
                val addr = overrideAddress?.takeIf { it.isNotBlank() } ?: host.address
                val port = overridePort ?: host.port
                repo.connect(
                    host = addr,
                    port = port,
                    pin = host.pin,
                    hostId = host.id,
                    displayName = host.name,
                )
            }
        }
        container.startClientService()
    }

    fun disconnect() = repo.disconnect()

    // ---- perintah ke Host ----
    fun wakeAndUnlock() = repo.wakeAndUnlock()

    fun startHostMirror() = repo.startHostMirror()

    fun launchApp(app: AppInfo) {
        repo.launchApp(app.packageName)
        repo.openAppMirror(app.appName)
    }

    fun refreshApps() = repo.requestAppList()
    fun globalAction(name: String) = repo.globalAction(name)

    // ---- screen mirror (fullscreen) ----
    fun attachMirrorViewer(sink: (VideoPacket) -> Unit): Any = repo.attachMirrorViewer(sink)
    fun detachMirrorViewer(token: Any) = repo.detachMirrorViewer(token)
    fun requestKeyframe(force: Boolean = false) = repo.requestKeyframe(force)
    fun enterFullscreenMirror() = repo.enterFullscreenMirror()
    fun exitFullscreenMirror() = repo.exitFullscreenMirror()
    fun clearOpeningHint() = repo.clearOpeningHint()

    fun tap(x: Float, y: Float) = repo.gesture(GesturePayload(GestureKind.TAP, x, y))

    fun longPress(x: Float, y: Float) = repo.gesture(GesturePayload(GestureKind.LONG_PRESS, x, y))

    /** Sentuhan langsung saat menggeser; [phase] dari [com.awandigitals.phoneremote.core.protocol.TouchPhase]. */
    fun touch(phase: String, x: Float, y: Float) {
        repo.touch(phase, x, y)
    }

    override fun onCleared() {
        discovery.stop()
    }
}
