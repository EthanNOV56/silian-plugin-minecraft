# Silian Plugin: Minecraft (Embodied Agent)

> **English** | [简体中文](README_CN.md)

[![License: AGPL v3](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)
[![Rust](https://img.shields.io/badge/Rust-2024%20Edition-orange.svg)](Cargo.toml)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1%20NeoForge%20(Java%2021)-green.svg)](neoforge-client/README.md)

The official **Embodied Minecraft Agent Plugin** for [**Silian**](https://github.com/EthanNOV56/silian) — giving your Silian companion a real, observable, safely bounded body inside Minecraft 1.21.1 without polluting LLM prompts with raw coordinates, slot numbers, or engine internals.

This repository packages both layers of Silian's Minecraft embodiment stack:

- **Layer 1 — Rust Extended MCP Sidecar (`silian-plugin-minecraft`)**: Standalone hot-reloadable binary implementing `silian_plugin_api::NativePlugin` over Silian's Extended MCP transport (`managed_uds`, `managed_stdio`, or `external_uds`). Owns the 23 semantic L0 tools, strict coordinate/ID scrubbing, exclusive body Lease & preemption, External Activity Lock synchronization, declarative Skill Engine, surface exploration breadcrumbs & landmark memory (`mc_state.db`), dual-entry chat & survival reflex, and a zero-extra-dependency pure-Rust RFC 6455 WebSocket client.
- **Layer 2 — Java 21 NeoForge Client Mod (`neoforge-client/`, `dev.silian.*`)**: Client-only Minecraft 1.21.1 NeoForge mod controlling the real `LocalPlayer` (navigation, perception snapshots, crafting, smelting, mining, farming, containers, trading, vehicles/elytra, PVE/duel combat, screenshots, and singleplayer world management) and exposing an authenticated **L2 v2 bidirectional WebSocket protocol** built directly on Minecraft's bundled **Netty 4**.

---

## Architecture

```mermaid
flowchart LR
    Core["Silian Core Runtime<br/>(LLM L0 + Life Engine + Host Caps)"]
    L1["Layer 1: Rust Sidecar<br/>silian-plugin-minecraft<br/>(23 Tools, Body Lease, Skills, mc_state.db)"]
    L2["Layer 2: Java 21 NeoForge Mod<br/>dev.silian.* (Bundled Netty 4)<br/>(LocalPlayer, Nav, Combat, Perception)"]
    MC["Minecraft 1.21.1 Client<br/>(Singleplayer / LAN / Server)"]

    Core <-->|"Extended MCP<br/>managed_uds / managed_stdio / external_uds"| L1
    L1 <-->|"L2 v2 WebSocket (ws://)<br/>Bearer Auth · Loopback / RFC1918"| L2
    L2 <-->|"Client Tick & LocalPlayer API"| MC
```

---

## Key Highlights

- **23 Orthogonal Embodied Tools (22 in Singleplayer)**: Covers perception (`mc_status`, `mc_see`), session lifecycle (`mc_session`, `mc_stop_action`), navigation & roaming (`mc_goto`, `mc_return`, `mc_look`, `mc_explore`, `mc_follow`), world interaction (`mc_break`, `mc_place`, `mc_pickup`, `mc_use_item`, `mc_craft`, `mc_smelt`, `mc_mine`, `mc_farm`, `mc_container`, `mc_trade`, `mc_mobility`, `mc_fight`), in-game chat (`mc_say`), and declarative skills (`mc_skill`). Tools stay **completely unmounted** (zero prompt token overhead) until enabled via `/mc on` or `/mc play`, and `mc_follow` automatically hides in singleplayer worlds.
- **Strict Semantic Boundary (L0 <-> L1)**: Rejects raw coordinate arguments from L0 before touching L2, scrubs coordinates, inventory slot numbers, raw `minecraft:*` IDs, internal error codes, and Bearer tokens from all L0 outputs, and keeps spatial memory (breadcrumbs & named landmarks) strictly inside L1 memory and SQLite `mc_state.db`.
- **External Activity Lock Integration**: Starting a bounded play session (`/mc play [minutes]` or `mc_session`) acquires Silian's `mc-session` external activity lock (`soft_busy`), preventing conflicting scheduled life activities while playing, and writes concise episode summaries & evolution evidence on session end.
- **Exclusive Body Lease & Preemption**: Deterministic 4-level priority ladder (`BackgroundTask < UserAction < SurvivalReflex < EmergencyStop`) ensures user instructions preempt background roaming/skills, survival reflexes protect the player under attack, and L2 disconnects immediately self-heal and release the active lease.
- **Declarative Skill Engine (`mc_skill`)**: Pure-data, versioned multi-step workflows (`save`, `list`, `inspect`, `run`, `history`, `rollback`, `delete`) with zero arbitrary code execution, strict tool allowlisting, DFS cycle detection, call-depth/step/duration caps, and before/after inventory delta tracking.
- **Security-First Networking & Permissions**:
  - Both Rust L1 (`parse_and_validate_l2_ws_url`) and Java L2 (`ClientConfig.validateBindHost`) strictly allow only **loopback** (`127.0.0.1`, `::1`, `localhost`), `host.docker.internal`, or **RFC1918 private** interfaces — wildcard (`0.0.0.0`, `::`), link-local, multicast, and public IPs are rejected.
  - HTTP Upgrade requires exact `GET /v2/ws` + `Authorization: Bearer <token>` verified in **constant time** (`MessageDigest.isEqual`); single-session takeover cleanly closes superseded connections (`1000 "superseded"`).
  - Config files, SQLite state, and JSONL trace logs use `0600` / `0700` permissions on Unix with strict secret redaction (zero plaintext tokens in logs or SQLite).
- **Zero-Bloat Engineering**:
  - **Rust**: Pure-Rust RFC 6455 WebSocket client (`tokio::net::TcpStream` + `base64` + inline RFC 3174 SHA-1) and Silian's production lint profile (`unsafe_code = "deny"`, `unwrap_used = "deny"`, `expect_used = "deny"`, `panic = "deny"`, `indexing_slicing = "deny"`, `string_slice = "deny"`, `await_holding_lock = "deny"`).
  - **Java**: Zero third-party runtime dependencies — reuses Minecraft/NeoForge's bundled **Netty 4**, Gson, and SLF4J, never modifies server/mod protocol negotiation.

---

## Commands & Tool Surface

### Owner Private Commands (`/mc`)

| Command | Behavior |
| --- | --- |
| `/mc on` | Enables Minecraft mode and dynamically mounts the semantic tool set. |
| `/mc off` | Cancels managed actions (preserving client local autonomy) and unmounts all tools. |
| `/mc play [minutes]` | Starts a bounded play session (10–240 min), acquires Silian's `mc-session` external activity lock, and mounts tools. |
| `/mc end` | Ends the active session, records an episode summary & evolution evidence, releases the activity lock, and unmounts tools. |
| `/mc stop` | Highest-priority emergency stop: halts all L1/L2 actions immediately and releases the activity lock. |
| `/mc status` | Reports L2 connection state, active body task, vitals, learned skill count, and last episode summary. |

### Embodied Semantic Tools (`23` total, `22` in singleplayer)

| Category | Tools |
| --- | --- |
| **Perception & Session** | `mc_status`, `mc_see`, `mc_session`, `mc_stop_action` |
| **Navigation & Movement** | `mc_goto`, `mc_return`, `mc_look`, `mc_explore`, `mc_mobility`, `mc_follow` *(multiplayer only)* |
| **Gathering & Crafting** | `mc_break`, `mc_place`, `mc_pickup`, `mc_use_item`, `mc_craft`, `mc_smelt`, `mc_mine`, `mc_farm` |
| **World & Social** | `mc_container`, `mc_trade`, `mc_fight`, `mc_say` |
| **Declarative Skills** | `mc_skill` (`save`, `list`, `inspect`, `run`, `history`, `rollback`, `delete`) |

---

## Build & Installation

### Prerequisites

- **Rust**: 1.85+ (Rust 2024 edition) for the L1 sidecar (`silian-plugin-minecraft`)
- **Java 21**: Required to build and test the NeoForge L2 mod (`neoforge-client`)
- **Minecraft 1.21.1 + NeoForge 21.1.265+** (client-side only)
- **[Silian Core](https://github.com/EthanNOV56/silian)**: Host runtime configured with `[plugins]` enabled

### 1. Build the Rust L1 Sidecar

#### Option A: Standalone build (fetches `silian-plugin-api` & `silian-protocol` from GitHub)

```bash
cargo build --release
# Output binary: target/release/silian-plugin-minecraft
```

#### Option B: Local co-development against a sibling `../silian` checkout

Copy `.cargo/config.toml.example` to `.cargo/config.toml` (git-ignored):

```bash
cp .cargo/config.toml.example .cargo/config.toml
```

`.cargo/config.toml` uses Cargo's `[patch]` table to resolve `silian-plugin-api` and `silian-protocol` locally without hitting GitHub:

```toml
[patch."https://github.com/EthanNOV56/silian.git"]
silian-plugin-api = { path = "../silian/crates/plugin-api" }
silian-protocol = { path = "../silian/crates/protocol" }
```

Then run quality checks and build:

```bash
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test --all-targets
cargo build --release
```

### 2. Build & Install the Java 21 NeoForge L2 Mod

```bash
cd neoforge-client
./gradlew test
./gradlew build
```

Copy the built mod JAR from `neoforge-client/build/libs/silian_client-0.24.0.jar` into your Minecraft client's `mods/` directory and launch Minecraft 1.21.1 with NeoForge.

> See [neoforge-client/README.md](neoforge-client/README.md) for full L2 v2 WebSocket wire protocol details and offline Gradle cache instructions.

---

## Configuration

### 1. NeoForge Client Mod (`<gameDir>/silian-client/config.json`)

On first startup, the mod automatically generates `<gameDir>/silian-client/config.json` (`0600` permissions) with a cryptographically random 256-bit Bearer token (see [neoforge-client/config.example.json](neoforge-client/config.example.json)):

```json
{
  "enabled": true,
  "bind_host": "127.0.0.1",
  "port": 18080,
  "token": null
}
```

- If Silian runs inside Docker on the same host, set `"bind_host"` to your Docker bridge IP (e.g. `"172.17.0.1"`) and point L1's `l2_ws_url` to `"ws://host.docker.internal:18080/v2/ws"`.
- Optional singleplayer world allowlist: create `<gameDir>/silian-client/world.json` from [neoforge-client/world.example.json](neoforge-client/world.example.json).
- Optional multiplayer `connect` target override: by default `LocalPlayerController` restricts remote `connect` actions to `127.0.0.1:25565`. Override with JVM args `-Dsilian.mc.allowedHost=<lan-ip> -Dsilian.mc.allowedPort=<port>` when needed.

### 2. Silian Core (`silian.toml`)

Export the generated Bearer token in Silian's environment (never put plaintext tokens in `silian.toml`):

```bash
export SILIAN_MC_L2_TOKEN="<token-from-silian-client-config.json>"
```

Register the sidecar under `[[plugins.entries]]` in your `silian.toml`:

```toml
[plugins]
enabled = true

[[plugins.entries]]
id = "plugin-minecraft"
enabled = true
kind = "sidecar"
transport = "managed_uds" # or "managed_stdio" on non-Unix hosts
command = "/path/to/silian-plugin-minecraft"
env_allowlist = ["SILIAN_MC_L2_TOKEN"]
timeout_ms = 20000
context_hook_enabled = true
context_timeout_ms = 4000
tick_interval_ms = 15000
allowed_host_caps = [
  "external_lock",
  "presence_read",
  "inbound_chat",
  "media_read",
  "outbound_media",
  "proactive_enqueue",
  "knowledge_read",
]
allowed_kb_namespaces = ["minecraft"]

[plugins.entries.settings]
l2_ws_url = "ws://127.0.0.1:18080/v2/ws"
l2_token_env = "SILIAN_MC_L2_TOKEN"
owner_mc_name = "YourMinecraftName"
chat_allowlist = []
follow_allowlist = []
session_default_minutes = 60
kb_namespace = "minecraft"
vision_slot = "media.video"
world_open_enabled = false
proactive_milestones_enabled = true
```

---

## Repository Layout

```text
silian-plugin-minecraft/
├── Cargo.toml                  # Standalone Rust crate manifest & production lints
├── clippy.toml                 # Test-scope lint allowances matching Silian
├── deny.toml                   # cargo-deny license & supply-chain policy
├── .cargo/config.toml.example  # Local [patch] template for ../silian co-dev
├── src/
│   ├── bin/silian-plugin-minecraft.rs  # Extended MCP Sidecar entrypoint
│   ├── lib.rs                  # NativePlugin impl, tool dispatch, /mc commands, L4 context
│   ├── config.rs               # Strict URL/host/username/range validation
│   ├── tools.rs                # 23 orthogonal semantic tool definitions
│   ├── scrub.rs                # Coordinate rejection & L0 output scrubbing
│   ├── lease.rs                # Exclusive body Lease & preemption manager
│   ├── skills.rs               # Declarative Skill Engine + cycle/depth guards
│   ├── explore.rs              # Surface roaming, safe breadcrumbs & landmarks
│   ├── chat.rs                 # Dual-entry chat listener & SurvivalReflex
│   ├── ws_client.rs            # Pure-Rust RFC 6455 L2 v2 WebSocket client
│   ├── l2_protocol.rs          # L2 v2 wire envelope & payload codecs
│   ├── state_db.rs             # SQLite mc_state.db (skills, landmarks, episodes)
│   ├── trace_log.rs            # Redacted JSONL trace logger (0600)
│   ├── rules_template.rs       # Persona-neutral minecraft/rules.md template
│   └── test_support.rs         # Pure-Rust FakeL2WsServer for offline tests
├── tests/
│   └── rk_mc_l1.rs             # Offline end-to-end L1 acceptance test suite
└── neoforge-client/            # Java 21 / NeoForge 1.21.1 L2 client mod (dev.silian.*)
```

---

## Related Projects

- **[Silian Core (`EthanNOV56/silian`)](https://github.com/EthanNOV56/silian)** — Core companion runtime, memory/life engine, and Extended MCP plugin host.

## License

Licensed under the [GNU Affero General Public License v3.0 (AGPL-3.0-only)](LICENSE).
Copyright 2026 EthanNOV56 / Silian Contributors.
