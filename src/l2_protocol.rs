//! L2 v2 WebSocket wire protocol types matching the NeoForge client mod (`neoforge-client`).
//!
//! Envelope schema:
//! - Request:  `{ "v": 2, "kind": "req", "id": "r-1", "trace_id": "tr-...", "op": "...", "payload": {...} }`
//! - Response: `{ "v": 2, "kind": "res", "id": "r-1", "ok": true, "data": {...} }`
//! - Event:    `{ "v": 2, "kind": "event", "seq": 1, "ts_ms": 1764600000000, "topic": "...", "data": {...} }`

use serde::{Deserialize, Deserializer, Serialize};
use serde_json::{Value, json};
use std::collections::BTreeMap;

pub const L2_PROTOCOL_VERSION: u8 = 2;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct L2Request {
    pub v: u8,
    pub kind: String,
    pub id: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub trace_id: Option<String>,
    pub op: String,
    #[serde(default)]
    pub payload: Value,
}

impl L2Request {
    pub fn new(id: String, trace_id: Option<String>, op: &str, payload: Value) -> Self {
        Self {
            v: L2_PROTOCOL_VERSION,
            kind: "req".to_owned(),
            id,
            trace_id,
            op: op.to_owned(),
            payload,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct L2ErrorObj {
    pub code: String,
    #[serde(default)]
    pub retryable: bool,
    #[serde(default)]
    pub detail: String,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct L2Response {
    pub v: u8,
    pub kind: String,
    pub id: String,
    pub ok: bool,
    #[serde(default)]
    pub data: Value,
    #[serde(default)]
    pub error: Option<L2ErrorObj>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct L2Event {
    pub v: u8,
    pub kind: String,
    #[serde(default)]
    pub seq: u64,
    #[serde(default)]
    pub ts_ms: i64,
    pub topic: String,
    #[serde(default)]
    pub data: Value,
}

#[derive(Clone, Debug)]
pub enum L2IncomingFrame {
    Response(L2Response),
    Event(L2Event),
}

/// Parse an incoming JSON text frame from L2 v2 WS.
pub fn parse_l2_frame(raw: &str) -> Result<L2IncomingFrame, String> {
    let val: Value = serde_json::from_str(raw).map_err(|e| format!("invalid L2 json: {e}"))?;
    let kind = val.get("kind").and_then(Value::as_str).unwrap_or("");
    match kind {
        "res" => {
            let resp: L2Response =
                serde_json::from_value(val).map_err(|e| format!("invalid L2 res: {e}"))?;
            Ok(L2IncomingFrame::Response(resp))
        }
        "event" => {
            let ev: L2Event =
                serde_json::from_value(val).map_err(|e| format!("invalid L2 event: {e}"))?;
            Ok(L2IncomingFrame::Event(ev))
        }
        other => Err(format!("unsupported L2 frame kind: {other:?}")),
    }
}

fn deserialize_null_default<'de, D, T>(deserializer: D) -> Result<T, D::Error>
where
    T: Default + Deserialize<'de>,
    D: Deserializer<'de>,
{
    let opt = Option::<T>::deserialize(deserializer)?;
    Ok(opt.unwrap_or_default())
}

fn default_max_health() -> f64 {
    20.0
}

fn deserialize_null_max_health<'de, D>(deserializer: D) -> Result<f64, D::Error>
where
    D: Deserializer<'de>,
{
    let opt = Option::<f64>::deserialize(deserializer)?;
    Ok(opt.unwrap_or_else(default_max_health))
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct BodyView {
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub connection_state: String,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub player_present: bool,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub player_name: String,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub dimension: String,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub x: f64,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub y: f64,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub z: f64,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub yaw: f64,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub pitch: f64,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub health: f64,
    #[serde(
        default = "default_max_health",
        deserialize_with = "deserialize_null_max_health"
    )]
    pub max_health: f64,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub food: i32,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub mode: String,
    #[serde(default)]
    pub held: Option<String>,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub on_ground: bool,
}

impl Default for BodyView {
    fn default() -> Self {
        Self {
            connection_state: String::new(),
            player_present: false,
            player_name: String::new(),
            dimension: String::new(),
            x: 0.0,
            y: 0.0,
            z: 0.0,
            yaw: 0.0,
            pitch: 0.0,
            health: 0.0,
            max_health: default_max_health(),
            food: 0,
            mode: String::new(),
            held: None,
            on_ground: false,
        }
    }
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct InventoryItem {
    #[serde(default, alias = "item", deserialize_with = "deserialize_null_default")]
    pub id: String,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub count: u32,
}

/// Java `InventoryStatus.SlotDetail` JSON object for `views.inventory.held`.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct InventoryHeldSlot {
    #[serde(default)]
    pub id: Option<String>,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub count: u32,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub slot: i32,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub section: String,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub empty: bool,
}

/// Accepts either Java `InventoryStatus.SlotDetail` object or a plain string item id.
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(untagged)]
pub enum InventoryHeld {
    Slot(InventoryHeldSlot),
    ItemId(String),
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct InventoryView {
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub items: Vec<InventoryItem>,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub free_slots: u32,
    #[serde(default)]
    pub held: Option<InventoryHeld>,
}

impl InventoryView {
    /// Extract the held item id from Java `InventoryStatus.held` (`SlotDetail` object or `null`).
    pub fn held_item_id(&self) -> Option<&str> {
        match self.held.as_ref()? {
            InventoryHeld::Slot(slot) => {
                if slot.empty {
                    return None;
                }
                slot.id
                    .as_deref()
                    .map(str::trim)
                    .filter(|id| !id.is_empty())
            }
            InventoryHeld::ItemId(id) => {
                let trimmed = id.trim();
                if trimmed.is_empty() {
                    None
                } else {
                    Some(trimmed)
                }
            }
        }
    }

    /// Aggregate item counts by normalized item id (without `minecraft:` prefix).
    pub fn count_map(&self) -> BTreeMap<String, u32> {
        let mut out = BTreeMap::new();
        for item in &self.items {
            let norm = item
                .id
                .trim()
                .strip_prefix("minecraft:")
                .unwrap_or(item.id.trim())
                .to_ascii_lowercase();
            if !norm.is_empty() && item.count > 0 {
                let entry: &mut u32 = out.entry(norm).or_insert(0);
                *entry = entry.saturating_add(item.count);
            }
        }
        out
    }

    pub fn count_of(&self, query: &str) -> u32 {
        let hint = crate::scrub::semantic_to_l2_hint(query);
        let target = hint
            .trim()
            .strip_prefix("minecraft:")
            .unwrap_or(hint.trim())
            .to_ascii_lowercase();
        self.count_map().get(&target).copied().unwrap_or(0)
    }

    /// Find an edible food item currently in inventory.
    pub fn find_food_item(&self) -> Option<String> {
        const FOODS: &[&str] = &[
            "cooked_beef",
            "cooked_porkchop",
            "cooked_mutton",
            "cooked_chicken",
            "baked_potato",
            "bread",
            "apple",
            "carrot",
            "cooked_cod",
            "cooked_salmon",
            "golden_carrot",
        ];
        for item in &self.items {
            if item.count == 0 {
                continue;
            }
            let norm = item
                .id
                .trim()
                .strip_prefix("minecraft:")
                .unwrap_or(item.id.trim())
                .to_ascii_lowercase();
            if FOODS.contains(&norm.as_str()) {
                return Some(normalize_mc_id(&item.id).unwrap_or_else(|| item.id.clone()));
            }
        }
        None
    }
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct ScreenshotData {
    #[serde(
        default,
        alias = "png_base64",
        deserialize_with = "deserialize_null_default"
    )]
    pub data_base64: String,
    #[serde(default = "default_png_mime")]
    pub mime_type: String,
}

fn default_png_mime() -> String {
    "image/png".to_owned()
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct ActionFinishedData {
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub action_id: String,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub status: String,
    #[serde(default)]
    pub reason: Option<String>,
    #[serde(default)]
    pub summary: Value,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct GameChatData {
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub sender: String,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub message: String,
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub is_system: bool,
}

/// Matches Java `EventPushBus.emitGameDamage`:
/// `{ "source", "health", "max_health", "from_player", "attacker" }`.
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct GameDamageData {
    #[serde(default, deserialize_with = "deserialize_null_default")]
    pub source: String,
    #[serde(
        default,
        alias = "remaining_health",
        deserialize_with = "deserialize_null_default"
    )]
    pub health: f64,
    #[serde(
        default = "default_max_health",
        deserialize_with = "deserialize_null_max_health"
    )]
    pub max_health: f64,
    #[serde(
        default,
        alias = "by_player",
        deserialize_with = "deserialize_null_default"
    )]
    pub from_player: bool,
    #[serde(default)]
    pub attacker: Option<String>,
}

