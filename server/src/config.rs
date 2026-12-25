use std::env;

/// Konfigurasi server signaling & TURN yang dibaca dari environment variable.
#[derive(Debug, Clone)]
pub struct Config {
    /// Alamat bind HTTP/WebSocket, mis. `0.0.0.0:8081`.
    pub bind_addr: String,
    /// Daftar URL STUN publik/sendiri, dipisahkan koma.
    pub stun_urls: Vec<String>,
    /// Daftar URL TURN (coturn), mis. `turn:remote.domain.com:3478?transport=udp,turns:remote.domain.com:5349?transport=tcp`.
    pub turn_urls: Vec<String>,
    /// Shared secret yang sama dengan `static-auth-secret` di `coturn/turnserver.conf`.
    /// Jika kosong, hanya STUN yang dikirim ke perangkat.
    pub turn_secret: Option<String>,
    /// Masa berlaku kredensial TURN sementara (detik), default 12 jam.
    pub turn_ttl_secs: u64,
    /// Batas percobaan PIN salah per IP sebelum diblokir sementara.
    pub max_failed_attempts: u32,
    /// Durasi blokir IP (detik).
    pub lockout_secs: u64,
}

impl Config {
    pub fn from_env() -> Self {
        let bind_addr = env::var("BIND_ADDR").unwrap_or_else(|_| "0.0.0.0:8081".to_string());
        let stun_urls = parse_csv(
            env::var("STUN_URLS")
                .unwrap_or_else(|_| "stun:stun.l.google.com:19302,stun:stun1.l.google.com:19302".to_string()),
        );
        let turn_urls = parse_csv(env::var("TURN_URLS").unwrap_or_default());
        let turn_secret = env::var("TURN_SECRET")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        let turn_ttl_secs = env::var("TURN_TTL_SECS")
            .ok()
            .and_then(|v| v.parse().ok())
            .unwrap_or(43_200);
        let max_failed_attempts = env::var("MAX_FAILED_ATTEMPTS")
            .ok()
            .and_then(|v| v.parse().ok())
            .unwrap_or(5);
        let lockout_secs = env::var("LOCKOUT_SECS")
            .ok()
            .and_then(|v| v.parse().ok())
            .unwrap_or(60);

        Self {
            bind_addr,
            stun_urls,
            turn_urls,
            turn_secret,
            turn_ttl_secs,
            max_failed_attempts,
            lockout_secs,
        }
    }
}

fn parse_csv(raw: String) -> Vec<String> {
    raw.split(',')
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect()
}
