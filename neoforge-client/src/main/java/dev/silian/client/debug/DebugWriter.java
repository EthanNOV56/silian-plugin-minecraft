package dev.silian.client.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.silian.client.JsonSupport;
import dev.silian.client.SecureFiles;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Single writer thread and all file handles of one debug session.
 *
 * <p>Every producer (client tick sampler, RPC logger, block-operation observer)
 * only serializes a JSON line and offers it to a bounded queue. The writer is
 * the only code that touches files, section offsets and the index. Limits are
 * checked on the writer thread: on {@code max_bytes}/{@code max_seconds} it
 * stops accepting tasks, discards the remaining queue into the dropped counter
 * and finalizes the manifest/index without blocking the client tick.
 *
 * <p>{@code max_bytes} and the {@code bytes} counters are based on the current
 * size of the session artifacts on disk, not on the cumulative number of bytes
 * ever written. Repeated atomic rewrites of {@code sections.index.json} and
 * {@code manifest.json} therefore never inflate the reported size. The
 * cumulative write volume is kept separately as the diagnostic
 * {@code bytes_written}.
 */
final class DebugWriter implements Runnable {
    static final String FORMAT = "silian-mc-debug-v1";
    static final int VERSION = 1;

    /** Stop reasons exposed in the manifest, status and {@code session_stop} event. */
    static final Set<String> STOP_REASONS =
            Set.of("manual", "max_seconds", "max_bytes", "world_unload", "shutdown", "io_error");

    /**
     * The index is the last consumer of per-section churn. Rewriting the whole
     * entries+palette JSON on every changed section made the writer fall
     * behind; one write per interval (plus the final one) is enough for offline
     * recovery. Uses the real clock so the cadence is independent of the
     * injectable session clock.
     */
    private static final long INDEX_FLUSH_INTERVAL_NANOS = 500_000_000L;

    private enum Kind {
        FRAME, EVENT, DELTA, BLOCK_ENTITY, SECTION, SECTION_META, SECTION_STALE
    }

    private record Task(Kind kind, String line, DebugSectionStore.SectionSnapshot section,
            DebugSectionStore.SectionMeta meta, DebugSectionStore.SectionKey key, long tick) {}

    private record IndexEntry(
            DebugSectionStore.SectionKey key,
            java.util.List<DebugBlockState> palette,
            int observed,
            long firstTick,
            long lastTick,
            boolean stale,
            long offset,
            int length) {
        IndexEntry withStale(long tick) {
            return new IndexEntry(key, palette, observed, firstTick, tick, true, offset, length);
        }
    }

    private final DebugRecorderConfig config;
    private final DebugRuntimeInfo runtime;
    private final String session;
    private final String label;
    private final String traceId;
    private final Path directory;
    private final Path framesFile;
    private final Path eventsFile;
    private final Path deltasFile;
    private final Path blockEntitiesFile;
    private final Path sectionsFile;
    private final Path indexFile;
    private final Path manifestFile;
    private final String initialDimension;
    private final Instant startedAt;
    private final Clock clock;
    private final LongSupplier nanoClock;
    private final long startedNanos;
    private final DebugQueue<Task> queue;

    private final AtomicLong frames = new AtomicLong();
    private final AtomicLong sections = new AtomicLong();
    private final AtomicLong deltas = new AtomicLong();
    private final AtomicLong blockEntities = new AtomicLong();
    private final AtomicLong bytesWritten = new AtomicLong();
    private final Set<String> dimensions = ConcurrentHashMap.newKeySet();
    private final Map<DebugSectionStore.SectionKey, IndexEntry> index = new LinkedHashMap<>();
    private final CountDownLatch finished = new CountDownLatch(1);
    private final Object gate = new Object();

    private Writer framesOut;
    private Writer eventsOut;
    private Writer deltasOut;
    private Writer blockEntitiesOut;
    private OutputStream sectionsOut;
    private long sectionsPosition;
    private int linesSinceFlush;
    private boolean indexDirty;
    private long lastIndexWriteNanos = System.nanoTime();

    private volatile boolean accepting = true;
    private volatile boolean stopRequested;
    private volatile String requestedReason = "manual";
    private volatile String stopReason;
    private volatile long lastTick;
    private final AtomicLong droppedExtra = new AtomicLong();
    private volatile boolean written;
    private volatile String stoppedAt;
    private volatile long stoppedNanos;