impl Default for GameDamageData {
    fn default() -> Self {
        Self {
            source: String::new(),
            health: 0.0,
            max_health: default_max_health(),
            from_player: false,
            attacker: None,
        }
    }
}

/// Check whether `s` matches Java's strict `namespace:path` resource ID regex
/// (`[a-z0-9_.-]+:[a-z0-9_./-]+`, max 128 chars).
pub fn is_valid_mc_resource_id(s: &str) -> bool {
    if s.is_empty() || s.len() > 128 {
        return false;
    }
    let Some((ns, path)) = s.split_once(':') else {
        return false;
    };
    if ns.is_empty() || path.is_empty() || path.contains(':') {
        return false;
    }
    ns.bytes()
        .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'_' | b'.' | b'-'))
        && path.bytes().all(|b| {
            b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'_' | b'.' | b'/' | b'-')
        })
}

/// Normalize a Chinese semantic name or short English identifier into a Java-compatible
/// `namespace:path` Minecraft resource ID (e.g. `"工作台"` / `"crafting_table"` -> `"minecraft:crafting_table"`).
pub fn normalize_mc_id(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let hint = crate::scrub::semantic_to_l2_hint(trimmed);
    let low = hint.trim().to_ascii_lowercase();
    let aliased = match low.as_str() {
        "tree" | "wood" | "log" => "minecraft:oak_log",
        "planks" => "minecraft:oak_planks",
        "bed" => "minecraft:white_bed",
        "boat" => "minecraft:oak_boat",
        "table" => "minecraft:crafting_table",
        other => other,
    };
    if is_valid_mc_resource_id(aliased) {
        return Some(aliased.to_owned());
    }
    if !aliased.contains(':')
        && !aliased.is_empty()
        && aliased.len() <= 118
        && aliased.bytes().all(|b| {
            b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'_' | b'.' | b'/' | b'-')
        })
    {
        return Some(format!("minecraft:{aliased}"));
    }
    None
}

