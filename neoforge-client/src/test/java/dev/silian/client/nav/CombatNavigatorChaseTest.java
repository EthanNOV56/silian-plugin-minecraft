package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CombatNavigatorChaseTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void firstChaseTickPlansAndReturnsMovement() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        assertNull(navigator.mode());
        assertTrue(navigator.needsPlan());
        assertFalse(navigator.hasPath());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertTrue(input.moving());
        assertFalse(input.stop());
        assertTrue(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertFalse(navigator.pending());
        assertEquals(0, navigator.retryCooldownTicks());
        assertEquals(CombatNavMode.CHASE, navigator.mode());
        assertEquals(CombatNavigator.REASON_CHASE, navigator.reason());
        assertEquals(1, planner.planCount());
        RecordingCombatPlanner.Call call = planner.lastCall();
        assertEquals(0, call.sx());
        assertEquals(1, call.sy());
        assertEquals(0, call.sz());
        assertEquals(target, call.target());
        assertEquals(CombatNavMode.CHASE, call.mode());
    }

    @Test
    void chaseWalkerReachesTheHoldBand() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        CombatNavTestSupport.TickRun run = CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.CHASE, 200);

        assertTrue(run.ticks() > 1);
        assertTrue(run.finalDistance() <= CombatNavSettings.DEFAULT_HOLD_RANGE + EPSILON,
                "chase must stop inside the hold band: " + run.finalDistance());
        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertTrue(navigator.reason().equals(CombatNavigator.REASON_HOLD)
                        || navigator.reason().equals(CombatNavigator.REASON_IN_REACH),
                "unexpected terminal reason: " + navigator.reason());
    }

    @Test
    void arrivedChaseDoesNotReplanOnTheNextTick() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.CHASE, 200);
        int plans = planner.planCount();

        NavInput again = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertFalse(again.moving());
        assertEquals(plans, planner.planCount(), "arrived chase must not plan again");
    }

    @Test
    void chaseStopsInsideTheTighterChaseRangeWithoutPlanning() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(2.0, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertEquals(0, planner.planCount());
        assertEquals(CombatNavigator.REASON_IN_REACH, navigator.reason());
        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
    }

    @Test
    void chaseStopsBetweenChaseAndHoldRangeWithoutPlanning() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(3.2, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertEquals(0, planner.planCount());
        assertEquals(CombatNavigator.REASON_HOLD, navigator.reason());
    }

    @Test
    void targetMoveBeyondThresholdForcesANewPlan() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, CombatNavTestSupport.target(8.5, 0.5),
                CombatNavMode.CHASE);
        assertEquals(1, planner.planCount());

        CombatNavTarget moved = CombatNavTestSupport.target(10.5, 0.5);
        navigator.tick(player, world, moved, CombatNavMode.CHASE);

        assertEquals(2, planner.planCount());
        assertEquals(moved, planner.lastCall().target());
        assertTrue(navigator.hasPath());
    }

    @Test
    void targetMoveWithinThresholdKeepsTheCurrentRoute() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, CombatNavTestSupport.target(8.5, 0.5),
                CombatNavMode.CHASE);
        navigator.tick(player, world, CombatNavTestSupport.target(9.4, 0.5),
                CombatNavMode.CHASE);

        assertEquals(1, planner.planCount());
    }

    @Test
    void zeroTargetMoveThresholdReplansOnAnyMovement() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavSettings settings =
                CombatNavSettings.defaults().withTargetMoveThreshold(0.0);
        CombatNavigator navigator = new CombatNavigator(planner, settings);

        navigator.tick(player, world, CombatNavTestSupport.target(8.5, 0.5),
                CombatNavMode.CHASE);
        navigator.tick(player, world, CombatNavTestSupport.target(8.6, 0.5),
                CombatNavMode.CHASE);

        assertEquals(2, planner.planCount());
    }

    @Test
    void retargetTicksForcesPeriodicReplanning() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        for (int tick = 0; tick < 5; tick++) {
            navigator.tick(player, world, target, CombatNavMode.CHASE);
        }

        assertEquals(2, planner.planCount(),
                "default retargetTicks=4 should replan once across five ticks");
    }

    @Test
    void modeChangeForcesANewPlan() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.CHASE);
        navigator.tick(player, world, target, CombatNavMode.KITE);

        assertEquals(2, planner.planCount());
        assertEquals(CombatNavMode.KITE, planner.lastCall().mode());
        assertEquals(CombatNavMode.KITE, navigator.mode());
    }

    @Test
    void plannerFailureExposesNeedsPlanAndRetriesOnTheNextTick() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner()
                .thenNull()
                .fallback(CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator = new CombatNavigator(
                planner,
                CombatNavSettings.defaults().withPlanRetryCooldownTicks(0));

        NavInput failed = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, failed);
        assertTrue(navigator.needsPlan());
        assertFalse(navigator.hasPath());
        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());

        NavInput retried = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertTrue(retried.moving());
        assertFalse(navigator.needsPlan());
        assertTrue(navigator.hasPath());
        assertEquals(2, planner.planCount());
    }

    @Test
    void plannerExceptionFallsBackWithoutEscapingTheTick() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner()
                .thenThrow(new IllegalStateException("boom"))
                .fallback(CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator = new CombatNavigator(
                planner,
                CombatNavSettings.defaults().withPlanRetryCooldownTicks(0));

        NavInput failed = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, failed);
        assertEquals(CombatNavigator.REASON_PLAN_FAILED, navigator.reason());
        assertTrue(navigator.needsPlan());

        assertTrue(navigator.tick(player, world, target, CombatNavMode.CHASE).moving());
        assertEquals(2, planner.planCount());
    }

    @Test
    void emptyPlannerPathIsTreatedAsNoPath() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        RecordingCombatPlanner planner = new RecordingCombatPlanner()
                .thenEmpty()
                .fallback(CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, CombatNavTestSupport.target(8.5, 0.5),
                CombatNavMode.CHASE);

        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());
        assertTrue(navigator.needsPlan());
    }

    @Test
    void unusableSingleNodePathBecomesAPlanFailure() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        NavPath bad = NavPath.of(new NavPathNode(0, 1, 0, NavMove.WALK, 1.0));
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(bad);
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(8.5, 0.5), CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_PLAN_FAILED, navigator.reason());
        assertTrue(navigator.needsPlan());
    }

    @Test
    void targetDeathCancelsAnActiveRoute() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.CHASE);
        assertTrue(navigator.hasPath());

        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(8.5, 0.5, false),
                CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertFalse(navigator.pending());
        assertEquals(0, navigator.retryCooldownTicks());
        assertEquals(CombatNavigator.REASON_TARGET_DEAD, navigator.reason());
        assertEquals(1, planner.planCount());
    }

    @Test
    void deadPlayerReturnsStopWithoutPlanning() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0).dead(true);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(8.5, 0.5), CombatNavMode.CHASE);

        assertEquals(NavInput.STOP, input);
        assertEquals(CombatNavigator.REASON_PLAYER_DEAD, navigator.reason());
        assertEquals(0, planner.planCount());
    }

    @Test
    void openScreenReturnsStopWithoutPlanning() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0).screenOpen(true);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(8.5, 0.5), CombatNavMode.CHASE);

        assertEquals(NavInput.STOP, input);
        assertEquals(CombatNavigator.REASON_SCREEN_OPEN, navigator.reason());
        assertEquals(0, planner.planCount());
    }

    @Test
    void nonFinitePlayerCoordinatesReturnNoneWithoutPlanning() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0)
                .position(Double.NaN, CombatNavTestSupport.FOOT_Y, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(8.5, 0.5), CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_INVALID_PLAYER, navigator.reason());
        assertEquals(0, planner.planCount());
    }

    @Test
    void unloadedStartReturnsNoPathAndStaysInNeedsPlan() {
        ArrayNavWorld world = NavTestSupport.withUnloaded(
                CombatNavTestSupport.flat(8), 0, 1, 0);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(4.5, 0.5), CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());
        assertTrue(navigator.needsPlan());
        assertFalse(navigator.hasPath());
    }

    @Test
    void chaseDetoursAroundAWall() {
        ArrayNavWorld world = wallWithGapWorld();
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        CombatNavTestSupport.TickRun run = CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.CHASE, 300);

        assertTrue(run.finalDistance() <= CombatNavSettings.DEFAULT_HOLD_RANGE + EPSILON);
        assertFalse(planner.results().isEmpty());
        boolean detoured = false;
        for (NavPath path : planner.results()) {
            for (NavPathNode node : path.nodes()) {
                if (Math.abs(node.z()) >= 3) {
                    detoured = true;
                    break;
                }
            }
            if (detoured) {
                break;
            }
        }
        assertTrue(detoured, "route must leave the straight line to clear the wall");
    }

    @Test
    void plannerFailureUsesRetryCooldownAndExposesPendingState() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner();
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput failed = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, failed);
        assertEquals(1, planner.planCount());
        assertTrue(navigator.pending());
        assertTrue(navigator.needsPlan());
        assertEquals(CombatNavSettings.DEFAULT_PLAN_RETRY_COOLDOWN_TICKS,
                navigator.retryCooldownTicks());

        for (int tick = 0; tick < 10; tick++) {
            assertEquals(NavInput.NONE,
                    navigator.tick(player, world, target, CombatNavMode.CHASE));
        }

        assertEquals(1, planner.planCount(), "backoff must suppress per-tick A*");
        assertTrue(navigator.pending());
        assertEquals(0, navigator.retryCooldownTicks());

        assertEquals(NavInput.NONE,
                navigator.tick(player, world, target, CombatNavMode.CHASE));
        assertEquals(2, planner.planCount(), "the cooldown must retry exactly once");
        assertEquals(CombatNavSettings.DEFAULT_PLAN_RETRY_COOLDOWN_TICKS,
                navigator.retryCooldownTicks());
    }

    @Test
    void targetMovementDuringRetryCooldownRetriesImmediately() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        RecordingCombatPlanner planner = new RecordingCombatPlanner();
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, CombatNavTestSupport.target(8.5, 0.5),
                CombatNavMode.CHASE);
        assertEquals(1, planner.planCount());
        assertTrue(navigator.retryCooldownTicks() > 0);

        navigator.tick(player, world, CombatNavTestSupport.target(11.5, 0.5),
                CombatNavMode.CHASE);

        assertEquals(2, planner.planCount());
        assertEquals(CombatNavSettings.DEFAULT_PLAN_RETRY_COOLDOWN_TICKS,
                navigator.retryCooldownTicks());
    }

    @Test
    void unreachableTargetIsNotPlannedEveryTick() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(100.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        for (int tick = 0; tick < 12; tick++) {
            assertEquals(NavInput.NONE,
                    navigator.tick(player, world, target, CombatNavMode.CHASE));
        }

        assertEquals(2, planner.planCount(),
                "one initial attempt plus one cooldown retry across twelve ticks");
        assertTrue(navigator.pending());
        assertEquals(CombatNavSettings.DEFAULT_PLAN_RETRY_COOLDOWN_TICKS,
                navigator.retryCooldownTicks());
    }

    @Test
    void outOfRangeTargetReturnsNoPathWithoutThrowing() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = new CombatNavTarget(
                40_000_000.5, 3000.0, 0.5, 20.0, true);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());
        assertTrue(navigator.pending());
        assertEquals(1, planner.planCount());
    }

    @Test
    void movingTargetReplansTheRouteDirection() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, CombatNavTestSupport.target(8.5, 0.5),
                CombatNavMode.CHASE);
        assertEquals(1, planner.planCount());
        assertTrue(Math.abs(planner.lastResult().end().z()) <= 1);

        navigator.tick(player, world, CombatNavTestSupport.target(8.5, 8.5),
                CombatNavMode.CHASE);

        assertEquals(2, planner.planCount());
        assertEquals(8.5, planner.lastCall().target().z(), 1.0e-9);
        assertTrue(planner.lastResult().end().z() > 1,
                "the replanned route must follow the moved target in Z");
    }

    @Test
    void nullArgumentsAreRejected() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(4.5, 0.5);
        CombatNavigator navigator = new CombatNavigator(
                new AStarCombatPlanner(), CombatNavSettings.defaults());

        assertThrows(NullPointerException.class,
                () -> navigator.tick(null, world, target, CombatNavMode.CHASE));
        assertThrows(NullPointerException.class,
                () -> navigator.tick(player, null, target, CombatNavMode.CHASE));
        assertThrows(NullPointerException.class,
                () -> navigator.tick(player, world, null, CombatNavMode.CHASE));
        assertThrows(NullPointerException.class,
                () -> navigator.tick(player, world, target, null));
    }

    @Test
    void constructorRejectsNulls() {
        assertThrows(NullPointerException.class,
                () -> new CombatNavigator(null, CombatNavSettings.defaults()));
        assertThrows(NullPointerException.class,
                () -> new CombatNavigator(new AStarCombatPlanner(), null));
    }

    private static ArrayNavWorld wallWithGapWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-16, 0, -16, 16, 0, 16, NavBlockKind.SOLID);
        builder.fill(-16, 1, -16, 16, 4, 16, NavBlockKind.PASSABLE);
        builder.fill(4, 1, -2, 4, 2, 2, NavBlockKind.SOLID);
        return builder.build();
    }
}
