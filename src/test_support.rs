//! Reusable pure-Rust RFC 6455 `FakeL2WsServer` for offline tests.
//!
//! Zero extra external dependencies: speaks the exact L2 v2 WebSocket wire protocol
//! over `tokio::net::TcpListener`, with Bearer auth verification, programmable views/actions,
//! live event push (`action.progress`, `action.finished`, `game.chat`, `game.damage`, etc.),
//! and simulated disconnect/restart support.

use crate::ws_client::{
    MAX_WS_FRAME_BYTES, WsClientReader, WsClientWriter, WsFrame, websocket_accept,
};
use base64::{Engine, engine::general_purpose::STANDARD as BASE64};
use serde_json::{Value, json};
use std::{
    collections::BTreeMap,
    net::SocketAddr,
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering},
    },
    time::Duration,
};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::{TcpListener, TcpStream},
    sync::mpsc,
};

#[derive(Clone, Debug)]
pub struct RecordedL2Call {
    pub op: String,
    pub payload: Value,
}

#[derive(Clone, Debug)]
pub struct FakeL2State {
    pub expected_token: String,
    pub mode: String, // "multiplayer" | "singleplayer"
    pub player_name: String,
    pub dimension: String,
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub health: f64,
    pub max_health: f64,
    pub food: i32,
    pub held: String,
    pub inventory: Vec<(String, u32)>,
    pub stations_nearby: Vec<String>,
    pub raw_leak_in_held: Option<String>,
    pub navigate_fail_after: Option<usize>,
    pub navigate_calls_count: usize,
    pub action_delay_ms: u64,
    pub fail_action_once: Option<String>,
    pub fail_action_reason: String,
    pub sync_fail_action_once: Option<(String, String)>,
    pub disconnected_body: bool,
    pub auto_grant_on_action: BTreeMap<String, (String, u32)>,
    pub screenshot_b64: String,
    pub ignore_pings: bool,
}

impl Default for FakeL2State {
    fn default() -> Self {
        Self {
            expected_token: "SENTINEL_MC_TOKEN_99887766".to_owned(),
            mode: "multiplayer".to_owned(),
            player_name: "SilianBot".to_owned(),
            dimension: "minecraft:overworld".to_owned(),
            x: 123.4,
            y: 64.0,
            z: -88.5,
            health: 19.0,
            max_health: 20.0,
            food: 18,
            held: "minecraft:iron_pickaxe".to_owned(),
            inventory: vec![
                ("minecraft:oak_planks".to_owned(), 16),
                ("minecraft:coal".to_owned(), 8),
                ("minecraft:bread".to_owned(), 3),
            ],
            stations_nearby: vec!["minecraft:crafting_table".to_owned()],
            raw_leak_in_held: None,
            navigate_fail_after: None,
            navigate_calls_count: 0,
            action_delay_ms: 0,
            fail_action_once: None,
            fail_action_reason: "missing_crafting_table".to_owned(),
            sync_fail_action_once: None,
            disconnected_body: false,
            auto_grant_on_action: BTreeMap::new(),
            screenshot_b64: BASE64.encode(minimal_png_bytes()),
            ignore_pings: false,
        }
    }
}

/// Build a tiny valid 1x1 RGB PNG in pure Rust.
pub fn minimal_png_bytes() -> Vec<u8> {
    // Valid 1x1 red PNG (pre-encoded minimal bytes)
    vec![
        0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44,
        0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x02, 0x00, 0x00, 0x00, 0x90,
        0x77, 0x53, 0xDE, 0x00, 0x00, 0x00, 0x0C, 0x49, 0x44, 0x41, 0x54, 0x08, 0xD7, 0x63, 0xF8,
        0xCF, 0xC0, 0x00, 0x00, 0x03, 0x01, 0x01, 0x00, 0x18, 0xDD, 0x8D, 0xB0, 0x00, 0x00, 0x00,
        0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE, 0x42, 0x60, 0x82,
    ]
}

pub struct FakeL2WsServer {
    addr: SocketAddr,
    state: Arc<Mutex<FakeL2State>>,
    calls: Arc<Mutex<Vec<RecordedL2Call>>>,
    cancel_calls: Arc<Mutex<Vec<Value>>>,
    connections_accepted: Arc<AtomicUsize>,
    event_seq: Arc<AtomicU64>,
    push_tx: Arc<Mutex<Option<mpsc::UnboundedSender<String>>>>,
    force_drop_tx: Arc<Mutex<Option<mpsc::UnboundedSender<()>>>>,
    reject_accepts: Arc<AtomicBool>,
    shutdown: Arc<AtomicBool>,
    runtime: Arc<tokio::runtime::Runtime>,
}

