package com.awandigitals.phoneremote.ui.client

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.client.ClientState
import com.awandigitals.phoneremote.client.ClientViewModel
import com.awandigitals.phoneremote.core.Constants
import com.awandigitals.phoneremote.core.HostConnectionMode
import com.awandigitals.phoneremote.core.SavedHost
import com.awandigitals.phoneremote.core.permission.PERMISSION_ACCESS_LOCAL_NETWORK
import com.awandigitals.phoneremote.core.permission.SettingsIntents
import com.awandigitals.phoneremote.core.permission.localNetworkPermissionRequired
import com.awandigitals.phoneremote.core.protocol.GlobalActionName
import com.awandigitals.phoneremote.discovery.DiscoveredHost
import com.awandigitals.phoneremote.ui.AppCard
import com.awandigitals.phoneremote.ui.AppTopBar
import com.awandigitals.phoneremote.ui.CardShape
import com.awandigitals.phoneremote.ui.ConfirmDialog
import com.awandigitals.phoneremote.ui.ControlShape
import com.awandigitals.phoneremote.ui.IconTile
import com.awandigitals.phoneremote.ui.PrimaryButton
import com.awandigitals.phoneremote.ui.SecondaryButton
import com.awandigitals.phoneremote.ui.SectionHeader
import com.awandigitals.phoneremote.ui.StatusPill
import com.awandigitals.phoneremote.ui.findActivity
import com.awandigitals.phoneremote.ui.startActivitySafely
import com.awandigitals.phoneremote.ui.successColor

