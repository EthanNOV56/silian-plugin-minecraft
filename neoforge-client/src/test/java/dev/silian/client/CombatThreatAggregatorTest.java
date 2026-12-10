package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class CombatThreatAggregatorTest {
    @Test
    void emptyInputProducesNoThreats() {
        assertTrue(CombatThreatAggregator.aggregate(null).isEmpty());
        assertTrue(CombatThreatAggregator.aggregate(List.of()).isEmpty());
    }

    @Test
    void aggregatesOneHighestThreatPerTargetAndSortsByArbiter() {
        List<CombatTarget> targets = List.of(
                CombatFixtures.creeperTarget(1, 3.0, 0.89F, false),
                CombatFixtures.drawingRangedTarget(2, "minecraft:skeleton", 15.0, 14),
                swingingTarget(3, 3.0),
                CombatFixtures.rangedWeaponTarget(4, "minecraft:skeleton", 10.0),
                CombatFixtures.target(5, "minecraft:zombie", 8.0),
                deadDrawingTarget(6));
        List<CombatThreat> threats = CombatThreatAggregator.aggregate(targets);
        assertEquals(
                List.of(
                        CombatThreat.Kind.EXPLOSION,
                        CombatThreat.Kind.MELEE,
                        CombatThreat.Kind.RANGED_DRAW,
                        CombatThreat.Kind.RANGED_WEAPON),
                threats.stream().map(CombatThreat::kind).toList());
        assertEquals(5, threats.get(0).ticksUntilImpact());
        assertTrue(threats.get(0).lethal());
        assertEquals(6, threats.get(2).ticksUntilImpact());
    }

    @Test
    void sameTargetKeepsOnlyItsHighestThreatClass() {
        List<CombatThreat> threats = CombatThreatAggregator.aggregate(List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 15.0, 14)));
        assertEquals(1, threats.size());
        assertEquals(CombatThreat.Kind.RANGED_DRAW, threats.get(0).kind());
    }

    @Test
    void aShortDrawFallsBackToTheHeldWeaponClass() {
        List<CombatThreat> threats = CombatThreatAggregator.aggregate(List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 15.0, 13)));
        assertEquals(1, threats.size());
        assertEquals(CombatThreat.Kind.RANGED_WEAPON, threats.get(0).kind());
    }

    @Test
    void projectileIsAddedOnceAndUsesTheCurrentTargetType() {
        List<CombatThreat> threats = CombatThreatAggregator.aggregate(
                List.of(CombatFixtures.rangedWeaponTarget(4, "minecraft:skeleton", 10.0)),
                3.5,
                4,
                42);
        assertEquals(2, threats.size());
        assertEquals(CombatThreat.Kind.PROJECTILE, threats.get(0).kind());
        assertEquals(4, threats.get(0).ticksUntilImpact());
        assertTrue(threats.get(0).lethal());
        assertEquals("minecraft:skeleton", threats.get(0).sourceType());
    }

    @Test
    void nonFrontalTargetThreatKeepsTheFrontalFact() {
        CombatTarget behind = swingingTarget(1, 10.0);
        List<CombatThreat> threats = CombatThreatAggregator.aggregate(
                List.of(behind), -1.0, -1, 0, 180.0);
        assertEquals(1, threats.size());
        assertFalse(threats.get(0).frontal());
    }

    @Test
    void explosionAndProjectileAreNotBearingGated() {
        List<CombatThreat> threats = CombatThreatAggregator.aggregate(
                List.of(CombatFixtures.creeperTarget(1, 3.0, 0.89F, false)),
                3.5,
                1,
                0,
                180.0);
        assertEquals(CombatThreat.Kind.EXPLOSION, threats.get(0).kind());
        assertTrue(threats.get(0).frontal());
        assertEquals(CombatThreat.Kind.PROJECTILE, threats.get(1).kind());
        assertTrue(threats.get(1).frontal());
    }

    private static CombatTarget swingingTarget(int id, double distance) {
        return CombatFixtures.target(
                id,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("swinging-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                10.0F,
                distance <= 3.0,
                true,
                true,
                false,
                false,
                false,
                false,
                false);
    }

    private static CombatTarget deadDrawingTarget(int id) {
        return new CombatTarget(
                id,
                "minecraft:skeleton",
                UUID.nameUUIDFromBytes(("dead-" + id).getBytes()),
                0.0,
                0.0,
                15.0,
                15.0,
                0.0F,
                false,
                false,
                true,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                true,
                14,
                true,
                0.0F,
                -1,
                false);
    }
}
