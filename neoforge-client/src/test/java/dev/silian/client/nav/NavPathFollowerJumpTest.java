package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** JUMP_UP edge discovery, takeoff gating, cooldown, budget, and landing. */
class NavPathFollowerJumpTest {

    @Test
    void generatedStepUpPathUsesExactlyJumpUp() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        assertEquals(List.of(NavMove.JUMP_UP), NavFollowerFixtures.moves(path));
    }

    @Test
    void jumpIsPressedAtTheLaunchOnTheFirstTick() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(FakeNavPlayer.atNode(path.start()));
        assertTrue(input.jump());
        assertTrue(input.dx() > 0.99);
        assertFalse(input.sprint());
        assertFalse(input.stop());
    }

    @Test
    void jumpUpDoesNotPressWhileAirborne() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).onGround(false);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertFalse(input.stop());
    }

    @Test
    void jumpUpDoesNotPressWhenFarFromTheLaunchWaypoint() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(2.0, 1.0, 0.5);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertFalse(follower.needsReplan());
    }

    @Test
    void jumpCooldownSeparatesPressesByTheConfiguredTicks() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        List<Integer> jumpTicks = new ArrayList<>();
        for (int tick = 1; tick <= 16; tick++) {
            NavInput input = follower.tick(player);
            if (input.jump()) {
                jumpTicks.add(tick);
            }
        }
        assertEquals(List.of(1, 6, 11, 16), jumpTicks);
    }

    @Test
    void customJumpCooldownIsRespected() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withJumpCooldownTicks(2));
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        List<Integer> jumpTicks = new ArrayList<>();
        for (int tick = 1; tick <= 7; tick++) {
            if (follower.tick(player).jump()) {
                jumpTicks.add(tick);
            }
        }
        assertEquals(List.of(1, 3, 5, 7), jumpTicks);
    }

    @Test
    void jumpBudgetReportsAfterTheConfiguredBudgetWithoutOverShooting() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withJumpBudget(2));
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        List<NavInput> inputs = new ArrayList<>();
        for (int tick = 1; tick <= 11; tick++) {
            inputs.add(follower.tick(player));
        }
        assertEquals(2, NavFollowerFixtures.countJumps(inputs));
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_JUMP_BUDGET, follower.replanReason());
        assertTrue(inputs.get(inputs.size() - 1).stop());
    }

    @Test
    void zeroJumpBudgetReportsOnFirstRequestedJump() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withJumpBudget(0));
        NavInput input = follower.tick(FakeNavPlayer.atNode(path.start()));
        assertFalse(input.jump());
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_JUMP_BUDGET, follower.replanReason());
    }

    @Test
    void noJumpRequestDoesNotConsumeBudget() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 6, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withJumpBudget(0));
        NavInput input = follower.tick(FakeNavPlayer.atNode(path.start()));
        assertFalse(input.jump());
        assertFalse(follower.needsReplan());
    }

    @Test
    void jumpUpSimulationLandsOnTheHigherCellAndArrives() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(100);
        assertTrue(follower.arrived(), "final position=" + player.x + "," + player.y);
        assertEquals(2.0, player.y, 1.0e-9);
        assertEquals(1, NavFollowerFixtures.countJumps(walker.inputs()));
    }

    @Test
    void finalJumpUpWaitsForGroundBeforeArriving() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.7, 0.5).onGround(false);
        NavInput input = follower.tick(player);
        assertFalse(follower.arrived());
        assertEquals(1, follower.nodeIndex());
        assertFalse(input.jump());
        assertFalse(input.stop());

        player.onGround(true);
        player.y = 2.0;
        assertTrue(follower.tick(player).stop());
        assertTrue(follower.arrived());
    }

    @Test
    void jumpUpThenWalkContinuesOnTheHigherLevel() {
        ArrayNavWorld world = NavFollowerFixtures.stepUpThenWalk();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 2, 0, NavFollowerFixtures.WALK);
        assertTrue(NavFollowerFixtures.moves(path).contains(NavMove.JUMP_UP));
        assertTrue(NavFollowerFixtures.moves(path).contains(NavMove.WALK));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(200);
        assertTrue(follower.arrived(), "final position=" + player.x + "," + player.y);
        assertFalse(follower.needsReplan());
        assertEquals(2.0, player.y, 1.0e-9);
        assertEquals(1, NavFollowerFixtures.countJumps(walker.inputs()));
    }

    @Test
    void jumpUpDoesNotJumpAfterLandingOnTheTarget() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(1.5, 2.0, 0.5);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertTrue(input.stop());
        assertTrue(follower.arrived());
    }

    @Test
    void jumpDirectionPointsAtTheLandingCell() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 2, 1, NavMove.JUMP_UP,
                        NavCosts.moveCost(NavMove.JUMP_UP, true)));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(new FakeNavPlayer(0.5, 1.0, 0.5));
        assertTrue(input.jump());
        assertTrue(input.dx() > 0.0);
        assertTrue(input.dz() > 0.0);
        assertEquals(1.0, Math.hypot(input.dx(), input.dz()), 1.0e-9);
    }

    @Test
    void jumplessMovesNeverPressJumpEvenWithBudgetAvailable() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 6, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        for (int i = 0; i < 10; i++) {
            assertFalse(follower.tick(player).jump());
        }
        assertFalse(follower.needsReplan());
    }
}
