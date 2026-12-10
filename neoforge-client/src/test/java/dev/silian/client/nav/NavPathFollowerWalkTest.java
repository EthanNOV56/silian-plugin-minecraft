package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** WALK/SPRINT direction, normalization, node progression, and arrival. */
class NavPathFollowerWalkTest {

    @Test
    void generatedFlatPathContainsOnlyWalkEdges() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        assertEquals(6, path.size());
        for (NavMove move : NavFollowerFixtures.moves(path)) {
            assertEquals(NavMove.WALK, move);
        }
    }

    @Test
    void flatWalkSimulationReachesTheGoalAndStops() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);

        walker.step(200);

        assertTrue(follower.arrived());
        assertEquals(path.size(), follower.nodeIndex());
        assertEquals(0, follower.remainingNodes());
        assertEquals(5.5, player.x, 0.65);
        assertEquals(1.0, player.y, 1.0e-9);
        assertTrue(walker.lastInput().stop());
        assertFalse(follower.needsReplan());
        assertFalse(follower.cancelled());
    }

    @Test
    void flatWalkNeverJumpsOrSprints() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 4, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        walker.step(100);

        for (NavInput input : walker.inputs()) {
            assertFalse(input.jump(), "WALK must not jump");
            assertFalse(input.sprint(), "WALK must not sprint");
        }
        assertTrue(follower.arrived());
    }

    @Test
    void firstWalkInputPointsAtTheNextWaypointWithUnitLength() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(
                new FakeNavPlayer(0.0, 1.0, 0.5));
        assertEquals(1.0, input.dx(), 1.0e-9);
        assertEquals(0.0, input.dz(), 1.0e-9);
        assertEquals(1.0, Math.hypot(input.dx(), input.dz()), 1.0e-9);
        assertFalse(input.stop());
    }

    @Test
    void diagonalDirectionIsNormalized() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 2, NavMove.WALK, 4.633));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(new FakeNavPlayer(0.5, 1.0, 0.5));
        assertEquals(Math.sqrt(0.5), input.dx(), 1.0e-9);
        assertEquals(Math.sqrt(0.5), input.dz(), 1.0e-9);
        assertEquals(1.0, Math.hypot(input.dx(), input.dz()), 1.0e-9);
    }

    @Test
    void zeroDirectionIsReturnedWhenOnlyVerticalDistanceRemains() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 3, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(new FakeNavPlayer(1.5, 1.0, 0.5));
        assertEquals(0.0, input.dx());
        assertEquals(0.0, input.dz());
        assertFalse(input.stop());
        assertFalse(follower.arrived());
    }

    @Test
    void nodeIndexAdvancesMonotonicallyDuringTheWalk() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        int previous = follower.nodeIndex();
        int advances = 0;
        for (int i = 0; i < 100 && !follower.arrived(); i++) {
            walker.step();
            int now = follower.nodeIndex();
            assertTrue(now >= previous, "node index must not go backwards");
            if (now > previous) {
                advances++;
            }
            previous = now;
        }
        assertTrue(advances > 0);
        assertTrue(follower.arrived());
    }

    @Test
    void remainingNodesDecreasesAsWaypointsAreConsumed() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        int initial = follower.remainingNodes();
        assertEquals(path.size() - 1, initial);
        walker.step(10);
        assertTrue(follower.remainingNodes() < initial);
        walker.step(200);
        assertEquals(0, follower.remainingNodes());
    }

    @Test
    void sprintMoveAsksForSprintOnAStraightGeneratedPath() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 10, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 7, 1, 0, NavFollowerFixtures.SPRINT);
        assertTrue(NavFollowerFixtures.moves(path).stream()
                .allMatch(move -> move == NavMove.SPRINT));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        NavInput first = walker.step();
        assertTrue(first.sprint());
        assertFalse(first.jump());
        walker.step(200);
        assertTrue(follower.arrived());
    }

    @Test
    void sprintIsSuppressedWhenTheSettingIsDisabled() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 10, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 7, 1, 0, NavFollowerFixtures.SPRINT);
        NavFollowerSettings settings = NavFollowerSettings.defaults()
                .withSprintEnabled(false);
        NavPathFollower follower = new NavPathFollower(path, settings);
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        for (int i = 0; i < 20; i++) {
            walker.step();
            assertFalse(walker.lastInput().sprint());
        }
        walker.step(300);
        assertTrue(follower.arrived());
    }

    @Test
    void sprintingSnapshotDoesNotChangeWalkIntent() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(3, 1, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5).sprinting(true);
        NavInput input = follower.tick(player);
        assertFalse(input.sprint());
        assertFalse(input.jump());
    }

    @Test
    void walkFromACornerIsStillNormalizedAndActive() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-2, 8, -2, 2);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 4, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(new FakeNavPlayer(0.0, 1.0, 0.0));
        assertFalse(input.stop());
        assertEquals(1.0, Math.hypot(input.dx(), input.dz()), 1.0e-9);
        assertFalse(follower.needsReplan());
    }

    @Test
    void finalToleranceAcceptsWithinAQuarterBlock() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(3, 1, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        assertTrue(follower.tick(new FakeNavPlayer(3.3, 1.0, 0.5)).stop());
        assertTrue(follower.arrived());
    }

    @Test
    void outsideFinalToleranceContinuesWalking() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(3, 1, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(new FakeNavPlayer(2.8, 1.0, 0.5));
        assertFalse(input.stop());
        assertTrue(input.dx() > 0.99);
        assertFalse(follower.arrived());
    }

    @Test
    void walkerArrivesWithinFinalToleranceAroundTheCellCenter() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 3, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        walker.step(100);
        assertTrue(follower.arrived());
        assertTrue(Math.abs(player.x - 3.5)
                <= NavFollowerSettings.DEFAULT_FINAL_TOLERANCE + 1.0e-9);
    }

    @Test
    void walkDoesNotReportStuckWhileItKeepsMoving() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withStuckTicks(5));
        NavFollowerWalker walker = new NavFollowerWalker(
                world, follower, FakeNavPlayer.atNode(path.start()));
        walker.step(30);
        assertFalse(follower.needsReplan());
        assertTrue(follower.arrived());
    }

    @Test
    void oneWideLCorridorRoundsTheCornerWithoutCuttingTheSolidCorner() {
        ArrayNavWorld world = NavFollowerFixtures.lCorridor();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 1, 1, NavFollowerFixtures.WALK);
        assertEquals(List.of(NavMove.WALK, NavMove.WALK),
                NavFollowerFixtures.moves(path));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavFollowerWalker walker = new NavFollowerWalker(world, follower, player);
        int firstTarget = follower.nodeIndex();
        walker.step();
        assertEquals(firstTarget, follower.nodeIndex(),
                "the first tick must not consume the adjacent waypoint");
        boolean advanced = false;
        for (int i = 0; i < 200 && !follower.arrived(); i++) {
            walker.step();
            if (!advanced && follower.nodeIndex() > firstTarget) {
                advanced = true;
                assertTrue(player.x > 1.2,
                        "turned before reaching the corridor corner at x=" + player.x);
            }
            assertFalse(walker.overlapsSolid(),
                    "body clipped a solid cell at " + player.x + "," + player.z);
        }
        assertTrue(advanced, "the L-corner waypoint was never consumed");
        assertTrue(follower.arrived(), "L corridor did not arrive");
        assertFalse(follower.needsReplan());
        assertEquals(0, walker.blockedHorizontalSteps(),
                "the 0.6-wide body hit a wall while rounding the corner");
        assertTrue(Math.hypot(player.x - 1.5, player.z - 1.5)
                <= NavFollowerSettings.DEFAULT_FINAL_TOLERANCE + 1.0e-9);
    }

    @Test
    void directionIgnoresThePathStartOnceTheSecondNodeIsTheTarget() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        NavInput input = follower.tick(player);
        assertTrue(input.dx() > 0.0);
        assertEquals(0.0, input.dz());
    }
}
