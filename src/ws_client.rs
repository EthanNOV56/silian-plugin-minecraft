//! Zero-extra-dependency pure-Rust RFC 6455 WebSocket client & background L2 v2 connection manager.
//!
//! Uses only `tokio::net::TcpStream` + `base64` + inline RFC 3174 SHA-1.
//! Features:
//! - RFC 6455 HTTP/1.1 Upgrade client handshake with `Authorization: Bearer <token>` and `Sec-WebSocket-Accept` verification
//! - Client-to-server payload masking, Text/Ping/Pong/Close frames, 4 MiB frame cap, fragmented message reassembly
//! - Exponential backoff reconnect (`base -> 2x -> 4x -> ... -> 10s`)
//! - Periodic Ping keepalive; 2 consecutive missed Pongs trigger disconnect & reconnect
//! - Request correlation (`req_id` -> `oneshot::Sender<L2Response>`) & broadcast event stream (`L2Event`)
//! - Immediate disconnect self-healing: fails all pending requests with `L2Error::Disconnected`
//!   and invokes disconnect callbacks so active L1 jobs cancel and release the Body Lease immediately.

use crate::{
    config::ParsedWsEndpoint,
    l2_protocol::{
        ActionFinishedData, L2Event, L2IncomingFrame, L2Request, L2Response, parse_l2_frame,
    },
};
use base64::{Engine, engine::general_purpose::STANDARD as BASE64};
use serde_json::{Value, json};
use std::{
    collections::{BTreeMap, HashMap},
    fmt, io,
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, AtomicU64, Ordering},
    },
    time::Duration,
};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt, ReadHalf, WriteHalf},
    net::TcpStream,
    sync::{broadcast, mpsc, oneshot},
    time::{Instant, timeout},
};
use uuid::Uuid;

pub const WS_GUID: &str = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
pub const MAX_WS_FRAME_BYTES: usize = 4 * 1024 * 1024;
const MAX_HTTP_HEADER_BYTES: usize = 16 * 1024;
const MAX_BACKOFF_MS: u64 = 10_000;
const OUTBOUND_QUEUE_CAP: usize = 256;
const EVENT_BROADCAST_CAP: usize = 256;

/// Pure-Rust RFC 3174 SHA-1 used exclusively for RFC 6455 `Sec-WebSocket-Accept` verification.
pub fn sha1(input: &[u8]) -> [u8; 20] {
    let mut h0: u32 = 0x67452301;
    let mut h1: u32 = 0xEFCDAB89;
    let mut h2: u32 = 0x98BADCFE;
    let mut h3: u32 = 0x10325476;
    let mut h4: u32 = 0xC3D2E1F0;

    let bit_len = (input.len() as u64).wrapping_mul(8);
    let mut data = input.to_vec();
    data.push(0x80);
    while (data.len() % 64) != 56 {
        data.push(0);
    }
    data.extend_from_slice(&bit_len.to_be_bytes());

    for chunk in data.as_chunks::<64>().0 {
        let mut w = [0u32; 80];
        for (slot, bytes4) in w.iter_mut().take(16).zip(chunk.as_chunks::<4>().0) {
            *slot = u32::from_be_bytes(*bytes4);
        }
        for i in 16..80 {
            let v = (w.get(i - 3).copied().unwrap_or(0)
                ^ w.get(i - 8).copied().unwrap_or(0)
                ^ w.get(i - 14).copied().unwrap_or(0)
                ^ w.get(i - 16).copied().unwrap_or(0))
            .rotate_left(1);
            if let Some(slot) = w.get_mut(i) {
                *slot = v;
            }
        }
        let (mut a, mut b, mut c, mut d, mut e) = (h0, h1, h2, h3, h4);
        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A827999u32),
                20..=39 => (b ^ c ^ d, 0x6ED9EBA1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1BBCDCu32),
                _ => (b ^ c ^ d, 0xCA62C1D6u32),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h0 = h0.wrapping_add(a);
        h1 = h1.wrapping_add(b);
        h2 = h2.wrapping_add(c);
        h3 = h3.wrapping_add(d);
        h4 = h4.wrapping_add(e);
    }

    let mut out = [0u8; 20];
    for (dst, word) in out
        .as_chunks_mut::<4>()
        .0
        .iter_mut()
        .zip([h0, h1, h2, h3, h4])
    {
        *dst = word.to_be_bytes();
    }
    out
}

