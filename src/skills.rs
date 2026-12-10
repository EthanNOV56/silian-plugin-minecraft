//! Structured declarative Skill Engine (`mc_skill`).
//!
//! Pure data (zero arbitrary code execution), strict save-time validation:
//! - Valid name (`^[a-z0-9_\u{4e00}-\u{9fff}-]{1,48}$`)
//! - Description `<= 280` chars
//! - `1..=16` top-level steps, `max_duration_s` in `10..=180` (default 90)
//! - Allowed action tool allowlist (forbids `mc_session`, `mc_stop_action`, `mc_skill`)
//! - Scalar args only (strictly rejects nested objects/arrays & coordinate inputs)
//! - DFS cycle detection & max call depth `<= 3` across `mc_skills` (zero DB write on rejection!)
//!
//! Execution runs under `BackgroundTask` Lease, bounded by `max_duration_s` and hard cap `64` atomic steps,
//! records before/after inventory deltas, updates `mc_skill_runs` & `mc_skills`, and returns a concise
//! Chinese review (`SkillRunReport`).

use crate::{
    explore::{BreadcrumbTrail, run_safe_return, run_surface_explore},
    l2_protocol::{
        ActionFinishedData, BodyView, InventoryView, build_attack_pve_payload,
        build_container_action_payload, build_elytra_action_payload, build_farm_action_payload,
        build_pickup_payload, build_smelt_payload, build_trade_action_payload,
        build_use_item_payload, build_vehicle_control_payload, extract_place_candidate,
        extract_safe_ore_targets, extract_scene_break_targets, extract_stand_coords,
        extract_vehicle_mount_id, format_inventory_delta, is_tree_like_target,
        match_semantic_target_coords, normalize_cardinal_direction, normalize_mc_id,
        normalize_relative_direction,
    },
    lease::LeaseGuard,
    scrub::{reject_coordinate_args, scrub_l0_text, semantic_to_l2_hint},
    state_db::{McStateDb, StoredSkillRun},
    ws_client::{L2Error, L2WsClient},
};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use silian_plugin_api::PluginError;
use std::{
    collections::{BTreeMap, HashMap, HashSet},
    time::{Duration, Instant},
};
use uuid::Uuid;

pub const MAX_SKILL_STEPS: usize = 16;
pub const MAX_SKILL_CALL_DEPTH: usize = 3;
pub const MAX_ATOMIC_STEPS_HARD_CAP: usize = 64;
pub const DEFAULT_SKILL_DEADLINE_S: u32 = 90;

fn default_skill_deadline_s() -> u32 {
    DEFAULT_SKILL_DEADLINE_S
}

fn default_one() -> u8 {
    1
}

