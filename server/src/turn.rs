use std::time::{SystemTime, UNIX_EPOCH};

use base64::{Engine as _, engine::general_purpose::STANDARD as BASE64};
use hmac::{Hmac, Mac};
use sha1::Sha1;

use crate::{config::Config, protocol::IceServerDto};

type HmacSha1 = Hmac<Sha1>;

/// Membangun daftar ICE server (STUN + kredensial TURN sementara kompatibel dengan coturn `use-auth-secret`).
pub fn build_ice_servers(config: &Config, subject: &str) -> Vec<IceServerDto> {
    let now_secs = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    build_ice_servers_at(config, subject, now_secs)
}

pub fn build_ice_servers_at(config: &Config, subject: &str, now_secs: u64) -> Vec<IceServerDto> {
    let mut list = Vec::new();
    if !config.stun_urls.is_empty() {
        list.push(IceServerDto {
            urls: config.stun_urls.clone(),
            username: None,
            credential: None,
        });
    }

    if let (Some(secret), false) = (config.turn_secret.as_deref(), config.turn_urls.is_empty()) {
        let expiry = now_secs.saturating_add(config.turn_ttl_secs);
        let safe_subject: String = subject
            .chars()
            .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
            .take(36)
            .collect();
        let username = if safe_subject.is_empty() {
            expiry.to_string()
        } else {
            format!("{expiry}:{safe_subject}")
        };
        let credential = compute_turn_hmac(secret, &username);
        list.push(IceServerDto {
            urls: config.turn_urls.clone(),
            username: Some(username),
            credential: Some(credential),
        });
    }

    list
}

/// Menghitung credential coturn `use-auth-secret`: `base64(HMAC-SHA1(secret, username))`.
pub fn compute_turn_hmac(secret: &str, username: &str) -> String {
    let mut mac =
        HmacSha1::new_from_slice(secret.as_bytes()).expect("HMAC menerima panjang kunci apa pun");
    mac.update(username.as_bytes());
    BASE64.encode(mac.finalize().into_bytes())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn generates_rfc_compatible_coturn_credentials() {
        let cfg = Config {
            bind_addr: "127.0.0.1:8081".into(),
            stun_urls: vec!["stun:stun.example.com:3478".into()],
            turn_urls: vec!["turn:turn.example.com:3478?transport=udp".into()],
            turn_secret: Some("super-secret-key".into()),
            turn_ttl_secs: 3600,
            max_failed_attempts: 5,
            lockout_secs: 60,
        };

        let servers = build_ice_servers_at(&cfg, "sess-123", 1_700_000_000);
        assert_eq!(servers.len(), 2);
        assert_eq!(servers[0].username, None);
        assert_eq!(servers[1].username.as_deref(), Some("1700003600:sess-123"));
        let cred = servers[1].credential.as_deref().unwrap();
        assert!(!cred.is_empty());
        assert_eq!(cred, compute_turn_hmac("super-secret-key", "1700003600:sess-123"));
    }

    #[test]
    fn skips_turn_when_secret_missing() {
        let cfg = Config {
            bind_addr: "127.0.0.1:8081".into(),
            stun_urls: vec!["stun:stun.example.com:3478".into()],
            turn_urls: vec!["turn:turn.example.com:3478".into()],
            turn_secret: None,
            turn_ttl_secs: 3600,
            max_failed_attempts: 5,
            lockout_secs: 60,
        };

        let servers = build_ice_servers_at(&cfg, "host-1", 1_700_000_000);
        assert_eq!(servers.len(), 1);
    }
}