pub fn normalize_mc_id_or_default(raw: &str, default_id: &str) -> String {
    normalize_mc_id(raw).unwrap_or_else(|| default_id.to_owned())
}

/// Normalize a cardinal direction into Java `TunnelSpec.DIRECTIONS` (`north|south|east|west`).
pub fn normalize_cardinal_direction(raw: &str) -> &'static str {
    let low = raw.trim().to_ascii_lowercase();
    match low.as_str() {
        "north" | "n" | "北" | "向北" | "北方" => "north",
        "south" | "s" | "南" | "向南" | "南方" => "south",
        "west" | "w" | "西" | "向西" | "西方" => "west",
        _ => "east",
    }
}

/// Normalize a relative direction into Java `ReachCandidatesPlanner` (`front|back|left|right`).
pub fn normalize_relative_direction(raw: &str) -> &'static str {
    let low = raw.trim().to_ascii_lowercase();
    match low.as_str() {
        "back" | "behind" | "后" | "后面" | "背后" => "back",
        "left" | "左" | "左边" => "left",
        "right" | "右" | "右边" => "right",
        _ => "front",
    }
}

/// Extract an integer coordinate (`i64`) from a JSON number (exact integer or floor of float).
pub fn json_coord_i64(obj: &Value, key: &str) -> Option<i64> {
    let v = obj.get(key)?;
    v.as_i64().or_else(|| v.as_f64().map(|f| f.floor() as i64))
}

/// Extract `(x, y, z)` integer block coords from an object with `x`, `y`, `z` keys.
pub fn extract_xyz_i64(obj: &Value) -> Option<(i64, i64, i64)> {
    Some((
        json_coord_i64(obj, "x")?,
        json_coord_i64(obj, "y")?,
        json_coord_i64(obj, "z")?,
    ))
}

/// Read Java `StandView` nested coordinates: `data.stand.stand.{x, y, z}`.
pub fn extract_stand_coords(query_data: &Value) -> Option<(i64, i64, i64)> {
    let views = query_data.get("views").unwrap_or(query_data);
    let stand_view = views.get("stand")?;
    stand_view
        .get("stand")
        .and_then(extract_xyz_i64)
        .or_else(|| extract_xyz_i64(stand_view))
}

/// Read Java `PlaceView` candidate integer coordinates: `data.place.candidates[0].{x, y, z}`
/// (preferring the first candidate where `reason` is null/absent).
pub fn extract_place_candidate(query_data: &Value) -> Option<(i64, i64, i64)> {
    let views = query_data.get("views").unwrap_or(query_data);
    let place = views.get("place")?;
    if let Some(cands) = place.get("candidates").and_then(Value::as_array) {
        if let Some(usable) = cands
            .iter()
            .find(|c| c.get("reason").is_none_or(Value::is_null))
            && let Some(xyz) =
                extract_xyz_i64(usable).or_else(|| usable.get("target").and_then(extract_xyz_i64))
        {
            return Some(xyz);
        }
        if let Some(first) = cands.first()
            && let Some(xyz) =
                extract_xyz_i64(first).or_else(|| first.get("target").and_then(extract_xyz_i64))
        {
            return Some(xyz);
        }
    }
    extract_xyz_i64(place)
}

pub fn is_tree_like_target(raw: &str) -> bool {
    let low = raw.trim().to_ascii_lowercase();
    low.contains("树")
        || low.contains("原木")
        || low.contains("木头")
        || low == "tree"
        || low == "wood"
        || low == "log"
        || low.ends_with("_log")
}

