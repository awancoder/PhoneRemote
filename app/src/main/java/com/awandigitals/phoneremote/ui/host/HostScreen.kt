package com.awandigitals.phoneremote.ui.host

import android.Manifest
import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.core.SavedHost
import com.awandigitals.phoneremote.core.permission.HostPermissionState
import com.awandigitals.phoneremote.core.permission.PERMISSION_ACCESS_LOCAL_NETWORK
import com.awandigitals.phoneremote.core.permission.SettingsIntents
import com.awandigitals.phoneremote.core.permission.localNetworkPermissionRequired
import com.awandigitals.phoneremote.core.protocol.ScreenStatus
import com.awandigitals.phoneremote.host.ConnectedClient
import com.awandigitals.phoneremote.host.HostViewModel
import com.awandigitals.phoneremote.host.screenCaptureIntent
import com.awandigitals.phoneremote.host.RemoteRelayState
import com.awandigitals.phoneremote.host.ServerState
import com.awandigitals.phoneremote.ui.AppCard
import com.awandigitals.phoneremote.ui.AppTopBar
import com.awandigitals.phoneremote.ui.ConfirmDialog
import com.awandigitals.phoneremote.ui.ControlShape
import com.awandigitals.phoneremote.ui.IconTile
import com.awandigitals.phoneremote.ui.PermissionItem
import com.awandigitals.phoneremote.ui.PermissionRow
import com.awandigitals.phoneremote.ui.permissionItems
import androidx.compose.ui.res.stringResource
import com.awandigitals.phoneremote.ui.PrimaryButton
import com.awandigitals.phoneremote.ui.SecondaryButton
import com.awandigitals.phoneremote.ui.SectionHeader
import com.awandigitals.phoneremote.ui.SettingRow
import com.awandigitals.phoneremote.ui.StatusPill
import com.awandigitals.phoneremote.ui.startActivitySafely
import com.awandigitals.phoneremote.ui.successColor
import kotlinx.coroutines.launch

@Composable
fun HostScreen(vm: HostViewModel, onSwitchRole: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val serverState by vm.serverState.collectAsStateWithLifecycle()
    val remoteRelayState by vm.remoteRelayState.collectAsStateWithLifecycle()
    val clients by vm.clients.collectAsStateWithLifecycle()
    val screenStatus by vm.screenStatus.collectAsStateWithLifecycle()
    val pin by vm.pin.collectAsStateWithLifecycle()
    val deviceId by vm.deviceId.collectAsStateWithLifecycle()
    val remoteEnabled by vm.remoteAccessEnabled.collectAsStateWithLifecycle()
    val signalingUrl by vm.signalingUrl.collectAsStateWithLifecycle()
    val permissions by vm.permissions.collectAsStateWithLifecycle()
    val mirrorAll by vm.mirrorAll.collectAsStateWithLifecycle()
    val mirrored by vm.mirroredPackages.collectAsStateWithLifecycle()

    val remoteMirrorStart by vm.remoteMirrorStart.collectAsStateWithLifecycle()

    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var showAppPicker by rememberSaveable { mutableStateOf(false) }
    var confirmSwitch by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    // Kembali dari layar Pengaturan -> periksa ulang status izin.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshPermissions() }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            vm.startScreenMirror(result.resultCode, data)
        }
    }

    val requestScreenMirror = { screenCaptureLauncher.launch(screenCaptureIntent(context)) }

    // Kembali ke beranda (pilih peran). Ini mematikan server, jadi konfirmasi dulu bila aktif.
    val goHome = {
        if (serverState is ServerState.Running) confirmSwitch = true else onSwitchRole()
    }
    BackHandler(onBack = goHome)

    Scaffold(
        topBar = {
            AppTopBar(title = "Host", subtitle = stringResource(R.string.host_subtitle), showLogo = true) {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Menu")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.menu_switch_role)) },
                        onClick = {
                            menuOpen = false
                            goHome()
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ServerCard(
                state = serverState,
                pin = pin,
                clients = clients,
                onStart = vm::startHost,
                onStop = vm::stopHost,
                onRegeneratePin = vm::regeneratePin,
            )

            PermissionChecklistCard(
                items = permissionItems(
                    state = permissions,
                    onChanged = vm::refreshPermissions,
                    onRebindListener = {
                        vm.rebindNotificationListener()
                        uiScope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(resources.getString(R.string.snack_rebinding))
                        }
                    },
                ),
            )

            SectionHeader(stringResource(R.string.section_features), Modifier.padding(top = 8.dp))
            AppCard(spacing = 0, padding = 4) {
                ScreenMirrorRow(
                    status = screenStatus,
                    onEnable = requestScreenMirror,
                    onDisable = vm::stopScreenMirror,
                )
                RowDivider()
                SettingRow(
                    title = stringResource(R.string.remote_start_title),
                    subtitle = stringResource(R.string.remote_start_desc),
                    modifier = Modifier.clip(ControlShape)
                        .clickable { vm.setRemoteMirrorStart(!remoteMirrorStart) },
                    leading = {
                        Icon(
                            painterResource(R.drawable.ic_role_client),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    trailing = {
                        Switch(checked = remoteMirrorStart, onCheckedChange = vm::setRemoteMirrorStart)
                    },
                )
                RowDivider()
                MirroringRow(
                    mirrorAll = mirrorAll,
                    selectedCount = mirrored.size,
                    canSendTest = serverState is ServerState.Running && clients.isNotEmpty(),
                    onPick = { showAppPicker = true },
                    onSendTest = {
                        val sent = vm.sendTestNotification()
                        uiScope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(
                                if (sent) resources.getString(R.string.snack_test_sent)
                                else resources.getString(R.string.snack_no_client)
                            )
                        }
                    },
                )
                RowDivider()
                RemoteAccessSection(
                    deviceId = deviceId,
                    enabled = remoteEnabled,
                    signalingUrl = signalingUrl,
                    serverRunning = serverState is ServerState.Running,
                    relayState = remoteRelayState,
                    onToggle = vm::setRemoteAccessEnabled,
                    onSaveUrl = { url ->
                        vm.setSignalingUrl(url)
                        uiScope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(resources.getString(R.string.snack_url_saved))
                        }
                    },
                )
            }
        }
    }

    if (showAppPicker) {
        MirroredAppsDialog(vm = vm, onDismiss = { showAppPicker = false })
    }

    if (confirmSwitch) {
        ConfirmDialog(
            title = stringResource(R.string.home_confirm_title),
            message = stringResource(R.string.home_confirm_host),
            confirmLabel = stringResource(R.string.home_confirm_action),
            onConfirm = onSwitchRole,
            onDismiss = { confirmSwitch = false },
        )
    }
}

