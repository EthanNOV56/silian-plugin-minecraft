//! L0 input guards (strict coordinate rejection) and output scrubbing.
//!
//! Enforces the L0 <-> L1 boundary:
//! - L0 MUST NOT pass coordinates (`(10, 64, -5)`, `10, 64, -5`, `x=10`, `y:64`, or coord JSON keys).
//! - L0 MUST NEVER see coordinates, inventory slot indices, raw `minecraft:` IDs,
//!   internal `E_*` enum codes, internal breadcrumb/stack terminology, or secret tokens.
//! - L0 responses are concise Chinese (1–3 sentences).

use serde_json::Value;

/// Translate common Minecraft item/block/entity/dimension/status identifiers into friendly Chinese.
pub fn friendly_mc_name(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return "物品".to_owned();
    }
    let key = trimmed
        .strip_prefix("minecraft:")
        .unwrap_or(trimmed)
        .to_ascii_lowercase();

    let mapped = match key.as_str() {
        // Logs & wood
        "oak_log" | "log" => Some("橡木原木"),
        "spruce_log" => Some("云杉原木"),
        "birch_log" => Some("白桦原木"),
        "jungle_log" => Some("丛林原木"),
        "acacia_log" => Some("金合欢原木"),
        "dark_oak_log" => Some("深色橡木原木"),
        "oak_planks" | "planks" => Some("橡木木板"),
        "spruce_planks" => Some("云杉木板"),
        "birch_planks" => Some("白桦木板"),
        "stick" => Some("木棍"),
        // Stations
        "crafting_table" => Some("工作台"),
        "furnace" => Some("熔炉"),
        "blast_furnace" => Some("高炉"),
        "smoker" => Some("烟熏炉"),
        "chest" | "trapped_chest" => Some("箱子"),
        "barrel" => Some("木桶"),
        "anvil" => Some("铁砧"),
        "enchanting_table" => Some("附魔台"),
        "brewing_stand" => Some("酿造台"),
        "bed" | "white_bed" | "red_bed" => Some("床"),
        // Tools & weapons
        "wooden_pickaxe" => Some("木镐"),
        "stone_pickaxe" => Some("石镐"),
        "iron_pickaxe" => Some("铁镐"),
        "diamond_pickaxe" => Some("钻石镐"),
        "netherite_pickaxe" => Some("下界合金镐"),
        "wooden_axe" => Some("木斧"),
        "stone_axe" => Some("石斧"),
        "iron_axe" => Some("铁斧"),
        "diamond_axe" => Some("钻石斧"),
        "wooden_shovel" => Some("木锹"),
        "stone_shovel" => Some("石锹"),
        "iron_shovel" => Some("铁锹"),
        "wooden_sword" => Some("木剑"),
        "stone_sword" => Some("石剑"),
        "iron_sword" => Some("铁剑"),
        "diamond_sword" => Some("钻石剑"),
        "shield" => Some("盾牌"),
        "bow" => Some("弓"),
        "arrow" => Some("箭"),
        "torch" => Some("火把"),
        "bucket" => Some("铁桶"),
        "water_bucket" => Some("水桶"),
        "elytra" => Some("鞘翅"),
        "firework_rocket" => Some("烟花火箭"),
        "oak_boat" | "boat" => Some("木船"),
        "minecart" => Some("矿车"),
        // Ores, stones & ingots
        "stone" => Some("石头"),
        "cobblestone" => Some("圆石"),
        "deepslate" => Some("深板岩"),
        "dirt" => Some("泥土"),
        "grass_block" => Some("草方块"),
        "sand" => Some("沙子"),
        "gravel" => Some("沙砾"),
        "coal_ore" | "deepslate_coal_ore" => Some("煤矿石"),
        "coal" => Some("煤炭"),
        "charcoal" => Some("木炭"),
        "iron_ore" | "deepslate_iron_ore" => Some("铁矿"),
        "raw_iron" => Some("粗铁"),
        "iron_ingot" => Some("铁锭"),
        "copper_ore" | "deepslate_copper_ore" => Some("铜矿"),
        "raw_copper" => Some("粗铜"),
        "copper_ingot" => Some("铜锭"),
        "gold_ore" | "deepslate_gold_ore" => Some("金矿"),
        "raw_gold" => Some("粗金"),
        "gold_ingot" => Some("金锭"),
        "diamond_ore" | "deepslate_diamond_ore" => Some("钻石矿"),
        "diamond" => Some("钻石"),
        "redstone_ore" | "deepslate_redstone_ore" => Some("红石矿"),
        "redstone" => Some("红石"),
        "lapis_ore" | "deepslate_lapis_ore" => Some("青金石矿"),
        "emerald" => Some("绿宝石"),
        "obsidian" => Some("黑曜石"),
        // Food & crops
        "apple" => Some("苹果"),
        "bread" => Some("面包"),
        "wheat" => Some("小麦"),
        "wheat_seeds" => Some("小麦种子"),
        "carrot" => Some("胡萝卜"),
        "potato" => Some("马铃薯"),
        "baked_potato" => Some("烤马铃薯"),
        "cooked_beef" => Some("牛排"),
        "beef" => Some("生牛肉"),
        "cooked_porkchop" => Some("熟猪排"),
        "porkchop" => Some("生猪排"),
        "cooked_mutton" => Some("熟羊肉"),
        "cooked_chicken" => Some("熟鸡肉"),
        "bone_meal" => Some("骨粉"),
        // Mobs & entities
        "sheep" => Some("羊"),
        "cow" => Some("牛"),
        "pig" => Some("猪"),
        "chicken" => Some("鸡"),
        "villager" => Some("村民"),
        "wandering_trader" => Some("流浪商人"),
        "zombie" => Some("僵尸"),
        "skeleton" => Some("骷髅"),
        "creeper" => Some("苦力怕"),
        "spider" => Some("蜘蛛"),
        "enderman" => Some("末影人"),
        "horse" => Some("马"),
        // Dimensions
        "overworld" => Some("主世界"),
        "the_nether" | "nether" => Some("下界"),
        "the_end" | "end" => Some("末地"),
        _ => None,
    };

    if let Some(zh) = mapped {
        return zh.to_owned();
    }
    if trimmed.to_ascii_lowercase().starts_with("minecraft:") {
        return "物品".to_owned();
    }
    trimmed.to_owned()
}

