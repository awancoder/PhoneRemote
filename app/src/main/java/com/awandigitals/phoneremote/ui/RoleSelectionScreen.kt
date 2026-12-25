package com.awandigitals.phoneremote.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.core.DeviceRole
import com.awandigitals.phoneremote.ui.theme.PhoneRemoteTheme

@Composable
fun RoleSelectionScreen(onSelect: (DeviceRole) -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    var confirmExit by rememberSaveable { mutableStateOf(false) }
    BackHandler { confirmExit = true }
    if (confirmExit) {
        ConfirmDialog(
            title = stringResource(R.string.exit_title),
            message = stringResource(R.string.exit_message),
            confirmLabel = stringResource(R.string.action_exit),
            onConfirm = { context.findActivity()?.finish() },
            onDismiss = { confirmExit = false },
        )
    }
    Scaffold { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            // Bisa digulir di layar pendek/landscape, tetap terpusat di layar tinggi.
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(min = maxHeight)
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Header(onSettings)
                Column(
                    modifier = Modifier.padding(vertical = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SectionHeader(stringResource(R.string.role_pick))
                    RoleCard(
                        icon = R.drawable.ic_role_host,
                        title = stringResource(R.string.role_host),
                        description = stringResource(R.string.role_host_desc),
                        onClick = { onSelect(DeviceRole.HOST) },
                    )
                    RoleCard(
                        icon = R.drawable.ic_role_client,
                        title = stringResource(R.string.role_client),
                        description = stringResource(R.string.role_client_desc),
                        onClick = { onSelect(DeviceRole.CLIENT) },
                    )
                }
                Footer()
            }
        }
    }
}

@Composable
private fun Header(onSettings: () -> Unit) {
    Column(Modifier.padding(top = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppLogo(size = 56)
            Spacer(Modifier.width(16.dp))
            Text(
                "Phone Remote",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onSettings) {
                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title))
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(R.string.home_tagline),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RoleCard(
    @DrawableRes icon: Int,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AppCard(onClick = onClick, padding = 18) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(size = 52) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.outline,
            )
        }
    }
}

@Composable
private fun Footer() {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.home_footer), style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@Preview(name = "Light", showBackground = true)
@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun RoleSelectionPreview() {
    PhoneRemoteTheme { RoleSelectionScreen(onSelect = {}, onSettings = {}) }
}
