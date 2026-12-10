package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CombatNavigatorModeTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void holdReturnsNoneAndNeverPlans() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(4.5, 0.5), CombatNavMode.HOLD);

        assertEquals(NavInput.NONE, input);
        assertEquals(0, planner.planCount());
        assertEquals(CombatNavigator.REASON_HOLD, navigator.reason());
        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertEquals(CombatNavMode.HOLD, navigator.mode());
    }

    @Test
    void holdKeepsAnActiveRouteDormantForChaseReuse() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        CombatNavigator navigator = new CombatNavigator(
                new AStarCombatPlanner(), CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.CHASE);
        assertTrue(navigator.hasPath());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.HOLD);

        assertEquals(NavInput.NONE, input);
        assertTrue(navigator.hasPath(),
                "HOLD must keep the route dormant so CHASE can reuse it");
        assertEquals(CombatNavigator.REASON_HOLD, navigator.reason());

        NavInput resumed = navigator.tick(player, world, target, CombatNavMode.CHASE);
        assertNotNull(resumed, "CHASE after HOLD must resume the dormant route");
        assertTrue(navigator.hasPath());
    }

    @Test
    void kiteWalkerMaintainsTheStandoffDistance() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(3.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        CombatNavTestSupport.TickRun run = CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.KITE, 300);

        assertTrue(run.finalDistance() >= CombatNavSettings.RECOMMENDED_KITE_MIN_RANGE - 1.0,
                "kite must leave the too-close range: " + run.finalDistance());
        assertTrue(run.finalDistance() <= CombatNavSettings.RECOMMENDED_KITE_MAX_RANGE + EPSILON,
                "kite must stay inside the recommended band: " + run.finalDistance());
        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertEquals(CombatNavigator.REASON_ARRIVED, navigator.reason());
    }

    @Test
    void kiteStaysPutWhenAlreadyAtTheStandoff() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(10.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.KITE);

        assertEquals(NavInput.NONE, input);
        assertEquals(1, planner.planCount());
        assertEquals(CombatNavigator.REASON_ARRIVED, navigator.reason());
        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertEquals(1, planner.lastResult().size());
        assertEquals(10.0, CombatNavTestSupport.horizontalDistance(player, target), EPSILON);
    }

    @Test
    void kiteClosesInWhenThePlayerIsBeyondTheStandoff() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(15.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        CombatNavigator navigator = new CombatNavigator(
                new AStarCombatPlanner(), CombatNavSettings.defaults());

        CombatNavTestSupport.TickRun run = CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.KITE, 300);

        assertTrue(run.finalDistance() < 15.5, "kite must close the excess distance");
        assertTrue(run.finalDistance() >= CombatNavSettings.RECOMMENDED_KITE_MIN_RANGE - 1.0);
        assertTrue(run.finalDistance() <= CombatNavSettings.RECOMMENDED_KITE_MAX_RANGE + EPSILON);
    }

    @Test
    void kiteArrivalIsLatchedUntilTheTargetMoves() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(10.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.KITE);
        NavInput again = navigator.tick(player, world, target, CombatNavMode.KITE);

        assertEquals(NavInput.NONE, again);
        assertEquals(1, planner.planCount(), "stationary arrival must not replan");
        assertEquals(CombatNavigator.REASON_ARRIVED, navigator.reason());
    }

    @Test
    void kiteResumesPlanningWhenTheTargetMovesFarEnough() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(10.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.KITE);
        CombatNavTarget moved = CombatNavTestSupport.target(4.0, 0.5);
        NavInput input = navigator.tick(player, world, moved, CombatNavMode.KITE);

        assertTrue(input.moving());
        assertEquals(2, planner.planCount());
        assertTrue(navigator.hasPath());
    }

    @Test
    void frequentKiteRetargetingDoesNotCreepAway() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(3.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults().withRetargetTicks(1);
        CombatNavigator navigator = new CombatNavigator(new AStarCombatPlanner(), settings);

        CombatNavTestSupport.TickRun run = CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.KITE, 400);

        assertTrue(run.finalDistance() >= CombatNavSettings.RECOMMENDED_KITE_MIN_RANGE - 1.0);
        assertTrue(run.finalDistance() <= CombatNavSettings.RECOMMENDED_KITE_MAX_RANGE + EPSILON,
                "retargeting must not push the player past the standoff band");
    }

    @Test
    void kiteBlockedAwayDirectionFindsAVisibleSideGoal() {
        // The wall sits on the target-away bearing. The old planner only tried
        // the first two ring choices and reported no_path even though visible,
        // reachable cells exist at +/-90 degrees. The C3 LOS filter removes
        // the walled-away candidates before the bounded search budget is spent,
        // so KITE must now find one of the visible side goals instead of
        // standing still.
        ArrayNavWorld world = walledWorld(16, 6);
        FakeNavPlayer player = CombatNavTestSupport.player(3.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.KITE);

        assertTrue(input.moving(), "a visible side standoff must be used: " + input);
        assertTrue(navigator.hasPath());
        assertNotNull(planner.lastResult());
        NavPathNode end = planner.lastResult().end();
        assertTrue(end.x() < 6, "the route must stay on the player's side: " + end);
        assertTrue(CombatTerrain.hasLineOfSight(
                        world, end.x(), end.y(), end.z(), target),
                "the KITE goal must see the target: " + end);
    }

    @Test
    void retreatWalkerMovesAwayFromTheTarget() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(2.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        CombatNavTestSupport.TickRun run = CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.RETREAT, 300);

        assertTrue(run.finalDistance() >= 7.0 - EPSILON,
                "retreat must reach the tolerated minimum: " + run.finalDistance());
        assertTrue(run.finalDistance() <= 10.0,
                "retreat must not overshoot the configured distance");
        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertEquals(CombatNavigator.REASON_RETREAT_SATISFIED, navigator.reason());
    }

    @Test
    void retreatDoesNotMoveTowardATargetThatIsAlreadyFarEnough() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(12.4, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.RETREAT);

        assertEquals(NavInput.NONE, input);
        assertEquals(0, planner.planCount(),
                "retreat must not plan a cell-centre route back toward the target");
        assertEquals(11.9, CombatNavTestSupport.horizontalDistance(player, target), 1.0e-9);
        assertEquals(CombatNavigator.REASON_RETREAT_SATISFIED, navigator.reason());
        assertFalse(navigator.hasPath());
    }

    @Test
    void kiteArrivalLatchBreaksWhenThePlayerIsKnockedAway() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(10.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.KITE);
        assertFalse(navigator.hasPath());
        assertEquals(1, planner.planCount());

        player.position(5.5, CombatNavTestSupport.FOOT_Y, 0.5);
        NavInput input = navigator.tick(player, world, target, CombatNavMode.KITE);

        assertTrue(input.moving());
        assertTrue(navigator.hasPath());
        assertEquals(2, planner.planCount());
    }

    @Test
    void retreatResumesWhenThePlayerMovesBackInsideTheMinimum() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(12.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput satisfied = navigator.tick(player, world, target, CombatNavMode.RETREAT);

        assertEquals(NavInput.NONE, satisfied);
        assertEquals(0, planner.planCount());
        assertEquals(CombatNavigator.REASON_RETREAT_SATISFIED, navigator.reason());

        player.position(2.5, CombatNavTestSupport.FOOT_Y, 0.5);
        NavInput resumed = navigator.tick(player, world, target, CombatNavMode.RETREAT);

        assertTrue(resumed.moving());
        assertEquals(1, planner.planCount());
        assertTrue(navigator.hasPath());
    }

    @Test
    void retreatArrivalLatchBreaksWhenThePlayerIsKnockedTowardTheTarget() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(12.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(
                (w, sx, sy, sz, t, mode, settings) ->
                        CombatNavTestSupport.oneNodePath(sx, sy, sz));
        CombatNavigator navigator = new CombatNavigator(
                planner,
                CombatNavSettings.defaults().withRetreatDistance(20.0));

        navigator.tick(player, world, target, CombatNavMode.RETREAT);
        assertFalse(navigator.hasPath());
        assertEquals(1, planner.planCount());

        player.position(2.5, CombatNavTestSupport.FOOT_Y, 0.5);
        NavInput input = navigator.tick(player, world, target, CombatNavMode.RETREAT);

        assertEquals(NavInput.NONE, input);
        assertEquals(2, planner.planCount(), "knockback must break the retreat latch");
        assertEquals(CombatNavigator.REASON_ARRIVED, navigator.reason());
    }

    @Test
    void frequentRetreatRetargetingDoesNotExtendTheGoalForever() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(2.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults().withRetargetTicks(1);
        CombatNavigator navigator = new CombatNavigator(new AStarCombatPlanner(), settings);

        CombatNavTestSupport.TickRun run = CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.RETREAT, 400);

        assertTrue(run.finalDistance() >= 7.0 - EPSILON,
                "periodic retreat too short: " + run.finalDistance());
        assertTrue(run.finalDistance() <= 10.0,
                "periodic retreat must stop near the retreat distance: " + run.finalDistance());
    }

    @Test
    void retreatBlockedByAWallReturnsNoneAndNeedsPlan() {
        ArrayNavWorld world = walledWorld(16, 6);
        FakeNavPlayer player = CombatNavTestSupport.player(3.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.RETREAT);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());
        assertTrue(navigator.needsPlan());
    }

    @Test
    void targetDeathCancelsAKiteRoute() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(3.5, 0.5);
        CombatNavigator navigator = new CombatNavigator(
                new AStarCombatPlanner(), CombatNavSettings.defaults());

        navigator.tick(player, world, CombatNavTestSupport.target(0.5, 0.5),
                CombatNavMode.KITE);
        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(0.5, 0.5, false),
                CombatNavMode.KITE);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_TARGET_DEAD, navigator.reason());
        assertFalse(navigator.hasPath());
    }

    @Test
    void modeChangeFromKiteToRetreatReplans() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(3.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(3, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.KITE);
        navigator.tick(player, world, target, CombatNavMode.RETREAT);

        assertEquals(2, planner.planCount());
        assertEquals(CombatNavMode.RETREAT, planner.lastCall().mode());
        assertEquals(CombatNavMode.RETREAT, navigator.mode());
    }

    @Test
    void cancelDuringKiteClearsTheRouteAndTheNextTickIsANewIntent() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(3.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.KITE);
        int plans = planner.planCount();
        assertTrue(navigator.hasPath());

        navigator.cancel();

        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertEquals(CombatNavigator.REASON_CANCELLED, navigator.reason());

        NavInput resumed = navigator.tick(player, world, target, CombatNavMode.KITE);
        assertTrue(resumed.moving());
        assertEquals(plans + 1, planner.planCount());
        assertTrue(navigator.hasPath());
    }

    @Test
    void modeBeforeTheFirstTickIsNull() {
        CombatNavigator navigator = new CombatNavigator(
                new AStarCombatPlanner(), CombatNavSettings.defaults());

        assertNull(navigator.mode());
        assertEquals(CombatNavigator.REASON_IDLE, navigator.reason());
        assertTrue(navigator.needsPlan());
        assertFalse(navigator.hasPath());
    }

    private static ArrayNavWorld walledWorld(int radius, int wallX) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-radius, 0, -radius, radius, 0, radius, NavBlockKind.SOLID);
        builder.fill(-radius, 1, -radius, radius, 4, radius, NavBlockKind.PASSABLE);
        builder.fill(wallX, 1, -radius, wallX, 3, radius, NavBlockKind.SOLID);
        return builder.build();
    }
}