/// Map Chinese semantic names back to common Minecraft IDs when sending structured hints to L2.
pub fn semantic_to_l2_hint(raw: &str) -> String {
    let trimmed = raw.trim();
    match trimmed {
        "树" | "原木" | "橡木" | "橡木原木" | "木头" => "minecraft:oak_log".to_owned(),
        "云杉原木" | "云杉" => "minecraft:spruce_log".to_owned(),
        "白桦原木" | "白桦" => "minecraft:birch_log".to_owned(),
        "木板" | "橡木木板" => "minecraft:oak_planks".to_owned(),
        "木棍" => "minecraft:stick".to_owned(),
        "工作台" => "minecraft:crafting_table".to_owned(),
        "熔炉" => "minecraft:furnace".to_owned(),
        "高炉" => "minecraft:blast_furnace".to_owned(),
        "烟熏炉" => "minecraft:smoker".to_owned(),
        "箱子" => "minecraft:chest".to_owned(),
        "木桶" => "minecraft:barrel".to_owned(),
        "铁砧" => "minecraft:anvil".to_owned(),
        "附魔台" => "minecraft:enchanting_table".to_owned(),
        "酿造台" => "minecraft:brewing_stand".to_owned(),
        "床" => "minecraft:white_bed".to_owned(),
        "木镐" => "minecraft:wooden_pickaxe".to_owned(),
        "石镐" => "minecraft:stone_pickaxe".to_owned(),
        "铁镐" => "minecraft:iron_pickaxe".to_owned(),
        "钻石镐" => "minecraft:diamond_pickaxe".to_owned(),
        "木斧" => "minecraft:wooden_axe".to_owned(),
        "石斧" => "minecraft:stone_axe".to_owned(),
        "铁斧" => "minecraft:iron_axe".to_owned(),
        "木锄" | "锄头" => "minecraft:wooden_hoe".to_owned(),
        "石锄" => "minecraft:stone_hoe".to_owned(),
        "铁锄" => "minecraft:iron_hoe".to_owned(),
        "木剑" => "minecraft:wooden_sword".to_owned(),
        "石剑" => "minecraft:stone_sword".to_owned(),
        "铁剑" => "minecraft:iron_sword".to_owned(),
        "钻石剑" => "minecraft:diamond_sword".to_owned(),
        "盾牌" => "minecraft:shield".to_owned(),
        "火把" => "minecraft:torch".to_owned(),
        "圆石" => "minecraft:cobblestone".to_owned(),
        "石头" => "minecraft:stone".to_owned(),
        "泥土" => "minecraft:dirt".to_owned(),
        "煤矿" | "煤矿石" => "minecraft:coal_ore".to_owned(),
        "煤炭" => "minecraft:coal".to_owned(),
        "木炭" => "minecraft:charcoal".to_owned(),
        "铁矿" | "铁矿石" => "minecraft:iron_ore".to_owned(),
        "粗铁" => "minecraft:raw_iron".to_owned(),
        "铁锭" => "minecraft:iron_ingot".to_owned(),
        "铜矿" | "铜矿石" => "minecraft:copper_ore".to_owned(),
        "金矿" | "金矿石" => "minecraft:gold_ore".to_owned(),
        "钻石矿" | "钻石矿石" => "minecraft:diamond_ore".to_owned(),
        "钻石" => "minecraft:diamond".to_owned(),
        "面包" => "minecraft:bread".to_owned(),
        "苹果" => "minecraft:apple".to_owned(),
        "牛排" => "minecraft:cooked_beef".to_owned(),
        "胡萝卜" => "minecraft:carrot".to_owned(),
        "马铃薯" | "土豆" => "minecraft:potato".to_owned(),
        "小麦" => "minecraft:wheat".to_owned(),
        "小麦种子" | "种子" => "minecraft:wheat_seeds".to_owned(),
        "骨粉" => "minecraft:bone_meal".to_owned(),
        "鞘翅" => "minecraft:elytra".to_owned(),
        "木船" | "船" => "minecraft:oak_boat".to_owned(),
        "矿车" => "minecraft:minecart".to_owned(),
        "羊" => "minecraft:sheep".to_owned(),
        "牛" => "minecraft:cow".to_owned(),
        "猪" => "minecraft:pig".to_owned(),
        "鸡" => "minecraft:chicken".to_owned(),
        "僵尸" => "minecraft:zombie".to_owned(),
        "骷髅" => "minecraft:skeleton".to_owned(),
        "苦力怕" => "minecraft:creeper".to_owned(),
        "蜘蛛" => "minecraft:spider".to_owned(),
        _ => trimmed.to_owned(),
    }
}