pub fn websocket_accept(key: &str) -> String {
    let mut buf = Vec::with_capacity(key.len() + WS_GUID.len());
    buf.extend_from_slice(key.as_bytes());
    buf.extend_from_slice(WS_GUID.as_bytes());
    BASE64.encode(sha1(&buf))
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum L2Error {
    Disconnected(String),
    Timeout(String),
    Protocol(String),
    Remote {
        code: String,
        retryable: bool,
        detail: String,
    },
}

impl fmt::Display for L2Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Disconnected(m) => write!(f, "l2_disconnected: {m}"),
            Self::Timeout(m) => write!(f, "l2_timeout: {m}"),
            Self::Protocol(m) => write!(f, "l2_protocol: {m}"),
            Self::Remote { code, detail, .. } => {
                if detail.is_empty() {
                    write!(f, "l2_error({code})")
                } else {
                    write!(f, "l2_error({code}): {detail}")
                }
            }
        }
    }
}

impl std::error::Error for L2Error {}

#[derive(Debug)]
pub enum WsFrame {
    Text(String),
    Ping(Vec<u8>),
    Pong(Vec<u8>),
    Close,
}

pub struct WsClientReader {
    read: ReadHalf<TcpStream>,
    buf: Vec<u8>,
    pos: usize,
}

impl WsClientReader {
    pub fn new(read: ReadHalf<TcpStream>, leftover: Vec<u8>) -> Self {
        Self {
            read,
            buf: leftover,
            pos: 0,
        }
    }

    async fn read_exact_bytes(&mut self, dst: &mut [u8]) -> io::Result<()> {
        let mut filled = 0;
        while filled < dst.len() {
            if self.pos < self.buf.len() {
                let avail = self.buf.len() - self.pos;
                let take = avail.min(dst.len() - filled);
                let Some(dst_slice) = dst.get_mut(filled..filled + take) else {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidData,
                        "ws dst slice out of bounds",
                    ));
                };
                let Some(src_slice) = self.buf.get(self.pos..self.pos + take) else {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidData,
                        "ws src slice out of bounds",
                    ));
                };
                dst_slice.copy_from_slice(src_slice);
                self.pos += take;
                filled += take;
                if self.pos == self.buf.len() {
                    self.buf.clear();
                    self.pos = 0;
                }
            } else {
                let Some(rem) = dst.get_mut(filled..) else {
                    break;
                };
                let n = self.read.read(rem).await?;
                if n == 0 {
                    return Err(io::Error::new(io::ErrorKind::UnexpectedEof, "ws eof"));
                }
                filled += n;
            }
        }
        Ok(())
    }

    pub async fn read_frame(&mut self, max_bytes: usize) -> io::Result<WsFrame> {
        let mut assembled: Vec<u8> = Vec::new();
        let mut in_fragment = false;
        loop {
            let mut hdr = [0u8; 2];
            self.read_exact_bytes(&mut hdr).await?;
            let b0 = hdr.first().copied().unwrap_or(0);
            let b1 = hdr.get(1).copied().unwrap_or(0);
            let fin = (b0 & 0x80) != 0;
            let opcode = b0 & 0x0F;
            let masked = (b1 & 0x80) != 0;
            let len7 = u64::from(b1 & 0x7F);
            let payload_len: usize = match len7 {
                0..=125 => len7 as usize,
                126 => {
                    let mut b = [0u8; 2];
                    self.read_exact_bytes(&mut b).await?;
                    usize::from(u16::from_be_bytes(b))
                }
                127 => {
                    let mut b = [0u8; 8];
                    self.read_exact_bytes(&mut b).await?;
                    let v = u64::from_be_bytes(b);
                    usize::try_from(v).map_err(|_| {
                        io::Error::new(io::ErrorKind::InvalidData, "ws frame length overflow")
                    })?
                }
                _ => {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidData,
                        "invalid ws length code",
                    ));
                }
            };
            if payload_len > max_bytes || assembled.len().saturating_add(payload_len) > max_bytes {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidData,
                    "ws frame exceeds max_frame_bytes",
                ));
            }
            let mask = if masked {
                let mut m = [0u8; 4];
                self.read_exact_bytes(&mut m).await?;
                Some(m)
            } else {
                None
            };
            let mut payload = vec![0u8; payload_len];
            if payload_len > 0 {
                self.read_exact_bytes(&mut payload).await?;
            }
            if let Some(m) = mask {
                for (b, mask_byte) in payload.iter_mut().zip(m.into_iter().cycle()) {
                    *b ^= mask_byte;
                }
            }
            match opcode {
                0x8 => return Ok(WsFrame::Close),
                0x9 => return Ok(WsFrame::Ping(payload)),
                0xA => return Ok(WsFrame::Pong(payload)),
                0x1 => {
                    if in_fragment {
                        return Err(io::Error::new(
                            io::ErrorKind::InvalidData,
                            "unexpected text frame during fragment",
                        ));
                    }
                    assembled = payload;
                    if fin {
                        let text = String::from_utf8(assembled).map_err(|_| {
                            io::Error::new(io::ErrorKind::InvalidData, "invalid utf8 in text frame")
                        })?;
                        return Ok(WsFrame::Text(text));
                    }
                    in_fragment = true;
                }
                0x0 => {
                    if !in_fragment {
                        return Err(io::Error::new(
                            io::ErrorKind::InvalidData,
                            "unexpected continuation frame",
                        ));
                    }
                    assembled.extend_from_slice(&payload);
                    if fin {
                        let text = String::from_utf8(assembled).map_err(|_| {
                            io::Error::new(io::ErrorKind::InvalidData, "invalid utf8 in text frame")
                        })?;
                        return Ok(WsFrame::Text(text));
                    }
                }
                _ => {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidData,
                        format!("unsupported ws opcode {opcode}"),
                    ));
                }
            }
        }
    }
}

