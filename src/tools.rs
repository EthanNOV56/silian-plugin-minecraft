//! Exact 23 orthogonal L0 tool specifications (22 in singleplayer, hiding `mc_follow`)
//! plus virtual-clock / timezone formatting helpers.

use serde_json::json;
use silian_protocol::{SideEffectClass, ToolSpec};
use std::time::{SystemTime, UNIX_EPOCH};

/// Return the exact orthogonal `mc_*` tool specifications.
/// When `mc_enabled == false`, returns an empty `Vec` (zero L0 Token overhead).
/// When `mc_enabled == true`, returns 23 tools (or 22 when `is_singleplayer == true`, hiding `mc_follow`).
pub fn build_mc_tool_specs(mc_enabled: bool, is_singleplayer: bool) -> Vec<ToolSpec> {
    if !mc_enabled {
        return Vec::new();
    }

    let mut tools = vec![
        ToolSpec {
            name: "mc_status".into(),
            description: "查询当前 Minecraft 身体、背包、周围环境、地标、进行中任务或会话状态（零坐标、语义化中文）。".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "view": {
                        "type": "string",
                        "enum": ["body", "inventory", "around", "landmarks", "tasks", "session"],
                        "default": "body"
                    }
                }
            }),
            side_effect: SideEffectClass::ReadOnlyLocal,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_see".into(),
            description: "截取当前 Minecraft 游戏画面并通过宿主视觉模型描述所见场景（可选分享截图）。".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "prompt": { "type": "string", "description": "可选视觉关注点，例如附近有没有树或矿洞" },
                    "share_screenshot": { "type": "boolean", "default": false }
                }
            }),
            side_effect: SideEffectClass::ReadOnlyLocal,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_session".into(),
            description: "开始、结束或查看有界 Minecraft 游戏会话（自动同步外部活动锁）；开启权限时可打开世界。".into(),
            parameters: json!({
                "type": "object",
                "required": ["action"],
                "properties": {
                    "action": { "type": "string", "enum": ["start", "end", "status", "open_world"] },
                    "minutes": { "type": "integer", "minimum": 10, "maximum": 240 },
                    "world_name": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_stop_action".into(),
            description: "最高优先级急停：立即取消一切技能、探索与游戏内身体动作。".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "reason": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_goto".into(),
            description: "走向语义目标、工作台/熔炉等站点、掉落物或已记录的地标名称（禁止传坐标）。".into(),
            parameters: json!({
                "type": "object",
                "required": ["target"],
                "properties": {
                    "target": { "type": "string", "description": "语义目标或地标名，如「附近的树」「铁矿」「工作台」「营地」" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_return".into(),
            description: "沿自动记录的安全路线返回出发点或地面，中途遇阻会停在原地保留剩余路线。".into(),
            parameters: json!({ "type": "object", "properties": {} }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_look".into(),
            description: "相对当前视角转头或抬头看周围（内部自动分段平滑转动）。".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "yaw_delta": { "type": "number", "description": "水平相对转角（度）" },
                    "pitch_delta": { "type": "number", "description": "俯仰相对转角（度）" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_break".into(),
            description: "破坏近处够得着的语义方块（如橡木原木、石头；树/原木支持 max_blocks=1..=16，默认 8）。".into(),
            parameters: json!({
                "type": "object",
                "required": ["target"],
                "properties": {
                    "target": { "type": "string" },
                    "max_blocks": { "type": "integer", "minimum": 1, "maximum": 16 }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_place".into(),
            description: "拿出指定方块并在合适位置放置（可抢占后台漫游/技能任务）。".into(),
            parameters: json!({
                "type": "object",
                "required": ["block"],
                "properties": {
                    "block": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_pickup".into(),
            description: "拾取附近掉落物。".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "target": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_use_item".into(),
            description: "使用手中物品或吃指定食物（填写物品名时会自动先拿到手上）。".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "item": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_craft".into(),
            description: "用背包现有材料合成物品（自动检查库存与附近工作台）。".into(),
            parameters: json!({
                "type": "object",
                "required": ["item"],
                "properties": {
                    "item": { "type": "string" },
                    "count": { "type": "integer", "minimum": 1, "maximum": 64, "default": 1 }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_smelt".into(),
            description: "使用附近熔炉与燃料熔炼物品（自动检查熔炉与燃料）。".into(),
            parameters: json!({
                "type": "object",
                "required": ["item"],
                "properties": {
                    "item": { "type": "string" },
                    "fuel": { "type": "string" },
                    "count": { "type": "integer", "minimum": 1, "maximum": 64, "default": 1 }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_mine".into(),
            description: "安全开采附近矿石或执行巷道开采规划。".into(),
            parameters: json!({
                "type": "object",
                "required": ["target"],
                "properties": {
                    "target": { "type": "string" },
                    "count": { "type": "integer", "minimum": 1, "maximum": 32, "default": 4 },
                    "mode": { "type": "string", "enum": ["ore", "tunnel"], "default": "ore" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_farm".into(),
            description: "执行农务操作：收割、播种、施肥、耕地、喂养或查看农田状态。".into(),
            parameters: json!({
                "type": "object",
                "required": ["op"],
                "properties": {
                    "op": { "type": "string", "enum": ["harvest", "plant", "bonemeal", "till", "feed", "status"] },
                    "target": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_container".into(),
            description: "与附近箱子/木桶容器交互：打开、查看、关闭、存入、取出或转移物品。".into(),
            parameters: json!({
                "type": "object",
                "required": ["op"],
                "properties": {
                    "op": { "type": "string", "enum": ["open", "status", "close", "deposit", "withdraw", "transfer"] },
                    "item": { "type": "string" },
                    "count": { "type": "integer", "minimum": 1, "maximum": 64 }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_trade".into(),
            description: "与附近村民或流浪商人交易：打开、查看、选择、成交或关闭交易界面。".into(),
            parameters: json!({
                "type": "object",
                "required": ["op"],
                "properties": {
                    "op": { "type": "string", "enum": ["open", "status", "select", "trade", "close"] },
                    "offer_index": { "type": "integer", "minimum": 0, "maximum": 32 }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_mobility".into(),
            description: "载具与鞘翅统一控制原语（kind=vehicle 或 kind=elytra）。".into(),
            parameters: json!({
                "type": "object",
                "required": ["kind", "op"],
                "properties": {
                    "kind": { "type": "string", "enum": ["vehicle", "elytra"] },
                    "op": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_explore".into(),
            description: "轻量地表漫游并自动记录沿途安全回程路线与可选地标名称。".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "direction": { "type": "string", "description": "探索方向，如 东/南/西/北" },
                    "steps": { "type": "integer", "minimum": 1, "maximum": 5, "default": 3 },
                    "landmark_name": { "type": "string", "description": "可选：到达后记录的地标名称" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
        ToolSpec {
            name: "mc_fight".into(),
            description: "进行有界的附近敌对生物战斗（duration_s=5..=120）。".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "duration_s": { "type": "integer", "minimum": 5, "maximum": 120, "default": 20 },
                    "target": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        },
    ];

    if !is_singleplayer {
        tools.push(ToolSpec {
            name: "mc_follow".into(),
            description: "跟随主人或跟随白名单内的同伴玩家（单人世界自动隐藏）。".into(),
            parameters: json!({
                "type": "object",
                "required": ["player"],
                "properties": {
                    "player": { "type": "string" }
                }
            }),
            side_effect: SideEffectClass::ExternalWrite,
            allow_private_input: false,
            mcp_server: None,
            requires_feature: None,
        });
    }

    tools.push(ToolSpec {
        name: "mc_say".into(),
        description: "在 Minecraft 游戏内聊天栏发言（1–128 字符，不能以 / 开头，带 2 秒限频）。"
            .into(),
        parameters: json!({
            "type": "object",
            "required": ["message"],
            "properties": {
                "message": { "type": "string", "minLength": 1, "maxLength": 128 }
            }
        }),
        side_effect: SideEffectClass::ExternalWrite,
        allow_private_input: false,
        mcp_server: None,
        requires_feature: None,
    });

    tools.push(ToolSpec {
        name: "mc_skill".into(),
        description: "结构化声明式技能管理与执行引擎：支持保存、列表、查看详情、运行复盘、历史、版本回滚与删除。".into(),
        parameters: json!({
            "type": "object",
            "required": ["action"],
            "properties": {
                "action": {
                    "type": "string",
                    "enum": ["save", "list", "inspect", "run", "history", "rollback", "delete"]
                },
                "name": { "type": "string" },
                "spec": { "type": "object", "description": "结构化 SkillSpec 对象（save 时使用）" },
                "spec_json": { "type": "string", "description": "SkillSpec JSON 字符串（save 时可选替代 spec）" },
                "version": { "type": "integer", "minimum": 1, "description": "回滚目标版本号（rollback 时使用）" }
            }
        }),
        side_effect: SideEffectClass::ExternalWrite,
        allow_private_input: false,
        mcp_server: None,
        requires_feature: None,
    });

    tools
}

/// Resolve effective timestamp: prefer injected virtual clock `now_ms > 0`, else wall clock.
pub fn effective_now_ms(now_ms: i64) -> i64 {
    if now_ms > 0 {
        return now_ms;
    }
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Format an epoch millisecond timestamp as local `HH:MM` honoring `tz_offset_ms`.
pub fn format_hhmm(epoch_ms: i64, tz_offset_ms: i64) -> String {
    let local_s = epoch_ms.saturating_add(tz_offset_ms).div_euclid(1_000);
    let secs_of_day = local_s.rem_euclid(86_400);
    let hour = secs_of_day / 3_600;
    let minute = (secs_of_day % 3_600) / 60;
    format!("{hour:02}:{minute:02}")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tool_counts_match_exact_contract() {
        assert_eq!(build_mc_tool_specs(false, false).len(), 0);
        let mp = build_mc_tool_specs(true, false);
        assert_eq!(mp.len(), 23);
        assert!(mp.iter().any(|t| t.name == "mc_follow"));

        let sp = build_mc_tool_specs(true, true);
        assert_eq!(sp.len(), 22);
        assert!(!sp.iter().any(|t| t.name == "mc_follow"));
    }

    #[test]
    fn hhmm_respects_timezone_offset() {
        // 2026-11-25T15:40:00Z
        let ts = 1_795_621_200_000i64;
        assert_eq!(format_hhmm(ts, 0), "15:40");
        assert_eq!(format_hhmm(ts, 32_400_000), "00:40");
        assert_eq!(format_hhmm(ts, 28_800_000), "23:40");
    }
}