fn is_ascii_word_char(c: char) -> bool {
    c.is_ascii_alphanumeric() || c == '_'
}

fn parse_signed_number(chars: &[char], start: usize) -> Option<usize> {
    let mut i = start;
    if matches!(chars.get(i), Some('+' | '-')) {
        i += 1;
    }
    let digit_start = i;
    while chars.get(i).is_some_and(char::is_ascii_digit) {
        i += 1;
    }
    if i == digit_start {
        return None;
    }
    if chars.get(i) == Some(&'.') && chars.get(i + 1).is_some_and(char::is_ascii_digit) {
        i += 1;
        while chars.get(i).is_some_and(char::is_ascii_digit) {
            i += 1;
        }
    }
    Some(i)
}

fn skip_spaces(chars: &[char], mut i: usize) -> usize {
    while chars.get(i).is_some_and(|c| *c == ' ' || *c == '\t') {
        i += 1;
    }
    i
}

/// Detect comma-separated coordinate triple like `10, 64, -5` or `(10.5, 64, -5)`.
fn find_comma_coord_triple(chars: &[char], from: usize) -> Option<(usize, usize)> {
    let mut i = from;
    while i < chars.len() {
        let mut start = i;
        let has_open_paren = matches!(chars.get(i), Some('(' | '（' | '['));
        if has_open_paren {
            start = i;
            i = skip_spaces(chars, i + 1);
        }
        if !has_open_paren
            && start > 0
            && chars
                .get(start - 1)
                .is_some_and(|c| c.is_ascii_alphanumeric() || *c == '.')
        {
            i = start + 1;
            continue;
        }
        if let Some(end1) = parse_signed_number(chars, i) {
            let p1 = skip_spaces(chars, end1);
            if matches!(chars.get(p1), Some(',' | '，')) {
                let p2 = skip_spaces(chars, p1 + 1);
                if let Some(end2) = parse_signed_number(chars, p2) {
                    let p3 = skip_spaces(chars, end2);
                    if matches!(chars.get(p3), Some(',' | '，')) {
                        let p4 = skip_spaces(chars, p3 + 1);
                        if let Some(end3) = parse_signed_number(chars, p4) {
                            let mut finish = end3;
                            if has_open_paren {
                                let p5 = skip_spaces(chars, end3);
                                if matches!(chars.get(p5), Some(')' | '）' | ']')) {
                                    finish = p5 + 1;
                                }
                            }
                            return Some((start, finish));
                        }
                    }
                }
            }
        }
        i = start + 1;
    }
    None
}

