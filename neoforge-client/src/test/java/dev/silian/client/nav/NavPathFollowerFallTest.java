package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Drop edges: walk off the ledge, never jump, land before advancing. */
class NavPathFollowerFallTest {

    @Test
    void generatedDropPathUsesFallOne() {
        ArrayNavWorld world = NavFollowerFixtures.dropOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 2, 0, 1, 1, 0, NavFollowerFixtures.WALK);
        assertEquals(List.of(NavMove.FALL_1), NavFollowerFixtures.moves(path));
    }

    @Test
    void fallWalksTowardTheLowerCellAndNeverJumps() {
        ArrayNavWorld world = NavFollowerFixtures.dropOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 2, 0, 1, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(100);
        for (NavInput input : walker.inputs()) {
            assertFalse(input.jump(), "FALL must never press jump");
        }
        assertTrue(follower.arrived());
        assertEquals(1.0, player.y, 1.0e-9);
    }

    @Test
    void walkerObservesAnAirbornePhaseBeforeLanding() {
        ArrayNavWorld world = NavFollowerFixtures.dropOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 2, 0, 1, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        boolean airborne = false;
        for (int i = 0; i < 50 && !follower.arrived(); i++) {
            walker.step();
            airborne |= !player.onGround();
        }
        assertTrue(airborne, "walking off the ledge must leave the ground");
        assertTrue(follower.arrived());
    }

    @Test
    void fallDirectionIsHorizontalTowardTheLanding() {
        ArrayNavWorld world = NavFollowerFixtures.dropOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 2, 0, 1, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(FakeNavPlayer.atNode(path.start()));
        assertFalse(input.jump());
        assertTrue(input.dx() > 0.99);
        assertEquals(0.0, input.dz());
        assertFalse(input.stop());
    }

    @Test
    void fallThenWalkContinuesOnTheLowerLevel() {
        ArrayNavWorld world = NavFollowerFixtures.dropOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 2, 0, 2, 1, 0, NavFollowerFixtures.WALK);
        assertEquals(NavMove.FALL_1, path.nodes().get(1).move());
        assertTrue(NavFollowerFixtures.moves(path).contains(NavMove.WALK));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(200);
        assertTrue(follower.arrived(), "final position=" + player.x + "," + player.y);
        assertFalse(follower.needsReplan());
        assertEquals(1.0, player.y, 1.0e-9);
        assertFalse(walker.inputs().stream().anyMatch(NavInput::jump));
    }

    @Test
    void fallDoesNotSprint() {
        ArrayNavWorld world = NavFollowerFixtures.dropOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 2, 0, 1, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(FakeNavPlayer.atNode(path.start()));
        assertFalse(input.sprint());
    }

    @Test
    void multiBlockFallKindsAreAllJumpless() {
        for (int drop = 1; drop <= 4; drop++) {
            NavPath path = NavPath.of(
                    new NavPathNode(0, 5, 0, null, 0.0),
                    new NavPathNode(0, 5 - drop, 0, NavMove.fall(drop),
                            NavCosts.moveCost(NavMove.fall(drop), false)));
            NavPathFollower follower = new NavPathFollower(
                    path, NavFollowerSettings.defaults());
            FakeNavPlayer player = new FakeNavPlayer(0.5, 5.0, 0.5);
            NavInput input = follower.tick(player);
            assertFalse(input.jump(), "drop " + drop);
            assertEquals(0.0, input.dx());
            assertEquals(0.0, input.dz());
            assertFalse(input.stop());
        }
    }

    @Test
    void finalFallWaitsForGroundEvenWhenHorizontallyInsideTolerance() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 3, 0, null, 0.0),
                new NavPathNode(0, 2, 0, NavMove.FALL_1, 1.56));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 2.2, 0.5).onGround(false);
        NavInput input = follower.tick(player);
        assertFalse(input.stop());
        assertFalse(follower.arrived());

        player.onGround(true);
        player.y = 2.0;
        assertTrue(follower.tick(player).stop());
        assertTrue(follower.arrived());
    }

    @Test
    void fallDoesNotPressJumpWhenTheDropIsStillFarAboveTheLanding() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 5, 0, null, 0.0),
                new NavPathNode(0, 1, 0, NavMove.FALL_4, 4.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 5.0, 0.5).onGround(true);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertFalse(follower.arrived());
        assertFalse(input.stop());
    }
}
