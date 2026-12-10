package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** M5 L2 navigator plumbing for secondary threats and local fallback. */
final class CombatNavigatorTerrainTest {

    @Test
    void threatsReachThePlannerAndTheLegacyOverloadPassesNone() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        RecordingCombatPlanner planner = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());
        List<CombatNavThreat> threats = List.of(
                new CombatNavThreat(5.5, 1.0, 0.5, 2.0, "minecraft:zombie"));

        NavInput input = navigator.tick(
                player, world, target, CombatNavMode.CHASE, threats);

        assertTrue(input.moving());
        assertNotNull(planner.lastCall());
        assertEquals(threats, planner.lastCall().threats());

        RecordingCombatPlanner legacy = new RecordingCombatPlanner(new AStarCombatPlanner());
        CombatNavigator legacyNavigator =
                new CombatNavigator(legacy, CombatNavSettings.defaults());
        legacyNavigator.tick(player, world, target, CombatNavMode.CHASE);
        assertEquals(List.of(), legacy.lastCall().threats(),
                "the four-argument overload keeps the pre-M5 empty threat list");
    }

    @Test
    void noSafeTerrainReturnsNoMovementAndKeepsThePlanPending() {
        ArrayNavWorld world = AStarCombatPlannerTerrainTest.deepWaterOnlyWorld();
        FakeNavPlayer player = new FakeNavPlayer(0.5, 0.0, 0.5).inWater(true);
        CombatNavTarget target = new CombatNavTarget(0.5, 0.0, 4.5, 20.0, true);
        CombatNavigator navigator = new CombatNavigator(
                new AStarCombatPlanner(),
                CombatNavSettings.defaults().withAllowWater(true));

        NavInput input = navigator.tick(
                player, world, target, CombatNavMode.RETREAT, List.of());

        assertEquals(NavInput.NONE, input);
        assertFalse(navigator.hasPath());
        assertTrue(navigator.needsPlan());
        assertEquals(CombatNavigator.REASON_NO_PATH, navigator.reason());
        assertTrue(navigator.retryCooldownTicks() > 0,
                "the ordinary no-path retry cooldown still applies");
    }

    @Test
    void holdWithThreatsNeverPlans() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        FakeNavPlayer player = CombatNavTestSupport.playerAtCell(0, 0);
        CombatNavTarget target = CombatNavTestSupport.target(2.0, 0.5);
        RecordingCombatPlanner planner = RecordingCombatPlanner.fixed(
                CombatNavTestSupport.stepPath(0, 1, 0, NavMove.WALK));
        CombatNavigator navigator =
                new CombatNavigator(planner, CombatNavSettings.defaults());

        NavInput input = navigator.tick(
                player,
                world,
                target,
                CombatNavMode.HOLD,
                List.of(new CombatNavThreat(2.0, 1.0, 0.5, 3.0, "minecraft:zombie")));

        assertEquals(NavInput.NONE, input);
        assertEquals(CombatNavigator.REASON_HOLD, navigator.reason());
        assertEquals(0, planner.planCount());
    }
}