fn id_matches_hint(candidate_id: &str, wanted_id: Option<&str>, raw_low: &str) -> bool {
    let cand_low = candidate_id.trim().to_ascii_lowercase();
    let cand_short = cand_low.strip_prefix("minecraft:").unwrap_or(&cand_low);
    if let Some(w) = wanted_id {
        let w_low = w.to_ascii_lowercase();
        let w_short = w_low.strip_prefix("minecraft:").unwrap_or(&w_low);
        if cand_low == w_low || cand_short == w_short {
            return true;
        }
        if w_short.ends_with("_log") && cand_short.ends_with("_log") {
            return true;
        }
    }
    !raw_low.is_empty() && (cand_low.contains(raw_low) || cand_short.contains(raw_low))
}

/// Resolve a semantic target (station / scene block / drop / entity / nearby player) from
/// `query(&["scene", "stations", "drops", "observation"], None)` into integer `(x, y, z)`.
pub fn match_semantic_target_coords(
    query_data: &Value,
    raw_target: &str,
) -> Option<(i64, i64, i64)> {
    let views = query_data.get("views").unwrap_or(query_data);
    let wanted_id = normalize_mc_id(raw_target);
    let raw_low = raw_target.trim().to_ascii_lowercase();
    let tree_mode = is_tree_like_target(raw_target);

    // 1. Stations (`views.stations.stations[]`)
    if let Some(stations) = views
        .get("stations")
        .and_then(|s| s.get("stations"))
        .and_then(Value::as_array)
    {
        for st in stations {
            let st_type = st.get("type").and_then(Value::as_str).unwrap_or("");
            if id_matches_hint(st_type, wanted_id.as_deref(), &raw_low)
                && let Some(xyz) = extract_xyz_i64(st)
            {
                return Some(xyz);
            }
        }
    }

    // 2. Scene blocks (`views.scene.blocks[]` using `"id"` + `nearest` / `points[0]`)
    if let Some(blocks) = views
        .get("scene")
        .and_then(|s| s.get("blocks"))
        .and_then(Value::as_array)
    {
        for blk in blocks {
            let bid = blk.get("id").and_then(Value::as_str).unwrap_or("");
            let cat = blk.get("category").and_then(Value::as_str).unwrap_or("");
            let matched = id_matches_hint(bid, wanted_id.as_deref(), &raw_low)
                || (tree_mode && (cat.eq_ignore_ascii_case("log") || bid.ends_with("_log")));
            if matched
                && let Some(xyz) = blk
                    .get("nearest")
                    .and_then(extract_xyz_i64)
                    .or_else(|| {
                        blk.get("points")
                            .and_then(Value::as_array)
                            .and_then(|pts| pts.first())
                            .and_then(extract_xyz_i64)
                    })
                    .or_else(|| extract_xyz_i64(blk))
            {
                return Some(xyz);
            }
        }
    }

    // 3. Drops (`views.drops.items[]`)
    if let Some(drops) = views
        .get("drops")
        .and_then(|d| d.get("items"))
        .and_then(Value::as_array)
    {
        for item in drops {
            let item_id = item.get("id").and_then(Value::as_str).unwrap_or("");
            if id_matches_hint(item_id, wanted_id.as_deref(), &raw_low)
                && let Some(xyz) = extract_xyz_i64(item)
            {
                return Some(xyz);
            }
        }
    }

    // 4. Scene entities (`views.scene.entities[]`)
    if let Some(entities) = views
        .get("scene")
        .and_then(|s| s.get("entities"))
        .and_then(Value::as_array)
    {
        for ent in entities {
            let etype = ent.get("type").and_then(Value::as_str).unwrap_or("");
            if id_matches_hint(etype, wanted_id.as_deref(), &raw_low)
                && let Some(xyz) = extract_xyz_i64(ent)
            {
                return Some(xyz);
            }
        }
    }

    // 5. Nearby players (`views.observation.nearby_players[]`)
    if let Some(players) = views
        .get("observation")
        .and_then(|o| o.get("nearby_players"))
        .and_then(Value::as_array)
    {
        for pl in players {
            let pname = pl.get("name").and_then(Value::as_str).unwrap_or("");
            if !raw_low.is_empty()
                && pname.eq_ignore_ascii_case(raw_target.trim())
                && let Some(xyz) = extract_xyz_i64(pl)
            {
                return Some(xyz);
            }
        }
    }

    None
}

