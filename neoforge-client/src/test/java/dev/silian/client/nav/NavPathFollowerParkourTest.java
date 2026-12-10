package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Parkour edge input: sprint, edge-timed jump, no early jump, landing. */
class NavPathFollowerParkourTest {

    @Test
    void generatedOneCellGapPathUsesParkourOne() {
        ArrayNavWorld world = NavFollowerFixtures.parkourOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 2, 1, 0, NavFollowerFixtures.PARKOUR);
        assertEquals(List.of(NavMove.PARKOUR_1), NavFollowerFixtures.moves(path));
    }

    @Test
    void parkourSprintsBeforeAndDuringTheJump() {
        ArrayNavWorld world = NavFollowerFixtures.parkourOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 2, 1, 0, NavFollowerFixtures.PARKOUR);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        NavInput first = walker.step();
        assertTrue(first.sprint());
        assertFalse(first.jump());
        assertFalse(first.stop());
    }

    @Test
    void parkourDoesNotJumpOnTheLaunchCentre() {
        ArrayNavWorld world = NavFollowerFixtures.parkourOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 2, 1, 0, NavFollowerFixtures.PARKOUR);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(FakeNavPlayer.atNode(path.start()));
        assertFalse(input.jump());
        assertTrue(input.sprint());
    }

    @Test
    void parkourJumpsAfterLeavingTheLaunchCentreNearTheEdge() {
        ArrayNavWorld world = NavFollowerFixtures.parkourOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 2, 1, 0, NavFollowerFixtures.PARKOUR);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        assertFalse(walker.step().jump());
        NavInput second = walker.step();
        assertTrue(second.jump());
        assertTrue(second.sprint());
    }

    @Test
    void parkourDoesNotJumpWhileAirborne() {
        ArrayNavWorld world = NavFollowerFixtures.parkourOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 2, 1, 0, NavFollowerFixtures.PARKOUR);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(1.1, 1.4, 0.5).onGround(false);
        NavInput input = follower.tick(player);
        assertFalse(input.jump());
        assertTrue(input.sprint());
    }

    @Test
    void parkourOneSimulationClearsTheGapAndArrives() {
        ArrayNavWorld world = NavFollowerFixtures.parkourOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 2, 1, 0, NavFollowerFixtures.PARKOUR);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(100);
        assertTrue(follower.arrived(), "final position=" + player.x + "," + player.y);
        assertTrue(player.y >= 1.0 - 1.0e-9);
        assertEquals(1, NavFollowerFixtures.countJumps(walker.inputs()));
    }

    @Test
    void parkourTwoSimulationClearsTheWiderGapAndArrives() {
        ArrayNavWorld world = NavFollowerFixtures.parkourTwo();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.PARKOUR);
        assertEquals(List.of(NavMove.PARKOUR_2), NavFollowerFixtures.moves(path));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(100);
        assertTrue(follower.arrived(), "final position=" + player.x + "," + player.y);
        assertEquals(1, NavFollowerFixtures.countJumps(walker.inputs()));
    }

    @Test
    void parkourTwoDoesNotJumpImmediatelyEither() {
        ArrayNavWorld world = NavFollowerFixtures.parkourTwo();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.PARKOUR);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        assertFalse(walker.step().jump());
        assertTrue(walker.step().jump());
    }

    @Test
    void parkourAlwaysSprintsEvenWhenOrdinarySprintIsDisabled() {
        ArrayNavWorld world = NavFollowerFixtures.parkourOne();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 2, 1, 0, NavFollowerFixtures.PARKOUR);
        NavFollowerSettings settings = NavFollowerSettings.defaults()
                .withSprintEnabled(false);
        NavPathFollower follower = new NavPathFollower(path, settings);
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        boolean sawJump = false;
        for (int i = 0; i < 4; i++) {
            NavInput input = walker.step();
            assertTrue(input.sprint(),
                    "parkour needs sprint independently of sprintEnabled");
            sawJump |= input.jump();
        }
        assertTrue(sawJump);
    }

    @Test
    void parkourJumpBudgetUsesTheSharedBudget() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 0, NavMove.PARKOUR_1, 5.0));
        NavFollowerSettings settings = NavFollowerSettings.defaults()
                .withJumpBudget(1);
        NavPathFollower follower = new NavPathFollower(path, settings);
        FakeNavPlayer player = new FakeNavPlayer(0.9, 1.0, 0.5);
        assertTrue(follower.tick(player).jump());
        player.onGround(true);
        for (int i = 0; i < 5; i++) {
            follower.tick(player);
        }
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_JUMP_BUDGET, follower.replanReason());
    }

    @Test
    void parkourDirectionPointsAtTheLanding() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(0, 1, 2, NavMove.PARKOUR_1, 5.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(new FakeNavPlayer(0.5, 1.0, 0.9));
        assertTrue(input.dz() > 0.99);
        assertEquals(0.0, input.dx());
        assertTrue(input.sprint());
    }
}