/// Allowed primitive tools inside declarative skills (explicitly excludes `mc_session`, `mc_stop_action`, `mc_skill`).
pub const ALLOWED_SKILL_TOOLS: &[&str] = &[
    "mc_status",
    "mc_see",
    "mc_goto",
    "mc_return",
    "mc_look",
    "mc_break",
    "mc_place",
    "mc_pickup",
    "mc_use_item",
    "mc_craft",
    "mc_smelt",
    "mc_mine",
    "mc_farm",
    "mc_container",
    "mc_trade",
    "mc_mobility",
    "mc_explore",
    "mc_fight",
    "mc_follow",
    "mc_say",
];

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SkillSpec {
    pub name: String,
    #[serde(default)]
    pub description: String,
    pub steps: Vec<SkillNode>,
    #[serde(default = "default_skill_deadline_s")]
    pub max_duration_s: u32,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case", deny_unknown_fields)]
pub enum SkillNode {
    Action {
        tool: String,
        #[serde(default)]
        args: BTreeMap<String, Value>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        when: Option<SkillCondition>,
        #[serde(default = "default_one")]
        repeat: u8,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        on_fail: Option<Box<SkillFallback>>,
    },
    CallSkill {
        skill: String,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        when: Option<SkillCondition>,
        #[serde(default = "default_one")]
        repeat: u8,
    },
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "check", rename_all = "snake_case", deny_unknown_fields)]
pub enum SkillCondition {
    ItemCountLt { item: String, count: u32 },
    ItemCountGte { item: String, count: u32 },
    HealthGte { min_health: u8 },
    FoodLt { max_food: u8 },
    StationNearby { station: String },
    StationMissing { station: String },
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "strategy", rename_all = "snake_case", deny_unknown_fields)]
pub enum SkillFallback {
    Skip,
    RetryOnce,
    RunAction {
        tool: String,
        #[serde(default)]
        args: BTreeMap<String, Value>,
    },
    RunSkill {
        skill: String,
    },
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SkillRunReport {
    pub run_id: String,
    pub skill_name: String,
    pub version: i64,
    pub outcome: String, // "ok" | "partial" | "failed" | "cancelled"
    pub completed_steps: usize,
    pub total_steps: usize,
    pub elapsed_ms: u64,
    pub failed_step_index: Option<usize>,
    pub failure_reason_label: Option<String>,
    pub inventory_delta: String,
    pub reached_milestone: bool,
}

impl SkillRunReport {
    pub fn to_concise_zh(&self) -> String {
        let elapsed_s = (self.elapsed_ms as f64) / 1000.0;
        let base = match self.outcome.as_str() {
            "ok" => format!(
                "技能「{}」第{}版执行完成（完成 {}/{} 步，耗时 {:.1} 秒）；{}。",
                self.skill_name,
                self.version,
                self.completed_steps,
                self.total_steps,
                elapsed_s,
                self.inventory_delta
            ),
            "cancelled" => format!(
                "技能「{}」已中止（已完成 {}/{} 步，耗时 {:.1} 秒）；{}。",
                self.skill_name,
                self.completed_steps,
                self.total_steps,
                elapsed_s,
                self.inventory_delta
            ),
            _ => {
                let step_info = self
                    .failed_step_index
                    .map(|idx| format!("第 {} 步", idx + 1))
                    .unwrap_or_else(|| "执行中途".to_owned());
                let reason = self
                    .failure_reason_label
                    .as_deref()
                    .unwrap_or("未能完成当前操作");
                format!(
                    "技能「{}」在{}失败（{}，完成 {}/{} 步，耗时 {:.1} 秒）；{}。",
                    self.skill_name,
                    step_info,
                    reason,
                    self.completed_steps,
                    self.total_steps,
                    elapsed_s,
                    self.inventory_delta
                )
            }
        };
        scrub_l0_text(&base, &[])
    }
}

/// Validate skill name against `^[a-z0-9_\u{4e00}-\u{9fff}-]{1,48}$`.
pub fn validate_skill_name(raw: &str) -> Result<String, PluginError> {
    let trimmed = raw.trim();
    let count = trimmed.chars().count();
    if !(1..=48).contains(&count) {
        return Err(PluginError::InvalidArgs(
            "技能名长度必须在 1 到 48 个字符之间。".into(),
        ));
    }
    let valid = trimmed.chars().all(|c| {
        c.is_ascii_lowercase()
            || c.is_ascii_digit()
            || c == '_'
            || c == '-'
            || ('\u{4e00}'..='\u{9fff}').contains(&c)
    });
    if !valid {
        return Err(PluginError::InvalidArgs(
            "技能名仅允许小写字母、数字、下划线、短横线或中文字符。".into(),
        ));
    }
    Ok(trimmed.to_owned())
}

fn validate_action_tool_and_args(
    tool: &str,
    args: &BTreeMap<String, Value>,
) -> Result<(), PluginError> {
    if !ALLOWED_SKILL_TOOLS.contains(&tool) {
        return Err(PluginError::InvalidArgs(format!(
            "技能不允许编排工具「{tool}」。"
        )));
    }
    let val = Value::Object(args.iter().map(|(k, v)| (k.clone(), v.clone())).collect());
    reject_coordinate_args(&val).map_err(PluginError::InvalidArgs)?;
    for (k, v) in args {
        if matches!(v, Value::Object(_) | Value::Array(_)) {
            return Err(PluginError::InvalidArgs(format!(
                "技能步骤参数「{k}」仅允许标量值，不能嵌套对象或数组。"
            )));
        }
    }
    Ok(())
}

/// Extract all child skill names referenced by a `SkillSpec` (both `CallSkill` and `on_fail: RunSkill`).
fn referenced_skills(spec: &SkillSpec) -> Vec<String> {
    let mut out = Vec::new();
    for node in &spec.steps {
        match node {
            SkillNode::CallSkill { skill, .. } => out.push(skill.trim().to_owned()),
            SkillNode::Action {
                on_fail: Some(fb), ..
            } => {
                if let SkillFallback::RunSkill { skill } = fb.as_ref() {
                    out.push(skill.trim().to_owned());
                }
            }
            SkillNode::Action { .. } => {}
        }
    }
    out
}

/// Validate `SkillSpec` structure AND check the skill dependency DAG for cycles or call depth `> 3`.
/// Rejects invalid specs with `PluginError::InvalidArgs("skill_cycle_or_depth_exceeded")` before any DB write!
pub fn validate_skill_spec_with_db(spec: &SkillSpec, db: &McStateDb) -> Result<(), PluginError> {
    let clean_name = validate_skill_name(&spec.name)?;
    if spec.description.chars().count() > 280 {
        return Err(PluginError::InvalidArgs("技能描述不能超过 280 字。".into()));
    }
    if spec.steps.is_empty() || spec.steps.len() > MAX_SKILL_STEPS {
        return Err(PluginError::InvalidArgs(format!(
            "技能步骤数量必须在 1..={MAX_SKILL_STEPS} 之间。"
        )));
    }
    if !(10..=180).contains(&spec.max_duration_s) {
        return Err(PluginError::InvalidArgs(
            "max_duration_s 必须在 10..=180 秒之间。".into(),
        ));
    }

    for node in &spec.steps {
        match node {
            SkillNode::Action {
                tool,
                args,
                repeat,
                on_fail,
                ..
            } => {
                validate_action_tool_and_args(tool, args)?;
                if !(1..=8).contains(repeat) {
                    return Err(PluginError::InvalidArgs(
                        "动作节点 repeat 必须在 1..=8 之间。".into(),
                    ));
                }
                if let Some(fb) = on_fail {
                    match fb.as_ref() {
                        SkillFallback::Skip | SkillFallback::RetryOnce => {}
                        SkillFallback::RunAction { tool: ft, args: fa } => {
                            validate_action_tool_and_args(ft, fa)?;
                        }
                        SkillFallback::RunSkill { skill } => {
                            let _ = validate_skill_name(skill)?;
                        }
                    }
                }
            }
            SkillNode::CallSkill { skill, repeat, .. } => {
                let _ = validate_skill_name(skill)?;
                if !(1..=4).contains(repeat) {
                    return Err(PluginError::InvalidArgs(
                        "子技能调用 repeat 必须在 1..=4 之间。".into(),
                    ));
                }
            }
        }
    }

    // Build dependency graph of all stored skills + this candidate spec.
    let stored = db.list_skills()?;
    let mut graph: HashMap<String, Vec<String>> = HashMap::new();
    for s in stored {
        if let Ok(parsed) = serde_json::from_str::<SkillSpec>(&s.spec_json) {
            graph.insert(s.name, referenced_skills(&parsed));
        }
    }
    let my_refs = referenced_skills(spec);
    for child in &my_refs {
        if child == &clean_name {
            return Err(PluginError::InvalidArgs(
                "skill_cycle_or_depth_exceeded".into(),
            ));
        }
        if !graph.contains_key(child) {
            return Err(PluginError::InvalidArgs(format!(
                "引用的子技能「{child}」尚未保存。"
            )));
        }
    }
    graph.insert(clean_name.clone(), my_refs);

    // DFS check from every node in the graph (so updating an existing skill that is called by parents
    // also cannot create a cycle or exceed max call depth 3!).
    fn dfs_check(
        node: &str,
        graph: &HashMap<String, Vec<String>>,
        stack: &mut HashSet<String>,
        depth: usize,
    ) -> Result<(), PluginError> {
        if depth > MAX_SKILL_CALL_DEPTH {
            return Err(PluginError::InvalidArgs(
                "skill_cycle_or_depth_exceeded".into(),
            ));
        }
        if !stack.insert(node.to_owned()) {
            return Err(PluginError::InvalidArgs(
                "skill_cycle_or_depth_exceeded".into(),
            ));
        }
        if let Some(children) = graph.get(node) {
            for child in children {
                dfs_check(child, graph, stack, depth + 1)?;
            }
        }
        stack.remove(node);
        Ok(())
    }

    let mut visited_stack = HashSet::new();
    dfs_check(&clean_name, &graph, &mut visited_stack, 1)?;
    for root in graph.keys() {
        visited_stack.clear();
        dfs_check(root, &graph, &mut visited_stack, 1)?;
    }

    Ok(())
}

/// Map internal L2 failure code into a concise Chinese label (zero raw enum codes).
pub fn failure_code_to_zh(code: &str) -> String {
    match code.trim().to_ascii_lowercase().as_str() {
        "missing_crafting_table" | "no_crafting_table" => "缺少工作台".to_owned(),
        "missing_furnace" | "no_furnace" => "附近没有熔炉".to_owned(),
        "out_of_range" | "no_stand" | "unreachable" => "目标超出距离或无法到达".to_owned(),
        "path_blocked" => "前方路径受阻".to_owned(),
        "inventory_full" => "背包已满".to_owned(),
        "low_health" => "血量偏低中止".to_owned(),
        "missing_item" | "missing_materials" => "缺少所需材料".to_owned(),
        "no_target_block" => "附近没有找到目标方块".to_owned(),
        "no_place_candidate" => "附近没有合适的放置位置".to_owned(),
        "no_safe_ores" => "附近没有安全可达的矿石".to_owned(),
        "no_ready_crops" => "附近没有成熟的作物".to_owned(),
        "no_crops" => "附近没有作物".to_owned(),
        "no_farmland" | "no_soil" => "附近没有合适的耕地".to_owned(),
        "no_animals" => "附近没有可喂养的动物".to_owned(),
        "no_vehicle" => "附近没有可乘坐的载具".to_owned(),
        "invalid_item" | "invalid_block" => "目标物品或方块名称无效".to_owned(),
        "invalid_mode" => "不支持的操作类型".to_owned(),
        "l2_disconnected" => "游戏客户端连接中断".to_owned(),
        "timeout" => "动作超时".to_owned(),
        "cancelled" | "preempted" => "已被中止".to_owned(),
        _ => "当前步骤未能完成".to_owned(),
    }
}

fn failed_fin(reason: &str) -> ActionFinishedData {
    ActionFinishedData {
        action_id: String::new(),
        status: "failed".to_owned(),
        reason: Some(reason.to_owned()),
        summary: Value::Null,
    }
}

fn cancelled_fin() -> ActionFinishedData {
    ActionFinishedData {
        action_id: String::new(),
        status: "cancelled".to_owned(),
        reason: Some("cancelled".to_owned()),
        summary: Value::Null,
    }
}

/// Wire-compliant `mc_goto`: landmark -> `stand` -> `navigate(kind="point", i64)`,
/// or `query(&["scene", "stations", "drops", "observation"], None)` -> match -> `stand` -> `navigate`,
/// or `navigate(kind="tree")` for trees.
pub(crate) async fn exec_goto_action(
    l2: &L2WsClient,
    db: &McStateDb,
    guard: &LeaseGuard,
    target: &str,
    trace_id: &str,
    action_timeout: Duration,
) -> Result<ActionFinishedData, L2Error> {
    let nav_payload = if let Ok(Some(lm)) = db.find_landmark_by_name(target) {
        let bx = lm.x.floor() as i64;
        let by = lm.y.floor() as i64;
        let bz = lm.z.floor() as i64;
        let stand_q = l2
            .query(
                &["stand"],
                Some(json!({
                    "stand": {
                        "x": bx,
                        "y": by,
                        "z": bz,
                        "max_distance": 8,
                        "check_return": true
                    }
                })),
                Some(trace_id),
                Duration::from_secs(5),
            )
            .await;
        let (sx, sy, sz) = stand_q
            .ok()
            .and_then(|d| extract_stand_coords(&d))
            .unwrap_or((bx, by, bz));
        json!({ "kind": "point", "x": sx, "y": sy, "z": sz })
    } else {
        let scan_q = l2
            .query(
                &["scene", "stations", "drops", "observation"],
                None,
                Some(trace_id),
                Duration::from_secs(5),
            )
            .await?;
        if let Some((tx, ty, tz)) = match_semantic_target_coords(&scan_q, target) {
            let stand_q = l2
                .query(
                    &["stand"],
                    Some(json!({
                        "stand": {
                            "x": tx,
                            "y": ty,
                            "z": tz,
                            "max_distance": 8,
                            "check_return": true
                        }
                    })),
                    Some(trace_id),
                    Duration::from_secs(5),
                )
                .await;
            let (sx, sy, sz) = stand_q
                .ok()
                .and_then(|d| extract_stand_coords(&d))
                .unwrap_or((tx, ty, tz));
            json!({ "kind": "point", "x": sx, "y": sy, "z": sz })
        } else if is_tree_like_target(target) {
            json!({ "kind": "tree", "max_distance": 16 })
        } else {
            return Ok(failed_fin("no_stand"));
        }
    };

    l2.run_action_and_await(
        "navigate",
        nav_payload,
        Some(trace_id),
        Some(guard.cancel_flag()),
        Some(guard.cancel_notify()),
        action_timeout,
    )
    .await
}

/// Wire-compliant `mc_break`: resolves `(block_id, x_i64, y_i64, z_i64)` from `views.scene` (or `views.ores`)
/// and invokes `action: "break"` with `{ "block", "x", "y", "z" }` up to `max_blocks`.
pub(crate) async fn exec_break_action(
    l2: &L2WsClient,
    guard: &LeaseGuard,
    target: &str,
    max_blocks: u64,
    trace_id: &str,
    action_timeout: Duration,
) -> Result<ActionFinishedData, L2Error> {
    let limit = max_blocks.clamp(1, 16) as usize;
    let mut broken_coords: HashSet<(i64, i64, i64)> = HashSet::new();
    let mut last_fin: Option<ActionFinishedData> = None;

    while broken_coords.len() < limit {
        if guard.is_cancelled() {
            return Ok(cancelled_fin());
        }
        let scene_q = l2
            .query(&["scene"], None, Some(trace_id), Duration::from_secs(5))
            .await?;
        let mut candidates = extract_scene_break_targets(&scene_q, target);
        candidates.retain(|(_, x, y, z)| !broken_coords.contains(&(*x, *y, *z)));

        if candidates.is_empty()
            && broken_coords.is_empty()
            && let Ok(ores_q) = l2
                .query(
                    &["ores"],
                    Some(json!({
                        "ores": {
                            "radius": 8,
                            "height": 6,
                            "limit": limit,
                            "check_return": false
                        }
                    })),
                    Some(trace_id),
                    Duration::from_secs(5),
                )
                .await
        {
            for (id, x, y, z, _) in extract_safe_ore_targets(&ores_q, target) {
                if !broken_coords.contains(&(x, y, z)) {
                    candidates.push((id, x, y, z));
                }
            }
        }

        let Some((block_id, x, y, z)) = candidates.into_iter().next() else {
            break;
        };

        let fin = l2
            .run_action_and_await(
                "break",
                json!({ "block": block_id, "x": x, "y": y, "z": z }),
                Some(trace_id),
                Some(guard.cancel_flag()),
                Some(guard.cancel_notify()),
                action_timeout,
            )
            .await?;
        if fin.status != "ok" {
            return Ok(fin);
        }
        broken_coords.insert((x, y, z));
        last_fin = Some(fin);
    }

    Ok(last_fin.unwrap_or_else(|| failed_fin("no_target_block")))
}

/// Wire-compliant `mc_place`: queries `views: ["place"]` with `{ "place": { "block", "direction", "max_candidates": 4 } }`,
/// equips `mc_block_id`, and runs `action: "place"` with integer `{ "block", "x", "y", "z" }`.
pub(crate) async fn exec_place_action(
    l2: &L2WsClient,
    guard: &LeaseGuard,
    block: &str,
    direction: &str,
    trace_id: &str,
    action_timeout: Duration,
) -> Result<ActionFinishedData, L2Error> {
    let Some(mc_block_id) = normalize_mc_id(block) else {
        return Ok(failed_fin("invalid_block"));
    };
    let dir = normalize_relative_direction(direction);
    let place_q = l2
        .query(
            &["place"],
            Some(json!({
                "place": {
                    "block": mc_block_id,
                    "direction": dir,
                    "max_candidates": 4
                }
            })),
            Some(trace_id),
            Duration::from_secs(5),
        )
        .await?;
    let Some((px, py, pz)) = extract_place_candidate(&place_q) else {
        return Ok(failed_fin("no_place_candidate"));
    };
    let _ = l2
        .action_start(
            "equip",
            json!({ "item": mc_block_id }),
            Some(trace_id),
            Duration::from_secs(3),
        )
        .await;
    l2.run_action_and_await(
        "place",
        json!({ "block": mc_block_id, "x": px, "y": py, "z": pz }),
        Some(trace_id),
        Some(guard.cancel_flag()),
        Some(guard.cancel_notify()),
        action_timeout,
    )
    .await
}

/// Wire-compliant `mc_mine`:
/// - `mode == "tunnel"` -> `action: "mine_tunnel_plan"` with `{ "direction", "length", "profile": "1x2" }`
/// - default (`"ore"`/`"ores"`) -> `query(&["ores"], ...)` -> navigate to integer stand + break integer ore coords.
#[allow(clippy::too_many_arguments)]
pub(crate) async fn exec_mine_action(
    l2: &L2WsClient,
    guard: &LeaseGuard,
    target: &str,
    count: u64,
    mode: &str,
    direction: &str,
    trace_id: &str,
    action_timeout: Duration,
) -> Result<ActionFinishedData, L2Error> {
    let limit = count.clamp(1, 32);
    if mode.eq_ignore_ascii_case("tunnel") {
        let dir_raw = if direction.trim().is_empty() {
            target
        } else {
            direction
        };
        let dir = normalize_cardinal_direction(dir_raw);
        return l2
            .run_action_and_await(
                "mine_tunnel_plan",
                json!({
                    "direction": dir,
                    "length": limit,
                    "profile": "1x2"
                }),
                Some(trace_id),
                Some(guard.cancel_flag()),
                Some(guard.cancel_notify()),
                action_timeout,
            )
            .await;
    }

    let ores_q = l2
        .query(
            &["ores"],
            Some(json!({
                "ores": {
                    "radius": 8,
                    "height": 6,
                    "limit": limit,
                    "check_return": true
                }
            })),
            Some(trace_id),
            Duration::from_secs(5),
        )
        .await?;
    let targets = extract_safe_ore_targets(&ores_q, target);
    if targets.is_empty() {
        return Ok(failed_fin("no_safe_ores"));
    }

    let mut last_fin: Option<ActionFinishedData> = None;
    for (ore_id, ox, oy, oz, stand_opt) in targets.into_iter().take(limit as usize) {
        if guard.is_cancelled() {
            return Ok(cancelled_fin());
        }
        if let Some((sx, sy, sz)) = stand_opt {
            let nav_fin = l2
                .run_action_and_await(
                    "navigate",
                    json!({ "kind": "point", "x": sx, "y": sy, "z": sz }),
                    Some(trace_id),
                    Some(guard.cancel_flag()),
                    Some(guard.cancel_notify()),
                    action_timeout,
                )
                .await?;
            if nav_fin.status != "ok" {
                return Ok(nav_fin);
            }
        }
        let brk_fin = l2
            .run_action_and_await(
                "break",
                json!({ "block": ore_id, "x": ox, "y": oy, "z": oz }),
                Some(trace_id),
                Some(guard.cancel_flag()),
                Some(guard.cancel_notify()),
                action_timeout,
            )
            .await?;
        if brk_fin.status != "ok" {
            return Ok(brk_fin);
        }
        last_fin = Some(brk_fin);
    }

    Ok(last_fin.unwrap_or_else(|| failed_fin("no_safe_ores")))
}

/// Wire-compliant `mc_farm`: queries `views: ["farm"]` to resolve integer crop/soil coords or `entity_id`,
/// then invokes `action: "farm"` with strict `"mode"`.
pub(crate) async fn exec_farm_action(
    l2: &L2WsClient,
    guard: &LeaseGuard,
    mode: &str,
    target: &str,
    trace_id: &str,
    action_timeout: Duration,
) -> Result<ActionFinishedData, L2Error> {
    let payload = if mode == "stop" {
        json!({ "mode": "stop" })
    } else {
        let farm_q = l2
            .query(&["farm"], None, Some(trace_id), Duration::from_secs(5))
            .await?;
        match build_farm_action_payload(&farm_q, mode, target) {
            Ok(p) => p,
            Err(code) => return Ok(failed_fin(code)),
        }
    };
    l2.run_action_and_await(
        "farm",
        payload,
        Some(trace_id),
        Some(guard.cancel_flag()),
        Some(guard.cancel_notify()),
        action_timeout,
    )
    .await
}

/// Wire-compliant `vehicle` action: resolves `entity_id` from `views.vehicle` for `mount`,
/// sends `mode: "control"` + `forward: true` + `duration_ms` for `control`, or `dismount`/`stop`.
pub(crate) async fn exec_vehicle_action(
    l2: &L2WsClient,
    guard: &LeaseGuard,
    mode: &str,
    duration_ms: u64,
    trace_id: &str,
    action_timeout: Duration,
) -> Result<ActionFinishedData, L2Error> {
    let payload = match mode {
        "mount" => {
            let veh_q = l2
                .query(&["vehicle"], None, Some(trace_id), Duration::from_secs(5))
                .await?;
            let Some(eid) = extract_vehicle_mount_id(&veh_q) else {
                return Ok(failed_fin("no_vehicle"));
            };
            json!({ "mode": "mount", "entity_id": eid })
        }
        "dismount" => json!({ "mode": "dismount" }),
        "control" => build_vehicle_control_payload(duration_ms),
        "stop" => json!({ "mode": "stop" }),
        _ => return Ok(failed_fin("invalid_mode")),
    };
    l2.run_action_and_await(
        "vehicle",
        payload,
        Some(trace_id),
        Some(guard.cancel_flag()),
        Some(guard.cancel_notify()),
        action_timeout,
    )
    .await
}

async fn fetch_body_and_inventory(
    l2: &L2WsClient,
    trace_id: &str,
) -> (BodyView, InventoryView, Vec<String>) {
    let q = l2
        .query(
            &["body", "inventory", "stations"],
            None,
            Some(trace_id),
            Duration::from_secs(5),
        )
        .await;
    let Ok(data) = q else {
        return (BodyView::default(), InventoryView::default(), Vec::new());
    };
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
    let stations: Vec<String> = views
        .get("stations")
        .and_then(|s| s.get("stations"))
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|it| it.get("type").and_then(Value::as_str))
                .map(|s| {
                    s.strip_prefix("minecraft:")
                        .unwrap_or(s)
                        .to_ascii_lowercase()
                })
                .collect()
        })
        .unwrap_or_default();
    (body, inv, stations)
}