/** Data sementara untuk dialog Tambah / Edit / Pasangkan Host. */
private data class HostEditorDraft(
    val id: String? = null,
    val title: String,
    val name: String = "",
    val address: String = "",
    val port: Int = Constants.SERVER_PORT,
    val pin: String = "",
    val mode: HostConnectionMode = HostConnectionMode.LAN,
    val deviceId: String = "",
    val signalingUrl: String = "",
    val lockEndpoint: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientScreen(vm: ClientViewModel, onSwitchRole: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val state by vm.state.collectAsStateWithLifecycle()
    val savedHosts by vm.savedHosts.collectAsStateWithLifecycle()
    val fullscreenMirror by vm.fullscreenMirror.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var hostDraft by remember { mutableStateOf<HostEditorDraft?>(null) }
    var showHostSwitcher by remember { mutableStateOf(false) }
    var confirmSwitchRole by remember { mutableStateOf(false) }
    var hostToDelete by remember { mutableStateOf<SavedHost?>(null) }

    DisposableEffect(vm) {
        vm.onScreenShown()
        onDispose { vm.onScreenHidden() }
    }

    LaunchedEffect(vm) {
        vm.events.collect { message ->
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { vm.restartDiscovery() }
    LaunchedEffect(Unit) {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (localNetworkPermissionRequired) add(PERMISSION_ACCESS_LOCAL_NETWORK)
        }
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    val current = state
    if (current is ClientState.Connected && fullscreenMirror) {
        FullscreenMirrorScreen(
            vm = vm,
            hostName = current.hostName,
            snackbar = snackbar,
            onExit = vm::exitFullscreenMirror,
        )
        return
    }

    // Kembali ke beranda (pilih peran); konfirmasi dulu bila koneksi akan terputus.
    val goHome = {
        if (current is ClientState.Connected) confirmSwitchRole = true else onSwitchRole()
    }
    BackHandler(onBack = goHome)

    Scaffold(
        topBar = {
            val connected = current as? ClientState.Connected
            AppTopBar(
                showLogo = true,
                title = connected?.hostName ?: stringResource(R.string.pick_host),
                subtitle = connected?.let { stringResource(R.string.connected_at, it.address) } ?: stringResource(R.string.client_subtitle),
                subtitleColor = if (connected != null) successColor
                else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                if (connected != null) {
                    TextButton(onClick = { showHostSwitcher = true }) { Text(stringResource(R.string.action_switch)) }
                } else {
                    IconButton(onClick = vm::restartDiscovery) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.rescan))
                    }
                }
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Menu")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (connected != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.disconnect_menu)) },
                            onClick = {
                                menuOpen = false
                                vm.disconnect()
                            },
                        )
                    }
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
        floatingActionButton = {
            if (current !is ClientState.Connected) {
                ExtendedFloatingActionButton(
                    onClick = { hostDraft = HostEditorDraft(title = resources.getString(R.string.add_host_title)) },
                    icon = { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.add_manual)) },
                    text = { Text(stringResource(R.string.add_manual)) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (current is ClientState.Connected) {
                ConnectedHostDashboard(vm = vm, state = current)
            } else {
                HostPickerContent(
                    vm = vm,
                    state = current,
                    savedHosts = savedHosts,
                    onPairDiscovered = { discovered ->
                        hostDraft = HostEditorDraft(
                            title = resources.getString(R.string.pair_title, discovered.name),
                            name = discovered.name,
                            address = discovered.address,
                            port = discovered.port,
                            lockEndpoint = true,
                        )
                    },
                    onEditSaved = { host ->
                        hostDraft = HostEditorDraft(
                            id = host.id,
                            title = resources.getString(R.string.edit_host),
                            name = host.name,
                            address = host.address,
                            port = host.port,
                            pin = host.pin,
                            mode = host.mode,
                            deviceId = host.deviceId,
                            signalingUrl = host.signalingUrl,
                        )
                    },
                    onDeleteSaved = { hostToDelete = it },
                )
            }
        }
    }

    hostToDelete?.let { host ->
        ConfirmDialog(
            title = stringResource(R.string.delete_title, host.name),
            message = stringResource(R.string.delete_message),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = { vm.deleteHost(host) },
            onDismiss = { hostToDelete = null },
        )
    }

    if (confirmSwitchRole) {
        ConfirmDialog(
            title = stringResource(R.string.home_confirm_title),
            message = stringResource(R.string.home_confirm_client),
            confirmLabel = stringResource(R.string.home_confirm_action),
            onConfirm = onSwitchRole,
            onDismiss = { confirmSwitchRole = false },
        )
    }

    hostDraft?.let { draft ->
        HostEditorSheet(
            draft = draft,
            onDismiss = { hostDraft = null },
            onSave = { name, mode, address, port, deviceId, signalingUrl, pin, connectNow ->
                vm.saveHost(
                    id = draft.id,
                    name = name,
                    address = address,
                    port = port,
                    pin = pin,
                    connectImmediately = connectNow,
                    mode = mode,
                    deviceId = deviceId,
                    signalingUrl = signalingUrl,
                )
                hostDraft = null
            },
        )
    }

    if (showHostSwitcher && current is ClientState.Connected) {
        HostSwitcherSheet(
            activeHostId = current.hostId,
            savedHosts = savedHosts,
            onSelectHost = { host ->
                showHostSwitcher = false
                vm.connectSavedHost(host)
            },
            onDisconnectToPicker = {
                showHostSwitcher = false
                vm.disconnect()
            },
            onDismiss = { showHostSwitcher = false },
        )
    }
}

// ============================================================== Halaman Pilih Host

@Composable
private fun HostPickerContent(
    vm: ClientViewModel,
    state: ClientState,
    savedHosts: List<SavedHost>,
    onPairDiscovered: (DiscoveredHost) -> Unit,
    onEditSaved: (SavedHost) -> Unit,
    onDeleteSaved: (SavedHost) -> Unit,
) {
    val discoveredHosts by vm.discoveredHosts.collectAsStateWithLifecycle()
    val isDiscovering by vm.isDiscovering.collectAsStateWithLifecycle()
    val discoveryError by vm.discoveryError.collectAsStateWithLifecycle()
    val busy = state is ClientState.Connecting

    // Cocokkan Host tersimpan dengan hasil NSD aktif di Wi-Fi.
    val onlineMatchBySavedId = remember(savedHosts, discoveredHosts) {
        savedHosts.associate { saved ->
            val match = discoveredHosts.firstOrNull { d ->
                (d.address.equals(saved.address, ignoreCase = true) && d.port == saved.port) ||
                    d.name.equals(saved.name, ignoreCase = true)
            }
            saved.id to match
        }
    }
    val matchedDiscoveredKeys = remember(onlineMatchBySavedId) {
        onlineMatchBySavedId.values.filterNotNull().map { "${it.address}:${it.port}" }.toSet()
    }
    val unpairedDiscovered = remember(discoveredHosts, matchedDiscoveredKeys) {
        discoveredHosts.filterNot { "${it.address}:${it.port}" in matchedDiscoveredKeys }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state !is ClientState.Disconnected) {
            item { StatusBanner(state, onCancel = vm::disconnect) }
        }

        // ---- Bagian 1: Host Tersimpan ----
        if (savedHosts.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.saved)) }
            items(savedHosts, key = { it.id }) { host ->
                val onlineMatch = onlineMatchBySavedId[host.id]
                SavedHostCard(
                    host = host,
                    onlineMatch = onlineMatch,
                    enabled = !busy,
                    onConnect = {
                        vm.connectSavedHost(
                            host = host,
                            overrideAddress = onlineMatch?.address,
                            overridePort = onlineMatch?.port,
                        )
                    },
                    onEdit = { onEditSaved(host) },
                    onDelete = { onDeleteSaved(host) },
                )
            }
        }

        // ---- Bagian 2: Ditemukan di Wi-Fi (NSD) ----
        item {
            SectionHeader(stringResource(R.string.found_wifi)) {
                if (isDiscovering) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
        }

        if (unpairedDiscovered.isEmpty()) {
            item {
                val allSaved = onlineMatchBySavedId.values.any { it != null }
                DiscoveryEmptyState(error = discoveryError, allSaved = allSaved)
            }
        } else {
            items(unpairedDiscovered, key = { "${it.address}:${it.port}" }) { discovered ->
                DiscoveredHostCard(
                    host = discovered,
                    enabled = !busy,
                    onPair = { onPairDiscovered(discovered) },
                )
            }
        }
    }
}