/// Extract breakable `(block_id, x, y, z)` candidates from `views.scene.blocks[]` matching `raw_target`.
pub fn extract_scene_break_targets(
    query_data: &Value,
    raw_target: &str,
) -> Vec<(String, i64, i64, i64)> {
    let views = query_data.get("views").unwrap_or(query_data);
    let wanted_id = normalize_mc_id(raw_target);
    let raw_low = raw_target.trim().to_ascii_lowercase();
    let tree_mode = is_tree_like_target(raw_target);

    let mut out = Vec::new();
    let Some(blocks) = views
        .get("scene")
        .and_then(|s| s.get("blocks"))
        .and_then(Value::as_array)
    else {
        return out;
    };

    for blk in blocks {
        let bid = blk.get("id").and_then(Value::as_str).unwrap_or("");
        let cat = blk.get("category").and_then(Value::as_str).unwrap_or("");
        let matched = id_matches_hint(bid, wanted_id.as_deref(), &raw_low)
            || (tree_mode && (cat.eq_ignore_ascii_case("log") || bid.ends_with("_log")));
        if !matched {
            continue;
        }
        let Some(norm_id) = normalize_mc_id(bid) else {
            continue;
        };
        if let Some(points) = blk.get("points").and_then(Value::as_array)
            && !points.is_empty()
        {
            for pt in points {
                if let Some((x, y, z)) = extract_xyz_i64(pt) {
                    out.push((norm_id.clone(), x, y, z));
                }
            }
        } else if let Some((x, y, z)) = blk
            .get("nearest")
            .and_then(extract_xyz_i64)
            .or_else(|| extract_xyz_i64(blk))
        {
            out.push((norm_id, x, y, z));
        }
    }
    out
}

pub type SafeOreTarget = (String, i64, i64, i64, Option<(i64, i64, i64)>);

/// Extract safe ore targets `(ore_id, x, y, z, stand_xyz)` from `views.ores.items[]`.
pub fn extract_safe_ore_targets(query_data: &Value, raw_target: &str) -> Vec<SafeOreTarget> {
    let views = query_data.get("views").unwrap_or(query_data);
    let wanted_id = normalize_mc_id(raw_target);
    let raw_low = raw_target.trim().to_ascii_lowercase();

    let Some(items) = views
        .get("ores")
        .and_then(|o| o.get("items"))
        .and_then(Value::as_array)
    else {
        return Vec::new();
    };

    let mut matched = Vec::new();
    let mut fallback = Vec::new();
    for it in items {
        let safe = it.get("safe").and_then(Value::as_bool).unwrap_or(true);
        if !safe {
            continue;
        }
        let raw_id = it
            .get("id")
            .and_then(Value::as_str)
            .or_else(|| it.get("block").and_then(Value::as_str))
            .unwrap_or("");
        let Some(norm_id) = normalize_mc_id(raw_id) else {
            continue;
        };
        let Some((x, y, z)) = extract_xyz_i64(it) else {
            continue;
        };
        let stand = it.get("stand").and_then(extract_xyz_i64);
        let tuple = (norm_id.clone(), x, y, z, stand);
        if id_matches_hint(&norm_id, wanted_id.as_deref(), &raw_low) {
            matched.push(tuple);
        } else {
            fallback.push(tuple);
        }
    }
    if !matched.is_empty() {
        matched
    } else {
        fallback
    }
}

/// Build Java-compliant `farm` action payload (`mode` + resolved coords or `entity_id`).
pub fn build_farm_action_payload(
    farm_query_data: &Value,
    mode: &str,
    target: &str,
) -> Result<Value, &'static str> {
    let views = farm_query_data.get("views").unwrap_or(farm_query_data);
    let farm = views.get("farm");
    match mode {
        "harvest" => {
            let crop = farm
                .and_then(|f| f.get("crops"))
                .and_then(Value::as_array)
                .and_then(|arr| {
                    arr.iter()
                        .find(|c| c.get("ready").and_then(Value::as_bool) == Some(true))
                        .or_else(|| arr.first())
                });
            let Some((x, y, z)) = crop.and_then(extract_xyz_i64) else {
                return Err("no_ready_crops");
            };
            Ok(json!({ "mode": "harvest", "x": x, "y": y, "z": z }))
        }
        "bonemeal" => {
            let crop = farm
                .and_then(|f| f.get("crops"))
                .and_then(Value::as_array)
                .and_then(|arr| {
                    arr.iter()
                        .find(|c| {
                            c.get("bonemeal").and_then(Value::as_bool) == Some(true)
                                || c.get("ready").and_then(Value::as_bool) == Some(false)
                        })
                        .or_else(|| arr.first())
                });
            let Some((x, y, z)) = crop.and_then(extract_xyz_i64) else {
                return Err("no_crops");
            };
            Ok(json!({ "mode": "bonemeal", "x": x, "y": y, "z": z }))
        }
        "plant" => {
            let soil = farm
                .and_then(|f| f.get("soil"))
                .and_then(Value::as_array)
                .and_then(|arr| {
                    arr.iter()
                        .find(|s| s.get("crop").is_none_or(Value::is_null))
                        .or_else(|| arr.first())
                });
            let Some((x, y, z)) = soil.and_then(extract_xyz_i64) else {
                return Err("no_farmland");
            };
            let seed = normalize_mc_id_or_default(target, "minecraft:wheat_seeds");
            Ok(json!({ "mode": "plant", "seed": seed, "x": x, "y": y, "z": z }))
        }
        "till" => {
            let soil = farm
                .and_then(|f| f.get("soil"))
                .and_then(Value::as_array)
                .and_then(|arr| arr.first());
            let Some((x, y, z)) = soil.and_then(extract_xyz_i64) else {
                return Err("no_soil");
            };
            let hoe = normalize_mc_id_or_default(target, "minecraft:wooden_hoe");
            Ok(json!({ "mode": "till", "hoe": hoe, "x": x, "y": y, "z": z }))
        }
        "feed" => {
            let animal = farm
                .and_then(|f| f.get("animals"))
                .and_then(Value::as_array)
                .and_then(|arr| {
                    arr.iter()
                        .find(|a| {
                            a.get("entity_id")
                                .and_then(Value::as_i64)
                                .is_some_and(|id| id > 0)
                                && (a.get("can_feed").and_then(Value::as_bool) == Some(true)
                                    || a.get("breedable").and_then(Value::as_bool) == Some(true))
                        })
                        .or_else(|| {
                            arr.iter().find(|a| {
                                a.get("entity_id")
                                    .and_then(Value::as_i64)
                                    .is_some_and(|id| id > 0)
                            })
                        })
                });
            let Some(entity_id) = animal.and_then(|a| a.get("entity_id").and_then(Value::as_i64))
            else {
                return Err("no_animals");
            };
            let item = normalize_mc_id_or_default(target, "minecraft:wheat");
            Ok(json!({ "mode": "feed", "entity_id": entity_id, "item": item }))
        }
        "stop" => Ok(json!({ "mode": "stop" })),
        _ => Err("invalid_mode"),
    }
}

