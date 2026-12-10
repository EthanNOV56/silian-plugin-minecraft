package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** State-machine and tolerance behaviour at the follower API boundary. */
class NavPathFollowerApiTest {

    @Test
    void emptyPathIsAlreadyArrivedAndEveryTickStops() {
        NavPathFollower follower = new NavPathFollower(
                NavPath.empty(), NavFollowerSettings.defaults());
        assertTrue(follower.arrived());
        assertFalse(follower.cancelled());
        assertFalse(follower.needsReplan());
        assertNull(follower.replanReason());
        assertEquals(0, follower.nodeIndex());
        assertEquals(0, follower.remainingNodes());

        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertSame(NavInput.STOP, follower.tick(player));
        assertSame(NavInput.STOP, follower.tick(player));
        assertTrue(follower.arrived());
    }

    @Test
    void singleNodePathWithAMoveIsRejected() {
        NavPathNode jump = new NavPathNode(1, 2, 0, NavMove.JUMP_UP, 1.0);
        assertThrows(IllegalArgumentException.class,
                () -> new NavPathFollower(
                        NavPath.of(jump), NavFollowerSettings.defaults()));
        NavPathNode parkour = new NavPathNode(2, 1, 0, NavMove.PARKOUR_1, 5.0);
        assertThrows(IllegalArgumentException.class,
                () -> new NavPathFollower(
                        NavPath.of(parkour), NavFollowerSettings.defaults()));
    }

