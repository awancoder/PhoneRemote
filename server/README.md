# Phone Remote Signaling & TURN Backend (Rust)

Backend ringan berbasis **Rust (`tokio` + `axum`)** dan **coturn** untuk mode **Remote via Internet (Hybrid WebRTC)** di aplikasi Phone Remote.

## Arsitektur
- **Signaling (`/signal`, WebSocket)**:
  - Host mendaftar dengan `Device ID` + `SHA-256(deviceId:pin)` + `hostSecret`.
  - Client menyambung ke `Device ID` target dengan PIN (dilindungi *constant-time compare* dan *rate-limit* 5 percobaan/menit per IP).
  - Server menghasilkan kredensial **TURN ephemeral (HMAC-SHA1)** kompatibel dengan `coturn` (`use-auth-secret`) dan meneruskan pesan `SIGNAL_OFFER`, `SIGNAL_ANSWER`, serta `SIGNAL_ICE`.
- **Media & Kontrol (WebRTC E2EE DTLS-SRTP)**:
  - Seluruh video H.264 dan DataChannel (notifikasi, sentuhan, daftar aplikasi) berjalan **End-to-End Encrypted** langsung P2P (STUN) atau otomatis lewat `coturn` (TURN) bila salah satu HP berada di belakang CGNAT 4G/5G.
- **Health Check**: `GET /health` mengembalikan jumlah Host online, sesi aktif, dan status TURN.

## Menjalankan Lokal (Pengembangan)
```bash
cd server
cargo run
# Server berjalan di ws://0.0.0.0:8081/signal dan http://0.0.0.0:8081/health
```

## Deploy di VPS (Docker Compose + Caddy TLS)
1. Salin `.env.example` menjadi `.env`, isi `PUBLIC_IP`, `TURN_REALM`, `TURN_SECRET`, dan `TURN_URLS`.
2. Buka port firewall VPS:
   - `443/tcp` (HTTPS/WSS via Caddy)
   - `3478/udp` & `3478/tcp` (STUN/TURN)
   - `49152-49252/udp` (UDP relay WebRTC)
3. Jalankan:
   ```bash
   docker compose up -d --build
   ```
4. Contoh blok **Caddyfile** (otomatis HTTPS/WSS):
   ```caddy
   remote.domainmu.com {
       reverse_proxy 127.0.0.1:8081
   }
   ```
5. Di aplikasi Phone Remote (Host & Client), masukkan URL server:
   `wss://remote.domainmu.com/signal`
