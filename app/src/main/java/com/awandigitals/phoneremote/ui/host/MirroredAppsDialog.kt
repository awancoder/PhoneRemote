package com.awandigitals.phoneremote.ui.host

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import com.awandigitals.phoneremote.R
import com.awandigitals.phoneremote.host.HostViewModel
import com.awandigitals.phoneremote.ui.AppCard
import com.awandigitals.phoneremote.ui.AppTopBar
import com.awandigitals.phoneremote.ui.ControlShape
import com.awandigitals.phoneremote.ui.IconTile

/** Layar penuh untuk memilih aplikasi mana yang notifikasinya diteruskan ke Client. */
@Composable
fun MirroredAppsDialog(vm: HostViewModel, onDismiss: () -> Unit) {
    val apps by vm.installedApps.collectAsStateWithLifecycle()
    val mirrorAll by vm.mirrorAll.collectAsStateWithLifecycle()
    val selected by vm.mirroredPackages.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) { vm.loadInstalledApps() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // Window dialog tidak mewarisi warna ikon status bar dari Activity, jadi atur sesuai tema.
        val view = LocalView.current
        val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
        Surface(Modifier.fillMaxSize()) {
            Scaffold(
                topBar = {
                    AppTopBar(
                        title = stringResource(R.string.forward_title),
                        subtitle = if (mirrorAll) stringResource(R.string.all_apps) else stringResource(R.string.apps_selected, selected.size),
                        onBack = onDismiss,
                    )
                },
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppCard(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        onClick = { vm.setMirrorAll(!mirrorAll) },
                        padding = 4,
                    ) {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.forward_all)) },
                            supportingContent = { Text(stringResource(R.string.forward_all_desc)) },
                            trailingContent = { Switch(checked = mirrorAll, onCheckedChange = vm::setMirrorAll) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }

                    // Daftar pilihan hanya relevan saat "semua aplikasi" mati.
                    if (mirrorAll) return@Column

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
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    )

                    val list = apps
                    if (list == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        val filtered = remember(list, query) {
                            list.filter {
                                it.appName.contains(query, ignoreCase = true) ||
                                    it.packageName.contains(query, ignoreCase = true)
                            }
                        }
                        if (filtered.isEmpty()) {
                            Text(
                                stringResource(R.string.no_app_match),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 24.dp),
                            )
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp),
                        ) {
                            items(filtered, key = { it.packageName }) { app ->
                                val checked = app.packageName in selected
                                ListItem(
                                    leadingContent = {
                                        IconTile(size = 40) {
                                            Text(
                                                app.appName.take(1).uppercase(),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    },
                                    headlineContent = { Text(app.appName) },
                                    supportingContent = {
                                        Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    trailingContent = {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { vm.setPackageMirrored(app.packageName, it) },
                                        )
                                    },
                                    modifier = Modifier.clip(ControlShape).clickable {
                                        vm.setPackageMirrored(app.packageName, !checked)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
