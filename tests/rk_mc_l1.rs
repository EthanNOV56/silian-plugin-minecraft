#![allow(
    clippy::unwrap_used,
    clippy::expect_used,
    clippy::panic,
    clippy::indexing_slicing,
    clippy::string_slice
)]

//! Offline acceptance test suite for pure-Rust `silian-plugin-minecraft`.
//!
//! Uses fixed neutral synthetic identities and a deterministic virtual clock (`NOW_MS = 1_764_600_000_000`).

use serde_json::{Value, json};
use silian_plugin_api::{
    NativePlugin, PluginCommandRequest, PluginContextHookRequest, PluginError,
    PluginEvolutionEvidenceReq, PluginHost, PluginInboundChatReq, PluginInboundChatResp,
    PluginLlmRequest, PluginLlmResponse, PluginMediaRequest, PluginMediaResponse,
    PluginPresenceSnapshot, PluginToolCallRequest,
};
use silian_plugin_minecraft::{
    MinecraftPlugin,
    config::PLUGIN_ID,
    test_support::{FakeL2State, FakeL2WsServer},
};
use silian_protocol::{ExternalActivityLockReq, OutboundSegment, ProactiveCandidateCreateReq};
use std::{
    path::PathBuf,
    sync::{
        Arc, Mutex,
        atomic::{AtomicUsize, Ordering},
    },
    thread,
    time::{Duration, Instant},
};

const NOW_MS: i64 = 1_764_600_000_000;
const TZ_UTC8: i64 = 28_800_000;
const TZ_UTC0: i64 = 0;
const TZ_UTC9: i64 = 32_400_000;
const SENTINEL_TOKEN: &str = "SENTINEL_MC_TOKEN_99887766";

fn temp_dir(tag: &str) -> PathBuf {
    let p = std::env::temp_dir().join(format!(
        "silian-mc-rk-{tag}-{}",
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
    ));
    std::fs::create_dir_all(&p).unwrap();
    p
}

#[derive(Default)]
struct RecordingHost {
    locks: Mutex<Vec<String>>,
    released_locks: Mutex<Vec<String>>,
    tools_changed_count: AtomicUsize,
    inbound_chats: Mutex<Vec<PluginInboundChatReq>>,
    media_requests: Mutex<Vec<PluginMediaRequest>>,
    evolution_evidences: Mutex<Vec<PluginEvolutionEvidenceReq>>,
    proactive_enqueued: Mutex<Vec<ProactiveCandidateCreateReq>>,
    outbound_sent: Mutex<Vec<Vec<OutboundSegment>>>,
}

impl PluginHost for RecordingHost {
    fn get_presence(
        &self,
        _plugin_id: &str,
        now_ms: i64,
    ) -> Result<PluginPresenceSnapshot, PluginError> {
        Ok(PluginPresenceSnapshot {
            presence: "idle".into(),
            current_activity: None,
            current_location: None,
            active_external_lock: self.locks.lock().unwrap().last().cloned(),
            now_ms,
            tz_offset_ms: TZ_UTC8,
            location_display_name: None,
            location_indoor: None,
            weather_label: None,
            lighting_band: None,
            local_hour: None,
            sleep_phase: None,
            activity_summary: None,
        })
    }

    fn acquire_external_lock(
        &self,
        _plugin_id: &str,
        req: &ExternalActivityLockReq,
        _now_ms: i64,
    ) -> Result<Value, PluginError> {
        self.locks.lock().unwrap().push(req.lock_id.clone());
        Ok(json!({ "ok": true, "lock_id": req.lock_id }))
    }

    fn release_external_lock(
        &self,
        _plugin_id: &str,
        lock_id: &str,
        _now_ms: i64,
    ) -> Result<Value, PluginError> {
        self.locks.lock().unwrap().retain(|l| l != lock_id);
        self.released_locks.lock().unwrap().push(lock_id.to_owned());
        Ok(json!({ "ok": true }))
    }

    fn is_feature_enabled(
        &self,
        _plugin_id: &str,
        _scope: &str,
        _feature: &str,
    ) -> Result<bool, PluginError> {
        Ok(true)
    }

    fn enqueue_rich_outbound(
        &self,
        _plugin_id: &str,
        _conversation: &str,
        segments: &[OutboundSegment],
        _now_ms: i64,
    ) -> Result<(String, String), PluginError> {
        self.outbound_sent.lock().unwrap().push(segments.to_vec());
        Ok(("m-1".into(), "a-1".into()))
    }

    fn llm_complete(
        &self,
        _plugin_id: &str,
        _req: &PluginLlmRequest,
        _now_ms: i64,
    ) -> Result<PluginLlmResponse, PluginError> {
        Ok(PluginLlmResponse {
            text: "中性回复。".into(),
            model: "mock-llm".into(),
        })
    }

    fn media_complete(
        &self,
        _plugin_id: &str,
        req: &PluginMediaRequest,
        _now_ms: i64,
    ) -> Result<PluginMediaResponse, PluginError> {
        self.media_requests.lock().unwrap().push(req.clone());
        Ok(PluginMediaResponse {
            text: "前方是一片明亮的草地和几棵橡树，旁边还有一片缓坡。".into(),
            model: "mock-vision".into(),
            slot: req.slot.clone(),
        })
    }

    fn record_evolution_evidence(
        &self,
        _plugin_id: &str,
        req: &PluginEvolutionEvidenceReq,
    ) -> Result<(), PluginError> {
        self.evolution_evidences.lock().unwrap().push(req.clone());
        Ok(())
    }