async fn evaluate_condition(cond: &SkillCondition, l2: &L2WsClient, trace_id: &str) -> bool {
    let (body, inv, stations) = fetch_body_and_inventory(l2, trace_id).await;
    match cond {
        SkillCondition::ItemCountLt { item, count } => inv.count_of(item) < *count,
        SkillCondition::ItemCountGte { item, count } => inv.count_of(item) >= *count,
        SkillCondition::HealthGte { min_health } => body.health >= f64::from(*min_health),
        SkillCondition::FoodLt { max_food } => body.food < i32::from(*max_food),
        SkillCondition::StationNearby { station } => {
            let hint = semantic_to_l2_hint(station);
            let norm = hint
                .strip_prefix("minecraft:")
                .unwrap_or(&hint)
                .to_ascii_lowercase();
            stations.iter().any(|s| s == &norm)
        }
        SkillCondition::StationMissing { station } => {
            let hint = semantic_to_l2_hint(station);
            let norm = hint
                .strip_prefix("minecraft:")
                .unwrap_or(&hint)
                .to_ascii_lowercase();
            !stations.iter().any(|s| s == &norm)
        }
    }
}

fn map_l2_err_code(e: L2Error) -> String {
    match e {
        L2Error::Disconnected(_) => "l2_disconnected".to_owned(),
        L2Error::Timeout(_) => "timeout".to_owned(),
        L2Error::Remote { code, .. } => code,
        L2Error::Protocol(m) => m,
    }
}