// ---------------------------------------------------------------------- Server

@Composable
private fun ServerCard(
    state: ServerState,
    pin: String,
    clients: List<ConnectedClient>,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRegeneratePin: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val running = state as? ServerState.Running
    AppCard(spacing = 16) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (state) {
                        is ServerState.Running -> stringResource(R.string.server_ready)
                        ServerState.Starting -> stringResource(R.string.server_starting)
                        ServerState.Stopped -> stringResource(R.string.server_off)
                        is ServerState.Failed -> stringResource(R.string.server_failed)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    when {
                        running != null -> "${running.ip ?: stringResource(R.string.unknown_address)}:${running.port}"
                        state is ServerState.Failed -> state.message
                        else -> stringResource(R.string.server_hint)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state is ServerState.Failed) colors.error else colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            when (state) {
                is ServerState.Running -> StatusPill(stringResource(R.string.pill_active), successColor)
                ServerState.Starting -> StatusPill(stringResource(R.string.pill_busy), colors.primary)
                ServerState.Stopped -> StatusPill(stringResource(R.string.pill_off), colors.onSurfaceVariant)
                is ServerState.Failed -> StatusPill(stringResource(R.string.pill_failed), colors.error)
            }
        }

        // PIN pairing: tanpa ini siapa pun di Wi-Fi yang sama bisa mengontrol HP ini.
        Surface(shape = ControlShape, color = colors.surfaceContainer) {
            Row(
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.pin_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        pin.chunked(3).joinToString(" "),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                    )
                }
                IconButton(onClick = onRegeneratePin) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.pin_new))
                }
            }
        }

        if (running != null) {
            if (clients.isEmpty()) {
                Text(
                    stringResource(R.string.server_waiting),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            } else {
                clients.forEach {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            it.name,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        StatusPill(it.address, successColor)
                    }
                }
            }
            SecondaryButton(stringResource(R.string.server_stop), onStop, Modifier.fillMaxWidth())
        } else {
            PrimaryButton(
                stringResource(R.string.server_start),
                onStart,
                Modifier.fillMaxWidth(),
                enabled = state != ServerState.Starting,
                icon = Icons.Filled.PlayArrow,
            )
        }
    }
}

// ----------------------------------------------------------------------- Fitur

@Composable
private fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun ScreenMirrorRow(
    status: ScreenStatus,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
) {
    val toggle = { if (status.available) onDisable() else onEnable() }
    SettingRow(
        title = stringResource(R.string.mirror_title),
        subtitle = when {
            status.streaming -> stringResource(R.string.mirror_streaming, status.width, status.height)
            status.available -> stringResource(R.string.mirror_ready, status.width, status.height)
            else -> stringResource(R.string.mirror_off)
        },
        subtitleColor = if (status.available) successColor else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clip(ControlShape).clickable { toggle() },
        leading = {
            Icon(
                painterResource(R.drawable.ic_role_host),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(22.dp),
            )
        },
        trailing = { Switch(checked = status.available, onCheckedChange = { toggle() }) },
    )
}

