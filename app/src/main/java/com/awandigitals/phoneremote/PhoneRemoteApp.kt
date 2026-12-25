package com.awandigitals.phoneremote

import android.app.Application
import android.content.Context
import com.awandigitals.phoneremote.client.ClientForegroundService
import com.awandigitals.phoneremote.client.ClientRepository
import com.awandigitals.phoneremote.core.AppPreferences
import com.awandigitals.phoneremote.core.notification.NotificationChannels
import com.awandigitals.phoneremote.core.permission.PermissionChecker
import com.awandigitals.phoneremote.discovery.NsdAdvertiser
import com.awandigitals.phoneremote.discovery.NsdDiscovery
import com.awandigitals.phoneremote.host.AccessibilityKeeper
import com.awandigitals.phoneremote.host.HostForegroundService
import com.awandigitals.phoneremote.host.HostRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class PhoneRemoteApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensure(this)
        container = AppContainer(this)
        if (container.prefs.keepAccessibility) AccessibilityKeeper.restore(this)
    }

    companion object {
        fun from(context: Context): PhoneRemoteApp = context.applicationContext as PhoneRemoteApp
    }
}

/**
 * Service-locator sederhana. Service, NotificationListener, AccessibilityService, dan UI hidup
 * dalam satu proses dan harus berbagi state (server, sesi, PendingIntent), sehingga semuanya
 * berupa singleton milik Application.
 */
class AppContainer(val context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val prefs = AppPreferences(context)
    val permissionChecker = PermissionChecker(context)

    // Host
    val hostRepository = HostRepository(context, prefs, appScope)
    val nsdAdvertiser = NsdAdvertiser(context)

    // Client
    val clientRepository = ClientRepository(context, prefs, appScope)
    val nsdDiscovery = NsdDiscovery(context)

    /** Dipanggil saat pengguna berganti peran: matikan semua yang berjalan. */
    fun stopAll() {
        HostForegroundService.stop(context)
        clientRepository.disconnect()
        nsdDiscovery.stop()
    }

    @Suppress("unused") // dipakai oleh ClientViewModel
    fun startClientService() = ClientForegroundService.start(context)
}