fn check_fin(fin: ActionFinishedData) -> Result<(), String> {
    match fin.status.as_str() {
        "ok" => Ok(()),
        "cancelled" => Err("cancelled".to_owned()),
        _ => Err(fin.reason.unwrap_or_else(|| "action_failed".to_owned())),
    }
}

/// Dispatch a single primitive tool action inside a skill step via L2 v2 WS.
#[allow(clippy::too_many_arguments)]
async fn execute_skill_primitive(
    tool: &str,
    args: &BTreeMap<String, Value>,
    l2: &L2WsClient,
    db: &McStateDb,
    trail: &BreadcrumbTrail,
    guard: &LeaseGuard,
    now_ms: i64,
    trace_id: &str,
    remaining: Duration,
) -> Result<(), String> {
    let step_timeout = remaining.min(Duration::from_secs(20));
    let get_str = |k: &str| -> String {
        args.get(k)
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_owned()
    };

    let (l2_action, payload) = match tool {
        "mc_say" => {
            let msg = get_str("message");
            if msg.is_empty() || msg.starts_with('/') {
                return Err("invalid_chat_message".into());
            }
            ("chat", json!({ "message": msg }))
        }
        "mc_look" => {
            let yaw = args
                .get("yaw_delta")
                .and_then(Value::as_f64)
                .unwrap_or(0.0)
                .clamp(-15.0, 15.0);
            let pitch = args
                .get("pitch_delta")
                .and_then(Value::as_f64)
                .unwrap_or(0.0)
                .clamp(-15.0, 15.0);
            ("look", json!({ "yaw_delta": yaw, "pitch_delta": pitch }))
        }
        "mc_goto" => {
            let target = get_str("target");
            let fin = exec_goto_action(l2, db, guard, &target, trace_id, step_timeout)
                .await
                .map_err(map_l2_err_code)?;
            return check_fin(fin);
        }
        "mc_return" => {
            let out = run_safe_return(l2, trail, guard, trace_id)
                .await
                .map_err(map_l2_err_code)?;
            if out.cancelled {
                return Err("cancelled".to_owned());
            }
            if out.blocked {
                return Err("path_blocked".to_owned());
            }
            return Ok(());
        }
        "mc_explore" => {
            let direction = get_str("direction");
            let steps = args
                .get("steps")
                .and_then(Value::as_u64)
                .unwrap_or(2)
                .clamp(1, 5) as usize;
            let lm = {
                let s = get_str("landmark_name");
                if s.is_empty() { None } else { Some(s) }
            };
            let out = run_surface_explore(
                l2,
                db,
                trail,
                guard,
                &direction,
                steps,
                lm.as_deref(),
                now_ms,
                trace_id,
            )
            .await
            .map_err(map_l2_err_code)?;
            if out.cancelled {
                return Err("cancelled".to_owned());
            }
            return Ok(());
        }
        "mc_break" => {
            let target = get_str("target");
            let max_blocks = args
                .get("max_blocks")
                .and_then(Value::as_u64)
                .unwrap_or(8)
                .clamp(1, 16);
            let fin = exec_break_action(l2, guard, &target, max_blocks, trace_id, step_timeout)
                .await
                .map_err(map_l2_err_code)?;
            return check_fin(fin);
        }
        "mc_place" => {
            let block = get_str("block");
            let direction = get_str("direction");
            let fin = exec_place_action(l2, guard, &block, &direction, trace_id, step_timeout)
                .await
                .map_err(map_l2_err_code)?;
            return check_fin(fin);
        }
        "mc_pickup" => {
            let radius = args.get("radius").and_then(Value::as_f64).unwrap_or(4.0);
            ("pickup", build_pickup_payload(&get_str("target"), radius))
        }
        "mc_use_item" => {
            let item = get_str("item");
            let (equip_id, use_payload) = build_use_item_payload(&item).map_err(str::to_owned)?;
            if let Some(mc_id) = equip_id {
                let _ = l2
                    .action_start(
                        "equip",
                        json!({ "item": mc_id }),
                        Some(trace_id),
                        Duration::from_secs(3),
                    )
                    .await;
            }
            ("use_item", use_payload)
        }
        "mc_craft" => {
            let Some(item) = normalize_mc_id(&get_str("item")) else {
                return Err("invalid_item".to_owned());
            };
            let count = args
                .get("count")
                .and_then(Value::as_u64)
                .unwrap_or(1)
                .clamp(1, 64);
            (
                "craft",
                json!({ "item": item, "count": count, "station": "auto" }),
            )
        }
        "mc_smelt" => {
            let count = args
                .get("count")
                .and_then(Value::as_u64)
                .unwrap_or(1)
                .clamp(1, 64);
            let payload = build_smelt_payload(&get_str("item"), &get_str("fuel"), count)
                .map_err(str::to_owned)?;
            ("smelt", payload)
        }
        "mc_mine" => {
            let target = get_str("target");
            let mode = get_str("mode");
            let direction = get_str("direction");
            let count = args
                .get("count")
                .and_then(Value::as_u64)
                .unwrap_or(4)
                .clamp(1, 32);
            let fin = exec_mine_action(
                l2,
                guard,
                &target,
                count,
                &mode,
                &direction,
                trace_id,
                step_timeout,
            )
            .await
            .map_err(map_l2_err_code)?;
            return check_fin(fin);
        }
        "mc_farm" => {
            let op = {
                let raw = get_str("op");
                if raw.is_empty() {
                    "harvest".to_owned()
                } else {
                    raw
                }
            };
            let target = get_str("target");
            let fin = exec_farm_action(l2, guard, &op, &target, trace_id, step_timeout)
                .await
                .map_err(map_l2_err_code)?;
            return check_fin(fin);
        }
        "mc_container" => {
            let op = get_str("op");
            let item = get_str("item");
            let count = args
                .get("count")
                .and_then(Value::as_u64)
                .unwrap_or(1)
                .clamp(1, 64);
            let src = get_str("src");
            let dst = get_str("dst");
            let payload = build_container_action_payload(&op, &item, count, &src, &dst)
                .map_err(str::to_owned)?;
            ("container", payload)
        }
        "mc_trade" => {
            let op = get_str("op");
            let offer = args
                .get("offer")
                .or_else(|| args.get("offer_index"))
                .and_then(Value::as_u64)
                .unwrap_or(0);
            let payload = build_trade_action_payload(&op, offer).map_err(str::to_owned)?;
            ("trade", payload)
        }
        "mc_mobility" => {
            let kind = get_str("kind");
            let op = get_str("op");
            let duration_ms = args
                .get("duration_ms")
                .and_then(Value::as_u64)
                .unwrap_or(1_500);
            if kind == "elytra" {
                let payload =
                    build_elytra_action_payload(&op, duration_ms).map_err(str::to_owned)?;
                ("elytra", payload)
            } else {
                let fin = exec_vehicle_action(l2, guard, &op, duration_ms, trace_id, step_timeout)
                    .await
                    .map_err(map_l2_err_code)?;
                return check_fin(fin);
            }
        }
        "mc_fight" => {
            let duration_s = args
                .get("duration_s")
                .and_then(Value::as_u64)
                .unwrap_or(15)
                .clamp(5, 120);
            (
                "attack",
                build_attack_pve_payload(duration_s, &get_str("target")),
            )
        }
        "mc_follow" => {
            let player = get_str("player");
            ("follow", json!({ "player_name": player }))
        }
        "mc_status" | "mc_see" => {
            let _ = l2
                .query(&["body"], None, Some(trace_id), Duration::from_secs(5))
                .await
                .map_err(map_l2_err_code)?;
            return Ok(());
        }
        other => return Err(format!("unsupported_skill_tool:{other}")),
    };

    let fin = l2
        .run_action_and_await(
            l2_action,
            payload,
            Some(trace_id),
            Some(guard.cancel_flag()),
            Some(guard.cancel_notify()),
            step_timeout,
        )
        .await
        .map_err(map_l2_err_code)?;

    check_fin(fin)
}

