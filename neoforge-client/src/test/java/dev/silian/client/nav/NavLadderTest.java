package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * B2b ladder subset: one-block vertical climbs, same-level mount/dismount,
 * hanging-ladder nodes, LADDER_UP/LADDER_DOWN costs and follower intent.
 */
class NavLadderTest {

    private static final double EPSILON = 1.0e-9;

    private final AStarPathfinder pathfinder = new AStarPathfinder();

    @Test
    void climbsAColumnAndStepsOntoTheLedge() {
        ExecutorTestWorld world = ladderWorld();
        NavSettings settings = NavTestSupport.ladderOnly();

        NavTestSupport.Step up = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 0, 2, 0, NavMove.LADDER_UP);
        assertEquals(NavCosts.LADDER_UP, up.cost(), EPSILON);
        NavTestSupport.Step down = NavTestSupport.assertGenerated(
                world, settings, 0, 2, 0, 0, 1, 0, NavMove.LADDER_DOWN);
        assertEquals(NavCosts.LADDER_DOWN, down.cost(), EPSILON);
        NavTestSupport.assertGenerated(
                world, settings, 0, 3, 0, 1, 3, 0, NavMove.WALK);

        NavGoalBlock goal = new NavGoalBlock(1, 3, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(List.of(NavMove.LADDER_UP, NavMove.LADDER_UP, NavMove.WALK),
                moves(result.path()));
        assertEquals(2.0 * NavCosts.LADDER_UP + NavCosts.WALK,
                result.path().totalCost(), EPSILON);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void ladderMovementIsOptIn() {
        ExecutorTestWorld world = ladderWorld();
        NavSettings settings = NavTestSupport.walkOnly();

        assertFalse(NavStanding.isClimbableNode(world, 0, 1, 0, settings));
        for (NavTestSupport.Step step : NavTestSupport.generate(world, settings, 0, 1, 0)) {
            assertFalse(step.move().isLadder(), "ladder edge emitted while disabled: " + step);
        }
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0),
                0, 2, 0, NavMove.LADDER_UP));
    }

    @Test
    void hangingLadderIsANavigableClimbNode() {
        // Two hanging ladder cells with air below; only the climb node rule
        // makes them usable.
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-2, 0, -2, 2, 5, 2, NavBlockKind.PASSABLE);
        builder.set(0, 2, 0, NavBlockKind.CLIMBABLE);
        builder.set(0, 3, 0, NavBlockKind.CLIMBABLE);
        ExecutorTestWorld world = ExecutorTestWorld.of(builder.build());
        NavSettings settings = NavTestSupport.ladderOnly();

        assertFalse(NavStanding.isStandable(world, 0, 2, 0, settings));
        assertTrue(NavStanding.isClimbableNode(world, 0, 2, 0, settings));
        assertTrue(NavStart.isNavigableCell(world, 0, 2, 0, settings));
        assertTrue(new NavGoalBlock(0, 3, 0).isValidTarget(world, settings));
        NavTestSupport.assertGenerated(
                world, settings, 0, 2, 0, 0, 3, 0, NavMove.LADDER_UP);
        NavTestSupport.assertGenerated(
                world, settings, 0, 3, 0, 0, 2, 0, NavMove.LADDER_DOWN);
    }

    @Test
    void followerJumpsUpAndDescendsWithoutJumping() {
        NavPath up = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(0, 2, 0, NavMove.LADDER_UP, NavCosts.LADDER_UP));
        NavPathFollower upFollower = new NavPathFollower(
                up, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(up.start()).onClimbable(true);
        NavInput upInput = upFollower.tick(player);
        assertTrue(upInput.jump());
        assertEquals(0.0, upInput.dx(), EPSILON);
        assertEquals(0.0, upInput.dz(), EPSILON);
        assertFalse(upInput.stop());

        player.position(0.5, 2.0, 0.5);
        assertTrue(upFollower.tick(player).stop());
        assertTrue(upFollower.arrived());

        NavPath down = NavPath.of(
                new NavPathNode(0, 2, 0, null, 0.0),
                new NavPathNode(0, 1, 0, NavMove.LADDER_DOWN, NavCosts.LADDER_DOWN));
        NavPathFollower downFollower = new NavPathFollower(
                down, NavFollowerSettings.defaults());
        FakeNavPlayer downPlayer = FakeNavPlayer.atNode(down.start()).onClimbable(true);
        assertFalse(downFollower.tick(downPlayer).jump());
        downPlayer.position(0.5, 1.0, 0.5);
        assertTrue(downFollower.tick(downPlayer).stop());
        assertTrue(downFollower.arrived());
    }

    @Test
    void ladderUpDoesNotJumpWhenThePlayerIsNotClimbableOrGrounded() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(0, 2, 0, NavMove.LADDER_UP, NavCosts.LADDER_UP));
        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start())
                .onGround(false)
                .onClimbable(false);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertFalse(input.stop());
    }

    @Test
    void revalidatorAcceptsTheLadderRoute() {
        ExecutorTestWorld world = ladderWorld();
        NavSettings settings = NavTestSupport.ladderOnly();
        NavPath path = pathfinder.find(
                world, 0, 1, 0, new NavGoalBlock(1, 3, 0), settings).path();

        NavPathRevalidator.Result result = NavPathRevalidator.revalidate(
                world, settings, path, 0);
        assertTrue(result.valid(), result.reason() + "@" + result.failedIndex());
    }

    @Test
    void ladderPredicatesAreExact() {
        assertTrue(NavMove.LADDER_UP.isLadder());
        assertTrue(NavMove.LADDER_DOWN.isLadder());
        assertFalse(NavMove.LADDER_UP.isFall());
        assertFalse(NavMove.LADDER_UP.isWater());
        assertFalse(NavMove.LADDER_UP.isParkour());
        assertFalse(NavMove.LADDER_UP.isBlockOperation());
    }

    static List<NavMove> moves(NavPath path) {
        return path.nodes().stream()
                .skip(1)
                .map(NavPathNode::move)
                .toList();
    }

    /**
     * Ground at y=0, a ladder column at x=0 through y=1..3, and a walkable
     * ledge at (1,3,0).
     */
    static ExecutorTestWorld ladderWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-2, 0, -2, 3, 0, 2, NavBlockKind.SOLID);
        builder.fill(-2, 1, -2, 3, 7, 2, NavBlockKind.PASSABLE);
        builder.set(0, 1, 0, NavBlockKind.CLIMBABLE);
        builder.set(0, 2, 0, NavBlockKind.CLIMBABLE);
        builder.set(0, 3, 0, NavBlockKind.CLIMBABLE);
        builder.set(1, 2, 0, NavBlockKind.SOLID);
        builder.set(1, 3, 0, NavBlockKind.PASSABLE);
        builder.set(1, 4, 0, NavBlockKind.PASSABLE);
        return ExecutorTestWorld.of(builder.build());
    }
}
