package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

final class DebugPredictionTrackerTest {
    private static final String DIMENSION = "minecraft:overworld";
    private static final DebugBlockState STONE = DebugBlockState.of("minecraft:stone");

    private static final class Capture implements DebugPredictionTracker.Sink {
        final List<String> predictions = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        final List<String> rollbacks = new ArrayList<>();
        DebugBlockState rollbackOld;
        DebugBlockState rollbackNew;
        String rollbackKind;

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
            predictions.add(kind + "@" + tick + ":" + expectedId);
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
            events.add(phase + ":" + kind + ":" + ok + ":" + stableTicks + ":" + reason);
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
            rollbacks.add(kind + "@" + tick);
            rollbackOld = oldState;
            rollbackNew = newState;
            rollbackKind = kind;
        }
    }

    private static DebugTestWorld world() {
        DebugTestWorld world = new DebugTestWorld();
        world.loadSection(0, 0, 0);
        return world;
    }

    @Test
    void placeIsConfirmedThenStableAfterTwelveTicks() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "place", 2, 1, 2, "minecraft:stone",
                DebugBlockState.AIR, STONE, 10L, capture);
        assertEquals(1, capture.predictions.size());
        assertEquals(1, tracker.pendingCount());

        tracker.tick(11L, world, capture);
        assertTrue(capture.events.isEmpty(), "no event before the world shows the prediction");

        world.setBlock(2, 1, 2, STONE);
        tracker.tick(12L, world, capture);
        assertTrue(capture.events.contains("confirmed:place:true:0:null"));

        tracker.tick(23L, world, capture);
        assertFalse(capture.events.stream().anyMatch(event -> event.startsWith("stable")),
                "stability needs 12 observed ticks after confirmation");
        tracker.tick(24L, world, capture);
        assertTrue(capture.events.contains("stable:place:true:12:null"));
        assertEquals(0, tracker.pendingCount());
        assertTrue(capture.rollbacks.isEmpty());
    }

    @Test
    void breakConfirmationNeedsNoStabilityWindow() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "break", 4, 0, 4, DebugBlockState.AIR.id(),
                STONE, DebugBlockState.AIR, 1L, capture);
        tracker.tick(2L, world, capture);
        assertTrue(capture.events.contains("confirmed:break:true:0:null"));
        assertEquals(0, tracker.pendingCount());
    }

    @Test
    void confirmedPlaceThatRevertsIsRecordedAsRollbackDelta() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "place", 3, 0, 3, "minecraft:stone",
                DebugBlockState.AIR, STONE, 5L, capture);
        world.setBlock(3, 0, 3, STONE);
        tracker.tick(6L, world, capture);
        assertTrue(capture.events.contains("confirmed:place:true:0:null"));

        world.setBlock(3, 0, 3, DebugBlockState.AIR);
        tracker.tick(7L, world, capture);
        assertEquals(1, capture.rollbacks.size());
        assertEquals("place@7", capture.rollbacks.get(0));
        assertTrue(capture.events.contains("rollback:place:false:0:place_rolled_back"));
        assertEquals(0, tracker.pendingCount());
        assertEquals(STONE, capture.rollbackOld);
        assertEquals(DebugBlockState.AIR, capture.rollbackNew);
    }

    @Test
    void unexpectedChangeBeforeConfirmationIsRollback() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "place", 1, 0, 1, "minecraft:stone",
                DebugBlockState.AIR, STONE, 1L, capture);
        world.setBlock(1, 0, 1, DebugBlockState.of("minecraft:dirt"));
        tracker.tick(2L, world, capture);
        assertEquals(1, capture.rollbacks.size());
        assertTrue(capture.events.contains("rollback:place:false:0:place_unexpected_change"));
        assertEquals(0, tracker.pendingCount());
    }

    @Test
    void missingObservationTimesOutWithinBoundedWindow() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "place", 1, 0, 1, "minecraft:stone",
                DebugBlockState.AIR, STONE, 1L, capture);
        tracker.tick(1L + DebugPredictionTracker.CONFIRM_WINDOW_TICKS + 1L, world, capture);
        assertTrue(capture.events.contains("timeout:place:false:0:place_timeout"));
        assertTrue(capture.rollbacks.isEmpty());
        assertEquals(0, tracker.pendingCount());
    }

    @Test
    void settleRollbackKeepsPredictionForDiffObservation() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "place", 0, 0, 0, "minecraft:stone",
                DebugBlockState.AIR, STONE, 1L, capture);
        world.setBlock(0, 0, 0, STONE);
        tracker.tick(2L, world, capture);
        // The adapter observed the server rollback before the section diff did.
        world.setBlock(0, 0, 0, DebugBlockState.AIR);
        tracker.settle(DIMENSION, "place", 0, 0, 0, false, "place_rolled_back", 0, 3L, capture);
        assertTrue(capture.events.stream().anyMatch(event -> event.startsWith("settled:place:false")));
        tracker.tick(4L, world, capture);
        assertEquals(1, capture.rollbacks.size());
        assertTrue(capture.events.contains("rollback:place:false:0:place_rolled_back"));
        assertEquals(0, tracker.pendingCount());
    }

    @Test
    void settleSuccessRemovesPendingImmediately() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "break", 0, 0, 0, "minecraft:stone",
                STONE, DebugBlockState.AIR, 1L, capture);
        tracker.settle(DIMENSION, "break", 0, 0, 0, true, "break_confirmed", 0, 2L, capture);
        assertEquals(0, tracker.pendingCount());
        tracker.tick(3L, world, capture);
        assertTrue(capture.rollbacks.isEmpty());
    }

    @Test
    void wrongDimensionIsIgnoredUntilTheDimensionReturns() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "place", 1, 0, 1, "minecraft:stone",
                DebugBlockState.AIR, STONE, 1L, capture);
        world.dimension = "minecraft:the_nether";
        tracker.tick(2L, world, capture);
        assertTrue(capture.events.isEmpty());
        assertEquals(1, tracker.pendingCount());
        world.dimension = DIMENSION;
        world.setBlock(1, 0, 1, STONE);
        tracker.tick(3L, world, capture);
        assertTrue(capture.events.contains("confirmed:place:true:0:null"));
    }

    @Test
    void clearDropsPendingPredictions() {
        DebugTestWorld world = world();
        Capture capture = new Capture();
        DebugPredictionTracker tracker = new DebugPredictionTracker();
        tracker.start(
                DIMENSION, "place", 1, 0, 1, "minecraft:stone",
                DebugBlockState.AIR, STONE, 1L, capture);
        assertTrue(tracker.isPending(DIMENSION, 1, 0, 1));
        tracker.clear();
        assertFalse(tracker.isPending(DIMENSION, 1, 0, 1));
    }
}