impl FakeL2WsServer {
    pub fn start(initial_state: FakeL2State) -> Result<Self, String> {
        let rt = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .map_err(|e| format!("fake L2 tokio runtime failed: {e}"))?;
        let runtime = Arc::new(rt);
        let listener = runtime
            .block_on(TcpListener::bind("127.0.0.1:0"))
            .map_err(|e| format!("fake L2 bind failed: {e}"))?;
        let addr = listener
            .local_addr()
            .map_err(|e| format!("fake L2 local_addr failed: {e}"))?;

        let state = Arc::new(Mutex::new(initial_state));
        let calls = Arc::new(Mutex::new(Vec::new()));
        let cancel_calls = Arc::new(Mutex::new(Vec::new()));
        let connections_accepted = Arc::new(AtomicUsize::new(0));
        let event_seq = Arc::new(AtomicU64::new(1));
        let push_tx: Arc<Mutex<Option<mpsc::UnboundedSender<String>>>> = Arc::new(Mutex::new(None));
        let force_drop_tx: Arc<Mutex<Option<mpsc::UnboundedSender<()>>>> =
            Arc::new(Mutex::new(None));
        let reject_accepts = Arc::new(AtomicBool::new(false));
        let shutdown = Arc::new(AtomicBool::new(false));

        let bg_state = Arc::clone(&state);
        let bg_calls = Arc::clone(&calls);
        let bg_cancels = Arc::clone(&cancel_calls);
        let bg_conns = Arc::clone(&connections_accepted);
        let bg_seq = Arc::clone(&event_seq);
        let bg_push = Arc::clone(&push_tx);
        let bg_drop = Arc::clone(&force_drop_tx);
        let bg_reject = Arc::clone(&reject_accepts);
        let bg_shutdown = Arc::clone(&shutdown);

        runtime.spawn(async move {
            while !bg_shutdown.load(Ordering::Acquire) {
                match tokio::time::timeout(Duration::from_millis(50), listener.accept()).await {
                    Ok(Ok((stream, _))) => {
                        if bg_reject.load(Ordering::Acquire) {
                            drop(stream);
                            continue;
                        }
                        let st = Arc::clone(&bg_state);
                        let cl = Arc::clone(&bg_calls);
                        let cn = Arc::clone(&bg_cancels);
                        let co = Arc::clone(&bg_conns);
                        let sq = Arc::clone(&bg_seq);
                        let ps = Arc::clone(&bg_push);
                        let dr = Arc::clone(&bg_drop);
                        let sh = Arc::clone(&bg_shutdown);
                        tokio::spawn(async move {
                            handle_fake_conn(stream, st, cl, cn, co, sq, ps, dr, sh).await;
                        });
                    }
                    Ok(Err(_)) => break,
                    Err(_) => continue,
                }
            }
        });

        Ok(Self {
            addr,
            state,
            calls,
            cancel_calls,
            connections_accepted,
            event_seq,
            push_tx,
            force_drop_tx,
            reject_accepts,
            shutdown,
            runtime,
        })
    }

    pub fn ws_url(&self) -> String {
        format!("ws://{}/v2/ws", self.addr)
    }

    pub fn addr(&self) -> SocketAddr {
        self.addr
    }

    pub fn update_state(&self, f: impl FnOnce(&mut FakeL2State)) {
        let mut g = self.state.lock().unwrap_or_else(|e| e.into_inner());
        f(&mut g);
    }

    pub fn recorded_calls(&self) -> Vec<RecordedL2Call> {
        self.calls.lock().unwrap_or_else(|e| e.into_inner()).clone()
    }

    pub fn cancel_calls(&self) -> Vec<Value> {
        self.cancel_calls
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone()
    }

    pub fn connections_accepted(&self) -> usize {
        self.connections_accepted.load(Ordering::Acquire)
    }

    /// Push a server-initiated v2 event to the currently connected L1 client.
    pub fn push_event(&self, topic: &str, data: Value, ts_ms: i64) -> bool {
        let seq = self.event_seq.fetch_add(1, Ordering::Relaxed);
        let frame = json!({
            "v": 2,
            "kind": "event",
            "seq": seq,
            "ts_ms": ts_ms,
            "topic": topic,
            "data": data,
        });
        let Ok(text) = serde_json::to_string(&frame) else {
            return false;
        };
        let tx = self
            .push_tx
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        tx.is_some_and(|sender| sender.send(text).is_ok())
    }

    /// Forcefully drop the active client socket (and optionally pause accepting new connections).
    pub fn drop_active_connection(&self, pause_accepts: bool) {
        self.reject_accepts.store(pause_accepts, Ordering::Release);
        let tx = self
            .force_drop_tx
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(sender) = tx {
            let _ = sender.send(());
        }
    }

    pub fn resume_accepts(&self) {
        self.reject_accepts.store(false, Ordering::Release);
    }

    pub fn shutdown(&self) {
        self.shutdown.store(true, Ordering::Release);
        self.drop_active_connection(true);
    }
}

impl Drop for FakeL2WsServer {
    fn drop(&mut self) {
        self.shutdown();
        let _ = &self.runtime;
    }
}

