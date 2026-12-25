use std::{
    collections::HashMap,
    net::IpAddr,
    sync::Arc,
    time::{Duration, Instant},
};

use subtle::ConstantTimeEq;
use tokio::sync::{RwLock, mpsc};
use uuid::Uuid;

use crate::{
    config::Config,
    protocol::{ServerToClient, error_code},
    turn::build_ice_servers,
};

pub type PeerTx = mpsc::UnboundedSender<ServerToClient>;

#[derive(Debug, Clone)]
pub struct HostEntry {
    pub conn_id: Uuid,
    pub device_id: String,
    pub device_name: String,
    pub pin_hash: String,
    pub host_secret: String,
    pub tx: PeerTx,
}

#[derive(Debug, Clone)]
pub struct SessionEntry {
    pub session_id: String,
    pub host_conn_id: Uuid,
    pub host_tx: PeerTx,
    pub client_conn_id: Uuid,
    pub client_tx: PeerTx,
}

#[derive(Debug, Clone)]
struct FailureWindow {
    count: u32,
    window_start: Instant,
}

#[derive(Default)]
struct Registry {
    /// `device_id` -> Host yang sedang online
    hosts_by_device: HashMap<String, HostEntry>,
    /// `conn_id` -> `device_id` (untuk pembersihan saat disconnect)
    host_device_by_conn: HashMap<Uuid, String>,
    /// `session_id` -> sesi aktif Host <-> Client
    sessions: HashMap<String, SessionEntry>,
    /// Rate limiter gagal PIN per IP Client
    failed_by_ip: HashMap<IpAddr, FailureWindow>,
}

/// State bersama seluruh koneksi signaling WebSocket.
#[derive(Clone)]
pub struct AppState {
    pub config: Arc<Config>,
    registry: Arc<RwLock<Registry>>,
}

#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HealthSnapshot {
    pub status: &'static str,
    pub online_hosts: usize,
    pub active_sessions: usize,
    pub turn_configured: bool,
}

impl AppState {
    pub fn new(config: Config) -> Self {
        Self {
            config: Arc::new(config),
            registry: Arc::new(RwLock::new(Registry::default())),
        }
    }

    pub async fn health(&self) -> HealthSnapshot {
        let reg = self.registry.read().await;
        HealthSnapshot {
            status: "ok",
            online_hosts: reg.hosts_by_device.len(),
            active_sessions: reg.sessions.len(),
            turn_configured: self.config.turn_secret.is_some() && !self.config.turn_urls.is_empty(),
        }
    }

    pub async fn register_host(
        &self,
        conn_id: Uuid,
        device_id: String,
        device_name: String,
        pin_hash: String,
        host_secret: String,
        tx: PeerTx,
    ) -> Result<ServerToClient, (String, String)> {
        let clean_id = normalize_device_id(&device_id);
        if clean_id.len() < 6 || clean_id.len() > 32 {
            return Err((
                error_code::BAD_REQUEST.into(),
                "deviceId harus 6-32 karakter alfanumerik.".into(),
            ));
        }
        if pin_hash.len() < 16 || host_secret.len() < 16 {
            return Err((
                error_code::BAD_REQUEST.into(),
                "pinHash dan hostSecret tidak valid.".into(),
            ));
        }

        let mut reg = self.registry.write().await;
        if let Some(existing) = reg.hosts_by_device.get(&clean_id) {
            if existing.conn_id != conn_id && !ct_eq(&existing.host_secret, &host_secret) {
                return Err((
                    error_code::DEVICE_ID_TAKEN.into(),
                    "Device ID sedang digunakan perangkat lain.".into(),
                ));
            }
            // Reconnect dari Host yang sama: lepas mapping conn_id lama.
            let old_conn = existing.conn_id;
            reg.host_device_by_conn.remove(&old_conn);
        }

        let entry = HostEntry {
            conn_id,
            device_id: clean_id.clone(),
            device_name: if device_name.trim().is_empty() {
                "Android Host".into()
            } else {
                device_name.trim().chars().take(64).collect()
            },
            pin_hash,
            host_secret,
            tx,
        };
        reg.hosts_by_device.insert(clean_id.clone(), entry);
        reg.host_device_by_conn.insert(conn_id, clean_id.clone());

        let ice_servers = build_ice_servers(&self.config, &clean_id);
        Ok(ServerToClient::HostRegistered {
            device_id: clean_id,
            ice_servers,
        })
    }

    pub async fn update_host_pin(&self, conn_id: Uuid, pin_hash: String) -> bool {
        if pin_hash.len() < 16 {
            return false;
        }
        let mut reg = self.registry.write().await;
        let Some(device_id) = reg.host_device_by_conn.get(&conn_id).cloned() else {
            return false;
        };
        if let Some(host) = reg.hosts_by_device.get_mut(&device_id) {
            host.pin_hash = pin_hash;
            return true;
        }
        false
    }

