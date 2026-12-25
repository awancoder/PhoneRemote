package com.awandigitals.phoneremote.core

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/**
 * Penyimpanan preferensi sederhana (SharedPreferences) yang mengekspos StateFlow
 * agar UI, Service, dan NotificationListener selalu melihat nilai terbaru.
 */
class AppPreferences(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---------- Peran perangkat ----------
    private val _role = MutableStateFlow(
        sp.getString(KEY_ROLE, null)?.let { runCatching { DeviceRole.valueOf(it) }.getOrNull() }
    )
    val role: StateFlow<DeviceRole?> = _role.asStateFlow()

    fun setRole(role: DeviceRole?) {
        sp.edit { if (role == null) remove(KEY_ROLE) else putString(KEY_ROLE, role.name) }
        _role.value = role
    }

    // ---------- Tampilan: tema & bahasa ----------
    private val _themeMode = MutableStateFlow(
        sp.getString(KEY_THEME, null)?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        sp.edit { putString(KEY_THEME, mode.name) }
        _themeMode.value = mode
    }

    fun setLanguage(language: AppLanguage) {
        sp.edit { putString(KEY_LANGUAGE, language.tag) }
    }

    // ---------- Host: PIN pairing ----------
    /** PIN 6 digit yang harus dimasukkan Client. Dibuat otomatis saat pertama dibaca. */
    val hostPin: StateFlow<String> get() = _hostPin
    private val _hostPin = MutableStateFlow(sp.getString(KEY_HOST_PIN, null) ?: generateAndStorePin())

    fun regenerateHostPin() {
        _hostPin.value = generateAndStorePin()
    }

    private fun generateAndStorePin(): String {
        val random = SecureRandom()
        val pin = buildString { repeat(Constants.PIN_LENGTH) { append(random.nextInt(10)) } }
        sp.edit { putString(KEY_HOST_PIN, pin) }
        return pin
    }

    // ---------- Host: izinkan Client menyalakan mirror (opt-in, default mati) ----------
    private val _remoteMirrorStart = MutableStateFlow(sp.getBoolean(KEY_REMOTE_MIRROR_START, false))
    val remoteMirrorStart: StateFlow<Boolean> = _remoteMirrorStart.asStateFlow()

    fun setRemoteMirrorStart(enabled: Boolean) {
        sp.edit { putBoolean(KEY_REMOTE_MIRROR_START, enabled) }
        _remoteMirrorStart.value = enabled
    }

    // ---------- Host: Akses Jarak Jauh (Internet / Hybrid WebRTC) ----------
    /** Device ID permanen 9 digit (mirip RustDesk/AnyDesk) untuk remote via server Rust. */
    val hostDeviceId: StateFlow<String> get() = _hostDeviceId
    private val _hostDeviceId = MutableStateFlow(
        sp.getString(KEY_HOST_DEVICE_ID, null)?.takeIf { it.length >= 6 } ?: generateAndStoreDeviceId()
    )

    /** Secret acak permanen agar hanya Host ini yang boleh mendaftarkan/mengambil alih deviceId-nya. */
    val hostSecret: String
        get() = sp.getString(KEY_HOST_SECRET, null)?.takeIf { it.length >= 32 } ?: generateAndStoreHostSecret()

    private val _remoteAccessEnabled = MutableStateFlow(sp.getBoolean(KEY_REMOTE_ENABLED, false))
    val remoteAccessEnabled: StateFlow<Boolean> = _remoteAccessEnabled.asStateFlow()

    private val _signalingUrl = MutableStateFlow(sp.getString(KEY_SIGNALING_URL, "").orEmpty())
    val signalingUrl: StateFlow<String> = _signalingUrl.asStateFlow()

    fun setRemoteAccessEnabled(enabled: Boolean) {
        sp.edit { putBoolean(KEY_REMOTE_ENABLED, enabled) }
        _remoteAccessEnabled.value = enabled
    }

    fun setSignalingUrl(url: String) {
        val clean = url.trim()
        sp.edit { putString(KEY_SIGNALING_URL, clean) }
        _signalingUrl.value = clean
    }

    private fun generateAndStoreDeviceId(): String {
        val random = SecureRandom()
        // 9 digit tanpa awalan 0 agar mudah dibaca & diketik.
        val id = buildString {
            append(1 + random.nextInt(9))
            repeat(8) { append(random.nextInt(10)) }
        }
        sp.edit { putString(KEY_HOST_DEVICE_ID, id) }
        return id
    }

    private fun generateAndStoreHostSecret(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        sp.edit { putString(KEY_HOST_SECRET, hex) }
        return hex
    }

    // ---------- Host: aplikasi yang notifikasinya di-mirror ----------
    private val _mirrorAll = MutableStateFlow(sp.getBoolean(KEY_MIRROR_ALL, false))
    val mirrorAll: StateFlow<Boolean> = _mirrorAll.asStateFlow()

    private val _mirroredPackages = MutableStateFlow(
        sp.getStringSet(KEY_MIRRORED_PACKAGES, null)?.toSet()
            ?: setOf(Constants.PKG_WHATSAPP, Constants.PKG_WHATSAPP_BUSINESS)
    )
    val mirroredPackages: StateFlow<Set<String>> = _mirroredPackages.asStateFlow()

    fun setMirrorAll(value: Boolean) {
        sp.edit { putBoolean(KEY_MIRROR_ALL, value) }
        _mirrorAll.value = value
    }

    fun setPackageMirrored(packageName: String, mirrored: Boolean) {
        val updated = if (mirrored) _mirroredPackages.value + packageName
        else _mirroredPackages.value - packageName
        sp.edit { putStringSet(KEY_MIRRORED_PACKAGES, updated.toSet()) }
        _mirroredPackages.value = updated
    }

    fun shouldMirror(packageName: String): Boolean =
        _mirrorAll.value || packageName in _mirroredPackages.value

    // ---------- Host: aksesibilitas pernah dinyalakan pengguna (untuk dipulihkan) ----------
    var keepAccessibility: Boolean
        get() = sp.getBoolean(KEY_KEEP_ACCESSIBILITY, false)
        set(value) = sp.edit { putBoolean(KEY_KEEP_ACCESSIBILITY, value) }

    // ---------- Host: apakah service seharusnya berjalan (untuk restart sticky) ----------
    var hostEnabled: Boolean
        get() = sp.getBoolean(KEY_HOST_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_HOST_ENABLED, value) }

    // ---------- Client: daftar multi-host tersimpan ----------
    private val _savedHosts = MutableStateFlow(loadInitialSavedHosts())
    val savedHosts: StateFlow<List<SavedHost>> = _savedHosts.asStateFlow()

    private fun loadInitialSavedHosts(): List<SavedHost> {
        val stored = SavedHost.decodeList(sp.getString(KEY_SAVED_HOSTS, null))
        if (stored.isNotEmpty()) return stored.sortedByDescending { it.lastConnectedAt }

        // Migrasi halus dari format lama (1 host manual + 1 PIN) bila sudah pernah dipakai.
        val legacyHost = sp.getString(KEY_MANUAL_HOST, "").orEmpty().trim()
        val legacyPin = sp.getString(KEY_CLIENT_PIN, "").orEmpty()
        if (legacyHost.isNotEmpty() && legacyPin.length == Constants.PIN_LENGTH) {
            val legacyPort = sp.getInt(KEY_MANUAL_PORT, Constants.SERVER_PORT)
            val migrated = listOf(
                SavedHost(
                    name = legacyHost,
                    address = legacyHost,
                    port = legacyPort,
                    pin = legacyPin,
                )
            )
            persistSavedHosts(migrated)
            return migrated
        }
        return emptyList()
    }

    private fun persistSavedHosts(list: List<SavedHost>) {
        val sorted = list.sortedByDescending { it.lastConnectedAt }
        sp.edit { putString(KEY_SAVED_HOSTS, SavedHost.encodeList(sorted)) }
        _savedHosts.value = sorted
    }

    fun upsertSavedHost(host: SavedHost): SavedHost {
        val cleanDeviceId = SavedHost.normalizeDeviceId(host.deviceId)
        val cleanSignalingUrl = host.signalingUrl.trim()
        val fallbackName = if (host.mode == HostConnectionMode.INTERNET) {
            SavedHost.formatDeviceId(cleanDeviceId)
        } else {
            host.address.trim()
        }
        val normalized = host.copy(
            name = host.name.trim().ifBlank { fallbackName },
            address = host.address.trim(),
            port = host.port.takeIf { it in 1..65535 } ?: Constants.SERVER_PORT,
            pin = host.pin.filter(Char::isDigit).take(Constants.PIN_LENGTH),
            deviceId = cleanDeviceId,
            signalingUrl = cleanSignalingUrl,
        )
        val current = _savedHosts.value.toMutableList()
        val idx = current.indexOfFirst { it.id == normalized.id }
            .takeIf { it >= 0 }
            ?: current.indexOfFirst { existing ->
                if (existing.mode != normalized.mode) false
                else if (normalized.mode == HostConnectionMode.INTERNET) {
                    existing.deviceId == normalized.deviceId &&
                        existing.signalingUrl.equals(normalized.signalingUrl, ignoreCase = true)
                } else {
                    existing.address.equals(normalized.address, ignoreCase = true) &&
                        existing.port == normalized.port
                }
            }
        val saved = if (idx >= 0) {
            val existing = current[idx]
            val merged = normalized.copy(
                id = existing.id,
                lastConnectedAt = maxOf(existing.lastConnectedAt, normalized.lastConnectedAt),
            )
            current[idx] = merged
            merged
        } else {
            current.add(normalized)
            normalized
        }
        persistSavedHosts(current)
        return saved
    }

    fun deleteSavedHost(id: String) {
        val updated = _savedHosts.value.filterNot { it.id == id }
        persistSavedHosts(updated)
    }

    /** Dipanggil otomatis saat koneksi ke sebuah Host berhasil (HELLO_ACK). */
    fun markHostConnected(
        hostId: String?,
        address: String,
        port: Int,
        resolvedHostName: String,
        pin: String,
        mode: HostConnectionMode = HostConnectionMode.LAN,
        deviceId: String = "",
        signalingUrl: String = "",
    ): SavedHost {
        val now = System.currentTimeMillis()
        val cleanDeviceId = SavedHost.normalizeDeviceId(deviceId)
        val cleanSignalingUrl = signalingUrl.trim()
        val current = _savedHosts.value.toMutableList()
        val idx = hostId?.let { id -> current.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
            ?: current.indexOfFirst { existing ->
                if (existing.mode != mode) false
                else if (mode == HostConnectionMode.INTERNET) {
                    existing.deviceId == cleanDeviceId &&
                        existing.signalingUrl.equals(cleanSignalingUrl, ignoreCase = true)
                } else {
                    existing.address.equals(address, ignoreCase = true) && existing.port == port
                }
            }
        val fallbackLabel = if (mode == HostConnectionMode.INTERNET) {
            SavedHost.formatDeviceId(cleanDeviceId)
        } else {
            address
        }
        val saved = if (idx >= 0) {
            val existing = current[idx]
            val finalName = if (existing.name.isBlank() || existing.name == existing.address || existing.name == SavedHost.formatDeviceId(existing.deviceId)) {
                resolvedHostName.ifBlank { fallbackLabel }
            } else {
                existing.name
            }
            existing.copy(
                name = finalName,
                address = address,
                port = port,
                pin = pin,
                lastConnectedAt = now,
                mode = mode,
                deviceId = cleanDeviceId,
                signalingUrl = cleanSignalingUrl,
            ).also { current[idx] = it }
        } else {
            SavedHost(
                name = resolvedHostName.ifBlank { fallbackLabel },
                address = address,
                port = port,
                pin = pin,
                lastConnectedAt = now,
                mode = mode,
                deviceId = cleanDeviceId,
                signalingUrl = cleanSignalingUrl,
            ).also { current.add(it) }
        }
        persistSavedHosts(current)
        return saved
    }

    companion object {
        /** Dibaca langsung dari disk: dipakai sebelum AppContainer tersedia. */
        fun readLanguage(context: Context): AppLanguage {
            val tag = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null)
            return AppLanguage.entries.firstOrNull { it.tag == tag } ?: AppLanguage.ENGLISH
        }

        private const val PREFS_NAME = "phone_remote_prefs"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_ROLE = "role"
        private const val KEY_HOST_PIN = "host_pin"
        private const val KEY_HOST_DEVICE_ID = "host_device_id"
        private const val KEY_HOST_SECRET = "host_secret"
        private const val KEY_REMOTE_ENABLED = "remote_access_enabled"
        private const val KEY_SIGNALING_URL = "signaling_url"
        private const val KEY_MIRROR_ALL = "mirror_all"
        private const val KEY_REMOTE_MIRROR_START = "remote_mirror_start"
        private const val KEY_MIRRORED_PACKAGES = "mirrored_packages"
        private const val KEY_HOST_ENABLED = "host_enabled"
        private const val KEY_KEEP_ACCESSIBILITY = "keep_accessibility"
        private const val KEY_CLIENT_PIN = "client_pin"
        private const val KEY_MANUAL_HOST = "manual_host"
        private const val KEY_MANUAL_PORT = "manual_port"
        private const val KEY_SAVED_HOSTS = "saved_hosts"
    }
}
