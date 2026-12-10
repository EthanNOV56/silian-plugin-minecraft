//! Dual-entry in-game chat listener, instant `#停止`/`#决斗` commands,
//! minimal `SurvivalReflex`, and world-state singleplayer/multiplayer watcher.

use crate::{
    config::{MinecraftPluginConfig, PLUGIN_ID},
    l2_protocol::{
        GameChatData, GameDamageData, InventoryView, L2Event, build_attack_duel_payload,
        detect_singleplayer, normalize_mc_id,
    },
    lease::{BodyLeaseManager, LeasePriority},
    scrub::scrub_l0_text,
    trace_log::{TraceLogger, TraceRecord},
    ws_client::L2WsClient,
};
use serde_json::{Value, json};
use silian_plugin_api::{DEFAULT_TZ_OFFSET_MS, PluginHost, PluginInboundChatReq};
use std::{
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, Ordering},
    },
    time::{Duration, Instant},
};
use tokio::sync::broadcast;

pub const CHAT_RATE_LIMIT: Duration = Duration::from_secs(2);
const LOW_HEALTH_THRESHOLD: f64 = 8.0;

/// Rate limiter for outbound in-game `chat` actions (2s minimum interval).
pub struct ChatRateLimiter {
    last_sent: Mutex<Option<Instant>>,
}

impl Default for ChatRateLimiter {
    fn default() -> Self {
        Self::new()
    }
}

impl ChatRateLimiter {
    pub fn new() -> Self {
        Self {
            last_sent: Mutex::new(None),
        }
    }

    pub fn try_acquire(&self) -> bool {
        let mut g = self.last_sent.lock().unwrap_or_else(|e| e.into_inner());
        let now = Instant::now();
        if let Some(prev) = *g
            && now.duration_since(prev) < CHAT_RATE_LIMIT
        {
            return false;
        }
        *g = Some(now);
        true
    }
}

/// Sanitize a Minecraft player name into a safe surface_id suffix (`mc-peer-<sanitized>`).
pub fn sanitize_surface_suffix(name: &str) -> String {
    let clean: String = name
        .trim()
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-')
        .take(24)
        .map(|c| c.to_ascii_lowercase())
        .collect();
    if clean.is_empty() {
        "guest".to_owned()
    } else {
        clean
    }
}

pub struct EventLoopContext {
    pub config: MinecraftPluginConfig,
    pub l2: L2WsClient,
    pub lease: Arc<BodyLeaseManager>,
    pub trace: Arc<TraceLogger>,
    pub chat_limiter: Arc<ChatRateLimiter>,
    pub mc_enabled: Arc<AtomicBool>,
    pub is_singleplayer: Arc<AtomicBool>,
    pub host_slot: Arc<Mutex<Option<Arc<dyn PluginHost>>>>,
    pub shutdown: Arc<AtomicBool>,
}

/// Spawn the background L2 event dispatcher onto the plugin's Tokio runtime.
pub fn spawn_l2_event_loop(ctx: Arc<EventLoopContext>) {
    let mut rx = ctx.l2.subscribe_events();
    let rt = Arc::clone(ctx.l2.runtime());
    rt.spawn(async move {
        while !ctx.shutdown.load(Ordering::Acquire) {
            match rx.recv().await {
                Ok(ev) => {
                    handle_l2_event(Arc::clone(&ctx), ev).await;
                }
                Err(broadcast::error::RecvError::Lagged(_)) => continue,
                Err(broadcast::error::RecvError::Closed) => break,
            }
        }
    });
}

fn apply_singleplayer_state(ctx: &EventLoopContext, sp: bool) {
    let prev = ctx.is_singleplayer.swap(sp, Ordering::AcqRel);
    if prev != sp && ctx.mc_enabled.load(Ordering::Acquire) {
        let host_opt = ctx
            .host_slot
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(host) = host_opt {
            let _ = host.notify_tools_changed(PLUGIN_ID);
        }
    }
}