    fn enqueue_proactive_candidate(
        &self,
        _plugin_id: &str,
        req: &ProactiveCandidateCreateReq,
        _now_ms: i64,
    ) -> Result<Value, PluginError> {
        self.proactive_enqueued.lock().unwrap().push(req.clone());
        Ok(json!({ "ok": true }))
    }

    fn inbound_chat(
        &self,
        _plugin_id: &str,
        req: &PluginInboundChatReq,
    ) -> Result<PluginInboundChatResp, PluginError> {
        self.inbound_chats.lock().unwrap().push(req.clone());
        Ok(PluginInboundChatResp {
            replied: true,
            reply_text: Some("收到啦，我这就去看看！".to_owned()),
            suppression_reason: None,
        })
    }

    fn notify_tools_changed(&self, _plugin_id: &str) -> Result<(), PluginError> {
        self.tools_changed_count.fetch_add(1, Ordering::SeqCst);
        Ok(())
    }
}

fn owner_cmd(args: &str, now_ms: i64, tz_offset_ms: i64) -> PluginCommandRequest {
    PluginCommandRequest {
        command: "/mc".into(),
        args: args.into(),
        conversation: "conv:private:owner_demo".into(),
        audience_kind: "private".into(),
        actor: "actor:owner_demo".into(),
        person_id: "person:owner_demo".into(),
        is_owner: true,
        now_ms,
        tz_offset_ms,
        sender_display_name: None,
        mentions: Vec::new(),
        group_roster: Vec::new(),
    }
}

fn owner_tool(
    name: &str,
    arguments: Value,
    now_ms: i64,
    tz_offset_ms: i64,
) -> PluginToolCallRequest {
    PluginToolCallRequest {
        tool_name: name.into(),
        arguments,
        conversation: "conv:private:owner_demo".into(),
        audience_kind: "private".into(),
        actor: "actor:owner_demo".into(),
        person_id: "person:owner_demo".into(),
        is_owner: true,
        now_ms,
        tz_offset_ms,
        timeout_ms: 15_000,
    }
}

fn owner_l4_req(now_ms: i64, tz_offset_ms: i64) -> PluginContextHookRequest {
    PluginContextHookRequest {
        conversation: "conv:private:owner_demo".into(),
        audience_kind: "private".into(),
        actor: "actor:owner_demo".into(),
        person_id: "person:owner_demo".into(),
        is_owner: true,
        presented_preview: "我们在 Minecraft 里干点啥".into(),
        now_ms,
        tz_offset_ms,
    }
}

fn make_token_env_name(tag: &str) -> String {
    format!("SILIAN_MC_TEST_TOK_{}", tag.to_ascii_uppercase())
}

