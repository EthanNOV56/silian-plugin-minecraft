package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Geometry truth tables for the straight 1x2 tunnel primitive. The tests build
 * the same immutable snapshot the client adapter produces; no world is mutated
 * and no break/navigation controller is touched.
 */
final class MineTunnelPlannerTest {
    private static final int GROUND = 64;
    private static final int MIN_Y = 59;
    private static final NavPlayerState PLAYER = NavTestWorld.player(0, GROUND, 0);
    private static final double REACH = 4.25;
    private static final TunnelSpec FOUR_NORTH = new TunnelSpec("north", 4);

    @Test
    void plansStraightOneByTwoCorridorWithSupportAndReturnPath() {
        MineTunnelPlan plan = plan(base(), FOUR_NORTH, REACH);

        assertTrue(plan.ok());
        assertEquals("north", plan.direction());
        assertEquals(4, plan.length());
        assertEquals(4, plan.steps().size());
        assertEquals(new NavPoint(0, GROUND, 0), plan.origin());
        assertEquals(Boolean.TRUE, plan.returnable());
        assertEquals(4, plan.returnSteps());
        assertEquals(5, plan.returnPath().size());
        assertEquals(new NavPoint(0, GROUND, -4), plan.returnPath().get(0));
        assertEquals(new NavPoint(0, GROUND, 0), plan.returnPath().get(4));
        for (int i = 0; i < plan.steps().size(); i++) {
            MineTunnelPlan.Step step = plan.steps().get(i);
            assertEquals(i + 1, step.index());
            assertEquals(new NavPoint(0, GROUND, -(i + 1)), step.enter());
            assertEquals(new NavPoint(0, GROUND, -i), step.stand());
            assertEquals(2, step.breaks().size());
            assertEquals("head", step.breaks().get(0).part());
            assertEquals("foot", step.breaks().get(1).part());
            assertEquals(GROUND + 1, step.breaks().get(0).y());
            assertEquals(GROUND, step.breaks().get(1).y());
            assertTrue(step.breaks().get(0).exposed());
            assertTrue(step.breaks().get(0).los());
            assertTrue(step.breaks().get(1).exposed());
            assertTrue(step.breaks().get(1).los());
            assertTrue(step.breaks().get(0).reach() < REACH);
            assertEquals(GROUND - 1, step.support().y());
            assertTrue(step.support().solid());
            assertEquals("minecraft:stone", step.support().id());
            assertNull(step.hazard());
            for (MineTunnelPlan.Break value : step.breaks()) {
                assertFalse(
                        value.x() == step.support().x()
                                && value.y() == step.support().y()
                                && value.z() == step.support().z(),
                        "the support cell must never be a break target");
            }
        }
    }

    @Test
    void openCellsNeedNoBreakAndCorridorCanBeShorterThanSupport() {
        NavWorldSnapshot.Builder builder = base();
        for (int z = -1; z >= -3; z--) {
            builder.set(0, GROUND, z, NavBlockKind.AIR, null);
            builder.set(0, GROUND + 1, z, NavBlockKind.AIR, null);
        }
        solid(builder, 0, GROUND, -4, "minecraft:stone");
        solid(builder, 0, GROUND + 1, -4, "minecraft:stone");

        MineTunnelPlan plan = plan(builder, new TunnelSpec("north", 4), REACH);

        assertTrue(plan.ok());
        assertEquals(0, plan.steps().get(0).breaks().size());
        assertEquals(0, plan.steps().get(1).breaks().size());
        assertEquals(0, plan.steps().get(2).breaks().size());
        assertEquals(2, plan.steps().get(3).breaks().size());
    }

    @Test
    void unloadedCorridorStopsBeforeIllegalStep() {
        NavWorldSnapshot.Builder builder = base();
        builder.set(0, GROUND, -1, NavBlockKind.UNLOADED, null);
        builder.set(0, GROUND + 1, -1, NavBlockKind.UNLOADED, null);

        MineTunnelPlan plan = plan(builder, FOUR_NORTH, REACH);

        assertFalse(plan.ok());
        assertEquals(1, plan.blockedAt());
        assertEquals(MineTunnelPlanner.REASON_UNLOADED, plan.reason());
        assertTrue(plan.steps().isEmpty());
        assertNull(plan.returnable());
    }

