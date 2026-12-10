package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CombatNavigatorFollowerTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void plannerReceivesTheFlooredStartCellAndSettings() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0)
                .position(-2.3, 1.9, 4.7);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults();
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(-3, 1, 4, NavMove.WALK));
        CombatNavigator navigator = new CombatNavigator(planner, settings);

        navigator.tick(player, world, target, CombatNavMode.CHASE);

        RecordingCombatPlanner.Call call = planner.lastCall();
        assertNotNull(call);
        assertEquals(-3, call.sx());
        assertEquals(1, call.sy());
        assertEquals(4, call.sz());
        assertEquals(CombatNavMode.CHASE, call.mode());
        assertSame(settings, call.settings());
    }

    @Test
    void followerStuckReportExposesNeedsPlanAndStop() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults()
                .withRetargetTicks(1000)
                .withFollowerSettings(NavFollowerSettings.defaults().withStuckTicks(1));
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator = new CombatNavigator(planner, settings);

        assertTrue(navigator.tick(player, world, target, CombatNavMode.CHASE).moving());
        NavInput reported = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.STOP, reported);
        assertTrue(navigator.needsPlan());
        assertEquals(NavPathFollower.REASON_STUCK, navigator.reason());
        assertFalse(navigator.hasPath());
    }

    @Test
    void nextTickAfterAStuckReportPlansAgain() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults()
                .withRetargetTicks(1000)
                .withFollowerSettings(NavFollowerSettings.defaults().withStuckTicks(1));
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator = new CombatNavigator(planner, settings);

        navigator.tick(player, world, target, CombatNavMode.CHASE);
        navigator.tick(player, world, target, CombatNavMode.CHASE);
        assertEquals(1, planner.planCount());
        assertTrue(navigator.needsPlan());

        NavInput replanned = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertTrue(replanned.moving());
        assertEquals(2, planner.planCount());
        assertFalse(navigator.needsPlan());
        assertTrue(navigator.hasPath());
    }

    @Test
    void followerOffPathReportExposesNeedsPlan() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        NavPath farPath = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(10, 1, 0, NavMove.WALK, 1.0));
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(farPath);
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults());

        NavInput reported = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.STOP, reported);
        assertTrue(navigator.needsPlan());
        assertEquals(NavPathFollower.REASON_OFF_PATH, navigator.reason());
        assertEquals(1, planner.planCount());
    }

    @Test
    void followerJumpBudgetReportExposesNeedsPlan() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        NavPath jumpPath = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 2, 0, NavMove.JUMP_UP, 1.0));
        NavFollowerSettings followerSettings = NavFollowerSettings.defaults()
                .withJumpBudget(0)
                .withJumpCooldownTicks(0);
        CombatNavSettings settings =
                CombatNavSettings.defaults().withFollowerSettings(followerSettings);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(jumpPath);
        CombatNavigator navigator = new CombatNavigator(planner, settings);

        NavInput reported = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.STOP, reported);
        assertTrue(navigator.needsPlan());
        assertEquals(NavPathFollower.REASON_JUMP_BUDGET, navigator.reason());
    }

    @Test
    void arrivalClearsTheRouteAndNeedsPlanStaysFalse() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(10.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.oneNodePath(10, 1, 0));
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.KITE);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_ARRIVED, navigator.reason());
        assertFalse(navigator.hasPath());
        assertFalse(navigator.needsPlan());
        assertEquals(1, planner.planCount());
    }

    @Test
    void arrivalLatchResumesWhenTheTargetMoves() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(10.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.oneNodePath(10, 1, 0));
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.KITE);
        NavInput input = navigator.tick(
                player, world, CombatNavTestSupport.target(4.0, 0.5), CombatNavMode.KITE);

        assertEquals(NavInput.NONE, input);
        assertEquals(2, planner.planCount());
        assertFalse(navigator.hasPath());
    }

    @Test
    void arrivalLatchResumesOnAModeChange() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.player(5.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.oneNodePath(5, 1, 0));
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults());

        navigator.tick(player, world, target, CombatNavMode.KITE);
        navigator.tick(player, world, target, CombatNavMode.RETREAT);

        assertEquals(2, planner.planCount());
        assertEquals(CombatNavMode.RETREAT, planner.lastCall().mode());
        assertEquals(CombatNavMode.RETREAT, navigator.mode());
    }

    @Test
    void waterBlocksChaseWhenSwimmingIsDisabled() {
        ArrayNavWorld world = waterWorld(NavBlockKind.WATER);
        FakeNavPlayer player = CombatNavTestSupport.player(0.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());
        assertTrue(navigator.needsPlan());
        assertFalse(navigator.hasPath());
    }

    @Test
    void waterIsCrossedWhenSwimmingIsEnabled() {
        ArrayNavWorld world = waterWorld(NavBlockKind.WATER);
        FakeNavPlayer player = CombatNavTestSupport.player(0.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults().withAllowWater(true));

        CombatNavTestSupport.TickRun run = CombatNavTestSupport.runUntilIdle(
                navigator, player, world, target, CombatNavMode.CHASE, 300);

        assertTrue(run.finalDistance() <= CombatNavSettings.DEFAULT_HOLD_RANGE + EPSILON);
        boolean swam = false;
        for (NavPath path : planner.results()) {
            for (NavPathNode node : path.nodes()) {
                if (node.move() == NavMove.SWIM
                        || node.move() == NavMove.SWIM_UP
                        || node.move() == NavMove.SWIM_DOWN) {
                    swam = true;
                    break;
                }
            }
            if (swam) {
                break;
            }
        }
        assertTrue(swam, "route must use a swimming edge");
    }

    @Test
    void lavaIsNeverCrossedEvenWithSwimmingEnabled() {
        ArrayNavWorld world = waterWorld(NavBlockKind.LAVA);
        FakeNavPlayer player = CombatNavTestSupport.player(0.5, 0.5);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults().withAllowWater(true));

        NavInput input = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());
    }

    @Test
    void chaseArrivalLatchReplansWhenTheHoldBandWasNotReached() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.oneNodePath(0, 1, 0));
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults());

        NavInput arrival = navigator.tick(player, world, target, CombatNavMode.CHASE);
        assertEquals(NavInput.NONE, arrival);
        assertEquals(1, planner.planCount());

        NavInput retried = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertEquals(NavInput.NONE, retried);
        assertEquals(2, planner.planCount(),
                "a CHASE arrival outside the hold band must not latch forever");
    }

    @Test
    void chaseStallCapStopsRepeatedOneNodePlansOutsideTheHoldBand() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(3.5, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.oneNodePath(0, 1, 0));
        CombatNavigator navigator = new CombatNavigator(
                planner, CombatNavSettings.defaults());

        assertEquals(NavInput.NONE,
                navigator.tick(player, world, target, CombatNavMode.CHASE));
        assertEquals(NavInput.NONE,
                navigator.tick(player, world, target, CombatNavMode.CHASE));
        assertEquals(2, planner.planCount(), "one tightening attempt is allowed");

        assertEquals(NavInput.NONE,
                navigator.tick(player, world, target, CombatNavMode.CHASE));
        assertEquals(2, planner.planCount(), "the stall cap must stop the A* loop");
        assertEquals(CombatNavigator.REASON_CHASE_STALLED, navigator.reason());
        assertFalse(navigator.pending());

        // A target move beyond the threshold resets the stall cap.
        CombatNavTarget moved = new CombatNavTarget(
                5.5, CombatNavTestSupport.FOOT_Y, 0.5, 20.0, true);
        navigator.tick(player, world, moved, CombatNavMode.CHASE);
        assertEquals(3, planner.planCount());
    }

    @Test
    void fallBudgetControlsWhetherTheLowerRouteExists() {
        ArrayNavWorld world = dropWorld();
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = new CombatNavTarget(6.5, -1.0, 0.5, 20.0, true);

        CombatNavigator limited = new CombatNavigator(
                new AStarCombatPlanner(),
                CombatNavSettings.defaults().withMaxFallBlocks(1));
        NavInput blocked = limited.tick(player, world, target, CombatNavMode.CHASE);
        assertEquals(NavInput.NONE, blocked);
        assertEquals(CombatNavigator.REASON_NO_PATH, limited.reason());

        CombatNavigator allowed = new CombatNavigator(
                new AStarCombatPlanner(),
                CombatNavSettings.defaults().withMaxFallBlocks(2));
        NavInput moving = allowed.tick(player, world, target, CombatNavMode.CHASE);
        assertTrue(moving.moving());
        assertTrue(allowed.hasPath());
    }

    private static ArrayNavWorld waterWorld(NavBlockKind fillKind) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-16, 0, -16, 16, 0, 16, NavBlockKind.SOLID);
        builder.fill(-16, 1, -16, 16, 4, 16, NavBlockKind.PASSABLE);
        builder.fill(3, 1, -16, 5, 1, 16, fillKind);
        return builder.build();
    }

    private static ArrayNavWorld dropWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-8, -2, -8, 8, -2, 8, NavBlockKind.SOLID);
        builder.fill(-8, -1, -8, 8, 4, 8, NavBlockKind.PASSABLE);
        builder.fill(-8, 0, -8, 0, 0, 8, NavBlockKind.SOLID);
        return builder.build();
    }
}
