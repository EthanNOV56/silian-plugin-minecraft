//! Configuration & strict security validation for `silian-plugin-minecraft`.
//!
//! Enforces private/loopback-only L2 WebSocket URLs, valid env var names for tokens
//! (never persisted), strict Minecraft username grammar, and bounded numeric ranges.

use serde::{Deserialize, Serialize};
use silian_protocol::{validate_env_var_name, validate_kb_namespace};
use std::net::{Ipv4Addr, Ipv6Addr};

pub const PLUGIN_ID: &str = "plugin-minecraft";
pub const PLUGIN_VERSION: &str = env!("CARGO_PKG_VERSION");

pub const DEFAULT_L2_WS_URL: &str = "ws://host.docker.internal:18080/v2/ws";
pub const DEFAULT_L2_TOKEN_ENV: &str = "SILIAN_MC_L2_TOKEN";
pub const DEFAULT_SESSION_MINUTES: u32 = 60;
pub const MIN_SESSION_MINUTES: u32 = 10;
pub const MAX_SESSION_MINUTES: u32 = 240;
pub const DEFAULT_KB_NAMESPACE: &str = "minecraft";
pub const DEFAULT_VISION_SLOT: &str = "media.video";
pub const DEFAULT_RECONNECT_BASE_MS: u64 = 500;
pub const MIN_RECONNECT_BASE_MS: u64 = 50;
pub const MAX_RECONNECT_BASE_MS: u64 = 5_000;
pub const DEFAULT_PING_INTERVAL_MS: u64 = 15_000;
pub const MIN_PING_INTERVAL_MS: u64 = 200;
pub const MAX_PING_INTERVAL_MS: u64 = 60_000;

fn default_l2_ws_url() -> String {
    DEFAULT_L2_WS_URL.to_owned()
}

fn default_l2_token_env() -> String {
    DEFAULT_L2_TOKEN_ENV.to_owned()
}

fn default_session_minutes() -> u32 {
    DEFAULT_SESSION_MINUTES
}

fn default_kb_namespace() -> String {
    DEFAULT_KB_NAMESPACE.to_owned()
}

fn default_vision_slot() -> String {
    DEFAULT_VISION_SLOT.to_owned()
}

fn default_true() -> bool {
    true
}

fn default_reconnect_base_ms() -> u64 {
    DEFAULT_RECONNECT_BASE_MS
}

fn default_ping_interval_ms() -> u64 {
    DEFAULT_PING_INTERVAL_MS
}

/// Plugin settings parsed from `silian.toml` `[plugins.entries.settings]` JSON.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct MinecraftPluginConfig {
    #[serde(default = "default_l2_ws_url")]
    pub l2_ws_url: String,
    #[serde(default = "default_l2_token_env")]
    pub l2_token_env: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub owner_mc_name: Option<String>,
    #[serde(default)]
    pub chat_allowlist: Vec<String>,
    #[serde(default)]
    pub follow_allowlist: Vec<String>,
    #[serde(default = "default_session_minutes")]
    pub session_default_minutes: u32,
    #[serde(default = "default_kb_namespace")]
    pub kb_namespace: String,
    #[serde(default = "default_vision_slot")]
    pub vision_slot: String,
    #[serde(default)]
    pub world_open_enabled: bool,
    #[serde(default = "default_true")]
    pub proactive_milestones_enabled: bool,
    #[serde(default = "default_reconnect_base_ms")]
    pub l2_reconnect_base_ms: u64,
    #[serde(default = "default_ping_interval_ms")]
    pub l2_ping_interval_ms: u64,
    /// Optional data directory override (falls back to `SILIAN_PLUGIN_DATA_DIR`).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub data_dir: Option<String>,
}

impl Default for MinecraftPluginConfig {
    fn default() -> Self {
        Self {
            l2_ws_url: default_l2_ws_url(),
            l2_token_env: default_l2_token_env(),
            owner_mc_name: None,
            chat_allowlist: Vec::new(),
            follow_allowlist: Vec::new(),
            session_default_minutes: default_session_minutes(),
            kb_namespace: default_kb_namespace(),
            vision_slot: default_vision_slot(),
            world_open_enabled: false,
            proactive_milestones_enabled: true,
            l2_reconnect_base_ms: default_reconnect_base_ms(),
            l2_ping_interval_ms: default_ping_interval_ms(),
            data_dir: None,
        }
    }
}

/// Parsed, validated WebSocket target components.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ParsedWsEndpoint {
    pub host: String,
    pub port: u16,
    pub path: String,
    pub host_header: String,
}

/// Validate a Minecraft player name (`^[A-Za-z0-9_]{3,16}$`).
pub fn validate_mc_username(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    let bytes = trimmed.as_bytes();
    if !(3..=16).contains(&bytes.len()) {
        return Err(format!("invalid minecraft player name length: {raw:?}"));
    }
    if !bytes
        .iter()
        .all(|b| b.is_ascii_alphanumeric() || *b == b'_')
    {
        return Err(format!(
            "minecraft player name must match ^[A-Za-z0-9_]{{3,16}}$: {raw:?}"
        ));
    }
    Ok(trimmed.to_owned())
}

