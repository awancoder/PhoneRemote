<div align="center">

<img src="branding/logo-transparent-1024.png" alt="Phone Remote app icon" width="140">

# Phone Remote

**Control one Android phone from another: screen mirroring, touch input, and notifications.**

![Platform](https://img.shields.io/badge/platform-Android%207.1%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)
![Version](https://img.shields.io/badge/version-1.0-blue)

[Features](#features) · [Getting started](#getting-started) · [Build](#build-from-source) · [Architecture](#architecture) · [Security](#security-and-privacy) · [Status](#project-status)

</div>

---

## Overview

Phone Remote is a single app with two roles:

- **Host** is the phone being controlled. It shares its screen and notifications.
- **Client** is the controlling phone. It shows the Host screen and sends commands.

The two phones connect directly over local Wi-Fi. There is no account, no ads, and no analytics. An optional Internet mode uses WebRTC with a signaling server that you host yourself.

> [!IMPORTANT]
> Use Phone Remote only on phones you own or have explicit permission to control.

## Features

- **Screen mirroring** with hardware H.264 encoding and adaptive bitrate
- **Touch control**: tap, long press, live drag and swipe, Back, Home, and Recents
- **Wake and unlock** by swipe, for Hosts without a secure lock screen
- **Notification forwarding** from the apps you choose; tapping one on the Client opens it on the Host
- **App launcher** to open any Host app from the Client
- **Automatic discovery** on the local network, or manual IP and PIN entry
- **Saved Hosts** for quick reconnection
- **Remote mirror start**: the Client can turn on mirroring, if the Host owner opts in
- **Internet mode** over WebRTC (STUN/TURN) with a self-hosted [Rust signaling server](server/)
- **English and Indonesian** interface, with light, dark, and system themes

## Editions

Phone Remote comes in two editions, because Google Play policy restricts some features and permissions.

| | Open source ([`main`](../../tree/main)) | Google Play ([`google-play`](../../tree/google-play)) |
|---|---|---|
| Screen mirroring, touch control, notifications | Yes | Yes |
| Start mirroring from the Client | Yes, if the Host owner opts in | No, start it on the Host |
| Restore accessibility after a force stop | Yes, with an ADB grant | No |
| Battery optimization | Opens the permission prompt | Opens the system settings list |
| Accessibility service reads screen content | Only to approve the screen capture dialog | No |
| Consent dialogs for accessibility and notification access | No | Yes |
| Privacy policy link in the app | No | Yes |

The [privacy policy](https://apps.awandigitals.com/phone-remote/privacy-policy) covers the Google Play edition.

## Getting started

### Requirements

- Two Android phones running Android 7.1 (API 25) or later
- Both on the same Wi-Fi network (or a signaling server for Internet mode)

### Setup

1. Install the app on both phones and pick a role on each.
2. On the **Host**, grant the permissions listed in the setup card:

   | Permission | Used for |
   |---|---|
   | Accessibility service | Wake, unlock, open apps, taps and swipes |
   | Notification access | Forwarding notifications |
   | Ignore battery optimization | Keeping the connection alive with the screen off |
   | Show notifications | Connection status |
   | Local network (Android 17+) | Discovering and reaching the other phone |

3. Tap **Start server** and note the 6-digit PIN.
4. On the **Client**, select the discovered Host (or add its IP and port manually) and enter the PIN.

> [!TIP]
> On Android 13+, sideloaded apps may show the accessibility option greyed out. Open **App info → ⋮ → Allow restricted settings**, then enable it.

### Optional: restore accessibility after a force stop

Android disables the accessibility service when an app is force stopped. To let the `main` edition turn it back on, grant this once over ADB:

```bash
adb shell pm grant com.awandigitals.phoneremote android.permission.WRITE_SECURE_SETTINGS
```

This is a powerful permission. Skip it if you do not need the behavior.

## Internet mode

Internet mode is off by default. Deploy the signaling server and coturn from [`server/`](server/) (see its [README](server/README.md), currently in Indonesian), then enter the `wss://your-domain/signal` URL in the app.

## Build from source

### Prerequisites

- A recent Android Studio
- Android SDK Platform 37.1
- Gradle runs on JDK 25, as set in [`gradle/gradle-daemon-jvm.properties`](gradle/gradle-daemon-jvm.properties)

### Commands

```bash
git clone <repository-url>
cd PhoneRemote

./gradlew assembleDebug        # debug APK
./gradlew testDebugUnitTest    # unit tests
./gradlew assembleRelease      # minified release APK (unsigned)
```

If Gradle reports a missing `jlink`, point it to the JDK bundled with Android Studio:

```bash
./gradlew assembleDebug -Dorg.gradle.java.home="<path to Android Studio>/jbr"
```

## Architecture

**Tech stack:** Kotlin, Jetpack Compose, Coroutines, Ktor (CIO server and WebSocket client), `MediaProjection` and `MediaCodec`, `NsdManager`, WebRTC. The signaling server uses Rust (Tokio and Axum).

```
app/src/main/java/com/awandigitals/phoneremote/
├── core/        preferences, protocol, networking, WebRTC, permissions, power locks
├── discovery/   mDNS advertising (Host) and discovery (Client)
├── host/        foreground service, server, screen capture, accessibility, notifications
├── client/      connection, video decoder, notification presenter
└── ui/          role selection, Host, Client, and settings screens (Compose)
server/          Rust signaling server and coturn configuration
```

### Local protocol

Messages are JSON over `ws://<host-ip>:8080/ws`:

```json
{ "type": "...", "payload": {}, "timestamp": 1700000000000 }
```

| Direction | Message types |
|---|---|
| Client → Host | `HELLO`, `REQUEST_APP_LIST`, `SCREEN_START`, `SCREEN_STOP`, `SCREEN_REQUEST_KEYFRAME`, `ACTION_START_MIRROR`, `ACTION_WAKE_AND_UNLOCK`, `ACTION_OPEN_NOTIF`, `ACTION_LAUNCH_APP`, `ACTION_GESTURE`, `ACTION_TOUCH`, `ACTION_GLOBAL` |
| Host → Client | `HELLO_ACK`, `ERROR`, `SCREEN_STATUS`, `APP_LIST`, `NOTIFICATION_POSTED`, `NOTIFICATION_REMOVED`, `ACTION_RESULT` |

The first message must be `HELLO` with the correct PIN. Coordinates are normalized to `0..1`. Video is sent as H.264 packets over a separate TCP socket, with binary WebSocket frames as the fallback.

## Security and privacy

- Pairing requires a 6-digit PIN. Five wrong attempts from one address block it for one minute.
- **Local Wi-Fi traffic is not encrypted.** The PIN, screen video, and notification text can be read by others on the same network. Use trusted networks only.
- Internet mode encrypts data between the phones with WebRTC (DTLS). The signaling and TURN servers can still see connection metadata such as IP addresses, and the app uses Google's public STUN server.
- Settings and saved Hosts, including their PINs, stay in the app's private storage. Android backup is disabled.

## Project status

Version **1.0**, not yet published to any app store.

| Area | State |
|---|---|
| Local Wi-Fi control, mirroring, notifications | Working |
| Release build (R8) | Smoke-tested on an Android 14 emulator |
| Internet mode (WebRTC) | Implemented, **not yet verified in a release build** |
| Android 7.x, 15, 16, and 17 release builds | Not yet tested |
| Automated tests | Protocol unit tests only |

### Known limitations

- A Host protected by a PIN, pattern, or biometrics cannot be unlocked remotely.
- Automatic approval of the screen capture dialog depends on the system UI and fails on some devices. Approve it on the Host instead.
- On Android 7.x, a drag is sent as one swipe after the finger lifts.
- Some manufacturers require enabling autostart so background services keep running.

## Contributing

Issues and pull requests are welcome.

1. Fork the repository and create a branch from `main`.
2. Keep changes focused, and run `./gradlew testDebugUnitTest assembleRelease` before opening a pull request.
3. Describe what you changed and which devices you tested on.

Open shared fixes against `main`; they are merged into `google-play` afterwards. Parts of the code comments and the server documentation are still in Indonesian, and translations are welcome.

## License

No license file has been added yet. Until one is, all rights are reserved by the author.

## Credits

Developed by [Awan Digitals](https://company.awandigitals.com).
