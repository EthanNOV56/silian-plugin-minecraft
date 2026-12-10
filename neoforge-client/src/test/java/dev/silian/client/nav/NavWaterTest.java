package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** M2a swimming edges: water entry/exit, vertical swimming, lava, headroom. */
class NavWaterTest {

    private static final double EPSILON = 1.0e-9;

    private final AStarPathfinder pathfinder = new AStarPathfinder();

    @Test
    void poolPathIsFoundBySwimmingAcrossTheSurface() {
        ArrayNavWorld world = poolWorld(false);
        NavSettings settings = NavTestSupport.swimOnly();
        NavGoal goal = new NavGoalBlock(4, 1, 0);

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);

        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(4, result.path().size() - 1);
        assertEquals(4 * NavCosts.SWIM, result.path().totalCost(), EPSILON);
        for (int i = 1; i < result.path().size(); i++) {
            assertEquals(NavMove.SWIM, result.path().nodes().get(i).move());
        }
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void poolPathIsBlockedWhenSwimmingIsDisabled() {
        ArrayNavWorld world = poolWorld(false);
        NavGoal goal = new NavGoalBlock(4, 1, 0);

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, NavTestSupport.walkOnly());

        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void lavaBarrierIsNeverSwimmable() {
        ArrayNavWorld world = poolWorld(true);
        NavSettings settings = NavTestSupport.swimOnly();
        NavGoal goal = new NavGoalBlock(4, 1, 0);

        NavTestSupport.assertNoLanding(world, settings, 1, 1, 0, 2, 1, 0);
        assertFalse(NavStanding.isWaterNode(world, 2, 1, 0, settings),
                "lava must never be a water node");
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void waterRequiresAFreeHeadCell() {
        ArrayNavWorld world = poolWorld(false);
        // The water cell itself is valid, but its head is solid.
        world = NavTestSupport.withCell(world, 1, 2, 0, NavBlockKind.SOLID);
        NavSettings settings = NavTestSupport.swimOnly();

        assertFalse(NavStanding.isWaterNode(world, 1, 1, 0, settings));
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 1, 0);
    }