fn is_rfc1918_ipv4(ip: Ipv4Addr) -> bool {
    let octets = ip.octets();
    let o0 = octets.first().copied().unwrap_or(0);
    let o1 = octets.get(1).copied().unwrap_or(0);
    o0 == 10 || (o0 == 172 && (16..=31).contains(&o1)) || (o0 == 192 && o1 == 168)
}

fn is_allowed_l2_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    if lower == "localhost" || lower == "host.docker.internal" {
        return true;
    }
    if let Ok(v4) = lower.parse::<Ipv4Addr>() {
        if v4.is_unspecified() {
            return false;
        }
        return v4.is_loopback() || is_rfc1918_ipv4(v4);
    }
    if let Ok(v6) = lower.parse::<Ipv6Addr>() {
        return v6.is_loopback();
    }
    false
}

/// Strictly validate and parse an L2 v2 WebSocket URL:
/// - Scheme MUST be `ws://` (rejects `http://`, `https://`, `wss://`, etc.)
/// - No embedded userinfo (`user:pass@`), no whitespace/control chars, no sensitive query params
/// - Host MUST be loopback (`127.0.0.1`, `::1`, `localhost`), `host.docker.internal`, or RFC1918 IPv4.
/// - Explicitly rejects `0.0.0.0` and public IP/hostnames.
pub fn parse_and_validate_l2_ws_url(raw: &str) -> Result<ParsedWsEndpoint, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed != raw
        || trimmed.chars().any(|c| c.is_whitespace() || c.is_control())
    {
        return Err(format!("invalid l2_ws_url: {raw:?}"));
    }
    let rest = trimmed
        .strip_prefix("ws://")
        .ok_or_else(|| format!("l2_ws_url must use ws:// scheme, got {raw:?}"))?;

    let (authority, path) = match rest.find('/') {
        Some(idx) => {
            let (auth, p) = rest
                .split_at_checked(idx)
                .ok_or_else(|| format!("invalid l2_ws_url path split: {raw:?}"))?;
            (auth, p.to_owned())
        }
        None => (rest, "/v2/ws".to_owned()),
    };

    if authority.is_empty() {
        return Err("l2_ws_url missing authority".into());
    }
    if authority.contains('@') {
        return Err("l2_ws_url must not contain credentials/userinfo".into());
    }
    let lower_path = path.to_ascii_lowercase();
    if lower_path.contains("token=")
        || lower_path.contains("key=")
        || lower_path.contains("secret=")
        || lower_path.contains("auth=")
    {
        return Err("l2_ws_url must not pass credentials in query parameters".into());
    }

    let (host, port, host_header) = if let Some(after_bracket) = authority.strip_prefix('[') {
        let end_idx = after_bracket
            .find(']')
            .ok_or_else(|| format!("unclosed IPv6 host bracket in {raw:?}"))?;
        let (v6_host, after_close) = after_bracket
            .split_at_checked(end_idx)
            .ok_or_else(|| format!("invalid IPv6 host in {raw:?}"))?;
        let remainder = after_close.strip_prefix(']').unwrap_or("");
        let port = if remainder.is_empty() {
            80u16
        } else {
            let port_str = remainder
                .strip_prefix(':')
                .ok_or_else(|| format!("invalid port separator in {raw:?}"))?;
            port_str
                .parse::<u16>()
                .map_err(|_| format!("invalid port in {raw:?}"))?
        };
        if port == 0 {
            return Err("l2_ws_url port must be non-zero".into());
        }
        (v6_host.to_owned(), port, format!("[{v6_host}]:{port}"))
    } else if let Some((h, port_str)) = authority.rsplit_once(':') {
        let port = port_str
            .parse::<u16>()
            .map_err(|_| format!("invalid port in {raw:?}"))?;
        if port == 0 {
            return Err("l2_ws_url port must be non-zero".into());
        }
        (h.to_owned(), port, format!("{h}:{port}"))
    } else {
        (authority.to_owned(), 80u16, authority.to_owned())
    };

    if !is_allowed_l2_host(&host) {
        return Err(format!(
            "l2_ws_url host {host:?} rejected: only loopback, host.docker.internal, or RFC1918 private IPv4 are permitted"
        ));
    }

    Ok(ParsedWsEndpoint {
        host,
        port,
        path,
        host_header,
    })
}

