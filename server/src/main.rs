mod config;
mod protocol;
mod state;
mod turn;

use std::net::{IpAddr, SocketAddr};

use axum::{
    Json, Router,
    extract::{
        ConnectInfo, State,
        ws::{Message, WebSocket, WebSocketUpgrade},
    },
    http::HeaderMap,
    response::IntoResponse,
    routing::get,
};
use futures_util::{SinkExt, StreamExt};
use tokio::sync::mpsc;
use tower_http::trace::TraceLayer;
use tracing::{info, warn};
use uuid::Uuid;

use crate::{
    config::Config,
    protocol::{ClientToServer, ServerToClient, error_code},
    state::AppState,
};

#[tokio::main]
async fn main() {
    tracing_subscriber::fmt()
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_default_env()
                .unwrap_or_else(|_| "phone_remote_signaling=info,tower_http=info".into()),
        )
        .init();

    let config = Config::from_env();
    let bind_addr = config.bind_addr.clone();
    let turn_enabled = config.turn_secret.is_some() && !config.turn_urls.is_empty();
    let state = AppState::new(config);

    let app = Router::new()
        .route("/health", get(health_handler))
        .route("/signal", get(signal_ws_handler))
        .layer(TraceLayer::new_for_http())
        .with_state(state);

    let listener = tokio::net::TcpListener::bind(&bind_addr)
        .await
        .expect("Gagal bind alamat server signaling");
    info!(
        addr = %bind_addr,
        turn_enabled,
        "Phone Remote Rust signaling server berjalan"
    );

    axum::serve(
        listener,
        app.into_make_service_with_connect_info::<SocketAddr>(),
    )
    .with_graceful_shutdown(shutdown_signal())
    .await
    .expect("Server signaling berhenti dengan error");
}

async fn health_handler(State(state): State<AppState>) -> impl IntoResponse {
    Json(state.health().await)
}

async fn signal_ws_handler(
    ws: WebSocketUpgrade,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    headers: HeaderMap,
    State(state): State<AppState>,
) -> impl IntoResponse {
    let client_ip = extract_real_ip(&headers, peer.ip());
    ws.max_message_size(256 * 1024)
        .on_upgrade(move |socket| handle_socket(socket, client_ip, state))
}

async fn handle_socket(socket: WebSocket, remote_ip: IpAddr, state: AppState) {
    let conn_id = Uuid::new_v4();
    let (mut ws_tx, mut ws_rx) = socket.split();
    let (out_tx, mut out_rx) = mpsc::unbounded_channel::<ServerToClient>();

    let writer = tokio::spawn(async move {
        while let Some(msg) = out_rx.recv().await {
            match serde_json::to_string(&msg) {
                Ok(text) => {
                    if ws_tx.send(Message::Text(text.into())).await.is_err() {
                        break;
                    }
                }
                Err(e) => warn!("Gagal serialize pesan keluar: {e}"),
            }
        }
    });

    while let Some(frame) = ws_rx.next().await {
        let Ok(frame) = frame else { break };
        match frame {
            Message::Text(text) => {
                let parsed: Result<ClientToServer, _> = serde_json::from_str(&text);
                let msg = match parsed {
                    Ok(m) => m,
                    Err(e) => {
                        let _ = out_tx.send(ServerToClient::Error {
                            code: error_code::BAD_REQUEST.into(),
                            message: format!("Format JSON tidak valid: {e}"),
                        });
                        continue;
                    }
                };
                dispatch(conn_id, remote_ip, msg, &state, &out_tx).await;
            }
            Message::Close(_) => break,
            Message::Ping(_) | Message::Pong(_) | Message::Binary(_) => {}
        }
    }

    state.disconnect(conn_id).await;
    drop(out_tx);
    writer.abort();
}

async fn dispatch(
    conn_id: Uuid,
    remote_ip: IpAddr,
    msg: ClientToServer,
    state: &AppState,
    out_tx: &mpsc::UnboundedSender<ServerToClient>,
) {
    match msg {
        ClientToServer::HostRegister {
            device_id,
            device_name,
            pin_hash,
            host_secret,
        } => {
            match state
                .register_host(
                    conn_id,
                    device_id,
                    device_name,
                    pin_hash,
                    host_secret,
                    out_tx.clone(),
                )
                .await
            {
                Ok(ack) => {
                    if let ServerToClient::HostRegistered { ref device_id, .. } = ack {
                        info!(%device_id, %remote_ip, "Host terdaftar online");
                    }
                    let _ = out_tx.send(ack);
                }
                Err((code, message)) => {
                    let _ = out_tx.send(ServerToClient::Error { code, message });
                }
            }
        }

        ClientToServer::HostUpdatePin { pin_hash } => {
            if !state.update_host_pin(conn_id, pin_hash).await {
                let _ = out_tx.send(ServerToClient::Error {
                    code: error_code::BAD_REQUEST.into(),
                    message: "Host belum terdaftar atau pinHash tidak valid.".into(),
                });
            }
        }

        ClientToServer::ClientConnect {
            target_device_id,
            pin_hash,
            client_name,
        } => {
            match state
                .connect_client(
                    conn_id,
                    remote_ip,
                    target_device_id,
                    pin_hash,
                    client_name,
                    out_tx.clone(),
                )
                .await
            {
                Ok(ready) => {
                    if let ServerToClient::SessionReady {
                        ref session_id,
                        ref device_id,
                        ..
                    } = ready
                    {
                        info!(%session_id, %device_id, %remote_ip, "Sesi remote jarak jauh dibuat");
                    }
                    let _ = out_tx.send(ready);
                }
                Err((code, message)) => {
                    warn!(%code, %remote_ip, "Client connect ditolak: {message}");
                    let _ = out_tx.send(ServerToClient::Error { code, message });
                }
            }
        }

        ClientToServer::SignalOffer { session_id, sdp } => {
            if let Err((code, message)) = state.relay_offer(conn_id, session_id, sdp).await {
                let _ = out_tx.send(ServerToClient::Error { code, message });
            }
        }

        ClientToServer::SignalAnswer { session_id, sdp } => {
            if let Err((code, message)) = state.relay_answer(conn_id, session_id, sdp).await {
                let _ = out_tx.send(ServerToClient::Error { code, message });
            }
        }

        ClientToServer::SignalIce {
            session_id,
            candidate,
            sdp_mid,
            sdp_m_line_index,
        } => {
            if let Err((code, message)) = state
                .relay_ice(conn_id, session_id, candidate, sdp_mid, sdp_m_line_index)
                .await
            {
                let _ = out_tx.send(ServerToClient::Error { code, message });
            }
        }

        ClientToServer::SessionEnd { session_id } => {
            state.end_session(conn_id, &session_id, "Sesi ditutup peer").await;
        }

        ClientToServer::Ping => {
            let _ = out_tx.send(ServerToClient::Pong);
        }
    }
}

fn extract_real_ip(headers: &HeaderMap, fallback: IpAddr) -> IpAddr {
    headers
        .get("x-forwarded-for")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.split(',').next())
        .and_then(|first| first.trim().parse::<IpAddr>().ok())
        .or_else(|| {
            headers
                .get("x-real-ip")
                .and_then(|v| v.to_str().ok())
                .and_then(|s| s.trim().parse::<IpAddr>().ok())
        })
        .unwrap_or(fallback)
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    info!("Menerima sinyal shutdown, menutup server signaling...");
}