#[test]
fn rk_11_dynamic_tool_mounting_singleplayer_toggle_and_zero_leak_boundary() {
    let dir = temp_dir("rk11");
    let env_name = make_token_env_name("RK11");
    let plugin = MinecraftPlugin::with_data_dir(dir.clone());
    let host = Arc::new(RecordingHost::default());

    let srv = FakeL2WsServer::start(FakeL2State {
        expected_token: String::new(),
        raw_leak_in_held: Some(
            "铁镐 minecraft:iron_pickaxe (123.4, 64.0, -88.5) slot=5 E_NO_STAND".to_owned(),
        ),
        ..FakeL2State::default()
    })
    .unwrap();

    plugin
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_token_env": env_name,
            "l2_reconnect_base_ms": 50,
            "owner_mc_name": "DemoOwner",
            "chat_allowlist": ["DemoBuddy"],
            "follow_allowlist": ["DemoBuddy"],
        }))
        .unwrap();
    plugin.on_host_ready(host.clone()).unwrap();
    assert!(plugin.wait_l2_connected(Duration::from_secs(3)));

    // 1. Initial state (`/mc off`): ZERO mc_* tools mounted!
    assert_eq!(plugin.tools().len(), 0);

    // 2. `/mc on` mounts exact 23 orthogonal tools in multiplayer and fires notify_tools_changed.
    let on_resp = plugin
        .handle_command(host.as_ref(), &owner_cmd("on", NOW_MS, TZ_UTC8))
        .unwrap();
    assert!(on_resp.handled);
    assert_eq!(plugin.tools().len(), 23);
    assert!(plugin.tools().iter().any(|t| t.name == "mc_follow"));
    assert!(host.tools_changed_count.load(Ordering::SeqCst) >= 1);

    // 3. Coordinate input strictly rejected BEFORE touching L2!
    let calls_before = srv.recorded_calls().len();
    let coord_err = plugin.call_tool(
        host.as_ref(),
        &owner_tool(
            "mc_goto",
            json!({ "target": "10, 64, -5" }),
            NOW_MS,
            TZ_UTC8,
        ),
    );
    assert!(matches!(coord_err, Err(PluginError::InvalidArgs(_))));
    assert_eq!(srv.recorded_calls().len(), calls_before);

    // 4. `mc_status` & `mc_break` strictly scrub coords, slots, minecraft: IDs, E_* enums.
    let st = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_status", json!({ "view": "body" }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert!(!st.is_error, "{}", st.text);
    assert!(!st.text.contains("123.4"), "{}", st.text);
    assert!(!st.text.contains("slot=5"), "{}", st.text);
    assert!(!st.text.contains("minecraft:"), "{}", st.text);
    assert!(!st.text.contains("E_NO_STAND"), "{}", st.text);

    let brk = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_break",
                json!({ "target": "橡木原木", "max_blocks": 4 }),
                NOW_MS,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(!brk.is_error, "{}", brk.text);

    // 5. Switch L2 world to singleplayer -> hides `mc_follow` (22 tools) & fires notify_tools_changed!
    let notifies_before = host.tools_changed_count.load(Ordering::SeqCst);
    srv.update_state(|s| s.mode = "singleplayer".into());
    let _ = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_status", json!({ "view": "body" }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert_eq!(plugin.tools().len(), 22);
    assert!(!plugin.tools().iter().any(|t| t.name == "mc_follow"));
    assert!(host.tools_changed_count.load(Ordering::SeqCst) > notifies_before);

    // 6. `/mc off` unloads ALL tools (0 tools) and sends action.cancel(preserve_local_autonomy=true).
    let _ = plugin
        .handle_command(host.as_ref(), &owner_cmd("off", NOW_MS, TZ_UTC8))
        .unwrap();
    assert_eq!(plugin.tools().len(), 0);
    let cancels = srv.cancel_calls();
    assert!(
        cancels
            .iter()
            .any(|c| c.get("preserve_local_autonomy").and_then(Value::as_bool) == Some(true)),
        "expected preserve_local_autonomy=true on /mc off, got {cancels:?}"
    );

    plugin.shutdown().unwrap();
    srv.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn rk_12_body_lease_preemption_emergency_stop_and_l2_disconnect_self_heal() {
    let dir = temp_dir("rk12");
    let srv = FakeL2WsServer::start(FakeL2State {
        expected_token: String::new(),
        action_delay_ms: 800,
        ..FakeL2State::default()
    })
    .unwrap();

    let plugin = Arc::new(MinecraftPlugin::with_data_dir(dir.clone()));
    let host = Arc::new(RecordingHost::default());
    plugin
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_reconnect_base_ms": 50,
            "owner_mc_name": "DemoOwner",
        }))
        .unwrap();
    plugin.on_host_ready(host.clone()).unwrap();
    assert!(plugin.wait_l2_connected(Duration::from_secs(3)));
    plugin
        .handle_command(host.as_ref(), &owner_cmd("on", NOW_MS, TZ_UTC8))
        .unwrap();

    // 1. Start slow background `mc_explore` in worker thread.
    let p_bg = Arc::clone(&plugin);
    let h_bg = Arc::clone(&host);
    let explore_handle = thread::spawn(move || {
        p_bg.call_tool(
            h_bg.as_ref(),
            &owner_tool("mc_explore", json!({ "steps": 3 }), NOW_MS, TZ_UTC8),
        )
    });

    // Wait until Lease is occupied by `mc_explore`
    let wait_start = Instant::now();
    while plugin.active_lease_label().is_none() && wait_start.elapsed() < Duration::from_secs(2) {
        thread::sleep(Duration::from_millis(15));
    }
    assert!(plugin.active_lease_label().is_some());

    // 2. Concurrent same-priority BackgroundTask (`mc_fight`) returns friendly busy error without interrupting!
    let busy_res = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_fight", json!({ "duration_s": 10 }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert!(busy_res.is_error, "expected busy error: {}", busy_res.text);
    assert!(busy_res.text.contains("正在执行"), "{}", busy_res.text);

    // 3. Higher-priority `mc_place` (UserAction) preempts `mc_explore` cleanly!
    srv.update_state(|s| s.action_delay_ms = 20);
    let place_res = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_place", json!({ "block": "工作台" }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert!(
        !place_res.is_error,
        "expected mc_place preemption ok: {}",
        place_res.text
    );
    let _ = explore_handle.join().unwrap();

    // 4. L2 sudden disconnect self-heals immediately (clears Lease & sets cancelled(l2_disconnected)),
    //    then reconnects automatically when server resumes!
    srv.update_state(|s| s.action_delay_ms = 1_500);
    let p_bg2 = Arc::clone(&plugin);
    let h_bg2 = Arc::clone(&host);
    let explore_handle2 = thread::spawn(move || {
        p_bg2.call_tool(
            h_bg2.as_ref(),
            &owner_tool("mc_explore", json!({ "steps": 3 }), NOW_MS, TZ_UTC8),
        )
    });
    let wait_start2 = Instant::now();
    while plugin.active_lease_label().is_none() && wait_start2.elapsed() < Duration::from_secs(2) {
        thread::sleep(Duration::from_millis(15));
    }
    assert!(plugin.active_lease_label().is_some());

    let conns_before = srv.connections_accepted();
    srv.drop_active_connection(true);
    let res2 = explore_handle2.join().unwrap().unwrap();
    assert!(
        res2.is_error || res2.text.contains("中止") || res2.text.contains("未连接"),
        "{}",
        res2.text
    );
    assert!(
        plugin.active_lease_label().is_none(),
        "Lease MUST be released immediately on L2 disconnect!"
    );
    assert_eq!(
        plugin.last_lease_cancel_reason().as_deref(),
        Some("cancelled(l2_disconnected)")
    );

    // Resume server accepts -> L1 reconnects via exponential backoff!
    srv.update_state(|s| s.action_delay_ms = 0);
    srv.resume_accepts();
    assert!(
        plugin.wait_l2_connected(Duration::from_secs(4)),
        "L1 WS client should auto-reconnect after L2 comes back"
    );
    assert!(srv.connections_accepted() > conns_before);

    plugin.shutdown().unwrap();
    srv.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn rk_13_declarative_skill_engine_dag_cycle_rejection_control_flow_and_rollback() {
    let dir = temp_dir("rk13");
    let mut initial = FakeL2State {
        expected_token: String::new(),
        ..FakeL2State::default()
    };
    initial
        .auto_grant_on_action
        .insert("break".into(), ("minecraft:oak_log".into(), 6));
    initial.fail_action_once = Some("craft".into());
    initial.fail_action_reason = "missing_crafting_table".into();

    let srv = FakeL2WsServer::start(initial).unwrap();
    let plugin = MinecraftPlugin::with_data_dir(dir.clone());
    let host = Arc::new(RecordingHost::default());
    plugin
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_reconnect_base_ms": 50,
            "owner_mc_name": "DemoOwner",
        }))
        .unwrap();
    plugin.on_host_ready(host.clone()).unwrap();
    assert!(plugin.wait_l2_connected(Duration::from_secs(3)));
    plugin
        .handle_command(host.as_ref(), &owner_cmd("on", NOW_MS, TZ_UTC8))
        .unwrap();

    // 1. Save leaf subskill `chop_wood` (v1)
    let leaf_v1 = json!({
        "name": "chop_wood",
        "description": "砍附近原木",
        "steps": [
            {
                "kind": "action",
                "tool": "mc_break",
                "args": { "target": "橡木原木", "max_blocks": 4 },
                "when": { "check": "item_count_lt", "item": "橡木原木", "count": 10 },
                "repeat": 1
            }
        ],
        "max_duration_s": 60
    });
    let r_leaf = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_skill",
                json!({ "action": "save", "spec": leaf_v1 }),
                NOW_MS,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(!r_leaf.is_error, "{}", r_leaf.text);
    assert!(r_leaf.text.contains("第 1 版"), "{}", r_leaf.text);

    // 2. Save parent skill `craft_prep` calling `chop_wood` + `mc_craft` with `on_fail: RunAction(mc_place)`
    let parent_spec = json!({
        "name": "craft_prep",
        "description": "备料并尝试合成木棍",
        "steps": [
            { "kind": "call_skill", "skill": "chop_wood", "repeat": 1 },
            {
                "kind": "action",
                "tool": "mc_craft",
                "args": { "item": "木棍", "count": 4 },
                "repeat": 1,
                "on_fail": {
                    "strategy": "run_action",
                    "tool": "mc_place",
                    "args": { "block": "工作台" }
                }
            }
        ],
        "max_duration_s": 90
    });
    let r_parent = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_skill",
                json!({ "action": "save", "spec": parent_spec }),
                NOW_MS,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(!r_parent.is_error, "{}", r_parent.text);

    // 3. Reject direct self-cycle AND indirect cycle AND depth > 3 (ZERO DB write!)
    let self_cycle = json!({
        "name": "bad_self",
        "description": "self loop",
        "steps": [{ "kind": "call_skill", "skill": "bad_self" }]
    });
    let err_self = plugin.call_tool(
        host.as_ref(),
        &owner_tool(
            "mc_skill",
            json!({ "action": "save", "spec": self_cycle }),
            NOW_MS,
            TZ_UTC8,
        ),
    );
    assert!(
        matches!(&err_self, Err(PluginError::InvalidArgs(m)) if m.contains("skill_cycle_or_depth_exceeded")),
        "{err_self:?}"
    );

    // Indirect cycle: trying to edit `chop_wood` to call `craft_prep`
    let indirect_cycle = json!({
        "name": "chop_wood",
        "description": "cycle back to parent",
        "steps": [{ "kind": "call_skill", "skill": "craft_prep" }]
    });
    let err_ind = plugin.call_tool(
        host.as_ref(),
        &owner_tool(
            "mc_skill",
            json!({ "action": "save", "spec": indirect_cycle }),
            NOW_MS,
            TZ_UTC8,
        ),
    );
    assert!(
        matches!(&err_ind, Err(PluginError::InvalidArgs(m)) if m.contains("skill_cycle_or_depth_exceeded")),
        "{err_ind:?}"
    );

    // Depth 3 (`level3` -> `craft_prep` -> `chop_wood`) succeeds, depth 4 (`level4` -> `level3` -> ...) REJECTED!
    let level3 = json!({
        "name": "level3",
        "description": "depth 3",
        "steps": [{ "kind": "call_skill", "skill": "craft_prep" }]
    });
    assert!(
        plugin
            .call_tool(
                host.as_ref(),
                &owner_tool(
                    "mc_skill",
                    json!({ "action": "save", "spec": level3 }),
                    NOW_MS,
                    TZ_UTC8
                ),
            )
            .is_ok()
    );
    let level4 = json!({
        "name": "level4",
        "description": "depth 4 must fail",
        "steps": [{ "kind": "call_skill", "skill": "level3" }]
    });
    let err_d4 = plugin.call_tool(
        host.as_ref(),
        &owner_tool(
            "mc_skill",
            json!({ "action": "save", "spec": level4 }),
            NOW_MS,
            TZ_UTC8,
        ),
    );
    assert!(
        matches!(&err_d4, Err(PluginError::InvalidArgs(m)) if m.contains("skill_cycle_or_depth_exceeded")),
        "{err_d4:?}"
    );

    // 4. Run `craft_prep`: `chop_wood` grants 6 oak_log, `craft` fails once -> `on_fail` runs `place` -> succeeds with Chinese inventory delta!
    let run_res = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_skill",
                json!({ "action": "run", "name": "craft_prep" }),
                NOW_MS,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(!run_res.is_error, "{}", run_res.text);
    assert!(run_res.text.contains("获得 橡木原木×6"), "{}", run_res.text);
    assert!(!run_res.text.contains("minecraft:"), "{}", run_res.text);

    // 5. Revise `chop_wood` to v2, then rollback to v1 -> produces v3!
    let leaf_v2 = json!({
        "name": "chop_wood",
        "description": "新版砍原木",
        "steps": [{ "kind": "action", "tool": "mc_break", "args": { "target": "橡木原木", "max_blocks": 8 } }]
    });
    let r_v2 = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_skill",
                json!({ "action": "save", "spec": leaf_v2 }),
                NOW_MS + 1000,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(r_v2.text.contains("第 2 版"), "{}", r_v2.text);

    let r_rb = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_skill",
                json!({ "action": "rollback", "name": "chop_wood", "version": 1 }),
                NOW_MS + 2000,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(!r_rb.is_error, "{}", r_rb.text);
    assert!(r_rb.text.contains("当前为第 3 版"), "{}", r_rb.text);

    plugin.shutdown().unwrap();
    srv.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn rk_14_surface_roam_landmarks_and_breadcrumb_return_with_obstacle() {
    let dir = temp_dir("rk14");
    let srv = FakeL2WsServer::start(FakeL2State {
        expected_token: String::new(),
        ..FakeL2State::default()
    })
    .unwrap();
    let plugin = MinecraftPlugin::with_data_dir(dir.clone());
    let host = Arc::new(RecordingHost::default());
    plugin
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_reconnect_base_ms": 50,
            "owner_mc_name": "DemoOwner",
        }))
        .unwrap();
    plugin.on_host_ready(host.clone()).unwrap();
    assert!(plugin.wait_l2_connected(Duration::from_secs(3)));
    plugin
        .handle_command(host.as_ref(), &owner_cmd("on", NOW_MS, TZ_UTC8))
        .unwrap();

    // 1. Surface explore 3 segments + save landmark "河边营地"
    let exp = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_explore",
                json!({ "direction": "东", "steps": 3, "landmark_name": "河边营地" }),
                NOW_MS,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(!exp.is_error, "{}", exp.text);
    assert!(exp.text.contains("河边营地"), "{}", exp.text);
    assert!(!exp.text.contains("面包屑"), "{}", exp.text);
    assert!(!exp.text.contains("stack"), "{}", exp.text);
    assert!(plugin.breadcrumb_count() >= 3);

    // 2. `mc_status(view="landmarks")` lists "河边营地" with ZERO coordinates!
    let lms = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_status", json!({ "view": "landmarks" }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert!(lms.text.contains("河边营地"), "{}", lms.text);
    assert!(!lms.text.contains("123"), "{}", lms.text);
    assert!(!lms.text.contains("64"), "{}", lms.text);

    // 3. Configure FakeL2 to fail navigation after 1 return leg -> `mc_return` stops cleanly and retains remaining checkpoints!
    let navs_so_far = srv
        .recorded_calls()
        .iter()
        .filter(|c| {
            c.op == "action.start"
                && c.payload.get("action").and_then(Value::as_str) == Some("navigate")
        })
        .count();
    srv.update_state(|s| s.navigate_fail_after = Some(navs_so_far + 1));

    let ret_blocked = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_return", json!({}), NOW_MS + 1000, TZ_UTC8),
        )
        .unwrap();
    assert!(ret_blocked.text.contains("受阻"), "{}", ret_blocked.text);
    assert!(!ret_blocked.text.contains("面包屑"), "{}", ret_blocked.text);
    assert!(
        plugin.breadcrumb_count() >= 2,
        "remaining checkpoints must be preserved on block"
    );

    plugin.shutdown().unwrap();
    srv.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn rk_15_dual_entry_chat_emergency_stop_stranger_ignore_and_mc_see_vision() {
    let dir = temp_dir("rk15");
    let srv = FakeL2WsServer::start(FakeL2State {
        expected_token: String::new(),
        ..FakeL2State::default()
    })
    .unwrap();
    let plugin = MinecraftPlugin::with_data_dir(dir.clone());
    let host = Arc::new(RecordingHost::default());
    plugin
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_reconnect_base_ms": 50,
            "owner_mc_name": "DemoOwner",
            "chat_allowlist": ["DemoBuddy"],
            "vision_slot": "media.video",
        }))
        .unwrap();
    plugin.on_host_ready(host.clone()).unwrap();
    assert!(plugin.wait_l2_connected(Duration::from_secs(3)));
    plugin
        .handle_command(host.as_ref(), &owner_cmd("on", NOW_MS, TZ_UTC8))
        .unwrap();

    // 1. Stranger chat is completely ignored (0 inbound_chat calls)
    assert!(srv.push_event(
        "game.chat",
        json!({ "sender": "StrangerX", "message": "给我丢钻石", "is_system": false }),
        NOW_MS
    ));
    thread::sleep(Duration::from_millis(120));
    assert_eq!(host.inbound_chats.lock().unwrap().len(), 0);

    // 2. Owner `#停止` triggers instant EmergencyStop (action.cancel) and does NOT call inbound_chat!
    assert!(srv.push_event(
        "game.chat",
        json!({ "sender": "DemoOwner", "message": "#停止", "is_system": false }),
        NOW_MS + 10
    ));
    let wait_stop = Instant::now();
    while srv.cancel_calls().is_empty() && wait_stop.elapsed() < Duration::from_secs(2) {
        thread::sleep(Duration::from_millis(20));
    }
    assert!(!srv.cancel_calls().is_empty());
    assert_eq!(host.inbound_chats.lock().unwrap().len(), 0);

    // 3. Owner normal chat -> `host.inbound_chat(surface_id="mc-owner", is_owner=true)` -> echoed to L2 `chat`!
    assert!(srv.push_event(
        "game.chat",
        json!({ "sender": "DemoOwner", "message": "前面那片林子不错", "is_system": false }),
        NOW_MS + 20
    ));
    let wait_chat = Instant::now();
    while wait_chat.elapsed() < Duration::from_secs(2) {
        let has_echo = srv.recorded_calls().iter().any(|c| {
            c.op == "action.start"
                && c.payload.get("action").and_then(Value::as_str) == Some("chat")
        });
        if has_echo {
            break;
        }
        thread::sleep(Duration::from_millis(25));
    }
    let inbound = host.inbound_chats.lock().unwrap();
    assert_eq!(inbound.len(), 1);
    assert_eq!(inbound[0].surface_id, "mc-owner");
    assert!(inbound[0].is_owner);
    assert!(srv.recorded_calls().iter().any(|c| {
        c.op == "action.start" && c.payload.get("action").and_then(Value::as_str) == Some("chat")
    }));

    // 4. `mc_see` captures L2 screenshot -> calls `host.media_complete` using `vision_slot`!
    let see = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_see",
                json!({ "prompt": "看看前面有什么" }),
                NOW_MS + 50,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(!see.is_error, "{}", see.text);
    assert!(see.text.contains("草地"), "{}", see.text);
    let media_reqs = host.media_requests.lock().unwrap();
    assert_eq!(media_reqs.len(), 1);
    assert_eq!(media_reqs[0].slot, "media.video");
    assert_eq!(media_reqs[0].media_items.len(), 1);
    assert_eq!(media_reqs[0].media_items[0].mime_type, "image/png");

    plugin.shutdown().unwrap();
    srv.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn rk_16_session_external_lock_l4_kb_namespace_virtual_clock_expiry_and_episodes() {
    let dir = temp_dir("rk16");
    let srv = FakeL2WsServer::start(FakeL2State {
        expected_token: String::new(),
        ..FakeL2State::default()
    })
    .unwrap();
    let plugin = MinecraftPlugin::with_data_dir(dir.clone());
    let host = Arc::new(RecordingHost::default());
    plugin
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_reconnect_base_ms": 50,
            "session_default_minutes": 30,
            "kb_namespace": "minecraft",
        }))
        .unwrap();
    plugin.on_host_ready(host.clone()).unwrap();
    assert!(plugin.wait_l2_connected(Duration::from_secs(3)));

    // 1. `/mc play 30` acquires external lock `mc-session` & mounts tools.
    let play = plugin
        .handle_command(host.as_ref(), &owner_cmd("play 30", NOW_MS, TZ_UTC8))
        .unwrap();
    assert!(
        play.reply_text
            .as_deref()
            .unwrap_or("")
            .contains("已同步外部活动锁")
    );
    assert!(
        host.locks
            .lock()
            .unwrap()
            .contains(&"mc-session".to_owned())
    );

    // 2. Non-UTC+8 timezone check on `mc_status(view="session")`
    // NOW_MS = 1_764_600_000_000 -> 2025-12-01T14:40:00Z + 30m = 15:10Z (15:10 UTC+0, 00:10 UTC+9)
    let st_u0 = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_status", json!({ "view": "session" }), NOW_MS, TZ_UTC0),
        )
        .unwrap();
    let st_u9 = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_status", json!({ "view": "session" }), NOW_MS, TZ_UTC9),
        )
        .unwrap();
    assert_ne!(st_u0.text, st_u9.text);

    // 3. L4 context hook injects session brief & `active_kb_namespaces: ["minecraft"]`, zero coords!
    let l4 = plugin
        .collect_l4_context(host.as_ref(), &owner_l4_req(NOW_MS + 60_000, TZ_UTC8))
        .unwrap();
    assert!(!l4.snippets.is_empty());
    assert!(
        l4.snippets[0].contains("MC会话进行中"),
        "{}",
        l4.snippets[0]
    );
    assert!(!l4.snippets[0].contains("123.4"), "{}", l4.snippets[0]);
    assert_eq!(l4.active_kb_namespaces, vec!["minecraft".to_owned()]);
    assert_eq!(
        plugin.active_kb_namespaces(&owner_l4_req(NOW_MS + 60_000, TZ_UTC8)),
        vec!["minecraft".to_owned()]
    );

    // 4. Advance virtual clock past 30 minutes -> `on_tick` closes session, releases lock, writes episode & evolution evidence!
    let after_31m = NOW_MS + 31 * 60 * 1_000;
    plugin.on_tick(host.as_ref(), after_31m).unwrap();
    assert!(
        host.released_locks
            .lock()
            .unwrap()
            .contains(&"mc-session".to_owned())
    );
    assert_eq!(plugin.tools().len(), 0);
    assert_eq!(host.evolution_evidences.lock().unwrap().len(), 1);
    assert_eq!(
        host.evolution_evidences.lock().unwrap()[0].source_kind,
        "minecraft"
    );

    let l4_after = plugin
        .collect_l4_context(host.as_ref(), &owner_l4_req(after_31m, TZ_UTC8))
        .unwrap();
    assert!(l4_after.snippets.is_empty());
    assert!(l4_after.active_kb_namespaces.is_empty());

    // 5. Verify trace log exists and contains zero sentinel secrets
    let trace_path = dir.join("logs/mc-trace.jsonl");
    assert!(trace_path.is_file());
    let trace_txt = std::fs::read_to_string(&trace_path).unwrap();
    assert!(!trace_txt.contains(SENTINEL_TOKEN));
    assert!(trace_txt.contains("session_start"));
    assert!(trace_txt.contains("session_end"));

    plugin.shutdown().unwrap();
    srv.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn survival_reflex_look_chunking_and_startup_reset() {
    let dir = temp_dir("reflex-look");
    let srv = FakeL2WsServer::start(FakeL2State {
        expected_token: String::new(),
        ..FakeL2State::default()
    })
    .unwrap();

    let plugin = MinecraftPlugin::with_data_dir(dir.clone());
    let host = Arc::new(RecordingHost::default());
    plugin
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_reconnect_base_ms": 50,
            "owner_mc_name": "DemoOwner",
        }))
        .unwrap();
    plugin.on_host_ready(host.clone()).unwrap();
    assert!(plugin.wait_l2_connected(Duration::from_secs(3)));

    // Start a session so mc_kv persists active state, then restart plugin -> MUST reset!
    plugin
        .handle_command(host.as_ref(), &owner_cmd("play 30", NOW_MS, TZ_UTC8))
        .unwrap();
    assert_eq!(plugin.tools().len(), 23);

    // Chunked look: 45 deg yaw / -30 deg pitch -> exact 3 L2 look calls (<= 15 deg each)
    let look_res = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_look",
                json!({ "yaw_delta": 45, "pitch_delta": -30 }),
                NOW_MS,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(!look_res.is_error, "{}", look_res.text);
    let look_calls = srv
        .recorded_calls()
        .iter()
        .filter(|c| {
            c.op == "action.start"
                && c.payload.get("action").and_then(Value::as_str) == Some("look")
        })
        .count();
    assert_eq!(look_calls, 3);

    // SurvivalReflex: push low-health `game.damage` in EXACT Java EventPushBus.emitGameDamage schema!
    assert!(srv.push_event(
        "game.damage",
        json!({
            "source": "zombie",
            "health": 6.0,
            "max_health": 20.0,
            "from_player": false,
            "attacker": Value::Null
        }),
        NOW_MS + 100
    ));
    let wait_eat = Instant::now();
    while wait_eat.elapsed() < Duration::from_secs(2) {
        let ate = srv.recorded_calls().iter().any(|c| {
            c.op == "action.start"
                && c.payload.get("action").and_then(Value::as_str) == Some("use_item")
        });
        if ate {
            break;
        }
        thread::sleep(Duration::from_millis(25));
    }
    assert!(srv.recorded_calls().iter().any(|c| {
        c.op == "action.start"
            && c.payload.get("action").and_then(Value::as_str) == Some("use_item")
    }));
    plugin.shutdown().unwrap();

    // Restart plugin on same data_dir -> MUST reset mc_enabled=false & session_active=false!
    let restarted = MinecraftPlugin::with_data_dir(dir.clone());
    restarted
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_reconnect_base_ms": 50,
        }))
        .unwrap();
    assert_eq!(restarted.tools().len(), 0);
    let l4_restarted = restarted
        .collect_l4_context(host.as_ref(), &owner_l4_req(NOW_MS + 500, TZ_UTC8))
        .unwrap();
    assert!(l4_restarted.snippets.is_empty());
    assert!(l4_restarted.active_kb_namespaces.is_empty());

    restarted.shutdown().unwrap();
    srv.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn plugin_name_and_neutrality_sanity() {
    assert_eq!(PLUGIN_ID, "plugin-minecraft");
    assert!(
        silian_plugin_minecraft::rules_template::DEFAULT_MINECRAFT_RULES_MD.contains("## Digest")
    );
}

