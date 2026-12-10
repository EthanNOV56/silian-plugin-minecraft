package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

final class DebugSectionSamplerTest {
    private static final DebugBlockState STONE = DebugBlockState.of("minecraft:stone");

    private static final class Capture implements DebugSectionSampler.Sink {
        final List<String> dimensions = new ArrayList<>();
        final List<DebugSectionStore.SectionSnapshot> loaded = new ArrayList<>();
        final List<DebugSectionStore.SectionMeta> changed = new ArrayList<>();
        final List<DebugSectionStore.SectionDelta> deltas = new ArrayList<>();
        final List<DebugSectionStore.SectionKey> unloaded = new ArrayList<>();
        final List<String> blockEntities = new ArrayList<>();

        @Override
        public void dimension(String dimension, long tick) {
            dimensions.add(dimension + "@" + tick);
        }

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
        public void unloaded(DebugSectionStore.SectionKey key, long tick) {
            unloaded.add(key);
        }

        @Override
        public void blockEntity(DebugBlockEntity entity, long tick, String trigger) {
            blockEntities.add(trigger + ":" + entity.x() + "," + entity.y() + "," + entity.z());
        }
    }

    private static DebugTestWorld oneSectionWorld() {
        DebugTestWorld world = new DebugTestWorld();
        world.loadSection(0, 0, 0);
        return world;
    }

    @Test
    void firstSampleLoadsSectionAndEmitsInitialDimension() {
        DebugTestWorld world = oneSectionWorld();
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(0, 0, 8, 8);
        sampler.sample(1L, world, 1, 1, 1, capture);

        assertEquals(List.of("minecraft:overworld@1"), capture.dimensions);
        assertEquals(1, capture.loaded.size());
        assertEquals(DebugSectionStore.VOLUME, capture.loaded.get(0).observedCount());
        assertTrue(capture.deltas.isEmpty());
        assertTrue(capture.unloaded.isEmpty());
        assertEquals(4096, world.blockStateReadCount());
    }

    @Test
    void laterSamplesDiffFullBlockState() {
        DebugTestWorld world = oneSectionWorld();
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(0, 0, 8, 8);
        sampler.sample(1L, world, 1, 1, 1, capture);
        world.setBlock(2, 1, 2, STONE);
        sampler.sample(2L, world, 1, 1, 1, capture);

        assertEquals(1, capture.deltas.size());
        assertEquals(1, capture.changed.size());
        assertEquals(4096, capture.changed.get(0).observedCount());
        DebugSectionStore.SectionDelta delta = capture.deltas.get(0);
        assertEquals(2, delta.x());
        assertEquals(1, delta.y());
        assertEquals(2, delta.z());
        assertEquals(DebugBlockState.AIR, delta.oldState());
        assertEquals(STONE, delta.newState());
    }

    @Test
    void unloadMarksStaleAndReloadRecordsFullSectionAgain() {
        DebugTestWorld world = oneSectionWorld();
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(0, 0, 8, 8);
        sampler.sample(1L, world, 1, 1, 1, capture);
        world.unloadSection(0, 0, 0);
        sampler.sample(2L, world, 1, 1, 1, capture);
        assertEquals(1, capture.unloaded.size());
        assertTrue(sampler.store().isStale(capture.unloaded.get(0)));

        world.loadSection(0, 0, 0);
        world.setBlock(3, 0, 3, STONE);
        sampler.sample(3L, world, 1, 1, 1, capture);
        assertEquals(2, capture.loaded.size());
        assertFalse(sampler.store().isStale(capture.unloaded.get(0)));
        assertEquals(2, capture.loaded.get(1).palette().size());
    }

    @Test
    void dimensionChangeMarksOldSectionsStaleAndEmitsEvent() {
        DebugTestWorld world = oneSectionWorld();
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(0, 0, 8, 8);
        sampler.sample(1L, world, 1, 1, 1, capture);

        world.dimension = "minecraft:the_nether";
        world.loadSection(0, 0, 0);
        sampler.sample(2L, world, 1, 1, 1, capture);

        assertEquals(List.of("minecraft:overworld@1", "minecraft:the_nether@2"), capture.dimensions);
        assertEquals(1, capture.unloaded.size());
        assertEquals("minecraft:overworld", capture.unloaded.get(0).dimension());
        assertEquals(2, capture.loaded.size());
        assertEquals("minecraft:the_nether", capture.loaded.get(1).key().dimension());
        assertTrue(sampler.store().isStale(capture.unloaded.get(0)));
    }

