package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M5 L2 planner semantics: secondary-body avoidance, choke/dead-end goal
 * choice, water-edge retreat, and local fallback.
 */
final class AStarCombatPlannerTerrainTest {

    private final AStarCombatPlanner planner = new AStarCombatPlanner();

    @Test
    void chaseRoutesAroundASecondaryBody() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(10.5, 0.5);
        List<CombatNavThreat> threats = List.of(
                new CombatNavThreat(5.5, 1.0, 0.5, 2.0, "minecraft:zombie"));

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE,
                CombatNavSettings.defaults(), threats);

        assertNotNull(path);
        assertEquals(0, CombatTerrain.bodyBlockedNodes(path, threats),
                "the combat route must not step through the secondary body");
        NavTestSupport.assertLegalPath(
                world,
                CombatNavSettings.defaults().toNavSettings(),
                new NavGoalNear(10, 1, 0, 2),
                path);
    }

    @Test
    void chaseAvoidsASecondaryEnvelopeOnTheApproach() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(10.5, 0.5);
        List<CombatNavThreat> threats = List.of(
                new CombatNavThreat(8.5, 1.0, 0.5, 2.0, "minecraft:zombie"));

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE,
                CombatNavSettings.defaults(), threats);

        assertNotNull(path);
        NavPathNode end = path.end();
        assertEquals(0, CombatTerrain.envelopeCount(
                end.x(), end.y(), end.z(), threats),
                "a safe flank must be preferred over a goal inside the envelope");
    }

    @Test
    void retreatDoesNotDiveIntoADeadEnd() {
        ArrayNavWorld world = CombatTerrainTest.corridorWorld(true);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 4.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.RETREAT,
                CombatNavSettings.defaults(), List.of());

        assertNotNull(path);
        NavPathNode end = path.end();
        CombatTerrain.CellFacts facts = new CombatTerrain(
                world, CombatNavSettings.defaults().toNavSettings())
                .facts(end.x(), end.y(), end.z());
        assertFalse(facts.deadEnd(), "RETREAT must not choose a cul-de-sac tip");
        assertNotEquals(0, end.x(), "the straight-back dead end was rejected");
    }

    @Test
    void kitePrefersAnOpenExitOverADeadEnd() {
        ArrayNavWorld world = CombatTerrainTest.corridorWorld(true);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 4.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.KITE,
                CombatNavSettings.defaults(), List.of());

        assertNotNull(path);
        NavPathNode end = path.end();
        CombatTerrain.CellFacts facts = new CombatTerrain(
                world, CombatNavSettings.defaults().toNavSettings())
                .facts(end.x(), end.y(), end.z());
        assertFalse(facts.deadEnd(), "KITE must keep an exit behind it");
        assertNotEquals(0, end.x(), "the straight-back dead end was rejected");
    }

    @Test
    void retreatSkipsDeepWaterAndUsesTheShoreWhenSwimming() {
        ArrayNavWorld world = CombatTerrainTest.waterWorld();
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 4.5);
        CombatNavSettings settings = CombatNavSettings.defaults().withAllowWater(true);

        NavPath path = planner.plan(
                world, 0, 0, 0, target, CombatNavMode.RETREAT, settings, List.of());

        assertNotNull(path, "a shallow-water player has a reachable shore");
        NavPathNode end = path.end();
        CombatTerrain.CellFacts facts = new CombatTerrain(
                world, settings.toNavSettings()).facts(end.x(), end.y(), end.z());
        assertTrue(facts.dryStandable(),
                "the retreat goal must be dry shore, not deep water: " + end);
        assertFalse(facts.deepWater());
        assertEquals(0, end.y(), "the shore exit keeps the surface level");
    }

    @Test
    void retreatReturnsNullWhenOnlyDeepWaterRemains() {
        ArrayNavWorld world = deepWaterOnlyWorld();
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 4.5);
        CombatNavSettings settings = CombatNavSettings.defaults().withAllowWater(true);

        assertNull(planner.plan(
                        world, 0, 0, 0, target, CombatNavMode.RETREAT, settings, List.of()),
                "there is no safe goal; local movement is the fallback");
    }

    @Test
    void retreatAvoidsLavaAndKeepsADryGoal() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-24, 0, -24, 24, 0, 24, NavBlockKind.SOLID);
        builder.fill(-24, 1, -24, 24, 4, 24, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -7, 1, 3, -5, NavBlockKind.LAVA);
        ArrayNavWorld world = builder.build();
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 4.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.RETREAT,
                CombatNavSettings.defaults(), List.of());

        assertNotNull(path);
        NavPathNode end = path.end();
        CombatTerrain.CellFacts facts = new CombatTerrain(
                world, CombatNavSettings.defaults().toNavSettings())
                .facts(end.x(), end.y(), end.z());
        assertFalse(facts.hazard(), "the retreat goal must not be lava");
    }

    @Test
    void retreatAvoidsTheBaseOfACliffFace() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-24, 0, -24, 24, 0, 24, NavBlockKind.SOLID);
        builder.fill(-24, 1, -24, 24, 4, 24, NavBlockKind.PASSABLE);
        builder.fill(-1, 2, -6, -1, 4, -6, NavBlockKind.SOLID);
        ArrayNavWorld world = builder.build();
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 4.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.RETREAT,
                CombatNavSettings.defaults(), List.of());

        assertNotNull(path);
        NavPathNode end = path.end();
        CombatTerrain.CellFacts facts = new CombatTerrain(
                world, CombatNavSettings.defaults().toNavSettings())
                .facts(end.x(), end.y(), end.z());
        assertFalse(facts.cliff(), "the retreat goal must not sit under the cliff face");
    }

    @Test
    void chaseStillPlansIntoAChokeForMelee() {
        ArrayNavWorld world = CombatTerrainTest.corridorWorld(true);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, -4.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE,
                CombatNavSettings.defaults(), List.of());

        assertNotNull(path, "a melee CHASE may use a 1-wide choke");
        NavTestSupport.assertLegalPath(
                world,
                CombatNavSettings.defaults().toNavSettings(),
                new NavGoalNear(0, 1, -5, 2),
                path);
    }

    @Test
    void holdNeverPlansEvenInsideAChoke() {
        ArrayNavWorld world = CombatTerrainTest.corridorWorld(true);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, -4.5);

        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.HOLD,
                CombatNavSettings.defaults(), List.of()));
    }

    @Test
    void farSecondaryThreatDoesNotChangeTheRoute() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(10.5, 0.5);

        NavPath without = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE,
                CombatNavSettings.defaults(), List.of());
        NavPath withFar = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE,
                CombatNavSettings.defaults(),
                List.of(new CombatNavThreat(0.5, 1.0, 11.5, 3.0, "minecraft:zombie")));

        assertNotNull(without);
        assertNotNull(withFar);
        assertEquals(without.nodes(), withFar.nodes());
    }

    @Test
    void configuredThreatRadiusFiltersOutAThreat() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(10.5, 0.5);
        CombatNavThreat threat =
                new CombatNavThreat(5.5, 1.0, 0.5, 2.0, "minecraft:zombie");

        NavPath withThreat = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE,
                CombatNavSettings.defaults(), List.of(threat));
        NavPath filtered = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE,
                CombatNavSettings.defaults().withSecondaryThreatRadius(4.0),
                List.of(threat));

        assertNotEquals(withThreat.nodes(), filtered.nodes(),
                "the 4-block setting must ignore a threat 5 blocks away");
    }

    @Test
    void waterOffStillRejectsAWaterStart() {
        ArrayNavWorld world = CombatTerrainTest.waterWorld();
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 4.5);

        assertNull(planner.plan(
                world, 0, 0, 0, target, CombatNavMode.RETREAT,
                CombatNavSettings.defaults(), List.of()));
    }

    static ArrayNavWorld deepWaterOnlyWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-12, -2, -12, 12, -2, 12, NavBlockKind.SOLID);
        builder.fill(-12, -1, -12, 12, -1, 12, NavBlockKind.WATER);
        builder.fill(-12, 0, -12, 12, 0, 12, NavBlockKind.WATER);
        builder.fill(-12, 1, -12, 12, 3, 12, NavBlockKind.PASSABLE);
        builder.set(0, -1, 0, NavBlockKind.SOLID);
        return builder.build();
    }
}