/// Build Java-compliant `container` action payload (strict `"mode"`, mapping `deposit`/`withdraw` to `mode: "transfer"` + `src`/`dst`).
pub fn build_container_action_payload(
    op: &str,
    item: &str,
    count: u64,
    src: &str,
    dst: &str,
) -> Result<Value, &'static str> {
    match op {
        "open" => Ok(json!({ "mode": "open" })),
        "close" => Ok(json!({ "mode": "close" })),
        "stop" => Ok(json!({ "mode": "stop" })),
        "deposit" | "withdraw" | "transfer" => {
            let Some(mc_item) = normalize_mc_id(item) else {
                return Err("invalid_item");
            };
            let (eff_src, eff_dst) = match op {
                "deposit" => ("inventory", "container"),
                "withdraw" => ("container", "inventory"),
                _ => {
                    let s = match src.trim() {
                        "container" | "inventory" | "hotbar" => src.trim(),
                        _ => "inventory",
                    };
                    let d = match dst.trim() {
                        "container" | "inventory" | "hotbar" => dst.trim(),
                        _ => "container",
                    };
                    (s, d)
                }
            };
            Ok(json!({
                "mode": "transfer",
                "src": eff_src,
                "dst": eff_dst,
                "item": mc_item,
                "count": count.clamp(1, 64),
            }))
        }
        _ => Err("invalid_mode"),
    }
}

/// Build Java-compliant `trade` action payload (`mode` + `"offer"`).
pub fn build_trade_action_payload(op: &str, offer: u64) -> Result<Value, &'static str> {
    match op {
        "open" => Ok(json!({ "mode": "open" })),
        "close" => Ok(json!({ "mode": "close" })),
        "select" => Ok(json!({ "mode": "select", "offer": offer })),
        "trade" => Ok(json!({ "mode": "trade", "offer": offer })),
        _ => Err("invalid_mode"),
    }
}

/// Extract first mountable vehicle `entity_id` from `views.vehicle.nearby[]`.
pub fn extract_vehicle_mount_id(query_data: &Value) -> Option<i64> {
    let views = query_data.get("views").unwrap_or(query_data);
    let nearby = views
        .get("vehicle")
        .and_then(|v| v.get("nearby"))
        .and_then(Value::as_array)?;
    nearby
        .iter()
        .find(|v| {
            v.get("rideable").and_then(Value::as_bool).unwrap_or(true)
                && v.get("entity_id")
                    .and_then(Value::as_i64)
                    .is_some_and(|id| id >= 0)
        })
        .or_else(|| nearby.first())
        .and_then(|v| v.get("entity_id").and_then(Value::as_i64))
}

/// Build Java-compliant `vehicle` control payload (`mode: "control"` + at least one control bool + `duration_ms` in `100..=5000`).
pub fn build_vehicle_control_payload(duration_ms: u64) -> Value {
    json!({
        "mode": "control",
        "forward": true,
        "duration_ms": duration_ms.clamp(100, 5_000),
    })
}

