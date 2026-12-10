package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** M5 L2 local terrain facts and secondary-threat geometry. */
final class CombatTerrainTest {

    private final CombatNavSettings waterSettings =
            CombatNavSettings.defaults().withAllowWater(true);

    @Test
    void flatOpenCellIsNotAChokeOrDeadEnd() {
        ArrayNavWorld world = CombatNavTestSupport.flat(12);
        CombatTerrain terrain = terrain(world, CombatNavSettings.defaults());

        CombatTerrain.CellFacts facts = terrain.facts(0, 1, 0);

        assertTrue(facts.standable());
        assertFalse(facts.deadEnd());
        assertFalse(facts.choke());
        assertFalse(facts.cliff());
        assertFalse(facts.hazard());
        assertEquals(4, facts.degree());
    }

    @Test
    void oneWideCorridorCellIsAChokeButNotADeadEnd() {
        ArrayNavWorld world = corridorWorld(false);
        CombatTerrain terrain = terrain(world, CombatNavSettings.defaults());

        CombatTerrain.CellFacts facts = terrain.facts(0, 1, -3);

        assertTrue(facts.standable());
        assertTrue(facts.choke(), "a 1-wide through passage is a choke");
        assertFalse(facts.deadEnd(), "a corridor with continuation has an exit");
    }

    @Test
    void culDeSacTipIsADeadEnd() {
        ArrayNavWorld world = corridorWorld(true);
        CombatTerrain terrain = terrain(world, CombatNavSettings.defaults());

        CombatTerrain.CellFacts facts = terrain.facts(0, 1, -6);

        assertTrue(facts.standable());
        assertTrue(facts.deadEnd(), "one exit and a closed tip is a dead end");
        assertFalse(facts.choke());
    }

    @Test
    void shallowAndDeepWaterCellsAreDistinct() {
        ArrayNavWorld world = waterWorld();
        CombatTerrain terrain = terrain(world, waterSettings);

        CombatTerrain.CellFacts shallow = terrain.facts(0, 0, 0);
        CombatTerrain.CellFacts deep = terrain.facts(0, 0, -6);
        CombatTerrain.CellFacts shore = terrain.facts(3, 0, -3);

        assertTrue(shallow.water());
        assertFalse(shallow.deepWater(), "solid support below means shallow water");
        assertTrue(deep.water());
        assertTrue(deep.deepWater(), "water below the feet means deep water");
        assertTrue(shore.dryStandable());
        assertTrue(shore.shore(), "dry land beside water is a shore");
    }

    @Test
    void lavaAndDangerAreHazardFacts() {
        NavWorldBuilder builder = flatBuilder(8);
        builder.set(2, 1, 0, NavBlockKind.LAVA);
        ArrayNavWorld world = builder.build();
        CombatTerrain terrain = terrain(world, CombatNavSettings.defaults());

        assertTrue(terrain.facts(2, 1, 0).hazard());
        assertTrue(terrain.facts(1, 1, 0).hazard(), "adjacent lava is a hazard too");
        assertFalse(terrain.facts(1, 1, 0).standable());
    }

    @Test
    void cliffEdgeAndCliffBaseAreDetected() {
        NavWorldBuilder builder = flatBuilder(8);
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        ArrayNavWorld edgeWorld = builder.build();
        CombatTerrain edgeTerrain = terrain(edgeWorld, CombatNavSettings.defaults());
        assertTrue(edgeTerrain.facts(1, 1, 0).cliff(),
                "a cell beside a drop beyond maxFall is a cliff edge");

        NavWorldBuilder walled = flatBuilder(8);
        walled.fill(2, 2, 0, 2, 4, 0, NavBlockKind.SOLID);
        ArrayNavWorld baseWorld = walled.build();
        CombatTerrain baseTerrain = terrain(baseWorld, CombatNavSettings.defaults());
        assertTrue(baseTerrain.facts(1, 1, 0).cliff(),
                "the base of a three-block wall is treated as a cliff face");
    }

    @Test
    void threatBodyAndAttackEnvelopeAreSeparate() {
        CombatNavThreat threat = new CombatNavThreat(2.5, 1.0, 0.5, 3.0, "minecraft:zombie");

        assertTrue(threat.bodyBlocks(2, 1, 0), "same cell as the body blocks the route");
        assertTrue(threat.covers(4, 1, 0), "4.5-2.5 = 2.0 is inside a 3-block envelope");
        assertFalse(threat.covers(6, 1, 0), "4.0 horizontal distance is outside");
        assertFalse(threat.bodyBlocks(6, 1, 0));
    }