struct ExecCtx<'a> {
    l2: &'a L2WsClient,
    db: &'a McStateDb,
    trail: &'a BreadcrumbTrail,
    guard: &'a LeaseGuard,
    now_ms: i64,
    trace_id: &'a str,
    deadline: Instant,
    atomic_steps_used: usize,
    completed_steps: usize,
    failed_step_index: Option<usize>,
    failure_code: Option<String>,
    cancelled: bool,
}

fn run_spec_recursive<'a, 'b>(
    ctx: &'b mut ExecCtx<'a>,
    spec: SkillSpec,
    depth: usize,
    is_root: bool,
) -> std::pin::Pin<Box<dyn std::future::Future<Output = Result<(), String>> + Send + 'b>>
where
    'a: 'b,
{
    Box::pin(async move {
        if depth > MAX_SKILL_CALL_DEPTH {
            return Err("skill_cycle_or_depth_exceeded".to_owned());
        }
        for (idx, node) in spec.steps.into_iter().enumerate() {
            if ctx.guard.is_cancelled() {
                ctx.cancelled = true;
                return Err("cancelled".to_owned());
            }
            if Instant::now() >= ctx.deadline {
                return Err("timeout".to_owned());
            }
            match node {
                SkillNode::Action {
                    tool,
                    args,
                    when,
                    repeat,
                    on_fail,
                } => {
                    if let Some(cond) = when
                        && !evaluate_condition(&cond, ctx.l2, ctx.trace_id).await
                    {
                        if is_root {
                            ctx.completed_steps += 1;
                        }
                        continue;
                    }
                    let mut step_ok = true;
                    let mut step_err = String::new();
                    for _ in 0..repeat.max(1) {
                        if ctx.guard.is_cancelled() {
                            ctx.cancelled = true;
                            return Err("cancelled".to_owned());
                        }
                        if ctx.atomic_steps_used >= MAX_ATOMIC_STEPS_HARD_CAP {
                            step_ok = false;
                            step_err = "step_limit_exceeded".to_owned();
                            break;
                        }
                        let now = Instant::now();
                        if now >= ctx.deadline {
                            step_ok = false;
                            step_err = "timeout".to_owned();
                            break;
                        }
                        ctx.atomic_steps_used += 1;
                        let rem = ctx.deadline - now;
                        if let Err(err_code) = execute_skill_primitive(
                            &tool,
                            &args,
                            ctx.l2,
                            ctx.db,
                            ctx.trail,
                            ctx.guard,
                            ctx.now_ms,
                            ctx.trace_id,
                            rem,
                        )
                        .await
                        {
                            if err_code == "cancelled" {
                                ctx.cancelled = true;
                                return Err("cancelled".to_owned());
                            }
                            match on_fail.as_deref() {
                                Some(SkillFallback::Skip) => {}
                                Some(SkillFallback::RetryOnce) => {
                                    if ctx.atomic_steps_used < MAX_ATOMIC_STEPS_HARD_CAP
                                        && Instant::now() < ctx.deadline
                                    {
                                        ctx.atomic_steps_used += 1;
                                        let rem2 =
                                            ctx.deadline.saturating_duration_since(Instant::now());
                                        if let Err(e2) = execute_skill_primitive(
                                            &tool,
                                            &args,
                                            ctx.l2,
                                            ctx.db,
                                            ctx.trail,
                                            ctx.guard,
                                            ctx.now_ms,
                                            ctx.trace_id,
                                            rem2,
                                        )
                                        .await
                                        {
                                            step_ok = false;
                                            step_err = e2;
                                            break;
                                        }
                                    } else {
                                        step_ok = false;
                                        step_err = err_code;
                                        break;
                                    }
                                }
                                Some(SkillFallback::RunAction {
                                    tool: fb_tool,
                                    args: fb_args,
                                }) => {
                                    if ctx.atomic_steps_used < MAX_ATOMIC_STEPS_HARD_CAP
                                        && Instant::now() < ctx.deadline
                                    {
                                        ctx.atomic_steps_used += 1;
                                        let rem2 =
                                            ctx.deadline.saturating_duration_since(Instant::now());
                                        if let Err(e2) = execute_skill_primitive(
                                            fb_tool,
                                            fb_args,
                                            ctx.l2,
                                            ctx.db,
                                            ctx.trail,
                                            ctx.guard,
                                            ctx.now_ms,
                                            ctx.trace_id,
                                            rem2,
                                        )
                                        .await
                                        {
                                            step_ok = false;
                                            step_err = e2;
                                            break;
                                        }
                                    } else {
                                        step_ok = false;
                                        step_err = err_code;
                                        break;
                                    }
                                }
                                Some(SkillFallback::RunSkill { skill: fb_skill }) => {
                                    let child_stored = ctx
                                        .db
                                        .get_skill(fb_skill)
                                        .map_err(|e| e.to_string())?
                                        .ok_or_else(|| format!("missing_subskill:{fb_skill}"))?;
                                    let child_spec: SkillSpec =
                                        serde_json::from_str(&child_stored.spec_json)
                                            .map_err(|e| format!("bad_subskill:{e}"))?;
                                    if let Err(e2) =
                                        run_spec_recursive(ctx, child_spec, depth + 1, false).await
                                    {
                                        step_ok = false;
                                        step_err = e2;
                                        break;
                                    }
                                }
                                None => {
                                    step_ok = false;
                                    step_err = err_code;
                                    break;
                                }
                            }
                        }
                    }
                    if !step_ok {
                        if is_root {
                            ctx.failed_step_index = Some(idx);
                            ctx.failure_code = Some(step_err.clone());
                        }
                        return Err(step_err);
                    }
                    if is_root {
                        ctx.completed_steps += 1;
                    }
                }
                SkillNode::CallSkill {
                    skill,
                    when,
                    repeat,
                } => {
                    if let Some(cond) = when
                        && !evaluate_condition(&cond, ctx.l2, ctx.trace_id).await
                    {
                        if is_root {
                            ctx.completed_steps += 1;
                        }
                        continue;
                    }
                    let child_stored = ctx
                        .db
                        .get_skill(&skill)
                        .map_err(|e| e.to_string())?
                        .ok_or_else(|| format!("missing_subskill:{skill}"))?;
                    let child_spec: SkillSpec = serde_json::from_str(&child_stored.spec_json)
                        .map_err(|e| format!("bad_subskill:{e}"))?;
                    for _ in 0..repeat.max(1) {
                        if let Err(err_code) =
                            run_spec_recursive(ctx, child_spec.clone(), depth + 1, false).await
                        {
                            if is_root {
                                ctx.failed_step_index = Some(idx);
                                ctx.failure_code = Some(err_code.clone());
                            }
                            return Err(err_code);
                        }
                    }
                    if is_root {
                        ctx.completed_steps += 1;
                    }
                }
            }
        }
        Ok(())
    })
}

