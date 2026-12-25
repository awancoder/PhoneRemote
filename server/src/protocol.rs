use serde::{Deserialize, Serialize};

/// Representasi ICE server (STUN / TURN) sesuai standar WebRTC.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct IceServerDto {
    pub urls: Vec<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub username: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub credential: Option<String>,
}

/// Pesan masuk dari perangkat Android (Host atau Client) melalui WebSocket `/signal`.
#[derive(Debug, Clone, Deserialize)]
#[serde(tag = "type")]
pub enum ClientToServer {
    /// Host mendaftarkan `deviceId` (mis. 9 digit), `pinHash` (SHA-256 hex dari `deviceId:pin`),
    /// dan `hostSecret` agar hanya Host asli yang bisa mengambil alih sesi `deviceId` miliknya.
    #[serde(rename = "HOST_REGISTER")]
    HostRegister {
        #[serde(rename = "deviceId")]
        device_id: String,
        #[serde(rename = "deviceName")]
        device_name: String,
        #[serde(rename = "pinHash")]
        pin_hash: String,
        #[serde(rename = "hostSecret")]
        host_secret: String,
    },

    /// Host memperbarui `pinHash` saat pengguna mengganti PIN di layar Host.
    #[serde(rename = "HOST_UPDATE_PIN")]
    HostUpdatePin {
        #[serde(rename = "pinHash")]
        pin_hash: String,
    },

    /// Client meminta menyambung ke Host jarak jauh berdasarkan `targetDeviceId` + `pinHash`.
    #[serde(rename = "CLIENT_CONNECT")]
    ClientConnect {
        #[serde(rename = "targetDeviceId")]
        target_device_id: String,
        #[serde(rename = "pinHash")]
        pin_hash: String,
        #[serde(rename = "clientName")]
        client_name: String,
    },

    /// WebRTC SDP Offer (dikirim Host -> Client untuk sesi `sessionId`).
    #[serde(rename = "SIGNAL_OFFER")]
    SignalOffer {
        #[serde(rename = "sessionId")]
        session_id: String,
        sdp: String,
    },

    /// WebRTC SDP Answer (dikirim Client -> Host untuk sesi `sessionId`).
    #[serde(rename = "SIGNAL_ANSWER")]
    SignalAnswer {
        #[serde(rename = "sessionId")]
        session_id: String,
        sdp: String,
    },

    /// WebRTC ICE Candidate (dua arah Host <-> Client untuk sesi `sessionId`).
    #[serde(rename = "SIGNAL_ICE")]
    SignalIce {
        #[serde(rename = "sessionId")]
        session_id: String,
        candidate: String,
        #[serde(rename = "sdpMid")]
        sdp_mid: Option<String>,
        #[serde(rename = "sdpMLineIndex")]
        sdp_m_line_index: i32,
    },

    /// Mengakhiri satu sesi WebRTC tertentu.
    #[serde(rename = "SESSION_END")]
    SessionEnd {
        #[serde(rename = "sessionId")]
        session_id: String,
    },

    /// Heartbeat ringan untuk menjaga koneksi tetap hidup di balik NAT/CGNAT.
    #[serde(rename = "PING")]
    Ping,
}

/// Pesan keluar dari server signaling ke perangkat Android.
#[derive(Debug, Clone, Serialize)]
#[serde(tag = "type")]
pub enum ServerToClient {
    #[serde(rename = "HOST_REGISTERED")]
    HostRegistered {
        #[serde(rename = "deviceId")]
        device_id: String,
        #[serde(rename = "iceServers")]
        ice_servers: Vec<IceServerDto>,
    },

    #[serde(rename = "INCOMING_CLIENT")]
    IncomingClient {
        #[serde(rename = "sessionId")]
        session_id: String,
        #[serde(rename = "clientName")]
        client_name: String,
        #[serde(rename = "iceServers")]
        ice_servers: Vec<IceServerDto>,
    },

    #[serde(rename = "SESSION_READY")]
    SessionReady {
        #[serde(rename = "sessionId")]
        session_id: String,
        #[serde(rename = "hostName")]
        host_name: String,
        #[serde(rename = "deviceId")]
        device_id: String,
        #[serde(rename = "iceServers")]
        ice_servers: Vec<IceServerDto>,
    },

    #[serde(rename = "SIGNAL_OFFER")]
    SignalOffer {
        #[serde(rename = "sessionId")]
        session_id: String,
        sdp: String,
    },

    #[serde(rename = "SIGNAL_ANSWER")]
    SignalAnswer {
        #[serde(rename = "sessionId")]
        session_id: String,
        sdp: String,
    },

    #[serde(rename = "SIGNAL_ICE")]
    SignalIce {
        #[serde(rename = "sessionId")]
        session_id: String,
        candidate: String,
        #[serde(rename = "sdpMid")]
        sdp_mid: Option<String>,
        #[serde(rename = "sdpMLineIndex")]
        sdp_m_line_index: i32,
    },

    #[serde(rename = "SESSION_END")]
    SessionEnd {
        #[serde(rename = "sessionId")]
        session_id: String,
        reason: String,
    },

    #[serde(rename = "PONG")]
    Pong,

    #[serde(rename = "ERROR")]
    Error { code: String, message: String },
}

pub mod error_code {
    pub const BAD_REQUEST: &str = "BAD_REQUEST";
    pub const AUTH_FAILED: &str = "AUTH_FAILED";
    pub const LOCKED_OUT: &str = "LOCKED_OUT";
    pub const HOST_OFFLINE: &str = "HOST_OFFLINE";
    pub const DEVICE_ID_TAKEN: &str = "DEVICE_ID_TAKEN";
    pub const SESSION_NOT_FOUND: &str = "SESSION_NOT_FOUND";
}
