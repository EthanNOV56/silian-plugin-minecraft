package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Small deterministic smoke benchmarks with deliberately loose bounds. They are
 * not performance gates and do not assert a minimum wall-clock time.
 *
 * <p>Observed expansions for the current implementation: 64 cubed open diagonal
 * ~2742, 64 cubed wall detour ~3515, 128x128 flat diagonal ~11414. The tests gate
 * at {@code <= 20000} expansions and {@code < 2000 ms}; the 128x128 case also
 * asserts a non-trivial search ({@code > 1000} expansions). A larger stress
 * benchmark belongs in M2 once a live world adapter exists.
 */
class NavBenchmarkTest {

    @Test
    void sixtyFourCubedWorldFindsAPathWithinBudgetAndTwoSeconds() {
        ArrayNavWorld world = sixtyFourCubedWorld();
        NavGoal goal = new NavGoalBlock(62, 1, 62);
        NavSettings settings = NavSettings.builder()
                .maxNodes(20_000)
                .timeoutMs(2_000L)
                .build();
        AStarPathfinder pathfinder = new AStarPathfinder();
        NavResult result = pathfinder.find(world, 1, 1, 1, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(result.expanded() <= 20_000);
        assertTrue(result.elapsedMs() < 2_000L,
                "search took " + result.elapsedMs() + " ms");
        assertTrue(goal.isGoal(new NavNode(
                result.path().end().x(), result.path().end().y(), result.path().end().z())));
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void sixtyFourCubedWorldWithWallDetourFindsAPathWithinBudget() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, 0, 63, 0, 63, NavBlockKind.SOLID);
        builder.fill(0, 1, 0, 63, 63, 63, NavBlockKind.PASSABLE);
        for (int z = 0; z < 62; z++) {
            for (int y = 1; y <= 63; y++) {
                builder.set(32, y, z, NavBlockKind.SOLID);
            }
        }
        ArrayNavWorld world = builder.build();
        NavGoal goal = new NavGoalBlock(62, 1, 1);
        NavSettings settings = NavSettings.builder()
                .maxNodes(20_000)
                .timeoutMs(2_000L)
                .build();
        AStarPathfinder pathfinder = new AStarPathfinder();
        NavResult result = pathfinder.find(world, 1, 1, 1, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(result.expanded() <= 20_000);
        assertTrue(result.elapsedMs() < 2_000L);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
        for (NavPathNode node : result.path().nodes()) {
            if (node.x() == 32) {
                assertTrue(node.z() >= 62, "path crossed the wall at " + node);
            }
        }
        assertTrue(result.path().nodes().stream().anyMatch(node -> node.z() >= 62),
                "detour should use the open end of the wall");
    }


    @Test
    void largerFlatWorldStaysInsideTheTwentyThousandNodeBudget() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, 0, 127, 0, 127, NavBlockKind.SOLID);
        builder.fill(0, 1, 0, 127, 5, 127, NavBlockKind.PASSABLE);
        ArrayNavWorld world = builder.build();
        NavGoal goal = new NavGoalBlock(126, 1, 126);
        NavSettings settings = NavSettings.builder()
                .maxNodes(20_000)
                .maxPath(512)
                .timeoutMs(2_000L)
                .build();
        AStarPathfinder pathfinder = new AStarPathfinder();
        NavResult result = pathfinder.find(world, 1, 1, 1, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(result.expanded() > 1_000, "search should be non-trivial");
        assertTrue(result.expanded() <= 20_000);
        assertTrue(result.elapsedMs() < 2_000L);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    private static ArrayNavWorld sixtyFourCubedWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, 0, 63, 0, 63, NavBlockKind.SOLID);
        builder.fill(0, 1, 0, 63, 63, 63, NavBlockKind.PASSABLE);
        return builder.build();
    }
}