/// Execute a stored declarative skill under an already-acquired `BackgroundTask` Lease.
#[allow(clippy::too_many_arguments)]
pub async fn run_skill(
    skill_name: &str,
    l2: &L2WsClient,
    db: &McStateDb,
    trail: &BreadcrumbTrail,
    guard: &LeaseGuard,
    now_ms: i64,
    trace_id: &str,
) -> Result<SkillRunReport, PluginError> {
    let stored = db
        .get_skill(skill_name)?
        .ok_or_else(|| PluginError::InvalidArgs(format!("未找到技能「{skill_name}」。")))?;
    let spec: SkillSpec = serde_json::from_str(&stored.spec_json)
        .map_err(|e| PluginError::Execution(format!("解析技能「{skill_name}」失败: {e}")))?;

    let started = Instant::now();
    let (_, inv_before_view, _) = fetch_body_and_inventory(l2, trace_id).await;
    let inv_before = inv_before_view.count_map();

    let total_steps = spec.steps.len();
    let mut ctx = ExecCtx {
        l2,
        db,
        trail,
        guard,
        now_ms,
        trace_id,
        deadline: started + Duration::from_secs(u64::from(spec.max_duration_s)),
        atomic_steps_used: 0,
        completed_steps: 0,
        failed_step_index: None,
        failure_code: None,
        cancelled: false,
    };

    let exec_res = run_spec_recursive(&mut ctx, spec, 1, true).await;
    let elapsed_ms = started.elapsed().as_millis().min(u64::MAX as u128) as u64;

    let (_, inv_after_view, _) = fetch_body_and_inventory(l2, trace_id).await;
    let inv_after = inv_after_view.count_map();
    let delta_summary = format_inventory_delta(&inv_before, &inv_after);

    let outcome = if ctx.cancelled || matches!(&exec_res, Err(e) if e == "cancelled") {
        "cancelled".to_owned()
    } else if exec_res.is_ok() {
        "ok".to_owned()
    } else if ctx.completed_steps > 0 {
        "partial".to_owned()
    } else {
        "failed".to_owned()
    };

    let failure_code = match &exec_res {
        Ok(()) => None,
        Err(code) => ctx.failure_code.clone().or_else(|| Some(code.clone())),
    };
    let failure_reason_label = failure_code.as_deref().map(failure_code_to_zh);

    let run_id = format!("run-{}", Uuid::new_v4().simple());
    let run_rec = StoredSkillRun {
        run_id: run_id.clone(),
        trace_id: trace_id.to_owned(),
        skill_name: stored.name.clone(),
        version: stored.version,
        outcome: outcome.clone(),
        completed_steps: ctx.completed_steps as i64,
        total_steps: total_steps as i64,
        failed_step: ctx.failed_step_index.map(|i| i as i64),
        failure_code,
        delta_summary: delta_summary.clone(),
        elapsed_ms: elapsed_ms as i64,
        created_at: now_ms,
    };

    let mut report = SkillRunReport {
        run_id,
        skill_name: stored.name,
        version: stored.version,
        outcome,
        completed_steps: ctx.completed_steps,
        total_steps,
        elapsed_ms,
        failed_step_index: ctx.failed_step_index,
        failure_reason_label,
        inventory_delta: delta_summary,
        reached_milestone: false,
    };

    let summary_zh = report.to_concise_zh();
    let reached_milestone = db.record_skill_run(&run_rec, &summary_zh)?;
    report.reached_milestone = reached_milestone;
    Ok(report)
}
