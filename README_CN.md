# Silian Minecraft 具身智能插件 (`silian-plugin-minecraft`)

> [English](README.md) | **简体中文**

[![License: AGPL v3](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)
[![Rust](https://img.shields.io/badge/Rust-2024%20Edition-orange.svg)](Cargo.toml)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1%20NeoForge%20(Java%2021)-green.svg)](neoforge-client/README.md)

[**Silian**](https://github.com/EthanNOV56/silian) 官方 **Minecraft 具身智能插件** —— 为 Silian 角色赋予在 Minecraft 1.21.1 世界中真实可感知、可行动、且严格有界的具身身体，同时将原始坐标、背包槽位与底层协议完全隔离在插件层，不污染大语言模型（L0）上下文。

本仓库完整包含双层具身架构：

- **Layer 1 — Rust Extended MCP Sidecar (`silian-plugin-minecraft`)**：独立可热重载的 Rust 二进制进程，通过 Silian Extended MCP 传输层（`managed_uds` / `managed_stdio` / `external_uds`）实现 `silian_plugin_api::NativePlugin`。负责 23 个正交语义工具、输入坐标拦截与输出清洗、独占身体租约（Body Lease）与优先级抢占、外部活动锁同步、声明式技能引擎、地表探索与地标记忆（`mc_state.db`）、双入口聊天与生存反射，以及零额外依赖的纯 Rust RFC 6455 WebSocket 客户端。
- **Layer 2 — Java 21 NeoForge 客户端模组 (`neoforge-client/`, `dev.silian.*`)**：纯客户端侧 Minecraft 1.21.1 NeoForge 模组，直接驱动真实 `LocalPlayer`（寻路导航、体素感知快照、合成、熔炼、采矿、农务、容器交互、村民交易、载具/鞘翅、PVE/决斗战斗、画面截图与单人世界管理），并基于 Minecraft 内置 **Netty 4** 暴露带认证的 **L2 v2 双向 WebSocket 协议**。

---

## 系统架构

```mermaid
flowchart LR
    Core["Silian 核心运行时<br/>(LLM L0 + 生活引擎 + 宿主能力授权)"]
    L1["Layer 1: Rust 侧车进程<br/>silian-plugin-minecraft<br/>(23 语义工具 · 身体租约 · 技能引擎 · mc_state.db)"]
    L2["Layer 2: Java 21 NeoForge 模组<br/>dev.silian.* (内置 Netty 4)<br/>(LocalPlayer · 导航 · 战斗 · 感知快照)"]
    MC["Minecraft 1.21.1 客户端<br/>(单人世界 / 局域网 / 多人服务器)"]

    Core <-->|"Extended MCP<br/>managed_uds / managed_stdio / external_uds"| L1
    L1 <-->|"L2 v2 WebSocket (ws://)<br/>Bearer 认证 · 仅回环 / RFC1918 内网"| L2
    L2 <-->|"客户端 Tick 与 LocalPlayer 接口"| MC
```

---

## 核心特性

- **23 个正交具身语义工具（单人世界自动缩减为 22 个）**：覆盖状态与视觉感知（`mc_status`、`mc_see`）、游玩会话管理（`mc_session`、`mc_stop_action`）、导航与探索（`mc_goto`、`mc_return`、`mc_look`、`mc_explore`、`mc_mobility`、`mc_follow`）、方块与物品交互（`mc_break`、`mc_place`、`mc_pickup`、`mc_use_item`、`mc_craft`、`mc_smelt`、`mc_mine`、`mc_farm`、`mc_container`、`mc_trade`、`mc_fight`）、游戏内对话（`mc_say`）与声明式技能（`mc_skill`）。未开启 `/mc on` 或 `/mc play` 时**零工具挂载**（零 Token 开销）；单人模式下自动隐藏 `mc_follow`。
- **严格的 L0 <-> L1 语义隔离边界**：在触达 L2 之前即拦截一切坐标入参；所有返回给 L0 的文本自动剥离坐标三元组、背包槽位号、原始 `minecraft:*` ID、内部错误码及 Bearer Token；探索安全回程面包屑与命名地标仅保存在 L1 内存与 SQLite `mc_state.db` 中。
- **外部活动锁与游玩记忆联动**：开启有界游玩会话（`/mc play [分钟]` 或 `mc_session`）时自动向 Silian 宿主申请 `mc-session` 外部活动锁（`soft_busy`），避免生活日程系统在陪玩期间触发冲突活动；会话结束自动归档本局经历摘要并回写演化证据。
- **独占身体租约（Body Lease）与四级抢占阶梯**：`BackgroundTask < UserAction < SurvivalReflex < EmergencyStop` 保证用户即时指令可抢占后台漫游/技能、遇袭时自动触发最小生存反射，并在 L2 断连时自动自愈取消进行中任务并释放租约。
- **纯数据声明式技能引擎 (`mc_skill`)**：支持 `save` / `list` / `inspect` / `run` / `history` / `rollback` / `delete`，零任意代码执行，保存时严格校验工具白名单、标量参数、DFS 环检测、调用深度（≤3）与步骤/时长上限，运行自动记录背包增量与熟练度里程碑。
- **安全优先的网络与权限设计**：
  - Rust L1（`parse_and_validate_l2_ws_url`）与 Java L2（`ClientConfig.validateBindHost`）双端严格限定仅允许**回环地址**（`127.0.0.1`、`::1`、`localhost`）、`host.docker.internal` 或 **RFC1918 内网地址**，明确拒绝通配地址（`0.0.0.0`、`::`）、链路本地、组播与公网 IP。
  - HTTP Upgrade 仅接受精确路径 `GET /v2/ws` 与常量时间比对（`MessageDigest.isEqual`）的 `Authorization: Bearer <token>`；新会话认证成功后以关闭码 `1000 "superseded"` 优雅接管旧会话。
  - 配置文件、SQLite 数据库与 JSONL 追踪日志在 Unix 下默认采用 `0600` / `0700` 私有权限，全程脱敏，零明文 Token 落盘。
- **零膨胀工程标准**：
  - **Rust**：零额外 WS 依赖（纯 `tokio::net::TcpStream` + `base64` + 内联 RFC 3174 SHA-1），完整沿用 Silian 生产级 Lint 规范（`unsafe_code = "deny"`、`unwrap_used = "deny"`、`expect_used = "deny"`、`panic = "deny"`、`indexing_slicing = "deny"`、`string_slice = "deny"`、`await_holding_lock = "deny"`）。
  - **Java**：零第三方运行时依赖，直接复用 Minecraft/NeoForge 内置 **Netty 4**、Gson 与 SLF4J，不改变服务端与模组握手协商。

---

## 指令与工具一览

### 主人私聊控制指令 (`/mc`)

| 指令 | 说明 |
| --- | --- |
| `/mc on` | 开启 Minecraft 模式并动态挂载语义工具集。 |
| `/mc off` | 取消受管动作（保留客户端基础自保自治）并卸载全部工具。 |
| `/mc play [分钟]` | 开启有界陪玩会话（10–240 分钟），同步申请 Silian 外部活动锁并挂载工具。 |
| `/mc end` | 结束当前会话，保存游玩经历摘要与演化证据，释放外部活动锁并卸载工具。 |
| `/mc stop` | 最高优先级急停：立即停止全部 L1/L2 动作并释放活动锁。 |
| `/mc status` | 查看 L2 连接状态、当前执行任务、生命/饱食度、已学技能数与最近一局摘要。 |

### 具身语义工具（共 23 个，单人世界 22 个）

| 分类 | 工具列表 |
| --- | --- |
| **感知与会话** | `mc_status`、`mc_see`、`mc_session`、`mc_stop_action` |
| **移动与探索** | `mc_goto`、`mc_return`、`mc_look`、`mc_explore`、`mc_mobility`、`mc_follow` *(仅多人世界)* |
| **采集与生产** | `mc_break`、`mc_place`、`mc_pickup`、`mc_use_item`、`mc_craft`、`mc_smelt`、`mc_mine`、`mc_farm` |
| **交互与战斗** | `mc_container`、`mc_trade`、`mc_fight`、`mc_say` |
| **声明式技能** | `mc_skill`（`save` / `list` / `inspect` / `run` / `history` / `rollback` / `delete`） |

---

## 构建与安装

### 环境要求

- **Rust**：1.85+（Rust 2024 edition），用于构建 L1 侧车二进制 `silian-plugin-minecraft`
- **Java 21**：用于构建与测试 NeoForge L2 模组（`neoforge-client`）
- **Minecraft 1.21.1 + NeoForge 21.1.265+**（纯客户端安装，服务端无需安装）
- **[Silian 核心运行时](https://github.com/EthanNOV56/silian)**：已启用 `[plugins]` 的主程序

### 1. 构建 Rust L1 Sidecar

#### 方式 A：独立仓库构建（自动从 GitHub 拉取 `silian-plugin-api` 与 `silian-protocol`）

```bash
cargo build --release
# 产物路径：target/release/silian-plugin-minecraft
```

#### 方式 B：与同级 `../silian` 源码仓库联合开发（本地 `[patch]`）

将模板文件复制为本地忽略配置 `.cargo/config.toml`：

```bash
cp .cargo/config.toml.example .cargo/config.toml
```

`.cargo/config.toml` 会把 Git 依赖重定向到本地同级目录：

```toml
[patch."https://github.com/EthanNOV56/silian.git"]
silian-plugin-api = { path = "../silian/crates/plugin-api" }
silian-protocol = { path = "../silian/crates/protocol" }
```

执行格式、Lint、单测与发布构建：

```bash
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test --all-targets
cargo build --release
```

### 2. 构建并安装 Java 21 NeoForge L2 模组

```bash
cd neoforge-client
./gradlew test
./gradlew build
```

将生成的 `neoforge-client/build/libs/silian_client-0.24.0.jar` 复制到 Minecraft 1.21.1 NeoForge 客户端的 `mods/` 目录后启动游戏即可。

> 更多 L2 v2 WebSocket 协议细节与离线 Gradle 缓存测试说明见 [neoforge-client/README.md](neoforge-client/README.md)。

---

## 配置指南

### 1. NeoForge 客户端模组 (`<gameDir>/silian-client/config.json`)

首次启动游戏时，模组会自动在 `<gameDir>/silian-client/config.json` 生成 `0600` 权限配置文件，并自动写入 256-bit 随机安全 Bearer Token（参考 [neoforge-client/config.example.json](neoforge-client/config.example.json)）：

```json
{
  "enabled": true,
  "bind_host": "127.0.0.1",
  "port": 18080,
  "token": null
}
```

- 若 Silian 运行在同机 Docker 容器中，可将 `"bind_host"` 设为宿主机 Docker 网桥 IP（如 `"172.17.0.1"`），并将 L1 的 `l2_ws_url` 配为 `"ws://host.docker.internal:18080/v2/ws"`。
- 单人世界打开白名单（可选）：参考 [neoforge-client/world.example.json](neoforge-client/world.example.json) 创建 `<gameDir>/silian-client/world.json`。
- 多人直连白名单（可选）：`LocalPlayerController` 默认仅允许连接 `127.0.0.1:25565`，如需允许指定局域网服务器，可通过启动 JVM 参数 `-Dsilian.mc.allowedHost=<内网IP> -Dsilian.mc.allowedPort=<端口>` 显式指定。

### 2. Silian 主程序配置 (`silian.toml`)

通过环境变量向 Silian 传入上一步生成的 Token（严禁将明文 Token 写入 `silian.toml`）：

```bash
export SILIAN_MC_L2_TOKEN="<silian-client/config.json 中生成的 token>"
```

在 `silian.toml` 中添加 `[[plugins.entries]]` 挂载项：

```toml
[plugins]
enabled = true

[[plugins.entries]]
id = "plugin-minecraft"
enabled = true
kind = "sidecar"
transport = "managed_uds" # 非 Unix 平台可改用 "managed_stdio"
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

## 目录结构

```text
silian-plugin-minecraft/
├── Cargo.toml                  # 独立 Rust Crate 清单与生产级 Lint 规则
├── clippy.toml                 # 与 Silian 一致的测试范围 Lint 白名单
├── deny.toml                   # cargo-deny 许可证与供应链安全策略
├── .cargo/config.toml.example  # 本地 ../silian 联合开发 [patch] 模板
├── src/
│   ├── bin/silian-plugin-minecraft.rs  # Extended MCP Sidecar 可执行入口
│   ├── lib.rs                  # NativePlugin 实现、工具分发、/mc 指令与 L4 上下文钩子
│   ├── config.rs               # 严格的 WS URL / 主机 / 用户名 / 数值边界校验
│   ├── tools.rs                # 23 个正交语义工具定义
│   ├── scrub.rs                # L0 坐标拦截与输出脱敏清洗
│   ├── lease.rs                # 独占身体租约与四级优先级抢占管理
│   ├── skills.rs               # 声明式技能引擎与环/深度静态护栏
│   ├── explore.rs              # 地表漫游、安全回程面包屑与命名地标
│   ├── chat.rs                 # 游戏内双入口聊天监听与最小生存反射
│   ├── ws_client.rs            # 纯 Rust RFC 6455 L2 v2 WebSocket 客户端
│   ├── l2_protocol.rs          # L2 v2 协议帧与载荷结构定义
│   ├── state_db.rs             # SQLite mc_state.db（技能、地标、游玩记录）
│   ├── trace_log.rs            # 脱敏 JSONL 追踪日志（0600）
│   ├── rules_template.rs       # 角色中性的 minecraft/rules.md 参考模板
│   └── test_support.rs         # 纯 Rust FakeL2WsServer 离线测试替身
├── tests/
│   └── rk_mc_l1.rs             # L1 全离线端到端验收测试套件
└── neoforge-client/            # Java 21 / NeoForge 1.21.1 L2 客户端模组 (dev.silian.*)
```

---

## 相关仓库

- **[Silian 核心主仓库 (`EthanNOV56/silian`)](https://github.com/EthanNOV56/silian)** — Silian 伴侣运行时、记忆与生活引擎、Extended MCP 插件宿主。

## 许可证

本项目采用 [GNU Affero General Public License v3.0 (AGPL-3.0-only)](LICENSE) 开源协议。
Copyright 2026 EthanNOV56 / Silian Contributors.