pub struct WsClientWriter {
    write: WriteHalf<TcpStream>,
    mask_outgoing: bool,
}

impl WsClientWriter {
    pub fn new(write: WriteHalf<TcpStream>, mask_outgoing: bool) -> Self {
        Self {
            write,
            mask_outgoing,
        }
    }

    async fn send_frame(&mut self, opcode: u8, payload: &[u8]) -> io::Result<()> {
        let mut header = Vec::with_capacity(14);
        header.push(0x80 | (opcode & 0x0F));
        let mask_bit: u8 = if self.mask_outgoing { 0x80 } else { 0x00 };
        let len = payload.len();
        if len <= 125 {
            header.push(mask_bit | (len as u8));
        } else if len <= 65_535 {
            header.push(mask_bit | 126);
            header.extend_from_slice(&(len as u16).to_be_bytes());
        } else {
            header.push(mask_bit | 127);
            header.extend_from_slice(&(len as u64).to_be_bytes());
        }

        if self.mask_outgoing {
            let uuid_bytes = *Uuid::new_v4().as_bytes();
            let mask = [
                uuid_bytes.first().copied().unwrap_or(0x5A),
                uuid_bytes.get(1).copied().unwrap_or(0xA5),
                uuid_bytes.get(2).copied().unwrap_or(0x3C),
                uuid_bytes.get(3).copied().unwrap_or(0xC3),
            ];
            header.extend_from_slice(&mask);
            self.write.write_all(&header).await?;
            if !payload.is_empty() {
                let mut masked = Vec::with_capacity(payload.len());
                for (b, m) in payload.iter().zip(mask.into_iter().cycle()) {
                    masked.push(*b ^ m);
                }
                self.write.write_all(&masked).await?;
            }
        } else {
            self.write.write_all(&header).await?;
            if !payload.is_empty() {
                self.write.write_all(payload).await?;
            }
        }
        self.write.flush().await
    }

    pub async fn send_text(&mut self, text: &str) -> io::Result<()> {
        self.send_frame(0x1, text.as_bytes()).await
    }

    pub async fn send_ping(&mut self, payload: &[u8]) -> io::Result<()> {
        self.send_frame(0x9, payload).await
    }

    pub async fn send_pong(&mut self, payload: &[u8]) -> io::Result<()> {
        self.send_frame(0xA, payload).await
    }

    pub async fn send_close(&mut self) -> io::Result<()> {
        let _ = self.send_frame(0x8, &[]).await;
        self.write.shutdown().await
    }
}

