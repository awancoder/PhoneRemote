# Phone Remote

Satu aplikasi, dua peran, lewat Wi-Fi lokal, atau internet lewat server signaling milikmu sendiri ([server/](server/)):

- **Host (HP A)** – dikontrol, sumber notifikasi, dan sumber layar mirror (`MediaProjection` + H.264 hardware encoder). Menjalankan Ktor WebSocket server (port 8080) sebagai foreground service.
- **Client (HP B)** – pengendali & penampil layar mirror (`MediaCodec` H.264 decoder). Menerima notifikasi Host di system tray; saat notifikasi diketuk, langsung membuka Phone Remote ke layar mirror penuh sekaligus membuka aplikasi/chat pengirim notifikasi di HP Host.

Kotlin · Jetpack Compose · Coroutines · Ktor (CIO server + WebSocket client) · NsdManager. minSdk 25, targetSdk 37.

## Struktur

```
app/src/main/java/com/awandigitals/phoneremote/
├── PhoneRemoteApp.kt          Application + AppContainer (singleton bersama)
├── MainActivity.kt            pemilih layar berdasarkan peran
├── core/
│   ├── Constants.kt, AppPreferences.kt
│   ├── protocol/              RemoteMessage (type,payload,timestamp) + payload
│   ├── network/NetworkUtils   IP lokal
│   ├── power/PowerLocks       PARTIAL_WAKE_LOCK + WifiLock
│   ├── permission/            PermissionChecker + SettingsIntents
│   └── notification/          NotificationChannels
├── discovery/                 NsdAdvertiser (Host), NsdDiscovery (Client)
├── host/
│   ├── HostForegroundService  Ktor server + NSD + locks
│   ├── HostRepository         server, sesi, PIN, broadcast, dispatch perintah
│   ├── RemoteNotificationListener   tangkap notifikasi + simpan PendingIntent
│   ├── RemoteAccessibilityService   wake/unlock, buka notif/app, gesture, Back/Home
│   ├── NotificationStore      ConcurrentHashMap<notifId, PendingIntent>
│   ├── InstalledAppsProvider, HostViewModel
├── client/
│   ├── ClientRepository       WebSocket client + auto-reconnect
│   ├── ClientForegroundService, MirroredNotificationPresenter,
│   │   NotificationTapReceiver, ClientViewModel
└── ui/                        RoleSelection, host/ (checklist izin), client/ (koneksi, dashboard, touchpad)
```

## Cara pakai

1. Pasang APK di kedua HP, pilih peran masing-masing.
2. **Host**: lengkapi kartu izin (Akses Notifikasi, Aksesibilitas, Baterai, Posting Notifikasi; + Jaringan Lokal di Android 17), lalu **Mulai Server Host**. Catat **PIN** 6 digit.
3. **Client**: masukkan PIN, pilih Host yang terdeteksi (atau isi IP:port manual), **Connect**.

Aksesibilitas pada APK hasil sideload di Android 13+: Info Aplikasi → ⋮ → *Izinkan setelan terbatas*, baru opsinya bisa diaktifkan.

## Dua versi

| Branch | Untuk | Perbedaan |
|---|---|---|
| `main` | Open source / sideload | Fitur lengkap: mirror bisa dinyalakan dari Client (dialog disetujui lewat Aksesibilitas), pemulihan Aksesibilitas setelah force stop. |
| `google-play` | Google Play | Fitur dan izin yang tidak sesuai kebijakan Play dihapus. |

Opsional di `main`, agar Aksesibilitas menyala kembali setelah force stop:
`adb shell pm grant com.awandigitals.phoneremote android.permission.WRITE_SECURE_SETTINGS`

Koneksi Wi-Fi lokal **tidak dienkripsi**. Pakai hanya di jaringan yang kamu percaya, pada HP milikmu atau yang diizinkan.

## Protokol (JSON via WebSocket `ws://<ip>:8080/ws`)

`{"type": "...", "payload": {...}, "timestamp": 1700000000000}`

| Arah | type |
|---|---|
| Client → Host | `HELLO{deviceName,pin}`, `REQUEST_APP_LIST`, `SCREEN_START`, `SCREEN_STOP`, `SCREEN_REQUEST_KEYFRAME`, `ACTION_WAKE_AND_UNLOCK`, `ACTION_OPEN_NOTIF{notifId,packageName}`, `ACTION_LAUNCH_APP{packageName}`, `ACTION_GESTURE{kind,x,y,x2,y2,durationMs}`, `ACTION_GLOBAL{name}` |
| Host → Client | `HELLO_ACK`, `ERROR{code,message}`, `SCREEN_STATUS{available,streaming,width,height}`, `APP_LIST`, `NOTIFICATION_POSTED`, `NOTIFICATION_REMOVED`, `ACTION_RESULT{action,success,message}`, plus `Frame.Binary` (paket H.264 `VideoPacket`) |

Koordinat gesture dinormalisasi 0..1. Pesan pertama **wajib** `HELLO` dengan PIN benar; 5 PIN salah dari satu IP memblokir IP itu 1 menit.

## Build

Android Studio, atau `gradlew assembleDebug`. Template mengunci Gradle ke JDK 25; jika `JAVA_HOME`/JDK yang terdeteksi tidak punya `jlink`, jalankan dengan
`-Dorg.gradle.java.home="<path JBR Android Studio>"` (lalu `gradlew --stop` bila daemon lama dipakai ulang).
