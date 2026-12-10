package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Fact-array laziness and the fact-free capture contract. */
final class NavWorldSnapshotTest {

    @Test
    void factFreeSnapshotReportsZeroFactsWithoutAllocatingTheArrays() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(0, 0, 0, 2, 2, 2);
        builder.set(0, 0, 0, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(1, 0, 0, NavBlockKind.AIR, "minecraft:air");
        NavWorldSnapshot snapshot = builder.build();

        assertEquals(NavBlockKind.SOLID, snapshot.kindAt(0, 0, 0));
        assertEquals("minecraft:stone", snapshot.idAt(0, 0, 0));
        assertEquals(0, snapshot.flagsAt(0, 0, 0));
        assertEquals(0, snapshot.flagsAt(1, 0, 0));
        assertEquals(0.0F, snapshot.strVsBlockAt(0, 0, 0));
        assertEquals(0.0F, snapshot.strVsBlockAt(1, 0, 0));
    }

    @Test
    void factCaptureAllocatesAndReadsOnlyTheRequestedCells() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(0, 0, 0, 2, 1, 1);
        builder.set(0, 0, 0, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(1, 0, 0, NavBlockKind.OBSTACLE, "minecraft:oak_door");
        builder.facts(0, 0, 0, NavCellFlags.DOOR, 1.5F);
        NavWorldSnapshot snapshot = builder.build();

        assertEquals(NavCellFlags.DOOR, snapshot.flagsAt(0, 0, 0) & NavCellFlags.DOOR);
        assertEquals(1.5F, snapshot.strVsBlockAt(0, 0, 0));
        assertEquals(0, snapshot.flagsAt(1, 0, 0));
        assertEquals(0.0F, snapshot.strVsBlockAt(1, 0, 0));
    }
}