/// Detect `x=10`, `y:64`, `z = -5` (case-insensitive axis assignment).
fn find_axis_assignment(chars: &[char], from: usize) -> Option<(usize, usize)> {
    let mut i = from;
    while i < chars.len() {
        let Some(&ch) = chars.get(i) else {
            break;
        };
        let is_axis = matches!(ch, 'x' | 'X' | 'y' | 'Y' | 'z' | 'Z');
        if is_axis {
            let prev_ok = i == 0 || !chars.get(i - 1).is_some_and(|p| is_ascii_word_char(*p));
            if prev_ok {
                let p1 = skip_spaces(chars, i + 1);
                if matches!(chars.get(p1), Some('=' | ':' | '：')) {
                    let p2 = skip_spaces(chars, p1 + 1);
                    if let Some(end) = parse_signed_number(chars, p2) {
                        return Some((i, end));
                    }
                }
            }
        }
        i += 1;
    }
    None
}

/// Detect `slot=5`, `slot:3`, `槽位5`, `槽位 3`.
fn find_slot_token(chars: &[char], from: usize) -> Option<(usize, usize)> {
    let mut i = from;
    while i < chars.len() {
        // ASCII `slot`
        if i + 4 <= chars.len() {
            let prev_ok = i == 0 || !chars.get(i - 1).is_some_and(|p| is_ascii_word_char(*p));
            let s0 = chars.get(i).map(|c| c.to_ascii_lowercase());
            let s1 = chars.get(i + 1).map(|c| c.to_ascii_lowercase());
            let s2 = chars.get(i + 2).map(|c| c.to_ascii_lowercase());
            let s3 = chars.get(i + 3).map(|c| c.to_ascii_lowercase());
            if prev_ok && s0 == Some('s') && s1 == Some('l') && s2 == Some('o') && s3 == Some('t') {
                let mut p = skip_spaces(chars, i + 4);
                if matches!(chars.get(p), Some('=' | ':' | '：' | '#')) {
                    p = skip_spaces(chars, p + 1);
                }
                if let Some(end) = parse_signed_number(chars, p) {
                    return Some((i, end));
                }
                // Bare `slot:`
                if matches!(chars.get(i + 4), Some(':' | '=')) {
                    return Some((i, i + 5));
                }
            }
        }
        // Chinese `槽位\d+`
        if chars.get(i) == Some(&'槽') && chars.get(i + 1) == Some(&'位') {
            let mut p = skip_spaces(chars, i + 2);
            if matches!(chars.get(p), Some('=' | ':' | '：' | '#')) {
                p = skip_spaces(chars, p + 1);
            }
            if let Some(end) = parse_signed_number(chars, p) {
                return Some((i, end));
            }
            return Some((i, i + 2));
        }
        i += 1;
    }
    None
}

/// Detect internal `E_[A-Z0-9_]+` error/status enum codes.
fn find_internal_enum_token(chars: &[char], from: usize) -> Option<(usize, usize)> {
    let mut i = from;
    while i + 2 < chars.len() {
        if chars.get(i) == Some(&'E') && chars.get(i + 1) == Some(&'_') {
            let prev_ok = i == 0 || !chars.get(i - 1).is_some_and(|p| is_ascii_word_char(*p));
            if prev_ok && chars.get(i + 2).is_some_and(|c| c.is_ascii_uppercase()) {
                let mut end = i + 2;
                while chars
                    .get(end)
                    .is_some_and(|c| c.is_ascii_uppercase() || c.is_ascii_digit() || *c == '_')
                {
                    end += 1;
                }
                return Some((i, end));
            }
        }
        i += 1;
    }
    None
}

/// Check whether a string contains coordinate triples or axis assignments.
pub fn contains_coordinate_pattern(text: &str) -> bool {
    let chars: Vec<char> = text.chars().collect();
    find_comma_coord_triple(&chars, 0).is_some() || find_axis_assignment(&chars, 0).is_some()
}

