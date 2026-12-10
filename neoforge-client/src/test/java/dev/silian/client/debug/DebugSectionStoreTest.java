package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class DebugSectionStoreTest {
    private static final DebugSectionStore.SectionKey KEY =
            new DebugSectionStore.SectionKey("minecraft:overworld", 0, 0, 0);
    private static final DebugBlockState STONE = DebugBlockState.of("minecraft:stone");
    private static final DebugBlockState DOOR = new DebugBlockState(
            "minecraft:oak_door",
            java.util.Map.of("facing", "north", "half", "lower", "open", "false"));

    private static DebugBlockState[] airSection() {
        DebugBlockState[] states = new DebugBlockState[DebugSectionStore.VOLUME];
        java.util.Arrays.fill(states, DebugBlockState.AIR);
        return states;
    }

    @Test
    void loadStoresFullBlockStatesAndObservedMask() {
        DebugSectionStore store = new DebugSectionStore();
        DebugBlockState[] states = airSection();
        states[DebugSectionStore.indexOf(3, 4, 5)] = DOOR;
        DebugSectionStore.SectionSnapshot snapshot = store.loadSection(KEY, states, 10L);

        assertEquals(10L, snapshot.lastTick());
        assertEquals(10L, snapshot.firstTick());
        assertEquals(4096, snapshot.observedCount());
        assertEquals(List.of(DebugBlockState.AIR, DOOR), snapshot.palette());
        assertTrue(snapshot.observed(DebugSectionStore.indexOf(3, 4, 5)));
        assertTrue(snapshot.observed(DebugSectionStore.indexOf(0, 0, 0)));
        assertFalse(store.isStale(KEY));
        assertTrue(store.isTracked(KEY));
        assertEquals(1, store.trackedCount());
    }

    @Test
    void indexOrderIsYThenZThenX() {
        assertEquals(0, DebugSectionStore.indexOf(0, 0, 0));
        assertEquals(15, DebugSectionStore.indexOf(15, 0, 0));
        assertEquals(16, DebugSectionStore.indexOf(0, 0, 1));
        assertEquals(256, DebugSectionStore.indexOf(0, 1, 0));
        assertEquals(4095, DebugSectionStore.indexOf(15, 15, 15));
    }

    @Test
    void unknownCellIsNotAirAndDiffReportsNullOldState() {
        DebugSectionStore store = new DebugSectionStore();
        DebugBlockState[] first = new DebugBlockState[DebugSectionStore.VOLUME];
        // Only one cell is readable; the rest are unknown, not air.
        int index = DebugSectionStore.indexOf(1, 2, 3);
        first[index] = STONE;
        DebugSectionStore.SectionSnapshot snapshot = store.loadSection(KEY, first, 1L);

        assertEquals(1, snapshot.observedCount());
        assertEquals(List.of(STONE), snapshot.palette());
        assertTrue(snapshot.observed(index));
        assertFalse(snapshot.observed(0));

        DebugBlockState[] second = airSection();
        List<DebugSectionStore.SectionDelta> deltas = store.diffSection(KEY, second, 2L);
        assertEquals(DebugSectionStore.VOLUME, deltas.size());
        DebugSectionStore.SectionDelta firstDelta = deltas.get(0);
        // index 0 (unknown -> air), never air -> air.
        assertNull(firstDelta.oldState());
        assertEquals(DebugBlockState.AIR, firstDelta.newState());
        assertEquals(0, firstDelta.x());
        assertEquals(0, firstDelta.y());
        assertEquals(0, firstDelta.z());
    }

    @Test
    void diffReportsFullStateChangesAndCountsSequencePerCell() {
        DebugSectionStore store = new DebugSectionStore();
        DebugBlockState[] states = airSection();
        store.loadSection(KEY, states, 1L);

        states[DebugSectionStore.indexOf(2, 0, 0)] = STONE;
        states[DebugSectionStore.indexOf(2, 0, 1)] = DOOR;
        List<DebugSectionStore.SectionDelta> deltas = store.diffSection(KEY, states, 2L);
        assertEquals(2, deltas.size());
        assertEquals(STONE, deltas.get(0).newState());
        assertEquals(DebugBlockState.AIR, deltas.get(0).oldState());
        assertEquals(2, deltas.get(0).x());
        assertEquals(0, deltas.get(0).z());
        assertEquals(DOOR, deltas.get(1).newState());
        assertEquals(2, deltas.get(1).x());
        assertEquals(1, deltas.get(1).z());
        assertEquals(2L, store.snapshot(KEY).lastTick());
    }

    @Test
    void sameTickMultipleChangesAreAllReportedInIndexOrder() {
        DebugSectionStore store = new DebugSectionStore();
        DebugBlockState[] states = airSection();
        store.loadSection(KEY, states, 1L);
        int low = DebugSectionStore.indexOf(0, 0, 0);
        int high = DebugSectionStore.indexOf(15, 15, 15);
        states[low] = STONE;
        states[high] = DOOR;

        List<DebugSectionStore.SectionDelta> deltas = store.diffSection(KEY, states, 7L);
        assertEquals(2, deltas.size());
        assertEquals(low, DebugSectionStore.indexOf(deltas.get(0).x(), deltas.get(0).y(), deltas.get(0).z()));
        assertEquals(high, DebugSectionStore.indexOf(deltas.get(1).x(), deltas.get(1).y(), deltas.get(1).z()));
    }

    @Test
    void diffOfUnchangedSectionIsEmptyButRefreshesLastTick() {
        DebugSectionStore store = new DebugSectionStore();
        DebugBlockState[] states = airSection();
        store.loadSection(KEY, states, 1L);
        assertTrue(store.diffSection(KEY, states, 9L).isEmpty());
        assertEquals(9L, store.snapshot(KEY).lastTick());
    }

    @Test
    void reloadKeepsFirstTickAndReplacesContent() {
        DebugSectionStore store = new DebugSectionStore();
        DebugBlockState[] states = airSection();
        store.loadSection(KEY, states, 5L);
        states[0] = STONE;
        DebugSectionStore.SectionSnapshot reloaded = store.loadSection(KEY, states, 20L);
        assertEquals(5L, reloaded.firstTick());
        assertEquals(20L, reloaded.lastTick());
        assertEquals(List.of(STONE, DebugBlockState.AIR), reloaded.palette().subList(0, 2));
        assertTrue(reloaded.observed(0));
    }

    @Test
    void markStaleKeepsPayloadAndIsNotDeleted() {
        DebugSectionStore store = new DebugSectionStore();
        DebugBlockState[] states = airSection();
        states[0] = STONE;
        store.loadSection(KEY, states, 1L);
        DebugSectionStore.SectionSnapshot stale = store.markStale(KEY, 30L);
        assertTrue(stale.stale());
        assertEquals(30L, stale.lastTick());
        assertEquals(List.of(STONE, DebugBlockState.AIR), store.snapshot(KEY).palette());
        assertTrue(store.isTracked(KEY));
        assertTrue(store.isStale(KEY));
        assertEquals(store.snapshot(KEY).key(), stale.key());
        assertEquals(1L, store.snapshot(KEY).firstTick());
    }

    @Test
    void diffOfUntrackedSectionThrows() {
        DebugSectionStore store = new DebugSectionStore();
        assertThrows(IllegalStateException.class, () -> store.diffSection(KEY, airSection(), 1L));
        assertNull(store.markStale(KEY, 1L));
    }

    @Test
    void snapshotArraysAreDefensiveCopies() {
        DebugSectionStore store = new DebugSectionStore();
        DebugBlockState[] states = airSection();
        DebugSectionStore.SectionSnapshot snapshot = store.loadSection(KEY, states, 1L);
        states[0] = STONE;
        int[] indices = snapshot.indices();
        indices[0] = 99;
        assertArrayEquals(new int[DebugSectionStore.VOLUME], snapshot.indices());
        snapshot.observedMask()[0] = 0L;
        assertTrue(snapshot.observed(0));
    }

    @Test
    void sectionKeysAreDimensionQualified() {
        DebugSectionStore store = new DebugSectionStore();
        DebugSectionStore.SectionKey nether =
                new DebugSectionStore.SectionKey("minecraft:the_nether", 0, 0, 0);
        store.loadSection(KEY, airSection(), 1L);
        store.loadSection(nether, airSection(), 2L);
        assertEquals(2, store.trackedCount());
        assertTrue(store.trackedKeys().contains(nether));
    }

    @Test
    void sectionOfUsesFloorDivision() {
        assertEquals(0, DebugSectionStore.sectionOf(0));
        assertEquals(0, DebugSectionStore.sectionOf(15));
        assertEquals(1, DebugSectionStore.sectionOf(16));
        assertEquals(-1, DebugSectionStore.sectionOf(-1));
        assertEquals(-1, DebugSectionStore.sectionOf(-16));
        assertEquals(-2, DebugSectionStore.sectionOf(-17));
    }
}