#[allow(clippy::too_many_arguments)]
async fn handle_fake_conn(
    mut stream: TcpStream,
    state: Arc<Mutex<FakeL2State>>,
    calls: Arc<Mutex<Vec<RecordedL2Call>>>,
    cancel_calls: Arc<Mutex<Vec<Value>>>,
    connections_accepted: Arc<AtomicUsize>,
    event_seq: Arc<AtomicU64>,
    push_tx_slot: Arc<Mutex<Option<mpsc::UnboundedSender<String>>>>,
    drop_tx_slot: Arc<Mutex<Option<mpsc::UnboundedSender<()>>>>,
    shutdown: Arc<AtomicBool>,
) {
    let mut buf = Vec::with_capacity(1024);
    let header_end = loop {
        let mut tmp = [0u8; 1024];
        let Ok(Ok(n)) = tokio::time::timeout(Duration::from_secs(3), stream.read(&mut tmp)).await
        else {
            return;
        };
        if n == 0 {
            return;
        }
        if let Some(chunk) = tmp.get(..n) {
            buf.extend_from_slice(chunk);
        }
        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            break pos;
        }
    };
    let head = String::from_utf8_lossy(buf.get(..header_end).unwrap_or_default()).into_owned();
    let leftover = buf.get(header_end + 4..).unwrap_or_default().to_vec();
    let mut lines = head.split("\r\n");
    let _req_line = lines.next().unwrap_or("");
    let mut headers = BTreeMap::new();
    for line in lines {
        if let Some((k, v)) = line.split_once(':') {
            headers.insert(k.trim().to_ascii_lowercase(), v.trim().to_owned());
        }
    }

    let expected_token = state
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .expected_token
        .clone();
    if !expected_token.is_empty() {
        let ok = headers
            .get("authorization")
            .and_then(|v| v.strip_prefix("Bearer "))
            .is_some_and(|tok| tok == expected_token);
        if !ok {
            let resp =
                "HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            let _ = stream.write_all(resp.as_bytes()).await;
            let _ = stream.shutdown().await;
            return;
        }
    }

    let Some(ws_key) = headers.get("sec-websocket-key") else {
        return;
    };
    let accept = websocket_accept(ws_key);
    let resp = format!(
        "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: {accept}\r\n\r\n"
    );
    if stream.write_all(resp.as_bytes()).await.is_err() {
        return;
    }

    connections_accepted.fetch_add(1, Ordering::SeqCst);

    let (read_half, write_half) = tokio::io::split(stream);
    let mut reader = WsClientReader::new(read_half, leftover);
    let mut writer = WsClientWriter::new(write_half, false);

    let (ptx, mut prx) = mpsc::unbounded_channel::<String>();
    let (dtx, mut drx) = mpsc::unbounded_channel::<()>();
    {
        let mut g = push_tx_slot.lock().unwrap_or_else(|e| e.into_inner());
        *g = Some(ptx.clone());
    }
    {
        let mut g = drop_tx_slot.lock().unwrap_or_else(|e| e.into_inner());
        *g = Some(dtx);
    }

    let action_seq = Arc::new(AtomicU64::new(1));
    let (pong_tx, mut pong_rx) = mpsc::unbounded_channel::<Vec<u8>>();
    let (reader_done_tx, mut reader_done_rx) = tokio::sync::oneshot::channel::<()>();

    let r_state = Arc::clone(&state);
    let r_calls = Arc::clone(&calls);
    let r_cancels = Arc::clone(&cancel_calls);
    let r_act_seq = Arc::clone(&action_seq);
    let r_ev_seq = Arc::clone(&event_seq);
    let r_ptx = ptx.clone();
    let r_shutdown = Arc::clone(&shutdown);

    let reader_handle = tokio::spawn(async move {
        while !r_shutdown.load(Ordering::Acquire) {
            match reader.read_frame(MAX_WS_FRAME_BYTES).await {
                Ok(WsFrame::Text(txt)) => {
                    let Ok(req_val) = serde_json::from_str::<Value>(&txt) else {
                        continue;
                    };
                    let id = req_val
                        .get("id")
                        .and_then(Value::as_str)
                        .unwrap_or("")
                        .to_owned();
                    let op = req_val
                        .get("op")
                        .and_then(Value::as_str)
                        .unwrap_or("")
                        .to_owned();
                    let payload = req_val.get("payload").cloned().unwrap_or_else(|| json!({}));
                    {
                        let mut g = r_calls.lock().unwrap_or_else(|e| e.into_inner());
                        g.push(RecordedL2Call {
                            op: op.clone(),
                            payload: payload.clone(),
                        });
                    }
                    if op == "action.cancel" {
                        let mut g = r_cancels.lock().unwrap_or_else(|e| e.into_inner());
                        g.push(payload.clone());
                    }
                    let (resp_val, deferred_event) = process_fake_l2_request(
                        &id, &op, &payload, &r_state, &r_act_seq, &r_ev_seq,
                    );
                    if let Ok(encoded) = serde_json::to_string(&resp_val)
                        && r_ptx.send(encoded).is_err()
                    {
                        break;
                    }
                    if let Some((delay_ms, ev_val)) = deferred_event {
                        let ptx_bg = r_ptx.clone();
                        tokio::spawn(async move {
                            if delay_ms > 0 {
                                tokio::time::sleep(Duration::from_millis(delay_ms)).await;
                            }
                            if let Ok(s) = serde_json::to_string(&ev_val) {
                                let _ = ptx_bg.send(s);
                            }
                        });
                    }
                }
                Ok(WsFrame::Ping(p)) => {
                    let ignore = r_state
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .ignore_pings;
                    if !ignore && pong_tx.send(p).is_err() {
                        break;
                    }
                }
                Ok(WsFrame::Pong(_)) => {}
                Ok(WsFrame::Close) | Err(_) => break,
            }
        }
        let _ = reader_done_tx.send(());
    });

    loop {
        if shutdown.load(Ordering::Acquire) {
            let _ = writer.send_close().await;
            break;
        }
        tokio::select! {
            _ = drx.recv() => {
                let _ = writer.send_close().await;
                break;
            }
            _ = &mut reader_done_rx => {
                let _ = writer.send_close().await;
                break;
            }
            Some(outbound) = prx.recv() => {
                if writer.send_text(&outbound).await.is_err() {
                    break;
                }
            }
            Some(pong) = pong_rx.recv() => {
                if writer.send_pong(&pong).await.is_err() {
                    break;
                }
            }
        }
    }
    reader_handle.abort();
}

fn fake_err(id: &str, code: &str, detail: &str) -> (Value, Option<(u64, Value)>) {
    (
        json!({
            "v": 2, "kind": "res", "id": id, "ok": false,
            "error": { "code": code, "retryable": false, "detail": detail }
        }),
        None,
    )
}

fn require_exact_i64(obj: &Value, key: &str) -> Result<i64, String> {
    let Some(v) = obj.get(key) else {
        return Err(format!("{key} is required"));
    };
    if let Some(n) = v.as_i64() {
        return Ok(n);
    }
    Err(format!("{key} must be an integer"))
}

fn require_valid_mc_id(obj: &Value, key: &str) -> Result<String, String> {
    let Some(s) = obj.get(key).and_then(Value::as_str) else {
        return Err(format!("{key} must be a string"));
    };
    if !crate::l2_protocol::is_valid_mc_resource_id(s) {
        return Err(format!("{key} must be a namespace:path resource id: {s}"));
    }
    Ok(s.to_owned())
}

const STRICT_QUERY_FIELDS: &[&str] = &[
    "views",
    "scene_radius",
    "reach",
    "drops",
    "stand",
    "stations",
    "place",
    "pickup_candidates",
    "farm",
    "trade",
    "ores",
    "vehicle",
    "elytra",
    "landmark",
    "screenshot",
];

const STRICT_COMBAT_FIELDS: &[&str] = &[
    "action",
    "mode",
    "duration_ms",
    "radius",
    "retreat_health",
    "weapon",
    "shield",
    "opponent",
    "opponent_name",
    "owner_authorized",
    "style",
    "loadout",
    "output_mode",
    "target_profile",
    "weapon_item",
    "revenge",
];