/// Build Java-compliant `elytra` action payload (`mode` + required `pitch`/`duration_ms` for `glide`).
pub fn build_elytra_action_payload(op: &str, duration_ms: u64) -> Result<Value, &'static str> {
    match op {
        "equip" => Ok(json!({ "mode": "equip" })),
        "takeoff" => Ok(json!({ "mode": "takeoff", "boost": false })),
        "glide" => Ok(json!({
            "mode": "glide",
            "pitch": 0.0,
            "duration_ms": duration_ms.clamp(100, 5_000),
        })),
        "boost" => Ok(json!({ "mode": "boost" })),
        "land" => Ok(json!({
            "mode": "land",
            "duration_ms": duration_ms.clamp(100, 15_000),
        })),
        "stop" => Ok(json!({ "mode": "stop" })),
        _ => Err("invalid_mode"),
    }
}

/// Build Java-compliant `pickup` action payload (`radius`, `walk`, optional `filter`).
pub fn build_pickup_payload(target: &str, radius: f64) -> Value {
    let clamped = radius.clamp(1.0, 6.0);
    if let Some(filter) = normalize_mc_id(target) {
        json!({ "radius": clamped, "walk": true, "filter": filter })
    } else {
        json!({ "radius": clamped, "walk": true })
    }
}

/// Build Java-compliant `use_item` payload: omits `"item"` key completely when empty/omitted.
pub fn build_use_item_payload(item: &str) -> Result<(Option<String>, Value), &'static str> {
    let trimmed = item.trim();
    if trimmed.is_empty() {
        return Ok((None, json!({})));
    }
    let Some(mc_id) = normalize_mc_id(trimmed) else {
        return Err("invalid_item");
    };
    Ok((Some(mc_id.clone()), json!({ "item": mc_id })))
}

/// Build Java-compliant `smelt` payload: omits `"fuel"` key completely when empty/omitted.
pub fn build_smelt_payload(item: &str, fuel: &str, count: u64) -> Result<Value, &'static str> {
    let Some(mc_item) = normalize_mc_id(item) else {
        return Err("invalid_item");
    };
    let count = count.clamp(1, 64);
    let trimmed_fuel = fuel.trim();
    if trimmed_fuel.is_empty() {
        Ok(json!({ "item": mc_item, "count": count }))
    } else if let Some(mc_fuel) = normalize_mc_id(trimmed_fuel) {
        Ok(json!({ "item": mc_item, "count": count, "fuel": mc_fuel }))
    } else {
        Err("invalid_item")
    }
}

/// Build Java-compliant PvE `attack` payload strictly adhering to `WsV2Server.COMBAT_FIELDS`.
pub fn build_attack_pve_payload(duration_s: u64, target: &str) -> Value {
    let duration_ms = duration_s.clamp(1, 300).saturating_mul(1_000);
    let mut obj = serde_json::Map::new();
    obj.insert("mode".to_owned(), Value::String("pve".to_owned()));
    obj.insert("duration_ms".to_owned(), Value::from(duration_ms));
    let low = target.trim().to_ascii_lowercase();
    if matches!(low.as_str(), "hostile" | "passive" | "creeper") {
        obj.insert("target_profile".to_owned(), Value::String(low));
    } else if low == "苦力怕" {
        obj.insert(
            "target_profile".to_owned(),
            Value::String("creeper".to_owned()),
        );
    }
    Value::Object(obj)
}

/// Build Java-compliant owner-authorized duel `attack` payload strictly adhering to `COMBAT_FIELDS`.
pub fn build_attack_duel_payload(opponent_name: &str, duration_ms: u64) -> Value {
    json!({
        "mode": "duel",
        "duration_ms": duration_ms.clamp(1_000, 300_000),
        "opponent_name": opponent_name.trim(),
        "owner_authorized": true,
    })
}

/// Detect whether the connected Minecraft world is singleplayer from a `query` response `data` object.
/// Checks `body.mode`, `world.mode`, and (`world.state == "loaded"` with `observation.online_players` / `world.online_players`).
pub fn detect_singleplayer(query_data: &Value) -> Option<bool> {
    let views = query_data.get("views").unwrap_or(query_data);
    for key in ["body", "world"] {
        if let Some(mode) = views
            .get(key)
            .and_then(|v| v.get("mode"))
            .and_then(Value::as_str)
        {
            let low = mode.trim().to_ascii_lowercase();
            if low == "singleplayer" {
                return Some(true);
            }
            if low == "multiplayer" {
                return Some(false);
            }
        }
    }
    if let Some(world) = views.get("world") {
        let state = world.get("state").and_then(Value::as_str).unwrap_or("");
        if state.eq_ignore_ascii_case("loaded") {
            if let Some(players) = views
                .get("observation")
                .and_then(|o| o.get("online_players"))
                .and_then(Value::as_array)
            {
                return Some(players.len() <= 1);
            }
            if let Some(players) = world.get("online_players").and_then(Value::as_array) {
                return Some(players.len() <= 1);
            }
        }
    }
    None
}

