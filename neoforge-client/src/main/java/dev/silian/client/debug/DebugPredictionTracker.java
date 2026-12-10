package dev.silian.client.debug;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Best-effort prediction/rollback tracker for L2 block operations.
 *
 * <p>{@code MinecraftNavBlockOps} reports every break/place start and settlement
 * through {@link DebugBlockOpObserver}. A start records the live block state
 * (old), the expected block id (air for break, the placed id for place) and a
 * {@code l2_block_op} prediction delta. Every client tick the tracker re-reads
 * the predicted position, so the exact rollback tick is observable even
 * between section-diff samples:
 *
 * <ul>
 *   <li>the expected id appears: {@code confirmed};</li>
 *   <li>a place keeps the expected id for {@code PLACE_STABILITY_TICKS=12}
 *       consecutive observations: {@code stable} (the same window the adapter
 *       requires before DONE);</li>
 *   <li>the expected id is replaced before the window ends: a {@code rollback}
 *       delta is emitted and the pending prediction is dropped;</li>
 *   <li>nothing changes within {@link #CONFIRM_WINDOW_TICKS}: {@code timeout}.</li>
 * </ul>
 *
 * <p>The tracker is heuristic by design: a player change in the same window can
 * look like a rollback. The recording keeps both the adapter settlement event
 * and the observed delta so the two can be compared offline.
 */
final class DebugPredictionTracker {
    /** Mirror of the live adapter's place stability window. */
    static final int PLACE_STABILITY_TICKS = 12;

    /** Bounded observation window; longer than the adapter's 80-tick timeout. */
    static final int CONFIRM_WINDOW_TICKS = 100;

    interface Sink {
        void prediction(
                String dimension,
                String kind,
                int x,
                int y,
                int z,
                String expectedId,
                DebugBlockState oldState,
                DebugBlockState newState,
                long tick);

        void blockOpEvent(
                long tick,
                String phase,
                String kind,
                int x,
                int y,
                int z,
                String blockId,
                String reason,
                boolean ok,
                int stableTicks);

        void rollback(
                String dimension,
                String kind,
                int x,
                int y,
                int z,
                DebugBlockState oldState,
                DebugBlockState newState,
                long tick);
    }

    private record PositionKey(String dimension, int x, int y, int z) {}

    private static final class Pending {
        private final String kind;
        private final String expectedId;
        private final DebugBlockState oldState;
        private final DebugBlockState expectedState;
        private final long startedTick;
        private final int stabilityTicks;
        private long confirmedTick = -1L;
        private boolean settled;
        private long settleGraceTick;

        private Pending(
                String kind,
                String expectedId,
                DebugBlockState oldState,
                DebugBlockState expectedState,
                long startedTick,
                int stabilityTicks) {
            this.kind = kind;
            this.expectedId = expectedId;
            this.oldState = oldState;
            this.expectedState = expectedState;
            this.startedTick = startedTick;
            this.stabilityTicks = stabilityTicks;
        }
    }

    private final Map<PositionKey, Pending> pending = new LinkedHashMap<>();

    void start(
            String dimension,
            String kind,
            int x,
            int y,
            int z,
            String expectedId,
            DebugBlockState oldState,
            DebugBlockState expectedState,
            long tick,
            Sink sink) {
        Objects.requireNonNull(sink, "sink");
        PositionKey key = new PositionKey(dimension, x, y, z);
        int stability = "place".equals(kind) ? PLACE_STABILITY_TICKS : 0;
        pending.put(
                key,
                new Pending(kind, expectedId, oldState, expectedState, tick, stability));
        sink.prediction(dimension, kind, x, y, z, expectedId, oldState, expectedState, tick);
    }

    void settle(
            String dimension,
            String kind,
            int x,
            int y,
            int z,
            boolean ok,
            String reason,
            int stableTicks,
            long tick,
            Sink sink) {
        PositionKey key = new PositionKey(dimension, x, y, z);
        Pending current = pending.get(key);
        if (current != null && current.kind.equals(kind)) {
            if (!ok && reason != null && reason.contains("rolled_back")) {
                // Keep the prediction for a short grace window so the next
                // client-tick/diff observation records the actual revert as a
                // rollback delta instead of a plain world diff.
                current.settled = true;
                current.settleGraceTick = tick + 20L;
            } else {
                pending.remove(key);
            }
        }
        sink.blockOpEvent(tick, "settled", kind, x, y, z, null, reason, ok, stableTicks);
    }

    void tick(long tick, DebugWorld world, Sink sink) {
        Objects.requireNonNull(world, "world");
        if (pending.isEmpty()) {
            return;
        }
        List<Map.Entry<PositionKey, Pending>> entries = new ArrayList<>(pending.entrySet());
        for (Map.Entry<PositionKey, Pending> entry : entries) {
            PositionKey key = entry.getKey();
            Pending current = entry.getValue();
            if (!key.dimension().equals(world.dimensionId())) {
                continue;
            }
            int sectionX = DebugSectionStore.sectionOf(key.x());
            int sectionY = DebugSectionStore.sectionOf(key.y());
            int sectionZ = DebugSectionStore.sectionOf(key.z());
            if (!world.isSectionLoaded(sectionX, sectionY, sectionZ)) {
                continue;
            }
            if (current.settled && tick > current.settleGraceTick) {
                pending.remove(key);
                continue;
            }
            DebugBlockState actual = world.blockState(key.x(), key.y(), key.z());
            if (actual == null) {
                continue;
            }
            if (current.settled) {
                if (current.expectedId.equals(actual.id())) {
                    pending.remove(key);
                } else {
                    pending.remove(key);
                    sink.rollback(
                            key.dimension(), current.kind, key.x(), key.y(), key.z(),
                            current.expectedState, actual, tick);
                    sink.blockOpEvent(
                            tick, "rollback", current.kind, key.x(), key.y(), key.z(),
                            current.expectedId, current.kind + "_rolled_back", false, 0);
                }
                continue;
            }
            if (!current.settled
                    && current.confirmedTick < 0L
                    && tick - current.startedTick > CONFIRM_WINDOW_TICKS) {
                pending.remove(key);
                sink.blockOpEvent(
                        tick, "timeout", current.kind, key.x(), key.y(), key.z(),
                        current.expectedId, current.kind + "_timeout", false, 0);
                continue;
            }
            if (current.confirmedTick >= 0L) {
                if (!current.expectedId.equals(actual.id())) {
                    pending.remove(key);
                    sink.rollback(
                            key.dimension(), current.kind, key.x(), key.y(), key.z(),
                            current.expectedState, actual, tick);
                    sink.blockOpEvent(
                            tick, "rollback", current.kind, key.x(), key.y(), key.z(),
                            current.expectedId, current.kind + "_rolled_back", false, 0);
                } else if (tick - current.confirmedTick >= current.stabilityTicks) {
                    pending.remove(key);
                    sink.blockOpEvent(
                            tick, "stable", current.kind, key.x(), key.y(), key.z(),
                            current.expectedId, null, true, current.stabilityTicks);
                }
                continue;
            }
            if (current.expectedId.equals(actual.id())) {
                current.confirmedTick = tick;
                sink.blockOpEvent(
                        tick, "confirmed", current.kind, key.x(), key.y(), key.z(),
                        current.expectedId, null, true, 0);
                if (current.stabilityTicks == 0) {
                    pending.remove(key);
                }
                continue;
            }
            if (current.oldState != null && current.oldState.equals(actual)) {
                continue;
            }
            pending.remove(key);
            sink.rollback(
                    key.dimension(), current.kind, key.x(), key.y(), key.z(),
                    current.oldState, actual, tick);
            sink.blockOpEvent(
                    tick, "rollback", current.kind, key.x(), key.y(), key.z(),
                    current.expectedId, current.kind + "_unexpected_change", false, 0);
        }
    }

    int pendingCount() {
        return pending.size();
    }

    boolean isPending(String dimension, int x, int y, int z) {
        return pending.containsKey(new PositionKey(dimension, x, y, z));
    }

    /** True when a live confirmation window is still open for the position. */
    boolean isConfirmed(String dimension, int x, int y, int z) {
        Pending current = pending.get(new PositionKey(dimension, x, y, z));
        return current != null && current.confirmedTick >= 0L;
    }

    void clear() {
        pending.clear();
    }
}