/// Perform an RFC 6455 client handshake with `Authorization: Bearer <token>` and `Sec-WebSocket-Accept` verification.
pub async fn connect_ws_client(
    endpoint: &ParsedWsEndpoint,
    bearer_token: &str,
) -> Result<(WsClientReader, WsClientWriter), L2Error> {
    let addr = format!("{}:{}", endpoint.host, endpoint.port);
    let mut stream = timeout(Duration::from_secs(5), TcpStream::connect(&addr))
        .await
        .map_err(|_| L2Error::Timeout(format!("tcp connect to {addr} timed out")))?
        .map_err(|e| L2Error::Disconnected(format!("tcp connect to {addr} failed: {e}")))?;

    let nonce = *Uuid::new_v4().as_bytes();
    let ws_key = BASE64.encode(nonce);
    let expected_accept = websocket_accept(&ws_key);

    let mut req = format!(
        "GET {} HTTP/1.1\r\nHost: {}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {}\r\nSec-WebSocket-Version: 13\r\n",
        endpoint.path, endpoint.host_header, ws_key
    );
    if !bearer_token.is_empty() {
        req.push_str(&format!("Authorization: Bearer {bearer_token}\r\n"));
    }
    req.push_str("\r\n");

    stream
        .write_all(req.as_bytes())
        .await
        .map_err(|e| L2Error::Disconnected(format!("ws handshake write failed: {e}")))?;
    stream
        .flush()
        .await
        .map_err(|e| L2Error::Disconnected(format!("ws handshake flush failed: {e}")))?;

    let mut buf = Vec::with_capacity(1024);
    let header_end = loop {
        if buf.len() >= MAX_HTTP_HEADER_BYTES {
            return Err(L2Error::Protocol(
                "ws handshake response headers too large".into(),
            ));
        }
        let mut tmp = [0u8; 1024];
        let n = timeout(Duration::from_secs(5), stream.read(&mut tmp))
            .await
            .map_err(|_| L2Error::Timeout("ws handshake read timed out".into()))?
            .map_err(|e| L2Error::Disconnected(format!("ws handshake read failed: {e}")))?;
        if n == 0 {
            return Err(L2Error::Disconnected("ws handshake eof".into()));
        }
        if let Some(chunk) = tmp.get(..n) {
            buf.extend_from_slice(chunk);
        }
        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            break pos;
        }
    };

    let head_bytes = buf.get(..header_end).unwrap_or_default();
    let leftover = buf.get(header_end + 4..).unwrap_or_default().to_vec();
    let head = std::str::from_utf8(head_bytes)
        .map_err(|_| L2Error::Protocol("ws handshake response not utf-8".into()))?;
    let mut lines = head.split("\r\n");
    let status_line = lines.next().unwrap_or("");
    let status_code = status_line
        .split_whitespace()
        .nth(1)
        .and_then(|s| s.parse::<u16>().ok())
        .unwrap_or(0);
    if status_code != 101 {
        return Err(L2Error::Disconnected(format!(
            "ws upgrade rejected with HTTP {status_code}"
        )));
    }

    let mut headers = BTreeMap::new();
    for line in lines {
        if let Some((k, v)) = line.split_once(':') {
            headers.insert(k.trim().to_ascii_lowercase(), v.trim().to_owned());
        }
    }
    let accept = headers
        .get("sec-websocket-accept")
        .map(String::as_str)
        .unwrap_or("");
    if !silian_protocol::constant_time_eq(accept.as_bytes(), expected_accept.as_bytes()) {
        return Err(L2Error::Protocol(
            "invalid Sec-WebSocket-Accept in L2 handshake".into(),
        ));
    }

    let (read_half, write_half) = tokio::io::split(stream);
    Ok((
        WsClientReader::new(read_half, leftover),
        WsClientWriter::new(write_half, true),
    ))
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum L2ConnState {
    Disconnected,
    Connecting,
    Connected,
}

impl L2ConnState {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Disconnected => "disconnected",
            Self::Connecting => "connecting",
            Self::Connected => "connected",
        }
    }

    pub fn label_zh(&self) -> &'static str {
        match self {
            Self::Disconnected => "未连接",
            Self::Connecting => "重连中",
            Self::Connected => "已连接",
        }
    }
}

enum OutgoingWsCmd {
    Text(String),
    Pong(Vec<u8>),
    Close,
}

type DisconnectHook = Arc<dyn Fn() + Send + Sync>;

struct ClientShared {
    conn_state: Mutex<L2ConnState>,
    out_tx: Mutex<Option<mpsc::Sender<OutgoingWsCmd>>>,
    pending: Mutex<HashMap<String, oneshot::Sender<Result<L2Response, L2Error>>>>,
    disconnect_hooks: Mutex<Vec<DisconnectHook>>,
    next_req_seq: AtomicU64,
    shutdown: AtomicBool,
    event_tx: broadcast::Sender<L2Event>,
}

impl ClientShared {
    fn set_state(&self, state: L2ConnState) {
        let mut g = self.conn_state.lock().unwrap_or_else(|e| e.into_inner());
        *g = state;
    }

