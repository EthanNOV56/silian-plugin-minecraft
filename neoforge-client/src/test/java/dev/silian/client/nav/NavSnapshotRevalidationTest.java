package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * M4a P1 regression: A* plans on one immutable snapshot, so a MINE/PLACE
 * operation can invalidate a later edge or the final goal. These tests pin the
 * two known stale-route shapes and the executor revalidation gate; they do not
 * claim that A* models cumulative world deltas.
 */
class NavSnapshotRevalidationTest {

    @Test
    void mineCanMakeALaterWalkFloatAfterTheSnapshotIsApplied() {
        DigTestWorld planningWorld = staleWalkWorld();
        NavSettings settings = NavTestSupport.mineOnly();
        NavGoal goal = new NavGoalBlock(2, 2, 0);

        NavResult result = new AStarPathfinder().find(
                planningWorld, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(List.of(NavMove.MINE, NavMove.JUMP_UP, NavMove.WALK),
                moves(result.path()));
        assertTrue(result.path().requiresExecutorRevalidation());
        assertTrue(goal.isValidTarget(planningWorld, settings),
                "the goal is standable in the planning snapshot");

        DigTestWorld afterMine = DigTestWorld.wrap(
                        NavTestSupport.withCell(planningWorld.base(), 2, 1, 0, NavBlockKind.PASSABLE))
                .withBreakable(2, 1, 0, 10.0);
        assertFalse(goal.isValidTarget(afterMine, settings),
                "the goal lost the support that the MINE edge removed");
        assertNull(NavTestSupport.findStep(
                        NavTestSupport.generate(afterMine, settings, 3, 2, 0),
                        2, 2, 0, NavMove.WALK),
                "the stale final WALK must not survive executor revalidation");
    }

    @Test
    void mineCanRemoveTheFaceThatALaterPlaceDependsOn() {
        DigTestWorld planningWorld = stalePlaceWorld();
        NavSettings settings = NavTestSupport.digOnly();
        NavGoal goal = new NavGoalBlock(3, 2, 0);

        NavResult result = new AStarPathfinder().find(
                planningWorld, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(List.of(NavMove.MINE, NavMove.PLACE), moves(result.path()));
        assertTrue(result.path().requiresExecutorRevalidation());
        assertTrue(goal.isValidTarget(planningWorld, settings),
                "the goal is a legal PLACE destination in the snapshot");

        DigTestWorld afterMine = DigTestWorld.wrap(
                        NavTestSupport.withCell(planningWorld.base(), 2, 1, 0, NavBlockKind.PASSABLE))
                .withPlaceable(3, 1, 0, 0.0);
        assertFalse(goal.isValidTarget(afterMine, settings),
                "the goal lost the face that the MINE edge removed");
        assertNull(NavTestSupport.findStep(
                        NavTestSupport.generate(afterMine, settings, 2, 1, 0),
                        3, 2, 0, NavMove.PLACE),
                "the stale PLACE must not survive executor revalidation");
    }

    private static List<NavMove> moves(NavPath path) {
        return path.nodes().stream()
                .map(NavPathNode::move)
                .filter(move -> move != null)
                .toList();
    }

    /** Start (1,1,0), wall (2,1,0), jump to (3,2,0), walk back to (2,2,0). */
    private static DigTestWorld staleWalkWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -1, 4, 0, 1, NavBlockKind.SOLID);
        builder.fill(0, 1, -1, 4, 5, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 1, -1, 4, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 4, 5, 1, NavBlockKind.SOLID);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(1, 3, 0, NavBlockKind.SOLID);
        builder.set(3, 1, 0, NavBlockKind.SOLID);
        return DigTestWorld.wrap(builder.build()).withBreakable(2, 1, 0, 10.0);
    }

    /**
     * Start (1,1,0), wall (2,1,0); the only placement face for a step-up to
     * (3,2,0) is that wall, because the floor/other faces around (3,1,0) are
     * intentionally removed.
     */
    private static DigTestWorld stalePlaceWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -1, 5, 0, 1, NavBlockKind.SOLID);
        builder.fill(0, 1, -1, 5, 5, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 1, -1, 5, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 5, 5, 1, NavBlockKind.SOLID);
        builder.set(1, 3, 0, NavBlockKind.SOLID);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(3, 0, 0, NavBlockKind.PASSABLE);
        builder.set(3, 1, 1, NavBlockKind.PASSABLE);
        builder.set(3, 1, -1, NavBlockKind.PASSABLE);
        return DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 0, 10.0)
                .withPlaceable(3, 1, 0, 0.0);
    }
}