/// Recursively inspect JSON arguments and reject any coordinate triples, axis assignments,
/// or forbidden coordinate object keys (`x`, `y`, `z`, `coords`, `coord`, `position`, `pos`).
pub fn reject_coordinate_args(args: &Value) -> Result<(), String> {
    match args {
        Value::String(s) => {
            if contains_coordinate_pattern(s) {
                return Err("请使用语义目标或地标名称，不要传入坐标。".into());
            }
            Ok(())
        }
        Value::Array(items) => {
            for item in items {
                reject_coordinate_args(item)?;
            }
            Ok(())
        }
        Value::Object(map) => {
            for (k, v) in map {
                let low = k.trim().to_ascii_lowercase();
                if matches!(
                    low.as_str(),
                    "x" | "y" | "z" | "coords" | "coord" | "position" | "pos" | "xyz"
                ) {
                    return Err("禁止传入坐标字段，请改用语义目标或地标名称。".into());
                }
                reject_coordinate_args(v)?;
            }
            Ok(())
        }
        _ => Ok(()),
    }
}

fn replace_ranges_with(
    chars: &[char],
    mut finder: impl FnMut(&[char], usize) -> Option<(usize, usize)>,
    replacement: &str,
) -> Vec<char> {
    let mut out = Vec::with_capacity(chars.len());
    let mut cursor = 0;
    while cursor < chars.len() {
        if let Some((start, end)) = finder(chars, cursor) {
            if let Some(prefix) = chars.get(cursor..start) {
                out.extend_from_slice(prefix);
            }
            out.extend(replacement.chars());
            cursor = end.max(cursor + 1);
        } else {
            if let Some(rest) = chars.get(cursor..) {
                out.extend_from_slice(rest);
            }
            break;
        }
    }
    out
}

fn replace_minecraft_ids(text: &str) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::with_capacity(text.len());
    let mut i = 0;
    while i < chars.len() {
        // Match case-insensitive `minecraft:`
        if i + 10 <= chars.len() {
            let candidate: String = chars
                .get(i..i + 10)
                .unwrap_or(&[])
                .iter()
                .map(|c| c.to_ascii_lowercase())
                .collect();
            if candidate == "minecraft:" {
                let mut end = i + 10;
                while chars.get(end).is_some_and(|c| {
                    c.is_ascii_alphanumeric() || *c == '_' || *c == '/' || *c == '-'
                }) {
                    end += 1;
                }
                let raw_id: String = chars.get(i..end).unwrap_or(&[]).iter().collect();
                out.push_str(&friendly_mc_name(&raw_id));
                i = end;
                continue;
            }
        }
        if let Some(&ch) = chars.get(i) {
            out.push(ch);
        }
        i += 1;
    }
    out
}

fn strip_case_insensitive(text: &str, needle: &str) -> String {
    if needle.is_empty() {
        return text.to_owned();
    }
    let lower_needle: Vec<char> = needle.to_lowercase().chars().collect();
    let chars: Vec<char> = text.chars().collect();
    let lower_chars: Vec<char> = chars.iter().flat_map(|c| c.to_lowercase()).collect();
    if lower_chars.len() != chars.len() {
        // Safe fallback when case folding changes char length
        return text.replace(needle, "");
    }
    let nlen = lower_needle.len();
    let mut out = String::with_capacity(text.len());
    let mut i = 0;
    while i < chars.len() {
        if i + nlen <= chars.len() && lower_chars.get(i..i + nlen) == Some(lower_needle.as_slice())
        {
            i += nlen;
            continue;
        }
        if let Some(&ch) = chars.get(i) {
            out.push(ch);
        }
        i += 1;
    }
    out
}

/// Limit output to at most 3 concise sentences and 240 chars.
fn enforce_concise_sentences(text: &str, max_sentences: usize, max_chars: usize) -> String {
    let mut out = String::new();
    let mut sentences = 0usize;
    for (count, ch) in text.chars().enumerate() {
        if count >= max_chars {
            break;
        }
        out.push(ch);
        if matches!(ch, '。' | '！' | '？' | '!' | '?') {
            sentences += 1;
            if sentences >= max_sentences {
                break;
            }
        }
    }
    out.trim().to_owned()
}