    fn state(&self) -> L2ConnState {
        *self.conn_state.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn fail_all_pending(&self, reason: &str) {
        let drained: Vec<oneshot::Sender<Result<L2Response, L2Error>>> = {
            let mut g = self.pending.lock().unwrap_or_else(|e| e.into_inner());
            g.drain().map(|(_, tx)| tx).collect()
        };
        for tx in drained {
            let _ = tx.send(Err(L2Error::Disconnected(reason.to_owned())));
        }
    }

    fn fire_disconnect_hooks(&self) {
        let hooks = self
            .disconnect_hooks
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        for hook in hooks {
            hook();
        }
    }
}

/// Managed async L2 v2 WebSocket client with automatic reconnection and event broadcast.
#[derive(Clone)]
pub struct L2WsClient {
    shared: Arc<ClientShared>,
    runtime: Arc<tokio::runtime::Runtime>,
}

impl L2WsClient {
    pub fn start(
        runtime: Arc<tokio::runtime::Runtime>,
        endpoint: ParsedWsEndpoint,
        token_provider: Arc<dyn Fn() -> String + Send + Sync>,
        reconnect_base_ms: u64,
        ping_interval_ms: u64,
    ) -> Self {
        let (event_tx, _) = broadcast::channel(EVENT_BROADCAST_CAP);
        let shared = Arc::new(ClientShared {
            conn_state: Mutex::new(L2ConnState::Disconnected),
            out_tx: Mutex::new(None),
            pending: Mutex::new(HashMap::new()),
            disconnect_hooks: Mutex::new(Vec::new()),
            next_req_seq: AtomicU64::new(1),
            shutdown: AtomicBool::new(false),
            event_tx,
        });

        let bg_shared = Arc::clone(&shared);
        runtime.spawn(async move {
            run_connection_loop(
                bg_shared,
                endpoint,
                token_provider,
                reconnect_base_ms,
                ping_interval_ms,
            )
            .await;
        });

        Self { shared, runtime }
    }

    pub fn runtime(&self) -> &Arc<tokio::runtime::Runtime> {
        &self.runtime
    }

    pub fn connection_state(&self) -> L2ConnState {
        self.shared.state()
    }

    pub fn is_connected(&self) -> bool {
        self.shared.state() == L2ConnState::Connected
    }

    pub fn subscribe_events(&self) -> broadcast::Receiver<L2Event> {
        self.shared.event_tx.subscribe()
    }

    pub fn on_disconnect(&self, hook: DisconnectHook) {
        let mut g = self
            .shared
            .disconnect_hooks
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        g.push(hook);
    }

    pub fn shutdown(&self) {
        self.shared.shutdown.store(true, Ordering::Release);
        let tx_opt = self
            .shared
            .out_tx
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .take();
        if let Some(tx) = tx_opt {
            let _ = tx.try_send(OutgoingWsCmd::Close);
        }
        self.shared.set_state(L2ConnState::Disconnected);
        self.shared.fail_all_pending("client_shutdown");
    }

