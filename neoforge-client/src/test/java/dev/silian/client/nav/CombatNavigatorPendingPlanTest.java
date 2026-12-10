package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * M3c async retarget continuity: a null answer that merely submitted a plan
 * must not clear an active follower, and the next periodic retarget must
 * consume the ready route. An initial plan without a follower still falls back
 * as {@code no_path}.
 */
final class CombatNavigatorPendingPlanTest {

    @Test
    void pendingRetargetKeepsTheActiveRouteAndItsInput() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        AStarCombatPlanner delegate = new AStarCombatPlanner();
        AtomicInteger calls = new AtomicInteger();
        CombatNavPlanner planner = new CombatNavPlanner() {
            @Override
            public NavPath plan(
                    NavWorld world,
                    int sx,
                    int sy,
                    int sz,
                    CombatNavTarget target,
                    CombatNavMode mode,
                    CombatNavSettings settings) {
                return calls.incrementAndGet() == 1
                        ? delegate.plan(world, sx, sy, sz, target, mode, settings)
                        : null;
            }

            @Override
            public boolean pendingPlan() {
                return calls.get() >= 2;
            }
        };
        CombatNavSettings settings = CombatNavSettings.defaults()
                .toBuilder()
                .retargetTicks(1)
                .build();
        CombatNavigator navigator = new CombatNavigator(planner, settings);

        NavInput first = navigator.tick(player, world, target, CombatNavMode.CHASE);
        assertTrue(first.moving());
        assertTrue(navigator.hasPath());

        NavInput second = navigator.tick(player, world, target, CombatNavMode.CHASE);
        assertTrue(second.moving(), "the old follower must keep producing input");
        assertTrue(navigator.hasPath(), "the active route must be retained");
        assertFalse(navigator.needsPlan());
        assertEquals(CombatNavigator.REASON_PLAN_PENDING, navigator.reason());
        assertEquals(2, calls.get());

        NavInput third = navigator.tick(player, world, target, CombatNavMode.CHASE);
        assertTrue(third.moving());
        assertTrue(navigator.hasPath());
        assertEquals(CombatNavigator.REASON_PLAN_PENDING, navigator.reason());
        assertEquals(3, calls.get(), "the one-tick retarget must retry the planner");
    }

    @Test
    void initialPendingPlanWithoutAFollowerStillFallsBackToNoPath() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        AtomicInteger calls = new AtomicInteger();
        CombatNavPlanner planner = new CombatNavPlanner() {
            @Override
            public NavPath plan(
                    NavWorld world,
                    int sx,
                    int sy,
                    int sz,
                    CombatNavTarget target,
                    CombatNavMode mode,
                    CombatNavSettings settings) {
                calls.incrementAndGet();
                return null;
            }

            @Override
            public boolean pendingPlan() {
                return true;
            }
        };
        CombatNavigator navigator = new CombatNavigator(
                planner,
                CombatNavSettings.defaults().toBuilder().planRetryCooldownTicks(0).build());

        NavInput input = navigator.tick(player, world, target, CombatNavMode.CHASE);

        assertFalse(input.moving());
        assertFalse(navigator.hasPath());
        assertTrue(navigator.needsPlan());
        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());
        assertEquals(1, calls.get());
    }
}
