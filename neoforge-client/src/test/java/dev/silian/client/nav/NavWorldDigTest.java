package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** M4a default-method contract and the test-only dig world decorator. */
class NavWorldDigTest {

    @Test
    void defaultBlockOperationFactsAreConservativeOnLoadedAndUnloadedCells() {
        NavWorld world = NavTestSupport.flat(0, 4, -2, 2, 0, 4);
        for (int x = -1; x <= 5; x++) {
            assertFalse(world.canBreak(x, 1, 0), "canBreak at " + x);
            assertEquals(0.0, world.breakCost(x, 1, 0), "breakCost at " + x);
            assertFalse(world.canPlace(x, 1, 0), "canPlace at " + x);
            assertEquals(0.0, world.placeCost(x, 1, 0), "placeCost at " + x);
            assertFalse(world.isProtected(x, 1, 0), "isProtected at " + x);
        }
        assertFalse(world.canBreak(2, 99, 2), "unloaded coordinate");
        assertFalse(world.isProtected(2, 99, 2), "unloaded coordinate");
    }

    @Test
    void b2bDefaultMovementFactsAreConservative() {
        NavWorld world = NavTestSupport.flat(0, 4, -2, 2, 0, 4);
        assertFalse(world.isSlowParkourLaunch(2, 0, 0));
        assertFalse(world.isClosedDoor(2, 1, 0));
        assertFalse(world.canOpenDoor(2, 1, 0));
    }

    @Test
    void digTestWorldExposesBreakFactsPerCell() {
        DigTestWorld world = DigTestWorld.wrap(NavTestSupport.flat(0, 4, -2, 2, 0, 4))
                .withBreakable(2, 1, 0, 7.5);
        assertTrue(world.canBreak(2, 1, 0));
        assertEquals(7.5, world.breakCost(2, 1, 0));
        assertFalse(world.canBreak(1, 1, 0));
        assertEquals(0.0, world.breakCost(1, 1, 0));
    }

    @Test
    void digTestWorldExposesPlacementFactsPerCell() {
        DigTestWorld world = DigTestWorld.wrap(NavTestSupport.flat(0, 4, -2, 2, 0, 4))
                .withPlaceable(2, 0, 0, 3.25);
        assertTrue(world.canPlace(2, 0, 0));
        assertEquals(3.25, world.placeCost(2, 0, 0));
        assertFalse(world.canPlace(1, 0, 0));
        assertEquals(0.0, world.placeCost(1, 0, 0));
    }

    @Test
    void digTestWorldTracksProtectionPerCell() {
        DigTestWorld world = DigTestWorld.wrap(NavTestSupport.flat(0, 4, -2, 2, 0, 4))
                .withProtected(2, 1, 0);
        assertTrue(world.isProtected(2, 1, 0));
        assertFalse(world.isProtected(1, 1, 0));
        assertFalse(world.isProtected(2, 2, 0));
    }

    @Test
    void digTestWorldWithersNeverMutateTheSource() {
        DigTestWorld base = DigTestWorld.wrap(NavTestSupport.flat(0, 4, -2, 2, 0, 4));
        DigTestWorld configured = base.withBreakable(2, 1, 0, 4.0)
                .withPlaceable(2, 0, 0, 1.0)
                .withProtected(3, 1, 0);
        assertFalse(base.canBreak(2, 1, 0));
        assertFalse(base.canPlace(2, 0, 0));
        assertFalse(base.isProtected(3, 1, 0));
        assertTrue(configured.canBreak(2, 1, 0));
        assertTrue(configured.canPlace(2, 0, 0));
        assertTrue(configured.isProtected(3, 1, 0));
    }

    @Test
    void digTestWorldDelegatesGeometryUnchanged() {
        ArrayNavWorld base = NavTestSupport.flat(0, 4, -2, 2, 0, 4);
        DigTestWorld world = DigTestWorld.wrap(base);
        assertEquals(base.minY(), world.minY());
        assertEquals(base.maxY(), world.maxY());
        for (int x = -1; x <= 5; x++) {
            for (int y = -1; y <= 5; y++) {
                for (int z = -3; z <= 3; z++) {
                    assertEquals(base.isLoaded(x, y, z), world.isLoaded(x, y, z));
                    assertEquals(base.kindAt(x, y, z), world.kindAt(x, y, z));
                }
            }
        }
    }

    @Test
    void defaultsNeverGenerateBlockOperationEdgesEvenWhenTheWorldAllowsThem() {
        ArrayNavWorld base = NavTestSupport.withCell(
                NavTestSupport.flat(0, 5, -2, 2, 0, 4), 2, 1, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(base)
                .withBreakable(2, 1, 0, 1.0)
                .withPlaceable(2, 0, 0, 1.0);
        for (NavTestSupport.Step step : NavTestSupport.generate(
                world, NavSettings.defaults(), 1, 1, 0)) {
            assertFalse(step.move().isBlockOperation(),
                    "default settings emitted " + step);
        }
    }
}
