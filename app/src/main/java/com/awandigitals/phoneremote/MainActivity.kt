package com.awandigitals.phoneremote

import android.content.Context
import android.content.Intent
import android.graphics.Color
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.awandigitals.phoneremote.core.ThemeMode
import com.awandigitals.phoneremote.core.localized
import com.awandigitals.phoneremote.ui.settings.AboutScreen
import com.awandigitals.phoneremote.ui.settings.SettingsScreen
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.awandigitals.phoneremote.client.ClientViewModel
import com.awandigitals.phoneremote.core.DeviceRole
import com.awandigitals.phoneremote.host.HostViewModel
import com.awandigitals.phoneremote.ui.RoleSelectionScreen
import com.awandigitals.phoneremote.ui.client.ClientScreen
import com.awandigitals.phoneremote.ui.host.HostScreen
import com.awandigitals.phoneremote.ui.theme.PhoneRemoteTheme

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(newBase.localized())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleMirrorNotificationIntent(intent)
        setContent {
            val prefs = PhoneRemoteApp.from(this).container.prefs
            val themeMode by prefs.themeMode.collectAsStateWithLifecycle()
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Warna ikon status/navigation bar mengikuti tema aplikasi, bukan tema sistem.
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            PhoneRemoteTheme(darkTheme = dark) {
                RootApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleMirrorNotificationIntent(intent)
    }

    private fun handleMirrorNotificationIntent(intent: Intent?) {
        if (intent?.action != ACTION_OPEN_MIRRORED_NOTIF) return
        val notifId = intent.getStringExtra(EXTRA_NOTIF_ID) ?: return
        val packageName = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val appName = intent.getStringExtra(EXTRA_APP_NAME).orEmpty()
        // Kosongkan action agar rotasi layar tidak mengirim ulang perintah yang sama.
        intent.action = null

        val container = PhoneRemoteApp.from(this).container
        if (container.prefs.role.value != DeviceRole.CLIENT) {
            container.prefs.setRole(DeviceRole.CLIENT)
        }
        container.clientRepository.handleNotificationLaunch(notifId, packageName, appName)
    }

    companion object {
        const val ACTION_OPEN_MIRRORED_NOTIF = "com.awandigitals.phoneremote.action.OPEN_MIRRORED_NOTIF"
        const val EXTRA_NOTIF_ID = "notifId"
        const val EXTRA_PACKAGE = "packageName"
        const val EXTRA_APP_NAME = "appName"
    }
}

private enum class HomePage { ROLES, SETTINGS, ABOUT }

/** Memilih layar berdasarkan peran perangkat yang tersimpan (null = belum memilih). */
@Composable
private fun RootApp() {
    val context = LocalContext.current
    val container = remember { PhoneRemoteApp.from(context).container }
    val role by container.prefs.role.collectAsStateWithLifecycle()

    var homePage by rememberSaveable { mutableStateOf(HomePage.ROLES) }

    val switchRole = {
        container.stopAll()
        container.prefs.setRole(null)
    }

    when (role) {
        null -> when (homePage) {
            HomePage.SETTINGS -> SettingsScreen(
                onBack = { homePage = HomePage.ROLES },
                onAbout = { homePage = HomePage.ABOUT },
            )

            HomePage.ABOUT -> AboutScreen(onBack = { homePage = HomePage.SETTINGS })

            HomePage.ROLES -> RoleSelectionScreen(
                onSelect = container.prefs::setRole,
                onSettings = { homePage = HomePage.SETTINGS },
            )
        }

        DeviceRole.HOST -> {
            val vm: HostViewModel = viewModel(
                factory = viewModelFactory { initializer { HostViewModel(container) } }
            )
            HostScreen(vm = vm, onSwitchRole = switchRole)
        }

        DeviceRole.CLIENT -> {
            val vm: ClientViewModel = viewModel(
                factory = viewModelFactory { initializer { ClientViewModel(container) } }
            )
            ClientScreen(vm = vm, onSwitchRole = switchRole)
        }
    }
}