@Composable
private fun MirroringRow(
    mirrorAll: Boolean,
    selectedCount: Int,
    canSendTest: Boolean,
    onPick: () -> Unit,
    onSendTest: () -> Unit,
) {
    SettingRow(
        title = stringResource(R.string.forward_title),
        subtitle = if (mirrorAll) stringResource(R.string.all_apps) else stringResource(R.string.apps_selected, selectedCount),
        modifier = Modifier.clip(ControlShape).clickable(onClick = onPick),
        leading = { FeatureIcon(Icons.Filled.Notifications) },
        trailing = {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
            )
        },
    )
    if (canSendTest) {
        TextButton(onClick = onSendTest, modifier = Modifier.padding(start = 58.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.send_test))
        }
    }
}

@Composable
private fun FeatureIcon(icon: ImageVector) {
    Icon(
        icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
private fun RemoteAccessSection(
    deviceId: String,
    enabled: Boolean,
    signalingUrl: String,
    serverRunning: Boolean,
    relayState: RemoteRelayState,
    onToggle: (Boolean) -> Unit,
    onSaveUrl: (String) -> Unit,
) {
    var draftUrl by remember(signalingUrl) { mutableStateOf(signalingUrl) }
    val colors = MaterialTheme.colorScheme

    val (statusLabel, statusColor) = when {
        !enabled -> stringResource(R.string.internet_off) to colors.onSurfaceVariant
        signalingUrl.isBlank() -> stringResource(R.string.internet_need_url) to colors.error
        !serverRunning -> stringResource(R.string.internet_waiting) to colors.onSurfaceVariant
        relayState is RemoteRelayState.Online -> {
            val turnBadge = if (relayState.turnConfigured) stringResource(R.string.turn_on) else "STUN P2P"
            stringResource(R.string.internet_online, turnBadge) to successColor
        }

        relayState is RemoteRelayState.Connecting -> stringResource(R.string.internet_connecting) to colors.primary
        relayState is RemoteRelayState.Error -> stringResource(R.string.failed_with, relayState.message) to colors.error
        else -> stringResource(R.string.preparing) to colors.onSurfaceVariant
    }

    SettingRow(
        title = stringResource(R.string.internet_title),
        subtitle = statusLabel,
        subtitleColor = statusColor,
        leading = { FeatureIcon(Icons.Filled.Share) },
        trailing = { Switch(checked = enabled, onCheckedChange = onToggle) },
    )

    // Detail hanya muncul saat fitur dinyalakan agar layar tetap ringkas.
    AnimatedVisibility(visible = enabled) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = ControlShape, color = colors.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        stringResource(R.string.device_id),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                    SelectionContainer {
                        Text(
                            SavedHost.formatDeviceId(deviceId),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            OutlinedTextField(
                value = draftUrl,
                onValueChange = { draftUrl = it },
                label = { Text(stringResource(R.string.signaling_url)) },
                singleLine = true,
                shape = ControlShape,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            if (draftUrl.trim() != signalingUrl) {
                PrimaryButton(stringResource(R.string.save_url), { onSaveUrl(draftUrl.trim()) }, Modifier.fillMaxWidth())
            }
        }
    }
}

// ------------------------------------------------------------ Checklist izin

@Composable
private fun PermissionChecklistCard(items: List<PermissionItem>) {
    val grantedCount = items.count { it.granted }
    val complete = grantedCount == items.size
    var expanded by rememberSaveable { mutableStateOf(false) }

    AppCard(spacing = 14, padding = 16) {
        Row(
            modifier = Modifier.clip(ControlShape).clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                size = 40,
                container = (if (complete) successColor else MaterialTheme.colorScheme.error)
                    .copy(alpha = 0.12f),
            ) {
                Icon(
                    if (complete) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (complete) successColor else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (complete) stringResource(R.string.perm_all) else stringResource(R.string.perm_finish),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    stringResource(R.string.perm_count, grantedCount, items.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) stringResource(R.string.collapse) else stringResource(R.string.perm_show_all),
                tint = MaterialTheme.colorScheme.outline,
            )
        }
        if (!complete) {
            LinearProgressIndicator(
                progress = { grantedCount / items.size.toFloat() },
                modifier = Modifier.fillMaxWidth(),
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        }
        // Yang belum diizinkan selalu tampil; yang sudah hanya saat dibuka.
        items.filter { expanded || !it.granted }.forEach { item ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PermissionRow(item)
        }
    }
}
