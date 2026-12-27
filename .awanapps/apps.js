// Metadata Phone Remote untuk katalog Awan Apps
export default [
  {
    "slug": "phone-remote",
    "name": {
      "id": "Phone Remote",
      "en": "Phone Remote"
    },
    "category": [
      "Tools",
      "Utilities"
    ],
    "pricing": "free",
    "label": [
      "Mobile"
    ],
    "description": {
      "id": "**Phone Remote** mengontrol HP Android milikmu dari HP lain.\n\n- Mirror layar dan kontrol dengan sentuhan.\n- Buka aplikasi dan notifikasi di HP Host.\n- Teruskan notifikasi aplikasi pilihan.\n- Pairing dengan PIN, lewat Wi-Fi lokal, atau internet dengan server sendiri.\n\n### Teknologi & Arsitektur\n\n- **Aplikasi Android**: Dibangun dengan **Kotlin**, **Jetpack Compose** (Material 3), dan **Kotlin Coroutines** (Android 7.1 / API 25+).\n- **Screen Mirroring & Kontrol**: Memakai `MediaProjection` dan hardware encoding/decoding `MediaCodec` (H.264 dengan bitrate adaptif), `AccessibilityService` untuk sentuhan dan navigasi, serta `NotificationListenerService` untuk meneruskan notifikasi.\n- **Jaringan Lokal (Wi-Fi)**: Server embedded **Ktor (CIO)** dan **WebSocket** untuk protokol perintah JSON, penemuan perangkat otomatis via mDNS (`NsdManager`), serta streaming video H.264 melalui soket TCP terpisah.\n- **Mode Internet (Opsional)**: Koneksi **WebRTC** terenkripsi (STUN/TURN) dengan server signaling self-hosted berbasis **Rust** (**Tokio** & **Axum**) dan `coturn`.\n\nHP Host memerlukan Layanan Aksesibilitas, akses notifikasi, dan izin rekam layar.",
      "en": "**Phone Remote** controls your Android phone from another phone.\n\n- Mirror the screen and control it by touch.\n- Open apps and notifications on the Host.\n- Forward notifications from the apps you choose.\n- PIN pairing over local Wi-Fi, or over the internet with your own server.\n\n### Technology & Architecture\n\n- **Android App**: Built with **Kotlin**, **Jetpack Compose** (Material 3), and **Kotlin Coroutines** (Android 7.1 / API 25+).\n- **Screen Mirroring & Control**: Uses `MediaProjection` and hardware `MediaCodec` H.264 encoding/decoding with adaptive bitrate, `AccessibilityService` for touch and navigation input, and `NotificationListenerService` for notification forwarding.\n- **Local Wi-Fi Networking**: Embedded **Ktor (CIO)** server and **WebSocket** for JSON control messages, automatic local discovery via mDNS (`NsdManager`), and H.264 video streaming over a dedicated TCP socket.\n- **Internet Mode (Optional)**: Encrypted **WebRTC** (STUN/TURN) powered by a self-hosted signaling server written in **Rust** (**Tokio** & **Axum**) alongside `coturn`.\n\nThe Host needs the Accessibility Service, notification access, and screen capture permission."
    },
    "shortDescription": {
      "id": "Kontrol HP Android dari HP lain: mirror layar, sentuhan, dan notifikasi.",
      "en": "Control your Android phone from another one: screen, touch and notifications."
    },
    "icon": "/assets/logo/phone-remote.png",
    "image": null,
    "website": null,
    "googlePlay": null,
    "appStore": null,
    "download": null,
    "mozillaAddOn": null,
    "chromeWebStore": null,
    "facebookGroup": null,
    "telegramChannel": null,
    "telegramGroup": null,
    "releaseDate": "2026-12-26",
    "privacyPolicyUrl": "local",
    "privacyPolicy": {
      "lastUpdated": {
        "id": "26 Desember 2026",
        "en": "December 26, 2026"
      },
      "content": {
        "id": "## 1. Gambaran Umum\n\nPhone Remote dari Awan Digitals dipakai untuk mengontrol satu HP Android (Host) dari HP lain (Client) yang dipasangkan dengan PIN 6 digit. Tidak ada akun, iklan, atau analitik. Awan Digitals tidak menerima layar, notifikasi, atau daftar aplikasimu.\n\n## 2. Data yang dibagikan Host ke Client\n\nHanya selama server Host menyala, Client yang tahu PIN dapat menerima:\n\n- Gambar layar, bila mirror layar aktif. Ini mencakup apa pun yang terlihat di layar.\n- Judul dan isi notifikasi dari aplikasi yang kamu pilih untuk diteruskan.\n- Nama aplikasi terpasang yang punya ikon launcher.\n- Nama model perangkat.\n\n## 3. Layanan Aksesibilitas\n\nHost memakai AccessibilityService API Android hanya untuk menjalankan perintah Client yang sudah dipasangkan: menyalakan layar, swipe membuka HP tanpa kunci aman, membuka aplikasi dan notifikasi, mengirim tap dan swipe, serta menekan Back, Home, atau Recents. Layanan ini tidak membaca isi layar. Layanan bisa dimatikan kapan saja di pengaturan Android.\n\n## 4. Cara data dikirim\n\nDi Wi-Fi lokal kedua HP terhubung langsung. Koneksi lokal ini TIDAK dienkripsi, jadi pakai hanya di jaringan yang kamu percaya. Mode Internet bersifat opsional dan mati secara bawaan: memakai server signaling yang alamatnya kamu isi sendiri, server STUN Google (stun.l.google.com) untuk mencari jalur jaringan, dan relay TURN dari server signaling bila perlu. Data WebRTC antar HP dienkripsi. Server tersebut dapat melihat data koneksi seperti alamat IP.\n\n## 5. Data yang disimpan di perangkat\n\nPengaturan, peran, PIN pairing, Host tersimpan (alamat, nama, PIN), dan aplikasi pilihan disimpan di penyimpanan privat aplikasi. Backup Android dimatikan. Menghapus data atau aplikasi akan menghapusnya.\n\n## 6. Izin\n\n\n\n- Jaringan dan jaringan lokal: menemukan dan menghubungkan kedua HP.\n- Akses notifikasi (Host): meneruskan notifikasi.\n- Rekam layar (Host): mirror layar, dengan indikator sistem selama aktif.\n- Tampilkan notifikasi, foreground service, wake lock: menjaga koneksi dan menampilkan statusnya.\n\n## 7. Anak-anak\n\nAplikasi ditujukan untuk orang dewasa, bukan untuk anak. Pakai hanya pada HP milikmu atau yang kamu punya izin jelas untuk mengontrolnya.\n\n## 8. Perubahan\n\nPerubahan kebijakan diumumkan di halaman ini dengan tanggal baru.\n\n## 9. Hubungi Kami\n\nPertanyaan tentang kebijakan ini: support@awandigitals.com",
        "en": "## 1. Overview\n\nPhone Remote by Awan Digitals lets you control one Android phone (Host) from another (Client) that you pair with a 6-digit PIN. There are no accounts, no ads, and no analytics. Awan Digitals does not receive your screen, notifications, or app list.\n\n## 2. Data the Host shares with a paired Client\n\nOnly while the Host server is running, a Client that knows the PIN can receive:\n\n- The screen image, when screen mirroring is on. This can include anything visible on screen.\n- Title and text of notifications from the apps you choose to forward.\n- Names of installed apps that have a launcher icon.\n- Device model name.\n\n## 3. Accessibility Service\n\nThe Host uses Android's AccessibilityService API only to carry out commands from the paired Client: wake the screen, swipe to unlock a phone without a secure lock, open apps and notifications, send taps and swipes, and press Back, Home or Recents. The service does not read screen content. You can turn the service off at any time in Android settings.\n\n## 4. How data travels\n\nOn local Wi-Fi the two phones connect directly. This local connection is NOT encrypted, so use it only on networks you trust. Internet mode is optional and off by default: it uses a signaling server whose address you enter yourself, a Google STUN server (stun.l.google.com) to find a network path, and the TURN relay provided by your signaling server if needed. WebRTC data between the phones is encrypted. Those servers can see connection data such as IP addresses.\n\n## 5. Data stored on your device\n\nSettings, the chosen role, the pairing PIN, saved Hosts (address, name, PIN) and selected apps are stored in the app's private storage. Android backup is disabled. Clearing the app data or uninstalling removes them.\n\n## 6. Permissions\n\n\n\n- Network and local network: find and connect the two phones.\n- Notification access (Host): forward notifications.\n- Screen capture (Host): screen mirroring, with a system indicator while active.\n- Show notifications, foreground service, wake lock: keep the connection alive and show its status.\n\n## 7. Children\n\nThe app is intended for adults and is not directed at children. Use it only on phones you own or have clear permission to control.\n\n## 8. Changes\n\nChanges to this policy are published on this page with a new date.\n\n## 9. Contact\n\nQuestions about this policy: support@awandigitals.com"
      }
    },
    "howToUseUrl": null
  }
];
