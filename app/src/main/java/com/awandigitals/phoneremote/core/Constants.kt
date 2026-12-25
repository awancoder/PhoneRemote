package com.awandigitals.phoneremote.core

object Constants {
    /** Tipe layanan mDNS/NSD yang diiklankan Host dan dicari Client. */
    const val NSD_SERVICE_TYPE = "_localremote._tcp."
    const val NSD_SERVICE_TYPE_PREFIX = "_localremote._tcp"

    const val SERVER_PORT = 8080
    const val WS_PATH = "/ws"
    const val PROTOCOL_VERSION = 1

    const val PIN_LENGTH = 6

    /** Waktu maksimum Host menunggu pesan HELLO setelah WebSocket terbuka. */
    const val HELLO_TIMEOUT_MS = 5_000L

    /** Batas percobaan PIN salah per alamat IP sebelum diblokir sementara. */
    const val MAX_FAILED_PIN_ATTEMPTS = 5
    const val LOCKOUT_MS = 60_000L

    const val PKG_WHATSAPP = "com.whatsapp"
    const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
}

enum class DeviceRole { HOST, CLIENT }
