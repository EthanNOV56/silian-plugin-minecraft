# Silian NeoForge Client (L2 v2 WebSocket)

Java 21 / NeoForge client mod exposing the **L2 v2 bidirectional WebSocket protocol** for the Silian Rust Minecraft L1 plugin (`silian-plugin-minecraft`).

## Endpoint & Security

- **URL**: `ws://<bind_host>:<port>/v2/ws` (defaults: `127.0.0.1:18080`)
- **Transport**: Bundled Minecraft/NeoForge **Netty 4** (zero added third-party dependencies).
- **Bind Host Guard**: `bind_host` is strictly validated via `ClientConfig.validateBindHost` to allow only loopback (`127.0.0.1`, `::1`) or RFC1918 private/site-local interfaces (for example a Docker bridge IP such as `172.17.0.1`). Wildcard (`0.0.0.0`, `::`), multicast, link-local, and public IP addresses are rejected.
- **Authentication**: HTTP Upgrade requires exact `GET /v2/ws` and `Authorization: Bearer <token>` verified in constant time (`MessageDigest.isEqual`). Unauthenticated or invalid requests receive `401 Unauthorized` immediately with zero plaintext tokens in logs.
- **Session Model**: Single primary L1 session (new authenticated connections supersede the previous session with Close code `1000` `"superseded"`), 15s WebSocket Ping/Pong keepalive, and 4 MiB maximum frame size.

## Configuration

Generated automatically at `<gameDir>/silian-client/config.json` with `0600` permissions (see [config.example.json](config.example.json)):

```json
{
  "enabled": true,
  "bind_host": "127.0.0.1",
  "port": 18080,
  "token": null
}
```

When `token` is `null`, a 256-bit URL-safe random token is generated on first start and persisted atomically. Legacy configs omitting `bind_host` default to `127.0.0.1`.

## Protocol Envelopes (`v: 2`)

- **Request (`L1 -> L2`)**:
  `{ "v": 2, "kind": "req", "id": "r-1", "trace_id": "tr-...", "op": "ping|query|action.start|action.cancel", "payload": { ... } }`
- **Response (`L2 -> L1`)**:
  - Success: `{ "v": 2, "kind": "res", "id": "r-1", "ok": true, "data": { ... } }`
  - Error: `{ "v": 2, "kind": "res", "id": "r-1", "ok": false, "error": { "code": "...", "retryable": true|false, "detail": "..." } }`
- **Pushed Event (`L2 -> L1`, monotonic `seq` starting at 1)**:
  `{ "v": 2, "kind": "event", "seq": 1, "ts_ms": 1764600000123, "topic": "...", "data": { ... } }`

### Supported Topics

- `action.progress`, `action.finished`
- `game.chat`, `game.damage`, `game.death`, `game.world_state`, `game.combat`

## Build & Test

Run from `neoforge-client/` using Java 21:

```bash
./gradlew test
./gradlew build
```

With a populated offline Gradle cache:

```bash
JAVA_HOME=/path/to/java21 \
GRADLE_USER_HOME=/path/to/gradle-home \
./gradlew test --offline --rerun-tasks
```
