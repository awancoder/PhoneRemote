package com.awandigitals.phoneremote.host

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.awandigitals.phoneremote.AppContainer
import com.awandigitals.phoneremote.core.permission.HostPermissionState
import com.awandigitals.phoneremote.core.protocol.AppInfo
import com.awandigitals.phoneremote.core.protocol.ScreenStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HostViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.hostRepository
    private val prefs = container.prefs

    val serverState: StateFlow<ServerState> = repo.state
    val remoteRelayState: StateFlow<RemoteRelayState> = repo.remoteRelayState
    val clients: StateFlow<List<ConnectedClient>> = repo.clients
    val screenStatus: StateFlow<ScreenStatus> = repo.screenStatus
    val pin: StateFlow<String> = prefs.hostPin
    val deviceId: StateFlow<String> = prefs.hostDeviceId
    val remoteAccessEnabled: StateFlow<Boolean> = prefs.remoteAccessEnabled
    val signalingUrl: StateFlow<String> = prefs.signalingUrl
    val mirrorAll: StateFlow<Boolean> = prefs.mirrorAll
    val mirroredPackages: StateFlow<Set<String>> = prefs.mirroredPackages

    private val _permissions = MutableStateFlow(HostPermissionState())
    val permissions: StateFlow<HostPermissionState> = _permissions.asStateFlow()

    /** null = belum dimuat. */
    private val _installedApps = MutableStateFlow<List<AppInfo>?>(null)
    val installedApps: StateFlow<List<AppInfo>?> = _installedApps.asStateFlow()

    init {
        refreshPermissions()
        viewModelScope.launch {
            RemoteNotificationListener.isConnected.collect {
                _permissions.value = container.permissionChecker.hostState()
            }
        }
    }

    fun refreshPermissions() {
        _permissions.value = container.permissionChecker.hostState()
        repo.refreshAddress()
    }

    fun rebindNotificationListener() {
        RemoteNotificationListener.requestRebindService(container.context, forceToggle = true)
    }

    fun sendTestNotification(): Boolean = repo.sendTestNotification()

    fun startHost() = HostForegroundService.start(container.context)

    fun stopHost() = HostForegroundService.stop(container.context)

    fun startScreenMirror(resultCode: Int, data: Intent) =
        HostForegroundService.startScreenMirror(container.context, resultCode, data)

    fun stopScreenMirror() = HostForegroundService.stopScreenMirror(container.context)

    fun regeneratePin() = prefs.regenerateHostPin()

    fun setRemoteAccessEnabled(enabled: Boolean) = prefs.setRemoteAccessEnabled(enabled)

    fun setSignalingUrl(url: String) = prefs.setSignalingUrl(url)

    fun loadInstalledApps() {
        if (_installedApps.value != null) return
        viewModelScope.launch {
            _installedApps.value = withContext(Dispatchers.IO) {
                InstalledAppsProvider(container.context).launchableApps()
            }
        }
    }

    val remoteMirrorStart: StateFlow<Boolean> = prefs.remoteMirrorStart

    fun setRemoteMirrorStart(enabled: Boolean) = prefs.setRemoteMirrorStart(enabled)

    fun setMirrorAll(value: Boolean) = prefs.setMirrorAll(value)

    fun setPackageMirrored(packageName: String, mirrored: Boolean) =
        prefs.setPackageMirrored(packageName, mirrored)
}
