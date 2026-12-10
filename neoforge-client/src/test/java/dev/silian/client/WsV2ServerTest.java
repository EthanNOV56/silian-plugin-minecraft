package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end Netty 4 L2 v2 WebSocket tests covering RK-09 and RK-10 using
 * real TCP sockets and the JDK {@link java.net.http.HttpClient} WebSocket client.
 */
final class WsV2ServerTest {
    private static final String SENTINEL_TOKEN = "SENTINEL_MC_TOKEN_99887766";

    @TempDir
    Path temporaryDirectory;

    private FakeClientActions actions;
    private ClientLogger logger;
    private EventPushBus eventBus;
    private WsV2Server server;
    private HttpClient httpClient;

    @BeforeEach
    void setUp() throws Exception {
        actions = new FakeClientActions();
        logger = new ClientLogger(temporaryDirectory, "run-test", "Minecraft 1.21.1 / Test");
        logger.addSecret(SENTINEL_TOKEN);
        eventBus = new EventPushBus(() -> 1_764_600_000_000L);
        server = new WsV2Server(
                new ClientConfig(true, "127.0.0.1", 0, SENTINEL_TOKEN),
                actions,
                logger,
                eventBus,
                "0.2.0-test",
                "run-test",
                "Minecraft 1.21.1 / Test",
                15,
                5_000L);
        server.start();
        httpClient = HttpClient.newHttpClient();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.close();
        }
    }

    // --- RK-09: Bind host validation, Bearer auth, ping/query/action.start, single-session takeover ---

    @Test
    void rk09_rejectsWildcardAndPublicBindHostsAndAcceptsLoopbackAndRfc1918() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new WsV2Server(
                        new ClientConfig(true, "0.0.0.0", 0, SENTINEL_TOKEN),
                        actions,
                        logger,
                        eventBus,
                        "0.2.0",
                        "run",
                        "test"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new WsV2Server(
                        new ClientConfig(true, "8.8.8.8", 0, SENTINEL_TOKEN),
                        actions,
                        logger,
                        eventBus,
                        "0.2.0",
                        "run",
                        "test"));
        // RFC1918 / Docker bridge validation passes cleanly without binding
        assertTrue(ClientConfig.validateBindHost("127.0.0.1").isLoopbackAddress());
        assertTrue(ClientConfig.validateBindHost("172.17.0.1").isSiteLocalAddress());
        assertTrue(ClientConfig.validateBindHost("192.168.1.10").isSiteLocalAddress());
    }

    @Test
    void rk09_handshakeRejectsMissingAndInvalidTokenAndNonWsPathWithZeroTokenLeak() throws Exception {
        URI wsUri = URI.create("ws://127.0.0.1:" + server.boundPort() + "/v2/ws");

        // Real WebSocket handshake without Authorization header -> 401 Unauthorized
        Throwable missingEx = assertThrows(
                Exception.class,
                () -> httpClient
                        .newWebSocketBuilder()
                        .buildAsync(wsUri, new TestWsClient())
                        .get(5, TimeUnit.SECONDS));
        assertHandshakeStatus(401, missingEx);

        // Real WebSocket handshake with wrong Bearer token -> 401 Unauthorized
        Throwable wrongEx = assertThrows(
                Exception.class,
                () -> httpClient
                        .newWebSocketBuilder()
                        .header("Authorization", "Bearer WRONG_TOKEN_000000000000")
                        .buildAsync(wsUri, new TestWsClient())
                        .get(5, TimeUnit.SECONDS));
        assertHandshakeStatus(401, wrongEx);

        // Legacy /v1/status path -> 404 Not Found
        HttpResponse<String> wrongPath = httpClient.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.boundPort() + "/v1/status"))
                        .header("Authorization", "Bearer " + SENTINEL_TOKEN)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, wrongPath.statusCode());

        // POST on /v2/ws -> 405 Method Not Allowed
        HttpResponse<String> wrongMethod = httpClient.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.boundPort() + "/v2/ws"))
                        .header("Authorization", "Bearer " + SENTINEL_TOKEN)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(405, wrongMethod.statusCode());

        // Verify zero plaintext token leakage in client logs
        Path logsDir = temporaryDirectory.resolve("silian-client").resolve("logs");
        try (var stream = Files.list(logsDir)) {
            for (Path logFile : stream.toList()) {
                String content = Files.readString(logFile);
                assertFalse(
                        content.contains(SENTINEL_TOKEN),
                        "Logs must never contain plaintext token");
            }
        }
    }

    private static void assertHandshakeStatus(int expectedStatus, Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof java.net.http.WebSocketHandshakeException handshakeException) {
                assertEquals(expectedStatus, handshakeException.getResponse().statusCode());
                return;
            }
            cursor = cursor.getCause();
        }
        throw new AssertionError("Expected WebSocketHandshakeException(" + expectedStatus + "), got: " + throwable);
    }

    @Test
    void rk09_pingQueryInstantAndMultiTickActionPushEventsZeroPolling() throws Exception {
        TestWsClient client = connectClient(SENTINEL_TOKEN);
        try {
            // 1. ping
            JsonObject pingResp = client.sendAndReceiveRes(req("r-1", "ping", new JsonObject()));
            assertEquals(2, pingResp.get("v").getAsInt());
            assertEquals("res", pingResp.get("kind").getAsString());
            assertEquals("r-1", pingResp.get("id").getAsString());
            assertTrue(pingResp.get("ok").getAsBoolean());
            assertTrue(pingResp.getAsJsonObject("data").get("pong").getAsBoolean());

            // 2. query (multi-view: body + world + active_actions + screenshot with max_width)
            JsonObject queryPayload = new JsonObject();
            JsonArray views = new JsonArray();
            views.add("body");
            views.add("world");
            views.add("active_actions");
            queryPayload.add("views", views);
            JsonObject shotReq = new JsonObject();
            shotReq.addProperty("max_width", 640);
            shotReq.addProperty("quality", "png");
            queryPayload.add("screenshot", shotReq);

            JsonObject queryResp = client.sendAndReceiveRes(req("r-2", "query", queryPayload));
            assertTrue(queryResp.get("ok").getAsBoolean());
            JsonObject queryData = queryResp.getAsJsonObject("data");
            assertEquals("DemoOwner", queryData.getAsJsonObject("body").get("player_name").getAsString());
            assertEquals("loaded", queryData.getAsJsonObject("world").get("state").getAsString());
            assertNotNull(queryData.getAsJsonObject("active_actions").get("navigation"));
            assertEquals("image/png", queryData.getAsJsonObject("screenshot").get("mime_type").getAsString());
            assertEquals(640, actions.lastScreenshotMaxWidth.get());

            // 3. instant action.start (chat -> state: "done")
            JsonObject chatPayload = new JsonObject();
            chatPayload.addProperty("action", "chat");
            chatPayload.addProperty("message", "hello world");
            JsonObject chatResp = client.sendAndReceiveRes(req("r-3", "action.start", chatPayload));
            assertTrue(chatResp.get("ok").getAsBoolean());
            JsonObject chatData = chatResp.getAsJsonObject("data");
            assertEquals("done", chatData.get("state").getAsString());
            assertTrue(chatData.get("action_id").getAsString().startsWith("act-"));
            assertEquals("hello world", actions.lastChatMessage.get());

            // 4. multi-tick action.start (navigate -> immediate state: "running" + pushed progress & finished)
            JsonObject navPayload = new JsonObject();
            navPayload.addProperty("action", "navigate");
            navPayload.addProperty("kind", "point");
            navPayload.addProperty("x", 10);
            navPayload.addProperty("y", 64);
            navPayload.addProperty("z", -5);
            navPayload.addProperty("exact", true);

            JsonObject navResp = client.sendAndReceiveRes(req("r-4", "action.start", navPayload));
            assertTrue(navResp.get("ok").getAsBoolean());
            JsonObject navData = navResp.getAsJsonObject("data");
            String navActionId = navData.get("action_id").getAsString();
            assertEquals("running", navData.get("state").getAsString());

            // Simulate Minecraft client tick emitting progress then finished (zero polling!)
            eventBus.emitActionProgress(navActionId, "navigate", "navigating", 0.5, "halfway");
            JsonObject summary = new JsonObject();
            summary.addProperty("state", "arrived");
            eventBus.emitActionFinished(navActionId, "navigate", "ok", null, summary);

            JsonObject progressEvent = client.nextEvent();
            assertEquals(2, progressEvent.get("v").getAsInt());
            assertEquals("event", progressEvent.get("kind").getAsString());
            assertEquals("action.progress", progressEvent.get("topic").getAsString());
            assertEquals(navActionId, progressEvent.getAsJsonObject("data").get("action_id").getAsString());
            assertEquals(0.5, progressEvent.getAsJsonObject("data").get("progress").getAsDouble(), 1e-6);

            JsonObject finishedEvent = client.nextEvent();
            assertEquals("action.finished", finishedEvent.get("topic").getAsString());
            assertEquals(navActionId, finishedEvent.getAsJsonObject("data").get("action_id").getAsString());
            assertEquals("ok", finishedEvent.getAsJsonObject("data").get("status").getAsString());
            assertTrue(finishedEvent.get("seq").getAsLong() > progressEvent.get("seq").getAsLong());
        } finally {
            client.close();
        }
    }

    @Test
    void rk09_singleSessionTakeoverClosesPreviousSessionCleanly() throws Exception {
        TestWsClient first = connectClient(SENTINEL_TOKEN);
        TestWsClient second = null;
        try {
            second = connectClient(SENTINEL_TOKEN);
            assertTrue(
                    first.awaitClosed(3, TimeUnit.SECONDS),
                    "First session must be closed on takeover");
            assertEquals(1000, first.closeCode.get());
            assertEquals("superseded", first.closeReason.get());

            // Second session receives subsequent pushed events
            eventBus.emitGameChat("DemoOwner", "after takeover", false);
            JsonObject ev = second.nextEvent();
            assertEquals("game.chat", ev.get("topic").getAsString());
            assertEquals("after takeover", ev.getAsJsonObject("data").get("message").getAsString());
        } finally {
            first.close();
            if (second != null) {
                second.close();
            }
        }
    }

    // --- RK-10: Real-time game events with monotonic seq & cancel preserve_local_autonomy ---

    @Test
    void rk10_gameEventsDeliverInOrderWithStrictlyMonotonicSeq() throws Exception {
        TestWsClient client = connectClient(SENTINEL_TOKEN);
        try {
            eventBus.emitGameChat("DemoOwner", "check ahead", false);
            eventBus.emitGameDamage("mob", 14.0F, 20.0F, false, "minecraft:zombie");
            eventBus.emitGameDeath("killed_by_player", true, "StrangerX");
            eventBus.emitGameWorldState("in_world", "minecraft:overworld", 13500L, "night", true);
            eventBus.emitGameCombat("fighting", "minecraft:zombie", null);

            List<JsonObject> received = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                received.add(client.nextEvent());
            }

            assertEquals(
                    List.of(
                            "game.chat",
                            "game.damage",
                            "game.death",
                            "game.world_state",
                            "game.combat"),
                    received.stream().map(e -> e.get("topic").getAsString()).toList());

            long prevSeq = 0;
            for (JsonObject ev : received) {
                assertEquals(2, ev.get("v").getAsInt());
                assertEquals("event", ev.get("kind").getAsString());
                long seq = ev.get("seq").getAsLong();
                assertTrue(seq > prevSeq, "seq must be strictly increasing");
                prevSeq = seq;
            }

            assertEquals("DemoOwner", received.get(0).getAsJsonObject("data").get("sender").getAsString());
            assertFalse(received.get(0).getAsJsonObject("data").get("is_system").getAsBoolean());
            assertEquals(14.0, received.get(1).getAsJsonObject("data").get("health").getAsDouble(), 1e-4);
            assertTrue(received.get(2).getAsJsonObject("data").get("killed_by_player").getAsBoolean());
            assertEquals("StrangerX", received.get(2).getAsJsonObject("data").get("killer").getAsString());
            assertEquals("night", received.get(3).getAsJsonObject("data").get("day_phase").getAsString());
            assertEquals("fighting", received.get(4).getAsJsonObject("data").get("state").getAsString());
        } finally {
            client.close();
        }
    }

    @Test
    void rk10_actionCancelHonorsPreserveLocalAutonomyFlag() throws Exception {
        TestWsClient client = connectClient(SENTINEL_TOKEN);
        try {
            // 1. /mc off semantic: all=true, preserve_local_autonomy=true
            JsonObject cancelPreserve = new JsonObject();
            cancelPreserve.addProperty("all", true);
            cancelPreserve.addProperty("preserve_local_autonomy", true);

            JsonObject resp1 = client.sendAndReceiveRes(req("c-1", "action.cancel", cancelPreserve));
            assertTrue(resp1.get("ok").getAsBoolean());
            assertTrue(resp1.getAsJsonObject("data").get("cancelled").getAsBoolean());
            assertTrue(resp1.getAsJsonObject("data").get("preserve_local_autonomy").getAsBoolean());
            assertTrue(actions.lastCancelAll.get());
            assertTrue(actions.lastPreserveLocalAutonomy.get());
            assertTrue(actions.localAutonomyStillActive.get());

            // 2. /mc stop semantic: all=true, preserve_local_autonomy=false
            JsonObject cancelFull = new JsonObject();
            cancelFull.addProperty("all", true);
            cancelFull.addProperty("preserve_local_autonomy", false);

            JsonObject resp2 = client.sendAndReceiveRes(req("c-2", "action.cancel", cancelFull));
            assertTrue(resp2.get("ok").getAsBoolean());
            assertTrue(resp2.getAsJsonObject("data").get("cancelled").getAsBoolean());
            assertFalse(resp2.getAsJsonObject("data").get("preserve_local_autonomy").getAsBoolean());
            assertFalse(actions.lastPreserveLocalAutonomy.get());
            assertFalse(actions.localAutonomyStillActive.get());
        } finally {
            client.close();
        }
    }

    @Test
    void structuredErrorEnvelopeOnInvalidRequest() throws Exception {
        TestWsClient client = connectClient(SENTINEL_TOKEN);
        try {
            JsonObject resp = client.sendAndReceiveRes(req("e-1", "nonexistent_op", new JsonObject()));
            assertFalse(resp.get("ok").getAsBoolean());
            JsonObject err = resp.getAsJsonObject("error");
            assertEquals("unknown_op", err.get("code").getAsString());
            assertFalse(err.get("retryable").getAsBoolean());
            assertNotNull(err.get("detail").getAsString());

            // Verify StatusQuery.MAX_VIEWS raised to 20
            assertEquals(20, StatusQuery.MAX_VIEWS);
        } finally {
            client.close();
        }
    }

    @Test
    void rk10_actionCancelSupportsSingleActionId() throws Exception {
        TestWsClient client = connectClient(SENTINEL_TOKEN);
        try {
            JsonObject cancelSingle = new JsonObject();
            cancelSingle.addProperty("action_id", "act-42");

            JsonObject resp = client.sendAndReceiveRes(req("c-3", "action.cancel", cancelSingle));
            assertTrue(resp.get("ok").getAsBoolean());
            assertEquals("act-42", resp.getAsJsonObject("data").get("action_id").getAsString());
            assertEquals("act-42", actions.lastCancelActionId.get());
            assertFalse(actions.lastCancelAll.get());
        } finally {
            client.close();
        }
    }

    private static JsonObject req(String id, String op, JsonObject payload) {
        JsonObject envelope = new JsonObject();
        envelope.addProperty("v", 2);
        envelope.addProperty("kind", "req");
        envelope.addProperty("id", id);
        envelope.addProperty("trace_id", "tr-test-001");
        envelope.addProperty("op", op);
        envelope.add("payload", payload);
        return envelope;
    }

    private TestWsClient connectClient(String token) throws Exception {
        URI uri = URI.create("ws://127.0.0.1:" + server.boundPort() + "/v2/ws");
        TestWsClient client = new TestWsClient();
        WebSocket ws = httpClient
                .newWebSocketBuilder()
                .header("Authorization", "Bearer " + token)
                .buildAsync(uri, client)
                .get(5, TimeUnit.SECONDS);
        client.webSocket = ws;
        try {
            // Wait for the Netty event loop to complete HandshakeCompleteEvent and
            // register activeChannel / EventPushBus.activeSession before returning.
            // BearerAuthUpgradeHandler flushes HTTP 101 before firing HandshakeCompleteEvent
            // and removing itself, so a ping/pong round-trip proves session registration
            // has already completed before any subsequent event push or takeover.
            JsonObject readyPing = client.sendAndReceiveRes(req("connect-ping", "ping", new JsonObject()));
            assertTrue(readyPing.get("ok").getAsBoolean(), "Handshake readiness ping must succeed");
            return client;
        } catch (Exception | AssertionError failure) {
            client.close();
            throw failure;
        }
    }

    private static final class TestWsClient implements WebSocket.Listener {
        private final BlockingQueue<JsonObject> responses = new LinkedBlockingQueue<>();
        private final BlockingQueue<JsonObject> events = new LinkedBlockingQueue<>();
        private final StringBuilder partial = new StringBuilder();
        private final CountDownLatch closedLatch = new CountDownLatch(1);
        final AtomicInteger closeCode = new AtomicInteger(-1);
        final AtomicReference<String> closeReason = new AtomicReference<>();
        volatile WebSocket webSocket;

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                JsonObject frame = JsonSupport.parseObject(partial.toString());
                partial.setLength(0);
                String kind = frame.has("kind") ? frame.get("kind").getAsString() : "";
                if ("event".equals(kind)) {
                    events.add(frame);
                } else {
                    responses.add(frame);
                }
            }
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            closeCode.set(statusCode);
            closeReason.set(reason);
            closedLatch.countDown();
            return CompletableFuture.completedFuture(null);
        }

        JsonObject sendAndReceiveRes(JsonObject request) throws Exception {
            webSocket.sendText(JsonSupport.toJson(request), true).get(3, TimeUnit.SECONDS);
            JsonObject resp = responses.poll(5, TimeUnit.SECONDS);
            assertNotNull(resp, "Timed out waiting for response to " + request.get("id"));
            return resp;
        }

        JsonObject nextEvent() throws Exception {
            JsonObject ev = events.poll(5, TimeUnit.SECONDS);
            assertNotNull(ev, "Timed out waiting for pushed event");
            return ev;
        }

        boolean awaitClosed(long timeout, TimeUnit unit) throws InterruptedException {
            return closedLatch.await(timeout, unit);
        }

        void close() {
            if (webSocket != null) {
                try {
                    webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(1, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    webSocket.abort();
                }
            }
        }
    }

    private static final class FakeClientActions implements ClientActions {
        final AtomicReference<String> lastChatMessage = new AtomicReference<>();
        final AtomicReference<Integer> lastScreenshotMaxWidth = new AtomicReference<>();
        final AtomicBoolean lastCancelAll = new AtomicBoolean();
        final AtomicReference<String> lastCancelActionId = new AtomicReference<>();
        final AtomicBoolean lastPreserveLocalAutonomy = new AtomicBoolean();
        final AtomicBoolean localAutonomyStillActive = new AtomicBoolean(true);

        @Override
        public ClientStatus status() {
            return new ClientStatus(
                    "in_world",
                    true,
                    "DemoOwner",
                    UUID.fromString("00000000-0000-0000-0000-000000000001"),
                    "local",
                    "minecraft:overworld",
                    10.0,
                    64.0,
                    -5.0,
                    0.0F,
                    0.0F,
                    20.0F,
                    20,
                    null,
                    "idle",
                    null,
                    null,
                    "singleplayer",
                    new WorldStatus(
                            WorldStatus.LOADED,
                            "singleplayer",
                            "demo",
                            "DemoWorld",
                            true,
                            false,
                            null,
                            0L,
                            false,
                            false),
                    false,
                    null,
                    MovementStatus.idle(),
                    true,
                    null);
        }

        @Override
        public StatusViews statusViews(StatusQuery query) {
            WorldStatus world = query.requests("world")
                    ? new WorldStatus(
                            WorldStatus.LOADED,
                            "singleplayer",
                            "demo",
                            "DemoWorld",
                            true,
                            false,
                            null,
                            0L,
                            false,
                            false)
                    : null;
            return new StatusViews(null, null, null, null, null, world);
        }

        @Override
        public ScreenshotResult screenshot() {
            return screenshot(null);
        }

        @Override
        public ScreenshotResult screenshot(Integer maxWidth) {
            lastScreenshotMaxWidth.set(maxWidth);
            byte[] png = new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
            return new ScreenshotResult(
                    png,
                    maxWidth == null ? 960 : maxWidth,
                    360,
                    ScreenshotCodec.sha256Hex(png),
                    "2026-12-02T00:00:00Z",
                    "minecraft:overworld",
                    6000L,
                    0.0F,
                    0.0F,
                    true);
        }

        @Override
        public PerceptionSnapshot perceptionSnapshot() {
            throw new UnsupportedOperationException();
        }

        @Override
        public WorldStatus openWorld(String requested) {
            return new WorldStatus(
                    WorldStatus.OPENING,
                    "singleplayer",
                    requested,
                    requested,
                    false,
                    false,
                    null,
                    0L,
                    false,
                    false);
        }

        @Override
        public NavigationStatus navigationStatus() {
            return NavigationStatus.idle();
        }

        @Override
        public NavigationStatus navigate(
                String kind, int maxDistance, NavPoint point, String correlationId, boolean exact) {
            return new NavigationStatus(
                    NavigationStatus.NAVIGATING,
                    null,
                    12.0,
                    null,
                    0L,
                    null);
        }

        @Override
        public BreakStatus breakStatus() {
            return BreakStatus.idle();
        }

        @Override
        public BreakStatus breakBlock(BreakSpec spec, String correlationId) {
            return new BreakStatus(BreakStatus.BREAKING, spec.block(), 0, null, null, null, null);
        }

        @Override
        public BreakStatus breakStop(String correlationId) {
            return BreakStatus.idle();
        }

        @Override
        public PlaceStatus placeStatus() {
            return PlaceStatus.idle();
        }

        @Override
        public PlaceStatus placeBlock(PlaceSpec spec) {
            return new PlaceStatus(PlaceStatus.PLACING, spec.block(), 0, null, null, null);
        }

        @Override
        public PlaceStatus placeStop() {
            return PlaceStatus.idle();
        }

        @Override
        public PickupStatus pickupStatus() {
            return PickupStatus.idle();
        }

        @Override
        public PickupStatus pickup(PickupSpec spec, String correlationId) {
            return new PickupStatus(PickupStatus.PICKING, spec.filter(), spec.radius(), 1, 0, null, null);
        }

        @Override
        public PickupStatus pickupStop(String correlationId) {
            return PickupStatus.idle();
        }

        @Override
        public InventoryActionStatus inventoryActionStatus() {
            return InventoryActionStatus.idle();
        }

        @Override
        public InventoryActionStatus moveInventory(int fromSlot, int toSlot, Integer count) {
            return InventoryActionStatus.idle();
        }

        @Override
        public InventoryActionStatus dropInventory(int slot, Integer count) {
            return InventoryActionStatus.idle();
        }

        @Override
        public EquipStatus equip(String item) {
            return new EquipStatus(EquipStatus.DONE, item, 0, null);
        }

        @Override
        public EquipStatus equipStatus() {
            return EquipStatus.idle();
        }

        @Override
        public ItemUseStatus itemUse(Integer slot, String item, String correlationId) {
            return new ItemUseStatus(ItemUseStatus.DONE, slot, item, null);
        }

        @Override
        public ItemUseStatus itemUseStatus() {
            return new ItemUseStatus(ItemUseStatus.DONE, null, null, null);
        }

        @Override
        public CraftStatus craftStatus() {
            return CraftStatus.idle();
        }

        @Override
        public CraftStatus craft(String item, int count, String station, String correlationId) {
            return CraftStatus.idle();
        }

        @Override
        public SmeltStatus smeltStatus() {
            return SmeltStatus.idle();
        }

        @Override
        public SmeltStatus smelt(String item, int count, String fuel, String correlationId) {
            return SmeltStatus.idle();
        }

        @Override
        public CombatStatus attackStatus() {
            return CombatStatus.idle();
        }

        @Override
        public CombatStatus attack(CombatSpec spec, String correlationId) {
            return CombatStatus.idle();
        }

        @Override
        public CombatStatus attackStop(String correlationId) {
            return CombatStatus.idle();
        }

        @Override
        public EventJournal.Page events(long cursor, int limit) {
            return new EventJournal().poll(cursor, limit);
        }

        @Override
        public ClientStatus follow(
                String playerName, double distance, int durationMs, String correlationId) {
            return status();
        }

        @Override
        public ClientStatus connect(String host, int port, String correlationId) {
            return status();
        }

        @Override
        public ClientStatus chat(String message) {
            lastChatMessage.set(message);
            return status();
        }

        @Override
        public ClientStatus testCommand(String command) {
            return status();
        }

        @Override
        public NotifyResult notify(String message, String target) {
            return new NotifyResult(NotifyResult.Delivery.CHAT);
        }

        @Override
        public ClientStatus look(double yawDelta, double pitchDelta) {
            return status();
        }

        @Override
        public MovementStatus move(String direction, int durationMs) {
            return new MovementStatus(MovementStatus.MOVING, direction, durationMs);
        }

        @Override
        public ClientStatus stop() {
            localAutonomyStillActive.set(false);
            return status();
        }

        @Override
        public ClientStatus cancelManagedActions(boolean preserveLocalAutonomy) {
            lastPreserveLocalAutonomy.set(preserveLocalAutonomy);
            if (!preserveLocalAutonomy) {
                localAutonomyStillActive.set(false);
            }
            return status();
        }

        @Override
        public ClientStatus cancelActions(
                String actionId, boolean all, boolean preserveLocalAutonomy) {
            lastCancelActionId.set(actionId);
            lastCancelAll.set(all);
            return cancelManagedActions(preserveLocalAutonomy);
        }

        @Override
        public ClientStatus disconnect() {
            return ClientStatus.disconnected(null);
        }
    }
}