impl MinecraftPluginConfig {
    /// Validate every field and normalize whitespace on names.
    pub fn validate(&mut self) -> Result<ParsedWsEndpoint, String> {
        let parsed_ws = parse_and_validate_l2_ws_url(&self.l2_ws_url)?;
        validate_env_var_name(&self.l2_token_env)?;

        if let Some(ref owner) = self.owner_mc_name {
            let trimmed = owner.trim();
            if trimmed.is_empty() {
                self.owner_mc_name = None;
            } else {
                self.owner_mc_name = Some(validate_mc_username(trimmed)?);
            }
        }

        let mut clean_chat = Vec::with_capacity(self.chat_allowlist.len());
        for entry in &self.chat_allowlist {
            clean_chat.push(validate_mc_username(entry)?);
        }
        self.chat_allowlist = clean_chat;

        let mut clean_follow = Vec::with_capacity(self.follow_allowlist.len());
        for entry in &self.follow_allowlist {
            clean_follow.push(validate_mc_username(entry)?);
        }
        self.follow_allowlist = clean_follow;

        if !(MIN_SESSION_MINUTES..=MAX_SESSION_MINUTES).contains(&self.session_default_minutes) {
            return Err(format!(
                "session_default_minutes must be in {MIN_SESSION_MINUTES}..={MAX_SESSION_MINUTES}"
            ));
        }

        self.kb_namespace = validate_kb_namespace(&self.kb_namespace)?;

        let slot = self.vision_slot.trim();
        if slot.is_empty()
            || slot.len() > 64
            || slot.chars().any(|c| c.is_whitespace() || c.is_control())
        {
            return Err("vision_slot must be a non-empty slot identifier".into());
        }
        self.vision_slot = slot.to_owned();

        if !(MIN_RECONNECT_BASE_MS..=MAX_RECONNECT_BASE_MS).contains(&self.l2_reconnect_base_ms) {
            return Err(format!(
                "l2_reconnect_base_ms must be in {MIN_RECONNECT_BASE_MS}..={MAX_RECONNECT_BASE_MS}"
            ));
        }
        if !(MIN_PING_INTERVAL_MS..=MAX_PING_INTERVAL_MS).contains(&self.l2_ping_interval_ms) {
            return Err(format!(
                "l2_ping_interval_ms must be in {MIN_PING_INTERVAL_MS}..={MAX_PING_INTERVAL_MS}"
            ));
        }

        Ok(parsed_ws)
    }

    /// Read the L2 Bearer token from the configured environment variable at connect time.
    /// Returns empty string if unset (caller decides whether to fail or retry).
    pub fn read_l2_token(&self) -> String {
        std::env::var(&self.l2_token_env)
            .ok()
            .map(|s| s.trim().to_owned())
            .unwrap_or_default()
    }

    pub fn is_owner_mc_name(&self, name: &str) -> bool {
        self.owner_mc_name
            .as_deref()
            .is_some_and(|owner| owner.eq_ignore_ascii_case(name.trim()))
    }

    pub fn is_chat_allowed(&self, name: &str) -> bool {
        self.is_owner_mc_name(name)
            || self
                .chat_allowlist
                .iter()
                .any(|p| p.eq_ignore_ascii_case(name.trim()))
    }

    pub fn is_follow_allowed(&self, name: &str) -> bool {
        self.is_owner_mc_name(name)
            || self
                .follow_allowlist
                .iter()
                .any(|p| p.eq_ignore_ascii_case(name.trim()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_allowed_and_rejected_ws_urls() {
        assert!(parse_and_validate_l2_ws_url("ws://127.0.0.1:18080/v2/ws").is_ok());
        assert!(parse_and_validate_l2_ws_url("ws://localhost:18080/v2/ws").is_ok());
        assert!(parse_and_validate_l2_ws_url("ws://[::1]:18080/v2/ws").is_ok());
        assert!(parse_and_validate_l2_ws_url("ws://host.docker.internal:18080/v2/ws").is_ok());
        assert!(parse_and_validate_l2_ws_url("ws://10.0.0.5:18080/v2/ws").is_ok());
        assert!(parse_and_validate_l2_ws_url("ws://172.17.0.1:18080/v2/ws").is_ok());
        assert!(parse_and_validate_l2_ws_url("ws://192.168.1.50:18080/v2/ws").is_ok());

        // Rejected: non-ws schemes, public hosts, 0.0.0.0, credentials, sensitive query
        assert!(parse_and_validate_l2_ws_url("http://127.0.0.1:18080/v2/ws").is_err());
        assert!(parse_and_validate_l2_ws_url("wss://127.0.0.1:18080/v2/ws").is_err());
        assert!(parse_and_validate_l2_ws_url("ws://0.0.0.0:18080/v2/ws").is_err());
        assert!(parse_and_validate_l2_ws_url("ws://example.com:18080/v2/ws").is_err());
        assert!(parse_and_validate_l2_ws_url("ws://8.8.8.8:18080/v2/ws").is_err());
        assert!(parse_and_validate_l2_ws_url("ws://172.32.0.1:18080/v2/ws").is_err());
        assert!(parse_and_validate_l2_ws_url("ws://user:pass@127.0.0.1:18080/v2/ws").is_err());
        assert!(parse_and_validate_l2_ws_url("ws://127.0.0.1:18080/v2/ws?token=abc").is_err());
    }

    #[test]
    fn validates_mc_usernames_and_config_defaults() {
        assert!(validate_mc_username("DemoOwner").is_ok());
        assert!(validate_mc_username("p_1").is_ok());
        assert!(validate_mc_username("ab").is_err());
        assert!(validate_mc_username("this_name_is_too_long").is_err());
        assert!(validate_mc_username("bad name").is_err());

        let mut cfg = MinecraftPluginConfig::default();
        assert!(cfg.validate().is_ok());
    }
}