    @Test
    void swimUpAndDownAreGeneratedInsideADeepColumn() {
        ArrayNavWorld world = deepWaterColumn();
        NavSettings settings = NavTestSupport.swimOnly();

        NavTestSupport.Step up = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 0, 2, 0, NavMove.SWIM_UP);
        assertEquals(NavCosts.moveCost(NavMove.SWIM_UP, false), up.cost(), EPSILON);
        NavTestSupport.Step down = NavTestSupport.assertGenerated(
                world, settings, 0, 3, 0, 0, 2, 0, NavMove.SWIM_DOWN);
        assertEquals(NavCosts.SWIM_DOWN, down.cost(), EPSILON);
        NavTestSupport.assertNoLanding(world, settings, 0, 3, 0, 0, 4, 0);
    }

    @Test
    void waterStartAndGoalAreNavigableOnlyWhenSwimmingIsEnabled() {
        ArrayNavWorld world = deepWaterColumn();
        NavSettings settings = NavTestSupport.swimOnly();
        NavGoal goal = new NavGoalBlock(0, 3, 0);

        assertTrue(NavStanding.isWaterNode(world, 0, 1, 0, settings));
        assertFalse(NavStanding.isStandable(world, 0, 1, 0, settings),
                "a water node is not a standing node");
        assertTrue(goal.isValidTarget(world, settings));
        assertFalse(goal.isValidTarget(world, NavTestSupport.walkOnly()));

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(2, result.path().size() - 1);
        assertEquals(2 * NavCosts.moveCost(NavMove.SWIM_UP, false),
                result.path().totalCost(), EPSILON);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());

        NavResult disabled = pathfinder.find(
                world, 0, 1, 0, goal, NavTestSupport.walkOnly());
        assertEquals(NavStatus.INVALID_START, disabled.status());
    }

    @Test
    void diagonalSwimmingIsNotGenerated() {
        ArrayNavWorld world = openWater();
        NavSettings settings = NavTestSupport.swimOnly();
        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 0, 1, 0);

        assertNotNull(NavTestSupport.findStep(steps, 1, 1, 0, NavMove.SWIM));
        assertNull(NavTestSupport.findStep(steps, 1, 1, 1, NavMove.SWIM));
        for (NavTestSupport.Step step : steps) {
            if (step.move().isWater()) {
                assertTrue(step.x() == 0 || step.z() == 0,
                        "diagonal water edge emitted: " + step);
            }
        }
    }

    @Test
    void aSubmergedColumnCannotExitSidewaysOntoTheSameLevelShore() {
        // Two water blocks deep: the foot node is submerged and the adjacent
        // same-level ground column is lower than the water surface.
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 4, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 4, 5, 1, NavBlockKind.PASSABLE);
        builder.set(1, 1, 0, NavBlockKind.WATER);
        builder.set(1, 2, 0, NavBlockKind.WATER);
        // The +1 shore is standable and reachable through SWIM_UP, but the
        // submerged foot node must not walk out at the same Y.
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 2, 0, NavBlockKind.PASSABLE);
        ArrayNavWorld world = builder.build();
        NavSettings settings = NavTestSupport.swimOnly();

        assertTrue(NavStanding.isWaterNode(world, 1, 1, 0, settings));
        assertFalse(NavStanding.isSurfaceWaterNode(world, 1, 1, 0, settings));
        NavTestSupport.assertNoLanding(world, settings, 1, 1, 0, 2, 1, 0);
        NavTestSupport.assertGenerated(
                world, settings, 1, 1, 0, 2, 2, 0, NavMove.SWIM_UP);
    }

    @Test
    void unloadedNeighbourRejectsAWaterNode() {
        NavSettings settings = NavTestSupport.swimOnly();
        ArrayNavWorld world = NavTestSupport.withUnloaded(openWater(), 1, 1, 0);

        assertFalse(NavStanding.isWaterNode(world, 0, 1, 0, settings),
                "a water node beside unloaded data must fail closed");
        NavTestSupport.assertNoLanding(world, settings, -1, 1, 0, 0, 1, 0);

        NavSettings relaxed = settings.toBuilder().avoidDangerAdjacent(false).build();
        assertTrue(NavStanding.isWaterNode(world, 0, 1, 0, relaxed),
                "avoidDangerAdjacent=false is the explicit opt-out");
    }

    @Test
    void dangerNeighbourRejectsAWaterNode() {
        NavSettings settings = NavTestSupport.swimOnly();
        ArrayNavWorld world = NavTestSupport.withCell(openWater(), 1, 1, 0, NavBlockKind.DANGER);

        assertFalse(NavStanding.isWaterNode(world, 0, 1, 0, settings),
                "a water node beside danger/lava must be rejected");
        NavTestSupport.assertNoLanding(world, settings, -1, 1, 0, 0, 1, 0);

        NavSettings relaxed = settings.toBuilder().avoidDangerAdjacent(false).build();
        assertTrue(NavStanding.isWaterNode(world, 0, 1, 0, relaxed));
    }

    private static ArrayNavWorld poolWorld(boolean lavaBarrier) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 5, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 5, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -1, 5, 3, -1, NavBlockKind.SOLID);
        builder.fill(-1, 1, 1, 5, 3, 1, NavBlockKind.SOLID);
        for (int x = 1; x <= 3; x++) {
            builder.set(x, 1, 0, NavBlockKind.WATER);
        }
        if (lavaBarrier) {
            builder.set(2, 1, 0, NavBlockKind.LAVA);
        }
        return builder.build();
    }

    private static ArrayNavWorld deepWaterColumn() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 1, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 1, 6, 1, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -1, -1, 6, 1, NavBlockKind.SOLID);
        builder.fill(1, 1, -1, 1, 6, 1, NavBlockKind.SOLID);
        builder.fill(0, 1, -1, 0, 6, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 0, 6, 1, NavBlockKind.SOLID);
        builder.set(0, 1, 0, NavBlockKind.WATER);
        builder.set(0, 2, 0, NavBlockKind.WATER);
        builder.set(0, 3, 0, NavBlockKind.WATER);
        return builder.build();
    }

    private static ArrayNavWorld openWater() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-2, 0, -2, 2, 0, 2, NavBlockKind.SOLID);
        builder.fill(-2, 1, -2, 2, 4, 2, NavBlockKind.PASSABLE);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                builder.set(x, 1, z, NavBlockKind.WATER);
            }
        }
        return builder.build();
    }
}