#[test]
fn java_ws_v2_wire_contract_strict_parity_all_actions_and_events() {
    let dir = temp_dir("wire-parity");
    let srv = FakeL2WsServer::start(FakeL2State {
        expected_token: String::new(),
        ..FakeL2State::default()
    })
    .unwrap();
    let plugin = MinecraftPlugin::with_data_dir(dir.clone());
    let host = Arc::new(RecordingHost::default());
    plugin
        .init(&json!({
            "l2_ws_url": srv.ws_url(),
            "l2_reconnect_base_ms": 50,
            "owner_mc_name": "DemoOwner",
            "follow_allowlist": ["DemoBuddy"],
            "world_open_enabled": true,
        }))
        .unwrap();
    plugin.on_host_ready(host.clone()).unwrap();
    assert!(plugin.wait_l2_connected(Duration::from_secs(3)));
    plugin
        .handle_command(host.as_ref(), &owner_cmd("on", NOW_MS, TZ_UTC8))
        .unwrap();
    assert_eq!(plugin.tools().len(), 23);

    // 1. B-01: `mc_status(around)` reads `scene.blocks[].id`, `mc_status(body)` reads `inventory.held` SlotDetail,
    //    and disconnected `BodyView` with explicit JSON `null`s never fails deserialization.
    let around = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_status", json!({ "view": "around" }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert!(!around.is_error, "{}", around.text);
    assert!(around.text.contains("橡木原木"), "{}", around.text);

    let body_ok = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_status", json!({ "view": "body" }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert!(!body_ok.is_error, "{}", body_ok.text);
    assert!(body_ok.text.contains("铁镐"), "{}", body_ok.text);

    srv.update_state(|s| s.disconnected_body = true);
    let body_disc = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_status", json!({ "view": "body" }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert!(!body_disc.is_error, "{}", body_disc.text);
    srv.update_state(|s| s.disconnected_body = false);

    // 2. B-01 + B-02: Exercise ALL 11 action families against strict Java FakeL2 validation!
    for (tool, args) in [
        ("mc_goto", json!({ "target": "工作台" })),
        ("mc_goto", json!({ "target": "橡木原木" })),
        ("mc_break", json!({ "target": "橡木原木", "max_blocks": 2 })),
        ("mc_place", json!({ "block": "工作台" })),
        ("mc_pickup", json!({})),
        ("mc_pickup", json!({ "target": "橡木原木" })),
        ("mc_use_item", json!({})),
        ("mc_use_item", json!({ "item": "面包" })),
        ("mc_craft", json!({ "item": "木棍", "count": 4 })),
        ("mc_smelt", json!({ "item": "粗铁", "count": 2 })),
        (
            "mc_smelt",
            json!({ "item": "粗铁", "fuel": "煤炭", "count": 2 }),
        ),
        (
            "mc_mine",
            json!({ "target": "铁矿", "count": 2, "mode": "ore" }),
        ),
        (
            "mc_mine",
            json!({ "target": "东", "count": 4, "mode": "tunnel" }),
        ),
        ("mc_farm", json!({ "op": "status" })),
        ("mc_farm", json!({ "op": "harvest" })),
        ("mc_farm", json!({ "op": "plant", "target": "小麦种子" })),
        ("mc_farm", json!({ "op": "bonemeal" })),
        ("mc_farm", json!({ "op": "till", "target": "木锄" })),
        ("mc_farm", json!({ "op": "feed", "target": "小麦" })),
        ("mc_container", json!({ "op": "open" })),
        (
            "mc_container",
            json!({ "op": "deposit", "item": "圆石", "count": 4 }),
        ),
        (
            "mc_container",
            json!({ "op": "withdraw", "item": "圆石", "count": 2 }),
        ),
        ("mc_container", json!({ "op": "close" })),
        ("mc_trade", json!({ "op": "open" })),
        ("mc_trade", json!({ "op": "select", "offer_index": 0 })),
        ("mc_trade", json!({ "op": "trade", "offer_index": 0 })),
        ("mc_trade", json!({ "op": "close" })),
        ("mc_mobility", json!({ "kind": "vehicle", "op": "mount" })),
        ("mc_mobility", json!({ "kind": "vehicle", "op": "control" })),
        (
            "mc_mobility",
            json!({ "kind": "vehicle", "op": "dismount" }),
        ),
        ("mc_mobility", json!({ "kind": "elytra", "op": "equip" })),
        ("mc_mobility", json!({ "kind": "elytra", "op": "glide" })),
        ("mc_mobility", json!({ "kind": "elytra", "op": "land" })),
        ("mc_fight", json!({ "duration_s": 10 })),
        ("mc_follow", json!({ "player": "DemoBuddy" })),
        (
            "mc_session",
            json!({ "action": "open_world", "world_name": "survival_demo" }),
        ),
    ] {
        let resp = plugin
            .call_tool(
                host.as_ref(),
                &owner_tool(tool, args.clone(), NOW_MS, TZ_UTC8),
            )
            .unwrap();
        assert!(
            !resp.is_error,
            "strict Java wire contract rejected {tool}({args}): {}",
            resp.text
        );
    }

    // Verify `mc_farm(status)` read `ready: 4` and `animals.len() == 2`
    let farm_st = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool("mc_farm", json!({ "op": "status" }), NOW_MS, TZ_UTC8),
        )
        .unwrap();
    assert!(farm_st.text.contains("4 株成熟作物"), "{}", farm_st.text);
    assert!(farm_st.text.contains("2 只动物"), "{}", farm_st.text);

    // 3. B-02 #12: Synchronous `state: "done"` failure WITHOUT top-level `"status"` must surface as error!
    srv.update_state(|s| {
        s.sync_fail_action_once = Some(("craft".into(), "missing_crafting_table".into()));
    });
    let sync_fail = plugin
        .call_tool(
            host.as_ref(),
            &owner_tool(
                "mc_craft",
                json!({ "item": "木镐", "count": 1 }),
                NOW_MS,
                TZ_UTC8,
            ),
        )
        .unwrap();
    assert!(
        sync_fail.is_error,
        "synchronous done failure must be error: {}",
        sync_fail.text
    );
    assert!(
        sync_fail.text.contains("缺少工作台"),
        "expected Chinese reason for sync done failure: {}",
        sync_fail.text
    );

    // 4. B-02 #9: In-game `#决斗` emits strict COMBAT_FIELDS duel payload!
    assert!(srv.push_event(
        "game.chat",
        json!({ "sender": "DemoOwner", "message": "#决斗", "is_system": false }),
        NOW_MS + 200
    ));
    let wait_duel = Instant::now();
    let mut saw_duel = false;
    while wait_duel.elapsed() < Duration::from_secs(2) {
        if srv.recorded_calls().iter().any(|c| {
            c.op == "action.start"
                && c.payload.get("action").and_then(Value::as_str) == Some("attack")
                && c.payload.get("mode").and_then(Value::as_str) == Some("duel")
                && c.payload.get("opponent_name").and_then(Value::as_str) == Some("DemoOwner")
                && c.payload.get("owner_authorized").and_then(Value::as_bool) == Some(true)
                && c.payload.get("duration_ms").and_then(Value::as_i64) == Some(60_000)
        }) {
            saw_duel = true;
            break;
        }
        thread::sleep(Duration::from_millis(20));
    }
    assert!(saw_duel, "expected strict Java duel attack call from #决斗");

    // 5. B-03 #2: Java `game.world_state` (WITHOUT `mode`/`online_players`) probes `body+world+observation`
    //    and hides `mc_follow` (23 -> 22 tools) + fires `notify_tools_changed`!
    let notifies_before = host.tools_changed_count.load(Ordering::SeqCst);
    srv.update_state(|s| s.mode = "singleplayer".into());
    assert!(srv.push_event(
        "game.world_state",
        json!({
            "state": "loaded",
            "dimension": "minecraft:overworld",
            "time_of_day": 6000,
            "day_phase": "day",
            "player_present": true
        }),
        NOW_MS + 300
    ));
    let wait_sp = Instant::now();
    while plugin.tools().len() != 22 && wait_sp.elapsed() < Duration::from_secs(2) {
        thread::sleep(Duration::from_millis(20));
    }
    assert_eq!(plugin.tools().len(), 22);
    assert!(!plugin.tools().iter().any(|t| t.name == "mc_follow"));
    assert!(host.tools_changed_count.load(Ordering::SeqCst) > notifies_before);

    plugin.shutdown().unwrap();
    srv.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}
