//! Pure-Rust Minecraft L1 plugin (`silian-plugin-minecraft`) for Silian.
//!
//! Exports:
//! - `MinecraftPlugin` implementing `silian_plugin_api::NativePlugin`
//! - Reusable pure-Rust RFC 6455 L2 v2 WebSocket client & `FakeL2WsServer` (`test_support`)
//! - Orthogonal 23 L0 tools (22 in singleplayer), exclusive body Lease, declarative Skill Engine,
//!   lightweight surface roaming / breadcrumbs / landmarks, dual-entry chat, minimal SurvivalReflex,
//!   SQLite `mc_state.db`, and JSONL trace logger.

pub mod chat;
pub mod config;
pub mod explore;
pub mod l2_protocol;
pub mod lease;
pub mod rules_template;
pub mod scrub;
pub mod skills;
pub mod state_db;
pub mod test_support;
pub mod tools;
pub mod trace_log;
pub mod ws_client;

use crate::{
    chat::{ChatRateLimiter, EventLoopContext, spawn_l2_event_loop},
    config::{
        MAX_SESSION_MINUTES, MIN_SESSION_MINUTES, MinecraftPluginConfig, PLUGIN_ID, PLUGIN_VERSION,
    },
    explore::{BreadcrumbTrail, run_safe_return, run_surface_explore},
    l2_protocol::{
        BodyView, InventoryView, ScreenshotData, build_attack_pve_payload,
        build_container_action_payload, build_elytra_action_payload, build_pickup_payload,
        build_smelt_payload, build_trade_action_payload, build_use_item_payload,
        detect_singleplayer, normalize_mc_id,
    },
    lease::{BodyLeaseManager, LeasePriority},
    scrub::{friendly_mc_name, reject_coordinate_args, scrub_l0_text},
    skills::{
        SkillSpec, exec_break_action, exec_farm_action, exec_goto_action, exec_mine_action,
        exec_place_action, exec_vehicle_action, run_skill, validate_skill_name,
        validate_skill_spec_with_db,
    },
    state_db::{McStateDb, RuntimeKvState},
    tools::{build_mc_tool_specs, effective_now_ms, format_hhmm},
    trace_log::{TraceLogger, TraceRecord},
    ws_client::{L2ConnState, L2Error, L2WsClient},
};
use serde_json::{Value, json};
use silian_plugin_api::{
    NativePlugin, PluginCommandRequest, PluginCommandResponse, PluginCommandSpec,
    PluginContextHookRequest, PluginContextHookResponse, PluginError, PluginEvolutionEvidenceReq,
    PluginHealth, PluginHost, PluginManifest, PluginMediaInput, PluginMediaRequest,
    PluginToolCallRequest, PluginToolCallResponse, PluginToolFact,
};
use silian_protocol::{
    ExternalActivityLockReq, OutboundSegment, ProactiveCandidateCreateReq, ToolSpec,
};
use std::{
    fs,
    path::PathBuf,
    sync::{
        Arc, Mutex, RwLock,
        atomic::{AtomicBool, Ordering},
    },
    time::{Duration, Instant},
};

const MC_LOCK_ID: &str = "mc-session";

struct PluginInner {
    data_dir: PathBuf,
    config: MinecraftPluginConfig,
    db: Arc<McStateDb>,
    l2: L2WsClient,
    lease: Arc<BodyLeaseManager>,
    trail: Arc<BreadcrumbTrail>,
    trace: Arc<TraceLogger>,
    chat_limiter: Arc<ChatRateLimiter>,
    kv: Mutex<RuntimeKvState>,
    mc_enabled: Arc<AtomicBool>,
    is_singleplayer: Arc<AtomicBool>,
    host_slot: Arc<Mutex<Option<Arc<dyn PluginHost>>>>,
    shutdown: Arc<AtomicBool>,
    highlights: Mutex<Vec<String>>,
}

impl PluginInner {
    fn secret_token(&self) -> String {
        self.config.read_l2_token()
    }

    fn scrub(&self, raw: &str) -> String {
        let tok = self.secret_token();
        if tok.is_empty() {
            scrub_l0_text(raw, &[])
        } else {
            scrub_l0_text(raw, &[tok.as_str()])
        }
    }

    fn add_highlight(&self, item: String) {
        let mut g = self.highlights.lock().unwrap_or_else(|e| e.into_inner());
        if g.len() < 12 {
            g.push(item);
        }
    }

    fn take_highlights(&self) -> Vec<String> {
        let mut g = self.highlights.lock().unwrap_or_else(|e| e.into_inner());
        std::mem::take(&mut *g)
    }

    fn sync_kv(&self) -> Result<(), PluginError> {
        let st = self.kv.lock().unwrap_or_else(|e| e.into_inner()).clone();
        self.mc_enabled.store(st.mc_enabled, Ordering::Release);
        self.db.save_runtime_state(&st)
    }

    fn notify_tools_if_host(&self, host_opt: Option<&dyn PluginHost>) {
        if let Some(h) = host_opt {
            let _ = h.notify_tools_changed(PLUGIN_ID);
            return;
        }
        let stored = self
            .host_slot
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(h) = stored {
            let _ = h.notify_tools_changed(PLUGIN_ID);
        }
    }