    /// Wait up to `max_wait` for the WebSocket connection to become Connected.
    pub async fn wait_connected(&self, max_wait: Duration) -> bool {
        let deadline = Instant::now() + max_wait;
        while Instant::now() < deadline {
            if self.is_connected() {
                return true;
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
        self.is_connected()
    }

    pub async fn request(
        &self,
        op: &str,
        payload: Value,
        trace_id: Option<&str>,
        req_timeout: Duration,
    ) -> Result<Value, L2Error> {
        let out_tx = self
            .shared
            .out_tx
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone()
            .ok_or_else(|| L2Error::Disconnected("L2 客户端当前未连接".into()))?;

        let seq = self.shared.next_req_seq.fetch_add(1, Ordering::Relaxed);
        let req_id = format!("r-{seq}");
        let req = L2Request::new(req_id.clone(), trace_id.map(str::to_owned), op, payload);
        let encoded = serde_json::to_string(&req)
            .map_err(|e| L2Error::Protocol(format!("serialize L2 request failed: {e}")))?;

        let (tx, rx) = oneshot::channel();
        {
            let mut g = self
                .shared
                .pending
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            g.insert(req_id.clone(), tx);
        }

        if out_tx.send(OutgoingWsCmd::Text(encoded)).await.is_err() {
            let mut g = self
                .shared
                .pending
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            g.remove(&req_id);
            return Err(L2Error::Disconnected("L2 发送队列已关闭".into()));
        }

        let resp = match timeout(req_timeout, rx).await {
            Ok(Ok(Ok(resp))) => resp,
            Ok(Ok(Err(e))) => return Err(e),
            Ok(Err(_)) => {
                return Err(L2Error::Disconnected("L2 连接中断，请求已取消".into()));
            }
            Err(_) => {
                let mut g = self
                    .shared
                    .pending
                    .lock()
                    .unwrap_or_else(|e| e.into_inner());
                g.remove(&req_id);
                return Err(L2Error::Timeout(format!(
                    "L2 请求 `{op}` 超时（{}ms）",
                    req_timeout.as_millis()
                )));
            }
        };

        if resp.ok {
            Ok(resp.data)
        } else {
            let err = resp.error.unwrap_or(crate::l2_protocol::L2ErrorObj {
                code: "unknown".into(),
                retryable: false,
                detail: "L2 returned ok=false".into(),
            });
            Err(L2Error::Remote {
                code: err.code,
                retryable: err.retryable,
                detail: err.detail,
            })
        }
    }

    pub async fn query(
        &self,
        views: &[&str],
        extra: Option<Value>,
        trace_id: Option<&str>,
        req_timeout: Duration,
    ) -> Result<Value, L2Error> {
        let mut payload = json!({ "views": views });
        if let (Some(dst), Some(src)) = (
            payload.as_object_mut(),
            extra.and_then(|v| v.as_object().cloned()),
        ) {
            for (k, v) in src {
                dst.insert(k, v);
            }
        }
        self.request("query", payload, trace_id, req_timeout).await
    }

    pub async fn action_start(
        &self,
        action: &str,
        params: Value,
        trace_id: Option<&str>,
        req_timeout: Duration,
    ) -> Result<Value, L2Error> {
        let mut obj = match params {
            Value::Object(m) => m,
            _ => serde_json::Map::new(),
        };
        obj.insert("action".to_owned(), Value::String(action.to_owned()));
        self.request("action.start", Value::Object(obj), trace_id, req_timeout)
            .await
    }

    /// Start an action and, if L2 returns `state: "running"` with an `action_id`, await its
    /// `action.finished` event (or cancellation / disconnect / deadline) with ZERO polling!
    pub async fn run_action_and_await(
        &self,
        action: &str,
        params: Value,
        trace_id: Option<&str>,
        cancel_flag: Option<&Arc<AtomicBool>>,
        cancel_notify: Option<&Arc<tokio::sync::Notify>>,
        action_timeout: Duration,
    ) -> Result<ActionFinishedData, L2Error> {
        // Subscribe BEFORE issuing action.start so fast `action.finished` events are never missed.
        let mut rx = self.subscribe_events();
        let data = self
            .action_start(action, params, trace_id, Duration::from_secs(5))
            .await?;

        let state = data.get("state").and_then(Value::as_str).unwrap_or("done");
        let action_id = data
            .get("action_id")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_owned();
        if state != "running" || action_id.is_empty() {
            return Ok(classify_sync_done_data(action_id, &data));
        }

        let deadline = Instant::now() + action_timeout;
        loop {
            if cancel_flag.is_some_and(|f| f.load(Ordering::Acquire)) {
                let _ = self.action_cancel_id(&action_id, trace_id).await;
                return Ok(ActionFinishedData {
                    action_id,
                    status: "cancelled".to_owned(),
                    reason: Some("cancelled".to_owned()),
                    summary: Value::Null,
                });
            }
            if !self.is_connected() {
                return Err(L2Error::Disconnected("L2 连接中断，动作已中止".into()));
            }
            let now = Instant::now();
            if now >= deadline {
                let _ = self.action_cancel_id(&action_id, trace_id).await;
                return Err(L2Error::Timeout(format!("动作 `{action}` 超时")));
            }
            let wait_slice = (deadline - now).min(Duration::from_millis(150));

            let recv_fut = rx.recv();
            let step = if let Some(notify) = cancel_notify {
                tokio::select! {
                    biased;
                    _ = notify.notified() => {
                        let _ = self.action_cancel_id(&action_id, trace_id).await;
                        return Ok(ActionFinishedData {
                            action_id,
                            status: "cancelled".to_owned(),
                            reason: Some("preempted".to_owned()),
                            summary: Value::Null,
                        });
                    }
                    res = timeout(wait_slice, recv_fut) => res,
                }
            } else {
                timeout(wait_slice, recv_fut).await
            };

            match step {
                Ok(Ok(ev)) => {
                    if ev.topic == "action.finished" {
                        let fin: ActionFinishedData =
                            serde_json::from_value(ev.data).unwrap_or_default();
                        if fin.action_id == action_id {
                            return Ok(fin);
                        }
                    }
                }
                Ok(Err(broadcast::error::RecvError::Lagged(_))) => continue,
                Ok(Err(broadcast::error::RecvError::Closed)) => {
                    return Err(L2Error::Disconnected("事件通道已关闭".into()));
                }
                Err(_) => continue,
            }
        }
    }

    pub async fn action_cancel_id(
        &self,
        action_id: &str,
        trace_id: Option<&str>,
    ) -> Result<Value, L2Error> {
        self.request(
            "action.cancel",
            json!({ "action_id": action_id }),
            trace_id,
            Duration::from_secs(3),
        )
        .await
    }

    pub async fn action_cancel_all(
        &self,
        preserve_local_autonomy: bool,
        trace_id: Option<&str>,
    ) -> Result<Value, L2Error> {
        self.request(
            "action.cancel",
            json!({
                "all": true,
                "preserve_local_autonomy": preserve_local_autonomy,
            }),
            trace_id,
            Duration::from_secs(3),
        )
        .await
    }
}

async fn run_connection_loop(
    shared: Arc<ClientShared>,
    endpoint: ParsedWsEndpoint,
    token_provider: Arc<dyn Fn() -> String + Send + Sync>,
    reconnect_base_ms: u64,
    ping_interval_ms: u64,
) {
    let mut backoff_ms = reconnect_base_ms.max(50);

    while !shared.shutdown.load(Ordering::Acquire) {
        shared.set_state(L2ConnState::Connecting);
        let token = token_provider();
        match connect_ws_client(&endpoint, &token).await {
            Ok((mut reader, mut writer)) => {
                backoff_ms = reconnect_base_ms.max(50);
                let (out_tx, mut out_rx) = mpsc::channel::<OutgoingWsCmd>(OUTBOUND_QUEUE_CAP);
                {
                    let mut g = shared.out_tx.lock().unwrap_or_else(|e| e.into_inner());
                    *g = Some(out_tx.clone());
                }
                shared.set_state(L2ConnState::Connected);
                tracing::debug!(host = %endpoint.host, port = endpoint.port, "L2 v2 WS connected");

                let missed_pongs = Arc::new(AtomicU64::new(0));
                let (reader_done_tx, mut reader_done_rx) = oneshot::channel::<()>();

                // Dedicated cancel-safe reader task: NEVER cancels `read_frame` mid-frame!
                let r_shared = Arc::clone(&shared);
                let r_out_tx = out_tx.clone();
                let r_missed = Arc::clone(&missed_pongs);
                let reader_handle = tokio::spawn(async move {
                    while !r_shared.shutdown.load(Ordering::Acquire) {
                        match reader.read_frame(MAX_WS_FRAME_BYTES).await {
                            Ok(WsFrame::Text(text)) => {
                                if let Ok(parsed) = parse_l2_frame(&text) {
                                    match parsed {
                                        L2IncomingFrame::Response(resp) => {
                                            let waiter = {
                                                let mut g = r_shared
                                                    .pending
                                                    .lock()
                                                    .unwrap_or_else(|e| e.into_inner());
                                                g.remove(&resp.id)
                                            };
                                            if let Some(tx) = waiter {
                                                let _ = tx.send(Ok(resp));
                                            }
                                        }
                                        L2IncomingFrame::Event(ev) => {
                                            let _ = r_shared.event_tx.send(ev);
                                        }
                                    }
                                }
                            }
                            Ok(WsFrame::Ping(payload)) => {
                                if r_out_tx.send(OutgoingWsCmd::Pong(payload)).await.is_err() {
                                    break;
                                }
                            }
                            Ok(WsFrame::Pong(_)) => {
                                r_missed.store(0, Ordering::Release);
                            }
                            Ok(WsFrame::Close) | Err(_) => {
                                break;
                            }
                        }
                    }
                    let _ = reader_done_tx.send(());
                });

                let mut ping_interval =
                    tokio::time::interval(Duration::from_millis(ping_interval_ms));
                ping_interval.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
                // Consume initial immediate tick
                ping_interval.tick().await;

                loop {
                    if shared.shutdown.load(Ordering::Acquire) {
                        let _ = writer.send_close().await;
                        break;
                    }
                    tokio::select! {
                        _ = &mut reader_done_rx => {
                            let _ = writer.send_close().await;
                            break;
                        }
                        cmd_opt = out_rx.recv() => {
                            match cmd_opt {
                                Some(OutgoingWsCmd::Text(text)) => {
                                    if writer.send_text(&text).await.is_err() {
                                        break;
                                    }
                                }
                                Some(OutgoingWsCmd::Pong(payload)) => {
                                    if writer.send_pong(&payload).await.is_err() {
                                        break;
                                    }
                                }
                                Some(OutgoingWsCmd::Close) | None => {
                                    let _ = writer.send_close().await;
                                    break;
                                }
                            }
                        }
                        _ = ping_interval.tick() => {
                            let missed = missed_pongs.fetch_add(1, Ordering::AcqRel);
                            if missed >= 2 {
                                let _ = writer.send_close().await;
                                break;
                            }
                            if writer.send_ping(b"silian-l2-ping").await.is_err() {
                                break;
                            }
                        }
                    }
                }
                reader_handle.abort();

                // Connection dropped: immediately clear out_tx, fail pending requests, and run self-healing hooks!
                {
                    let mut g = shared.out_tx.lock().unwrap_or_else(|e| e.into_inner());
                    *g = None;
                }
                shared.set_state(L2ConnState::Disconnected);
                shared.fail_all_pending("l2_disconnected");
                shared.fire_disconnect_hooks();
            }
            Err(_) => {
                shared.set_state(L2ConnState::Disconnected);
            }
        }

        if shared.shutdown.load(Ordering::Acquire) {
            break;
        }
        tokio::time::sleep(Duration::from_millis(backoff_ms)).await;
        backoff_ms = (backoff_ms.saturating_mul(2)).min(MAX_BACKOFF_MS);
    }
}

/// Classify a synchronous `action.start` response (`state != "running"`).
///
/// Java `WsV2Server.doneActionData` emits `{ "action_id", "state": "done", "summary": {...} }`
/// WITHOUT a top-level `"status"` key; synchronous failures are signaled inside `summary.state`
/// (`"failed" | "error" | "cancelled" | "canceled"`) or a non-empty `summary.error`.
pub fn classify_sync_done_data(action_id: String, data: &Value) -> ActionFinishedData {
    let summary = data.get("summary").cloned().unwrap_or_else(|| data.clone());
    let top_status = data
        .get("status")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let summary_state = summary
        .get("state")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_ascii_lowercase());
    let summary_error = summary
        .get("error")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let summary_reason = summary_error
        .or_else(|| {
            summary
                .get("stop_reason")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
        })
        .or_else(|| {
            summary
                .get("reason")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
        })
        .or_else(|| {
            summary
                .get("last_reason")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
        })
        .or_else(|| {
            summary
                .get("follow_error")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
        });

    let status = if let Some(s) = top_status {
        s.to_owned()
    } else if matches!(summary_state.as_deref(), Some("failed" | "error"))
        || summary_error.is_some()
    {
        "failed".to_owned()
    } else if matches!(summary_state.as_deref(), Some("cancelled" | "canceled")) {
        "cancelled".to_owned()
    } else {
        "ok".to_owned()
    };

    let reason = data
        .get("reason")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .or(summary_reason)
        .map(str::to_owned);

    ActionFinishedData {
        action_id,
        status,
        reason,
        summary,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rfc6455_accept_vector_matches_spec() {
        assert_eq!(
            websocket_accept("dGhlIHNhbXBsZSBub25jZQ=="),
            "s3pPLMBiTxaQ9kYGzzhZRbK+xOo="
        );
    }

    #[test]
    fn sync_done_detects_java_summary_failure_and_cancellation() {
        let failed = classify_sync_done_data(
            "act-7".into(),
            &json!({
                "action_id": "act-7",
                "state": "done",
                "summary": { "state": "failed", "error": "no_stand" }
            }),
        );
        assert_eq!(failed.status, "failed");
        assert_eq!(failed.reason.as_deref(), Some("no_stand"));

        let err_only = classify_sync_done_data(
            "act-8".into(),
            &json!({
                "action_id": "act-8",
                "state": "done",
                "summary": { "state": "idle", "error": "missing_item" }
            }),
        );
        assert_eq!(err_only.status, "failed");
        assert_eq!(err_only.reason.as_deref(), Some("missing_item"));

        let cancelled = classify_sync_done_data(
            "act-9".into(),
            &json!({
                "action_id": "act-9",
                "state": "done",
                "summary": { "state": "cancelled", "stop_reason": "preempted" }
            }),
        );
        assert_eq!(cancelled.status, "cancelled");
        assert_eq!(cancelled.reason.as_deref(), Some("preempted"));

        let ok = classify_sync_done_data(
            "act-10".into(),
            &json!({
                "action_id": "act-10",
                "state": "done",
                "summary": { "state": "idle", "error": null }
            }),
        );
        assert_eq!(ok.status, "ok");
        assert_eq!(ok.reason, None);
    }
}