    DebugWriter(
            DebugRecorderConfig config,
            DebugRuntimeInfo runtime,
            String session,
            String label,
            String traceId,
            Path directory,
            String initialDimension,
            Clock clock,
            LongSupplier nanoClock) {
        this.config = config;
        this.runtime = runtime;
        this.session = session;
        this.label = label;
        this.traceId = traceId;
        this.directory = directory;
        Path world = directory.resolve("world");
        this.framesFile = directory.resolve("frames.jsonl");
        this.eventsFile = directory.resolve("events.jsonl");
        this.deltasFile = world.resolve("block_deltas.jsonl");
        this.blockEntitiesFile = world.resolve("block_entities.jsonl");
        this.sectionsFile = world.resolve("sections.bin");
        this.indexFile = world.resolve("sections.index.json");
        this.manifestFile = directory.resolve("manifest.json");
        this.initialDimension = initialDimension;
        this.clock = clock;
        this.nanoClock = nanoClock;
        this.startedAt = clock.instant();
        this.startedNanos = nanoClock.getAsLong();
        this.queue = new DebugQueue<>(config.queueCapacity());
        if (initialDimension != null) {
            dimensions.add(initialDimension);
        }
    }

    boolean frame(String line) {
        return enqueue(new Task(Kind.FRAME, line, null, null, null, 0L));
    }

    boolean event(String line) {
        return enqueue(new Task(Kind.EVENT, line, null, null, null, 0L));
    }

    boolean delta(String line) {
        return enqueue(new Task(Kind.DELTA, line, null, null, null, 0L));
    }

    boolean blockEntity(String line) {
        return enqueue(new Task(Kind.BLOCK_ENTITY, line, null, null, null, 0L));
    }

    boolean section(DebugSectionStore.SectionSnapshot snapshot) {
        return enqueue(new Task(Kind.SECTION, null, snapshot, null, null, 0L));
    }

    boolean sectionMeta(DebugSectionStore.SectionMeta meta) {
        return enqueue(new Task(Kind.SECTION_META, null, null, meta, null, 0L));
    }

    boolean sectionStale(DebugSectionStore.SectionKey key, long tick) {
        return enqueue(new Task(Kind.SECTION_STALE, null, null, null, key, tick));
    }

    void dimension(String dimension) {
        if (dimension != null && !dimension.isBlank()) {
            dimensions.add(dimension);
        }
    }

    /** Last client tick observed by the session; recorded in the {@code session_stop} event. */
    void observeTick(long tick) {
        if (tick > lastTick) {
            lastTick = tick;
        }
    }

    private boolean enqueue(Task task) {
        synchronized (gate) {
            if (!accepting || written) {
                droppedExtra.incrementAndGet();
                return false;
            }
            return queue.offer(task);
        }
    }

    void requestStop(String reason) {
        synchronized (gate) {
            accepting = false;
            requestedReason = normalizeStopReason(reason);
            stopRequested = true;
        }
    }

    static String normalizeStopReason(String reason) {
        return reason != null && STOP_REASONS.contains(reason) ? reason : "manual";
    }

    boolean isFinished() {
        return written;
    }

    /** True only while tasks are still accepted and no stop/limit was requested. */
    boolean recording() {
        return !written && !stopRequested && stopReason == null;
    }