async fn handle_l2_event(ctx: Arc<EventLoopContext>, ev: L2Event) {
    match ev.topic.as_str() {
        "game.chat" => {
            let Ok(chat) = serde_json::from_value::<GameChatData>(ev.data) else {
                return;
            };
            if chat.is_system {
                return;
            }
            handle_game_chat(ctx, chat, ev.ts_ms).await;
        }
        "game.damage" => {
            let Ok(dmg) = serde_json::from_value::<GameDamageData>(ev.data) else {
                return;
            };
            handle_survival_reflex(ctx, dmg, ev.ts_ms).await;
        }
        "game.world_state" => {
            let new_sp = ev
                .data
                .get("mode")
                .and_then(Value::as_str)
                .and_then(|m| {
                    let low = m.trim().to_ascii_lowercase();
                    if low == "singleplayer" {
                        Some(true)
                    } else if low == "multiplayer" {
                        Some(false)
                    } else {
                        None
                    }
                })
                .or_else(|| {
                    ev.data
                        .get("online_players")
                        .and_then(Value::as_array)
                        .map(|arr| arr.len() <= 1)
                });
            if let Some(sp) = new_sp {
                apply_singleplayer_state(&ctx, sp);
            } else if ev
                .data
                .get("player_present")
                .and_then(Value::as_bool)
                .unwrap_or(false)
            {
                let ctx_bg = Arc::clone(&ctx);
                tokio::spawn(async move {
                    let trace_id = TraceLogger::new_trace_id();
                    if let Ok(qdata) = ctx_bg
                        .l2
                        .query(
                            &["body", "world", "observation"],
                            None,
                            Some(&trace_id),
                            Duration::from_secs(3),
                        )
                        .await
                        && let Some(sp) = detect_singleplayer(&qdata)
                    {
                        apply_singleplayer_state(&ctx_bg, sp);
                    }
                });
            }
        }
        _ => {}
    }
}

async fn handle_game_chat(ctx: Arc<EventLoopContext>, chat: GameChatData, ts_ms: i64) {
    let sender = chat.sender.trim();
    let msg = chat.message.trim();
    if sender.is_empty() || msg.is_empty() {
        return;
    }

    let is_owner = ctx.config.is_owner_mc_name(sender);
    let is_allowed = ctx.config.is_chat_allowed(sender);
    if !is_allowed {
        // Strictly ignore strangers!
        return;
    }

    let trace_id = TraceLogger::new_trace_id();

    // 1. Instant `#停止` — EmergencyStop directly in L1, NEVER calls LLM!
    if msg == "#停止" || msg.starts_with("#停止 ") {
        let _ = ctx
            .lease
            .emergency_stop(false, Some(&ctx.l2), Some(&trace_id))
            .await;
        ctx.trace.record(&TraceRecord {
            ts_ms,
            trace_id: &trace_id,
            event: "game_chat_emergency_stop",
            tool: None,
            skill: None,
            l2_op: Some("action.cancel"),
            elapsed_ms: Some(0),
            status: "ok",
            error_code: None,
        });
        return;
    }

    // 2. `#决斗` — Owner-authorized bounded PvP
    if msg == "#决斗" || msg.starts_with("#决斗 ") {
        if !is_owner {
            return;
        }
        let ctx_bg = Arc::clone(&ctx);
        let target_player = sender.to_owned();
        let tr = trace_id.clone();
        tokio::spawn(async move {
            if let Ok(guard) = ctx_bg
                .lease
                .acquire(
                    "游戏内决斗",
                    LeasePriority::UserAction,
                    Some(&ctx_bg.l2),
                    Some(&tr),
                )
                .await
            {
                let _ = ctx_bg
                    .l2
                    .run_action_and_await(
                        "attack",
                        build_attack_duel_payload(&target_player, 60_000),
                        Some(&tr),
                        Some(guard.cancel_flag()),
                        Some(guard.cancel_notify()),
                        Duration::from_secs(65),
                    )
                    .await;
            }
        });
        return;
    }

    // 3. Normal chat from Owner or `chat_allowlist` when `mc_enabled == true` -> `host.inbound_chat`
    if !ctx.mc_enabled.load(Ordering::Acquire) {
        return;
    }
    let host_opt = ctx
        .host_slot
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clone();
    let Some(host) = host_opt else {
        return;
    };

    let surface_id = if is_owner {
        "mc-owner".to_owned()
    } else {
        format!("mc-peer-{}", sanitize_surface_suffix(sender))
    };

    let req = PluginInboundChatReq {
        surface_id,
        sender_name: sender.to_owned(),
        is_owner,
        text: msg.chars().take(512).collect(),
        now_ms: ts_ms,
        tz_offset_ms: DEFAULT_TZ_OFFSET_MS,
    };

    let l2 = ctx.l2.clone();
    let limiter = Arc::clone(&ctx.chat_limiter);
    let trace = Arc::clone(&ctx.trace);
    let secret = ctx.config.read_l2_token();

    tokio::task::spawn_blocking(move || {
        let resp = host.inbound_chat(PLUGIN_ID, &req);
        match resp {
            Ok(reply) if reply.replied => {
                if let Some(raw_text) = reply.reply_text {
                    let clean = scrub_l0_text(&raw_text, &[secret.as_str()]);
                    let echo: String = clean.chars().take(128).collect();
                    if !echo.is_empty() && !echo.starts_with('/') && limiter.try_acquire() {
                        let l2_inner = l2.clone();
                        let tr_inner = trace_id.clone();
                        let echo_inner = echo.clone();
                        l2.runtime().spawn(async move {
                            let _ = l2_inner
                                .action_start(
                                    "chat",
                                    json!({ "message": echo_inner }),
                                    Some(&tr_inner),
                                    Duration::from_secs(3),
                                )
                                .await;
                        });
                        trace.record(&TraceRecord {
                            ts_ms,
                            trace_id: &trace_id,
                            event: "game_chat_reply",
                            tool: None,
                            skill: None,
                            l2_op: Some("chat"),
                            elapsed_ms: None,
                            status: "ok",
                            error_code: None,
                        });
                    }
                }
            }
            Ok(_) => {}
            Err(_) => {
                trace.record(&TraceRecord {
                    ts_ms,
                    trace_id: &trace_id,
                    event: "game_chat_inbound_err",
                    tool: None,
                    skill: None,
                    l2_op: None,
                    elapsed_ms: None,
                    status: "error",
                    error_code: Some("inbound_chat_failed"),
                });
            }
        }
    });
}