    @Test
    void perSampleCapAndMaxSectionsBoundTheAreaAndReads() {
        DebugTestWorld world = new DebugTestWorld();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = 0; y <= 1; y++) {
                    world.loadSection(x, y, z);
                }
            }
        }
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(1, 1, 4, 2);
        sampler.sample(1L, world, 1, 1, 1, capture);
        assertEquals(2, capture.loaded.size());
        assertEquals(2 * 4096, world.blockStateReadCount());

        sampler.sample(2L, world, 1, 1, 1, capture);
        assertEquals(4, capture.loaded.size());
        sampler.sample(3L, world, 1, 1, 1, capture);
        assertEquals(4, capture.loaded.size(), "max_sections caps the tracked area");
        assertTrue(capture.deltas.isEmpty());
    }

    @Test
    void blockEntitiesAreRecordedOnLoadAndOnDelta() {
        DebugTestWorld world = oneSectionWorld();
        DebugBlockEntity chest = new DebugBlockEntity(
                1, 1, 1, "minecraft:chest", "abc", java.util.Map.of("id", "minecraft:chest"));
        world.setBlockEntity(chest);
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(0, 0, 8, 8);
        sampler.sample(1L, world, 1, 1, 1, capture);
        assertEquals(List.of("section_load:1,1,1"), capture.blockEntities);

        world.setBlock(2, 1, 2, STONE);
        world.setBlockEntity(new DebugBlockEntity(
                2, 1, 2, "minecraft:stone", "def", java.util.Map.of()));
        sampler.sample(2L, world, 1, 1, 1, capture);
        assertTrue(capture.blockEntities.contains("block_delta:2,1,2"));
    }

    @Test
    void unchangedSectionIsSkippedWithoutDiffOrIndexWork() {
        DebugTestWorld world = oneSectionWorld();
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(0, 0, 8, 8);
        sampler.sample(1L, world, 1, 1, 1, capture);
        DebugSectionSampler.SampleStats stats = sampler.sample(2L, world, 1, 1, 1, capture);

        assertEquals(1, stats.sectionsProbed(), "the probe itself still happens");
        assertEquals(0, stats.sectionsChanged());
        assertEquals(0, stats.deltas());
        assertEquals(1, capture.loaded.size());
        assertTrue(capture.changed.isEmpty(), "unchanged content must not refresh the index");
        assertTrue(capture.deltas.isEmpty());
    }

    @Test
    void tickSpreadsAPassAcrossTicksAndCapsEachTick() {
        DebugTestWorld world = new DebugTestWorld();
        world.maxSectionY = 0;
        for (int x = 0; x < 2; x++) {
            for (int z = 0; z < 2; z++) {
                world.loadSection(x, 0, z);
            }
        }
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(
                1, 0, 8, 4, 2, 8L * DebugSectionCodec.SECTION_BYTES);
        assertEquals(2, sampler.perTickSectionLimit());

        assertEquals(2, sampler.tick(1L, world, 1, 1, 1, capture).sectionsProbed());
        assertEquals(2, sampler.tick(2L, world, 1, 1, 1, capture).sectionsProbed());
        assertEquals(4, capture.loaded.size(), "one pass covered the four loaded sections");
        assertEquals(4, world.blockStateReadCount() / 4096, "one full probe per section");
        assertEquals(2, sampler.tick(3L, world, 1, 1, 1, capture).sectionsProbed());
    }

    @Test
    void byteBudgetCapsThePassEvenWhenTheSectionCapIsHigher() {
        DebugTestWorld world = new DebugTestWorld();
        world.maxSectionY = 0;
        for (int x = 0; x < 2; x++) {
            for (int z = 0; z < 2; z++) {
                world.loadSection(x, 0, z);
            }
        }
        Capture capture = new Capture();
        DebugSectionSampler sampler = new DebugSectionSampler(
                1, 0, 8, 8, 1, 2L * DebugSectionCodec.SECTION_BYTES);
        assertEquals(2, sampler.perTickSectionLimit());
        assertEquals(2, sampler.tick(1L, world, 1, 1, 1, capture).sectionsProbed());
        assertEquals(2, sampler.tick(2L, world, 1, 1, 1, capture).sectionsProbed());
        assertEquals(4, capture.loaded.size());
        assertTrue(capture.deltas.isEmpty());
    }

    @Test
    void unknownCellsRemainUnknownAfterLoad() {
        DebugTestWorld world = new DebugTestWorld();
        world.loadSection(0, 0, 0);
        DebugWorld partial = new DebugWorld() {
            @Override
            public String dimensionId() {
                return world.dimensionId();
            }

            @Override
            public int minSectionY() {
                return world.minSectionY();
            }

            @Override
            public int maxSectionY() {
                return world.maxSectionY();
            }

            @Override
            public boolean isSectionLoaded(int sectionX, int sectionY, int sectionZ) {
                return world.isSectionLoaded(sectionX, sectionY, sectionZ);
            }

            @Override
            public DebugBlockState blockState(int x, int y, int z) {
                return (x == 0 && y == 0 && z == 0) ? STONE : null;
            }

            @Override
            public DebugBlockState defaultState(String blockId) {
                return DebugBlockState.of(blockId);
            }

            @Override
            public List<DebugBlockEntity> blockEntities(int sectionX, int sectionY, int sectionZ) {
                return List.of();
            }

            @Override
            public DebugBlockEntity blockEntity(int x, int y, int z) {
                return null;
            }
        };
        Capture capture = new Capture();
        new DebugSectionSampler(0, 0, 8, 8).sample(1L, partial, 0, 0, 0, capture);
        assertEquals(1, capture.loaded.size());
        assertEquals(1, capture.loaded.get(0).observedCount());
        assertTrue(capture.loaded.get(0).observed(DebugSectionStore.indexOf(0, 0, 0)));
        assertFalse(capture.loaded.get(0).observed(DebugSectionStore.indexOf(1, 0, 0)));
    }

    @Test
    void noDimensionMeansNoSampling() {
        DebugTestWorld world = new DebugTestWorld();
        world.dimension = null;
        Capture capture = new Capture();
        new DebugSectionSampler(0, 0, 8, 8).sample(1L, world, 0, 0, 0, capture);
        assertTrue(capture.loaded.isEmpty());
        assertTrue(capture.dimensions.isEmpty());
    }
}