    @Test
    void waterLavaAndFallingAreHazards() {
        NavWorldSnapshot.Builder water = base();
        water.set(0, GROUND, -1, NavBlockKind.WATER, "minecraft:water");
        MineTunnelPlan waterPlan = plan(water, FOUR_NORTH, REACH);
        assertFalse(waterPlan.ok());
        assertEquals(1, waterPlan.blockedAt());
        assertEquals(MineTunnelPlanner.REASON_HAZARD, waterPlan.reason());
        assertEquals("water", waterPlan.hazard());

        NavWorldSnapshot.Builder lava = base();
        lava.set(0, GROUND, -1, NavBlockKind.LAVA, "minecraft:lava");
        MineTunnelPlan lavaPlan = plan(lava, FOUR_NORTH, REACH);
        assertEquals("lava", lavaPlan.hazard());

        NavWorldSnapshot.Builder falling = base();
        falling.set(0, GROUND + 2, -1, NavBlockKind.SOLID, "minecraft:sand");
        falling.facts(
                0, GROUND + 2, -1, NavCellFlags.FULL_BLOCK | NavCellFlags.FALLING_BLOCK, 1.0F);
        MineTunnelPlan fallingPlan = plan(falling, FOUR_NORTH, REACH);
        assertEquals("falling", fallingPlan.hazard());
    }

    @Test
    void missingSupportIsADeepHoleHazard() {
        NavWorldSnapshot.Builder builder = base();
        builder.set(0, GROUND - 1, -2, NavBlockKind.AIR, null);

        MineTunnelPlan plan = plan(builder, FOUR_NORTH, REACH);

        assertFalse(plan.ok());
        assertEquals(2, plan.blockedAt());
        assertEquals(MineTunnelPlanner.REASON_HAZARD, plan.reason());
        assertEquals("deep_hole", plan.hazard());
        assertEquals(1, plan.steps().size());
    }

    @Test
    void outOfReachStopsBeforeEmittingTheBreak() {
        MineTunnelPlan plan = plan(base(), FOUR_NORTH, 0.5);

        assertFalse(plan.ok());
        assertEquals(1, plan.blockedAt());
        assertEquals(MineTunnelPlanner.REASON_OUT_OF_REACH, plan.reason());
        assertTrue(plan.steps().isEmpty());
    }

    @Test
    void unsafeStartIsNoStandAndNeverMutatesTheWorld() {
        NavWorldSnapshot.Builder builder = base();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                builder.set(x, GROUND - 1, z, NavBlockKind.AIR, null);
            }
        }
        NavWorldSnapshot world = builder.build();
        NavBlockKind before = world.kindAt(0, GROUND, 0);

        MineTunnelPlan plan = plan(builder, FOUR_NORTH, REACH);

        assertFalse(plan.ok());
        assertEquals(0, plan.blockedAt());
        assertEquals(MineTunnelPlanner.REASON_NO_STAND, plan.reason());
        assertEquals(before, world.kindAt(0, GROUND, 0));
        assertTrue(plan.steps().isEmpty());
    }

    @Test
    void inventoryFullIsAFactNotAnExecutionGate() {
        MineTunnelPlan plan = MineTunnelPlanner.plan(
                NavTestWorld.snapshot(base().build(), PLAYER), FOUR_NORTH, REACH, true);

        assertTrue(plan.ok());
        assertTrue(plan.inventoryFull());
    }

    private static MineTunnelPlan plan(
            NavWorldSnapshot.Builder builder, TunnelSpec spec, double reach) {
        return MineTunnelPlanner.plan(
                NavTestWorld.snapshot(builder.build(), PLAYER), spec, reach, false);
    }

    private static NavWorldSnapshot.Builder base() {
        int radius = 8;
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(
                -radius, MIN_Y, -radius, radius * 2 + 1, 12, radius * 2 + 1);
        for (int y = MIN_Y; y < MIN_Y + 12; y++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    if (y <= GROUND - 1) {
                        solid(builder, x, y, z, "minecraft:stone");
                    } else {
                        builder.set(x, y, z, NavBlockKind.AIR, null);
                    }
                }
            }
        }
        for (int z = -1; z >= -4; z--) {
            solid(builder, 0, GROUND, z, "minecraft:stone");
            solid(builder, 0, GROUND + 1, z, "minecraft:stone");
        }
        return builder;
    }

    private static void solid(
            NavWorldSnapshot.Builder builder, int x, int y, int z, String id) {
        builder.set(x, y, z, NavBlockKind.SOLID, id);
        builder.facts(x, y, z, NavCellFlags.FULL_BLOCK, 1.0F);
    }
}
