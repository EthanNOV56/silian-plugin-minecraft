package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.silian.client.JsonSupport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The explicit owner break/place RPC path has no Minecraft runtime in tests, so
 * it is wired through {@link DebugBlockOpHooks}. These tests cover the hooks
 * themselves and drive the shared D1 prediction/confirmation/stability/rollback
 * chain that the explicit path now uses.
 */
final class DebugBlockOpHooksTest {
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-01-02T03:04:05Z"), ZoneOffset.UTC);

    @TempDir
    Path temporaryDirectory;

    private final AtomicLong nano = new AtomicLong(1_000_000L);

    private DebugRecorder recorder(DebugTestWorld world) {
        DebugRecorderConfig config =
                new DebugRecorderConfig(
                        200L * 1024 * 1024, 600L, 1, 2, 0, 0, 4, 4, 524288L, 2048, 16, null);
        return new DebugRecorder(
                temporaryDirectory,
                world,
                () -> new DebugFrame(
                        new DebugFrame.Player(1.5, 1.0, 1.5, 90.0f, 0.0f, true, 20.0, 20, 1, 1, 1),
                        new DebugFrame.Input(true, false, false, false, false, true, false, 1.0f, 0.0f),
                        null,
                        null,
                        null,
                        null),
                new DebugRuntimeInfo("0.1.0-test", "1.21.1", "21.1.265", "test-server", "run", "jar.jar", "abc"),
                config,
                CLOCK,
                nano::get);
    }

    private static DebugTestWorld world() {
        DebugTestWorld world = new DebugTestWorld();
        world.loadSection(0, 0, 0);
        return world;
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

    @Test
    void hooksForwardBothCallsAndContainObserverFailures() {
        List<String> calls = new ArrayList<>();
        DebugBlockOpObserver recording = new DebugBlockOpObserver() {
            @Override
            public void onPrediction(String kind, int x, int y, int z, String blockId) {
                calls.add("prediction:" + kind + ":" + x + "," + y + "," + z + ":" + blockId);
            }

            @Override
            public void onSettled(
                    String kind, int x, int y, int z, String blockId, boolean ok, String reason, int stableTicks) {
                calls.add("settled:" + kind + ":" + ok + ":" + reason + ":" + stableTicks);
            }
        };
        DebugBlockOpHooks.prediction(recording, "place", 1, 64, 2, "minecraft:dirt");
        DebugBlockOpHooks.settled(recording, "place", 1, 64, 2, "minecraft:dirt", false, "place_rejected", 0);
        assertEquals(List.of(
                "prediction:place:1,64,2:minecraft:dirt",
                "settled:place:false:place_rejected:0"), calls);

        DebugBlockOpObserver throwing = new DebugBlockOpObserver() {
            @Override
            public void onPrediction(String kind, int x, int y, int z, String blockId) {
                throw new IllegalStateException("observer must be contained");
            }

            @Override
            public void onSettled(
                    String kind, int x, int y, int z, String blockId, boolean ok, String reason, int stableTicks) {
                throw new IllegalStateException("observer must be contained");
            }
        };
        assertDoesNotThrow(() -> DebugBlockOpHooks.prediction(throwing, "break", 0, 0, 0, "minecraft:stone"));
        assertDoesNotThrow(() -> DebugBlockOpHooks.settled(
                throwing, "break", 0, 0, 0, "minecraft:stone", false, "break_rejected", 0));
        assertDoesNotThrow(() -> DebugBlockOpHooks.prediction(null, "break", 0, 0, 0, "minecraft:stone"));
        assertDoesNotThrow(() -> DebugBlockOpHooks.settled(
                null, "break", 0, 0, 0, "minecraft:stone", false, "break_rejected", 0));
    }

    @Test
    void explicitPlacePredictionReachesConfirmedAndStable() throws Exception {
        DebugTestWorld world = world();
        DebugRecorder recorder = recorder(world);
        DebugStartResult start = recorder.start(null, "tr-explicit");
        recorder.onClientTick();
        recorder.onClientTick();

        DebugBlockOpHooks.prediction(recorder, "place", 2, 1, 2, "minecraft:stone");
        world.setBlock(2, 1, 2, DebugBlockState.of("minecraft:stone"));
        for (int tick = 0; tick < 18; tick++) {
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

        JsonObject prediction = jsonl(directory.resolve("world").resolve("block_deltas.jsonl")).stream()
                .filter(delta -> "l2_block_op".equals(delta.get("source").getAsString()))
                .findFirst()
                .orElseThrow();
        assertTrue(prediction.get("predicted").getAsBoolean());
        assertEquals("place", prediction.get("cause").getAsString());
    }

    @Test
    void explicitBreakUnexpectedReplacementIsRecordedAsRollback() throws Exception {
        DebugTestWorld world = world();
        world.setBlock(3, 1, 2, DebugBlockState.of("minecraft:stone"));
        DebugRecorder recorder = recorder(world);
        DebugStartResult start = recorder.start(null, null);
        recorder.onClientTick();
        recorder.onClientTick();

        DebugBlockOpHooks.prediction(recorder, "break", 3, 1, 2, "minecraft:stone");
        // Something else replaced the target before it became air.
        world.setBlock(3, 1, 2, DebugBlockState.of("minecraft:dirt"));
        recorder.onClientTick();
        recorder.stop();

        Path directory = Path.of(start.dir());
        JsonObject rollback = jsonl(directory.resolve("world").resolve("block_deltas.jsonl")).stream()
                .filter(delta -> "rollback".equals(delta.get("source").getAsString()))
                .findFirst()
                .orElseThrow();
        assertTrue(rollback.get("predicted").getAsBoolean());
        assertEquals("minecraft:stone", rollback.getAsJsonObject("old").get("id").getAsString());
        assertEquals("minecraft:dirt", rollback.getAsJsonObject("new").get("id").getAsString());
        assertFalse(rollback.getAsJsonObject("l2_block_op").get("phase").getAsString().isEmpty());
    }
}