    @Test
    void bodyRasterisationMatchesTheMineflayerBoundingBoxRule() {
        CombatNavThreat centred =
                new CombatNavThreat(2.5, 1.0, 0.5, 3.0, 0.6, 1.8, "minecraft:zombie");
        assertTrue(centred.bodyBlocks(2, 1, 0));
        assertFalse(centred.bodyBlocks(1, 1, 0));
        assertTrue(centred.bodyBlocks(2, 2, 0), "1.8-block body spans foot + head cells");
        assertFalse(centred.bodyBlocks(2, 3, 0));

        CombatNavThreat straddling =
                new CombatNavThreat(2.0, 1.0, 0.5, 3.0, 0.6, 1.8, "minecraft:zombie");
        assertTrue(straddling.bodyBlocks(1, 1, 0), "AABB straddling x=2 covers cell 1");
        assertTrue(straddling.bodyBlocks(2, 1, 0));
    }

    @Test
    void bodyRiskUsesThePortedEntityCost() {
        assertEquals(100, CombatNavThreat.ENTITY_BODY_COST);
        List<CombatNavThreat> bodyOnly = List.of(
                new CombatNavThreat(1.5, 1.0, 0.5, 3.0, "minecraft:zombie"));
        NavPath bodyPath = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0));
        List<CombatNavThreat> envelopeOnly = List.of(
                new CombatNavThreat(3.5, 1.0, 0.5, 3.0, "minecraft:zombie"));
        NavPath envelopePath = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0));

        assertEquals(CombatNavThreat.ENTITY_BODY_COST,
                CombatTerrain.pathRisk(bodyPath, bodyOnly));
        assertEquals(1, CombatTerrain.pathRisk(envelopePath, envelopeOnly));
    }

    @Test
    void pathRiskWeightsBodyBlocksAboveEnvelopeCells() {
        List<CombatNavThreat> threats = List.of(
                new CombatNavThreat(1.5, 1.0, 0.5, 3.0, "minecraft:zombie"));
        NavPath bodyPath = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0));
        NavPath envelopePath = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(3, 1, 0, NavMove.WALK, 1.0));

        assertTrue(CombatTerrain.pathRisk(bodyPath, threats)
                > CombatTerrain.pathRisk(envelopePath, threats));
        assertEquals(1, CombatTerrain.bodyBlockedNodes(bodyPath, threats));
        assertEquals(0, CombatTerrain.bodyBlockedNodes(envelopePath, threats));
    }

    @Test
    void swimmerGoalPenaltyPrefersDryShoreOverDeepWater() {
        CombatTerrain terrain = terrain(waterWorld(), waterSettings);
        CombatTerrain.CellFacts shore = terrain.facts(3, 0, -3);
        CombatTerrain.CellFacts shallow = terrain.facts(0, 0, 0);
        CombatTerrain.CellFacts deep = terrain.facts(0, 0, -6);

        assertTrue(terrain.goalPenalty(shore, true)
                < terrain.goalPenalty(shallow, true));
        assertTrue(terrain.goalPenalty(shallow, true)
                < terrain.goalPenalty(deep, true));
        assertFalse(CombatTerrain.acceptableStandoffGoal(deep));
        assertTrue(CombatTerrain.acceptableStandoffGoal(shore));
    }

    @Test
    void threatValidationRejectsBadRadiiAndBlankTypes() {
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavThreat(0.0, 0.0, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavThreat(0.0, 0.0, 0.0, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavThreat(0.0, 0.0, 0.0, 3.0, 0.0, 1.8));
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavThreat(0.0, 0.0, 0.0, 3.0, 0.6, Double.NaN));
        assertNull(new CombatNavThreat(0.0, 1.0, 0.0, 3.0, "  ").type());
    }

    private static CombatTerrain terrain(ArrayNavWorld world, CombatNavSettings settings) {
        return new CombatTerrain(world, settings.toNavSettings());
    }

    private static NavWorldBuilder flatBuilder(int radius) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-radius, 0, -radius, radius, 0, radius, NavBlockKind.SOLID);
        builder.fill(-radius, 1, -radius, radius, 4, radius, NavBlockKind.PASSABLE);
        return builder;
    }

    static ArrayNavWorld corridorWorld(boolean closedEnd) {
        NavWorldBuilder builder = flatBuilder(12);
        builder.fill(-1, 1, -7, -1, 3, -1, NavBlockKind.SOLID);
        builder.fill(1, 1, -7, 1, 3, -1, NavBlockKind.SOLID);
        if (closedEnd) {
            builder.fill(-1, 1, -7, 1, 3, -7, NavBlockKind.SOLID);
        }
        return builder.build();
    }

    /**
     * Shallow surface water around the player, deep water to the south, dry land
     * to the east and north. The ground below deep water is water, so the south
     * retreat ring is a true deep-water hazard.
     */
    static ArrayNavWorld waterWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-12, -2, -12, 12, -2, 12, NavBlockKind.SOLID);
        builder.fill(-12, -1, -12, 12, -1, 12, NavBlockKind.SOLID);
        builder.fill(-12, 0, -12, 12, 4, 12, NavBlockKind.PASSABLE);
        builder.fill(-8, 0, -8, 2, 0, 2, NavBlockKind.WATER);
        builder.fill(-8, -1, -8, 2, -1, -3, NavBlockKind.WATER);
        return builder.build();
    }
}
