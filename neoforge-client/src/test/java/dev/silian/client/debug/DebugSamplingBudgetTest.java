package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Synthetic work-bound benchmark for the client-thread sampler.
 *
 * <p>It does not measure wall time (that would depend on CI hardware); it
 * counts the only unbounded resource the client thread historically had:
 * section reads per client tick. The world is a pure in-memory
 * {@link DebugTestWorld}; no Minecraft runtime and no real session are needed.
 */
final class DebugSamplingBudgetTest {
    private static final int SECTION_RADIUS = 3;
    private static final int VERTICAL_RADIUS = 3;
    private static final int MAX_SECTIONS = 128;
    private static final int MAX_SECTIONS_PER_SAMPLE = 32;
    private static final int SAMPLE_INTERVAL_TICKS = 3;
    private static final long BYTE_BUDGET = 16L * DebugSectionCodec.SECTION_BYTES;

    private static DebugTestWorld largeWorld() {
        DebugTestWorld world = new DebugTestWorld();
        for (int x = 0; x <= 2 * SECTION_RADIUS; x++) {
            for (int y = 0; y <= 2 * SECTION_RADIUS; y++) {
                for (int z = 0; z <= 2 * SECTION_RADIUS; z++) {
                    world.loadSection(x, y, z);
                }
            }
        }
        return world;
    }

    @Test
    void perTickSectionReadsNeverExceedTheConfiguredBudget() {
        DebugTestWorld world = largeWorld();
        RecordingSink sink = new RecordingSink();
        DebugSectionSampler sampler = new DebugSectionSampler(
                SECTION_RADIUS,
                VERTICAL_RADIUS,
                MAX_SECTIONS,
                MAX_SECTIONS_PER_SAMPLE,
                SAMPLE_INTERVAL_TICKS,
                BYTE_BUDGET);
        int limit = sampler.perTickSectionLimit();
        int center = SECTION_RADIUS * 16 + 1;

        int maxProbes = 0;
        int idleTicks = 0;
        long started = System.nanoTime();
        for (int tick = 1; tick <= 240; tick++) {
            DebugSectionSampler.SampleStats stats =
                    sampler.tick(tick, world, center, center, center, sink);
            maxProbes = Math.max(maxProbes, stats.sectionsProbed());
            assertTrue(
                    stats.sectionsProbed() <= limit,
                    "tick " + tick + " probed " + stats.sectionsProbed() + " > budget " + limit);
            assertTrue(stats.probedBytes() <= (long) limit * DebugSectionCodec.SECTION_BYTES);
            if (stats.sectionsProbed() == 0) {
                idleTicks++;
            }
            world.setBlock(center, center, center, DebugBlockState.AIR);
        }
        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

        assertEquals(limit, maxProbes, "one pass slice should reach, but never exceed, the limit");
        assertEquals(MAX_SECTIONS, sampler.store().trackedCount(), "the configured area is covered");
        assertTrue(sink.changed.isEmpty(), "unchanged synthetic sections never produce index churn");
        assertTrue(sink.deltas.isEmpty());
        assertTrue(idleTicks > 0, "the interval scheduler leaves ticks idle instead of batching work");
        assertTrue(elapsedMs >= 0L);
    }

    @Test
    void oneChangedSectionProducesOneDeltaAndOneIndexRefreshPerPass() {
        DebugTestWorld world = largeWorld();
        RecordingSink sink = new RecordingSink();
        DebugSectionSampler sampler = new DebugSectionSampler(
                SECTION_RADIUS,
                VERTICAL_RADIUS,
                MAX_SECTIONS,
                MAX_SECTIONS_PER_SAMPLE,
                SAMPLE_INTERVAL_TICKS,
                BYTE_BUDGET);
        int center = SECTION_RADIUS * 16 + 1;
        for (int tick = 1; tick <= 60; tick++) {
            sampler.tick(tick, world, center, center, center, sink);
        }
        int loadedBefore = sink.loaded.size();
        assertTrue(loadedBefore > 0);

        world.setBlock(center, center, center, DebugBlockState.of("minecraft:stone"));
        for (int tick = 61; tick <= 120; tick++) {
            sampler.tick(tick, world, center, center, center, sink);
        }
        assertEquals(1, sink.deltas.size(), "one cell change yields exactly one delta");
        assertEquals(1, sink.changed.size(), "one changed section refreshes the index once per diff");
        assertEquals(DebugBlockState.AIR, sink.deltas.get(0).oldState());
        assertEquals("minecraft:stone", sink.deltas.get(0).newState().id());
    }

    private static final class RecordingSink implements DebugSectionSampler.Sink {
        private final List<DebugSectionStore.SectionSnapshot> loaded = new ArrayList<>();
        private final List<DebugSectionStore.SectionMeta> changed = new ArrayList<>();
        private final List<DebugSectionStore.SectionDelta> deltas = new ArrayList<>();

        @Override
        public void dimension(String dimension, long tick) {}

        @Override
        public void loaded(DebugSectionStore.SectionSnapshot snapshot, long tick) {
            loaded.add(snapshot);
        }

        @Override
        public void delta(DebugSectionStore.SectionDelta delta, long tick) {
            deltas.add(delta);
        }

        @Override
        public void changed(DebugSectionStore.SectionMeta meta, long tick) {
            changed.add(meta);
        }

        @Override
        public void unloaded(DebugSectionStore.SectionKey key, long tick) {}

        @Override
        public void blockEntity(DebugBlockEntity entity, long tick, String trigger) {}
    }
}
