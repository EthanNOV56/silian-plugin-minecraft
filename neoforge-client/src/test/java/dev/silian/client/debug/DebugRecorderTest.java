package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.silian.client.ClientException;
import dev.silian.client.JsonSupport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DebugRecorderTest {
    private static final String TRACE = "tr-12345678-1234-4321-8765-123456789abc";
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-01-02T03:04:05Z"), ZoneOffset.UTC);

    @TempDir
    Path temporaryDirectory;

    private final AtomicLong nano = new AtomicLong(1_000_000L);

    private static final class TestFrames implements DebugFrameProvider {
        DebugFrame.Nav nav = new DebugFrame.Nav("idle", "v2", 0, 0.0, 0, 0L, null, null, null);
        DebugFrame.Combat combat = new DebugFrame.Combat(
                "idle", null, null, 0, 0, 20.0, false, null, null, null, "auto", "auto");
        DebugFrame.BlockOp blockOp;
        String screen;

        @Override
        public DebugFrame sample() {
            return new DebugFrame(
                    new DebugFrame.Player(1.5, 1.0, 1.5, 90.0f, 0.0f, true, 20.0, 20, 1, 1, 1),
                    new DebugFrame.Input(true, false, false, false, false, true, false, 1.0f, 0.0f),
                    nav,
                    combat,
                    blockOp,
                    screen);
        }
    }

    private DebugTestWorld world() {
        DebugTestWorld world = new DebugTestWorld();
        world.loadSection(0, 0, 0);
        return world;
    }

    private DebugRecorderConfig config(long maxBytes, long maxSeconds) {
        return new DebugRecorderConfig(
                maxBytes, maxSeconds, 1, 2, 0, 0, 4, 4, 524288L, 2048, 16, null);
    }

    private DebugRecorder recorder(
            DebugTestWorld world, DebugFrameProvider frames, DebugRecorderConfig config) {
        return new DebugRecorder(
                temporaryDirectory,
                world,
                frames,
                new DebugRuntimeInfo("0.1.0-test", "1.21.1", "21.1.265", "test-server", "run", "jar.jar", "abc"),
                config,
                CLOCK,
                nano::get);
    }

    private static JsonObject manifest(Path directory) throws Exception {
        return JsonSupport.parseObject(Files.readString(directory.resolve("manifest.json")));
    }

    private static List<JsonObject> jsonl(Path file) throws Exception {
        List<JsonObject> lines = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                lines.add(JsonSupport.parseObject(line));
            }
        }
        return lines;
    }

    private static void awaitNotRecording(DebugRecorder recorder) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (recorder.status().recording() && System.currentTimeMillis() < deadline) {
            Thread.sleep(5L);
        }
        assertFalse(recorder.status().recording());
    }

    /** The writer marks status non-recording as soon as a limit trips; wait for the final manifest. */
    private static JsonObject awaitFinalManifest(Path directory) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                JsonObject manifest = manifest(directory);
                if (manifest.has("stop_reason")) {
                    return manifest;
                }
            } catch (Exception ignored) {
                // Manifest is being replaced atomically.
            }
            Thread.sleep(5L);
        }
        return manifest(directory);
    }

    /** Exact sum of the seven artifacts a session owns, including the manifest itself. */
    private static long diskUsage(Path directory) throws Exception {
        Path world = directory.resolve("world");
        return Files.size(directory.resolve("manifest.json"))
                + Files.size(directory.resolve("frames.jsonl"))
                + Files.size(directory.resolve("events.jsonl"))
                + Files.size(world.resolve("sections.bin"))
                + Files.size(world.resolve("sections.index.json"))
                + Files.size(world.resolve("block_deltas.jsonl"))
                + Files.size(world.resolve("block_entities.jsonl"));
    }

    private static JsonObject sessionStopEvent(Path directory) throws Exception {
        return jsonl(directory.resolve("events.jsonl")).stream()
                .filter(event -> "session_stop".equals(event.get("type").getAsString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("events.jsonl has no session_stop event"));
    }

    @Test
    void offByDefaultCreatesNothingAndAllocatesNoSession() {
        DebugTestWorld world = world();
        TestFrames frames = new TestFrames();
        DebugRecorder recorder = recorder(world, frames, config(200L * 1024 * 1024, 600));
        for (int tick = 0; tick < 20; tick++) {
            recorder.onClientTick();
            nano.addAndGet(50_000_000L);
        }
        assertFalse(Files.exists(temporaryDirectory.resolve("silian-debug")));
        DebugStatus status = recorder.status();
        assertFalse(status.recording());
        assertNull(status.session());
        assertNull(status.dir());
        assertEquals(0L, status.frames());
    }

    @Test
    void startIsIdempotentAndManifestCarriesTraceAndVersions() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult first = recorder.start("  label  ", TRACE);
        DebugStartResult second = recorder.start("ignored", TRACE);
        assertEquals(first, second);
        assertTrue(first.dir().endsWith(first.session()));
        assertEquals(TRACE, first.traceId());

        recorder.onClientTick();
        recorder.onClientTick();
        DebugStopResult stop = recorder.stop();
        assertTrue(stop.ok());
        assertNotNull(stop.stoppedAt());

        JsonObject manifest = manifest(Path.of(first.dir()));
        assertEquals("silian-mc-debug-v1", manifest.get("format").getAsString());
        assertEquals(1, manifest.get("version").getAsInt());
        assertEquals(first.session(), manifest.get("session").getAsString());
        assertEquals("label", manifest.get("label").getAsString());
        assertEquals(TRACE, manifest.get("trace_id").getAsString());
        assertEquals("0.1.0-test", manifest.get("mod_version").getAsString());
        assertEquals("1.21.1", manifest.get("minecraft_version").getAsString());
        assertEquals("21.1.265", manifest.get("neo_forge_version").getAsString());
        assertEquals("jar.jar", manifest.getAsJsonObject("jar").get("name").getAsString());
        assertEquals("abc", manifest.getAsJsonObject("jar").get("sha256").getAsString());
        assertEquals("manual", manifest.get("stop_reason").getAsString());
        assertTrue(manifest.has("stopped_at"));
        assertTrue(manifest.has("config"));
        assertEquals(stop.frames(), manifest.getAsJsonObject("counts").get("frames").getAsLong());
        assertEquals("manual", stop.stopReason());
        JsonObject sessionStop = sessionStopEvent(Path.of(first.dir()));
        assertEquals("manual", sessionStop.get("stop_reason").getAsString());
        assertEquals(stop.frames(), sessionStop.getAsJsonObject("counts").get("frames").getAsLong());
        assertTrue(sessionStop.getAsJsonObject("counts").has("bytes_written"));
    }

    @Test
    void framesEventsSectionsAndDeltasAreWrittenWithTrace() throws Exception {
        DebugTestWorld world = world();
        TestFrames frames = new TestFrames();
        DebugRecorder recorder = recorder(world, frames, config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start("trace-test", TRACE);
        recorder.onClientTick();
        recorder.onClientTick();
        world.setBlock(2, 1, 2, DebugBlockState.of("minecraft:stone"));
        frames.nav = new DebugFrame.Nav("navigating", "v2", 3, 5.0, 1, 2L, null, null, null);
        recorder.onClientTick();
        recorder.onClientTick();
        DebugStopResult stop = recorder.stop();
        assertTrue(stop.ok());
        assertTrue(stop.frames() >= 2);
        assertTrue(stop.sections() >= 1);
        assertTrue(stop.deltas() >= 1);

        Path directory = Path.of(start.dir());
        List<JsonObject> frameLines = jsonl(directory.resolve("frames.jsonl"));
        assertFalse(frameLines.isEmpty());
        for (JsonObject frame : frameLines) {
            assertEquals(TRACE, frame.get("trace_id").getAsString());
            assertTrue(frame.has("tick"));
            assertEquals(OVERWORLD, frame.get("dimension").getAsString());
            assertTrue(frame.has("player"));
            assertTrue(frame.has("input"));
            assertTrue(frame.has("nav"));
        }
        List<JsonObject> events = jsonl(directory.resolve("events.jsonl"));
        assertTrue(events.stream().anyMatch(event -> "session_start".equals(event.get("type").getAsString())));
        assertTrue(events.stream().anyMatch(event -> "dimension".equals(event.get("type").getAsString())));
        assertTrue(events.stream().anyMatch(event -> "section_load".equals(event.get("type").getAsString())));
        assertTrue(events.stream().anyMatch(event -> "nav".equals(event.get("type").getAsString())));
        for (JsonObject event : events) {
            assertEquals(TRACE, event.get("trace_id").getAsString());
        }

        byte[] sections = Files.readAllBytes(directory.resolve("world").resolve("sections.bin"));
        assertEquals(stop.sections() * DebugSectionCodec.SECTION_BYTES, sections.length);
        DebugSectionCodec.DecodedSection decoded = DebugSectionCodec.decode(sections);
        assertTrue(decoded.observed(0));

        JsonObject index = JsonSupport.parseObject(
                Files.readString(directory.resolve("world").resolve("sections.index.json")));
        JsonArray entries = index.getAsJsonArray("sections");
        assertEquals(stop.sections(), entries.size());
        JsonObject entry = entries.get(0).getAsJsonObject();
        assertEquals(0, entry.get("offset").getAsLong());
        assertEquals(DebugSectionCodec.SECTION_BYTES, entry.get("length").getAsInt());
        assertEquals(4096, entry.get("observed").getAsInt());
        assertEquals("minecraft:air", entry.getAsJsonArray("palette").get(0).getAsJsonObject().get("id").getAsString());

        List<JsonObject> deltas = jsonl(directory.resolve("world").resolve("block_deltas.jsonl"));
        JsonObject stoneDelta = deltas.stream()
                .filter(delta -> "diff".equals(delta.get("source").getAsString()))
                .filter(delta -> delta.getAsJsonObject("pos").get("x").getAsInt() == 2)
                .findFirst()
                .orElseThrow();
        assertEquals(1, stoneDelta.getAsJsonObject("pos").get("y").getAsInt());
        assertEquals("minecraft:stone", stoneDelta.getAsJsonObject("new").get("id").getAsString());
        assertEquals("minecraft:air", stoneDelta.getAsJsonObject("old").get("id").getAsString());
        assertTrue(stoneDelta.get("seq").getAsLong() >= 1L);
    }

    @Test
    void sameTickMultipleDeltasKeepIncreasingSequence() throws Exception {
        DebugTestWorld world = world();
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.onClientTick();
        recorder.onClientTick();
        world.setBlock(2, 1, 2, DebugBlockState.of("minecraft:stone"));
        world.setBlock(3, 1, 2, DebugBlockState.of("minecraft:dirt"));
        recorder.onClientTick();
        recorder.onClientTick();
        recorder.stop();

        List<JsonObject> deltas = jsonl(Path.of(start.dir()).resolve("world").resolve("block_deltas.jsonl"));
        List<JsonObject> sameTick = deltas.stream()
                .filter(delta -> "diff".equals(delta.get("source").getAsString()))
                .toList();
        assertEquals(2, sameTick.size());
        assertEquals(sameTick.get(0).get("tick").getAsLong(), sameTick.get(1).get("tick").getAsLong());
        assertEquals(sameTick.get(0).get("seq").getAsLong() + 1L, sameTick.get(1).get("seq").getAsLong());
    }

    @Test
    void statusTracksActiveAndLastSession() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStatus idle = recorder.status();
        assertFalse(idle.recording());
        assertEquals(200.0, idle.maxMb());
        assertEquals(600L, idle.maxSeconds());

        DebugStartResult start = recorder.start(null, TRACE);
        DebugStatus active = recorder.status();
        assertTrue(active.recording());
        assertEquals(start.session(), active.session());
        assertEquals(start.dir(), active.dir());
        assertEquals(TRACE, active.traceId());

        recorder.onClientTick();
        recorder.stop();
        DebugStatus stopped = recorder.status();
        assertFalse(stopped.recording());
        assertEquals(start.session(), stopped.session());
        assertTrue(stopped.elapsedMs() >= 0L);
    }

    @Test
    void statusExposesSamplingCountersAndTheWorstTickGap() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        recorder.start(null, null);
        recorder.onClientTick();
        nano.addAndGet(1_500_000_000L);
        recorder.onClientTick();

        DebugStatus status = recorder.status();
        assertTrue(status.recording());
        assertTrue(status.sectionsCaptured() >= 1L, "the first pass probed the tracked section");
        assertEquals(0L, status.sectionsChanged(), "unchanged sections are not counted as changes");
        assertTrue(status.sampleMs() >= 0L);
        assertTrue(status.maxSampleMs() >= status.sampleMs());
        assertTrue(status.maxGapMs() >= 1500L, "the injected 1.5s tick gap must be visible");
        assertTrue(status.toJson().has("sample_ms"));
        assertTrue(status.toJson().has("max_gap_ms"));
        assertTrue(status.toJson().has("sections_captured"));
        recorder.stop();
    }

    @Test
    void periodicPerformanceEventHasCountersButNoCoordinates() throws Exception {
        DebugTestWorld world = world();
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        for (int tick = 0; tick < 100; tick++) {
            recorder.onClientTick();
        }
        recorder.stop();

        List<JsonObject> events = jsonl(Path.of(start.dir()).resolve("events.jsonl"));
        JsonObject perf = events.stream()
                .filter(event -> "debug_perf".equals(event.get("type").getAsString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("events.jsonl has no debug_perf event"));
        assertTrue(perf.has("sample_ms"));
        assertTrue(perf.has("max_gap_ms"));
        assertTrue(perf.has("sections_captured"));
        assertEquals(0L, perf.get("sections_changed").getAsLong());
        assertTrue(perf.get("sections_captured").getAsLong() >= 1L);
        assertFalse(perf.has("x"));
        assertFalse(perf.has("y"));
        assertFalse(perf.has("z"));
        assertNull(perf.get("dimension"));
    }

    @Test
    void stopWithoutSessionIsNotRecording() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStopResult stop = recorder.stop();
        assertFalse(stop.ok());
        assertEquals("not_recording", stop.error());
        assertNull(stop.session());
        // A stopped session cannot be stopped twice.
        recorder.start(null, null);
        assertTrue(recorder.stop().ok());
        assertFalse(recorder.stop().ok());
    }

    @Test
    void startAfterStopCreatesANewSession() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult first = recorder.start("one", null);
        assertTrue(recorder.stop().ok());
        assertEquals("one", manifest(Path.of(first.dir())).get("label").getAsString());
        DebugStartResult second = recorder.start("two", null);
        assertFalse(first.session().equals(second.session()));
        assertTrue(recorder.stop().ok());
        assertEquals("two", manifest(Path.of(second.dir())).get("label").getAsString());
    }

    @Test
    void framesAndStatusCarryTheCurrentScreenId() throws Exception {
        TestFrames frames = new TestFrames();
        frames.screen = "net.minecraft.client.gui.screens.inventory.CraftingScreen";
        DebugRecorder recorder = recorder(world(), frames, config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        assertNull(recorder.status().screen(), "no screen is known before the first tick");
        recorder.onClientTick();
        assertEquals(
                "net.minecraft.client.gui.screens.inventory.CraftingScreen",
                recorder.status().screen());
        frames.screen = null;
        recorder.onClientTick();
        assertNull(recorder.status().screen());
        recorder.stop();

        List<JsonObject> lines = jsonl(Path.of(start.dir()).resolve("frames.jsonl"));
        assertEquals(2, lines.size());
        assertEquals(
                "net.minecraft.client.gui.screens.inventory.CraftingScreen",
                lines.get(0).get("screen").getAsString());
        assertTrue(lines.get(1).get("screen").isJsonNull());
    }

    @Test
    void aTitleScreenFrameIsExplainedByScreenWithoutInventingPlayerOrInput() throws Exception {
        DebugFrameProvider titleFrames = () -> new DebugFrame(
                null, null, null, null, null, "net.minecraft.client.gui.screens.TitleScreen");
        DebugRecorder recorder = recorder(world(), titleFrames, config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.onClientTick();
        recorder.onClientTick();
        recorder.stop();

        JsonObject frame = jsonl(Path.of(start.dir()).resolve("frames.jsonl")).get(0);
        assertEquals("net.minecraft.client.gui.screens.TitleScreen", frame.get("screen").getAsString());
        assertFalse(frame.has("player"));
        assertFalse(frame.has("input"));
    }

    @Test
    void worldUnloadFlushesAndStopsWithWorldUnloadReason() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, TRACE);
        for (int tick = 0; tick < 6; tick++) {
            recorder.onClientTick();
        }
        recorder.worldUnload();

        DebugStatus status = recorder.status();
        assertFalse(status.recording());
        assertEquals("world_unload", status.stopReason());
        long framesAtStop = status.frames();
        assertTrue(framesAtStop > 0L);
        // The writer is flushed before worldUnload returns.
        assertFalse(jsonl(Path.of(start.dir()).resolve("frames.jsonl")).isEmpty());

        JsonObject manifest = awaitFinalManifest(Path.of(start.dir()));
        assertEquals("world_unload", manifest.get("stop_reason").getAsString());
        JsonObject sessionStop = sessionStopEvent(Path.of(start.dir()));
        assertEquals("world_unload", sessionStop.get("stop_reason").getAsString());
        assertTrue(sessionStop.get("tick").getAsLong() > 0L);

        // No auto-resume on later title-screen/client ticks; a new start is explicit.
        recorder.onClientTick();
        recorder.onClientTick();
        assertEquals(framesAtStop, recorder.status().frames());
        assertFalse(recorder.status().recording());
    }

    @Test
    void shutdownFlushesAndStopsWithShutdownReason() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.onClientTick();
        recorder.onClientTick();
        recorder.shutdown();
        assertFalse(recorder.status().recording());
        assertEquals("shutdown", recorder.status().stopReason());
        assertEquals("shutdown", manifest(Path.of(start.dir())).get("stop_reason").getAsString());
        assertEquals("shutdown", sessionStopEvent(Path.of(start.dir())).get("stop_reason").getAsString());
    }

    @Test
    void ioErrorStopIsReportedInManifestAndSessionStopEvent() throws Exception {
        DebugTestWorld world = world();
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        Path directory = Path.of(start.dir());
        // Wait for the initial manifest, then replace the index path with a
        // non-empty directory so the next atomic index rewrite fails. No tick
        // has run yet, so there is no pending flush racing this setup. The
        // already-open JSONL writers stay usable, so a session_stop event is
        // still flushed; the manifest records io_error.
        for (int attempt = 0; attempt < 200 && !Files.exists(directory.resolve("manifest.json")); attempt++) {
            Thread.sleep(5L);
        }
        Path indexPath = directory.resolve("world").resolve("sections.index.json");
        Files.deleteIfExists(indexPath);
        Files.createDirectory(indexPath);
        Files.writeString(indexPath.resolve("blocker"), "x");
        for (int tick = 0; tick < 12; tick++) {
            world.setBlock(2, 1, 2, DebugBlockState.of("minecraft:stone"));
            recorder.onClientTick();
        }
        awaitNotRecording(recorder);
        JsonObject manifest = awaitFinalManifest(directory);
        assertEquals("io_error", manifest.get("stop_reason").getAsString());
        assertEquals("io_error", sessionStopEvent(directory).get("stop_reason").getAsString());
        assertEquals("io_error", recorder.status().stopReason());
    }

    @Test
    void stopReasonsAreNormalizedToTheDocumentedSet() {
        assertEquals("manual", DebugWriter.normalizeStopReason("explicit"));
        assertEquals("manual", DebugWriter.normalizeStopReason("made_up"));
        assertEquals("manual", DebugWriter.normalizeStopReason(null));
        for (String reason : DebugWriter.STOP_REASONS) {
            assertEquals(reason, DebugWriter.normalizeStopReason(reason));
        }
    }

    @Test
    void predictionConfirmationAndStabilityWindowAreRecorded() throws Exception {
        DebugTestWorld world = world();
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, TRACE);
        recorder.onClientTick(); // load section
        recorder.onPrediction("place", 2, 1, 2, "minecraft:stone");
        world.setBlock(2, 1, 2, DebugBlockState.of("minecraft:stone"));
        for (int tick = 0; tick < 16; tick++) {
            recorder.onClientTick();
        }
        DebugStopResult stop = recorder.stop();
        assertTrue(stop.ok());

        Path directory = Path.of(start.dir());
        List<JsonObject> events = jsonl(directory.resolve("events.jsonl"));
        assertTrue(events.stream().anyMatch(event ->
                "block_op".equals(event.get("type").getAsString())
                        && "prediction".equals(event.get("phase").getAsString())));
        assertTrue(events.stream().anyMatch(event ->
                "block_op".equals(event.get("type").getAsString())
                        && "confirmed".equals(event.get("phase").getAsString())));
        assertTrue(events.stream().anyMatch(event ->
                "block_op".equals(event.get("type").getAsString())
                        && "stable".equals(event.get("phase").getAsString())
                        && event.get("stable_ticks").getAsInt() == 12));

        List<JsonObject> deltas = jsonl(directory.resolve("world").resolve("block_deltas.jsonl"));
        JsonObject prediction = deltas.stream()
                .filter(delta -> "l2_block_op".equals(delta.get("source").getAsString()))
                .findFirst()
                .orElseThrow();
        assertTrue(prediction.get("predicted").getAsBoolean());
        assertEquals("place", prediction.get("cause").getAsString());
        assertEquals("place", prediction.getAsJsonObject("l2_block_op").get("kind").getAsString());
        assertEquals("minecraft:stone",
                prediction.getAsJsonObject("l2_block_op").get("expected_id").getAsString());
    }

    @Test
    void rollbackAfterConfirmationIsRecordedAsRollback() throws Exception {
        DebugTestWorld world = world();
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.onClientTick();
        recorder.onPrediction("place", 3, 1, 2, "minecraft:stone");
        world.setBlock(3, 1, 2, DebugBlockState.of("minecraft:stone"));
        recorder.onClientTick();
        world.setBlock(3, 1, 2, DebugBlockState.AIR);
        recorder.onClientTick();
        recorder.onSettled("place", 3, 1, 2, "minecraft:stone", false, "place_rolled_back", 0);
        recorder.onClientTick();
        DebugStopResult stop = recorder.stop();
        assertTrue(stop.ok());

        Path directory = Path.of(start.dir());
        List<JsonObject> deltas = jsonl(directory.resolve("world").resolve("block_deltas.jsonl"));
        JsonObject rollback = deltas.stream()
                .filter(delta -> "rollback".equals(delta.get("source").getAsString()))
                .findFirst()
                .orElseThrow();
        assertTrue(rollback.get("predicted").getAsBoolean());
        assertEquals("minecraft:stone", rollback.getAsJsonObject("old").get("id").getAsString());
        assertEquals("minecraft:air", rollback.getAsJsonObject("new").get("id").getAsString());
        List<JsonObject> events = jsonl(directory.resolve("events.jsonl"));
        assertTrue(events.stream().anyMatch(event ->
                "block_op".equals(event.get("type").getAsString())
                        && "rollback".equals(event.get("phase").getAsString())));
    }

    @Test
    void rpcEventsRecordOnlyMethodOkErrorDuration() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.recordRpc("status", true, null, 4L);
        recorder.recordRpc("navigate", false, "no_path", 9L);
        recorder.stop();

        List<JsonObject> events = jsonl(Path.of(start.dir()).resolve("events.jsonl"));
        List<JsonObject> rpc = events.stream()
                .filter(event -> "rpc".equals(event.get("type").getAsString()))
                .toList();
        assertEquals(2, rpc.size());
        JsonObject failed = rpc.stream()
                .filter(event -> "navigate".equals(event.get("method").getAsString()))
                .findFirst()
                .orElseThrow();
        assertEquals(false, failed.get("ok").getAsBoolean());
        assertEquals("no_path", failed.get("error").getAsString());
        assertEquals(9L, failed.get("duration_ms").getAsLong());
        assertFalse(failed.has("body"));
        assertFalse(failed.has("response"));
        assertFalse(failed.has("request"));
    }

    @Test
    void sectionUnloadAndDimensionChangeEventsAreWritten() throws Exception {
        DebugTestWorld world = world();
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.onClientTick();
        recorder.onClientTick();
        world.unloadSection(0, 0, 0);
        recorder.onClientTick();
        recorder.onClientTick();
        world.dimension = NETHER;
        world.loadSection(0, 0, 0);
        recorder.onClientTick();
        recorder.onClientTick();
        recorder.stop();

        List<JsonObject> events = jsonl(Path.of(start.dir()).resolve("events.jsonl"));
        assertTrue(events.stream().anyMatch(event -> "section_unload".equals(event.get("type").getAsString())));
        assertTrue(events.stream().anyMatch(event ->
                "dimension".equals(event.get("type").getAsString())
                        && NETHER.equals(event.get("dimension").getAsString())));
    }

    @Test
    void blockEntitiesAreRecordedWithoutNbtPayloads() throws Exception {
        DebugTestWorld world = world();
        world.setBlockEntity(new DebugBlockEntity(
                1, 1, 1, "minecraft:chest", "hash-only", Map.of("id", "minecraft:chest")));
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.onClientTick();
        recorder.onClientTick();
        recorder.stop();

        List<JsonObject> entities = jsonl(
                Path.of(start.dir()).resolve("world").resolve("block_entities.jsonl"));
        assertEquals(1, entities.size());
        assertEquals("minecraft:chest", entities.get(0).get("type").getAsString());
        assertEquals("hash-only", entities.get(0).get("data_hash").getAsString());
        assertTrue(entities.get(0).get("data_available").getAsBoolean());
        assertFalse(entities.get(0).has("nbt"));
        assertFalse(JsonSupport.toJson(entities.get(0)).contains("Items"));
    }

    @Test
    void emptyBlockEntityTagDoesNotClaimAContentHash() throws Exception {
        DebugTestWorld world = world();
        world.setBlockEntity(new DebugBlockEntity(1, 1, 1, "minecraft:banner", null, Map.of()));
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.onClientTick();
        recorder.onClientTick();
        recorder.stop();

        List<JsonObject> entities = jsonl(
                Path.of(start.dir()).resolve("world").resolve("block_entities.jsonl"));
        assertEquals(1, entities.size());
        JsonObject entity = entities.get(0);
        assertEquals("minecraft:banner", entity.get("type").getAsString());
        assertTrue(entity.get("data_hash").isJsonNull());
        assertFalse(entity.get("data_available").getAsBoolean());
        assertTrue(entity.getAsJsonObject("fields").isEmpty());
        assertFalse(JsonSupport.toJson(entity).contains("44136fa355b3678a"));
    }

    @Test
    void bytesCountCurrentDiskSizeAndIndexRewritesDoNotInflate() throws Exception {
        DebugTestWorld world = world();
        DebugRecorder recorder = recorder(world, new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        for (int tick = 0; tick < 80; tick++) {
            world.setBlock(1 + tick % 8, 1, 1 + (tick / 8), DebugBlockState.of("minecraft:stone"));
            recorder.onClientTick();
            recorder.onClientTick();
        }
        DebugStopResult stop = recorder.stop();
        assertTrue(stop.ok());
        Path directory = Path.of(start.dir());
        long onDisk = diskUsage(directory);

        DebugStatus status = recorder.status();
        assertEquals(onDisk, status.bytes(), "status.bytes must be the exact on-disk size");
        assertTrue(
                status.bytesWritten() > status.bytes(),
                "rewritten index/manifest content must count only once in bytes");

        JsonObject manifest = manifest(directory);
        JsonObject counts = manifest.getAsJsonObject("counts");
        assertEquals(onDisk, counts.get("bytes").getAsLong());
        assertEquals(status.bytesWritten(), counts.get("bytes_written").getAsLong());
        assertEquals(onDisk, stop.bytes());
    }

    @Test
    void maxBytesAutoStopsAndFinalizesManifest() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(2_000L, 600));
        DebugStartResult start = recorder.start(null, null);
        for (int tick = 0; tick < 100; tick++) {
            recorder.onClientTick();
        }
        awaitNotRecording(recorder);
        JsonObject manifest = awaitFinalManifest(Path.of(start.dir()));
        assertEquals("max_bytes", manifest.get("stop_reason").getAsString());
        assertTrue(manifest.getAsJsonObject("counts").get("bytes").getAsLong() >= 2_000L);
        assertEquals(
                "max_bytes", sessionStopEvent(Path.of(start.dir())).get("stop_reason").getAsString());
        assertFalse(recorder.stop().ok(), "an auto-stopped session is no longer recording");
    }

    @Test
    void maxSecondsAutoStops() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 1));
        DebugStartResult start = recorder.start(null, null);
        nano.addAndGet(2_000_000_000L);
        awaitNotRecording(recorder);
        JsonObject manifest = awaitFinalManifest(Path.of(start.dir()));
        assertEquals("max_seconds", manifest.get("stop_reason").getAsString());
        assertEquals(
                "max_seconds", sessionStopEvent(Path.of(start.dir())).get("stop_reason").getAsString());
    }

    @Test
    void autoStopReasonIsVisibleInStatusBeforeTheManifestIsRead() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 1));
        recorder.start(null, null);
        nano.addAndGet(2_000_000_000L);
        awaitNotRecording(recorder);
        assertEquals("max_seconds", recorder.status().stopReason());
    }

    @Test
    void sessionStopIsTheLastEventLine() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult start = recorder.start(null, null);
        recorder.recordRpc("status", true, null, 1L);
        recorder.onClientTick();
        recorder.worldUnload();
        List<JsonObject> events = jsonl(Path.of(start.dir()).resolve("events.jsonl"));
        assertFalse(events.isEmpty());
        JsonObject last = events.get(events.size() - 1);
        assertEquals("session_stop", last.get("type").getAsString());
        assertEquals("world_unload", last.get("stop_reason").getAsString());
    }

    @Test
    void lifecycleStopsAreNoOpsWhenNotRecording() {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        recorder.worldUnload();
        recorder.shutdown();
        assertFalse(recorder.status().recording());
        assertNull(recorder.status().session());
    }

    @Test
    void anExplicitStartAfterWorldUnloadCreatesANewSession() throws Exception {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        DebugStartResult first = recorder.start(null, null);
        recorder.onClientTick();
        recorder.worldUnload();
        assertEquals("world_unload", manifest(Path.of(first.dir())).get("stop_reason").getAsString());

        DebugStartResult second = recorder.start("resume", null);
        assertFalse(first.session().equals(second.session()));
        recorder.onClientTick();
        assertTrue(recorder.stop().ok());
        assertEquals("resume", manifest(Path.of(second.dir())).get("label").getAsString());
        assertEquals("manual", manifest(Path.of(second.dir())).get("stop_reason").getAsString());
    }

    @Test
    void labelAndTraceValidationIsBounded() {
        DebugRecorder recorder = recorder(world(), new TestFrames(), config(200L * 1024 * 1024, 600));
        assertThrows(ClientException.class, () -> recorder.start("x".repeat(65), null));
        assertThrows(ClientException.class, () -> recorder.start(null, "bad trace id"));
        assertThrows(ClientException.class, () -> recorder.start(null, "x".repeat(129)));
    }
}