/// Strictly scrub L0 text before returning any tool output, command reply, or L4 snippet:
/// - Strips secret tokens
/// - Translates `minecraft:<id>` into friendly Chinese names (or `"物品"`)
/// - Strips coordinate triples, `x/y/z=`/`x/y/z:`, `slot:`/`槽位\d+`, `E_[A-Z0-9_]+`
/// - Strips internal breadcrumb/stack terminology (`面包屑栈`, `breadcrumb`, `stack`, `栈顶`, `压栈`, `出栈`)
/// - Collapses whitespace and enforces 1–3 concise Chinese sentences.
pub fn scrub_l0_text(raw: &str, secret_tokens: &[&str]) -> String {
    let mut s = raw.to_owned();
    for secret in secret_tokens {
        let tok = secret.trim();
        if !tok.is_empty() {
            s = s.replace(tok, "");
        }
    }

    // 1. Replace `minecraft:<id>` with friendly Chinese names.
    s = replace_minecraft_ids(&s);

    // 2. Strip coordinates, axis assignments, slots, and internal E_* enums.
    let mut chars: Vec<char> = s.chars().collect();
    chars = replace_ranges_with(&chars, find_comma_coord_triple, "");
    chars = replace_ranges_with(&chars, find_axis_assignment, "");
    chars = replace_ranges_with(&chars, find_slot_token, "");
    chars = replace_ranges_with(&chars, find_internal_enum_token, "");
    s = chars.into_iter().collect();

    // 3. Strip internal breadcrumb/stack/layer terms.
    for term in [
        "面包屑栈",
        "面包屑",
        "breadcrumb",
        "breadcrumbs",
        "stack",
        "栈顶",
        "压栈",
        "出栈",
        "回退栈",
        "L1层",
        "L2层",
    ] {
        s = strip_case_insensitive(&s, term);
    }

    // 4. Remove control characters and collapse excess whitespace/empty parens.
    let cleaned: String = s
        .chars()
        .map(|c| {
            if c == '\n' || c == '\r' || c == '\t' {
                ' '
            } else {
                c
            }
        })
        .filter(|c| !c.is_control())
        .collect();
    let mut collapsed = cleaned
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .replace("()", "")
        .replace("（）", "")
        .replace(" ,", "，")
        .replace(" 。", "。")
        .trim()
        .to_owned();

    if collapsed.is_empty() {
        collapsed = "已完成操作。".to_owned();
    }

    enforce_concise_sentences(&collapsed, 3, 240)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn rejects_all_coordinate_input_forms() {
        assert!(reject_coordinate_args(&json!({ "target": "(10, 64, -5)" })).is_err());
        assert!(reject_coordinate_args(&json!({ "target": "10, 64, -5" })).is_err());
        assert!(reject_coordinate_args(&json!({ "target": "去 x=10 y=64 z=-5" })).is_err());
        assert!(reject_coordinate_args(&json!({ "target": "x:10" })).is_err());
        assert!(reject_coordinate_args(&json!({ "x": 10, "y": 64, "z": -5 })).is_err());
        assert!(reject_coordinate_args(&json!({ "coords": [1, 2, 3] })).is_err());
        assert!(reject_coordinate_args(&json!({ "position": "here" })).is_err());
        assert!(reject_coordinate_args(&json!({ "target": "铁矿", "count": 4 })).is_ok());
    }

    #[test]
    fn scrubs_coords_slots_mc_ids_enums_stack_terms_and_secrets() {
        let raw = "拿好 minecraft:iron_pickaxe 去 (123.4, 64.0, -88.5) x=123 y=64 z=-88 slot=5 槽位3 E_NO_STAND 面包屑栈 breadcrumb stack SENTINEL_MC_TOKEN_99887766！";
        let scrubbed = scrub_l0_text(raw, &["SENTINEL_MC_TOKEN_99887766"]);
        assert!(scrubbed.contains("铁镐"), "{scrubbed}");
        assert!(!scrubbed.contains("minecraft:"), "{scrubbed}");
        assert!(!scrubbed.contains("123.4"), "{scrubbed}");
        assert!(!scrubbed.contains("x=123"), "{scrubbed}");
        assert!(!scrubbed.contains("slot=5"), "{scrubbed}");
        assert!(!scrubbed.contains("槽位3"), "{scrubbed}");
        assert!(!scrubbed.contains("E_NO_STAND"), "{scrubbed}");
        assert!(!scrubbed.contains("面包屑"), "{scrubbed}");
        assert!(!scrubbed.contains("breadcrumb"), "{scrubbed}");
        assert!(!scrubbed.contains("stack"), "{scrubbed}");
        assert!(
            !scrubbed.contains("SENTINEL_MC_TOKEN_99887766"),
            "{scrubbed}"
        );
    }
}
