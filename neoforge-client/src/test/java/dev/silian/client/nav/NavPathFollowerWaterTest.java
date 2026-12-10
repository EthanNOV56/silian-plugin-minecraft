package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * SWIM/SWIM_UP/SWIM_DOWN input generation over generated water paths.
 *
 * <p>The walker's water motion is one deterministic jump/gravity model, not
 * Minecraft fluid physics; assertions focus on follower intent and arrival.
 */
class NavPathFollowerWaterTest {

    @Test
    void generatedSurfacePathUsesOnlySwimEdges() {
        ArrayNavWorld world = NavFollowerFixtures.waterSurface(-1, 5, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.SWIM);
        assertEquals(List.of(NavMove.SWIM, NavMove.SWIM, NavMove.SWIM),
                NavFollowerFixtures.moves(path));
    }

    @Test
    void swimKeepsHorizontalDirectionAndNeverJumpsOrSprints() {
        ArrayNavWorld world = NavFollowerFixtures.waterSurface(-1, 5, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.SWIM);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).inWater(true);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertFalse(input.sprint());
        assertTrue(input.dx() > 0.99);
        assertFalse(input.stop());
    }

    @Test
    void surfaceSwimSimulationArrivesInWater() {
        ArrayNavWorld world = NavFollowerFixtures.waterSurface(-1, 5, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.SWIM);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).inWater(true);
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(100);
        assertTrue(follower.arrived());
        assertEquals(0, follower.remainingNodes());
        assertTrue(player.inWater());
        assertFalse(walker.inputs().stream().anyMatch(NavInput::jump));
    }

    @Test
    void swimUpJumpsWhileInWaterBelowTheTarget() {
        ArrayNavWorld world = NavFollowerFixtures.waterColumn();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 0, 2, 0, NavFollowerFixtures.SWIM);
        assertEquals(List.of(NavMove.SWIM_UP), NavFollowerFixtures.moves(path));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).inWater(true);
        NavInput input = follower.tick(player);
        assertTrue(input.jump());
        assertEquals(0.0, input.dx());
        assertEquals(0.0, input.dz());
        assertFalse(input.sprint());
        assertFalse(input.stop());
    }

    @Test
    void swimUpSimulationReachesTheUpperWaterCell() {
        ArrayNavWorld world = NavFollowerFixtures.waterColumn();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 0, 2, 0, NavFollowerFixtures.SWIM);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).inWater(true);
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        double highestY = player.y;
        for (int i = 0; i < 30 && !follower.arrived(); i++) {
            walker.step();
            highestY = Math.max(highestY, player.y);
        }
        assertTrue(follower.arrived());
        assertTrue(highestY > 1.5,
                "the swim-up jump must lift the player above the lower cell");
        assertEquals(1, NavFollowerFixtures.countJumps(walker.inputs()));
    }

    @Test
    void swimUpDoesNotJumpWhenNotInWater() {
        ArrayNavWorld world = NavFollowerFixtures.waterColumn();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 0, 2, 0, NavFollowerFixtures.SWIM);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).onGround(false);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertFalse(input.stop());
    }

    @Test
    void swimUpDoesNotJumpInLava() {
        ArrayNavWorld world = NavFollowerFixtures.waterColumn();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 0, 2, 0, NavFollowerFixtures.SWIM);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start())
                .inWater(true)
                .inLava(true);
        assertFalse(follower.tick(player).jump());
    }

    @Test
    void swimUpAtTargetLevelMaintainsDirectionWithoutJumping() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 2, 0, NavMove.SWIM_UP, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 2.2, 0.5).inWater(true);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertTrue(input.dx() > 0.99);
        assertFalse(input.stop());
    }

    @Test
    void swimUpNearTheSurfaceStillMovesWhenJumpIsNotNeeded() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 2, 0, NavMove.SWIM_UP, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.8, 0.5).inWater(true);
        NavInput input = follower.tick(player);
        assertFalse(input.jump(), "difference is only 0.2, no upward press");
        assertTrue(input.dx() > 0.99);
    }

    @Test
    void swimUpThenHorizontalSwimContinuesToTheGoal() {
        ArrayNavWorld world = NavFollowerFixtures.waterStepThenSwim();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 2, 2, 0, NavFollowerFixtures.SWIM);
        assertEquals(List.of(NavMove.SWIM_UP, NavMove.SWIM, NavMove.SWIM),
                NavFollowerFixtures.moves(path));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).inWater(true);
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(200);
        assertTrue(follower.arrived(), "final position=" + player.x + "," + player.y);
        assertFalse(follower.needsReplan());
        assertTrue(NavFollowerFixtures.countJumps(walker.inputs()) >= 1);
    }

    @Test
    void swimDownNeverJumpsAndSinksInTheSimulation() {
        ArrayNavWorld world = NavFollowerFixtures.waterColumn();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 2, 0, 0, 1, 0, NavFollowerFixtures.SWIM);
        assertEquals(List.of(NavMove.SWIM_DOWN), NavFollowerFixtures.moves(path));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).inWater(true);
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(100);
        assertTrue(follower.arrived());
        assertEquals(1.0, player.y, 1.0e-9);
        assertFalse(walker.inputs().stream().anyMatch(NavInput::jump));
    }

    @Test
    void swimDownDirectionIsZeroInAVerticalColumnAndStillActive() {
        ArrayNavWorld world = NavFollowerFixtures.waterColumn();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 2, 0, 0, 1, 0, NavFollowerFixtures.SWIM);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(
                FakeNavPlayer.atNode(path.start()).inWater(true));
        assertFalse(input.jump());
        assertEquals(0.0, input.dx());
        assertEquals(0.0, input.dz());
        assertFalse(input.stop());
    }

    @Test
    void swimUpToShoreJumpsAndArrivesOnGround() {
        ArrayNavWorld world = NavFollowerFixtures.waterShoreUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.SWIM);
        assertEquals(List.of(NavMove.SWIM_UP), NavFollowerFixtures.moves(path));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start()).inWater(true);
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        double highestY = player.y;
        for (int i = 0; i < 30 && !follower.arrived(); i++) {
            walker.step();
            highestY = Math.max(highestY, player.y);
        }
        assertTrue(follower.arrived());
        assertTrue(highestY > 1.5, "the water jump must lift the player");
        assertTrue(NavFollowerFixtures.countJumps(walker.inputs()) >= 1);
    }

    @Test
    void swimUpArrivesOnGroundAtTheHigherShoreCell() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 2, 0, NavMove.SWIM_UP, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(1.5, 2.0, 0.5).onGround(true);
        assertTrue(follower.tick(player).stop());
        assertTrue(follower.arrived());
    }

    @Test
    void waterFollowerStillStopsWhenTheScreenOpens() {
        ArrayNavWorld world = NavFollowerFixtures.waterSurface(-1, 5, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.SWIM);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start())
                .inWater(true)
                .screenOpen(true);
        assertTrue(follower.tick(player).stop());
        assertTrue(follower.cancelled());
    }
}
