package com.awandigitals.phoneremote.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.core.permission.HostPermissionState
import com.awandigitals.phoneremote.core.permission.PERMISSION_ACCESS_LOCAL_NETWORK
import com.awandigitals.phoneremote.core.permission.SettingsIntents
import com.awandigitals.phoneremote.core.permission.localNetworkPermissionRequired

private enum class Consent(val title: Int, val message: Int) {
    ACCESSIBILITY(R.string.consent_a11y_title, R.string.consent_a11y_message),
    NOTIFICATION(R.string.consent_notif_title, R.string.consent_notif_message),
}

data class PermissionItem(
    val title: String,
    val description: String,
    val granted: Boolean,
    val actionLabel: String,
    val onAction: () -> Unit,
    val secondaryActionLabel: String? = null,
    val onSecondaryAction: (() -> Unit)? = null,
)

/** Daftar izin aplikasi beserta aksi untuk memberikannya. Dipakai layar Host dan Pengaturan. */
@Composable
fun permissionItems(
    state: HostPermissionState,
    onChanged: () -> Unit,
    onRebindListener: () -> Unit,
): List<PermissionItem> {
    val context = LocalContext.current
    var askedPostNotifications by rememberSaveable { mutableStateOf(false) }
    var askedLocalNetwork by rememberSaveable { mutableStateOf(false) }
    val postLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onChanged() }
    val localLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onChanged() }
    val blocked = state.notificationAccess && !state.notificationListenerBound
    // Penjelasan dan persetujuan sebelum membuka pengaturan izin sensitif (kebijakan Google Play).
    var consent by rememberSaveable { mutableStateOf<Consent?>(null) }
    consent?.let { current ->
        ConfirmDialog(
            title = stringResource(current.title),
            message = stringResource(current.message),
            confirmLabel = stringResource(R.string.action_agree),
            onConfirm = {
                context.startActivitySafely(
                    if (current == Consent.ACCESSIBILITY) SettingsIntents.accessibility()
                    else SettingsIntents.notificationListener()
                )
            },
            onDismiss = { consent = null },
        )
    }
    val grant = stringResource(R.string.action_grant)

    val items = mutableListOf(
        PermissionItem(
            title = stringResource(R.string.perm_notification_access),
            description = stringResource(
                when {
                    state.notificationAccess && state.notificationListenerBound -> R.string.perm_notification_access_ok
                    blocked -> R.string.perm_notification_access_blocked
                    else -> R.string.perm_notification_access_off
                }
            ),
            granted = state.notificationAccess && state.notificationListenerBound,
            actionLabel = if (blocked) stringResource(R.string.action_autostart) else grant,
            onAction = {
                if (blocked) {
                    context.startActivitySafely(
                        SettingsIntents.xiaomiAutostart(),
                        fallback = SettingsIntents.appDetails(context),
                    )
                } else {
                    consent = Consent.NOTIFICATION
                }
            },
            secondaryActionLabel = if (blocked) stringResource(R.string.action_reconnect) else null,
            onSecondaryAction = if (blocked) onRebindListener else null,
        ),
        PermissionItem(
            title = stringResource(R.string.perm_accessibility),
            description = stringResource(R.string.perm_accessibility_desc),
            granted = state.accessibility,
            actionLabel = grant,
            onAction = { consent = Consent.ACCESSIBILITY },
        ),
        PermissionItem(
            title = stringResource(R.string.perm_battery),
            description = stringResource(R.string.perm_battery_desc),
            granted = state.batteryOptimizationIgnored,
            actionLabel = grant,
            onAction = { context.startActivitySafely(SettingsIntents.batteryOptimizationList()) },
        ),
        PermissionItem(
            title = stringResource(R.string.perm_notifications),
            description = stringResource(R.string.perm_notifications_desc),
            granted = state.postNotifications,
            actionLabel = grant,
            onAction = {
                // Dialog sistem tidak muncul lagi setelah ditolak, dan tidak ada di bawah Android 13.
                if (Build.VERSION.SDK_INT >= 33 && !askedPostNotifications) {
                    askedPostNotifications = true
                    postLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    context.startActivitySafely(SettingsIntents.appDetails(context))
                }
            },
        ),
    )
    if (localNetworkPermissionRequired) {
        items += PermissionItem(
            title = stringResource(R.string.perm_local_network),
            description = stringResource(R.string.perm_local_network_desc),
            granted = state.localNetwork,
            actionLabel = grant,
            onAction = {
                if (askedLocalNetwork) {
                    context.startActivitySafely(SettingsIntents.appDetails(context))
                } else {
                    askedLocalNetwork = true
                    localLauncher.launch(PERMISSION_ACCESS_LOCAL_NETWORK)
                }
            },
        )
    }
    return items
}

@Composable
fun PermissionRow(item: PermissionItem) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = if (item.granted) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                contentDescription = stringResource(if (item.granted) R.string.perm_granted else R.string.perm_not_granted),
                tint = if (item.granted) successColor else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    item.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!item.granted && item.secondaryActionLabel == null) {
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = item.onAction, shape = ControlShape) { Text(item.actionLabel) }
            }
        }
        if (!item.granted && item.secondaryActionLabel != null && item.onSecondaryAction != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = item.onAction, shape = ControlShape, modifier = Modifier.weight(1f)) {
                    Text(item.actionLabel, maxLines = 1)
                }
                OutlinedButton(onClick = item.onSecondaryAction, shape = ControlShape, modifier = Modifier.weight(1f)) {
                    Text(item.secondaryActionLabel, maxLines = 1)
                }
            }
        }
    }
}