    fn probe_singleplayer_and_notify(&self, host_opt: Option<&dyn PluginHost>, trace_id: &str) {
        if !self.l2.is_connected() {
            return;
        }
        let res = self.l2.runtime().block_on(self.l2.query(
            &["body", "world", "observation"],
            None,
            Some(trace_id),
            Duration::from_secs(2),
        ));
        if let Ok(data) = res
            && let Some(sp) = detect_singleplayer(&data)
        {
            let prev = self.is_singleplayer.swap(sp, Ordering::AcqRel);
            if prev != sp && self.mc_enabled.load(Ordering::Acquire) {
                self.notify_tools_if_host(host_opt);
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn start_session(
        &self,
        host: &dyn PluginHost,
        minutes_opt: Option<u32>,
        conversation: &str,
        actor: &str,
        now_ms: i64,
        tz_offset_ms: i64,
        trace_id: &str,
    ) -> Result<String, PluginError> {
        let now = effective_now_ms(now_ms);
        let mins = minutes_opt
            .unwrap_or(self.config.session_default_minutes)
            .clamp(MIN_SESSION_MINUTES, MAX_SESSION_MINUTES);
        let ttl_ms = (i64::from(mins) * 60_000).clamp(60_000, 14_400_000);
        let expires_ms = now.saturating_add(ttl_ms);

        let lock_req = ExternalActivityLockReq {
            lock_id: MC_LOCK_ID.to_owned(),
            source: format!("plugin:{PLUGIN_ID}"),
            title: "玩 Minecraft".to_owned(),
            location_id: None,
            interruptibility: "soft_busy".to_owned(),
            ttl_ms,
            share_summary: "正在玩 Minecraft".to_owned(),
        };
        let lock_ok = host
            .acquire_external_lock(PLUGIN_ID, &lock_req, now)
            .is_ok();

        {
            let mut kv = self.kv.lock().unwrap_or_else(|e| e.into_inner());
            kv.mc_enabled = true;
            kv.session_active = true;
            kv.session_started_ms = now;
            kv.session_expires_ms = expires_ms;
            kv.session_owner_conv = Some(conversation.to_owned());
            kv.session_owner_peer_id = Some(actor.to_owned());
        }
        self.sync_kv()?;
        self.probe_singleplayer_and_notify(Some(host), trace_id);
        self.notify_tools_if_host(Some(host));

        let until_hhmm = format_hhmm(expires_ms, tz_offset_ms);
        self.trace.record(&TraceRecord {
            ts_ms: now,
            trace_id,
            event: "session_start",
            tool: Some("mc_session"),
            skill: None,
            l2_op: None,
            elapsed_ms: None,
            status: "ok",
            error_code: None,
        });

        let lock_note = if lock_ok {
            "已同步外部活动锁"
        } else {
            "未获取到外部活动锁"
        };
        Ok(self.scrub(&format!(
            "已开启 {mins} 分钟 Minecraft 游玩会话（至 {until_hhmm}），{lock_note}，工具已挂载。"
        )))
    }

    fn end_session(
        &self,
        host: &dyn PluginHost,
        preserve_local_autonomy: bool,
        reason: &str,
        now_ms: i64,
        trace_id: &str,
    ) -> Result<String, PluginError> {
        let now = effective_now_ms(now_ms);
        let _ = self.l2.runtime().block_on(self.lease.emergency_stop(
            preserve_local_autonomy,
            Some(&self.l2),
            Some(trace_id),
        ));

        let (was_session, started_at) = {
            let mut kv = self.kv.lock().unwrap_or_else(|e| e.into_inner());
            let prev = kv.session_active;
            let start = kv.session_started_ms;
            kv.mc_enabled = false;
            kv.session_active = false;
            kv.session_started_ms = 0;
            kv.session_expires_ms = 0;
            (prev, start)
        };
        self.sync_kv()?;
        self.notify_tools_if_host(Some(host));

        let _ = host.release_external_lock(PLUGIN_ID, MC_LOCK_ID, now);

        if was_session {
            let highlights = self.take_highlights();
            let dur_min = ((now.saturating_sub(started_at)).max(0)) / 60_000;
            let summary = if highlights.is_empty() {
                format!("完成了一局约 {dur_min} 分钟的 Minecraft 游玩（{reason}）。")
            } else {
                format!(
                    "完成了一局约 {dur_min} 分钟的 Minecraft 游玩（{reason}），经历：{}。",
                    highlights.join("、")
                )
            };
            let clean_summary = self.scrub(&summary);
            let _ = self.db.insert_episode(
                started_at,
                now,
                &clean_summary,
                &highlights,
                &["minecraft".to_owned()],
                now,
            );
            let _ = host.record_evolution_evidence(
                PLUGIN_ID,
                &PluginEvolutionEvidenceReq {
                    source_kind: "minecraft".to_owned(),
                    source_ref: format!("mc-episode-{now}"),
                    content: clean_summary,
                    now_ms: Some(now),
                },
            );
        }

        self.trace.record(&TraceRecord {
            ts_ms: now,
            trace_id,
            event: "session_end",
            tool: Some("mc_session"),
            skill: None,
            l2_op: Some("action.cancel"),
            elapsed_ms: None,
            status: "ok",
            error_code: None,
        });

        Ok(self.scrub("已结束 Minecraft 游玩会话、停止动作并释放活动锁，工具已卸载。"))
    }
}

/// Pure-Rust `NativePlugin` implementation for `silian-plugin-minecraft`.
pub struct MinecraftPlugin {
    default_data_dir: Option<PathBuf>,
    inner: RwLock<Option<Arc<PluginInner>>>,
}

impl Default for MinecraftPlugin {
    fn default() -> Self {
        Self::new()
    }
}

impl MinecraftPlugin {
    pub fn new() -> Self {
        Self {
            default_data_dir: None,
            inner: RwLock::new(None),
        }
    }

    pub fn with_data_dir(data_dir: PathBuf) -> Self {
        Self {
            default_data_dir: Some(data_dir),
            inner: RwLock::new(None),
        }
    }

    fn require_inner(&self) -> Result<Arc<PluginInner>, PluginError> {
        let g = self.inner.read().unwrap_or_else(|e| e.into_inner());
        g.clone()
            .ok_or_else(|| PluginError::Execution("plugin-minecraft not initialized".into()))
    }

    /// Expose connection state helper for tests & diagnostics.
    pub fn l2_connection_state(&self) -> L2ConnState {
        self.require_inner()
            .map(|i| i.l2.connection_state())
            .unwrap_or(L2ConnState::Disconnected)
    }

    /// Wait up to `max_wait` for L2 WS client to connect (useful in integration tests).
    pub fn wait_l2_connected(&self, max_wait: Duration) -> bool {
        let Ok(inner) = self.require_inner() else {
            return false;
        };
        inner
            .l2
            .runtime()
            .block_on(inner.l2.wait_connected(max_wait))
    }

    /// Direct access to current Lease manager info for tests.
    pub fn active_lease_label(&self) -> Option<String> {
        self.require_inner()
            .ok()
            .and_then(|i| i.lease.active_info().map(|a| a.label))
    }

    /// Direct access to last disconnect/cancel reason for tests.
    pub fn last_lease_cancel_reason(&self) -> Option<String> {
        self.require_inner()
            .ok()
            .and_then(|i| i.lease.last_cancelled_reason())
    }

    /// Direct access to remaining breadcrumb count for tests (never exposed to L0).
    pub fn breadcrumb_count(&self) -> usize {
        self.require_inner().map(|i| i.trail.len()).unwrap_or(0)
    }

    fn ok_resp(inner: &PluginInner, raw_text: &str) -> PluginToolCallResponse {
        let txt = inner.scrub(raw_text);
        PluginToolCallResponse {
            is_error: false,
            text: txt.clone(),
            disclosable_facts: vec![PluginToolFact {
                text: txt,
                url: None,
                label: Some(PLUGIN_ID.to_owned()),
            }],
            outbound_segments: Vec::new(),
            result_hosts: Vec::new(),
        }
    }

    fn err_resp(inner: &PluginInner, raw_text: &str) -> PluginToolCallResponse {
        PluginToolCallResponse {
            is_error: true,
            text: inner.scrub(raw_text),
            disclosable_facts: Vec::new(),
            outbound_segments: Vec::new(),
            result_hosts: Vec::new(),
        }
    }

    fn l2_err_resp(inner: &PluginInner, err: &L2Error) -> PluginToolCallResponse {
        let msg = match err {
            L2Error::Disconnected(_) => {
                "目前还没连上 Minecraft 游戏客户端，请确认客户端已开启后再试。"
            }
            L2Error::Timeout(_) => "等待游戏客户端响应超时了，请稍后再试。",
            L2Error::Remote { code, .. } => {
                let zh = crate::skills::failure_code_to_zh(code);
                return Self::err_resp(inner, &format!("游戏内动作未完成：{zh}。"));
            }
            L2Error::Protocol(_) => "与游戏客户端通信出现协议异常，稍后会自动重连。",
        };
        Self::err_resp(inner, msg)
    }

    #[allow(clippy::too_many_lines)]
    fn dispatch_tool(
        &self,
        inner: &Arc<PluginInner>,
        host: &dyn PluginHost,
        req: &PluginToolCallRequest,
    ) -> Result<PluginToolCallResponse, PluginError> {
        // 1. Owner-only private / authorized game chat gate
        let is_authorized_surface = req.audience_kind == "private"
            || req
                .conversation
                .starts_with(&format!("plugin:{PLUGIN_ID}:"));
        if !req.is_owner || !is_authorized_surface {
            return Err(PluginError::Forbidden(
                "Minecraft 工具仅限主人在私聊或已授权游戏内对话中使用。".into(),
            ));
        }

        // 2. Strict coordinate rejection BEFORE touching L2!
        reject_coordinate_args(&req.arguments).map_err(PluginError::InvalidArgs)?;

        // 3. Require `/mc on` for all tools except `mc_stop_action` and `mc_session`
        let enabled = inner.mc_enabled.load(Ordering::Acquire);
        if !enabled && !matches!(req.tool_name.as_str(), "mc_stop_action" | "mc_session") {
            return Ok(Self::err_resp(
                inner,
                "Minecraft 模式当前未开启，请先发送 /mc on 或 /mc play。",
            ));
        }

        let now = effective_now_ms(req.now_ms);
        let trace_id = TraceLogger::new_trace_id();
        let started = Instant::now();
        let args = &req.arguments;
        let arg_str = |k: &str| -> String {
            args.get(k)
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_owned()
        };

        let result: Result<PluginToolCallResponse, PluginError> = match req.tool_name.as_str() {
            "mc_status" => {
                let view = {
                    let v = arg_str("view");
                    if v.is_empty() { "body".to_owned() } else { v }
                };
                match view.as_str() {
                    "session" => {
                        let kv = inner.kv.lock().unwrap_or_else(|e| e.into_inner()).clone();
                        if kv.session_active && now < kv.session_expires_ms {
                            let until = format_hhmm(kv.session_expires_ms, req.tz_offset_ms);
                            let rem_min = (kv.session_expires_ms.saturating_sub(now)) / 60_000;
                            Ok(Self::ok_resp(
                                inner,
                                &format!(
                                    "Minecraft 游玩会话进行中，预计至 {until}（剩余约 {rem_min} 分钟）。"
                                ),
                            ))
                        } else {
                            Ok(Self::ok_resp(
                                inner,
                                "当前没有进行中的 Minecraft 游玩会话。",
                            ))
                        }
                    }
                    "landmarks" => {
                        let list = inner.db.list_landmarks(None)?;
                        if list.is_empty() {
                            Ok(Self::ok_resp(inner, "目前还没有记下任何地标。"))
                        } else {
                            let names: Vec<String> = list
                                .into_iter()
                                .take(10)
                                .map(|l| {
                                    format!("{}（{}）", l.name, friendly_mc_name(&l.dimension))
                                })
                                .collect();
                            Ok(Self::ok_resp(
                                inner,
                                &format!("已记住的地标有：{}。", names.join("、")),
                            ))
                        }
                    }
                    "tasks" => {
                        if let Some(info) = inner.lease.active_info() {
                            Ok(Self::ok_resp(
                                inner,
                                &format!(
                                    "当前正在执行{}「{}」。",
                                    info.priority.label_zh(),
                                    info.label
                                ),
                            ))
                        } else {
                            Ok(Self::ok_resp(
                                inner,
                                "当前没有正在执行的身体动作或后台任务。",
                            ))
                        }
                    }
                    "inventory" => {
                        match inner.l2.runtime().block_on(inner.l2.query(
                            &["inventory"],
                            None,
                            Some(&trace_id),
                            Duration::from_secs(5),
                        )) {
                            Ok(data) => {
                                let views = data.get("views").unwrap_or(&data);
                                let inv: InventoryView = views
                                    .get("inventory")
                                    .cloned()
                                    .and_then(|v| serde_json::from_value(v).ok())
                                    .unwrap_or_default();
                                if inv.items.is_empty() {
                                    Ok(Self::ok_resp(inner, "背包目前是空的。"))
                                } else {
                                    let parts: Vec<String> = inv
                                        .items
                                        .iter()
                                        .take(10)
                                        .map(|it| {
                                            format!("{}×{}", friendly_mc_name(&it.id), it.count)
                                        })
                                        .collect();
                                    Ok(Self::ok_resp(
                                        inner,
                                        &format!(
                                            "背包里有：{}（空余 {} 格）。",
                                            parts.join("、"),
                                            inv.free_slots
                                        ),
                                    ))
                                }
                            }
                            Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                        }
                    }
                    "around" => {
                        match inner.l2.runtime().block_on(inner.l2.query(
                            &["scene", "stations"],
                            None,
                            Some(&trace_id),
                            Duration::from_secs(5),
                        )) {
                            Ok(data) => {
                                let views = data.get("views").unwrap_or(&data);
                                let mut seen_blocks = Vec::new();
                                if let Some(blocks) = views
                                    .get("scene")
                                    .and_then(|s| s.get("blocks"))
                                    .and_then(Value::as_array)
                                {
                                    for b in blocks.iter().take(6) {
                                        if let Some(name) = b.get("id").and_then(Value::as_str) {
                                            let zh = friendly_mc_name(name);
                                            if !seen_blocks.contains(&zh) {
                                                seen_blocks.push(zh);
                                            }
                                        }
                                    }
                                }
                                if let Some(stations) = views
                                    .get("stations")
                                    .and_then(|s| s.get("stations"))
                                    .and_then(Value::as_array)
                                {
                                    for st in stations.iter().take(4) {
                                        if let Some(name) = st.get("type").and_then(Value::as_str) {
                                            let zh = friendly_mc_name(name);
                                            if !seen_blocks.contains(&zh) {
                                                seen_blocks.push(zh);
                                            }
                                        }
                                    }
                                }
                                let mut seen_entities = Vec::new();
                                if let Some(ents) = views
                                    .get("scene")
                                    .and_then(|s| s.get("entities"))
                                    .and_then(Value::as_array)
                                {
                                    for e in ents.iter().take(6) {
                                        if let Some(name) = e.get("type").and_then(Value::as_str) {
                                            let zh = friendly_mc_name(name);
                                            if !seen_entities.contains(&zh) {
                                                seen_entities.push(zh);
                                            }
                                        }
                                    }
                                }
                                let block_txt = if seen_blocks.is_empty() {
                                    "周围方块较普通".to_owned()
                                } else {
                                    format!("附近可以看到{}", seen_blocks.join("、"))
                                };
                                let ent_txt = if seen_entities.is_empty() {
                                    "附近暂无明显生物".to_owned()
                                } else {
                                    format!("周围有{}", seen_entities.join("、"))
                                };
                                Ok(Self::ok_resp(inner, &format!("{block_txt}，{ent_txt}。")))
                            }
                            Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                        }
                    }
                    _ => {
                        // body
                        match inner.l2.runtime().block_on(inner.l2.query(
                            &["body", "world", "inventory"],
                            None,
                            Some(&trace_id),
                            Duration::from_secs(5),
                        )) {
                            Ok(data) => {
                                if let Some(sp) = detect_singleplayer(&data) {
                                    let prev = inner.is_singleplayer.swap(sp, Ordering::AcqRel);
                                    if prev != sp {
                                        inner.notify_tools_if_host(Some(host));
                                    }
                                }
                                let views = data.get("views").unwrap_or(&data);
                                let body: BodyView = views
                                    .get("body")
                                    .cloned()
                                    .and_then(|v| serde_json::from_value(v).ok())
                                    .unwrap_or_default();
                                let inv: InventoryView = views
                                    .get("inventory")
                                    .cloned()
                                    .and_then(|v| serde_json::from_value(v).ok())
                                    .unwrap_or_default();
                                let held_zh = inv
                                    .held_item_id()
                                    .or(body.held.as_deref())
                                    .map(friendly_mc_name)
                                    .unwrap_or_else(|| "空手".to_owned());
                                let dim_zh = friendly_mc_name(&body.dimension);
                                Ok(Self::ok_resp(
                                    inner,
                                    &format!(
                                        "当前在{dim_zh}，生命值 {:.0}/{:.0}，饱食度 {}，手里拿着{held_zh}。",
                                        body.health, body.max_health, body.food
                                    ),
                                ))
                            }
                            Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                        }
                    }
                }
            }

            "mc_see" => {
                let prompt = {
                    let p = arg_str("prompt");
                    if p.is_empty() {
                        "请用1到2句简洁中文描述这张 Minecraft 游戏画面里的环境、地形与显眼物体，不要提及坐标或英文代码。".to_owned()
                    } else {
                        format!("请结合以下关注点用1到2句简洁中文描述游戏画面（不提坐标）：{p}")
                    }
                };
                let share = args
                    .get("share_screenshot")
                    .and_then(Value::as_bool)
                    .unwrap_or(false);

                let q = inner.l2.runtime().block_on(inner.l2.query(
                    &["body"],
                    Some(json!({ "screenshot": { "max_width": 1280, "quality": "png" } })),
                    Some(&trace_id),
                    Duration::from_secs(6),
                ));
                match q {
                    Ok(data) => {
                        let shot: ScreenshotData = data
                            .get("screenshot")
                            .cloned()
                            .and_then(|v| serde_json::from_value(v).ok())
                            .unwrap_or_default();
                        if shot.data_base64.trim().is_empty() {
                            return Ok(Self::err_resp(inner, "未能从游戏客户端获取到画面截图。"));
                        }

                        let media_req = PluginMediaRequest {
                            slot: inner.config.vision_slot.clone(),
                            system_prompt: "你是一个简洁的游戏画面描述助手，只用自然中文描述可见环境，绝不输出坐标或技术ID。".to_owned(),
                            user_prompt: prompt,
                            media_items: vec![PluginMediaInput {
                                mime_type: shot.mime_type.clone(),
                                base64_data: Some(shot.data_base64.clone()),
                                local_path: None,
                            }],
                            max_tokens: Some(160),
                            temperature: Some(0.2),
                            contains_private_data: false,
                        };
                        let desc = match host.media_complete(PLUGIN_ID, &media_req, now) {
                            Ok(resp) if !resp.text.trim().is_empty() => resp.text,
                            Ok(_) => "已截取当前游戏画面，视野中是开阔的游戏场景。".to_owned(),
                            Err(_) => "已截取当前游戏画面，但宿主视觉槽位暂不可用。".to_owned(),
                        };

                        let resp = Self::ok_resp(inner, &desc);
                        if share {
                            use base64::{Engine, engine::general_purpose::STANDARD as BASE64};
                            if let Ok(bytes) = BASE64.decode(shot.data_base64.trim()) {
                                let shot_dir = inner.data_dir.join("screenshots");
                                if fs::create_dir_all(&shot_dir).is_ok() {
                                    let file_path = shot_dir.join(format!("mc-{now}.png"));
                                    if fs::write(&file_path, bytes).is_ok() {
                                        let seg = OutboundSegment::Image {
                                            local_path: file_path.to_string_lossy().into_owned(),
                                            mime: shot.mime_type,
                                            alt_text: Some("Minecraft 画面".to_owned()),
                                        };
                                        let _ = host.enqueue_rich_outbound(
                                            PLUGIN_ID,
                                            &req.conversation,
                                            &[seg],
                                            now,
                                        );
                                    }
                                }
                            }
                        }
                        Ok(resp)
                    }
                    Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                }
            }

            "mc_session" => {
                let action = arg_str("action");
                match action.as_str() {
                    "start" => {
                        let mins = args
                            .get("minutes")
                            .and_then(Value::as_u64)
                            .map(|v| v as u32);
                        let msg = inner.start_session(
                            host,
                            mins,
                            &req.conversation,
                            &req.actor,
                            now,
                            req.tz_offset_ms,
                            &trace_id,
                        )?;
                        Ok(Self::ok_resp(inner, &msg))
                    }
                    "end" => {
                        let msg = inner.end_session(host, true, "手动结束", now, &trace_id)?;
                        Ok(Self::ok_resp(inner, &msg))
                    }
                    "status" => {
                        let kv = inner.kv.lock().unwrap_or_else(|e| e.into_inner()).clone();
                        if kv.session_active && now < kv.session_expires_ms {
                            let until = format_hhmm(kv.session_expires_ms, req.tz_offset_ms);
                            Ok(Self::ok_resp(
                                inner,
                                &format!("Minecraft 会话正在进行，预计至 {until}。"),
                            ))
                        } else {
                            Ok(Self::ok_resp(inner, "当前未处于 Minecraft 游玩会话中。"))
                        }
                    }
                    "open_world" => {
                        if !inner.config.world_open_enabled {
                            return Err(PluginError::Forbidden(
                                "当前配置未允许打开世界（world_open_enabled=false）。".into(),
                            ));
                        }
                        let world_name = arg_str("world_name");
                        let world_payload = if world_name.is_empty() {
                            json!({})
                        } else {
                            json!({ "world": world_name })
                        };
                        match inner.l2.runtime().block_on(inner.l2.run_action_and_await(
                            "world_open",
                            world_payload,
                            Some(&trace_id),
                            None,
                            None,
                            Duration::from_secs(15),
                        )) {
                            Ok(fin) if fin.status == "ok" => {
                                inner.probe_singleplayer_and_notify(Some(host), &trace_id);
                                Ok(Self::ok_resp(inner, "已请求打开指定的 Minecraft 世界。"))
                            }
                            Ok(_) => Ok(Self::err_resp(inner, "打开世界未成功，请确认世界名称。")),
                            Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                        }
                    }
                    _ => Err(PluginError::InvalidArgs(
                        "mc_session 的 action 仅支持 start/end/status/open_world。".into(),
                    )),
                }
            }

            "mc_stop_action" => {
                let _ = inner.l2.runtime().block_on(inner.lease.emergency_stop(
                    false,
                    Some(&inner.l2),
                    Some(&trace_id),
                ));
                Ok(Self::ok_resp(inner, "已立即急停并取消全部游戏内动作。"))
            }

            "mc_goto" => {
                let target = arg_str("target");
                if target.is_empty() {
                    return Err(PluginError::InvalidArgs("target 不能为空。".into()));
                }
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            format!("走向{target}"),
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };

                    match exec_goto_action(
                        &inner.l2,
                        &inner.db,
                        &guard,
                        &target,
                        &trace_id,
                        Duration::from_secs(20),
                    )
                    .await
                    {
                        Ok(fin) if fin.status == "ok" => {
                            let zh_target = friendly_mc_name(&target);
                            Ok(Self::ok_resp(inner, &format!("已经走到{zh_target}旁边。")))
                        }
                        Ok(fin) if fin.status == "cancelled" => {
                            Ok(Self::ok_resp(inner, "移动已中止。"))
                        }
                        Ok(fin) => {
                            let reason = crate::skills::failure_code_to_zh(
                                fin.reason.as_deref().unwrap_or("path_blocked"),
                            );
                            Ok(Self::err_resp(
                                inner,
                                &format!("没能走到目标附近：{reason}。"),
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_return" => inner.l2.runtime().block_on(async {
                let guard = match inner
                    .lease
                    .acquire(
                        "安全返回",
                        LeasePriority::UserAction,
                        Some(&inner.l2),
                        Some(&trace_id),
                    )
                    .await
                {
                    Ok(g) => g,
                    Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                };
                match run_safe_return(&inner.l2, &inner.trail, &guard, &trace_id).await {
                    Ok(out) => Ok(Self::ok_resp(inner, &out.summary_zh)),
                    Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                }
            }),

            "mc_look" => {
                let yaw_total = args.get("yaw_delta").and_then(Value::as_f64).unwrap_or(0.0);
                let pitch_total = args
                    .get("pitch_delta")
                    .and_then(Value::as_f64)
                    .unwrap_or(0.0);
                let steps = ((yaw_total.abs() / 15.0)
                    .max(pitch_total.abs() / 15.0)
                    .ceil() as usize)
                    .clamp(1, 24);
                let dy = yaw_total / (steps as f64);
                let dp = pitch_total / (steps as f64);

                inner.l2.runtime().block_on(async {
                    let _guard = match inner
                        .lease
                        .acquire(
                            "转头环顾",
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    for _ in 0..steps {
                        if let Err(e) = inner
                            .l2
                            .action_start(
                                "look",
                                json!({ "yaw_delta": dy, "pitch_delta": dp }),
                                Some(&trace_id),
                                Duration::from_secs(3),
                            )
                            .await
                        {
                            return Ok(Self::l2_err_resp(inner, &e));
                        }
                    }
                    Ok(Self::ok_resp(inner, "已经转过视角看了一下周围。"))
                })
            }

            "mc_break" => {
                let target = arg_str("target");
                if target.is_empty() {
                    return Err(PluginError::InvalidArgs("target 不能为空。".into()));
                }
                let is_tree = crate::l2_protocol::is_tree_like_target(&target);
                let default_max = if is_tree { 8 } else { 1 };
                let max_blocks = args
                    .get("max_blocks")
                    .and_then(Value::as_u64)
                    .unwrap_or(default_max)
                    .clamp(1, 16);
                let zh = friendly_mc_name(&target);
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            format!("采集{zh}"),
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    match exec_break_action(
                        &inner.l2,
                        &guard,
                        &target,
                        max_blocks,
                        &trace_id,
                        Duration::from_secs(25),
                    )
                    .await
                    {
                        Ok(fin) if fin.status == "ok" => {
                            Ok(Self::ok_resp(inner, &format!("已经采集了附近的{zh}。")))
                        }
                        Ok(fin) if fin.status == "cancelled" => {
                            Ok(Self::ok_resp(inner, &format!("「采集{zh}」已中止。")))
                        }
                        Ok(fin) => {
                            let reason = crate::skills::failure_code_to_zh(
                                fin.reason.as_deref().unwrap_or("no_target_block"),
                            );
                            Ok(Self::err_resp(
                                inner,
                                &format!("「采集{zh}」未能完成：{reason}。"),
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_place" => {
                let block = arg_str("block");
                if block.is_empty() {
                    return Err(PluginError::InvalidArgs("block 不能为空。".into()));
                }
                let direction = arg_str("direction");
                let zh = friendly_mc_name(&block);
                inner.l2.runtime().block_on(async {
                    // UserAction (20) cleanly preempts BackgroundTask (10)!
                    let guard = match inner
                        .lease
                        .acquire(
                            format!("放置{zh}"),
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };

                    match exec_place_action(
                        &inner.l2,
                        &guard,
                        &block,
                        &direction,
                        &trace_id,
                        Duration::from_secs(10),
                    )
                    .await
                    {
                        Ok(fin) if fin.status == "ok" => {
                            Ok(Self::ok_resp(inner, &format!("已经把{zh}放好了。")))
                        }
                        Ok(fin) if fin.status == "cancelled" => {
                            Ok(Self::ok_resp(inner, "放置方块已中止。"))
                        }
                        Ok(fin) => {
                            let reason = crate::skills::failure_code_to_zh(
                                fin.reason.as_deref().unwrap_or("place_failed"),
                            );
                            Ok(Self::err_resp(
                                inner,
                                &format!("放置方块未成功：{reason}。"),
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_pickup" => {
                let target = arg_str("target");
                let radius = args.get("radius").and_then(Value::as_f64).unwrap_or(4.0);
                let pickup_payload = build_pickup_payload(&target, radius);
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            "拾取掉落物",
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    let _ = inner
                        .l2
                        .query(
                            &["pickup_candidates"],
                            None,
                            Some(&trace_id),
                            Duration::from_secs(3),
                        )
                        .await;
                    match inner
                        .l2
                        .run_action_and_await(
                            "pickup",
                            pickup_payload,
                            Some(&trace_id),
                            Some(guard.cancel_flag()),
                            Some(guard.cancel_notify()),
                            Duration::from_secs(12),
                        )
                        .await
                    {
                        Ok(fin) if fin.status == "ok" => {
                            Ok(Self::ok_resp(inner, "已经把附近的掉落物捡起来了。"))
                        }
                        Ok(_) => Ok(Self::err_resp(inner, "附近没有成功拾取到掉落物。")),
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_use_item" => {
                let item = arg_str("item");
                let (equip_id, use_payload) = match build_use_item_payload(&item) {
                    Ok(pair) => pair,
                    Err(_) => {
                        return Err(PluginError::InvalidArgs("物品名称无效。".into()));
                    }
                };
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            "使用物品",
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    if let Some(mc_id) = equip_id {
                        let _ = inner
                            .l2
                            .action_start(
                                "equip",
                                json!({ "item": mc_id }),
                                Some(&trace_id),
                                Duration::from_secs(3),
                            )
                            .await;
                    }
                    match inner
                        .l2
                        .run_action_and_await(
                            "use_item",
                            use_payload,
                            Some(&trace_id),
                            Some(guard.cancel_flag()),
                            Some(guard.cancel_notify()),
                            Duration::from_secs(8),
                        )
                        .await
                    {
                        Ok(fin) if fin.status == "ok" => {
                            let label = if item.is_empty() {
                                "手里的物品".to_owned()
                            } else {
                                friendly_mc_name(&item)
                            };
                            Ok(Self::ok_resp(inner, &format!("已经使用了{label}。")))
                        }
                        Ok(_) => Ok(Self::err_resp(inner, "使用物品未能完成。")),
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_craft" => {
                let item = arg_str("item");
                if item.is_empty() {
                    return Err(PluginError::InvalidArgs("item 不能为空。".into()));
                }
                let Some(mc_item_id) = normalize_mc_id(&item) else {
                    return Err(PluginError::InvalidArgs("合成物品名称无效。".into()));
                };
                let count = args
                    .get("count")
                    .and_then(Value::as_u64)
                    .unwrap_or(1)
                    .clamp(1, 64);
                let zh = friendly_mc_name(&item);
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            format!("合成{zh}"),
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    let _ = inner
                        .l2
                        .query(
                            &["inventory", "stations"],
                            None,
                            Some(&trace_id),
                            Duration::from_secs(3),
                        )
                        .await;
                    match inner
                        .l2
                        .run_action_and_await(
                            "craft",
                            json!({ "item": mc_item_id, "count": count, "station": "auto" }),
                            Some(&trace_id),
                            Some(guard.cancel_flag()),
                            Some(guard.cancel_notify()),
                            Duration::from_secs(12),
                        )
                        .await
                    {
                        Ok(fin) if fin.status == "ok" => {
                            inner.add_highlight(format!("合成了{zh}"));
                            Ok(Self::ok_resp(
                                inner,
                                &format!("已经合成了 {count} 个{zh}。"),
                            ))
                        }
                        Ok(fin) => {
                            let reason = crate::skills::failure_code_to_zh(
                                fin.reason.as_deref().unwrap_or("missing_materials"),
                            );
                            Ok(Self::err_resp(
                                inner,
                                &format!("合成{zh}未完成：{reason}。"),
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_smelt" => {
                let item = arg_str("item");
                if item.is_empty() {
                    return Err(PluginError::InvalidArgs("item 不能为空。".into()));
                }
                let fuel = arg_str("fuel");
                let count = args
                    .get("count")
                    .and_then(Value::as_u64)
                    .unwrap_or(1)
                    .clamp(1, 64);
                let smelt_payload = match build_smelt_payload(&item, &fuel, count) {
                    Ok(p) => p,
                    Err(_) => {
                        return Err(PluginError::InvalidArgs("熔炼物品或燃料名称无效。".into()));
                    }
                };
                let zh = friendly_mc_name(&item);
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            format!("熔炼{zh}"),
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    let _ = inner
                        .l2
                        .query(
                            &["inventory", "stations"],
                            None,
                            Some(&trace_id),
                            Duration::from_secs(3),
                        )
                        .await;
                    match inner
                        .l2
                        .run_action_and_await(
                            "smelt",
                            smelt_payload,
                            Some(&trace_id),
                            Some(guard.cancel_flag()),
                            Some(guard.cancel_notify()),
                            Duration::from_secs(20),
                        )
                        .await
                    {
                        Ok(fin) if fin.status == "ok" => Ok(Self::ok_resp(
                            inner,
                            &format!("已把 {count} 份{zh}放进熔炉熔炼。"),
                        )),
                        Ok(fin) => {
                            let reason = crate::skills::failure_code_to_zh(
                                fin.reason.as_deref().unwrap_or("missing_furnace"),
                            );
                            Ok(Self::err_resp(inner, &format!("熔炼未完成：{reason}。")))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_mine" => {
                let target = arg_str("target");
                if target.is_empty() {
                    return Err(PluginError::InvalidArgs("target 不能为空。".into()));
                }
                let count = args
                    .get("count")
                    .and_then(Value::as_u64)
                    .unwrap_or(4)
                    .clamp(1, 32);
                let mode = arg_str("mode");
                let direction = arg_str("direction");
                let zh = friendly_mc_name(&target);
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            format!("开采{zh}"),
                            LeasePriority::BackgroundTask,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    match exec_mine_action(
                        &inner.l2,
                        &guard,
                        &target,
                        count,
                        &mode,
                        &direction,
                        &trace_id,
                        Duration::from_secs(30),
                    )
                    .await
                    {
                        Ok(fin) if fin.status == "ok" => {
                            inner.add_highlight(format!("开采了{zh}"));
                            Ok(Self::ok_resp(inner, &format!("已经安全开采了附近的{zh}。")))
                        }
                        Ok(fin) if fin.status == "cancelled" => {
                            Ok(Self::ok_resp(inner, "挖矿动作已停下。"))
                        }
                        Ok(fin) => {
                            let reason = crate::skills::failure_code_to_zh(
                                fin.reason.as_deref().unwrap_or("unreachable"),
                            );
                            Ok(Self::err_resp(
                                inner,
                                &format!("开采{zh}未完成：{reason}。"),
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_farm" => {
                let op = arg_str("op");
                if !matches!(
                    op.as_str(),
                    "harvest" | "plant" | "bonemeal" | "till" | "feed" | "stop" | "status"
                ) {
                    return Err(PluginError::InvalidArgs(
                        "mc_farm 的 op 仅支持 harvest/plant/bonemeal/till/feed/status。".into(),
                    ));
                }
                if op == "status" {
                    return match inner.l2.runtime().block_on(inner.l2.query(
                        &["farm"],
                        None,
                        Some(&trace_id),
                        Duration::from_secs(5),
                    )) {
                        Ok(data) => {
                            let views = data.get("views").unwrap_or(&data);
                            let ready = views
                                .get("farm")
                                .and_then(|f| f.get("ready"))
                                .and_then(Value::as_u64)
                                .unwrap_or(0);
                            let animals = views
                                .get("farm")
                                .and_then(|f| f.get("animals"))
                                .and_then(Value::as_array)
                                .map(Vec::len)
                                .unwrap_or(0);
                            Ok(Self::ok_resp(
                                inner,
                                &format!("附近大约有 {ready} 株成熟作物和 {animals} 只动物。"),
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    };
                }
                let target = arg_str("target");
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            "农务操作",
                            LeasePriority::UserAction,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    match exec_farm_action(
                        &inner.l2,
                        &guard,
                        &op,
                        &target,
                        &trace_id,
                        Duration::from_secs(20),
                    )
                    .await
                    {
                        Ok(fin) if fin.status == "ok" => {
                            Ok(Self::ok_resp(inner, "农务操作已经完成。"))
                        }
                        Ok(fin) if fin.status == "cancelled" => {
                            Ok(Self::ok_resp(inner, "农务操作已中止。"))
                        }
                        Ok(fin) => {
                            let reason = crate::skills::failure_code_to_zh(
                                fin.reason.as_deref().unwrap_or("action_failed"),
                            );
                            Ok(Self::err_resp(
                                inner,
                                &format!("农务操作未能完成：{reason}。"),
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_container" => {
                let op = arg_str("op");
                if !matches!(
                    op.as_str(),
                    "open" | "status" | "close" | "stop" | "deposit" | "withdraw" | "transfer"
                ) {
                    return Err(PluginError::InvalidArgs(
                        "mc_container 的 op 仅支持 open/status/close/deposit/withdraw/transfer。"
                            .into(),
                    ));
                }
                if op == "status" {
                    return match inner.l2.runtime().block_on(inner.l2.query(
                        &["container"],
                        None,
                        Some(&trace_id),
                        Duration::from_secs(5),
                    )) {
                        Ok(data) => {
                            let views = data.get("views").unwrap_or(&data);
                            let open = views
                                .get("container")
                                .and_then(|c| c.get("open"))
                                .and_then(Value::as_bool)
                                .unwrap_or(false);
                            Ok(Self::ok_resp(
                                inner,
                                if open {
                                    "当前已打开容器界面。"
                                } else {
                                    "当前未打开容器界面。"
                                },
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    };
                }
                let item = arg_str("item");
                let count = args
                    .get("count")
                    .and_then(Value::as_u64)
                    .unwrap_or(1)
                    .clamp(1, 64);
                let src = arg_str("src");
                let dst = arg_str("dst");
                let payload = match build_container_action_payload(&op, &item, count, &src, &dst) {
                    Ok(p) => p,
                    Err(_) => {
                        return Err(PluginError::InvalidArgs(
                            "容器存取需要提供有效的物品名称。".into(),
                        ));
                    }
                };
                self.run_single_body_action(
                    inner,
                    LeasePriority::UserAction,
                    "容器整理",
                    "container",
                    payload,
                    "容器操作已经完成。",
                    &trace_id,
                )
            }

            "mc_trade" => {
                let op = arg_str("op");
                if !matches!(
                    op.as_str(),
                    "open" | "status" | "select" | "trade" | "close"
                ) {
                    return Err(PluginError::InvalidArgs(
                        "mc_trade 的 op 仅支持 open/status/select/trade/close。".into(),
                    ));
                }
                if op == "status" {
                    return match inner.l2.runtime().block_on(inner.l2.query(
                        &["trade"],
                        None,
                        Some(&trace_id),
                        Duration::from_secs(5),
                    )) {
                        Ok(data) => {
                            let views = data.get("views").unwrap_or(&data);
                            let open = views
                                .get("trade")
                                .and_then(|t| t.get("open"))
                                .and_then(Value::as_bool)
                                .unwrap_or(false);
                            Ok(Self::ok_resp(
                                inner,
                                if open {
                                    "当前正打开着村民交易界面。"
                                } else {
                                    "当前未打开交易界面。"
                                },
                            ))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    };
                }
                let offer = args
                    .get("offer")
                    .or_else(|| args.get("offer_index"))
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let payload = match build_trade_action_payload(&op, offer) {
                    Ok(p) => p,
                    Err(_) => {
                        return Err(PluginError::InvalidArgs("无效的交易操作。".into()));
                    }
                };
                self.run_single_body_action(
                    inner,
                    LeasePriority::UserAction,
                    "村民交易",
                    "trade",
                    payload,
                    "交易操作已经完成。",
                    &trace_id,
                )
            }

            "mc_mobility" => {
                let kind = arg_str("kind");
                let op = arg_str("op");
                if !matches!(kind.as_str(), "vehicle" | "elytra") || op.is_empty() {
                    return Err(PluginError::InvalidArgs(
                        "mc_mobility 需要指定 kind（vehicle/elytra）和 op。".into(),
                    ));
                }
                if op == "status" {
                    let view = if kind == "elytra" {
                        "elytra"
                    } else {
                        "vehicle"
                    };
                    return match inner.l2.runtime().block_on(inner.l2.query(
                        &[view],
                        None,
                        Some(&trace_id),
                        Duration::from_secs(5),
                    )) {
                        Ok(_) => Ok(Self::ok_resp(
                            inner,
                            if kind == "elytra" {
                                "已查看当前鞘翅状态。"
                            } else {
                                "已查看当前载具状态。"
                            },
                        )),
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    };
                }
                let duration_ms = args
                    .get("duration_ms")
                    .and_then(Value::as_u64)
                    .unwrap_or(1_500);
                if kind == "elytra" {
                    let payload = match build_elytra_action_payload(&op, duration_ms) {
                        Ok(p) => p,
                        Err(_) => {
                            return Err(PluginError::InvalidArgs(
                                "鞘翅操作仅支持 equip/takeoff/glide/boost/land/stop/status。"
                                    .into(),
                            ));
                        }
                    };
                    self.run_single_body_action(
                        inner,
                        LeasePriority::UserAction,
                        "鞘翅飞行",
                        "elytra",
                        payload,
                        "移动控制操作已完成。",
                        &trace_id,
                    )
                } else {
                    inner.l2.runtime().block_on(async {
                        let guard = match inner
                            .lease
                            .acquire(
                                "载具控制",
                                LeasePriority::UserAction,
                                Some(&inner.l2),
                                Some(&trace_id),
                            )
                            .await
                        {
                            Ok(g) => g,
                            Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                        };
                        match exec_vehicle_action(
                            &inner.l2,
                            &guard,
                            &op,
                            duration_ms,
                            &trace_id,
                            Duration::from_secs(20),
                        )
                        .await
                        {
                            Ok(fin) if fin.status == "ok" => {
                                Ok(Self::ok_resp(inner, "移动控制操作已完成。"))
                            }
                            Ok(fin) if fin.status == "cancelled" => {
                                Ok(Self::ok_resp(inner, "「载具控制」已中止。"))
                            }
                            Ok(fin) => {
                                let reason = crate::skills::failure_code_to_zh(
                                    fin.reason.as_deref().unwrap_or("action_failed"),
                                );
                                Ok(Self::err_resp(
                                    inner,
                                    &format!("「载具控制」未能完成：{reason}。"),
                                ))
                            }
                            Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                        }
                    })
                }
            }

            "mc_explore" => {
                let direction = arg_str("direction");
                let steps = args
                    .get("steps")
                    .and_then(Value::as_u64)
                    .unwrap_or(3)
                    .clamp(1, 5) as usize;
                let landmark_name = {
                    let lm = arg_str("landmark_name");
                    if lm.is_empty() { None } else { Some(lm) }
                };
                inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            "地表探索",
                            LeasePriority::BackgroundTask,
                            Some(&inner.l2),
                            Some(&trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
                    };
                    match run_surface_explore(
                        &inner.l2,
                        &inner.db,
                        &inner.trail,
                        &guard,
                        &direction,
                        steps,
                        landmark_name.as_deref(),
                        now,
                        &trace_id,
                    )
                    .await
                    {
                        Ok(out) => {
                            if let Some(lm) = out.landmark_saved {
                                inner.add_highlight(format!("记下地标「{lm}」"));
                            }
                            Ok(Self::ok_resp(inner, &out.summary_zh))
                        }
                        Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                    }
                })
            }

            "mc_fight" => {
                let duration_s = args
                    .get("duration_s")
                    .and_then(Value::as_u64)
                    .unwrap_or(20)
                    .clamp(5, 120);
                let target = arg_str("target");
                self.run_single_body_action(
                    inner,
                    LeasePriority::BackgroundTask,
                    "附近战斗",
                    "attack",
                    build_attack_pve_payload(duration_s, &target),
                    "附近敌对目标战斗已结束。",
                    &trace_id,
                )
            }

            "mc_follow" => {
                if inner.is_singleplayer.load(Ordering::Acquire) {
                    return Ok(Self::err_resp(inner, "单人世界中不可使用跟随玩家功能。"));
                }
                let player = arg_str("player");
                if player.is_empty() || !inner.config.is_follow_allowed(&player) {
                    return Err(PluginError::Forbidden(
                        "只能跟随主人或跟随白名单内的玩家。".into(),
                    ));
                }
                self.run_single_body_action(
                    inner,
                    LeasePriority::BackgroundTask,
                    &format!("跟随{player}"),
                    "follow",
                    json!({ "player_name": player }),
                    &format!("已开始跟随 {player}。"),
                    &trace_id,
                )
            }

            "mc_say" => {
                let message = arg_str("message");
                let chars_len = message.chars().count();
                if chars_len == 0 || chars_len > 128 {
                    return Err(PluginError::InvalidArgs(
                        "游戏内发言长度必须在 1 到 128 个字符之间。".into(),
                    ));
                }
                if message.starts_with('/') {
                    return Err(PluginError::InvalidArgs(
                        "游戏内发言不能以斜杠 / 开头。".into(),
                    ));
                }
                if !inner.chat_limiter.try_acquire() {
                    return Ok(Self::err_resp(inner, "发言太快啦，请间隔 2 秒再发。"));
                }
                let clean_msg = inner.scrub(&message);
                match inner.l2.runtime().block_on(inner.l2.action_start(
                    "chat",
                    json!({ "message": clean_msg }),
                    Some(&trace_id),
                    Duration::from_secs(3),
                )) {
                    Ok(_) => Ok(Self::ok_resp(inner, &format!("已在游戏里说：{clean_msg}"))),
                    Err(e) => Ok(Self::l2_err_resp(inner, &e)),
                }
            }

            "mc_skill" => self.handle_skill_tool(inner, host, req, now, &trace_id),

            other => Err(PluginError::NotSupported(format!(
                "unknown plugin-minecraft tool: {other}"
            ))),
        };

        let elapsed = started.elapsed().as_millis().min(u64::MAX as u128) as u64;
        let (status, err_code) = match &result {
            Ok(r) if !r.is_error => ("ok", None),
            Ok(_) => ("error", Some("tool_error")),
            Err(PluginError::InvalidArgs(_)) => ("invalid_args", Some("invalid_args")),
            Err(PluginError::Forbidden(_)) => ("forbidden", Some("forbidden")),
            Err(_) => ("error", Some("plugin_error")),
        };
        inner.trace.record(&TraceRecord {
            ts_ms: now,
            trace_id: &trace_id,
            event: "tool_call",
            tool: Some(&req.tool_name),
            skill: None,
            l2_op: None,
            elapsed_ms: Some(elapsed),
            status,
            error_code: err_code,
        });

        result
    }

    #[allow(clippy::too_many_arguments)]
    fn run_single_body_action(
        &self,
        inner: &Arc<PluginInner>,
        priority: LeasePriority,
        label: &str,
        l2_action: &str,
        payload: Value,
        ok_msg: &str,
        trace_id: &str,
    ) -> Result<PluginToolCallResponse, PluginError> {
        inner.l2.runtime().block_on(async {
            let guard = match inner
                .lease
                .acquire(label, priority, Some(&inner.l2), Some(trace_id))
                .await
            {
                Ok(g) => g,
                Err(e) => return Ok(Self::err_resp(inner, &e.message_zh())),
            };
            match inner
                .l2
                .run_action_and_await(
                    l2_action,
                    payload,
                    Some(trace_id),
                    Some(guard.cancel_flag()),
                    Some(guard.cancel_notify()),
                    Duration::from_secs(25),
                )
                .await
            {
                Ok(fin) if fin.status == "ok" => Ok(Self::ok_resp(inner, ok_msg)),
                Ok(fin) if fin.status == "cancelled" => {
                    Ok(Self::ok_resp(inner, &format!("「{label}」已中止。")))
                }
                Ok(fin) => {
                    let zh = crate::skills::failure_code_to_zh(
                        fin.reason.as_deref().unwrap_or("action_failed"),
                    );
                    Ok(Self::err_resp(
                        inner,
                        &format!("「{label}」未能完成：{zh}。"),
                    ))
                }
                Err(e) => Ok(Self::l2_err_resp(inner, &e)),
            }
        })
    }

    fn handle_skill_tool(
        &self,
        inner: &Arc<PluginInner>,
        host: &dyn PluginHost,
        req: &PluginToolCallRequest,
        now_ms: i64,
        trace_id: &str,
    ) -> Result<PluginToolCallResponse, PluginError> {
        let args = &req.arguments;
        let action = args
            .get("action")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim();
        let name = args
            .get("name")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim();

        match action {
            "save" => {
                let spec: SkillSpec = if let Some(spec_val) = args.get("spec") {
                    serde_json::from_value(spec_val.clone())
                        .map_err(|e| PluginError::InvalidArgs(format!("技能 spec 格式无效: {e}")))?
                } else if let Some(raw_json) = args.get("spec_json").and_then(Value::as_str) {
                    serde_json::from_str(raw_json).map_err(|e| {
                        PluginError::InvalidArgs(format!("技能 spec_json 解析失败: {e}"))
                    })?
                } else {
                    return Err(PluginError::InvalidArgs(
                        "保存技能需要提供 spec 或 spec_json。".into(),
                    ));
                };

                validate_skill_spec_with_db(&spec, &inner.db)?;
                let spec_json = serde_json::to_string(&spec)
                    .map_err(|e| PluginError::Execution(format!("encode skill spec: {e}")))?;
                let saved =
                    inner
                        .db
                        .upsert_skill(&spec.name, &spec.description, &spec_json, now_ms)?;
                Ok(Self::ok_resp(
                    inner,
                    &format!(
                        "已保存技能「{}」（第 {} 版，共 {} 步）。",
                        saved.name,
                        saved.version,
                        spec.steps.len()
                    ),
                ))
            }

            "list" => {
                let skills = inner.db.list_skills()?;
                if skills.is_empty() {
                    return Ok(Self::ok_resp(inner, "目前还没有保存任何技能。"));
                }
                let lines: Vec<String> = skills
                    .into_iter()
                    .take(12)
                    .map(|s| {
                        format!(
                            "{}（v{}，成功{}/失败{}）",
                            s.name, s.version, s.success_count, s.fail_count
                        )
                    })
                    .collect();
                Ok(Self::ok_resp(
                    inner,
                    &format!("已学会的技能：{}。", lines.join("、")),
                ))
            }

            "inspect" => {
                let clean = validate_skill_name(name)?;
                let Some(s) = inner.db.get_skill(&clean)? else {
                    return Ok(Self::err_resp(inner, &format!("未找到技能「{clean}」。")));
                };
                let step_cnt = serde_json::from_str::<SkillSpec>(&s.spec_json)
                    .map(|sp| sp.steps.len())
                    .unwrap_or(0);
                let desc = if s.description.is_empty() {
                    "暂无说明"
                } else {
                    &s.description
                };
                Ok(Self::ok_resp(
                    inner,
                    &format!(
                        "技能「{}」第{}版（共{}步，成功{}/失败{}）：{desc}。",
                        s.name, s.version, step_cnt, s.success_count, s.fail_count
                    ),
                ))
            }

            "history" => {
                let clean = validate_skill_name(name)?;
                let versions = inner.db.list_skill_versions(&clean)?;
                let runs = inner.db.list_skill_runs(&clean, 5)?;
                if versions.is_empty() {
                    return Ok(Self::err_resp(
                        inner,
                        &format!("未找到技能「{clean}」的记录。"),
                    ));
                }
                let latest_run = runs
                    .first()
                    .map(|r| format!("最近一次结果：{}", r.outcome))
                    .unwrap_or_else(|| "暂无执行记录".to_owned());
                Ok(Self::ok_resp(
                    inner,
                    &format!(
                        "技能「{clean}」共有 {} 个版本，近 {} 次执行中{latest_run}。",
                        versions.len(),
                        runs.len()
                    ),
                ))
            }

            "rollback" => {
                let clean = validate_skill_name(name)?;
                let target_ver = args.get("version").and_then(Value::as_i64).ok_or_else(|| {
                    PluginError::InvalidArgs("rollback 需要提供正整数 version。".into())
                })?;
                let rolled = inner.db.rollback_skill(&clean, target_ver, now_ms)?;
                Ok(Self::ok_resp(
                    inner,
                    &format!(
                        "已将技能「{}」回滚至第 {} 版的内容，当前为第 {} 版。",
                        rolled.name, target_ver, rolled.version
                    ),
                ))
            }

            "delete" => {
                let clean = validate_skill_name(name)?;
                let deleted = inner.db.delete_skill(&clean)?;
                if deleted {
                    Ok(Self::ok_resp(inner, &format!("已删除技能「{clean}」。")))
                } else {
                    Ok(Self::err_resp(inner, &format!("未找到技能「{clean}」。")))
                }
            }

            "run" => {
                let clean = validate_skill_name(name)?;
                let report_res = inner.l2.runtime().block_on(async {
                    let guard = match inner
                        .lease
                        .acquire(
                            format!("执行技能:{clean}"),
                            LeasePriority::BackgroundTask,
                            Some(&inner.l2),
                            Some(trace_id),
                        )
                        .await
                    {
                        Ok(g) => g,
                        Err(e) => return Ok(Err(e.message_zh())),
                    };
                    let report = run_skill(
                        &clean,
                        &inner.l2,
                        &inner.db,
                        &inner.trail,
                        &guard,
                        now_ms,
                        trace_id,
                    )
                    .await?;
                    Ok::<_, PluginError>(Ok(report))
                })?;

                match report_res {
                    Err(busy_msg) => Ok(Self::err_resp(inner, &busy_msg)),
                    Ok(report) => {
                        let zh = report.to_concise_zh();
                        if report.reached_milestone {
                            let milestone_msg = format!(
                                "在 Minecraft 中连续熟练掌握了技能「{}」（第 {} 版）。",
                                report.skill_name, report.version
                            );
                            inner.add_highlight(format!("熟练掌握技能「{}」", report.skill_name));
                            let _ = host.record_evolution_evidence(
                                PLUGIN_ID,
                                &PluginEvolutionEvidenceReq {
                                    source_kind: "minecraft".to_owned(),
                                    source_ref: format!("mc-skill-milestone-{}", report.skill_name),
                                    content: milestone_msg.clone(),
                                    now_ms: Some(now_ms),
                                },
                            );
                            if inner.config.proactive_milestones_enabled
                                && !req.actor.trim().is_empty()
                            {
                                let _ = host.enqueue_proactive_candidate(
                                    PLUGIN_ID,
                                    &ProactiveCandidateCreateReq {
                                        peer_id: req.actor.clone(),
                                        trigger_kind: "life_spillover".to_owned(),
                                        topic: format!(
                                            "掌握了 Minecraft 技能「{}」",
                                            report.skill_name
                                        ),
                                        context_fact: milestone_msg,
                                        due_at_ms: now_ms.saturating_add(60_000),
                                        expires_at_ms: now_ms.saturating_add(3_600_000),
                                        source_ref: Some(format!("mc-skill:{}", report.skill_name)),
                                    },
                                    now_ms,
                                );
                            }
                        }
                        if report.outcome == "ok" {
                            Ok(Self::ok_resp(inner, &zh))
                        } else {
                            Ok(Self::err_resp(inner, &zh))
                        }
                    }
                }
            }

            _ => Err(PluginError::InvalidArgs(
                "mc_skill 的 action 仅支持 save/list/inspect/run/history/rollback/delete。".into(),
            )),
        }
    }
}

impl NativePlugin for MinecraftPlugin {
    fn manifest(&self) -> PluginManifest {
        PluginManifest {
            id: PLUGIN_ID.to_owned(),
            version: PLUGIN_VERSION.to_owned(),
            display_name: "Minecraft L1".to_owned(),
            description: "纯 Rust Minecraft L1 热重载插件（L2 v2 WS、23 正交原语、声明式技能引擎与双入口陪玩）".to_owned(),
            requires_feature: None,
        }
    }

    fn init(&self, settings_val: &Value) -> Result<(), PluginError> {
        let mut config: MinecraftPluginConfig = if settings_val.is_null() {
            MinecraftPluginConfig::default()
        } else {
            serde_json::from_value(settings_val.clone()).map_err(|e| {
                PluginError::InvalidArgs(format!("invalid plugin-minecraft settings: {e}"))
            })?
        };
        let parsed_ws = config.validate().map_err(PluginError::InvalidArgs)?;

        let data_dir = config
            .data_dir
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(PathBuf::from)
            .or_else(|| {
                std::env::var("SILIAN_PLUGIN_DATA_DIR")
                    .ok()
                    .map(|s| s.trim().to_owned())
                    .filter(|s| !s.is_empty())
                    .map(PathBuf::from)
            })
            .or_else(|| self.default_data_dir.clone())
            .unwrap_or_else(|| std::env::temp_dir().join("silian-plugin-minecraft"));

        let db = Arc::new(McStateDb::open(&data_dir)?);
        let trace = Arc::new(TraceLogger::open(&data_dir));
        let token_now = config.read_l2_token();
        if !token_now.is_empty() {
            trace.register_secret(&token_now);
        }

        let runtime = Arc::new(
            tokio::runtime::Builder::new_multi_thread()
                .worker_threads(2)
                .enable_all()
                .build()
                .map_err(|e| PluginError::Execution(format!("create tokio runtime failed: {e}")))?,
        );

        let token_env_name = config.l2_token_env.clone();
        let trace_for_tok = Arc::clone(&trace);
        let token_provider: Arc<dyn Fn() -> String + Send + Sync> = Arc::new(move || {
            let tok = std::env::var(&token_env_name)
                .ok()
                .map(|s| s.trim().to_owned())
                .unwrap_or_default();
            if !tok.is_empty() {
                trace_for_tok.register_secret(&tok);
            }
            tok
        });

        let l2 = L2WsClient::start(
            runtime,
            parsed_ws,
            token_provider,
            config.l2_reconnect_base_ms,
            config.l2_ping_interval_ms,
        );

        let lease = BodyLeaseManager::new();
        // Register disconnect self-healing hook: immediately cancel active L1 job & release Lease!
        let lease_on_disc = Arc::clone(&lease);
        let trace_on_disc = Arc::clone(&trace);
        l2.on_disconnect(Arc::new(move || {
            let had_active = lease_on_disc.cancel_for_disconnect();
            if had_active {
                let tr = TraceLogger::new_trace_id();
                trace_on_disc.record(&TraceRecord {
                    ts_ms: effective_now_ms(0),
                    trace_id: &tr,
                    event: "l2_disconnect_self_heal",
                    tool: None,
                    skill: None,
                    l2_op: None,
                    elapsed_ms: None,
                    status: "cancelled",
                    error_code: Some("cancelled(l2_disconnected)"),
                });
            }
        }));

        let trail = Arc::new(BreadcrumbTrail::new());
        let chat_limiter = Arc::new(ChatRateLimiter::new());
        let mc_enabled = Arc::new(AtomicBool::new(false));
        let is_singleplayer = Arc::new(AtomicBool::new(false));
        let host_slot: Arc<Mutex<Option<Arc<dyn PluginHost>>>> = Arc::new(Mutex::new(None));
        let shutdown = Arc::new(AtomicBool::new(false));

        let ev_ctx = Arc::new(EventLoopContext {
            config: config.clone(),
            l2: l2.clone(),
            lease: Arc::clone(&lease),
            trace: Arc::clone(&trace),
            chat_limiter: Arc::clone(&chat_limiter),
            mc_enabled: Arc::clone(&mc_enabled),
            is_singleplayer: Arc::clone(&is_singleplayer),
            host_slot: Arc::clone(&host_slot),
            shutdown: Arc::clone(&shutdown),
        });
        spawn_l2_event_loop(ev_ctx);

        let inner = Arc::new(PluginInner {
            data_dir,
            config,
            db,
            l2,
            lease,
            trail,
            trace,
            chat_limiter,
            kv: Mutex::new(RuntimeKvState::default()),
            mc_enabled,
            is_singleplayer,
            host_slot,
            shutdown,
            highlights: Mutex::new(Vec::new()),
        });

        let mut g = self.inner.write().unwrap_or_else(|e| e.into_inner());
        if let Some(old) = g.take() {
            old.shutdown.store(true, Ordering::Release);
            old.l2.shutdown();
        }
        *g = Some(inner);
        Ok(())
    }

    fn on_host_ready(&self, host: Arc<dyn PluginHost>) -> Result<(), PluginError> {
        let inner = self.require_inner()?;
        let mut g = inner.host_slot.lock().unwrap_or_else(|e| e.into_inner());
        *g = Some(host);
        Ok(())
    }

    fn shutdown(&self) -> Result<(), PluginError> {
        let old = {
            let mut g = self.inner.write().unwrap_or_else(|e| e.into_inner());
            g.take()
        };
        if let Some(inner) = old {
            inner.shutdown.store(true, Ordering::Release);
            let _ = inner.lease.cancel_for_disconnect();
            inner.l2.shutdown();
        }
        Ok(())
    }

    fn health(&self) -> PluginHealth {
        let Ok(inner) = self.require_inner() else {
            return PluginHealth::unhealthy("not_initialized");
        };
        let conn = inner.l2.connection_state().as_str();
        let enabled = inner.mc_enabled.load(Ordering::Acquire);
        let sp = inner.is_singleplayer.load(Ordering::Acquire);
        PluginHealth {
            ok: true,
            detail: Some(format!(
                "engine=rust_l1_v2 l2={conn} mc_enabled={enabled} singleplayer={sp}"
            )),
        }
    }

    fn tools(&self) -> Vec<ToolSpec> {
        let Ok(inner) = self.require_inner() else {
            return Vec::new();
        };
        build_mc_tool_specs(
            inner.mc_enabled.load(Ordering::Acquire),
            inner.is_singleplayer.load(Ordering::Acquire),
        )
    }

    fn call_tool(
        &self,
        host: &dyn PluginHost,
        req: &PluginToolCallRequest,
    ) -> Result<PluginToolCallResponse, PluginError> {
        let inner = self.require_inner()?;
        self.dispatch_tool(&inner, host, req)
    }

    fn commands(&self) -> Vec<PluginCommandSpec> {
        vec![PluginCommandSpec {
            name: "/mc".to_owned(),
            aliases: Vec::new(),
            description: "控制 Minecraft 陪玩模式（on / off / play [分钟] / end / stop / status）"
                .to_owned(),
            owner_only: true,
            private_only: true,
            group_only: false,
            requires_feature: None,
        }]
    }

    fn handle_command(
        &self,
        host: &dyn PluginHost,
        req: &PluginCommandRequest,
    ) -> Result<PluginCommandResponse, PluginError> {
        if !req.command.eq_ignore_ascii_case("/mc") {
            return Ok(PluginCommandResponse::unhandled());
        }
        if !req.is_owner || req.audience_kind != "private" {
            return Err(PluginError::Forbidden(
                "/mc 命令仅限主人在私聊中使用。".into(),
            ));
        }

        let inner = self.require_inner()?;
        let now = effective_now_ms(req.now_ms);
        let trace_id = TraceLogger::new_trace_id();
        let mut parts = req.args.split_whitespace();
        let sub = parts.next().unwrap_or("status").to_ascii_lowercase();

        let reply = match sub.as_str() {
            "on" => {
                {
                    let mut kv = inner.kv.lock().unwrap_or_else(|e| e.into_inner());
                    kv.mc_enabled = true;
                }
                inner.sync_kv()?;
                inner.probe_singleplayer_and_notify(Some(host), &trace_id);
                inner.notify_tools_if_host(Some(host));
                let tool_count =
                    build_mc_tool_specs(true, inner.is_singleplayer.load(Ordering::Acquire)).len();
                inner.scrub(&format!(
                    "已开启 Minecraft 模式，当前已挂载 {tool_count} 个语义工具（L2：{}）。",
                    inner.l2.connection_state().label_zh()
                ))
            }

            "off" => {
                let _ = inner.l2.runtime().block_on(inner.lease.emergency_stop(
                    true,
                    Some(&inner.l2),
                    Some(&trace_id),
                ));
                {
                    let mut kv = inner.kv.lock().unwrap_or_else(|e| e.into_inner());
                    kv.mc_enabled = false;
                }
                inner.sync_kv()?;
                inner.notify_tools_if_host(Some(host));
                inner.scrub("已关闭 Minecraft L0 模式并卸载全部工具（保留客户端基础自保自治）。")
            }

            "play" => {
                let mins = parts.next().and_then(|s| s.parse::<u32>().ok());
                inner.start_session(
                    host,
                    mins,
                    &req.conversation,
                    &req.actor,
                    now,
                    req.tz_offset_ms,
                    &trace_id,
                )?
            }

            "end" => inner.end_session(host, true, "手动结束", now, &trace_id)?,

            "stop" => {
                let _ = inner.l2.runtime().block_on(inner.lease.emergency_stop(
                    false,
                    Some(&inner.l2),
                    Some(&trace_id),
                ));
                let was_session = {
                    let mut kv = inner.kv.lock().unwrap_or_else(|e| e.into_inner());
                    let prev = kv.session_active;
                    kv.session_active = false;
                    kv.session_expires_ms = 0;
                    prev
                };
                inner.sync_kv()?;
                if was_session {
                    let _ = host.release_external_lock(PLUGIN_ID, MC_LOCK_ID, now);
                }
                inner.scrub("已执行最高优先级急停，停止全部动作并释放活动锁。")
            }

            "status" => {
                let conn_zh = inner.l2.connection_state().label_zh();
                let active_task = inner
                    .lease
                    .active_info()
                    .map(|i| i.label)
                    .unwrap_or_else(|| "空闲".to_owned());
                let skill_cnt = inner.db.list_skills().map(|v| v.len()).unwrap_or(0);
                let last_ep = inner
                    .db
                    .latest_episode()
                    .ok()
                    .flatten()
                    .map(|e| e.summary)
                    .unwrap_or_else(|| "暂无游玩记录".to_owned());
                let last_tr = inner
                    .trace
                    .last_trace_id()
                    .unwrap_or_else(|| trace_id.clone());

                let body_part = if inner.l2.is_connected() {
                    if let Ok(data) = inner.l2.runtime().block_on(inner.l2.query(
                        &["body"],
                        None,
                        Some(&trace_id),
                        Duration::from_secs(2),
                    )) {
                        let views = data.get("views").unwrap_or(&data);
                        let b: BodyView = views
                            .get("body")
                            .cloned()
                            .and_then(|v| serde_json::from_value(v).ok())
                            .unwrap_or_default();
                        format!("生命 {:.0}/{:.0}、饱食 {}", b.health, b.max_health, b.food)
                    } else {
                        "暂未读取到身体状态".to_owned()
                    }
                } else {
                    "客户端离线".to_owned()
                };

                inner.scrub(&format!(
                    "MC 状态：客户端{conn_zh}，当前任务：{active_task}，{body_part}，已学技能 {skill_cnt} 个，最近一局：{last_ep}（trace:{last_tr}）。"
                ))
            }

            _ => inner.scrub("用法：/mc on | off | play [分钟] | end | stop | status"),
        };

        inner.trace.record(&TraceRecord {
            ts_ms: now,
            trace_id: &trace_id,
            event: "command",
            tool: Some("/mc"),
            skill: None,
            l2_op: None,
            elapsed_ms: None,
            status: "ok",
            error_code: None,
        });

        Ok(PluginCommandResponse::text(reply))
    }

    fn collect_l4_context(
        &self,
        _host: &dyn PluginHost,
        req: &PluginContextHookRequest,
    ) -> Result<PluginContextHookResponse, PluginError> {
        let Ok(inner) = self.require_inner() else {
            return Ok(PluginContextHookResponse::default());
        };
        let is_authorized_surface = req.audience_kind == "private"
            || req
                .conversation
                .starts_with(&format!("plugin:{PLUGIN_ID}:"));
        if !req.is_owner || !is_authorized_surface {
            return Ok(PluginContextHookResponse::default());
        }

        let now = effective_now_ms(req.now_ms);
        let kv = inner.kv.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let session_valid = kv.session_active && now < kv.session_expires_ms;
        if !kv.mc_enabled && !session_valid {
            return Ok(PluginContextHookResponse::default());
        }

        let mut snippets = Vec::new();
        let mut head = if session_valid {
            let until = format_hhmm(kv.session_expires_ms, req.tz_offset_ms);
            format!("[MC会话进行中 · 至 {until}]")
        } else {
            "[Minecraft 模式已开启]".to_owned()
        };

        if inner.l2.is_connected()
            && let Ok(data) = inner.l2.runtime().block_on(inner.l2.query(
                &["body", "inventory"],
                None,
                None,
                Duration::from_secs(2),
            ))
        {
            let views = data.get("views").unwrap_or(&data);
            if let Some(body) = views
                .get("body")
                .cloned()
                .and_then(|v| serde_json::from_value::<BodyView>(v).ok())
            {
                let inv: InventoryView = views
                    .get("inventory")
                    .cloned()
                    .and_then(|v| serde_json::from_value(v).ok())
                    .unwrap_or_default();
                let held_zh = inv
                    .held_item_id()
                    .or(body.held.as_deref())
                    .map(friendly_mc_name)
                    .unwrap_or_else(|| "空手".to_owned());
                head.push_str(&format!(
                    " Minecraft 状态：生命 {:.0}/{:.0}，饱食 {}，手持{held_zh}。",
                    body.health, body.max_health, body.food
                ));
            }
        } else {
            head.push_str(" Minecraft 游玩上下文已就绪。");
        }
        snippets.push(inner.scrub(&head));

        if let Ok(skills) = inner.db.list_skills()
            && !skills.is_empty()
        {
            let items: Vec<String> = skills
                .into_iter()
                .take(8)
                .map(|s| {
                    let total = s.success_count.saturating_add(s.fail_count);
                    if total > 0 {
                        let pct = (s.success_count.saturating_mul(100)) / total;
                        format!("{}({pct}%)", s.name)
                    } else {
                        format!("{}(新)", s.name)
                    }
                })
                .collect();
            snippets.push(inner.scrub(&format!(
                "已掌握 MC 技能（优先复用或修订）：{}。",
                items.join("、")
            )));
        }

        Ok(PluginContextHookResponse {
            snippets,
            active_kb_namespaces: vec![inner.config.kb_namespace.clone()],
        })
    }

    fn active_kb_namespaces(&self, req: &PluginContextHookRequest) -> Vec<String> {
        let Ok(inner) = self.require_inner() else {
            return Vec::new();
        };
        let is_authorized_surface = req.audience_kind == "private"
            || req
                .conversation
                .starts_with(&format!("plugin:{PLUGIN_ID}:"));
        if !req.is_owner || !is_authorized_surface {
            return Vec::new();
        }
        let now = effective_now_ms(req.now_ms);
        let kv = inner.kv.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let session_valid = kv.session_active && now < kv.session_expires_ms;
        if kv.mc_enabled || session_valid {
            vec![inner.config.kb_namespace.clone()]
        } else {
            Vec::new()
        }
    }

    fn on_tick(&self, host: &dyn PluginHost, now_ms: i64) -> Result<(), PluginError> {
        let Ok(inner) = self.require_inner() else {
            return Ok(());
        };
        let now = effective_now_ms(now_ms);
        let should_expire = {
            let kv = inner.kv.lock().unwrap_or_else(|e| e.into_inner());
            kv.session_active && now >= kv.session_expires_ms
        };
        if should_expire {
            let trace_id = TraceLogger::new_trace_id();
            let _ = inner.end_session(host, true, "到达预设时长自动结束", now, &trace_id)?;
        }
        Ok(())
    }
}
