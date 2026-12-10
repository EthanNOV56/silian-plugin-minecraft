package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ArrayNavWorldTest {

    @Test
    void asciiLayersMapToBlockKinds() {
        ArrayNavWorld world = NavWorldBuilder.of(0, ".#~L", "D.C?").build();
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(0, 0, 0));
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, 0, 0));
        assertEquals(NavBlockKind.WATER, world.kindAt(2, 0, 0));
        assertEquals(NavBlockKind.LAVA, world.kindAt(3, 0, 0));
        assertEquals(NavBlockKind.DANGER, world.kindAt(0, 0, 1));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 0, 1));
        assertEquals(NavBlockKind.CLIMBABLE, world.kindAt(2, 0, 1));
    }

    @Test
    void questionMarkCellsAreLoadedFalse() {
        ArrayNavWorld world = NavWorldBuilder.of(0, "..?", "###").build();
        assertFalse(world.isLoaded(2, 0, 0));
        assertTrue(world.isLoaded(1, 0, 0));
        assertTrue(world.isLoaded(0, 0, 1));
    }

    @Test
    void outsideBoundsIsUnloadedAndReportsSolidSentinel() {
        ArrayNavWorld world = NavWorldBuilder.of(0, "...").build();
        assertFalse(world.isLoaded(-1, 0, 0));
        assertFalse(world.isLoaded(3, 0, 0));
        assertFalse(world.isLoaded(0, 1, 0));
        assertEquals(NavBlockKind.SOLID, world.kindAt(3, 0, 0));
        assertEquals(NavBlockKind.SOLID, world.kindAt(0, 5, 0));
    }

    @Test
    void boundsSpanEveryExplicitCell() {
        ArrayNavWorld world = new NavWorldBuilder()
                .layerAt(2, -3, -4, "..", "..")
                .set(5, 7, 9, NavBlockKind.SOLID)
                .build();
        assertEquals(-3, world.minX());
        assertEquals(5, world.maxX());
        assertEquals(2, world.minY());
        assertEquals(7, world.maxY());
        assertEquals(-4, world.minZ());
        assertEquals(9, world.maxZ());
    }

    @Test
    void fillCreatesLoadedBox() {
        ArrayNavWorld world = new NavWorldBuilder()
                .fill(0, 0, 0, 2, 1, 2, NavBlockKind.SOLID)
                .build();
        for (int x = 0; x <= 2; x++) {
            for (int y = 0; y <= 1; y++) {
                for (int z = 0; z <= 2; z++) {
                    assertTrue(world.isLoaded(x, y, z));
                    assertEquals(NavBlockKind.SOLID, world.kindAt(x, y, z));
                }
            }
        }
        assertFalse(world.isLoaded(3, 0, 0));
    }

    @Test
    void laterLayerRowsOverrideEarlierCells() {
        ArrayNavWorld world = new NavWorldBuilder()
                .layer(0, "...", "...")
                .set(1, 0, 1, NavBlockKind.LAVA)
                .build();
        assertEquals(NavBlockKind.LAVA, world.kindAt(1, 0, 1));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(0, 0, 0));
    }

    @Test
    void unloadMarksCellUnavailable() {
        ArrayNavWorld world = new NavWorldBuilder()
                .layer(0, "...")
                .unload(1, 0, 0)
                .build();
        assertFalse(world.isLoaded(1, 0, 0));
        assertTrue(world.isLoaded(0, 0, 0));
    }

    @Test
    void unknownLayerSymbolIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> NavWorldBuilder.of(0, ".X."));
    }

    @Test
    void emptyBuilderCannotProduceAWorld() {
        assertThrows(IllegalStateException.class, () -> new NavWorldBuilder().build());
    }

    @Test
    void layerOffsetsAreApplied() {
        ArrayNavWorld world = new NavWorldBuilder()
                .layerAt(3, 10, 20, "#.", ".#")
                .build();
        assertEquals(NavBlockKind.SOLID, world.kindAt(10, 3, 20));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(11, 3, 20));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(10, 3, 21));
        assertEquals(NavBlockKind.SOLID, world.kindAt(11, 3, 21));
    }
}
