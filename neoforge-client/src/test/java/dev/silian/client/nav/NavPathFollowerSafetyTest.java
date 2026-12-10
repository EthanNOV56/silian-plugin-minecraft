package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Stuck/off-path reports and their terminal, report-only semantics. */
class NavPathFollowerSafetyTest {

    @Test
    void stationaryPlayerReportsStuckAfterFortyStationarySamples() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.0, 1.0, 0.0);
        for (int tick = 1; tick <= 40; tick++) {
            follower.tick(player);
            assertFalse(follower.needsReplan(), "reported before tick " + tick);
        }
        NavInput fortyFirst = follower.tick(player);
        assertTrue(fortyFirst.stop());
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_STUCK, follower.replanReason());
    }

    @Test
    void customStuckThresholdIsHonoured() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withStuckTicks(3));
        FakeNavPlayer player = new FakeNavPlayer(0.0, 1.0, 0.0);
        follower.tick(player);
        follower.tick(player);
        follower.tick(player);
        assertFalse(follower.needsReplan());
        follower.tick(player);
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_STUCK, follower.replanReason());
    }

    @Test
    void stuckThresholdOneDoesNotReportOnTheFirstSample() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withStuckTicks(1));
        FakeNavPlayer player = new FakeNavPlayer(0.0, 1.0, 0.0);
        follower.tick(player);
        assertFalse(follower.needsReplan(), "first tick only sets the baseline");
        follower.tick(player);
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_STUCK, follower.replanReason());
    }

    @Test
    void smallMovementResetsTheStationaryCounter() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withStuckTicks(4));
        FakeNavPlayer player = new FakeNavPlayer(0.0, 1.0, 0.0);
        follower.tick(player);
        follower.tick(player);
        follower.tick(player);
        player.x += 0.1;
        follower.tick(player);
        assertFalse(follower.needsReplan(), "movement must reset the counter");
        follower.tick(player);
        follower.tick(player);
        follower.tick(player);
        follower.tick(player);
        assertTrue(follower.needsReplan());
    }

    @Test
    void aPushResetsTheStationaryCounter() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withStuckTicks(10));
        FakeNavPlayer player = new FakeNavPlayer(0.0, 1.0, 0.0);
        for (int i = 0; i < 20; i++) {
            follower.tick(player);
        }
        assertTrue(follower.needsReplan());

        NavPathFollower pushedFollower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withStuckTicks(10));
        FakeNavPlayer pushed = new FakeNavPlayer(0.0, 1.0, 0.0);
        for (int i = 0; i < 8; i++) {
            pushedFollower.tick(pushed);
        }
        assertFalse(pushedFollower.needsReplan());
        pushed.z += 0.5;
        for (int i = 0; i < 8; i++) {
            pushedFollower.tick(pushed);
        }
        assertFalse(pushedFollower.needsReplan(), "push must reset the counter");
    }

    @Test
    void jumpResetsTheStationaryCounter() {
        ArrayNavWorld world = NavFollowerFixtures.stepUp();
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 1, 2, 0, NavFollowerFixtures.WALK);
        NavFollowerSettings settings = NavFollowerSettings.defaults()
                .withStuckTicks(40)
                .withJumpCooldownTicks(1000);
        NavPathFollower follower = new NavPathFollower(path, settings);
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        assertTrue(follower.tick(player).jump());
        for (int tick = 2; tick <= 40; tick++) {
            follower.tick(player);
        }
        assertFalse(follower.needsReplan(),
                "the jump must have reset the 40-tick stationary window");
        follower.tick(player);
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_STUCK, follower.replanReason());
    }

    @Test
    void aReportedStuckFollowerKeepsReturningStop() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults().withStuckTicks(2));
        FakeNavPlayer player = new FakeNavPlayer(0.0, 1.0, 0.0);
        follower.tick(player);
        follower.tick(player);
        follower.tick(player);
        assertTrue(follower.needsReplan());
        int index = follower.nodeIndex();
        assertEquals(NavInput.STOP, follower.tick(player));
        assertEquals(NavPathFollower.REASON_STUCK, follower.replanReason());
        assertEquals(index, follower.nodeIndex());
    }

    @Test
    void offPathReportsWhenBeyondTheConfiguredDistance() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-4, 16, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(8.0, 1.0, 0.5);
        NavInput input = follower.tick(player);
        assertTrue(input.stop());
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_OFF_PATH, follower.replanReason());
        assertFalse(follower.arrived());
    }

    @Test
    void exactOffPathDistanceDoesNotReport() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0),
                new NavPathNode(5, 1, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        // Current target is node 1, centre (1.5, 0.5).
        FakeNavPlayer player = new FakeNavPlayer(7.5, 1.0, 0.5);
        follower.tick(player);
        assertFalse(follower.needsReplan(), "exactly 6.0 is still on-path");
    }

    @Test
    void verticalSeparationAloneDoesNotCountAsOffPath() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-1, 8, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(1.5, 100.0, 0.5);
        follower.tick(player);
        assertFalse(follower.needsReplan());
        assertFalse(follower.arrived());
    }

    @Test
    void currentTargetNotTheFinalNodeDrivesTheOffPathCheck() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0),
                new NavPathNode(10, 1, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer nearFinal = new FakeNavPlayer(10.5, 1.0, 0.5);
        follower.tick(nearFinal);
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_OFF_PATH, follower.replanReason());
    }

    @Test
    void offPathReportIsTerminal() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-4, 16, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(8.0, 1.0, 0.5);
        follower.tick(player);
        assertTrue(follower.needsReplan());
        NavInput later = follower.tick(player);
        assertTrue(later.stop());
        assertEquals(NavPathFollower.REASON_OFF_PATH, follower.replanReason());
    }

    @Test
    void playerInLavaDoesNotGetASwimJump() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(0, 2, 0, NavMove.SWIM_UP, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5)
                .inWater(true)
                .inLava(true);
        assertFalse(follower.tick(player).jump());
    }

    @Test
    void deadPlayerOverridesANeededOffPathReport() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0),
                new NavPathNode(5, 1, 0, NavMove.WALK, 1.0));
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(20.0, 1.0, 0.5).dead(true);
        NavInput input = follower.tick(player);
        assertTrue(input.stop());
        assertTrue(follower.cancelled());
        assertFalse(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_CANCELLED, follower.replanReason());
    }

    @Test
    void cancelClearsAPendingReplanAndKeepsTerminalStatesExclusive() {
        ArrayNavWorld world = NavFollowerFixtures.flat(-4, 16, -1, 1);
        NavPath path = NavFollowerFixtures.find(
                world, 0, 1, 0, 5, 1, 0, NavFollowerFixtures.WALK);
        NavPathFollower follower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(8.0, 1.0, 0.5);
        follower.tick(player);
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_OFF_PATH, follower.replanReason());

        follower.cancel();
        assertTrue(follower.cancelled());
        assertFalse(follower.needsReplan());
        assertFalse(follower.arrived());
        assertEquals(NavPathFollower.REASON_CANCELLED, follower.replanReason());
        assertTrue(follower.tick(player).stop());
    }

    @Test
    void emptyPathDoesNotAccumulateStuck() {
        NavPathFollower follower = new NavPathFollower(
                NavPath.empty(), NavFollowerSettings.defaults().withStuckTicks(1));
        FakeNavPlayer player = new FakeNavPlayer(0.0, 1.0, 0.0);
        for (int i = 0; i < 5; i++) {
            assertTrue(follower.tick(player).stop());
        }
        assertTrue(follower.arrived());
        assertFalse(follower.needsReplan());
    }
}
