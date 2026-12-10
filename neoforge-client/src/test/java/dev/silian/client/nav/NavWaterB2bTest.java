package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * B2b water completion: shallow/surface vs deep/submerged nodes, surface-only
 * shore exits, vertical up/down and no land/parkour edge from water.
 */
class NavWaterB2bTest {

    private static final double EPSILON = 1.0e-9;

    private final AStarPathfinder pathfinder = new AStarPathfinder();

    @Test
    void oneDeepWaterIsShallowAndCanExitSideways() {
        ExecutorTestWorld world = shallowPool();
        NavSettings settings = NavTestSupport.swimOnly();

        assertTrue(NavStanding.isWaterNode(world, 1, 1, 0, settings));
        assertTrue(NavStanding.isShallowWaterNode(world, 1, 1, 0, settings));
        assertFalse(NavStanding.isDeepWaterNode(world, 1, 1, 0, settings));
        assertTrue(NavStanding.isNavigableCell(world, 1, 1, 0, settings));
        NavTestSupport.assertGenerated(
                world, settings, 1, 1, 0, 0, 1, 0, NavMove.SWIM);
        NavTestSupport.assertGenerated(
                world, settings, 1, 1, 0, 2, 1, 0, NavMove.SWIM);
    }

    @Test
    void twoDeepWaterHasASurfaceNodeAndASubmergedNode() {
        ExecutorTestWorld world = deepPool();
        NavSettings settings = NavTestSupport.swimOnly();

        assertTrue(NavStanding.isShallowWaterNode(world, 0, 2, 0, settings));
        assertFalse(NavStanding.isDeepWaterNode(world, 0, 2, 0, settings));
        assertFalse(NavStanding.isShallowWaterNode(world, 0, 1, 0, settings));
        assertTrue(NavStanding.isDeepWaterNode(world, 0, 1, 0, settings));
        assertTrue(NavStanding.isNavigableCell(world, 0, 1, 0, settings));

        NavTestSupport.Step up = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 0, 2, 0, NavMove.SWIM_UP);
        assertEquals(NavCosts.moveCost(NavMove.SWIM_UP, false), up.cost(), EPSILON);
        NavTestSupport.assertGenerated(
                world, settings, 0, 2, 0, 0, 1, 0, NavMove.SWIM_DOWN);
        NavTestSupport.assertGenerated(
                world, settings, 0, 2, 0, 0, 2, 1, NavMove.SWIM);
    }

    @Test
    void aSubmergedNodeCannotExitSidewaysAtItsOwnLevel() {
        ExecutorTestWorld world = deepPool();
        NavSettings settings = NavTestSupport.swimOnly();

        // The side cell at the submerged level is the solid shore wall; the
        // only way out is to swim up one level first.
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 0, 1, 1);
        NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 0, 2, 1, NavMove.SWIM_UP);
    }

    @Test
    void deepSwimmingStaysInWaterEdges() {
        ExecutorTestWorld world = deepPool();
        NavSettings settings = NavTestSupport.swimOnly();
        NavGoalBlock goal = new NavGoalBlock(2, 1, 0);

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        for (NavPathNode node : result.path().nodes()) {
            if (node.move() != null) {
                assertTrue(node.move().isWater(), "non-water edge from water: " + node);
            }
        }
        assertEquals(2 * NavCosts.SWIM, result.path().totalCost(), EPSILON);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void noLandEdgeIsGeneratedFromAWaterNode() {
        ExecutorTestWorld world = shallowPool();
        NavSettings settings = NavTestSupport.swimOnly();

        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 1, 1, 0);
        for (NavTestSupport.Step step : steps) {
            assertTrue(step.move().isWater(), "non-water edge from water: " + step);
            assertFalse(step.move().isParkour(), "parkour from water: " + step);
        }
    }

    @Test
    void swimUpUsesTheDeepColumnAndTheFollowerJumps() {
        ArrayNavWorld column = NavFollowerFixtures.waterColumn();
        NavPath path = NavFollowerFixtures.find(
                column, 0, 1, 0, 0, 2, 0, NavFollowerFixtures.SWIM);
        assertEquals(List.of(NavMove.SWIM_UP), moves(path));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).inWater(true);
        assertTrue(follower.tick(player).jump());
    }

    static List<NavMove> moves(NavPath path) {
        return path.nodes().stream()
                .skip(1)
                .map(NavPathNode::move)
                .toList();
    }

    static ExecutorTestWorld shallowPool() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 4, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 4, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -1, 4, 4, -1, NavBlockKind.SOLID);
        builder.fill(-1, 1, 1, 4, 4, 1, NavBlockKind.SOLID);
        for (int x = 1; x <= 3; x++) {
            builder.set(x, 1, 0, NavBlockKind.WATER);
        }
        return ExecutorTestWorld.of(builder.build());
    }

    /**
     * Two-deep pool: water at y=1 and y=2 for x=0..2. At x=1 there is a solid
     * shore wall at y=1 and y=2, with a walkable shore foot at y=3.
     */
    static ExecutorTestWorld deepPool() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-2, 0, -1, 4, 0, 2, NavBlockKind.SOLID);
        builder.fill(-2, 1, -1, 4, 6, 2, NavBlockKind.PASSABLE);
        builder.fill(-2, 1, -1, 4, 6, -1, NavBlockKind.SOLID);
        // A one-block-high shore at z=1: solid at the submerged level, walkable
        // at the surface level.
        builder.fill(-2, 1, 1, 4, 1, 1, NavBlockKind.SOLID);
        for (int x = 0; x <= 2; x++) {
            builder.set(x, 1, 0, NavBlockKind.WATER);
            builder.set(x, 2, 0, NavBlockKind.WATER);
        }
        return ExecutorTestWorld.of(builder.build());
    }
}
