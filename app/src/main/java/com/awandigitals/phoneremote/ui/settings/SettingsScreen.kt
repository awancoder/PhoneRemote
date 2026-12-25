package com.awandigitals.phoneremote.ui.settings

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.awandigitals.phoneremote.PhoneRemoteApp
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.core.AppLanguage
import com.awandigitals.phoneremote.core.AppPreferences
import com.awandigitals.phoneremote.core.ThemeMode
import com.awandigitals.phoneremote.core.notification.NotificationChannels
import com.awandigitals.phoneremote.host.RemoteNotificationListener
import com.awandigitals.phoneremote.ui.AppCard
import com.awandigitals.phoneremote.ui.AppTopBar
import com.awandigitals.phoneremote.ui.ControlShape
import com.awandigitals.phoneremote.ui.PermissionRow
import com.awandigitals.phoneremote.ui.SectionHeader
import com.awandigitals.phoneremote.ui.findActivity
import com.awandigitals.phoneremote.ui.permissionItems
import com.awandigitals.phoneremote.ui.startActivitySafely

private const val URL_PRIVACY = "https://apps.awandigitals.com/phone-remote/privacy-policy"
private const val URL_APPS = "https://apps.awandigitals.com"
private const val URL_CONTRIBUTE = "https://contribute.awandigitals.com"

/** Membuka halaman web di browser bawaan sistem. */
fun Context.openWebsite(url: String) = startActivitySafely(Intent(Intent.ACTION_VIEW, url.toUri()))

@Composable
fun SettingsScreen(onBack: () -> Unit, onAbout: () -> Unit) {
    val context = LocalContext.current
    val container = remember { PhoneRemoteApp.from(context).container }
    val themeMode by container.prefs.themeMode.collectAsStateWithLifecycle()
    val language = remember { AppPreferences.readLanguage(context) }
    var permissions by remember { mutableStateOf(container.permissionChecker.hostState()) }
    val listenerBound by RemoteNotificationListener.isConnected.collectAsStateWithLifecycle()
    val refresh = { permissions = container.permissionChecker.hostState() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = { AppTopBar(title = stringResource(R.string.settings_title), onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Section(R.string.settings_language) {
                AppLanguage.entries.forEach { option ->
                    OptionRow(option.nativeName, option == language) {
                        if (option != language) {
                            container.prefs.setLanguage(option)
                            NotificationChannels.ensure(context.applicationContext)
                            context.findActivity()?.recreate()
                        }
                    }
                }
            }
            Section(R.string.settings_theme) {
                ThemeMode.entries.forEach { option ->
                    val label = when (option) {
                        ThemeMode.SYSTEM -> R.string.theme_system
                        ThemeMode.LIGHT -> R.string.theme_light
                        ThemeMode.DARK -> R.string.theme_dark
                    }
                    OptionRow(stringResource(label), option == themeMode) { container.prefs.setThemeMode(option) }
                }
            }
            Section(R.string.settings_permissions) {
                val items = permissionItems(
                    state = permissions.copy(notificationListenerBound = listenerBound),
                    onChanged = refresh,
                    onRebindListener = {
                        RemoteNotificationListener.requestRebindService(context, forceToggle = true)
                    },
                )
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items.forEachIndexed { index, item ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        PermissionRow(item)
                    }
                }
            }
            Section(R.string.settings_more) {
                LinkRow(stringResource(R.string.menu_awan_apps)) { context.openWebsite(URL_APPS) }
                LinkRow(stringResource(R.string.menu_contribute)) { context.openWebsite(URL_CONTRIBUTE) }
                LinkRow(stringResource(R.string.menu_privacy)) { context.openWebsite(URL_PRIVACY) }
                LinkRow(stringResource(R.string.menu_about), onAbout)
            }
        }
    }
}

@Composable
private fun Section(title: Int, content: @Composable ColumnScope.() -> Unit) {
    SectionHeader(stringResource(title), Modifier.padding(top = 8.dp))
    AppCard(spacing = 0, padding = 4, content = content)
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ControlShape)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun LinkRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ControlShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
        )
    }
}
