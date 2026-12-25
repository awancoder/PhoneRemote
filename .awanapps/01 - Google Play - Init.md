# Google Play - Phone Remote Publishing Guide
> Dibuat 26 Desember 2026 dari kode dan manifest hasil build release. Bagian bertanda **[CEK]** harus kamu pastikan sendiri.
> Dokumen ini berlaku untuk branch `google-play`.

## 0. Sisa pekerjaan sebelum submit
Sudah dikerjakan di branch ini: persetujuan otomatis rekam layar, `WRITE_SECURE_SETTINGS`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, dan pembacaan isi layar dihapus; dialog persetujuan Aksesibilitas dan Akses notifikasi serta tautan Privacy Policy ditambahkan.

Masih harus kamu kerjakan:
1. Publikasikan halaman privacy policy (tautan di aplikasi mengarah ke sana).
2. Tanda tangani AAB, siapkan screenshot, feature graphic 1024x500, dan video deklarasi.
3. Uji di dua HP fisik, termasuk mode Internet (WebRTC).

## 1. Create App
- App name: **Phone Remote: Phone Control** (27/30)
- Package: **com.awandigitals.phoneremote**
- Default language: en-US, tambah Indonesian. App, Free.

## 2. Privacy Policy URL
`https://apps.awandigitals.com/phone-remote/privacy-policy` **[CEK]** publikasikan dulu (`privacy.js`).

## 3. App Access
Tidak ada login. Butuh **dua perangkat**, jadi beri instruksi reviewer:
"Install on two phones on the same Wi-Fi. Phone A: choose Host, grant permissions, tap Start server, note the PIN and IP. Phone B: choose Client, Add manually, enter IP, port 8080 and the PIN."

## 4. Ads
No. Tidak ada SDK iklan.

## 5. Content Rating
Kategori Utility. Semua konten sensitif: No. **[CEK]** pertanyaan interaksi pengguna: hanya antar perangkat milik sendiri.

## 6. Target Audience
18 and over.

## 7. News App
No.

## 8. Data Safety **[CEK]**
Developer tidak menerima data. Data dikirim antar perangkat atas perintah pengguna. Koneksi LAN **tidak terenkripsi**, jadi jangan jawab "Encrypted in transit: Yes". Pilihan konservatif: deklarasikan Collected (tidak Shared), tujuan App functionality: Messages/Other in-app messages (isi notifikasi), Photos or videos (layar), App activity > Installed apps, Device or other IDs (IP lewat STUN). Akun: tidak ada.

## 9. Government App
No.

## 10. Financial Features
None.

## 11. Advertising ID
No. Manifest release tidak memuat `AD_ID`.

## 12. Sensitive Permissions
| Permission / API | Alasan | Tindakan Play Console |
|---|---|---|
| AccessibilityService | Tap, swipe, buka app atas perintah Client; tidak membaca isi layar (bukan alat aksesibilitas) | Formulir deklarasi + video |
| Notification Listener | Meneruskan notifikasi pilihan | Dialog persetujuan sudah ada di app |
| FOREGROUND_SERVICE_CONNECTED_DEVICE | Server dan koneksi antar HP | Deklarasi FGS + video |
| FOREGROUND_SERVICE_MEDIA_PROJECTION | Mirror layar | Deklarasi FGS + video |
| ACCESS_LOCAL_NETWORK | Android 17: koneksi LAN | - |
| INTERNET, *_NETWORK_STATE, *_WIFI_STATE, WAKE_LOCK, POST_NOTIFICATIONS | Koneksi dan status | - |

## 13. Health Features
None.

## 14-15. Category & Tags
Tools. Tags: remote control, screen mirroring, notifications, utilities.

## 16. Descriptions
Short (en): `Control your own Android phone from another one: screen, touch, notifications.`
Short (id): `Kontrol HP Android sendiri dari HP lain: layar, sentuhan, notifikasi.`
Full (en):
```
Phone Remote lets you control your own Android phone from another one.
- Mirror the screen and control it by touch
- Open apps and notifications
- Forward notifications from the apps you choose
- PIN pairing over local Wi-Fi, or over the internet with your own server

ACCESSIBILITY API
The Host phone uses the AccessibilityService API to perform taps, swipes, unlock swipes, Back/Home/Recents and to open apps when your paired Client asks. It is not used to collect data.

Use it only on phones you own or have permission to control. The local Wi-Fi connection is not encrypted; use trusted networks.
```
Full (id):
```
Phone Remote mengontrol HP Android milikmu dari HP lain.
- Mirror layar dan kontrol dengan sentuhan
- Buka aplikasi dan notifikasi
- Teruskan notifikasi aplikasi pilihan
- Pairing PIN lewat Wi-Fi lokal, atau internet dengan server sendiri

ACCESSIBILITY API
HP Host memakai AccessibilityService API untuk tap, swipe, buka kunci geser, Back/Home/Recents, dan membuka aplikasi saat Client yang dipasangkan memintanya. Tidak dipakai untuk mengumpulkan data.

Pakai hanya pada HP milikmu atau yang diizinkan. Koneksi Wi-Fi lokal tidak dienkripsi; pakai jaringan tepercaya.
```

## 17. Graphics
Icon 512: `branding/play-store-icon-512.png`. Feature graphic dan screenshot: belum ada.

## 18. Build & Release
- `./gradlew bundleRelease`, tanda tangani lewat Generate Signed Bundle. versionCode 1, versionName 1.0, minSdk 25, targetSdk 37.
- R8 aktif, mapping tertanam di AAB. Skor DEX resmi baru terlihat setelah AAB diproses Play.
- Native `.so` (WebRTC, graphics-path) sudah stripped: warning debug symbols Play kemungkinan tetap muncul.
- 16 KB page size: library 64-bit sudah aligned.
- Akun developer pribadi baru wajib closed testing 12 penguji selama 14 hari sebelum production **[CEK]**.