async fn handle_survival_reflex(ctx: Arc<EventLoopContext>, dmg: GameDamageData, ts_ms: i64) {
    if dmg.health <= 0.0 || dmg.health > LOW_HEALTH_THRESHOLD {
        return;
    }
    let trace_id = TraceLogger::new_trace_id();
    let Ok(q) = ctx
        .l2
        .query(
            &["inventory"],
            None,
            Some(&trace_id),
            Duration::from_secs(3),
        )
        .await
    else {
        return;
    };
    let views = q.get("views").unwrap_or(&q);
    let inv: InventoryView = views
        .get("inventory")
        .cloned()
        .and_then(|v| serde_json::from_value(v).ok())
        .unwrap_or_default();

    let Some(food_item) = inv.find_food_item().and_then(|f| normalize_mc_id(&f)) else {
        // No food available — still preempt risky BackgroundTask if running
        let is_bg = ctx
            .lease
            .active_info()
            .is_some_and(|i| i.priority == LeasePriority::BackgroundTask);
        if is_bg {
            let _ = ctx
                .lease
                .acquire(
                    "低血量止损",
                    LeasePriority::SurvivalReflex,
                    Some(&ctx.l2),
                    Some(&trace_id),
                )
                .await;
        }
        return;
    };

    if let Ok(guard) = ctx
        .lease
        .acquire(
            "安全自保进食",
            LeasePriority::SurvivalReflex,
            Some(&ctx.l2),
            Some(&trace_id),
        )
        .await
    {
        let _ = ctx
            .l2
            .action_start(
                "equip",
                json!({ "item": food_item }),
                Some(&trace_id),
                Duration::from_secs(3),
            )
            .await;
        let _ = ctx
            .l2
            .run_action_and_await(
                "use_item",
                json!({ "item": food_item }),
                Some(&trace_id),
                Some(guard.cancel_flag()),
                Some(guard.cancel_notify()),
                Duration::from_secs(5),
            )
            .await;
        ctx.trace.record(&TraceRecord {
            ts_ms,
            trace_id: &trace_id,
            event: "survival_reflex_eat",
            tool: None,
            skill: None,
            l2_op: Some("use_item"),
            elapsed_ms: None,
            status: "ok",
            error_code: None,
        });
    }
}