    pub async fn connect_client(
        &self,
        client_conn_id: Uuid,
        remote_ip: IpAddr,
        target_device_id: String,
        pin_hash: String,
        client_name: String,
        client_tx: PeerTx,
    ) -> Result<ServerToClient, (String, String)> {
        let clean_id = normalize_device_id(&target_device_id);
        let lockout_dur = Duration::from_secs(self.config.lockout_secs);
        let now = Instant::now();

        let mut reg = self.registry.write().await;
        if let Some(win) = reg.failed_by_ip.get(&remote_ip) {
            if now.duration_since(win.window_start) <= lockout_dur
                && win.count >= self.config.max_failed_attempts
            {
                return Err((
                    error_code::LOCKED_OUT.into(),
                    "Terlalu banyak PIN salah. Coba lagi dalam 1 menit.".into(),
                ));
            }
        }

        let Some(host) = reg.hosts_by_device.get(&clean_id).cloned() else {
            return Err((
                error_code::HOST_OFFLINE.into(),
                "HP Host sedang offline atau belum mengaktifkan Mode Internet.".into(),
            ));
        };

        if !ct_eq(&host.pin_hash, &pin_hash) {
            let entry = reg.failed_by_ip.entry(remote_ip).or_insert(FailureWindow {
                count: 0,
                window_start: now,
            });
            if now.duration_since(entry.window_start) > lockout_dur {
                entry.count = 1;
                entry.window_start = now;
            } else {
                entry.count = entry.count.saturating_add(1);
            }
            return Err((error_code::AUTH_FAILED.into(), "PIN salah.".into()));
        }

        reg.failed_by_ip.remove(&remote_ip);

        let session_id = Uuid::new_v4().to_string();
        let ice_servers = build_ice_servers(&self.config, &session_id);

        let session = SessionEntry {
            session_id: session_id.clone(),
            host_conn_id: host.conn_id,
            host_tx: host.tx.clone(),
            client_conn_id,
            client_tx,
        };
        reg.sessions.insert(session_id.clone(), session);

        let safe_client_name = if client_name.trim().is_empty() {
            "Client".into()
        } else {
            client_name.trim().chars().take(64).collect()
        };

        let _ = host.tx.send(ServerToClient::IncomingClient {
            session_id: session_id.clone(),
            client_name: safe_client_name,
            ice_servers: ice_servers.clone(),
        });

        Ok(ServerToClient::SessionReady {
            session_id,
            host_name: host.device_name,
            device_id: host.device_id,
            ice_servers,
        })
    }

    pub async fn relay_offer(
        &self,
        sender_conn_id: Uuid,
        session_id: String,
        sdp: String,
    ) -> Result<(), (String, String)> {
        let reg = self.registry.read().await;
        let Some(sess) = reg.sessions.get(&session_id) else {
            return Err((error_code::SESSION_NOT_FOUND.into(), "Sesi tidak ditemukan.".into()));
        };
        if sess.host_conn_id != sender_conn_id {
            return Err((error_code::BAD_REQUEST.into(), "Hanya Host yang boleh mengirim offer.".into()));
        }
        let _ = sess.client_tx.send(ServerToClient::SignalOffer { session_id, sdp });
        Ok(())
    }

    pub async fn relay_answer(
        &self,
        sender_conn_id: Uuid,
        session_id: String,
        sdp: String,
    ) -> Result<(), (String, String)> {
        let reg = self.registry.read().await;
        let Some(sess) = reg.sessions.get(&session_id) else {
            return Err((error_code::SESSION_NOT_FOUND.into(), "Sesi tidak ditemukan.".into()));
        };
        if sess.client_conn_id != sender_conn_id {
            return Err((error_code::BAD_REQUEST.into(), "Hanya Client yang boleh mengirim answer.".into()));
        }
        let _ = sess.host_tx.send(ServerToClient::SignalAnswer { session_id, sdp });
        Ok(())
    }

    pub async fn relay_ice(
        &self,
        sender_conn_id: Uuid,
        session_id: String,
        candidate: String,
        sdp_mid: Option<String>,
        sdp_m_line_index: i32,
    ) -> Result<(), (String, String)> {
        let reg = self.registry.read().await;
        let Some(sess) = reg.sessions.get(&session_id) else {
            return Err((error_code::SESSION_NOT_FOUND.into(), "Sesi tidak ditemukan.".into()));
        };
        let target_tx = if sess.host_conn_id == sender_conn_id {
            &sess.client_tx
        } else if sess.client_conn_id == sender_conn_id {
            &sess.host_tx
        } else {
            return Err((error_code::BAD_REQUEST.into(), "Bukan peserta sesi ini.".into()));
        };
        let _ = target_tx.send(ServerToClient::SignalIce {
            session_id,
            candidate,
            sdp_mid,
            sdp_m_line_index,
        });
        Ok(())
    }

    pub async fn end_session(&self, sender_conn_id: Uuid, session_id: &str, reason: &str) {
        let mut reg = self.registry.write().await;
        let Some(sess) = reg.sessions.get(session_id) else {
            return;
        };
        if sess.host_conn_id != sender_conn_id && sess.client_conn_id != sender_conn_id {
            return;
        }
        if let Some(removed) = reg.sessions.remove(session_id) {
            let msg = ServerToClient::SessionEnd {
                session_id: removed.session_id,
                reason: reason.into(),
            };
            if removed.host_conn_id == sender_conn_id {
                let _ = removed.client_tx.send(msg);
            } else {
                let _ = removed.host_tx.send(msg);
            }
        }
    }