/// Format a concise Chinese inventory delta summary (`inv_after - inv_before`), zero raw IDs.
pub fn format_inventory_delta(
    before: &BTreeMap<String, u32>,
    after: &BTreeMap<String, u32>,
) -> String {
    let mut gained = Vec::new();
    let mut consumed = Vec::new();
    let mut all_keys: Vec<&String> = before.keys().chain(after.keys()).collect();
    all_keys.sort();
    all_keys.dedup();
    for key in all_keys {
        let b = before.get(key).copied().unwrap_or(0);
        let a = after.get(key).copied().unwrap_or(0);
        let label = crate::scrub::friendly_mc_name(key);
        if a > b {
            gained.push(format!("{label}×{}", a - b));
        } else if b > a {
            consumed.push(format!("{label}×{}", b - a));
        }
    }
    let mut parts = Vec::new();
    if !gained.is_empty() {
        parts.push(format!("获得 {}", gained.join("、")));
    }
    if !consumed.is_empty() {
        parts.push(format!("消耗 {}", consumed.join("、")));
    }
    if parts.is_empty() {
        "背包无明显增减".to_owned()
    } else {
        parts.join("，")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn body_view_accepts_java_disconnected_null_fields() {
        let raw = json!({
            "connection_state": "disconnected",
            "player_present": false,
            "player_name": null,
            "player_uuid": null,
            "server": null,
            "dimension": null,
            "x": null,
            "y": null,
            "z": null,
            "yaw": null,
            "pitch": null,
            "health": null,
            "food": null,
            "mode": "title"
        });
        let body: BodyView = serde_json::from_value(raw).expect("nullable body should deserialize");
        assert_eq!(body.connection_state, "disconnected");
        assert!(!body.player_present);
        assert_eq!(body.player_name, "");
        assert_eq!(body.max_health, 20.0);
        assert_eq!(body.mode, "title");
    }

    #[test]
    fn inventory_view_deserializes_java_slot_detail_and_null() {
        let with_slot: InventoryView = serde_json::from_value(json!({
            "items": [{ "id": "minecraft:bread", "count": 3 }],
            "free_slots": 35,
            "held": {
                "id": "minecraft:iron_pickaxe",
                "count": 1,
                "max_stack_size": 1,
                "slot": 0,
                "section": "hotbar",
                "empty": false
            }
        }))
        .expect("slot detail held");
        assert_eq!(with_slot.held_item_id(), Some("minecraft:iron_pickaxe"));

        let empty_slot: InventoryView = serde_json::from_value(json!({
            "items": [],
            "free_slots": 36,
            "held": { "id": null, "count": 0, "slot": 0, "section": "hotbar", "empty": true }
        }))
        .expect("empty slot detail");
        assert_eq!(empty_slot.held_item_id(), None);

        let null_held: InventoryView = serde_json::from_value(json!({
            "items": [],
            "free_slots": 36,
            "held": null
        }))
        .expect("null held");
        assert_eq!(null_held.held_item_id(), None);
    }

    #[test]
    fn game_damage_matches_java_event_push_bus_schema() {
        let java_dmg: GameDamageData = serde_json::from_value(json!({
            "source": "zombie",
            "health": 6.0,
            "max_health": 20.0,
            "from_player": false,
            "attacker": null
        }))
        .expect("java damage event");
        assert_eq!(java_dmg.source, "zombie");
        assert!((java_dmg.health - 6.0).abs() < f64::EPSILON);
        assert!(!java_dmg.from_player);
        assert_eq!(java_dmg.attacker, None);
    }

    #[test]
    fn normalize_mc_id_and_extractors_match_java_views() {
        assert_eq!(
            normalize_mc_id("工作台").as_deref(),
            Some("minecraft:crafting_table")
        );
        assert_eq!(
            normalize_mc_id("iron_ore").as_deref(),
            Some("minecraft:iron_ore")
        );
        assert_eq!(
            normalize_mc_id("minecraft:oak_log").as_deref(),
            Some("minecraft:oak_log")
        );
        assert_eq!(normalize_mc_id("河边营地"), None);

        let stand_resp = json!({
            "stand": {
                "stand": { "x": 124, "y": 64, "z": -87 },
                "distance": 1.4,
                "returnable": true,
                "error": null
            }
        });
        assert_eq!(extract_stand_coords(&stand_resp), Some((124, 64, -87)));

        let place_resp = json!({
            "place": {
                "block": "minecraft:crafting_table",
                "direction": "front",
                "candidates": [
                    { "x": 125, "y": 64, "z": -88, "reason": "blocked" },
                    { "x": 126, "y": 64, "z": -88, "reason": null }
                ]
            }
        });
        assert_eq!(extract_place_candidate(&place_resp), Some((126, 64, -88)));
    }
}