    @Test
    void multiNodePathStartsAtTheSecondWaypoint() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 6, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        assertEquals(1, follower.nodeIndex());
        assertEquals(path.size() - 1, follower.remainingNodes());
        assertFalse(follower.arrived());
    }

    @Test
    void singleNodePathArrivesOnTheFirstGroundedTick() {
        NavPathNode only = new NavPathNode(2, 1, 1, null, 0.0);
        NavPathFollower follower = new NavPathFollower(
                NavPath.of(only), NavFollowerSettings.defaults());
        assertEquals(0, follower.nodeIndex());
        assertEquals(1, follower.remainingNodes());

        FakeNavPlayer player = FakeNavPlayer.atNode(only);
        NavInput input = follower.tick(player);
        assertTrue(input.stop());
        assertTrue(follower.arrived());
        assertEquals(1, follower.nodeIndex());
        assertEquals(0, follower.remainingNodes());
        assertNull(follower.replanReason());
    }

    @Test
    void singleNodePathMovesWhenOutsideFinalTolerance() {
        NavPathNode only = new NavPathNode(2, 1, 1, null, 0.0);
        NavPathFollower follower = new NavPathFollower(
                NavPath.of(only), NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 1.5);
        NavInput input = follower.tick(player);
        assertFalse(input.stop());
        assertTrue(input.dx() > 0.99);
        assertEquals(0.0, input.dz(), 1.0e-9);
        assertFalse(follower.arrived());
    }

    @Test
    void finalWaypointUsesFinalTolerance() {
        NavPath path = twoNodePath(new NavPathNode(1, 1, 0, NavMove.WALK, 1.0));
        FakeNavPlayer inside = new FakeNavPlayer(1.3, 1.0, 0.5);
        NavPathFollower arrived = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        assertTrue(arrived.tick(inside).stop());
        assertTrue(arrived.arrived());

        FakeNavPlayer outside = new FakeNavPlayer(1.15, 1.0, 0.5);
        NavPathFollower waiting = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = waiting.tick(outside);
        assertFalse(input.stop());
        assertFalse(waiting.arrived());
        assertTrue(input.dx() > 0.99);
    }

    @Test
    void intermediateWaypointUsesWaypointTolerance() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0),
                new NavPathNode(5, 1, 0, NavMove.WALK, 1.0),
                new NavPathNode(8, 1, 0, NavMove.WALK, 1.0));
        FakeNavPlayer player = new FakeNavPlayer(1.3, 1.0, 0.5);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(player);
        assertEquals(2, follower.nodeIndex());
        assertFalse(follower.arrived());
        assertTrue(input.dx() > 0.99, "new target is farther along +X");
    }

    @Test
    void verticalToleranceControlsReachButNotReport() {
        NavPath path = twoNodePath(new NavPathNode(1, 3, 0, NavMove.WALK, 1.0));
        FakeNavPlayer high = new FakeNavPlayer(1.5, 1.0, 0.5);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(high);
        assertFalse(input.stop());
        assertEquals(0.0, input.dx(), 1.0e-9);
        assertEquals(0.0, input.dz(), 1.0e-9);
        assertFalse(follower.needsReplan());
        assertFalse(follower.arrived());
    }

    @Test
    void finalArrivalWaitsForGround() {
        NavPath path = twoNodePath(new NavPathNode(1, 1, 0, NavMove.WALK, 1.0));
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.2, 0.5).onGround(false);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput waiting = follower.tick(player);
        assertTrue(waiting.stop());
        assertFalse(follower.arrived());
        assertEquals(1, follower.nodeIndex());

        player.onGround(true);
        player.y = 1.0;
        assertSame(NavInput.STOP, follower.tick(player));
        assertTrue(follower.arrived());
        assertEquals(path.size(), follower.nodeIndex());
    }

    @Test
    void finalArrivalAcceptsWaterInsteadOfGround() {
        NavPath path = twoNodePath(new NavPathNode(1, 0, 0, NavMove.SWIM, 1.0));
        FakeNavPlayer player = new FakeNavPlayer(1.5, 0.0, 0.5)
                .inWater(true)
                .onGround(false);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        assertTrue(follower.tick(player).stop());
        assertTrue(follower.arrived());
    }

    @Test
    void deadPlayerIsCancelledAndStops() {
        NavPath path = shortPath();
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5).dead(true);
        NavInput input = follower.tick(player);
        assertTrue(input.stop());
        assertTrue(follower.cancelled());
        assertFalse(follower.arrived());
        assertFalse(follower.needsReplan());
        assertEquals("cancelled", follower.replanReason());
    }

    @Test
    void openScreenIsCancelledAndStops() {
        NavPathFollower follower = new NavPathFollower(
                shortPath(), NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5).screenOpen(true);
        assertTrue(follower.tick(player).stop());
        assertTrue(follower.cancelled());
        assertEquals(NavPathFollower.REASON_CANCELLED, follower.replanReason());
    }

    @Test
    void deadPlayerDoesNotBecomeArrivedEvenOnTheGoalCell() {
        NavPath path = twoNodePath(new NavPathNode(1, 1, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.0, 0.5).dead(true);
        follower.tick(player);
        assertTrue(follower.cancelled());
        assertFalse(follower.arrived());
    }

    @Test
    void explicitCancelIsTerminal() {
        NavPathFollower follower = new NavPathFollower(
                shortPath(), NavFollowerSettings.defaults());
        follower.cancel();
        assertTrue(follower.cancelled());
        assertEquals("cancelled", follower.replanReason());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertTrue(follower.tick(player).stop());
        assertFalse(follower.arrived());
    }

    @Test
    void cancelAfterArrivalIsANoOp() {
        NavPathNode only = new NavPathNode(0, 1, 0, null, 0.0);
        NavPathFollower follower = new NavPathFollower(
                NavPath.of(only), NavFollowerSettings.defaults());
        follower.tick(FakeNavPlayer.atNode(only));
        assertTrue(follower.arrived());
        follower.cancel();
        assertTrue(follower.arrived());
        assertFalse(follower.cancelled());
        assertNull(follower.replanReason());
    }

    @Test
    void arrivedIsStickyEvenIfThePlayerMovesAway() {
        NavPathNode only = new NavPathNode(0, 1, 0, null, 0.0);
        NavPathFollower follower = new NavPathFollower(
                NavPath.of(only), NavFollowerSettings.defaults());
        follower.tick(FakeNavPlayer.atNode(only));
        assertTrue(follower.arrived());
        FakeNavPlayer moved = new FakeNavPlayer(100.0, 1.0, 100.0);
        assertTrue(follower.tick(moved).stop());
        assertTrue(follower.arrived());
    }

    @Test
    void terminalTicksDoNotAccumulateStuckOrReports() {
        NavPathFollower follower = new NavPathFollower(
                shortPath(), NavFollowerSettings.defaults().withStuckTicks(2));
        follower.cancel();
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        follower.tick(player);
        follower.tick(player);
        follower.tick(player);
        assertTrue(follower.cancelled());
        assertFalse(follower.needsReplan());
        assertEquals("cancelled", follower.replanReason());
    }

    @Test
    void constructorRejectsNullPathAndSettings() {
        assertThrows(NullPointerException.class,
                () -> new NavPathFollower(null, NavFollowerSettings.defaults()));
        assertThrows(NullPointerException.class,
                () -> new NavPathFollower(NavPath.empty(), null));
    }

    @Test
    void tickRejectsNullPlayer() {
        NavPathFollower follower = new NavPathFollower(
                shortPath(), NavFollowerSettings.defaults());
        assertThrows(NullPointerException.class, () -> follower.tick(null));
    }

    @Test
    void pathAndSettingsAccessorsExposeTheSameImmutableObjects() {
        NavPath path = shortPath();
        NavFollowerSettings settings = NavFollowerSettings.defaults();
        NavPathFollower follower = new NavPathFollower(path, settings);
        assertSame(path, follower.path());
        assertSame(settings, follower.settings());
    }

    @Test
    void remainingNodesCountsTheCurrentTargetThroughTheEnd() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0),
                new NavPathNode(2, 1, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        assertEquals(1, follower.nodeIndex());
        assertEquals(2, follower.remainingNodes());
    }

    @Test
    void spliceAcceptsAContinuationFromAheadAndKeepsTheTargetIndex() {
        NavPath base = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 4.633),
                new NavPathNode(2, 1, 0, NavMove.WALK, 4.633));
        NavPathFollower follower = new NavPathFollower(
                base, NavFollowerSettings.defaults());
        NavPath next = NavPath.of(
                new NavPathNode(2, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 1, NavMove.WALK, 4.633));
        assertTrue(follower.trySplice(next));
        assertEquals(1, follower.nodeIndex());
        assertEquals(4, follower.path().size());
        assertEquals(1, follower.path().end().z());
        assertFalse(follower.trySplice(NavPath.of(
                new NavPathNode(9, 1, 9, null, 0.0))),
                "an off-route continuation is refused");
    }

    @Test
    void ticksRemainingSumsTheRemainingEdgeCosts() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 4.633),
                new NavPathNode(2, 1, 0, NavMove.SPRINT, 3.564));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        assertEquals(4.633 + 3.564, follower.ticksRemainingInSegment(), 1.0e-9);
        assertNull(follower.guard());
        assertTrue(NavPathGuard.PLANNING_TICK_LOOKAHEAD > 0);
    }

    private static NavPath shortPath() {
        return NavFollowerFixtures.find(
                NavFollowerFixtures.flat(-1, 4, -1, 1),
                0, 1, 0, 3, 1, 0, NavFollowerFixtures.WALK);
    }

    private static NavPath twoNodePath(NavPathNode finalNode) {
        return NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                finalNode);
    }
}