    pub async fn disconnect(&self, conn_id: Uuid) {
        let mut reg = self.registry.write().await;
        if let Some(device_id) = reg.host_device_by_conn.remove(&conn_id) {
            if reg
                .hosts_by_device
                .get(&device_id)
                .is_some_and(|h| h.conn_id == conn_id)
            {
                reg.hosts_by_device.remove(&device_id);
            }
        }

        let affected: Vec<String> = reg
            .sessions
            .iter()
            .filter(|(_, s)| s.host_conn_id == conn_id || s.client_conn_id == conn_id)
            .map(|(id, _)| id.clone())
            .collect();

        for sid in affected {
            if let Some(sess) = reg.sessions.remove(&sid) {
                let msg = ServerToClient::SessionEnd {
                    session_id: sess.session_id,
                    reason: "Peer terputus".into(),
                };
                if sess.host_conn_id == conn_id {
                    let _ = sess.client_tx.send(msg);
                } else {
                    let _ = sess.host_tx.send(msg);
                }
            }
        }
    }
}

pub fn normalize_device_id(raw: &str) -> String {
    raw.chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .map(|c| c.to_ascii_uppercase())
        .collect()
}

fn ct_eq(a: &str, b: &str) -> bool {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    ab.len() == bb.len() && bool::from(ab.ct_eq(bb))
}

#[cfg(test)]
mod tests {
    use std::net::Ipv4Addr;

    use super::*;

    fn test_state() -> AppState {
        AppState::new(Config {
            bind_addr: "127.0.0.1:0".into(),
            stun_urls: vec!["stun:stun.example.com:3478".into()],
            turn_urls: vec!["turn:turn.example.com:3478".into()],
            turn_secret: Some("test-turn-secret".into()),
            turn_ttl_secs: 600,
            max_failed_attempts: 2,
            lockout_secs: 60,
        })
    }

    #[tokio::test]
    async fn host_register_client_connect_and_signal_relay() {
        let state = test_state();
        let host_conn = Uuid::new_v4();
        let client_conn = Uuid::new_v4();
        let (host_tx, mut host_rx) = mpsc::unbounded_channel();
        let (client_tx, mut client_rx) = mpsc::unbounded_channel();

        let pin_hash = "0123456789abcdef0123456789abcdef".to_string();
        let secret = "host-secret-1234567890abcdef".to_string();

        let reg = state
            .register_host(
                host_conn,
                "849-201-734".into(),
                "Redmi Note 13".into(),
                pin_hash.clone(),
                secret,
                host_tx,
            )
            .await
            .unwrap();
        assert!(matches!(reg, ServerToClient::HostRegistered { device_id, .. } if device_id == "849201734"));

        let ready = state
            .connect_client(
                client_conn,
                IpAddr::V4(Ipv4Addr::LOCALHOST),
                "849 201 734".into(),
                pin_hash,
                "Samsung A07".into(),
                client_tx,
            )
            .await
            .unwrap();

        let session_id = match ready {
            ServerToClient::SessionReady { session_id, ice_servers, .. } => {
                assert_eq!(ice_servers.len(), 2);
                session_id
            }
            _ => panic!("Harusnya SessionReady"),
        };

        let incoming = host_rx.recv().await.unwrap();
        assert!(matches!(incoming, ServerToClient::IncomingClient { .. }));

        state.relay_offer(host_conn, session_id.clone(), "v=0 offer".into()).await.unwrap();
        assert!(matches!(client_rx.recv().await.unwrap(), ServerToClient::SignalOffer { sdp, .. } if sdp == "v=0 offer"));

        state.relay_answer(client_conn, session_id.clone(), "v=0 answer".into()).await.unwrap();
        assert!(matches!(host_rx.recv().await.unwrap(), ServerToClient::SignalAnswer { sdp, .. } if sdp == "v=0 answer"));

        state.disconnect(client_conn).await;
        assert!(matches!(host_rx.recv().await.unwrap(), ServerToClient::SessionEnd { .. }));
    }

    #[tokio::test]
    async fn rate_limits_wrong_pin() {
        let state = test_state();
        let host_conn = Uuid::new_v4();
        let (host_tx, _host_rx) = mpsc::unbounded_channel();
        state
            .register_host(
                host_conn,
                "111222333".into(),
                "Host".into(),
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa".into(),
                "secret-host-1111111111111111".into(),
                host_tx,
            )
            .await
            .unwrap();

        let ip = IpAddr::V4(Ipv4Addr::new(10, 0, 0, 5));
        for expected_code in [error_code::AUTH_FAILED, error_code::AUTH_FAILED, error_code::LOCKED_OUT] {
            let (tx, _rx) = mpsc::unbounded_channel();
            let err = state
                .connect_client(
                    Uuid::new_v4(),
                    ip,
                    "111222333".into(),
                    "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb".into(),
                    "BadClient".into(),
                    tx,
                )
                .await
                .unwrap_err();
            assert_eq!(err.0, expected_code);
        }
    }
}
