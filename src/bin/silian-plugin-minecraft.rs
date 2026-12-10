//! Standalone hot-reloadable Rust MCP Sidecar binary for `silian-plugin-minecraft`.
//!
//! Run under Silian's `PluginManager` via `managed_uds` / `managed_stdio` / `external_uds`.

use silian_plugin_api::mcp_server::serve_native_plugin_mcp;
use silian_plugin_minecraft::MinecraftPlugin;
use std::sync::Arc;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    serve_native_plugin_mcp(Arc::new(MinecraftPlugin::new()))?;
    Ok(())
}