    boolean awaitFinished(long timeoutMillis) {
        try {
            return finished.await(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return written;
        }
    }

    String stopReason() {
        return stopReason;
    }

    String stoppedAt() {
        return stoppedAt;
    }

    long frames() {
        return frames.get();
    }

    long sections() {
        return sections.get();
    }

    long deltas() {
        return deltas.get();
    }

    long blockEntities() {
        return blockEntities.get();
    }

    /**
     * Current on-disk size of every session artifact, including the manifest.
     * This is the number exposed as {@code bytes} and compared against
     * {@code max_bytes}.
     */
    long bytes() {
        return diskBytes();
    }

    /** Cumulative write volume; diagnostic only, never compared against {@code max_bytes}. */
    long bytesWritten() {
        return bytesWritten.get();
    }

    long dropped() {
        return queue.dropped() + droppedExtra.get();
    }

    /** Current writer backlog, exposed only as a bounded diagnostic number. */
    int queueDepth() {
        return queue.size();
    }

    long elapsedMs() {
        long end = stoppedNanos != 0L ? stoppedNanos : nanoClock.getAsLong();
        return Math.max(0L, (end - startedNanos) / 1_000_000L);
    }

    Path directory() {
        return directory;
    }

    String startedAt() {
        return startedAt.toString();
    }

    @Override
    public void run() {
        try {
            openFiles();
            writeManifest(false);
            loop();
        } catch (Throwable throwable) {
            synchronized (gate) {
                if (stopReason == null) {
                    stopReason = "io_error";
                }
                accepting = false;
            }
        } finally {
            finalizeSession();
            written = true;
            finished.countDown();
        }
    }

    private void loop() throws InterruptedException {
        while (true) {
            Task task = queue.poll(20L);
            if (task != null) {
                apply(task);
            }
            if (stopReason == null) {
                maybeWriteIndex();
            }
            if (stopReason == null) {
                String limit = limitReason();
                if (limit != null) {
                    synchronized (gate) {
                        accepting = false;
                        stopReason = limit;
                    }
                }
            }
            if (stopReason != null) {
                return;
            }
            if (stopRequested && queue.isEmpty()) {
                synchronized (gate) {
                    if (stopReason == null) {
                        stopReason = requestedReason;
                    }
                }
                return;
            }
        }
    }

    /**
     * Coalesced index refresh. A recording can change many sections per tick;
     * rewriting the whole index for each one is unnecessary and can starve the
     * delta/frame queue. Section entries live in memory, the final stop always
     * writes the complete index.
     */
    private void maybeWriteIndex() {
        if (!indexDirty) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastIndexWriteNanos < INDEX_FLUSH_INTERVAL_NANOS) {
            return;
        }
        try {
            writeIndex();
        } catch (IOException exception) {
            stopForIoError();
        }
    }

    private void stopForIoError() {
        synchronized (gate) {
            if (stopReason == null) {
                stopReason = "io_error";
            }
            accepting = false;
        }
    }

    private String limitReason() {
        if (diskBytes() > config.maxBytes()) {
            return "max_bytes";
        }
        if (elapsedMs() > config.maxSeconds() * 1000L) {
            return "max_seconds";
        }
        return null;
    }

    private long diskBytes() {
        return diskBytesExcluding(null);
    }

    private long diskBytesExcludingManifest() {
        return diskBytesExcluding(manifestFile);
    }

    private long diskBytesExcluding(Path excluded) {
        Path[] files = {
            framesFile, eventsFile, deltasFile, blockEntitiesFile, sectionsFile, indexFile, manifestFile
        };
        long total = 0L;
        for (Path file : files) {
            if (file.equals(excluded)) {
                continue;
            }
            total += fileSize(file);
        }
        return total;
    }