#[allow(clippy::too_many_lines)]
fn process_fake_l2_request(
    id: &str,
    op: &str,
    payload: &Value,
    state_lock: &Arc<Mutex<FakeL2State>>,
    action_seq: &Arc<AtomicU64>,
    event_seq: &Arc<AtomicU64>,
) -> (Value, Option<(u64, Value)>) {
    let mut st = state_lock.lock().unwrap_or_else(|e| e.into_inner());
    match op {
        "ping" => (
            json!({ "v": 2, "kind": "res", "id": id, "ok": true, "data": { "pong": true } }),
            None,
        ),
        "query" => {
            if let Some(map) = payload.as_object() {
                for key in map.keys() {
                    if !STRICT_QUERY_FIELDS.contains(&key.as_str()) {
                        return fake_err(
                            id,
                            "invalid_fields",
                            &format!("Unsupported field in query payload: {key}"),
                        );
                    }
                }
            }
            let views_req = payload
                .get("views")
                .and_then(Value::as_array)
                .cloned()
                .unwrap_or_default();
            let wants = |name: &str| {
                views_req.is_empty() || views_req.iter().any(|v| v.as_str() == Some(name))
            };

            let bx = st.x.floor() as i64;
            let by = st.y.floor() as i64;
            let bz = st.z.floor() as i64;
            let mut data_map = serde_json::Map::new();

            if wants("body") {
                if st.disconnected_body {
                    data_map.insert(
                        "body".into(),
                        json!({
                            "connection_state": "disconnected",
                            "player_present": false,
                            "player_name": Value::Null,
                            "player_uuid": Value::Null,
                            "server": Value::Null,
                            "dimension": Value::Null,
                            "x": Value::Null,
                            "y": Value::Null,
                            "z": Value::Null,
                            "yaw": Value::Null,
                            "pitch": Value::Null,
                            "health": Value::Null,
                            "food": Value::Null,
                            "mode": "title"
                        }),
                    );
                } else {
                    // Exact Java ClientStatus.toJson() shape (omits `held`, `max_health`, `on_ground`)
                    data_map.insert(
                        "body".into(),
                        json!({
                            "connection_state": "in_world",
                            "player_present": true,
                            "player_name": st.player_name,
                            "dimension": st.dimension,
                            "x": st.x,
                            "y": st.y,
                            "z": st.z,
                            "yaw": 0.0,
                            "pitch": 0.0,
                            "health": st.health,
                            "food": st.food,
                            "mode": st.mode,
                            "paused": false
                        }),
                    );
                }
            }
            if wants("world") {
                data_map.insert(
                    "world".into(),
                    json!({
                        "state": "loaded",
                        "mode": st.mode,
                        "id": "demo",
                        "name": "DemoWorld",
                        "player_present": !st.disconnected_body,
                        "paused": false,
                        "error": Value::Null,
                        "elapsed_ms": 120,
                        "timed_out": false
                    }),
                );
            }
            if wants("observation") {
                let online = if st.mode == "singleplayer" {
                    json!([{ "name": st.player_name, "uuid": "00000000-0000-0000-0000-000000000001" }])
                } else {
                    json!([
                        { "name": st.player_name, "uuid": "00000000-0000-0000-0000-000000000001" },
                        { "name": "DemoOwner", "uuid": "00000000-0000-0000-0000-000000000002" }
                    ])
                };
                data_map.insert(
                    "observation".into(),
                    json!({
                        "nearby_players": [],
                        "selected_item": { "id": st.held, "count": 1 },
                        "time_of_day": 6000,
                        "dimension": st.dimension,
                        "online_players": online,
                        "truncated": false
                    }),
                );
            }
            if wants("inventory") {
                let items: Vec<Value> = st
                    .inventory
                    .iter()
                    .map(|(item_id, count)| json!({ "id": item_id, "count": count }))
                    .collect();
                let free_slots = 36usize.saturating_sub(items.len());
                let held_id = st
                    .raw_leak_in_held
                    .clone()
                    .unwrap_or_else(|| st.held.clone());
                let held_obj = if held_id.is_empty() {
                    Value::Null
                } else {
                    json!({
                        "id": held_id,
                        "count": 1,
                        "max_stack_size": 1,
                        "slot": 0,
                        "section": "hotbar",
                        "empty": false
                    })
                };
                data_map.insert(
                    "inventory".into(),
                    json!({
                        "items": items,
                        "selected_slot": 0,
                        "free_slots": free_slots,
                        "held": held_obj
                    }),
                );
            }
            if wants("scene") {
                data_map.insert(
                    "scene".into(),
                    json!({
                        "dimension": st.dimension,
                        "biome": "minecraft:plains",
                        "time_of_day": 6000,
                        "weather": "clear",
                        "blocks": [
                            {
                                "id": "minecraft:oak_log",
                                "category": "log",
                                "count": 1,
                                "nearest": { "x": bx + 4, "y": by, "z": bz + 2 },
                                "points": [{ "x": bx + 4, "y": by, "z": bz + 2 }]
                            },
                            {
                                "id": "minecraft:iron_ore",
                                "category": "ore",
                                "count": 1,
                                "nearest": { "x": bx + 6, "y": by - 1, "z": bz - 3 },
                                "points": [{ "x": bx + 6, "y": by - 1, "z": bz - 3 }]
                            }
                        ],
                        "hazards": [],
                        "candidates": [],
                        "entities": [
                            { "type": "minecraft:sheep", "category": "passive", "distance": 5.1, "x": st.x + 5.0, "y": st.y, "z": st.z + 1.0 }
                        ]
                    }),
                );
            }
            if wants("stations") {
                let list: Vec<Value> = st
                    .stations_nearby
                    .iter()
                    .map(|s| {
                        json!({
                            "type": s,
                            "x": bx + 2,
                            "y": by,
                            "z": bz + 1,
                            "distance": 2.2,
                            "in_range": true,
                            "has_los": true,
                            "usable": true,
                            "stand": { "x": bx + 1, "y": by, "z": bz + 1 },
                            "face": "up",
                            "returnable": true,
                            "blocked_reason": Value::Null
                        })
                    })
                    .collect();
                data_map.insert(
                    "stations".into(),
                    json!({ "radius": 12.0, "stations": list, "truncated": false }),
                );
            }
            if wants("drops") {
                data_map.insert(
                    "drops".into(),
                    json!({
                        "radius": 6.0,
                        "filter": Value::Null,
                        "items": [{
                            "id": "minecraft:oak_log",
                            "count": 2,
                            "x": st.x + 1.0,
                            "y": st.y,
                            "z": st.z,
                            "stand": { "x": bx + 1, "y": by, "z": bz },
                            "distance": 1.0
                        }],
                        "truncated": false
                    }),
                );
            }
            if wants("stand") {
                let Some(stand_req) = payload.get("stand").filter(|v| v.is_object()) else {
                    return fake_err(id, "invalid_fields", "views.stand requires stand object");
                };
                let (Ok(tx), Ok(ty), Ok(tz)) = (
                    require_exact_i64(stand_req, "x"),
                    require_exact_i64(stand_req, "y"),
                    require_exact_i64(stand_req, "z"),
                ) else {
                    return fake_err(id, "invalid_field", "stand x/y/z must be exact integers");
                };
                data_map.insert(
                    "stand".into(),
                    json!({
                        "stand": { "x": tx, "y": ty, "z": tz },
                        "distance": 1.0,
                        "returnable": true,
                        "path_length": 2,
                        "truncated": false,
                        "error": Value::Null
                    }),
                );
            }
            if wants("place") {
                let Some(place_req) = payload.get("place").filter(|v| v.is_object()) else {
                    return fake_err(id, "invalid_fields", "views.place requires place object");
                };
                let Ok(block) = require_valid_mc_id(place_req, "block") else {
                    return fake_err(id, "invalid_block", "place.block must be namespace:path");
                };
                let Some(dir) = place_req.get("direction").and_then(Value::as_str) else {
                    return fake_err(id, "invalid_direction", "place.direction is required");
                };
                if !matches!(dir, "front" | "back" | "left" | "right") {
                    return fake_err(
                        id,
                        "invalid_direction",
                        "direction must be front, back, left or right",
                    );
                }
                data_map.insert(
                    "place".into(),
                    json!({
                        "block": block,
                        "direction": dir,
                        "reach": 4.5,
                        "hotbar": Value::Null,
                        "candidates": [{
                            "x": bx + 1,
                            "y": by,
                            "z": bz,
                            "target": { "x": bx + 1, "y": by, "z": bz },
                            "face": "up",
                            "support": { "x": bx + 1, "y": by - 1, "z": bz },
                            "stand": { "x": bx, "y": by, "z": bz },
                            "distance": 1.5,
                            "has_los": true,
                            "reason": Value::Null
                        }],
                        "truncated": false
                    }),
                );
            }
            if wants("pickup_candidates") {
                data_map.insert(
                    "pickup_candidates".into(),
                    json!({
                        "items": [{ "id": "minecraft:oak_log", "count": 2, "x": st.x + 1.0, "y": st.y, "z": st.z }]
                    }),
                );
            }
            if wants("ores") {
                data_map.insert(
                    "ores".into(),
                    json!({
                        "radius": 8.0,
                        "height": 6,
                        "limit": 4,
                        "matched": 1,
                        "truncated": false,
                        "items": [{
                            "id": "minecraft:iron_ore",
                            "x": bx + 5,
                            "y": by - 1,
                            "z": bz - 2,
                            "distance": 5.5,
                            "exposed": true,
                            "face": "north",
                            "stand": { "x": bx + 4, "y": by - 1, "z": bz - 2 },
                            "reach": 1.5,
                            "los": true,
                            "hazard": Value::Null,
                            "reason": "ok",
                            "safe": true
                        }]
                    }),
                );
            }
            if wants("farm") {
                data_map.insert(
                    "farm".into(),
                    json!({
                        "radius": 6.0,
                        "crops": [{
                            "x": bx + 2,
                            "y": by,
                            "z": bz + 2,
                            "block": "minecraft:wheat",
                            "age": 7,
                            "max_age": 7,
                            "growth": 1.0,
                            "ready": true,
                            "reason": Value::Null,
                            "bonemeal": false
                        }],
                        "soil": [{
                            "x": bx + 3,
                            "y": by - 1,
                            "z": bz + 2,
                            "block": "minecraft:farmland",
                            "moisture": 7,
                            "hydrated": true,
                            "crop": Value::Null
                        }],
                        "water": [],
                        "animals": [
                            { "entity_id": 42, "type": "minecraft:cow", "breedable": true, "can_feed": true },
                            { "entity_id": 43, "type": "minecraft:sheep", "breedable": true, "can_feed": true }
                        ],
                        "light": { "level": 15, "sky": 15, "block": 0 },
                        "ready": 4,
                        "reason": Value::Null,
                        "truncated": false
                    }),
                );
            }
            if wants("container") {
                data_map.insert(
                    "container".into(),
                    json!({ "open": false, "nearby_chests": 1 }),
                );
            }
            if wants("trade") {
                data_map.insert(
                    "trade".into(),
                    json!({ "open": false, "nearby_merchants": 1 }),
                );
            }
            if wants("vehicle") {
                data_map.insert(
                    "vehicle".into(),
                    json!({
                        "available": true,
                        "reason": Value::Null,
                        "mounted": false,
                        "nearby": [{
                            "entity_id": 77,
                            "type": "minecraft:boat",
                            "kind": "boat",
                            "supported": true,
                            "rideable": true,
                            "occupied": false,
                            "distance": 2.0,
                            "in_reach": true,
                            "controllable": true
                        }],
                        "state": "idle"
                    }),
                );
            }
            if wants("elytra") {
                data_map.insert(
                    "elytra".into(),
                    json!({ "equipped": false, "gliding": false }),
                );
            }
            if wants("landmark") {
                data_map.insert(
                    "landmark".into(),
                    json!({ "radius": 32.0, "max": 8, "matched": 0, "landmarks": [] }),
                );
            }
            if payload.get("screenshot").is_some() {
                data_map.insert(
                    "screenshot".into(),
                    json!({
                        "data_base64": st.screenshot_b64,
                        "mime_type": "image/png"
                    }),
                );
            }
            (
                json!({ "v": 2, "kind": "res", "id": id, "ok": true, "data": Value::Object(data_map) }),
                None,
            )
        }
        "action.cancel" => (
            json!({ "v": 2, "kind": "res", "id": id, "ok": true, "data": { "cancelled": true } }),
            None,
        ),
        "action.start" => {
            let action = payload
                .get("action")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_owned();

            // Strict Java WsV2Server.java payload validation!
            match action.as_str() {
                "look" => {
                    let yaw = payload
                        .get("yaw_delta")
                        .and_then(Value::as_f64)
                        .unwrap_or(0.0)
                        .abs();
                    let pitch = payload
                        .get("pitch_delta")
                        .and_then(Value::as_f64)
                        .unwrap_or(0.0)
                        .abs();
                    if yaw > 15.0 || pitch > 15.0 {
                        return fake_err(id, "invalid_look", "Look deltas exceed +/-15");
                    }
                    let act_id = format!("act-{}", action_seq.fetch_add(1, Ordering::Relaxed));
                    return (
                        json!({
                            "v": 2, "kind": "res", "id": id, "ok": true,
                            "data": { "action_id": act_id, "state": "done", "summary": { "connection_state": "in_world" } }
                        }),
                        None,
                    );
                }
                "chat" => {
                    let msg = payload.get("message").and_then(Value::as_str).unwrap_or("");
                    if msg.trim().is_empty()
                        || msg.chars().count() > 128
                        || msg.trim_start().starts_with('/')
                    {
                        return fake_err(id, "invalid_chat", "Invalid chat message");
                    }
                    let act_id = format!("act-{}", action_seq.fetch_add(1, Ordering::Relaxed));
                    return (
                        json!({
                            "v": 2, "kind": "res", "id": id, "ok": true,
                            "data": { "action_id": act_id, "state": "done", "summary": { "connection_state": "in_world" } }
                        }),
                        None,
                    );
                }
                "equip" => {
                    let Ok(item) = require_valid_mc_id(payload, "item") else {
                        return fake_err(id, "invalid_item", "equip.item must be namespace:path");
                    };
                    st.held = item;
                    let act_id = format!("act-{}", action_seq.fetch_add(1, Ordering::Relaxed));
                    return (
                        json!({
                            "v": 2, "kind": "res", "id": id, "ok": true,
                            "data": { "action_id": act_id, "state": "done", "summary": { "state": "idle", "error": Value::Null } }
                        }),
                        None,
                    );
                }
                "navigate" => {
                    let kind = payload
                        .get("kind")
                        .and_then(Value::as_str)
                        .unwrap_or("point");
                    if !matches!(kind, "point" | "tree") {
                        return fake_err(
                            id,
                            "invalid_navigation_kind",
                            "kind must be tree or point",
                        );
                    }
                    if kind == "point"
                        && (require_exact_i64(payload, "x").is_err()
                            || require_exact_i64(payload, "y").is_err()
                            || require_exact_i64(payload, "z").is_err())
                    {
                        return fake_err(
                            id,
                            "invalid_field",
                            "navigate point x/y/z must be exact integers",
                        );
                    }
                }
                "break" => {
                    if require_valid_mc_id(payload, "block").is_err() {
                        return fake_err(id, "invalid_block", "break.block must be namespace:path");
                    }
                    if require_exact_i64(payload, "x").is_err()
                        || require_exact_i64(payload, "y").is_err()
                        || require_exact_i64(payload, "z").is_err()
                    {
                        return fake_err(id, "invalid_field", "break x/y/z must be exact integers");
                    }
                }
                "place" => {
                    if require_valid_mc_id(payload, "block").is_err() {
                        return fake_err(id, "invalid_block", "place.block must be namespace:path");
                    }
                    if require_exact_i64(payload, "x").is_err()
                        || require_exact_i64(payload, "y").is_err()
                        || require_exact_i64(payload, "z").is_err()
                    {
                        return fake_err(id, "invalid_field", "place x/y/z must be exact integers");
                    }
                }
                "pickup" => {
                    if payload.get("target").is_some() {
                        return fake_err(id, "invalid_fields", "pickup does not accept target");
                    }
                    if let Some(f) = payload.get("filter")
                        && !f.is_null()
                        && require_valid_mc_id(payload, "filter").is_err()
                    {
                        return fake_err(
                            id,
                            "invalid_filter",
                            "pickup.filter must be namespace:path",
                        );
                    }
                }
                "use_item" => {
                    if payload.get("slot").is_some() && payload.get("item").is_some() {
                        return fake_err(
                            id,
                            "invalid_fields",
                            "slot and item are mutually exclusive",
                        );
                    }
                    if let Some(it) = payload.get("item")
                        && !it.is_null()
                        && require_valid_mc_id(payload, "item").is_err()
                    {
                        return fake_err(
                            id,
                            "invalid_item",
                            "use_item.item must be namespace:path",
                        );
                    }
                }
                "craft" => {
                    if require_valid_mc_id(payload, "item").is_err() {
                        return fake_err(id, "invalid_item", "craft.item must be namespace:path");
                    }
                }
                "smelt" => {
                    if require_valid_mc_id(payload, "item").is_err() {
                        return fake_err(id, "invalid_item", "smelt.item must be namespace:path");
                    }
                    if payload.get("fuel").is_some()
                        && require_valid_mc_id(payload, "fuel").is_err()
                    {
                        return fake_err(id, "invalid_item", "smelt.fuel must be namespace:path");
                    }
                }
                "mine_tunnel_plan" => {
                    let Some(dir) = payload.get("direction").and_then(Value::as_str) else {
                        return fake_err(id, "invalid_direction", "direction is required");
                    };
                    if !matches!(dir, "north" | "south" | "east" | "west") {
                        return fake_err(
                            id,
                            "invalid_direction",
                            "direction must be north/south/east/west",
                        );
                    }
                    let Ok(len) = require_exact_i64(payload, "length") else {
                        return fake_err(id, "invalid_length", "length must be an integer");
                    };
                    if !(1..=32).contains(&len) {
                        return fake_err(id, "invalid_length", "length must be between 1 and 32");
                    }
                }
                "farm" => {
                    let Some(mode) = payload.get("mode").and_then(Value::as_str) else {
                        return fake_err(id, "invalid_fields", "farm requires mode");
                    };
                    match mode {
                        "harvest" | "bonemeal" => {
                            if require_exact_i64(payload, "x").is_err()
                                || require_exact_i64(payload, "y").is_err()
                                || require_exact_i64(payload, "z").is_err()
                            {
                                return fake_err(id, "invalid_field", "farm x/y/z required");
                            }
                        }
                        "plant" => {
                            if require_valid_mc_id(payload, "seed").is_err()
                                || require_exact_i64(payload, "x").is_err()
                                || require_exact_i64(payload, "y").is_err()
                                || require_exact_i64(payload, "z").is_err()
                            {
                                return fake_err(
                                    id,
                                    "invalid_seed",
                                    "farm plant requires seed+xyz",
                                );
                            }
                        }
                        "till" => {
                            if require_valid_mc_id(payload, "hoe").is_err()
                                || require_exact_i64(payload, "x").is_err()
                                || require_exact_i64(payload, "y").is_err()
                                || require_exact_i64(payload, "z").is_err()
                            {
                                return fake_err(id, "invalid_item", "farm till requires hoe+xyz");
                            }
                        }
                        "feed" => {
                            if require_exact_i64(payload, "entity_id").is_err()
                                || require_valid_mc_id(payload, "item").is_err()
                            {
                                return fake_err(
                                    id,
                                    "invalid_entity",
                                    "farm feed requires entity_id+item",
                                );
                            }
                        }
                        "stop" => {}
                        _ => return fake_err(id, "invalid_mode", "unsupported farm mode"),
                    }
                }
                "container" => {
                    let Some(mode) = payload.get("mode").and_then(Value::as_str) else {
                        return fake_err(id, "invalid_fields", "container requires mode");
                    };
                    if matches!(mode, "deposit" | "withdraw" | "transfer") {
                        if require_valid_mc_id(payload, "item").is_err() {
                            return fake_err(id, "invalid_item", "container transfer needs item");
                        }
                        if mode == "transfer"
                            && (payload.get("src").and_then(Value::as_str).is_none()
                                || payload.get("dst").and_then(Value::as_str).is_none())
                        {
                            return fake_err(id, "invalid_range", "transfer needs src and dst");
                        }
                    } else if !matches!(mode, "open" | "close" | "stop" | "click" | "shift_click") {
                        return fake_err(id, "invalid_mode", "unsupported container mode");
                    }
                }
                "trade" => {
                    let Some(mode) = payload.get("mode").and_then(Value::as_str) else {
                        return fake_err(id, "invalid_fields", "trade requires mode");
                    };
                    if payload.get("offer_index").is_some() {
                        return fake_err(id, "invalid_fields", "use offer, not offer_index");
                    }
                    if mode == "select" && require_exact_i64(payload, "offer").is_err() {
                        return fake_err(
                            id,
                            "invalid_offer",
                            "trade select requires integer offer",
                        );
                    }
                    if !matches!(mode, "open" | "select" | "trade" | "close") {
                        return fake_err(id, "invalid_mode", "unsupported trade mode");
                    }
                }
                "vehicle" => {
                    let Some(mode) = payload.get("mode").and_then(Value::as_str) else {
                        return fake_err(id, "invalid_fields", "vehicle requires mode");
                    };
                    match mode {
                        "mount" => {
                            if require_exact_i64(payload, "entity_id").is_err() {
                                return fake_err(
                                    id,
                                    "invalid_entity_id",
                                    "vehicle mount needs entity_id",
                                );
                            }
                        }
                        "control" => {
                            let Ok(dur) = require_exact_i64(payload, "duration_ms") else {
                                return fake_err(
                                    id,
                                    "invalid_field",
                                    "vehicle control needs duration_ms",
                                );
                            };
                            if !(100..=5_000).contains(&dur) {
                                return fake_err(
                                    id,
                                    "invalid_duration_ms",
                                    "duration_ms out of range",
                                );
                            }
                        }
                        "dismount" | "stop" => {}
                        _ => return fake_err(id, "invalid_mode", "unsupported vehicle mode"),
                    }
                }
                "elytra" => {
                    let Some(mode) = payload.get("mode").and_then(Value::as_str) else {
                        return fake_err(id, "invalid_fields", "elytra requires mode");
                    };
                    match mode {
                        "glide" => {
                            let Ok(dur) = require_exact_i64(payload, "duration_ms") else {
                                return fake_err(
                                    id,
                                    "invalid_field",
                                    "elytra glide needs duration_ms",
                                );
                            };
                            if !(100..=5_000).contains(&dur) {
                                return fake_err(
                                    id,
                                    "invalid_duration_ms",
                                    "duration_ms out of range",
                                );
                            }
                            if payload.get("pitch").is_none() && payload.get("yaw_delta").is_none()
                            {
                                return fake_err(
                                    id,
                                    "invalid_control",
                                    "glide requires pitch or yaw_delta",
                                );
                            }
                        }
                        "equip" | "takeoff" | "boost" | "land" | "stop" => {}
                        _ => return fake_err(id, "invalid_mode", "unsupported elytra mode"),
                    }
                }
                "attack" => {
                    if let Some(map) = payload.as_object() {
                        for key in map.keys() {
                            if !STRICT_COMBAT_FIELDS.contains(&key.as_str()) {
                                return fake_err(
                                    id,
                                    "invalid_fields",
                                    &format!("Unsupported field in attack payload: {key}"),
                                );
                            }
                        }
                    }
                    let mode = payload.get("mode").and_then(Value::as_str).unwrap_or("pve");
                    if !matches!(mode, "pve" | "duel") {
                        return fake_err(id, "invalid_mode", "attack mode must be pve or duel");
                    }
                    if let Some(dur) = payload.get("duration_ms")
                        && dur.as_i64().is_none()
                    {
                        return fake_err(id, "invalid_duration", "duration_ms must be integer");
                    }
                    if mode == "duel"
                        && payload.get("opponent").is_none()
                        && payload.get("opponent_name").is_none()
                    {
                        return fake_err(id, "invalid_opponent", "duel requires opponent_name");
                    }
                }
                "follow" => {
                    if payload.get("player").is_some() {
                        return fake_err(id, "invalid_fields", "use player_name, not player");
                    }
                    let name = payload
                        .get("player_name")
                        .and_then(Value::as_str)
                        .unwrap_or("");
                    if name.trim().is_empty() {
                        return fake_err(id, "invalid_follow_target", "player_name is required");
                    }
                }
                "world_open" => {
                    if payload.get("world_name").is_some() {
                        return fake_err(id, "invalid_fields", "use world, not world_name");
                    }
                }
                _ => {
                    return fake_err(
                        id,
                        "unknown_action",
                        &format!("Unsupported action: {action}"),
                    );
                }
            }

            // Simulate Java synchronous `state: "done"` failure WITHOUT top-level `"status"`
            if let Some((fail_act, fail_err)) = st.sync_fail_action_once.clone()
                && fail_act == action
            {
                st.sync_fail_action_once = None;
                let act_id = format!("act-{}", action_seq.fetch_add(1, Ordering::Relaxed));
                return (
                    json!({
                        "v": 2, "kind": "res", "id": id, "ok": true,
                        "data": {
                            "action_id": act_id,
                            "state": "done",
                            "summary": { "state": "failed", "error": fail_err }
                        }
                    }),
                    None,
                );
            }

            // Simulate configurable one-shot async failure (e.g. RK-13 on_fail recovery test)
            if st.fail_action_once.as_deref() == Some(action.as_str()) {
                st.fail_action_once = None;
                let act_id = format!("act-{}", action_seq.fetch_add(1, Ordering::Relaxed));
                let seq = event_seq.fetch_add(1, Ordering::Relaxed);
                let reason = st.fail_action_reason.clone();
                return (
                    json!({
                        "v": 2, "kind": "res", "id": id, "ok": true,
                        "data": { "action_id": act_id, "state": "running" }
                    }),
                    Some((
                        10,
                        json!({
                            "v": 2, "kind": "event", "seq": seq, "ts_ms": 1_764_600_000_000i64,
                            "topic": "action.finished",
                            "data": {
                                "action_id": act_id,
                                "action": action,
                                "status": "failed",
                                "reason": reason,
                                "summary": { "detail": "step failed" }
                            }
                        }),
                    )),
                );
            }

            if action == "navigate" {
                st.navigate_calls_count += 1;
                if let Some(limit) = st.navigate_fail_after
                    && st.navigate_calls_count > limit
                {
                    let act_id = format!("act-{}", action_seq.fetch_add(1, Ordering::Relaxed));
                    let seq = event_seq.fetch_add(1, Ordering::Relaxed);
                    return (
                        json!({
                            "v": 2, "kind": "res", "id": id, "ok": true,
                            "data": { "action_id": act_id, "state": "running" }
                        }),
                        Some((
                            10,
                            json!({
                                "v": 2, "kind": "event", "seq": seq, "ts_ms": 1_764_600_000_000i64,
                                "topic": "action.finished",
                                "data": {
                                    "action_id": act_id,
                                    "action": action,
                                    "status": "failed",
                                    "reason": "path_blocked",
                                    "summary": { "message": "前方路径受阻" }
                                }
                            }),
                        )),
                    );
                }
                if let (Some(tx), Some(ty), Some(tz)) = (
                    payload.get("x").and_then(Value::as_i64),
                    payload.get("y").and_then(Value::as_i64),
                    payload.get("z").and_then(Value::as_i64),
                ) {
                    st.x = tx as f64;
                    st.y = ty as f64;
                    st.z = tz as f64;
                } else {
                    st.x += 12.0;
                }
            }

            if let Some((grant_id, grant_cnt)) = st.auto_grant_on_action.get(&action).cloned() {
                if let Some(existing) = st.inventory.iter_mut().find(|(k, _)| k == &grant_id) {
                    existing.1 = existing.1.saturating_add(grant_cnt);
                } else {
                    st.inventory.push((grant_id, grant_cnt));
                }
            }

            if action == "use_item" && st.food < 20 {
                st.food = (st.food + 4).min(20);
                st.health = (st.health + 2.0).min(st.max_health);
            }

            let act_id = format!("act-{}", action_seq.fetch_add(1, Ordering::Relaxed));
            let seq = event_seq.fetch_add(1, Ordering::Relaxed);
            let delay = st.action_delay_ms;
            (
                json!({
                    "v": 2, "kind": "res", "id": id, "ok": true,
                    "data": { "action_id": act_id, "state": "running" }
                }),
                Some((
                    delay,
                    json!({
                        "v": 2, "kind": "event", "seq": seq, "ts_ms": 1_764_600_000_000i64,
                        "topic": "action.finished",
                        "data": {
                            "action_id": act_id,
                            "action": action,
                            "status": "ok",
                            "reason": Value::Null,
                            "summary": { "action": action, "x": st.x, "y": st.y, "z": st.z }
                        }
                    }),
                )),
            )
        }
        other => fake_err(id, "unsupported_op", other),
    }
}