@Composable
private fun DiscoveryEmptyState(error: String?, allSaved: Boolean) {
    val colors = MaterialTheme.colorScheme
    AppCard(spacing = 8) {
        Text(
            when {
                error != null -> stringResource(R.string.scan_failed)
                allSaved -> stringResource(R.string.no_new_host)
                else -> stringResource(R.string.searching_host)
            },
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = error ?: if (allSaved) {
                stringResource(R.string.all_saved)
            } else {
                stringResource(R.string.discovery_steps)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (error != null) colors.error else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusBanner(state: ClientState, onCancel: () -> Unit) {
    val (title, body, isError) = when (state) {
        is ClientState.Connecting -> Triple(
            if (state.attempt == 0) stringResource(R.string.connecting) else stringResource(R.string.reconnecting),
            if (state.attempt == 0) state.label else "${state.label} (${state.lastError ?: stringResource(R.string.disconnected_short)})",
            false,
        )

        is ClientState.Failed -> Triple(stringResource(R.string.connect_failed), state.message, true)
        else -> return
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isError) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(body, style = MaterialTheme.typography.bodySmall)
            }
            if (state is ClientState.Connecting) {
                OutlinedButton(onClick = onCancel, shape = ControlShape) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    }
}

@Composable
private fun SavedHostCard(
    host: SavedHost,
    onlineMatch: DiscoveredHost?,
    enabled: Boolean,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val isOnline = onlineMatch != null
    val displayEndpoint = onlineMatch?.let { "${it.address}:${it.port}" } ?: host.endpointLabel
    val colors = MaterialTheme.colorScheme

    AppCard(onClick = onConnect, enabled = enabled, padding = 16) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile {
                Icon(painterResource(R.drawable.ic_role_host), null, tint = colors.onPrimaryContainer)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = host.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = displayEndpoint,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.host_options))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                        text = { Text(stringResource(R.string.edit_host)) },
                        onClick = {
                            menuOpen = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                        text = { Text(stringResource(R.string.delete_host)) },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (isOnline) StatusPill(stringResource(R.string.online_wifi), successColor)
                else StatusPill(stringResource(R.string.not_detected), colors.onSurfaceVariant)
            }
            if (isOnline) {
                Button(onClick = onConnect, enabled = enabled, shape = ControlShape) { Text(stringResource(R.string.action_connect)) }
            } else {
                FilledTonalButton(onClick = onConnect, enabled = enabled, shape = ControlShape) {
                    Text(stringResource(R.string.action_connect))
                }
            }
        }
    }
}