    private static long fileSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException | RuntimeException exception) {
            return 0L;
        }
    }

    private void apply(Task task) {
        try {
            switch (task.kind()) {
                case FRAME -> {
                    writeLine(framesOut, task.line());
                    frames.incrementAndGet();
                }
                case EVENT -> {
                    writeLine(eventsOut, task.line());
                }
                case DELTA -> {
                    writeLine(deltasOut, task.line());
                    deltas.incrementAndGet();
                }
                case BLOCK_ENTITY -> {
                    writeLine(blockEntitiesOut, task.line());
                    blockEntities.incrementAndGet();
                }
                case SECTION -> {
                    writeSection(task.section());
                    indexDirty = true;
                }
                case SECTION_META -> {
                    updateSectionMeta(task.meta());
                    indexDirty = true;
                }
                case SECTION_STALE -> {
                    IndexEntry entry = index.get(task.key());
                    if (entry != null) {
                        index.put(task.key(), entry.withStale(task.tick()));
                        indexDirty = true;
                    }
                }
                default -> throw new IllegalStateException("unhandled debug task " + task.kind());
            }
        } catch (IOException exception) {
            synchronized (gate) {
                if (stopReason == null) {
                    stopReason = "io_error";
                }
                accepting = false;
            }
        }
    }

    private void updateSectionMeta(DebugSectionStore.SectionMeta meta) {
        IndexEntry entry = index.get(meta.key());
        if (entry == null) {
            return;
        }
        index.put(
                meta.key(),
                new IndexEntry(
                        meta.key(),
                        meta.palette(),
                        meta.observedCount(),
                        meta.firstTick(),
                        meta.lastTick(),
                        meta.stale(),
                        entry.offset(),
                        entry.length()));
    }

    private void writeSection(DebugSectionStore.SectionSnapshot snapshot) throws IOException {
        byte[] payload = DebugSectionCodec.encode(snapshot);
        sectionsOut.write(payload);
        index.put(
                snapshot.key(),
                new IndexEntry(
                        snapshot.key(),
                        snapshot.palette(),
                        snapshot.observedCount(),
                        snapshot.firstTick(),
                        snapshot.lastTick(),
                        snapshot.stale(),
                        sectionsPosition,
                        payload.length));
        sectionsPosition += payload.length;
        bytesWritten.addAndGet(payload.length);
        sections.incrementAndGet();
    }

    private void writeLine(Writer writer, String line) throws IOException {
        if (writer == null || line == null) {
            return;
        }
        writer.write(line);
        writer.write('\n');
        bytesWritten.addAndGet(line.getBytes(StandardCharsets.UTF_8).length + 1L);
        if (++linesSinceFlush >= 64) {
            flushLines();
        }
    }

    private void flushLines() throws IOException {
        linesSinceFlush = 0;
        for (Writer writer : new Writer[] {framesOut, eventsOut, deltasOut, blockEntitiesOut}) {
            if (writer != null) {
                writer.flush();
            }
        }
        if (sectionsOut != null) {
            sectionsOut.flush();
        }
    }

    private void openFiles() throws IOException {
        SecureFiles.createPrivateDirectory(directory);
        SecureFiles.createPrivateDirectory(directory.resolve("world"));
        framesOut = openWriter(framesFile);
        eventsOut = openWriter(eventsFile);
        deltasOut = openWriter(deltasFile);
        blockEntitiesOut = openWriter(blockEntitiesFile);
        sectionsOut = Files.newOutputStream(
                sectionsFile,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        SecureFiles.requirePrivateFile(sectionsFile);
    }

    private static Writer openWriter(Path file) throws IOException {
        Writer writer = Files.newBufferedWriter(
                file,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        SecureFiles.requirePrivateFile(file);
        return writer;
    }

    private void finalizeSession() {
        stoppedNanos = nanoClock.getAsLong();
        stoppedAt = clock.instant().toString();
        droppedExtra.addAndGet(queue.drainDiscarded());
        try {
            flushLines();
        } catch (IOException ignored) {
            // Best effort; the manifest still records the failure reason.
        }
        writeSessionStop();
        try {
            writeIndex();
        } catch (IOException ignored) {
            // Best effort.
        }
        try {
            writeManifest(true);
        } catch (IOException ignored) {
            // Best effort.
        }
        closeQuietly(framesOut);
        closeQuietly(eventsOut);
        closeQuietly(deltasOut);
        closeQuietly(blockEntitiesOut);
        if (sectionsOut != null) {
            try {
                sectionsOut.close();
            } catch (IOException ignored) {
                // Nothing else to do.
            }
        }
    }

    /**
     * Terminal lifecycle event. It is written before the final index/manifest so
     * an offline reader can tell why a session ended without parsing the
     * manifest. Counts exclude this event line itself; the finished manifest is
     * the authoritative final size.
     */
    private void writeSessionStop() {
        if (eventsOut == null) {
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty("tick", lastTick);
        json.addProperty("t", clock.instant().toString());
        json.addProperty("type", "session_stop");
        json.addProperty("trace_id", traceId);
        json.addProperty("stop_reason", stopReason == null ? "unknown" : stopReason);
        json.addProperty("elapsed_ms", elapsedMs());
        json.add("counts", countsJson(diskBytes(), bytesWritten.get()));
        try {
            writeLine(eventsOut, JsonSupport.toJson(json));
            eventsOut.flush();
        } catch (IOException exception) {
            if (stopReason == null) {
                stopReason = "io_error";
            }
        }
    }

    private void closeQuietly(Writer writer) {
        if (writer == null) {
            return;
        }
        try {
            writer.close();
        } catch (IOException ignored) {
            // Nothing else to do.
        }
    }

    private void writeIndex() throws IOException {
        JsonObject root = DebugSectionCodec.formatJson();
        JsonArray entries = new JsonArray();
        for (IndexEntry entry : index.values()) {
            JsonObject item = new JsonObject();
            item.addProperty("dimension", entry.key().dimension());
            item.addProperty("x", entry.key().x());
            item.addProperty("y", entry.key().y());
            item.addProperty("z", entry.key().z());
            item.addProperty("first_tick", entry.firstTick());
            item.addProperty("last_tick", entry.lastTick());
            item.addProperty("stale", entry.stale());
            item.addProperty("observed", entry.observed());
            item.addProperty("offset", entry.offset());
            item.addProperty("length", entry.length());
            item.add("palette", DebugSectionCodec.paletteJson(entry.palette()));
            entries.add(item);
        }
        root.add("sections", entries);
        String content = JsonSupport.toPrettyJson(root);
        SecureFiles.writeAtomically(indexFile, content);
        bytesWritten.addAndGet(content.getBytes(StandardCharsets.UTF_8).length);
        indexDirty = false;
        lastIndexWriteNanos = System.nanoTime();
    }

    private void writeManifest(boolean finishedManifest) throws IOException {
        long baseBytes = diskBytesExcludingManifest();
        long baseWritten = bytesWritten.get();
        long totalBytes = baseBytes;
        long totalWritten = baseWritten;
        String content = buildManifest(finishedManifest, totalBytes, totalWritten);
        // The manifest records its own on-disk size and its own write volume, so
        // the serialized length and the reported counters must agree. Iterate to
        // the fixed point (the digit count converges in one or two rounds).
        int writtenLength = content.getBytes(StandardCharsets.UTF_8).length;
        for (int iteration = 0; iteration < 8; iteration++) {
            long nextBytes = baseBytes + writtenLength;
            long nextWritten = baseWritten + writtenLength;
            if (nextBytes == totalBytes && nextWritten == totalWritten) {
                break;
            }
            totalBytes = nextBytes;
            totalWritten = nextWritten;
            content = buildManifest(finishedManifest, totalBytes, totalWritten);
            writtenLength = content.getBytes(StandardCharsets.UTF_8).length;
        }
        SecureFiles.writeAtomically(manifestFile, content);
        bytesWritten.addAndGet(writtenLength);
    }

    private String buildManifest(boolean finishedManifest, long diskBytes, long writtenBytes) {
        JsonObject json = new JsonObject();
        json.addProperty("format", FORMAT);
        json.addProperty("version", VERSION);
        json.addProperty("session", session);
        json.addProperty("label", label);
        json.addProperty("trace_id", traceId);
        json.addProperty("dir", directory.toAbsolutePath().toString());
        json.addProperty("started_at", startedAt.toString());
        if (finishedManifest) {
            json.addProperty("stopped_at", stoppedAt);
            json.addProperty("stop_reason", stopReason == null ? "unknown" : stopReason);
            json.addProperty("elapsed_ms", elapsedMs());
        }
        JsonObject runtimeJson = runtime.toJson();
        for (Map.Entry<String, com.google.gson.JsonElement> entry : runtimeJson.entrySet()) {
            json.add(entry.getKey(), entry.getValue());
        }
        json.addProperty("initial_dimension", initialDimension);
        JsonArray dimensionArray = new JsonArray();
        for (String dimension : dimensions) {
            dimensionArray.add(dimension);
        }
        json.add("dimensions", dimensionArray);
        json.add("config", config.toJson());
        json.add("counts", countsJson(diskBytes, writtenBytes));
        JsonObject world = new JsonObject();
        world.addProperty("section_format", "silian-debug-sections-v1");
        world.addProperty("section_count", index.size());
        world.add("section_layout", DebugSectionCodec.formatJson());
        json.add("world", world);
        return JsonSupport.toPrettyJson(json);
    }

    private JsonObject countsJson(long diskBytes, long writtenBytes) {
        JsonObject counts = new JsonObject();
        counts.addProperty("frames", frames.get());
        counts.addProperty("sections", sections.get());
        counts.addProperty("block_entities", blockEntities.get());
        counts.addProperty("deltas", deltas.get());
        counts.addProperty("bytes", diskBytes);
        counts.addProperty("bytes_written", writtenBytes);
        counts.addProperty("dropped", dropped());
        return counts;
    }
}
