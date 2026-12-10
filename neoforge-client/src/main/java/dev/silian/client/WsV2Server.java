package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.timeout.IdleStateEvent;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Netty 4 L2 v2 bidirectional WebSocket server listening on
 * {@code ws://<bind_host>:<port>/v2/ws}.
 *
 * <p>Replaces the legacy HTTP {@code /v1/*} endpoints with a single
 * Bearer-authenticated WebSocket channel supporting {@code ping}, {@code query},
 * {@code action.start}, {@code action.cancel}, and real-time server-pushed
 * {@code event} frames via {@link EventPushBus}.
 */
public final class WsV2Server implements AutoCloseable {
    public static final int PROTOCOL_VERSION = 2;
    public static final int DEFAULT_PING_INTERVAL_SECONDS = 15;
    public static final long DEFAULT_REQUEST_TIMEOUT_MS = 5_000L;

    private static final double MAX_LOOK_DELTA = 15.0;
    private static final int MAX_CHAT_CODEPOINTS = 128;

    private static final Set<String> QUERY_VIEWS = Set.of(
            "body",
            "scene",
            "inventory",
            "observation",
            "reach",
            "drops",
            "world",
            "stand",
            "stations",
            "place",
            "container",
            "pickup_candidates",
            "farm",
            "trade",
            "ores",
            "vehicle",
            "elytra",
            "landmark",
            "active_actions");

    private static final Set<String> STATUS_VIEW_SUBSET = Set.of(
            "scene",
            "inventory",
            "observation",
            "reach",
            "drops",
            "world",
            "stand",
            "stations",
            "place",
            "container",
            "pickup_candidates",
            "farm",
            "trade",
            "ores",
            "vehicle",
            "elytra",
            "landmark");

    private static final Set<String> QUERY_FIELDS = Set.of(
            "views",
            "scene_radius",
            "reach",
            "drops",
            "stand",
            "stations",
            "place",
            "pickup_candidates",
            "farm",
            "trade",
            "ores",
            "vehicle",
            "elytra",
            "landmark",
            "screenshot");

    private static final Set<String> COMBAT_FIELDS = Set.of(
            "action",
            "mode",
            "duration_ms",
            "radius",
            "retreat_health",
            "weapon",
            "shield",
            "opponent",
            "opponent_name",
            "owner_authorized",
            "style",
            "loadout",
            "output_mode",
            "target_profile",
            "weapon_item",
            "revenge");

    private final ClientConfig config;
    private final InetAddress bindAddress;
    private final ClientActions actions;
    private final ClientLogger logger;
    private final EventPushBus eventPushBus;
    private final String modVersion;
    private final String runId;
    private final String serverVersion;
    private final int pingIntervalSeconds;
    private final long requestTimeoutMs;

    private final AtomicLong actionSequence = new AtomicLong(0L);
    private final AtomicReference<Channel> activeChannel = new AtomicReference<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private ExecutorService requestExecutor;
    private Channel serverChannel;
    private InetSocketAddress boundAddress;

    public WsV2Server(
            ClientConfig config,
            ClientActions actions,
            ClientLogger logger,
            String modVersion,
            String runId,
            String serverVersion) {
        this(
                config,
                actions,
                logger,
                new EventPushBus(),
                modVersion,
                runId,
                serverVersion,
                DEFAULT_PING_INTERVAL_SECONDS,
                DEFAULT_REQUEST_TIMEOUT_MS);
    }

    public WsV2Server(
            ClientConfig config,
            ClientActions actions,
            ClientLogger logger,
            EventPushBus eventPushBus,
            String modVersion,
            String runId,
            String serverVersion) {
        this(
                config,
                actions,
                logger,
                eventPushBus,
                modVersion,
                runId,
                serverVersion,
                DEFAULT_PING_INTERVAL_SECONDS,
                DEFAULT_REQUEST_TIMEOUT_MS);
    }

    WsV2Server(
            ClientConfig config,
            ClientActions actions,
            ClientLogger logger,
            EventPushBus eventPushBus,
            String modVersion,
            String runId,
            String serverVersion,
            int pingIntervalSeconds,
            long requestTimeoutMs) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(actions, "actions");
        Objects.requireNonNull(eventPushBus, "eventPushBus");
        if (config.token() == null || config.token().isBlank()) {
            throw new IllegalArgumentException("WsV2Server cannot start without a configured token");
        }
        if (config.port() < 0 || config.port() > 65535) {
            throw new IllegalArgumentException("port must be between 0 and 65535");
        }
        this.bindAddress = ClientConfig.validateBindHost(config.bindHost());
        this.config = config;
        this.actions = actions;
        this.logger = logger;
        this.eventPushBus = eventPushBus;
        this.modVersion = modVersion;
        this.runId = runId;
        this.serverVersion = serverVersion;
        this.pingIntervalSeconds = pingIntervalSeconds;
        this.requestTimeoutMs = requestTimeoutMs;
        this.actions.setEventPushBus(eventPushBus);
    }

    public synchronized void start() throws IOException {
        if (closed.get()) {
            throw new IllegalStateException("WsV2Server is already closed");
        }
        if (serverChannel != null) {
            return;
        }
        bossGroup = new NioEventLoopGroup(1, daemonThreadFactory("silian-ws-boss-"));
        workerGroup = new NioEventLoopGroup(2, daemonThreadFactory("silian-ws-io-"));
        requestExecutor = Executors.newFixedThreadPool(4, daemonThreadFactory("silian-ws-exec-"));
        try {
            ServerBootstrap bootstrap = new ServerBootstrap()
                    .group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 16)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childOption(ChannelOption.SO_KEEPALIVE, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel channel) {
                            channel.pipeline()
                                    .addLast(
                                            "ws-upgrade",
                                            new WsV2FrameCodec.BearerAuthUpgradeHandler(
                                                    config.token(),
                                                    pingIntervalSeconds,
                                                    WsV2FrameCodec.MAX_FRAME_BYTES,
                                                    logger))
                                    .addLast("ws-v2-handler", new WsV2FrameHandler());
                        }
                    });
            serverChannel = bootstrap.bind(bindAddress, config.port()).sync().channel();
            boundAddress = (InetSocketAddress) serverChannel.localAddress();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            close();
            throw new IOException("Interrupted while binding WsV2Server", exception);
        } catch (Throwable throwable) {
            close();
            if (throwable instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("Failed to bind WsV2Server on " + config.bindHost() + ":" + config.port(), throwable);
        }
    }

    public InetSocketAddress boundAddress() {
        return boundAddress;
    }

    public int boundPort() {
        return boundAddress == null ? -1 : boundAddress.getPort();
    }

    public EventPushBus eventPushBus() {
        return eventPushBus;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        Channel current = activeChannel.getAndSet(null);
        eventPushBus.setActiveSession(null);
        if (current != null && current.isActive()) {
            current.eventLoop().execute(() -> {
                if (current.isActive()) {
                    current.writeAndFlush(WsV2FrameCodec.encodeCloseFrame(1000, "server_stopping"))
                            .addListener(ChannelFutureListener.CLOSE);
                }
            });
        }
        if (serverChannel != null) {
            serverChannel.close().syncUninterruptibly();
            serverChannel = null;
        }
        if (requestExecutor != null) {
            requestExecutor.shutdownNow();
        }
        if (bossGroup != null) {
            bossGroup.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }

    private static ThreadFactory daemonThreadFactory(String prefix) {
        AtomicInteger count = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private final class WsV2FrameHandler extends SimpleChannelInboundHandler<WsV2FrameCodec.Frame> {
        private Consumer<String> sessionConsumer;
        private int missedPongs;
        private boolean closeSent;

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
            if (evt == WsV2FrameCodec.HandshakeCompleteEvent.INSTANCE) {
                Channel channel = ctx.channel();
                sessionConsumer = encoded -> {
                    if (channel.isActive()) {
                        channel.eventLoop().execute(() -> {
                            if (channel.isActive()) {
                                channel.writeAndFlush(WsV2FrameCodec.encodeTextFrame(encoded));
                            }
                        });
                    }
                };
                Channel previous = activeChannel.getAndSet(channel);
                eventPushBus.setActiveSession(sessionConsumer);
                if (previous != null && previous != channel && previous.isActive()) {
                    previous.eventLoop().execute(() -> {
                        if (previous.isActive()) {
                            previous.writeAndFlush(
                                            WsV2FrameCodec.encodeCloseFrame(1000, "superseded"))
                                    .addListener(ChannelFutureListener.CLOSE);
                        }
                    });
                }
                if (logger != null) {
                    logger.log(
                            "INFO",
                            "ws_session",
                            null,
                            "connect",
                            "connected",
                            null,
                            null,
                            null);
                }
                return;
            }
            if (evt instanceof IdleStateEvent) {
                if (missedPongs >= 2) {
                    sendCloseAndDisconnect(ctx, 1001, "ping_timeout");
                } else {
                    missedPongs++;
                    ctx.writeAndFlush(WsV2FrameCodec.encodePingFrame(
                            "silian-keepalive".getBytes(StandardCharsets.UTF_8)));
                }
                return;
            }
            super.userEventTriggered(ctx, evt);
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, WsV2FrameCodec.Frame frame) {
            missedPongs = 0;
            if (frame instanceof WsV2FrameCodec.PingFrame ping) {
                ctx.writeAndFlush(WsV2FrameCodec.encodePongFrame(ping.payload()));
                return;
            }
            if (frame instanceof WsV2FrameCodec.PongFrame) {
                return;
            }
            if (frame instanceof WsV2FrameCodec.CloseFrame close) {
                int code = close.statusCode() == 1005 ? 1000 : close.statusCode();
                sendCloseAndDisconnect(ctx, code, close.reason());
                return;
            }
            if (frame instanceof WsV2FrameCodec.TextFrame textFrame) {
                handleTextFrame(ctx, textFrame.text());
            }
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            activeChannel.compareAndSet(ctx.channel(), null);
            if (sessionConsumer != null) {
                eventPushBus.clearActiveSession(sessionConsumer);
            }
            super.channelInactive(ctx);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            if (logger != null) {
                logger.log(
                        "WARN",
                        "ws_io",
                        null,
                        "frame",
                        "error",
                        null,
                        ClientLogger.errorText(cause),
                        null);
            }
            ctx.close();
        }

        private void sendCloseAndDisconnect(ChannelHandlerContext ctx, int code, String reason) {
            if (closeSent) {
                ctx.close();
                return;
            }
            closeSent = true;
            ctx.writeAndFlush(WsV2FrameCodec.encodeCloseFrame(code, reason))
                    .addListener(ChannelFutureListener.CLOSE);
        }

        private void handleTextFrame(ChannelHandlerContext ctx, String rawText) {
            final JsonObject envelope;
            try {
                envelope = JsonSupport.parseObject(rawText);
            } catch (JsonParseException exception) {
                writeResponse(
                        ctx,
                        errorEnvelope(null, "invalid_json", false, "Frame must be a strict JSON object"));
                return;
            }

            String requestId = optionalString(envelope, "id");
            if (!envelope.has("v") || !isExactInt(envelope.get("v"), PROTOCOL_VERSION)) {
                writeResponse(
                        ctx,
                        errorEnvelope(requestId, "unsupported_version", false, "Protocol version must be 2"));
                return;
            }
            String kind = optionalString(envelope, "kind");
            if (!"req".equals(kind)) {
                writeResponse(
                        ctx,
                        errorEnvelope(requestId, "invalid_kind", false, "Inbound frames must have kind='req'"));
                return;
            }
            if (requestId == null || requestId.isBlank() || requestId.length() > 128) {
                writeResponse(
                        ctx,
                        errorEnvelope(requestId, "invalid_id", false, "Request id must be a non-blank string"));
                return;
            }
            String op = optionalString(envelope, "op");
            if (op == null || op.isBlank()) {
                writeResponse(
                        ctx,
                        errorEnvelope(requestId, "invalid_op", false, "Request op is required"));
                return;
            }
            String traceId = optionalString(envelope, "trace_id");
            JsonObject payload = new JsonObject();
            if (envelope.has("payload") && !envelope.get("payload").isJsonNull()) {
                JsonElement payloadElem = envelope.get("payload");
                if (!payloadElem.isJsonObject()) {
                    writeResponse(
                            ctx,
                            errorEnvelope(requestId, "invalid_payload", false, "payload must be a JSON object"));
                    return;
                }
                payload = payloadElem.getAsJsonObject();
            }

            if ("ping".equals(op)) {
                JsonObject data = new JsonObject();
                data.addProperty("pong", true);
                data.addProperty("ts_ms", System.currentTimeMillis());
                data.addProperty("mod_version", modVersion);
                data.addProperty("run_id", runId);
                data.addProperty("server_version", serverVersion);
                writeResponse(ctx, successEnvelope(requestId, data));
                return;
            }

            final JsonObject finalPayload = payload;
            final long startedNanos = System.nanoTime();
            final Set<String> transientSecrets = new HashSet<>();

            CompletableFuture<JsonObject> work = CompletableFuture.supplyAsync(
                    () -> {
                        try {
                            return dispatchOp(op, requestId, traceId, finalPayload, transientSecrets);
                        } catch (Exception exception) {
                            throw new CompletionException(exception);
                        }
                    },
                    requestExecutor);

            CompletableFuture<JsonObject> bounded = work.orTimeout(requestTimeoutMs, TimeUnit.MILLISECONDS);
            bounded.whenComplete((data, throwable) -> {
                long durationMs = (System.nanoTime() - startedNanos) / 1_000_000L;
                final JsonObject response;
                String errorCode = null;
                if (throwable == null) {
                    response = successEnvelope(requestId, data);
                } else {
                    Throwable cause = unwrap(throwable);
                    if (cause instanceof TimeoutException) {
                        errorCode = "request_timeout";
                        response = errorEnvelope(
                                requestId,
                                "request_timeout",
                                true,
                                "Request timed out after " + requestTimeoutMs + " ms");
                    } else if (cause instanceof WsErrorException wsError) {
                        errorCode = wsError.code();
                        response = errorEnvelope(
                                requestId, wsError.code(), wsError.retryable(), wsError.getMessage());
                    } else if (cause instanceof ClientException clientException) {
                        errorCode = clientException.code();
                        response = errorEnvelope(
                                requestId,
                                clientException.code(),
                                isRetryableStatus(clientException.httpStatus(), clientException.code()),
                                clientException.getMessage());
                    } else {
                        errorCode = "internal_error";
                        response = errorEnvelope(
                                requestId, "internal_error", false, "The client request failed");
                    }
                }
                if (logger != null) {
                    JsonObject details = new JsonObject();
                    if (traceId != null) {
                        details.addProperty("trace_id", traceId);
                    }
                    if (errorCode != null) {
                        details.addProperty("error_code", errorCode);
                    }
                    logger.logWithRedactions(
                            errorCode == null ? "INFO" : "WARN",
                            "ws_req",
                            requestId,
                            op,
                            errorCode == null ? "ok" : "error",
                            durationMs,
                            errorCode,
                            details,
                            transientSecrets);
                }
                try {
                    actions.debugRecordRpc(op, errorCode == null, errorCode, durationMs);
                } catch (Throwable ignored) {
                    // Never interfere with the WS response.
                }
                writeResponse(ctx, response);
            });
        }

        private void writeResponse(ChannelHandlerContext ctx, JsonObject response) {
            if (!ctx.channel().isActive()) {
                return;
            }
            String encoded = JsonSupport.toJson(response);
            ctx.channel().eventLoop().execute(() -> {
                if (ctx.channel().isActive()) {
                    ctx.writeAndFlush(WsV2FrameCodec.encodeTextFrame(encoded));
                }
            });
        }
    }

    private JsonObject dispatchOp(
            String op,
            String requestId,
            String traceId,
            JsonObject payload,
            Set<String> transientSecrets)
            throws Exception {
        return switch (op) {
            case "query" -> handleQuery(payload);
            case "action.start" -> handleActionStart(payload, traceId != null ? traceId : requestId, transientSecrets);
            case "action.cancel" -> handleActionCancel(payload);
            default -> throw new WsErrorException("unknown_op", false, "Unsupported op: " + op);
        };
    }

    private JsonObject handleQuery(JsonObject payload) throws Exception {
        if (!QUERY_FIELDS.containsAll(payload.keySet())) {
            throw new WsErrorException("invalid_fields", false, "Unsupported field in query payload");
        }
        List<String> requestedAll = new ArrayList<>();
        List<String> statusViewNames = new ArrayList<>();
        if (payload.has("views")) {
            JsonElement element = payload.get("views");
            if (element == null || !element.isJsonArray()) {
                throw new WsErrorException("invalid_view", false, "views must be an array of view names");
            }
            Set<String> seen = new HashSet<>();
            for (JsonElement entry : element.getAsJsonArray()) {
                if (entry == null
                        || !entry.isJsonPrimitive()
                        || !entry.getAsJsonPrimitive().isString()) {
                    throw new WsErrorException("invalid_view", false, "Each view must be a string");
                }
                String view = entry.getAsString();
                if (!QUERY_VIEWS.contains(view)) {
                    throw new WsErrorException("invalid_view", false, "Unknown query view: " + view);
                }
                if (seen.add(view)) {
                    requestedAll.add(view);
                    if (STATUS_VIEW_SUBSET.contains(view)) {
                        statusViewNames.add(view);
                    }
                }
            }
            if (requestedAll.size() > StatusQuery.MAX_VIEWS) {
                throw new WsErrorException(
                        "invalid_view",
                        false,
                        "At most " + StatusQuery.MAX_VIEWS + " views are allowed");
            }
        }

        Integer screenshotMaxWidth = null;
        boolean wantScreenshot = false;
        if (payload.has("screenshot") && !payload.get("screenshot").isJsonNull()) {
            JsonElement shotElement = payload.get("screenshot");
            if (!shotElement.isJsonObject()) {
                throw new WsErrorException("invalid_fields", false, "screenshot must be an object");
            }
            JsonObject shotJson = shotElement.getAsJsonObject();
            if (!Set.of("max_width", "quality").containsAll(shotJson.keySet())) {
                throw new WsErrorException(
                        "invalid_fields", false, "screenshot accepts max_width and quality only");
            }
            wantScreenshot = true;
            if (shotJson.has("max_width") && !shotJson.get("max_width").isJsonNull()) {
                int maxWidth = integerField(shotJson, "max_width");
                if (maxWidth < 1 || maxWidth > ScreenshotCodec.MAX_TARGET_LONG_EDGE) {
                    throw new WsErrorException(
                            "invalid_field",
                            false,
                            "screenshot.max_width must be between 1 and "
                                    + ScreenshotCodec.MAX_TARGET_LONG_EDGE);
                }
                screenshotMaxWidth = maxWidth;
            }
            if (shotJson.has("quality") && !shotJson.get("quality").isJsonNull()) {
                String quality = stringField(shotJson, "quality");
                if (!"png".equalsIgnoreCase(quality)) {
                    throw new WsErrorException(
                            "invalid_field", false, "screenshot.quality must be png");
                }
            }
        }

        StatusQuery statusQuery = parseStatusQuery(payload, statusViewNames);
        JsonObject data = new JsonObject();

        if (requestedAll.contains("body")) {
            data.add("body", actions.status().toJson());
        }
        if (!statusViewNames.isEmpty()) {
            StatusViews views = actions.statusViews(statusQuery);
            JsonObject viewsJson = views.toJson(statusViewNames);
            for (var entry : viewsJson.entrySet()) {
                data.add(entry.getKey(), entry.getValue());
            }
        }
        if (requestedAll.contains("active_actions")) {
            data.add("active_actions", buildActiveActionsJson());
        }
        if (wantScreenshot) {
            ScreenshotResult shot = actions.screenshot(screenshotMaxWidth);
            JsonObject screenshotJson = new JsonObject();
            screenshotJson.addProperty("mime_type", "image/png");
            screenshotJson.addProperty("width", shot.width());
            screenshotJson.addProperty("height", shot.height());
            screenshotJson.addProperty("bytes", shot.bytes());
            screenshotJson.addProperty("sha256", shot.sha256());
            screenshotJson.addProperty("captured_at", shot.capturedAt());
            screenshotJson.addProperty("dimension", shot.dimension());
            screenshotJson.addProperty("time_of_day", shot.timeOfDay());
            screenshotJson.addProperty("yaw", shot.yaw());
            screenshotJson.addProperty("pitch", shot.pitch());
            screenshotJson.addProperty("hud_hidden", shot.hudHidden());
            screenshotJson.addProperty("data_base64", Base64.getEncoder().encodeToString(shot.png()));
            data.add("screenshot", screenshotJson);
        }
        return data;
    }

    private JsonObject buildActiveActionsJson() throws Exception {
        JsonObject active = new JsonObject();
        active.add("navigation", actions.navigationStatus().toJson());
        active.add("break", actions.breakStatus().toJson());
        active.add("place", actions.placeStatus().toJson());
        active.add("pickup", actions.pickupStatus().toJson());
        active.add("farm", actions.farmStatus().toJson());
        active.add("craft", actions.craftStatus().toJson());
        active.add("smelt", actions.smeltStatus().toJson());
        active.add("attack", actions.attackStatus().toJson());
        active.add("vehicle", actions.vehicleStatus().toJson());
        active.add("elytra", actions.elytraStatus().toJson());
        active.add("container", actions.containerStatus().toJson());
        active.add("trade", actions.tradeStatus().toJson());
        active.add("inventory_action", actions.inventoryActionStatus().toJson());
        active.add("equip", actions.equipStatus().toJson());
        active.add("use_item", actions.itemUseStatus().toJson());
        return active;
    }

    private JsonObject handleActionStart(
            JsonObject payload, String correlationId, Set<String> transientSecrets) throws Exception {
        String action = stringField(payload, "action");
        String actionId = "act-" + actionSequence.incrementAndGet();
        String effectiveCorrelation = actionId;
        actions.registerActionId(action, actionId);
        try {
            return switch (action) {
                case "chat" -> {
                    String message = stringField(payload, "message");
                    transientSecrets.add(message);
                    int length = message.codePointCount(0, message.length());
                    if (length < 1
                            || length > MAX_CHAT_CODEPOINTS
                            || message.isBlank()
                            || message.stripLeading().startsWith("/")
                            || message.codePoints().anyMatch(Character::isISOControl)) {
                        throw new WsErrorException(
                                "invalid_chat",
                                false,
                                "Chat must be 1..128 non-control chars, non-blank, and not start with '/'");
                    }
                    ClientStatus status = actions.chat(message);
                    actions.clearActionId(action, actionId);
                    yield doneActionData(actionId, status.toJson());
                }
                case "look" -> {
                    if (!payload.has("yaw_delta") && !payload.has("pitch_delta")) {
                        throw new WsErrorException(
                                "invalid_look", false, "Provide yaw_delta and/or pitch_delta");
                    }
                    double yaw = payload.has("yaw_delta") ? numberField(payload, "yaw_delta") : 0.0;
                    double pitch = payload.has("pitch_delta") ? numberField(payload, "pitch_delta") : 0.0;
                    if (!Double.isFinite(yaw)
                            || !Double.isFinite(pitch)
                            || Math.abs(yaw) > MAX_LOOK_DELTA
                            || Math.abs(pitch) > MAX_LOOK_DELTA) {
                        throw new WsErrorException(
                                "invalid_look",
                                false,
                                "Look deltas must be finite and within +/-15 degrees");
                    }
                    ClientStatus status = actions.look(yaw, pitch);
                    actions.clearActionId(action, actionId);
                    yield doneActionData(actionId, status.toJson());
                }
                case "mine_tunnel_plan" -> {
                    String direction = stringField(payload, "direction");
                    int length = integerField(payload, "length");
                    String profile = payload.has("profile")
                            ? stringField(payload, "profile")
                            : TunnelSpec.PROFILE_1X2;
                    if (!TunnelSpec.DIRECTIONS.contains(direction.toLowerCase(Locale.ROOT))) {
                        throw new WsErrorException(
                                "invalid_direction", false, "direction must be north, south, east or west");
                    }
                    if (length < TunnelSpec.MIN_LENGTH || length > TunnelSpec.MAX_LENGTH) {
                        throw new WsErrorException(
                                "invalid_length", false, "length must be between 1 and 32");
                    }
                    if (!TunnelSpec.PROFILE_1X2.equals(profile.toLowerCase(Locale.ROOT))) {
                        throw new WsErrorException("invalid_profile", false, "profile must be 1x2");
                    }
                    MineTunnelPlan plan = actions.mineTunnelPlan(new TunnelSpec(direction, length, profile));
                    actions.clearActionId(action, actionId);
                    yield doneActionData(actionId, plan.toJson());
                }
                case "disconnect" -> {
                    ClientStatus status = actions.disconnect();
                    actions.clearActionId(action, actionId);
                    yield doneActionData(actionId, status.toJson());
                }
                case "navigate" -> {
                    String kind = payload.has("kind") ? stringField(payload, "kind") : "point";
                    if (!"tree".equals(kind) && !"point".equals(kind)) {
                        throw new WsErrorException(
                                "invalid_navigation_kind", false, "kind must be tree or point");
                    }
                    int maxDistance = payload.has("max_distance") ? integerField(payload, "max_distance") : 16;
                    if (maxDistance < 4 || maxDistance > 24) {
                        throw new WsErrorException(
                                "invalid_max_distance", false, "max_distance must be between 4 and 24");
                    }
                    NavPoint point = null;
                    boolean exact = false;
                    boolean allowHomeOverride = false;
                    if ("point".equals(kind)) {
                        point = new NavPoint(
                                integerField(payload, "x"),
                                integerField(payload, "y"),
                                integerField(payload, "z"));
                        exact = optionalBoolean(payload, "exact");
                        allowHomeOverride = optionalBoolean(payload, "allow_home_override");
                    }
                    NavigationStatus nav = actions.navigate(
                            kind, maxDistance, point, effectiveCorrelation, exact, allowHomeOverride);
                    yield classifyStatus(
                            action,
                            actionId,
                            nav.state(),
                            Set.of(NavigationStatus.PLANNING, NavigationStatus.NAVIGATING),
                            nav.toJson());
                }
                case "break" -> {
                    String block = stringField(payload, "block");
                    if (!BreakController.isValidBlockId(block)) {
                        throw new WsErrorException(
                                "invalid_block", false, "block must be a namespace:path block id");
                    }
                    BreakSpec spec = new BreakSpec(
                            block,
                            integerField(payload, "x"),
                            integerField(payload, "y"),
                            integerField(payload, "z"));
                    BreakStatus status = actions.breakBlock(spec, effectiveCorrelation);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(BreakStatus.BREAKING),
                            status.toJson());
                }
                case "place" -> {
                    String block = stringField(payload, "block");
                    if (!PlaceController.isValidBlockId(block)) {
                        throw new WsErrorException(
                                "invalid_block", false, "block must be a namespace:path block id");
                    }
                    PlaceSpec spec = new PlaceSpec(
                            block,
                            integerField(payload, "x"),
                            integerField(payload, "y"),
                            integerField(payload, "z"));
                    PlaceStatus status = actions.placeBlock(spec);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(PlaceStatus.PLACING),
                            status.toJson());
                }
                case "pickup" -> {
                    String filter = payload.has("filter") && !payload.get("filter").isJsonNull()
                            ? stringField(payload, "filter")
                            : null;
                    double radius = payload.has("radius")
                            ? numberField(payload, "radius")
                            : PickupSpec.DEFAULT_RADIUS;
                    boolean walk = optionalBoolean(payload, "walk");
                    if (!PickupController.isValidFilter(filter)) {
                        throw new WsErrorException(
                                "invalid_filter", false, "filter must be a namespace:path item id");
                    }
                    if (!PickupController.isValidRadius(radius)) {
                        throw new WsErrorException(
                                "invalid_radius", false, "radius must be between 1.0 and 6.0");
                    }
                    PickupStatus status =
                            actions.pickup(new PickupSpec(filter, radius, walk), effectiveCorrelation);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(PickupStatus.PICKING),
                            status.toJson());
                }
                case "equip" -> {
                    String item = stringField(payload, "item");
                    validateItemId(item, "item");
                    EquipStatus status = actions.equip(item);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(EquipStatus.APPLYING),
                            status.toJson());
                }
                case "use_item" -> {
                    if (payload.has("slot") && payload.has("item")) {
                        throw new WsErrorException(
                                "invalid_fields", false, "slot and item are mutually exclusive");
                    }
                    Integer slot = null;
                    if (payload.has("slot") && !payload.get("slot").isJsonNull()) {
                        slot = integerField(payload, "slot");
                        if (slot < 0 || slot > 8) {
                            throw new WsErrorException("invalid_slot", false, "slot must be 0-8");
                        }
                    }
                    String item = null;
                    if (payload.has("item") && !payload.get("item").isJsonNull()) {
                        item = stringField(payload, "item");
                        validateItemId(item, "item");
                    }
                    ItemUseStatus status = actions.itemUse(slot, item, effectiveCorrelation);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(ItemUseStatus.STARTED, ItemUseStatus.EATING, ItemUseStatus.USING),
                            status.toJson());
                }
                case "follow" -> {
                    String playerName = stringField(payload, "player_name");
                    double distance = payload.has("distance") ? numberField(payload, "distance") : 3.0;
                    int durationMs = payload.has("duration_ms") ? integerField(payload, "duration_ms") : 30_000;
                    if (playerName.isBlank() || playerName.length() > 64) {
                        throw new WsErrorException(
                                "invalid_follow_target", false, "player_name must be a name or UUID");
                    }
                    if (!Double.isFinite(distance) || distance < 2.0 || distance > 8.0) {
                        throw new WsErrorException(
                                "invalid_follow_distance",
                                false,
                                "Follow distance must be between 2 and 8 blocks");
                    }
                    if (durationMs < 1000 || durationMs > 120_000) {
                        throw new WsErrorException(
                                "invalid_follow_duration",
                                false,
                                "duration_ms must be between 1000 and 120000");
                    }
                    ClientStatus status =
                            actions.follow(playerName, distance, durationMs, effectiveCorrelation);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.followState(),
                            Set.of("following"),
                            status.toJson());
                }
                case "craft" -> {
                    String item = stringField(payload, "item");
                    validateItemId(item, "item");
                    int count = payload.has("count") ? integerField(payload, "count") : 1;
                    if (count < 1 || count > 64) {
                        throw new WsErrorException(
                                "invalid_count", false, "count must be between 1 and 64");
                    }
                    String station = payload.has("station") ? stringField(payload, "station") : "auto";
                    if (!Set.of("auto", "inventory", "table").contains(station)) {
                        throw new WsErrorException(
                                "invalid_station", false, "station must be auto, inventory or table");
                    }
                    CraftStatus status = actions.craft(item, count, station, effectiveCorrelation);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(
                                    CraftStatus.PREPARING,
                                    CraftStatus.OPENING,
                                    CraftStatus.PLACING_RECIPE,
                                    CraftStatus.CRAFTING,
                                    CraftStatus.CLOSING),
                            status.toJson());
                }
                case "smelt" -> {
                    String item = stringField(payload, "item");
                    validateItemId(item, "item");
                    int count = payload.has("count") ? integerField(payload, "count") : 1;
                    if (count < 1 || count > 64) {
                        throw new WsErrorException(
                                "invalid_count", false, "count must be between 1 and 64");
                    }
                    String fuel = payload.has("fuel")
                            ? stringField(payload, "fuel")
                            : SmeltController.DEFAULT_FUEL;
                    validateItemId(fuel, "fuel");
                    SmeltStatus status = actions.smelt(item, count, fuel, effectiveCorrelation);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(
                                    SmeltStatus.OPENING,
                                    SmeltStatus.INSERTING,
                                    SmeltStatus.SMELTING,
                                    SmeltStatus.COLLECTING,
                                    SmeltStatus.CLOSING),
                            status.toJson());
                }
                case "farm" -> handleFarmAction(actionId, payload, effectiveCorrelation);
                case "trade" -> handleTradeAction(actionId, payload, effectiveCorrelation);
                case "container" -> handleContainerAction(actionId, payload, effectiveCorrelation);
                case "vehicle" -> handleVehicleAction(actionId, payload, effectiveCorrelation);
                case "elytra" -> handleElytraAction(actionId, payload, effectiveCorrelation);
                case "attack" -> {
                    CombatSpec spec = parseCombatSpec(payload);
                    CombatStatus status = actions.attack(spec, effectiveCorrelation);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(CombatStatus.STARTING, CombatStatus.FIGHTING, CombatStatus.RETREATING),
                            status.toJson());
                }
                case "world_open" -> {
                    String requestedWorld = null;
                    if (payload.has("world") && !payload.get("world").isJsonNull()) {
                        requestedWorld = stringField(payload, "world");
                        if (requestedWorld.isBlank()
                                || requestedWorld.length() > WorldIds.MAX_LENGTH
                                || requestedWorld.chars().anyMatch(Character::isISOControl)) {
                            throw new WsErrorException(
                                    "invalid_world",
                                    false,
                                    "world must be a non-empty alias or world id");
                        }
                    }
                    WorldStatus status = actions.openWorld(requestedWorld);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(WorldStatus.OPENING, WorldStatus.WAITING_PLAYER),
                            status.toJson());
                }
                case "connect" -> {
                    String host = stringField(payload, "host");
                    int port = integerField(payload, "port");
                    if (!LocalPlayerController.ALLOWED_HOST.equals(host)
                            || port != LocalPlayerController.ALLOWED_PORT) {
                        throw new WsErrorException(
                                "server_not_allowed",
                                false,
                                "Requested server host/port is not in the allowlist");
                    }
                    ClientStatus status = actions.connect(host, port, effectiveCorrelation);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.connectionState(),
                            Set.of("connecting"),
                            status.toJson());
                }
                case "move" -> {
                    String direction = stringField(payload, "direction");
                    int durationMs = integerField(payload, "duration_ms");
                    ManualMovementController.validateDirection(direction);
                    ManualMovementController.validateDuration(durationMs);
                    MovementStatus status = actions.move(direction, durationMs);
                    yield classifyStatus(
                            action,
                            actionId,
                            status.state(),
                            Set.of(MovementStatus.MOVING),
                            status.toJson());
                }
                case "inventory_action" -> handleInventoryAction(actionId, payload);
                default -> throw new WsErrorException(
                        "unknown_action", false, "Unsupported action: " + action);
            };
        } catch (Throwable throwable) {
            actions.clearActionId(action, actionId);
            if (throwable instanceof Exception exception) {
                throw exception;
            }
            throw new RuntimeException(throwable);
        }
    }

    private JsonObject handleFarmAction(String actionId, JsonObject payload, String correlationId)
            throws Exception {
        String mode = subActionMode(payload);
        return switch (mode) {
            case "plant" -> {
                String seed = stringField(payload, "seed");
                if (seed.length() > FarmController.MAX_ITEM_ID_LENGTH
                        || !FarmController.ITEM_ID.matcher(seed).matches()) {
                    throw new WsErrorException("invalid_seed", false, "seed must be a namespace:path item id");
                }
                FarmStatus status = actions.farmPlant(
                        seed,
                        integerField(payload, "x"),
                        integerField(payload, "y"),
                        integerField(payload, "z"));
                actions.clearActionId("farm", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "harvest" -> {
                FarmStatus status = actions.farmHarvest(
                        integerField(payload, "x"),
                        integerField(payload, "y"),
                        integerField(payload, "z"));
                yield classifyStatus(
                        "farm", actionId, status.state(), Set.of(FarmStatus.BREAKING), status.toJson());
            }
            case "bonemeal" -> {
                FarmStatus status = actions.farmBonemeal(
                        integerField(payload, "x"),
                        integerField(payload, "y"),
                        integerField(payload, "z"));
                actions.clearActionId("farm", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "till" -> {
                String hoe = stringField(payload, "hoe");
                if (hoe.length() > FarmController.MAX_ITEM_ID_LENGTH
                        || !FarmController.ITEM_ID.matcher(hoe).matches()) {
                    throw new WsErrorException("invalid_item", false, "hoe must be a namespace:path item id");
                }
                FarmStatus status = actions.farmTill(
                        hoe,
                        integerField(payload, "x"),
                        integerField(payload, "y"),
                        integerField(payload, "z"));
                actions.clearActionId("farm", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "feed" -> {
                int entityId = integerField(payload, "entity_id");
                if (entityId <= 0) {
                    throw new WsErrorException("invalid_entity", false, "entity_id must be positive");
                }
                String item = stringField(payload, "item");
                if (item.length() > FarmController.MAX_ITEM_ID_LENGTH
                        || !FarmController.ITEM_ID.matcher(item).matches()) {
                    throw new WsErrorException("invalid_item", false, "item must be a namespace:path item id");
                }
                FarmStatus status = actions.farmFeed(entityId, item);
                actions.clearActionId("farm", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "stop" -> {
                FarmStatus status = actions.farmStop(correlationId);
                actions.clearActionId("farm", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            default -> throw new WsErrorException(
                    "invalid_mode", false, "farm mode must be plant, harvest, bonemeal, till, feed or stop");
        };
    }

    private JsonObject handleTradeAction(String actionId, JsonObject payload, String correlationId)
            throws Exception {
        String mode = subActionMode(payload);
        return switch (mode) {
            case "open" -> {
                Integer entityId = null;
                if (payload.has("entity_id") && !payload.get("entity_id").isJsonNull()) {
                    entityId = integerField(payload, "entity_id");
                    if (entityId < 0) {
                        throw new WsErrorException("invalid_entity", false, "entity_id must be >= 0");
                    }
                }
                double radius = payload.has("radius")
                        ? numberField(payload, "radius")
                        : TradeController.DEFAULT_OPEN_RADIUS;
                if (!TradeController.isValidOpenRadius(radius)) {
                    throw new WsErrorException("invalid_radius", false, "radius must be between 1.0 and 6.0");
                }
                TradeStatus status = actions.tradeOpen(entityId, radius, correlationId);
                yield classifyStatus(
                        "trade",
                        actionId,
                        status.state(),
                        Set.of(TradeStatus.OPENING, TradeStatus.APPLYING),
                        status.toJson());
            }
            case "select" -> {
                int offer = integerField(payload, "offer");
                if (offer < 0 || offer >= TradeController.MAX_OFFERS) {
                    throw new WsErrorException("invalid_offer", false, "offer is out of bounds");
                }
                TradeStatus status = actions.tradeSelect(offer, correlationId);
                actions.clearActionId("trade", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "trade" -> {
                Integer offer = null;
                if (payload.has("offer") && !payload.get("offer").isJsonNull()) {
                    offer = integerField(payload, "offer");
                    if (offer < 0 || offer >= TradeController.MAX_OFFERS) {
                        throw new WsErrorException("invalid_offer", false, "offer is out of bounds");
                    }
                }
                TradeStatus status = actions.trade(offer, correlationId);
                yield classifyStatus(
                        "trade",
                        actionId,
                        status.state(),
                        Set.of(TradeStatus.OPENING, TradeStatus.APPLYING),
                        status.toJson());
            }
            case "close" -> {
                TradeStatus status = actions.tradeClose(correlationId);
                actions.clearActionId("trade", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            default -> throw new WsErrorException(
                    "invalid_mode", false, "trade mode must be open, select, trade or close");
        };
    }

    private JsonObject handleContainerAction(String actionId, JsonObject payload, String correlationId)
            throws Exception {
        String mode = subActionMode(payload);
        return switch (mode) {
            case "open" -> {
                String block = null;
                if (payload.has("block") && !payload.get("block").isJsonNull()) {
                    block = stringField(payload, "block");
                    if (!ContainerCatalog.isSupported(block)) {
                        throw new WsErrorException(
                                "invalid_block", false, "block must be a supported container block id");
                    }
                }
                boolean hasX = payload.has("x") && !payload.get("x").isJsonNull();
                boolean hasY = payload.has("y") && !payload.get("y").isJsonNull();
                boolean hasZ = payload.has("z") && !payload.get("z").isJsonNull();
                if (hasX != hasY || hasY != hasZ) {
                    throw new WsErrorException("invalid_fields", false, "x, y and z must be given together");
                }
                Integer x = hasX ? integerField(payload, "x") : null;
                Integer y = hasY ? integerField(payload, "y") : null;
                Integer z = hasZ ? integerField(payload, "z") : null;
                ContainerStatus status = actions.containerOpen(block, x, y, z, correlationId);
                yield classifyStatus(
                        "container",
                        actionId,
                        status.state(),
                        Set.of(ContainerStatus.OPENING, ContainerStatus.APPLYING),
                        status.toJson());
            }
            case "close" -> {
                ContainerStatus status = actions.containerClose(correlationId);
                actions.clearActionId("container", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "stop" -> {
                ContainerStatus status = actions.containerStop(correlationId);
                actions.clearActionId("container", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "click" -> {
                int slot = integerField(payload, "slot");
                int button = payload.has("button") ? integerField(payload, "button") : 0;
                if (slot < 0) {
                    throw new WsErrorException("invalid_slot", false, "slot must be >= 0");
                }
                if (button != 0 && button != 1) {
                    throw new WsErrorException("invalid_button", false, "button must be 0 or 1");
                }
                ContainerStatus status = actions.containerClick(slot, button, correlationId);
                actions.clearActionId("container", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "shift_click" -> {
                int slot = integerField(payload, "slot");
                if (slot < 0) {
                    throw new WsErrorException("invalid_slot", false, "slot must be >= 0");
                }
                ContainerStatus status = actions.containerShiftClick(slot, correlationId);
                actions.clearActionId("container", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "deposit", "withdraw", "transfer" -> {
                String item = stringField(payload, "item");
                validateItemId(item, "item");
                Integer count = payload.has("count") && !payload.get("count").isJsonNull()
                        ? integerField(payload, "count")
                        : null;
                if (count != null && (count < 0 || count > ContainerPlanner.MAX_COUNT)) {
                    throw new WsErrorException("invalid_count", false, "count is out of bounds");
                }
                String src;
                String dst;
                if ("deposit".equals(mode)) {
                    src = "inventory";
                    dst = "container";
                } else if ("withdraw".equals(mode)) {
                    src = "container";
                    dst = "inventory";
                } else {
                    src = stringField(payload, "src");
                    dst = stringField(payload, "dst");
                }
                if (ContainerPlanner.Range.parse(src) == null || ContainerPlanner.Range.parse(dst) == null) {
                    throw new WsErrorException(
                            "invalid_range", false, "src/dst must be container, inventory or hotbar");
                }
                ContainerStatus status = actions.containerTransfer(item, count, src, dst, correlationId);
                yield classifyStatus(
                        "container",
                        actionId,
                        status.state(),
                        Set.of(ContainerStatus.OPENING, ContainerStatus.APPLYING),
                        status.toJson());
            }
            default -> throw new WsErrorException(
                    "invalid_mode",
                    false,
                    "container mode must be open, close, stop, click, shift_click, deposit, withdraw or transfer");
        };
    }

    private JsonObject handleVehicleAction(String actionId, JsonObject payload, String correlationId)
            throws Exception {
        String mode = subActionMode(payload);
        return switch (mode) {
            case "mount" -> {
                int entityId = integerField(payload, "entity_id");
                if (entityId < 0) {
                    throw new WsErrorException("invalid_entity_id", false, "entity_id must be >= 0");
                }
                String type = null;
                if (payload.has("type") && !payload.get("type").isJsonNull()) {
                    type = stringField(payload, "type");
                    if (!VehicleCatalog.isSupportedType(type)) {
                        throw new WsErrorException("invalid_type", false, "Unsupported vehicle type");
                    }
                }
                double radius = payload.has("radius")
                        ? numberField(payload, "radius")
                        : StatusQuery.Vehicle.DEFAULT_RADIUS;
                if (!Double.isFinite(radius)
                        || radius < StatusQuery.Vehicle.MIN_RADIUS
                        || radius > StatusQuery.Vehicle.MAX_RADIUS) {
                    throw new WsErrorException("invalid_radius", false, "radius must be between 1.0 and 16.0");
                }
                VehicleStatus status = actions.vehicleMount(entityId, type, radius, correlationId);
                yield classifyStatus(
                        "vehicle",
                        actionId,
                        status.state(),
                        Set.of(VehicleStatus.MOUNTING),
                        status.toJson());
            }
            case "dismount" -> {
                VehicleStatus status = actions.vehicleDismount(correlationId);
                yield classifyStatus(
                        "vehicle",
                        actionId,
                        status.state(),
                        Set.of(VehicleStatus.DISMOUNTING),
                        status.toJson());
            }
            case "control" -> {
                VehicleControlSpec spec = new VehicleControlSpec(
                        optionalBoolean(payload, "forward"),
                        optionalBoolean(payload, "back"),
                        optionalBoolean(payload, "left"),
                        optionalBoolean(payload, "right"),
                        optionalBoolean(payload, "jump"),
                        integerField(payload, "duration_ms"));
                spec.validate();
                VehicleStatus status = actions.vehicleControl(spec, correlationId);
                boolean active = status.controls() != null && status.controls().active();
                if (active) {
                    yield runningActionData(actionId);
                }
                actions.clearActionId("vehicle", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            case "stop" -> {
                VehicleStatus status = actions.vehicleStop(correlationId);
                actions.clearActionId("vehicle", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            default -> throw new WsErrorException(
                    "invalid_mode", false, "vehicle mode must be mount, dismount, control or stop");
        };
    }

    private JsonObject handleElytraAction(String actionId, JsonObject payload, String correlationId)
            throws Exception {
        String mode = subActionMode(payload);
        return switch (mode) {
            case "equip" -> {
                ElytraStatus status = actions.elytraEquip(correlationId);
                yield classifyStatus(
                        "elytra",
                        actionId,
                        status.state(),
                        Set.of(ElytraStatus.EQUIPPING),
                        status.toJson());
            }
            case "takeoff" -> {
                boolean boost = optionalBoolean(payload, "boost");
                ElytraStatus status = actions.elytraTakeoff(boost, correlationId);
                yield classifyStatus(
                        "elytra",
                        actionId,
                        status.state(),
                        Set.of(ElytraStatus.TAKING_OFF, ElytraStatus.GLIDING, ElytraStatus.BOOSTING),
                        status.toJson());
            }
            case "glide" -> {
                Float pitch = payload.has("pitch") && !payload.get("pitch").isJsonNull()
                        ? (float) numberField(payload, "pitch")
                        : null;
                Float yawDelta = payload.has("yaw_delta") && !payload.get("yaw_delta").isJsonNull()
                        ? (float) numberField(payload, "yaw_delta")
                        : null;
                int durationMs = integerField(payload, "duration_ms");
                ElytraGlideSpec spec = new ElytraGlideSpec(pitch, yawDelta, durationMs);
                spec.validate();
                ElytraStatus status = actions.elytraGlide(spec, correlationId);
                yield classifyStatus(
                        "elytra",
                        actionId,
                        status.state(),
                        Set.of(ElytraStatus.GLIDING),
                        status.toJson());
            }
            case "boost" -> {
                ElytraStatus status = actions.elytraBoost(correlationId);
                yield classifyStatus(
                        "elytra",
                        actionId,
                        status.state(),
                        Set.of(ElytraStatus.BOOSTING, ElytraStatus.GLIDING),
                        status.toJson());
            }
            case "land" -> {
                int durationMs = payload.has("duration_ms")
                        ? integerField(payload, "duration_ms")
                        : ElytraLandSpec.DEFAULT_DURATION_MS;
                ElytraLandSpec spec = new ElytraLandSpec(durationMs);
                spec.validate();
                ElytraStatus status = actions.elytraLand(spec, correlationId);
                yield classifyStatus(
                        "elytra",
                        actionId,
                        status.state(),
                        Set.of(ElytraStatus.LANDING),
                        status.toJson());
            }
            case "stop" -> {
                ElytraStatus status = actions.elytraStop(correlationId);
                actions.clearActionId("elytra", actionId);
                yield doneActionData(actionId, status.toJson());
            }
            default -> throw new WsErrorException(
                    "invalid_mode", false, "elytra mode must be equip, takeoff, glide, boost, land or stop");
        };
    }

    private JsonObject handleInventoryAction(String actionId, JsonObject payload) throws Exception {
        String mode = subActionMode(payload);
        return switch (mode) {
            case "move" -> {
                int fromSlot = integerField(payload, "from_slot");
                int toSlot = integerField(payload, "to_slot");
                Integer count = payload.has("count") && !payload.get("count").isJsonNull()
                        ? integerField(payload, "count")
                        : null;
                if (!InventoryActionPlanner.isMovableSlot(fromSlot)
                        || !InventoryActionPlanner.isMovableSlot(toSlot)) {
                    throw new WsErrorException("invalid_slot", false, "Slots must be between 0 and 35");
                }
                if (fromSlot == toSlot) {
                    throw new WsErrorException("same_slot", false, "from_slot and to_slot must differ");
                }
                if (count != null && (count < 1 || count > InventoryActionPlanner.MAX_COUNT)) {
                    throw new WsErrorException("invalid_count", false, "count must be between 1 and 64");
                }
                InventoryActionStatus status = actions.moveInventory(fromSlot, toSlot, count);
                yield classifyStatus(
                        "inventory_action",
                        actionId,
                        status.state(),
                        Set.of(InventoryActionStatus.APPLYING),
                        status.toJson());
            }
            case "drop" -> {
                int slot = integerField(payload, "slot");
                Integer count = payload.has("count") && !payload.get("count").isJsonNull()
                        ? integerField(payload, "count")
                        : null;
                if (!InventoryActionPlanner.isMovableSlot(slot)) {
                    throw new WsErrorException("invalid_slot", false, "slot must be between 0 and 35");
                }
                if (count != null && (count < 0 || count > InventoryActionPlanner.MAX_COUNT)) {
                    throw new WsErrorException("invalid_count", false, "count must be between 0 and 64");
                }
                InventoryActionStatus status = actions.dropInventory(slot, count);
                yield classifyStatus(
                        "inventory_action",
                        actionId,
                        status.state(),
                        Set.of(InventoryActionStatus.APPLYING),
                        status.toJson());
            }
            default -> throw new WsErrorException(
                    "invalid_mode", false, "inventory_action mode must be move or drop");
        };
    }

    private JsonObject handleActionCancel(JsonObject payload) throws Exception {
        if (!Set.of("action_id", "all", "preserve_local_autonomy").containsAll(payload.keySet())) {
            throw new WsErrorException(
                    "invalid_fields",
                    false,
                    "action.cancel accepts action_id, all and preserve_local_autonomy only");
        }
        String actionId = payload.has("action_id") && !payload.get("action_id").isJsonNull()
                ? stringField(payload, "action_id")
                : null;
        boolean all = optionalBoolean(payload, "all");
        boolean preserveLocalAutonomy = payload.has("preserve_local_autonomy")
                && !payload.get("preserve_local_autonomy").isJsonNull()
                && booleanField(payload, "preserve_local_autonomy");
        if (actionId == null && !all) {
            throw new WsErrorException(
                    "invalid_fields", false, "action.cancel requires action_id or all=true");
        }
        actions.cancelActions(actionId, all, preserveLocalAutonomy);
        JsonObject data = new JsonObject();
        data.addProperty("cancelled", true);
        data.addProperty("preserve_local_autonomy", preserveLocalAutonomy);
        if (actionId != null) {
            data.addProperty("action_id", actionId);
        }
        return data;
    }

    private JsonObject classifyStatus(
            String action,
            String actionId,
            String currentState,
            Set<String> runningStates,
            JsonObject summary) {
        if (currentState != null && runningStates.contains(currentState)) {
            return runningActionData(actionId);
        }
        actions.clearActionId(action, actionId);
        return doneActionData(actionId, summary);
    }

    private static JsonObject runningActionData(String actionId) {
        JsonObject data = new JsonObject();
        data.addProperty("action_id", actionId);
        data.addProperty("state", "running");
        return data;
    }

    private static JsonObject doneActionData(String actionId, JsonObject summary) {
        JsonObject data = new JsonObject();
        data.addProperty("action_id", actionId);
        data.addProperty("state", "done");
        data.add("summary", summary == null ? new JsonObject() : summary);
        return data;
    }

    private static String subActionMode(JsonObject payload) throws WsErrorException {
        if (payload.has("mode")) {
            return stringField(payload, "mode");
        }
        if (payload.has("sub_action")) {
            return stringField(payload, "sub_action");
        }
        throw new WsErrorException("invalid_fields", false, "mode is required");
    }

    private static StatusQuery parseStatusQuery(JsonObject request, List<String> views)
            throws WsErrorException {
        int sceneRadius = StatusQuery.DEFAULT_SCENE_RADIUS;
        if (request.has("scene_radius")) {
            if (!views.contains("scene")) {
                throw new WsErrorException("invalid_fields", false, "scene_radius requires the scene view");
            }
            sceneRadius = integerField(request, "scene_radius");
            if (sceneRadius < SceneProbe.MIN_RADIUS || sceneRadius > SceneProbe.MAX_RADIUS) {
                throw new WsErrorException("invalid_radius", false, "scene_radius must be between 8 and 24");
            }
        }

        StatusQuery.Reach reach = null;
        if (request.has("reach")) {
            if (!views.contains("reach")) {
                throw new WsErrorException("invalid_fields", false, "reach requires the reach view");
            }
            JsonObject reachJson = objectField(request, "reach");
            boolean hasBlock = reachJson.has("block");
            boolean hasTargets = reachJson.has("targets");
            if (hasBlock && hasTargets) {
                throw new WsErrorException(
                        "invalid_fields", false, "reach accepts either block/x/y/z or targets, not both");
            }
            boolean checkReturn = optionalBoolean(reachJson, "check_return");
            if (hasTargets) {
                JsonArray targetsArray = arrayField(reachJson, "targets");
                if (targetsArray.isEmpty() || targetsArray.size() > StatusQuery.Reach.MAX_TARGETS) {
                    throw new WsErrorException(
                            "invalid_field", false, "targets accepts between 1 and 8 block ids");
                }
                List<String> targets = new ArrayList<>();
                for (JsonElement value : targetsArray) {
                    if (value == null
                            || !value.isJsonPrimitive()
                            || !value.getAsJsonPrimitive().isString()) {
                        throw new WsErrorException(
                                "invalid_fields", false, "targets must contain block id strings");
                    }
                    String targetId = value.getAsString();
                    if (!BreakController.isValidBlockId(targetId)) {
                        throw new WsErrorException(
                                "invalid_block", false, "targets entries must be namespace:path block ids");
                    }
                    if (!targets.contains(targetId)) {
                        targets.add(targetId);
                    }
                }
                int maxCandidates = reachJson.has("max_candidates")
                        ? integerField(reachJson, "max_candidates")
                        : StatusQuery.Reach.DEFAULT_MAX_CANDIDATES;
                if (maxCandidates < 1 || maxCandidates > StatusQuery.Reach.MAX_CANDIDATES) {
                    throw new WsErrorException(
                            "invalid_field", false, "max_candidates must be between 1 and 8");
                }
                String direction = null;
                if (reachJson.has("direction") && !reachJson.get("direction").isJsonNull()) {
                    direction = stringField(reachJson, "direction");
                    if (!ReachCandidatesPlanner.isValidDirection(direction)) {
                        throw new WsErrorException(
                                "invalid_direction", false, "direction must be front, back, left or right");
                    }
                }
                double maxWalk = reachJson.has("max_walk")
                        ? numberField(reachJson, "max_walk")
                        : StatusQuery.Reach.DEFAULT_MAX_WALK;
                if (maxWalk < StatusQuery.Reach.MIN_MAX_WALK || maxWalk > StatusQuery.Reach.MAX_MAX_WALK) {
                    throw new WsErrorException("invalid_field", false, "max_walk must be between 1 and 64");
                }
                reach = StatusQuery.Reach.targets(targets, maxCandidates, checkReturn, direction, maxWalk);
            } else {
                String block = stringField(reachJson, "block");
                if (!BreakController.isValidBlockId(block)) {
                    throw new WsErrorException(
                            "invalid_block", false, "block must be a namespace:path block id");
                }
                reach = StatusQuery.Reach.single(
                        block,
                        integerField(reachJson, "x"),
                        integerField(reachJson, "y"),
                        integerField(reachJson, "z"),
                        checkReturn);
            }
        }
        if (views.contains("reach") && reach == null) {
            throw new WsErrorException("invalid_fields", false, "views.reach requires reach");
        }

        StatusQuery.Drops drops = null;
        if (request.has("drops")) {
            if (!views.contains("drops")) {
                throw new WsErrorException("invalid_fields", false, "drops requires the drops view");
            }
            JsonObject dropsJson = objectField(request, "drops");
            double radius = dropsJson.has("radius")
                    ? numberField(dropsJson, "radius")
                    : StatusQuery.Drops.DEFAULT_RADIUS;
            if (!PickupController.isValidRadius(radius)) {
                throw new WsErrorException("invalid_radius", false, "radius must be between 1.0 and 6.0");
            }
            boolean checkReturn = optionalBoolean(dropsJson, "check_return");
            List<String> filter = parseItemFilter(dropsJson);
            drops = new StatusQuery.Drops(radius, filter, checkReturn);
        }

        StatusQuery.Stand stand = null;
        if (request.has("stand")) {
            if (!views.contains("stand")) {
                throw new WsErrorException("invalid_fields", false, "stand requires the stand view");
            }
            JsonObject standJson = objectField(request, "stand");
            int maxDistance = standJson.has("max_distance")
                    ? integerField(standJson, "max_distance")
                    : StandFinder.DEFAULT_DISTANCE;
            if (maxDistance < StandFinder.MIN_DISTANCE || maxDistance > StandFinder.MAX_DISTANCE) {
                throw new WsErrorException("invalid_field", false, "max_distance must be between 1 and 16");
            }
            stand = new StatusQuery.Stand(
                    integerField(standJson, "x"),
                    integerField(standJson, "y"),
                    integerField(standJson, "z"),
                    maxDistance,
                    optionalBoolean(standJson, "check_return"));
        }
        if (views.contains("stand") && stand == null) {
            throw new WsErrorException("invalid_fields", false, "views.stand requires stand");
        }

        StatusQuery.Stations stations = null;
        if (request.has("stations")) {
            if (!views.contains("stations")) {
                throw new WsErrorException("invalid_fields", false, "stations requires the stations view");
            }
            JsonObject stationsJson = objectField(request, "stations");
            double radius = stationsJson.has("radius")
                    ? numberField(stationsJson, "radius")
                    : StatusQuery.Stations.DEFAULT_RADIUS;
            if (!Double.isFinite(radius)
                    || radius < StatusQuery.Stations.MIN_RADIUS
                    || radius > StatusQuery.Stations.MAX_RADIUS) {
                throw new WsErrorException("invalid_radius", false, "radius must be between 1.0 and 16.0");
            }
            List<String> types = null;
            if (stationsJson.has("types") && !stationsJson.get("types").isJsonNull()) {
                JsonArray arr = arrayField(stationsJson, "types");
                if (arr.isEmpty() || arr.size() > StatusQuery.Stations.MAX_TYPES) {
                    throw new WsErrorException(
                            "invalid_types", false, "types accepts between 1 and 8 station block ids");
                }
                types = new ArrayList<>();
                for (JsonElement entry : arr) {
                    if (entry == null
                            || !entry.isJsonPrimitive()
                            || !entry.getAsJsonPrimitive().isString()) {
                        throw new WsErrorException(
                                "invalid_types", false, "types entries must be strings");
                    }
                    String id = entry.getAsString();
                    if (!StationCatalog.isSupported(id)) {
                        throw new WsErrorException(
                                "invalid_type", false, "Unsupported station block id: " + id);
                    }
                    if (!types.contains(id)) {
                        types.add(id);
                    }
                }
            }
            stations = new StatusQuery.Stations(radius, types, optionalBoolean(stationsJson, "check_return"));
        } else if (views.contains("stations")) {
            stations = new StatusQuery.Stations();
        }

        StatusQuery.Place place = null;
        if (request.has("place")) {
            if (!views.contains("place")) {
                throw new WsErrorException("invalid_fields", false, "place requires the place view");
            }
            JsonObject placeJson = objectField(request, "place");
            String block = stringField(placeJson, "block");
            if (!PlaceController.isValidBlockId(block)) {
                throw new WsErrorException(
                        "invalid_block", false, "block must be a namespace:path block id");
            }
            String direction = stringField(placeJson, "direction");
            if (!ReachCandidatesPlanner.isValidDirection(direction)) {
                throw new WsErrorException(
                        "invalid_direction", false, "direction must be front, back, left or right");
            }
            int maxCandidates = placeJson.has("max_candidates")
                    ? integerField(placeJson, "max_candidates")
                    : StatusQuery.Place.DEFAULT_MAX_CANDIDATES;
            if (maxCandidates < StatusQuery.Place.MIN_CANDIDATES
                    || maxCandidates > StatusQuery.Place.MAX_CANDIDATES) {
                throw new WsErrorException(
                        "invalid_max_candidates", false, "max_candidates must be between 1 and 8");
            }
            place = new StatusQuery.Place(block, direction, maxCandidates);
        }
        if (views.contains("place") && place == null) {
            throw new WsErrorException("invalid_fields", false, "views.place requires place");
        }

        StatusQuery.PickupCandidates pickupCandidates = null;
        if (request.has("pickup_candidates")) {
            if (!views.contains("pickup_candidates")) {
                throw new WsErrorException(
                        "invalid_fields", false, "pickup_candidates requires the pickup_candidates view");
            }
            JsonObject pickupJson = objectField(request, "pickup_candidates");
            double radius = pickupJson.has("radius")
                    ? numberField(pickupJson, "radius")
                    : StatusQuery.PickupCandidates.DEFAULT_RADIUS;
            if (!PickupController.isValidRadius(radius)) {
                throw new WsErrorException("invalid_radius", false, "radius must be between 1.0 and 6.0");
            }
            pickupCandidates = new StatusQuery.PickupCandidates(radius, parseItemFilter(pickupJson));
        } else if (views.contains("pickup_candidates")) {
            pickupCandidates = new StatusQuery.PickupCandidates(StatusQuery.PickupCandidates.DEFAULT_RADIUS);
        }

        StatusQuery.Farm farm = null;
        if (request.has("farm")) {
            if (!views.contains("farm")) {
                throw new WsErrorException("invalid_fields", false, "farm requires the farm view");
            }
            JsonObject farmJson = objectField(request, "farm");
            double radius = farmJson.has("radius")
                    ? numberField(farmJson, "radius")
                    : StatusQuery.Farm.DEFAULT_RADIUS;
            if (!Double.isFinite(radius)
                    || radius < StatusQuery.Farm.MIN_RADIUS
                    || radius > StatusQuery.Farm.MAX_RADIUS) {
                throw new WsErrorException("invalid_radius", false, "radius must be between 2.0 and 8.0");
            }
            farm = new StatusQuery.Farm(radius);
        } else if (views.contains("farm")) {
            farm = new StatusQuery.Farm();
        }

        StatusQuery.Ores ores = null;
        if (request.has("ores")) {
            if (!views.contains("ores")) {
                throw new WsErrorException("invalid_fields", false, "ores requires the ores view");
            }
            JsonObject oresJson = objectField(request, "ores");
            double radius = oresJson.has("radius")
                    ? numberField(oresJson, "radius")
                    : StatusQuery.Ores.DEFAULT_RADIUS;
            if (!Double.isFinite(radius)
                    || radius < StatusQuery.Ores.MIN_RADIUS
                    || radius > StatusQuery.Ores.MAX_RADIUS) {
                throw new WsErrorException("invalid_radius", false, "radius must be between 1.0 and 16.0");
            }
            int height = oresJson.has("height")
                    ? integerField(oresJson, "height")
                    : StatusQuery.Ores.DEFAULT_HEIGHT;
            if (height < StatusQuery.Ores.MIN_HEIGHT || height > StatusQuery.Ores.MAX_HEIGHT) {
                throw new WsErrorException("invalid_height", false, "height must be between 1 and 16");
            }
            int limit = oresJson.has("limit")
                    ? integerField(oresJson, "limit")
                    : StatusQuery.Ores.DEFAULT_LIMIT;
            if (limit < StatusQuery.Ores.MIN_LIMIT || limit > StatusQuery.Ores.MAX_LIMIT) {
                throw new WsErrorException("invalid_limit", false, "limit must be between 1 and 32");
            }
            List<String> selectors = null;
            if (oresJson.has("ores") && !oresJson.get("ores").isJsonNull()) {
                JsonArray arr = arrayField(oresJson, "ores");
                if (arr.size() > StatusQuery.Ores.MAX_ORES) {
                    throw new WsErrorException("invalid_ores", false, "ores accepts at most 16 selectors");
                }
                selectors = new ArrayList<>();
                for (JsonElement value : arr) {
                    String sel = value != null
                                    && value.isJsonPrimitive()
                                    && value.getAsJsonPrimitive().isString()
                            ? value.getAsString()
                            : null;
                    if (sel == null || !MinecraftOreCatalog.isValidSelector(sel)) {
                        throw new WsErrorException(
                                "invalid_ores", false, "Invalid ore selector");
                    }
                    if (!selectors.contains(sel)) {
                        selectors.add(sel);
                    }
                }
            }
            ores = new StatusQuery.Ores(
                    radius, height, selectors, limit, optionalBoolean(oresJson, "check_return"));
        } else if (views.contains("ores")) {
            ores = new StatusQuery.Ores();
        }

        StatusQuery.Landmark landmark = null;
        if (request.has("landmark")) {
            if (!views.contains("landmark")) {
                throw new WsErrorException("invalid_fields", false, "landmark requires the landmark view");
            }
            JsonObject landmarkJson = objectField(request, "landmark");
            double radius = landmarkJson.has("radius")
                    ? numberField(landmarkJson, "radius")
                    : StatusQuery.Landmark.DEFAULT_RADIUS;
            if (!Double.isFinite(radius)
                    || radius < StatusQuery.Landmark.MIN_RADIUS
                    || radius > StatusQuery.Landmark.MAX_RADIUS) {
                throw new WsErrorException("invalid_radius", false, "radius must be between 8.0 and 64.0");
            }
            int max = landmarkJson.has("max")
                    ? integerField(landmarkJson, "max")
                    : StatusQuery.Landmark.DEFAULT_MAX;
            if (max < StatusQuery.Landmark.MIN_MAX || max > StatusQuery.Landmark.MAX_MAX) {
                throw new WsErrorException("invalid_max", false, "max must be between 1 and 32");
            }
            List<String> kinds = null;
            if (landmarkJson.has("kinds") && !landmarkJson.get("kinds").isJsonNull()) {
                JsonArray arr = arrayField(landmarkJson, "kinds");
                if (arr.isEmpty() || arr.size() > StatusQuery.Landmark.MAX_KINDS) {
                    throw new WsErrorException("invalid_kinds", false, "kinds count out of range");
                }
                kinds = new ArrayList<>();
                for (JsonElement value : arr) {
                    if (value == null
                            || !value.isJsonPrimitive()
                            || !value.getAsJsonPrimitive().isString()
                            || !LandmarkKind.isValid(value.getAsString())) {
                        throw new WsErrorException("invalid_kind", false, "Unknown landmark kind");
                    }
                    String k = value.getAsString();
                    if (!kinds.contains(k)) {
                        kinds.add(k);
                    }
                }
            }
            landmark = new StatusQuery.Landmark(radius, kinds, max);
        } else if (views.contains("landmark")) {
            landmark = new StatusQuery.Landmark();
        }

        StatusQuery.Vehicle vehicle = null;
        if (request.has("vehicle")) {
            if (!views.contains("vehicle")) {
                throw new WsErrorException("invalid_fields", false, "vehicle requires the vehicle view");
            }
            JsonObject vehicleJson = objectField(request, "vehicle");
            double radius = vehicleJson.has("radius")
                    ? numberField(vehicleJson, "radius")
                    : StatusQuery.Vehicle.DEFAULT_RADIUS;
            if (!Double.isFinite(radius)
                    || radius < StatusQuery.Vehicle.MIN_RADIUS
                    || radius > StatusQuery.Vehicle.MAX_RADIUS) {
                throw new WsErrorException("invalid_radius", false, "radius must be between 1.0 and 16.0");
            }
            int maxCandidates = vehicleJson.has("max_candidates")
                    ? integerField(vehicleJson, "max_candidates")
                    : StatusQuery.Vehicle.DEFAULT_MAX_CANDIDATES;
            if (maxCandidates < StatusQuery.Vehicle.MIN_CANDIDATES
                    || maxCandidates > StatusQuery.Vehicle.MAX_CANDIDATES) {
                throw new WsErrorException("invalid_max_candidates", false, "max_candidates out of range");
            }
            vehicle = new StatusQuery.Vehicle(radius, maxCandidates);
        }

        ElytraScanOptions elytra = null;
        if (request.has("elytra")) {
            if (!views.contains("elytra")) {
                throw new WsErrorException("invalid_fields", false, "elytra requires the elytra view");
            }
            JsonObject elytraJson = objectField(request, "elytra");
            double radius = elytraJson.has("radius")
                    ? numberField(elytraJson, "radius")
                    : ElytraScanOptions.DEFAULT_RADIUS;
            if (!Double.isFinite(radius)
                    || radius < ElytraScanOptions.MIN_RADIUS
                    || radius > ElytraScanOptions.MAX_RADIUS) {
                throw new WsErrorException("invalid_radius", false, "radius must be between 2.0 and 12.0");
            }
            int depth = elytraJson.has("depth")
                    ? integerField(elytraJson, "depth")
                    : ElytraScanOptions.DEFAULT_DEPTH;
            if (depth < ElytraScanOptions.MIN_DEPTH || depth > ElytraScanOptions.MAX_DEPTH) {
                throw new WsErrorException("invalid_depth", false, "depth must be between 4 and 48");
            }
            int maxCandidates = elytraJson.has("max_candidates")
                    ? integerField(elytraJson, "max_candidates")
                    : ElytraScanOptions.DEFAULT_MAX_CANDIDATES;
            if (maxCandidates < ElytraScanOptions.MIN_CANDIDATES
                    || maxCandidates > ElytraScanOptions.MAX_CANDIDATES) {
                throw new WsErrorException("invalid_max_candidates", false, "max_candidates out of range");
            }
            elytra = new ElytraScanOptions(radius, depth, maxCandidates);
        } else if (views.contains("elytra")) {
            elytra = ElytraScanOptions.defaults();
        }

        return new StatusQuery(
                views,
                sceneRadius,
                reach,
                drops,
                stand,
                stations,
                place,
                pickupCandidates,
                farm,
                ores,
                vehicle,
                elytra,
                landmark);
    }

    private static List<String> parseItemFilter(JsonObject json) throws WsErrorException {
        if (!json.has("filter") || json.get("filter").isJsonNull()) {
            return null;
        }
        JsonArray arr = arrayField(json, "filter");
        if (arr.size() > StatusQuery.MAX_DROPS) {
            throw new WsErrorException("invalid_filter", false, "filter accepts at most 16 item ids");
        }
        List<String> filter = new ArrayList<>();
        for (JsonElement value : arr) {
            String itemId = value != null
                            && value.isJsonPrimitive()
                            && value.getAsJsonPrimitive().isString()
                    ? value.getAsString()
                    : null;
            if (itemId == null || !PickupController.isValidFilter(itemId)) {
                throw new WsErrorException(
                        "invalid_filter", false, "filter entries must be namespace:path item ids");
            }
            if (!filter.contains(itemId)) {
                filter.add(itemId);
            }
        }
        return filter;
    }

    private static CombatSpec parseCombatSpec(JsonObject request) throws WsErrorException {
        if (!COMBAT_FIELDS.containsAll(request.keySet())) {
            throw new WsErrorException("invalid_fields", false, "Unsupported field in attack payload");
        }
        String mode = request.has("mode") ? stringField(request, "mode") : CombatSpec.MODE_PVE;
        int durationMs = request.has("duration_ms")
                ? integerField(request, "duration_ms")
                : CombatSpec.DEFAULT_DURATION_MS;
        int radius = CombatSpec.MODE_DUEL.equals(mode)
                ? CombatSpec.DUEL_DEFAULT_RADIUS
                : CombatSpec.PVE_DEFAULT_RADIUS;
        if (request.has("radius")) {
            radius = integerField(request, "radius");
        }
        if (radius < CombatSpec.MIN_RADIUS || radius > CombatSpec.MAX_RADIUS) {
            throw new WsErrorException("invalid_radius", false, "radius is out of bounds");
        }
        Double retreatHealth = null;
        if (request.has("retreat_health") && !request.get("retreat_health").isJsonNull()) {
            retreatHealth = numberField(request, "retreat_health");
            if (!Double.isFinite(retreatHealth)) {
                throw new WsErrorException("invalid_retreat_health", false, "retreat_health must be finite");
            }
        }
        String weapon = request.has("weapon") && !request.get("weapon").isJsonNull()
                ? stringField(request, "weapon")
                : null;
        CombatTargetProfile targetProfile = CombatTargetProfile.HOSTILE;
        if (request.has("target_profile") && !request.get("target_profile").isJsonNull()) {
            try {
                targetProfile = CombatTargetProfile.parse(stringField(request, "target_profile"));
            } catch (IllegalArgumentException exception) {
                throw new WsErrorException(
                        "invalid_target_profile", false, "Invalid target_profile");
            }
        }
        String weaponItem = request.has("weapon_item") && !request.get("weapon_item").isJsonNull()
                ? stringField(request, "weapon_item")
                : null;
        String outputMode = request.has("output_mode") && !request.get("output_mode").isJsonNull()
                ? stringField(request, "output_mode")
                : CombatSpec.OUTPUT_MODE_AUTO;
        CombatOutputMode requestedOutputMode;
        try {
            requestedOutputMode = CombatOutputMode.parseNullable(outputMode);
        } catch (IllegalArgumentException exception) {
            throw new WsErrorException("invalid_output_mode", false, "Invalid output_mode");
        }
        boolean shield = requestedOutputMode.isAuto()
                || requestedOutputMode.shieldPolicy() == ShieldPolicy.ALLOWED;
        if (request.has("shield") && !request.get("shield").isJsonNull()) {
            shield = booleanField(request, "shield");
        }
        UUID opponent = null;
        if (request.has("opponent") && !request.get("opponent").isJsonNull()) {
            try {
                opponent = UUID.fromString(stringField(request, "opponent"));
            } catch (IllegalArgumentException exception) {
                throw new WsErrorException("invalid_opponent", false, "opponent must be a UUID");
            }
        }
        String opponentName = request.has("opponent_name") && !request.get("opponent_name").isJsonNull()
                ? stringField(request, "opponent_name")
                : null;
        String style = request.has("style") && !request.get("style").isJsonNull()
                ? stringField(request, "style")
                : CombatSpec.STYLE_AUTO;
        String loadout = request.has("loadout") && !request.get("loadout").isJsonNull()
                ? stringField(request, "loadout")
                : CombatSpec.LOADOUT_AUTO;
        boolean ownerAuthorized = optionalBoolean(request, "owner_authorized");
        boolean revenge = optionalBoolean(request, "revenge");
        try {
            return new CombatSpec(
                    mode,
                    durationMs,
                    radius,
                    retreatHealth,
                    weapon,
                    shield,
                    opponent,
                    targetProfile,
                    weaponItem,
                    opponentName,
                    ownerAuthorized,
                    style,
                    loadout,
                    outputMode,
                    revenge);
        } catch (IllegalArgumentException exception) {
            String code = exception.getMessage();
            throw new WsErrorException(
                    code == null || code.isBlank() ? "invalid_fields" : code,
                    false,
                    "Combat request fields are invalid");
        }
    }

    private static void validateItemId(String value, String name) throws WsErrorException {
        if (value.length() > EquipController.MAX_ITEM_ID_LENGTH
                || !EquipController.ITEM_ID.matcher(value).matches()) {
            throw new WsErrorException(
                    "invalid_item", false, name + " must be a namespace:path resource id");
        }
    }

    private static JsonObject successEnvelope(String id, JsonObject data) {
        JsonObject envelope = new JsonObject();
        envelope.addProperty("v", PROTOCOL_VERSION);
        envelope.addProperty("kind", "res");
        envelope.addProperty("id", id);
        envelope.addProperty("ok", true);
        envelope.add("data", data == null ? new JsonObject() : data);
        return envelope;
    }

    private static JsonObject errorEnvelope(String id, String code, boolean retryable, String detail) {
        JsonObject envelope = new JsonObject();
        envelope.addProperty("v", PROTOCOL_VERSION);
        envelope.addProperty("kind", "res");
        envelope.addProperty("id", id);
        envelope.addProperty("ok", false);
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("retryable", retryable);
        error.addProperty("detail", detail == null ? code : detail);
        envelope.add("error", error);
        return envelope;
    }

    private static boolean isRetryableStatus(int httpStatus, String code) {
        if (httpStatus == 408 || httpStatus == 429 || httpStatus == 503 || httpStatus == 504) {
            return true;
        }
        if (code == null) {
            return false;
        }
        return code.endsWith("_busy")
                || code.endsWith("_timeout")
                || "no_stand".equals(code)
                || "session_busy".equals(code);
    }

    private static Throwable unwrap(Throwable throwable) {
        Throwable current = throwable;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static boolean isExactInt(JsonElement element, int expected) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            return false;
        }
        try {
            return element.getAsBigDecimal().intValueExact() == expected;
        } catch (ArithmeticException | NumberFormatException exception) {
            return false;
        }
    }

    private static String optionalString(JsonObject object, String key) {
        if (!object.has(key) || object.get(key).isJsonNull()) {
            return null;
        }
        JsonElement elem = object.get(key);
        if (!elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isString()) {
            return null;
        }
        return elem.getAsString();
    }

    private static String stringField(JsonObject object, String key) throws WsErrorException {
        JsonElement elem = object.get(key);
        if (elem == null || !elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isString()) {
            throw new WsErrorException("invalid_field", false, key + " must be a string");
        }
        return elem.getAsString();
    }

    private static int integerField(JsonObject object, String key) throws WsErrorException {
        JsonElement elem = object.get(key);
        if (elem == null || !elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isNumber()) {
            throw new WsErrorException("invalid_field", false, key + " must be an integer");
        }
        try {
            return elem.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new WsErrorException("invalid_field", false, key + " must be an integer");
        }
    }

    private static double numberField(JsonObject object, String key) throws WsErrorException {
        JsonElement elem = object.get(key);
        if (elem == null || !elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isNumber()) {
            throw new WsErrorException("invalid_field", false, key + " must be a number");
        }
        double value = elem.getAsDouble();
        if (!Double.isFinite(value)) {
            throw new WsErrorException("invalid_field", false, key + " must be a finite number");
        }
        return value;
    }

    private static boolean booleanField(JsonObject object, String key) throws WsErrorException {
        JsonElement elem = object.get(key);
        if (elem == null || !elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isBoolean()) {
            throw new WsErrorException("invalid_field", false, key + " must be a boolean");
        }
        return elem.getAsBoolean();
    }

    private static boolean optionalBoolean(JsonObject object, String key) throws WsErrorException {
        if (!object.has(key) || object.get(key).isJsonNull()) {
            return false;
        }
        return booleanField(object, key);
    }

    private static JsonObject objectField(JsonObject object, String key) throws WsErrorException {
        JsonElement elem = object.get(key);
        if (elem == null || !elem.isJsonObject()) {
            throw new WsErrorException("invalid_field", false, key + " must be a JSON object");
        }
        return elem.getAsJsonObject();
    }

    private static JsonArray arrayField(JsonObject object, String key) throws WsErrorException {
        JsonElement elem = object.get(key);
        if (elem == null || !elem.isJsonArray()) {
            throw new WsErrorException("invalid_field", false, key + " must be a JSON array");
        }
        return elem.getAsJsonArray();
    }

    private static final class WsErrorException extends Exception {
        private final String code;
        private final boolean retryable;

        private WsErrorException(String code, boolean retryable, String message) {
            super(message);
            this.code = code;
            this.retryable = retryable;
        }

        private String code() {
            return code;
        }

        private boolean retryable() {
            return retryable;
        }
    }
}
