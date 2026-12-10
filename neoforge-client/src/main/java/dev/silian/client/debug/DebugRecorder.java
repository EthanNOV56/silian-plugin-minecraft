package dev.silian.client.debug;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.silian.client.ClientException;
import dev.silian.client.JsonSupport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Client-side D1 debug recorder.
 *
 * <p>Recording is off by default and only an explicit {@code POST
 * /v1/debug/start} (driven by the L1 owner path) opens a session. While off,
 * {@link #onClientTick()} performs a single volatile read and returns: no
 * sampling, no frame allocation, no file work, and existing client behaviour is
 * untouched.
 *
 * <p>While on, the client tick thread samples a bounded sparse area around the
 * player, records full {@link DebugBlockState} diffs into 16^3 sections, and
 * timestamps L2 break/place predictions so rollbacks and the 12-tick place
 * stability window can be verified offline. File writes happen on a single
 * daemon writer thread through a bounded queue; a full queue drops records and
 * increments the {@code dropped} counter instead of blocking the client.
 *
 * <p>Artifacts under {@code <baseDir>/<session>/}:
 * {@code manifest.json}, {@code frames.jsonl}, {@code events.jsonl},
 * {@code world/sections.index.json}, {@code world/sections.bin},
 * {@code world/block_deltas.jsonl}, {@code world/block_entities.jsonl}.
 */
public final class DebugRecorder implements DebugBlockOpObserver {
    static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_LABEL_LENGTH = 64;
    private static final int MAX_TRACE_ID_LENGTH = 128;
    private static final int MAX_TRACKED_BLOCK_ENTITIES = 16_384;
    /** Bounded `debug_perf` event cadence; contains counters, never coordinates. */
    private static final int PERF_EVENT_INTERVAL_TICKS = 100;

    private final Path gameDirectory;
    private final DebugWorld world;
    private final DebugFrameProvider frameProvider;
    private final DebugRuntimeInfo runtime;
    private final DebugRecorderConfig config;
    private final Clock clock;
    private final LongSupplier nanoClock;
    private final Object lock = new Object();

    private volatile Session session;
    private volatile long clientTick;

    /**
     * Production constructor using the system clock and the JVM nano time; the
     * tests inject deterministic equivalents.
     */
    public DebugRecorder(
            Path gameDirectory,
            DebugWorld world,
            DebugFrameProvider frameProvider,
            DebugRuntimeInfo runtime,
            DebugRecorderConfig config) {
        this(gameDirectory, world, frameProvider, runtime, config, Clock.systemDefaultZone(), System::nanoTime);
    }

    DebugRecorder(
            Path gameDirectory,
            DebugWorld world,
            DebugFrameProvider frameProvider,
            DebugRuntimeInfo runtime,
            DebugRecorderConfig config,
            Clock clock,
            LongSupplier nanoClock) {
        this.gameDirectory = Objects.requireNonNull(gameDirectory, "gameDirectory");
        this.world = Objects.requireNonNull(world, "world");
        this.frameProvider = Objects.requireNonNull(frameProvider, "frameProvider");
        this.runtime = runtime == null ? DebugRuntimeInfo.unknown() : runtime;
        this.config = config == null ? DebugRecorderConfig.defaults() : config;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
    }

    /**
     * Starts a session, or returns the already-active session unchanged
     * (idempotent). The optional label and trace id are bounded metadata only;
     * neither influences the directory name.
     */
    public DebugStartResult start(String label, String traceId) throws ClientException {
        String normalizedLabel = normalizeLabel(label);
        String normalizedTrace = normalizeTraceId(traceId);
        synchronized (lock) {
            Session current = session;
            if (current != null && current.writer.recording()) {
                return current.info();
            }
            String suffix = Long.toHexString(RANDOM.nextLong());
            suffix = ("00000000" + suffix);
            suffix = suffix.substring(suffix.length() - 8);
            String sessionId = TIMESTAMP.format(ZonedDateTime.now(clock)) + "_" + suffix;
            Path base = config.resolveBaseDirectory(gameDirectory);
            Path directory = base.resolve(sessionId);
            try {
                Files.createDirectories(directory);
            } catch (IOException exception) {
                throw new ClientException(
                        500, "debug_dir_failed", "The debug session directory could not be created");
            }
            String initialDimension = world.dimensionId();
            DebugWriter writer = new DebugWriter(
                    config,
                    runtime,
                    sessionId,
                    normalizedLabel,
                    normalizedTrace,
                    directory,
                    initialDimension,
                    clock,
                    nanoClock);
            Session created = new Session(writer, sessionId, normalizedTrace);
            session = created;
            Thread thread = new Thread(writer, "silian-debug-writer");
            thread.setDaemon(true);
            created.writerThread = thread;
            thread.start();
            JsonObject event = new JsonObject();
            event.addProperty("label", normalizedLabel);
            event.addProperty("dir", directory.toAbsolutePath().toString());
            writer.event(eventLine(created, 0L, "session_start", event));
            return created.info();
        }
    }

    /** Stops an active session and returns its final counters. */
    public DebugStopResult stop() {
        Session current = session;
        if (current == null || !current.writer.recording()) {
            return DebugStopResult.notRecording();
        }
        current.writer.requestStop("manual");
        if (Thread.currentThread() != current.writerThread) {
            current.writer.awaitFinished(7000L);
        }
        return current.stopResult();
    }

    /**
     * Stops the active session because the client left the world (logout,
     * disconnect or singleplayer save-and-quit). The writer is flushed and the
     * session ends with {@code stop_reason=world_unload}; a later login never
     * resumes recording on its own, the owner must call {@code start} again.
     */
    public void worldUnload() {
        requestLifecycleStop("world_unload", 3000L);
    }

    /** Final best-effort stop used on client shutdown; never throws. */
    public void shutdown() {
        requestLifecycleStop("shutdown", 3000L);
    }

    private void requestLifecycleStop(String reason, long timeoutMillis) {
        try {
            Session current = session;
            if (current != null && current.writer.recording()) {
                current.writer.requestStop(reason);
                if (Thread.currentThread() != current.writerThread) {
                    current.writer.awaitFinished(timeoutMillis);
                }
            }
        } catch (Throwable ignored) {
            // Lifecycle shutdown must never fail because of the debug recorder.
        }
    }

    /** Current session status; the last session remains visible after stop. */
    public DebugStatus status() {
        Session current = session;
        if (current == null) {
            return new DebugStatus(
                    false, null, null, null, 0L, 0L, 0L, 0L, 0L, 0L, config.maxMb(), config.maxSeconds(),
                    0L, null, null, 0L, 0L, 0L, 0L, 0L);
        }
        DebugWriter writer = current.writer;
        return new DebugStatus(
                writer.recording(),
                current.traceId,
                current.sessionId,
                current.directory.toAbsolutePath().toString(),
                writer.frames(),
                writer.sections(),
                writer.deltas(),
                writer.bytes(),
                writer.dropped(),
                writer.elapsedMs(),
                config.maxMb(),
                config.maxSeconds(),
                writer.bytesWritten(),
                writer.stopReason(),
                current.screen(),
                current.sampleMs(),
                current.maxSampleMs(),
                current.maxGapMs(),
                current.sectionsCaptured(),
                current.sectionsChanged());
    }

    /** Client tick entry point. Off-session cost is one volatile read. */
    public void onClientTick() {
        Session current = session;
        if (current == null || !current.writer.recording()) {
            return;
        }
        long tick = ++clientTick;
        current.observeTickGap(nanoClock.getAsLong());
        try {
            DebugFrame frame = frameProvider.sample();
            if (frame == null) {
                return;
            }
            current.tick(tick, frame);
        } catch (Throwable throwable) {
            current.errorEvent(tick, "frame_error");
        }
    }

    @Override
    public void onPrediction(String kind, int x, int y, int z, String blockId) {
        Session current = session;
        if (current == null || !current.writer.recording() || blockId == null) {
            return;
        }
        try {
            String dimension = world.dimensionId();
            if (dimension == null) {
                return;
            }
            DebugBlockState oldState = safeBlockState(x, y, z);
            DebugBlockState expected = "break".equals(kind)
                    ? DebugBlockState.AIR
                    : world.defaultState(blockId);
            current.predictions.start(
                    dimension, kind, x, y, z, expected.id(), oldState, expected, clientTick, current);
        } catch (Throwable ignored) {
            // Block-operation prediction is diagnostic only.
        }
    }

    @Override
    public void onSettled(
            String kind, int x, int y, int z, String blockId, boolean ok, String reason, int stableTicks) {
        Session current = session;
        if (current == null || !current.writer.recording()) {
            return;
        }
        try {
            String dimension = world.dimensionId();
            if (dimension == null) {
                return;
            }
            current.predictions.settle(
                    dimension, kind, x, y, z, ok, reason, stableTicks, clientTick, current);
        } catch (Throwable ignored) {
            // Settlement is diagnostic only.
        }
    }

    /**
     * Records one RPC request/response summary. Only the method/action, success
     * flag, stable error code and duration are stored; request and response
     * bodies are never copied into the debug session.
     */
    public void recordRpc(String method, boolean ok, String error, long durationMs) {
        Session current = session;
        if (current == null || !current.writer.recording() || method == null) {
            return;
        }
        JsonObject fields = new JsonObject();
        fields.addProperty("method", method);
        fields.addProperty("ok", ok);
        fields.addProperty("error", error);
        fields.addProperty("duration_ms", Math.max(0L, durationMs));
        current.writer.event(eventLine(current, clientTick, "rpc", fields));
    }

    private DebugBlockState safeBlockState(int x, int y, int z) {
        try {
            return world.blockState(x, y, z);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private String eventLine(Session owner, long tick, String type, JsonObject fields) {
        JsonObject json = new JsonObject();
        json.addProperty("tick", tick);
        json.addProperty("t", clock.instant().toString());
        json.addProperty("type", type);
        json.addProperty("trace_id", owner == null ? null : owner.traceId);
        for (Map.Entry<String, com.google.gson.JsonElement> entry : fields.entrySet()) {
            if (!json.has(entry.getKey())) {
                json.add(entry.getKey(), entry.getValue());
            }
        }
        return JsonSupport.toJson(json);
    }

    private static String normalizeLabel(String label) throws ClientException {
        if (label == null) {
            return null;
        }
        String normalized = label.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.length() > MAX_LABEL_LENGTH
                || normalized.codePoints().anyMatch(Character::isISOControl)) {
            throw new ClientException(
                    400, "invalid_label", "label must be at most 64 non-control characters");
        }
        return normalized;
    }

    private static String normalizeTraceId(String traceId) throws ClientException {
        if (traceId == null) {
            return null;
        }
        String normalized = traceId.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.length() > MAX_TRACE_ID_LENGTH) {
            throw new ClientException(400, "invalid_trace_id", "trace_id is too long");
        }
        for (int index = 0; index < normalized.length(); index++) {
            char character = normalized.charAt(index);
            boolean allowed = (character >= 'a' && character <= 'z')
                    || (character >= 'A' && character <= 'Z')
                    || (character >= '0' && character <= '9')
                    || character == '-'
                    || character == '_'
                    || character == '.'
                    || character == ':';
            if (!allowed) {
                throw new ClientException(
                        400, "invalid_trace_id", "trace_id contains an unsupported character");
            }
        }
        return normalized;
    }

    /** Per-session state. All sampling fields are touched on the client thread. */
    private final class Session implements DebugSectionSampler.Sink, DebugPredictionTracker.Sink {
        private final DebugWriter writer;
        private final String sessionId;
        private final Path directory;
        private final String traceId;
        private final DebugSectionSampler sampler;
        private final DebugEventTracker events = new DebugEventTracker();
        private final DebugPredictionTracker predictions = new DebugPredictionTracker();
        private final Map<String, DebugBlockEntity> blockEntities = new HashMap<>();
        private final AtomicLong sequence = new AtomicLong();
        private final AtomicLong sectionsCaptured = new AtomicLong();
        private final AtomicLong sectionsChanged = new AtomicLong();
        private final AtomicLong lastSampleNanos = new AtomicLong();
        private final AtomicLong maxSampleNanos = new AtomicLong();
        private final AtomicLong maxGapNanos = new AtomicLong();
        private final AtomicLong lastTickNanos = new AtomicLong();
        private volatile String screen;
        private Thread writerThread;

        private Session(DebugWriter writer, String sessionId, String traceId) {
            this.writer = writer;
            this.sessionId = sessionId;
            this.directory = writer.directory();
            this.traceId = traceId;
            this.sampler = new DebugSectionSampler(
                    config.sectionRadiusChunks(),
                    config.sectionVerticalRadius(),
                    config.maxSections(),
                    config.maxSectionsPerSample());
        }

        private DebugStartResult info() {
            return new DebugStartResult(
                    sessionId, directory.toAbsolutePath().toString(), writer.startedAt(), traceId);
        }

        /** Last GUI id observed on the client tick, or null before the first frame. */
        private String screen() {
            return screen;
        }

        private DebugStopResult stopResult() {
            return new DebugStopResult(
                    true,
                    null,
                    sessionId,
                    directory.toAbsolutePath().toString(),
                    writer.frames(),
                    writer.sections(),
                    writer.deltas(),
                    writer.bytes(),
                    writer.dropped(),
                    writer.stoppedAt(),
                    writer.stopReason());
        }

        private void tick(long tick, DebugFrame frame) {
            writer.observeTick(tick);
            screen = frame.screen();
            String dimension = world.dimensionId();
            if (dimension != null) {
                writer.dimension(dimension);
            }
            predictions.tick(tick, world, this);
            for (DebugEventTracker.Event event : events.onFrame(frame)) {
                writer.event(eventLine(this, tick, event.type(), event.fields()));
            }
            if (tick % config.frameIntervalTicks() == 0) {
                JsonObject json = frame.toJson(tick, dimension, clock.instant().toString());
                json.addProperty("trace_id", traceId);
                writer.frame(JsonSupport.toJson(json));
            }
            if (frame.player() != null) {
                // The sampler owns its own interval/pass scheduler; every tick
                // only consumes a bounded slice of the active pass.
                DebugFrame.Player player = frame.player();
                long started = nanoClock.getAsLong();
                DebugSectionSampler.SampleStats stats =
                        sampler.tick(tick, world, player.blockX(), player.blockY(), player.blockZ(), this);
                observeSample(nanoClock.getAsLong() - started, stats);
            }
            if (tick % PERF_EVENT_INTERVAL_TICKS == 0) {
                writePerformanceEvent(tick);
            }
        }

        private void observeTickGap(long nowNanos) {
            long previous = lastTickNanos.getAndSet(nowNanos);
            if (previous != 0L && nowNanos > previous) {
                long gap = nowNanos - previous;
                maxGapNanos.accumulateAndGet(gap, Math::max);
            }
        }

        private void observeSample(long nanos, DebugSectionSampler.SampleStats stats) {
            if (stats == null) {
                return;
            }
            sectionsCaptured.addAndGet(stats.sectionsProbed());
            sectionsChanged.addAndGet(stats.sectionsChanged());
            if (stats.sectionsProbed() > 0 && nanos >= 0L) {
                // Keep sample_ms describing an actual sampling slice rather
                // than the near-zero cost of an idle interval tick.
                lastSampleNanos.set(nanos);
                maxSampleNanos.accumulateAndGet(nanos, Math::max);
            }
        }

        private long sampleMs() {
            return lastSampleNanos.get() / 1_000_000L;
        }

        private long maxSampleMs() {
            return maxSampleNanos.get() / 1_000_000L;
        }

        private long maxGapMs() {
            return maxGapNanos.get() / 1_000_000L;
        }

        private long sectionsCaptured() {
            return sectionsCaptured.get();
        }

        private long sectionsChanged() {
            return sectionsChanged.get();
        }

        /** Periodic counter line in the debug event stream; never coordinates. */
        private void writePerformanceEvent(long tick) {
            JsonObject fields = new JsonObject();
            fields.addProperty("sample_ms", sampleMs());
            fields.addProperty("max_sample_ms", maxSampleMs());
            fields.addProperty("max_gap_ms", maxGapMs());
            fields.addProperty("sections_captured", sectionsCaptured());
            fields.addProperty("sections_changed", sectionsChanged());
            fields.addProperty("dropped", writer.dropped());
            fields.addProperty("queue_depth", writer.queueDepth());
            writer.event(eventLine(this, tick, "debug_perf", fields));
        }

        private void errorEvent(long tick, String reason) {
            JsonObject fields = new JsonObject();
            fields.addProperty("reason", reason);
            writer.event(eventLine(this, tick, "error", fields));
        }

        private long nextSequence() {
            return sequence.incrementAndGet();
        }

        private void writeDelta(
                long tick,
                String dimension,
                int x,
                int y,
                int z,
                DebugBlockState oldState,
                DebugBlockState newState,
                String source,
                String cause,
                boolean predicted,
                JsonObject blockOpDetails) {
            JsonObject json = new JsonObject();
            json.addProperty("tick", tick);
            json.addProperty("seq", nextSequence());
            json.addProperty("t", clock.instant().toString());
            json.addProperty("dimension", dimension);
            JsonObject pos = new JsonObject();
            pos.addProperty("x", x);
            pos.addProperty("y", y);
            pos.addProperty("z", z);
            json.add("pos", pos);
            json.add("old", oldState == null ? JsonNull.INSTANCE : oldState.toJson());
            json.add("new", newState.toJson());
            json.addProperty("source", source);
            json.addProperty("cause", cause);
            json.addProperty("predicted", predicted);
            if (blockOpDetails != null) {
                json.add("l2_block_op", blockOpDetails);
            }
            writer.delta(JsonSupport.toJson(json));
        }

        // ---- DebugSectionSampler.Sink ----

        @Override
        public void dimension(String dimension, long tick) {
            writer.dimension(dimension);
            JsonObject fields = new JsonObject();
            fields.addProperty("dimension", dimension);
            writer.event(eventLine(this, tick, "dimension", fields));
        }

        @Override
        public void loaded(DebugSectionStore.SectionSnapshot snapshot, long tick) {
            writer.section(snapshot);
            JsonObject fields = sectionFields(snapshot.key(), tick);
            fields.addProperty("observed", snapshot.observedCount());
            fields.addProperty("stale", false);
            writer.event(eventLine(this, tick, "section_load", fields));
        }

        @Override
        public void delta(DebugSectionStore.SectionDelta delta, long tick) {
            boolean predicted = predictions.isPending(
                    delta.key().dimension(), delta.x(), delta.y(), delta.z());
            String cause = predicted ? "l2_block_op" : null;
            writeDelta(
                    tick,
                    delta.key().dimension(),
                    delta.x(),
                    delta.y(),
                    delta.z(),
                    delta.oldState(),
                    delta.newState(),
                    "diff",
                    cause,
                    predicted,
                    null);
        }

        @Override
        public void changed(DebugSectionStore.SectionMeta meta, long tick) {
            writer.sectionMeta(meta);
        }

        @Override
        public void unloaded(DebugSectionStore.SectionKey key, long tick) {
            writer.sectionStale(key, tick);
            JsonObject fields = sectionFields(key, tick);
            fields.addProperty("stale", true);
            writer.event(eventLine(this, tick, "section_unload", fields));
        }

        @Override
        public void blockEntity(DebugBlockEntity entity, long tick, String trigger) {
            String position = entity.x() + "," + entity.y() + "," + entity.z();
            String dimension = world.dimensionId();
            String cacheKey = dimension + "@" + position;
            DebugBlockEntity previous = blockEntities.get(cacheKey);
            if (previous != null
                    && previous.type().equals(entity.type())
                    && Objects.equals(previous.dataHash(), entity.dataHash())
                    && previous.fields().equals(entity.fields())) {
                return;
            }
            if (blockEntities.size() >= MAX_TRACKED_BLOCK_ENTITIES) {
                Iterator<String> iterator = blockEntities.keySet().iterator();
                if (iterator.hasNext()) {
                    iterator.next();
                    iterator.remove();
                }
            }
            blockEntities.put(cacheKey, entity);
            if (config.maxBlockEntities() == 0) {
                return;
            }
            JsonObject json = new JsonObject();
            json.addProperty("tick", tick);
            json.addProperty("t", clock.instant().toString());
            json.addProperty("dimension", dimension);
            json.addProperty("x", entity.x());
            json.addProperty("y", entity.y());
            json.addProperty("z", entity.z());
            json.addProperty("type", entity.type());
            json.addProperty("data_hash", entity.dataHash());
            json.addProperty("data_available", entity.dataAvailable());
            JsonObject fieldJson = new JsonObject();
            for (Map.Entry<String, String> entry : entity.fields().entrySet()) {
                fieldJson.addProperty(entry.getKey(), entry.getValue());
            }
            json.add("fields", fieldJson);
            json.addProperty("trigger", trigger);
            writer.blockEntity(JsonSupport.toJson(json));
        }

        private JsonObject sectionFields(DebugSectionStore.SectionKey key, long tick) {
            JsonObject fields = new JsonObject();
            fields.addProperty("dimension", key.dimension());
            fields.addProperty("section_x", key.x());
            fields.addProperty("section_y", key.y());
            fields.addProperty("section_z", key.z());
            return fields;
        }

        // ---- DebugPredictionTracker.Sink ----

        @Override
        public void prediction(
                String dimension,
                String kind,
                int x,
                int y,
                int z,
                String expectedId,
                DebugBlockState oldState,
                DebugBlockState newState,
                long tick) {
            JsonObject details = new JsonObject();
            details.addProperty("kind", kind);
            details.addProperty("phase", "prediction");
            details.addProperty("expected_id", expectedId);
            writeDelta(
                    tick, dimension, x, y, z, oldState, newState, "l2_block_op", kind, true, details);
            JsonObject fields = new JsonObject();
            fields.addProperty("phase", "prediction");
            fields.addProperty("kind", kind);
            fields.addProperty("x", x);
            fields.addProperty("y", y);
            fields.addProperty("z", z);
            fields.addProperty("block_id", expectedId);
            writer.event(eventLine(this, tick, "block_op", fields));
        }

        @Override
        public void blockOpEvent(
                long tick,
                String phase,
                String kind,
                int x,
                int y,
                int z,
                String blockId,
                String reason,
                boolean ok,
                int stableTicks) {
            JsonObject fields = new JsonObject();
            fields.addProperty("phase", phase);
            fields.addProperty("kind", kind);
            fields.addProperty("ok", ok);
            fields.addProperty("reason", reason);
            fields.addProperty("stable_ticks", stableTicks);
            fields.addProperty("x", x);
            fields.addProperty("y", y);
            fields.addProperty("z", z);
            fields.addProperty("block_id", blockId);
            writer.event(eventLine(this, tick, "block_op", fields));
        }

        @Override
        public void rollback(
                String dimension,
                String kind,
                int x,
                int y,
                int z,
                DebugBlockState oldState,
                DebugBlockState newState,
                long tick) {
            JsonObject details = new JsonObject();
            details.addProperty("kind", kind);
            details.addProperty("phase", "rollback");
            writeDelta(
                    tick,
                    dimension,
                    x,
                    y,
                    z,
                    oldState,
                    newState,
                    "rollback",
                    kind + "_rolled_back",
                    true,
                    details);
        }
    }
}