@Composable
private fun DiscoveredHostCard(
    host: DiscoveredHost,
    enabled: Boolean,
    onPair: () -> Unit,
) {
    AppCard(onClick = onPair, enabled = enabled, padding = 16) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(container = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Icon(painterResource(R.drawable.ic_role_host), null)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(host.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${host.address}:${host.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(onClick = onPair, enabled = enabled, shape = ControlShape) {
                Text(stringResource(R.string.action_pair))
            }
        }
    }
}

// ====================================================== Dashboard Host Terhubung

@Composable
private fun ConnectedHostDashboard(
    vm: ClientViewModel,
    state: ClientState.Connected,
) {
    val screenStatus by vm.screenStatus.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var notificationsAllowed by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter {
            it.appName.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
    }

    // Peluncur berbentuk grid: ikon inisial + nama, seperti laci aplikasi di HP.
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 80.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!notificationsAllowed) {
            fullWidthItem {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = CardShape,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.notif_off_title), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.notif_off_desc),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(
                            shape = ControlShape,
                            onClick = {
                                context.startActivitySafely(SettingsIntents.appNotificationSettings(context))
                            },
                        ) { Text(stringResource(R.string.action_enable)) }
                    }
                }
            }
        }

        // ---- Hero Card: Mirror Layar Fullscreen ----
        fullWidthItem {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.host_screen),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (screenStatus.available) StatusPill(stringResource(R.string.pill_ready), successColor)
                    else StatusPill(stringResource(R.string.pill_inactive), MaterialTheme.colorScheme.error)
                }
                Text(
                    text = if (screenStatus.available) {
                        stringResource(R.string.screen_view_hint, state.hostName)
                    } else {
                        stringResource(R.string.screen_off_hint)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PrimaryButton(
                    stringResource(R.string.open_full),
                    vm::enterFullscreenMirror,
                    Modifier.fillMaxWidth(),
                    icon = Icons.Filled.PlayArrow,
                )
                SecondaryButton(
                    stringResource(R.string.wake_host),
                    vm::wakeAndUnlock,
                    Modifier.fillMaxWidth(),
                    icon = Icons.Filled.Lock,
                )
            }
        }

        // ---- Bagian Aplikasi di Host ----
        fullWidthItem {
            Column {
                SectionHeader(stringResource(R.string.host_apps)) {
                    IconButton(onClick = vm::refreshApps) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.reload_apps))
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_apps)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.clear_search))
                            }
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (filtered.isEmpty()) {
            fullWidthItem {
                Text(
                    if (apps.isEmpty()) stringResource(R.string.waiting_apps, state.hostName)
                    else stringResource(R.string.no_app_match_query, query),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp),
                )
            }
        } else {
            gridItems(filtered, key = { it.packageName }) { app ->
                Column(
                    modifier = Modifier
                        .clip(ControlShape)
                        .clickable { vm.launchApp(app) }
                        .padding(vertical = 8.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconTile(size = 56) {
                        Text(
                            app.appName.take(1).uppercase(),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        app.appName,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun LazyGridScope.fullWidthItem(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

// ====================================================== Mirror Layar Fullscreen

@Composable
private fun FullscreenMirrorScreen(
    vm: ClientViewModel,
    hostName: String,
    snackbar: SnackbarHostState,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var controlsVisible by rememberSaveable { mutableStateOf(false) }

    // Mode imersif penuh: sembunyikan status bar & navigation bar sistem selama mirror fullscreen.
    DisposableEffect(view) {
        val window = context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.let {
            it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    BackHandler {
        if (controlsVisible) {
            controlsVisible = false
        } else {
            onExit()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // 100% layar untuk tampilan mirror HP Host.
        MirrorSurfaceView(
            vm = vm,
            modifier = Modifier.fillMaxSize(),
        )

        // Tombol melayang minimalis di pojok kanan atas untuk membuka/menutup kontrol Host.
        if (!controlsVisible) {
            Surface(
                onClick = { controlsVisible = true },
                color = Color.Black.copy(alpha = 0.45f),
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Menu,
                    contentDescription = stringResource(R.string.open_controls),
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.padding(10.dp).size(20.dp),
                )
            }
        }

        // Overlay kontrol Host (header atas + bar navigasi bawah) hanya saat dipanggil.
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(onClick = { controlsVisible = false }),
            ) {
                // Header melayang atas
                Surface(
                    color = Color.Black.copy(alpha = 0.78f),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = hostName,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                vm.wakeAndUnlock()
                                controlsVisible = false
                            },
                        ) {
                            Text(stringResource(R.string.action_wake), color = Color.White)
                        }
                        FilledTonalButton(onClick = onExit) {
                            Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_exit))
                        }
                    }
                }

                // Bar navigasi sistem HP Host di bawah
                Surface(
                    color = Color.Black.copy(alpha = 0.80f),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DockActionButton(stringResource(R.string.action_back), Icons.AutoMirrored.Filled.ArrowBack) {
                            vm.globalAction(GlobalActionName.BACK)
                            controlsVisible = false
                        }
                        DockActionButton("Home", Icons.Filled.Home) {
                            vm.globalAction(GlobalActionName.HOME)
                            controlsVisible = false
                        }
                        DockActionButton("Recent", Icons.AutoMirrored.Filled.List) {
                            vm.globalAction(GlobalActionName.RECENTS)
                            controlsVisible = false
                        }
                        DockActionButton("Notif", Icons.Filled.Notifications) {
                            vm.globalAction(GlobalActionName.NOTIFICATIONS)
                            controlsVisible = false
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = 16.dp),
        )
    }
}

@Composable
private fun DockActionButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(ControlShape)
            .clickable(onClick = onClick)
            .widthIn(min = 68.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

// ====================================================== Dialog Tambah / Edit Host

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HostEditorSheet(
    draft: HostEditorDraft,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        mode: HostConnectionMode,
        address: String,
        port: Int,
        deviceId: String,
        signalingUrl: String,
        pin: String,
        connectNow: Boolean,
    ) -> Unit,
) {
    var mode by remember(draft) { mutableStateOf(draft.mode) }
    var name by remember(draft) { mutableStateOf(draft.name) }
    var address by remember(draft) { mutableStateOf(draft.address) }
    var portText by remember(draft) { mutableStateOf(draft.port.toString()) }
    var deviceId by remember(draft) { mutableStateOf(draft.deviceId) }
    var signalingUrl by remember(draft) { mutableStateOf(draft.signalingUrl) }
    var pin by remember(draft) { mutableStateOf(draft.pin) }

    val parsedPort = portText.toIntOrNull()?.takeIf { it in 1..65535 }
    val valid = pin.length == Constants.PIN_LENGTH && when (mode) {
        HostConnectionMode.LAN -> address.trim().isNotEmpty() && parsedPort != null
        HostConnectionMode.INTERNET ->
            SavedHost.normalizeDeviceId(deviceId).length >= 6 && signalingUrl.trim().isNotEmpty()
    }

    val save = { connectNow: Boolean ->
        onSave(
            name,
            mode,
            address,
            parsedPort ?: Constants.SERVER_PORT,
            deviceId,
            signalingUrl,
            pin,
            connectNow,
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                Text(draft.title, style = MaterialTheme.typography.headlineSmall)
                if (draft.lockEndpoint) {
                    // Alamat sudah diketahui dari pemindaian, jadi cukup minta PIN.
                    Text(
                        "${draft.address}:${draft.port}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!draft.lockEndpoint) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = mode == HostConnectionMode.LAN,
                        onClick = { mode = HostConnectionMode.LAN },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    ) { Text(stringResource(R.string.local_wifi)) }
                    SegmentedButton(
                        selected = mode == HostConnectionMode.INTERNET,
                        onClick = { mode = HostConnectionMode.INTERNET },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    ) { Text("Internet") }
                }
            }
            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it.filter(Char::isDigit).take(Constants.PIN_LENGTH) },
                label = { Text(stringResource(R.string.pin_from_host)) },
                supportingText = { Text(stringResource(R.string.pin_support, Constants.PIN_LENGTH)) },
                singleLine = true,
                shape = ControlShape,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
            if (mode == HostConnectionMode.LAN) {
                if (!draft.lockEndpoint) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = address,
                            onValueChange = { address = it.trim() },
                            label = { Text(stringResource(R.string.ip_address)) },
                            singleLine = true,
                            shape = ControlShape,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.weight(2f),
                        )
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                            label = { Text("Port") },
                            singleLine = true,
                            shape = ControlShape,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                OutlinedTextField(
                    value = deviceId,
                    onValueChange = { deviceId = it.filter { c -> c.isLetterOrDigit() || c == ' ' }.take(15) },
                    label = { Text(stringResource(R.string.device_id_field)) },
                    singleLine = true,
                    shape = ControlShape,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = signalingUrl,
                    onValueChange = { signalingUrl = it.trim() },
                    label = { Text(stringResource(R.string.signaling_url)) },
                    singleLine = true,
                    shape = ControlShape,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.host_name_optional)) },
                singleLine = true,
                shape = ControlShape,
                modifier = Modifier.fillMaxWidth(),
            )
            PrimaryButton(stringResource(R.string.save_connect), { save(true) }, Modifier.fillMaxWidth(), enabled = valid)
            if (draft.id != null) {
                SecondaryButton(stringResource(R.string.save_only), { save(false) }, Modifier.fillMaxWidth(), enabled = valid)
            }
        }
    }
}

// ====================================================== Dialog Ganti Host Cepat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HostSwitcherSheet(
    activeHostId: String?,
    savedHosts: List<SavedHost>,
    onSelectHost: (SavedHost) -> Unit,
    onDisconnectToPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.switch_host),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            if (savedHosts.isEmpty()) {
                Text(
                    stringResource(R.string.no_saved_host),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            } else {
                savedHosts.forEach { host ->
                    val isActive = host.id == activeHostId
                    ListItem(
                        headlineContent = {
                            Text(host.name, fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal)
                        },
                        supportingContent = { Text(host.endpointLabel) },
                        trailingContent = { if (isActive) StatusPill(stringResource(R.string.pill_active), successColor) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .clip(ControlShape)
                            .clickable(enabled = !isActive) { onSelectHost(host) },
                    )
                }
            }
            SecondaryButton(
                stringResource(R.string.host_list),
                onDisconnectToPicker,
                Modifier.fillMaxWidth(),
            )
        }
    }
}
