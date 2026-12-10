package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class CombatThreatArbiterTest {
    @Test
    void emptyInputProducesNoIntents() {
        assertTrue(CombatThreatArbiter.rank(null).isEmpty());
        assertTrue(CombatThreatArbiter.rank(List.of()).isEmpty());
        assertEquals(Optional.empty(), CombatThreatArbiter.highest(List.of()));
    }

    @Test
    void ordersThreatKindsByThreatPriority() {
        List<CombatThreat> threats = List.of(
                threat(CombatThreat.Kind.RANGED_WEAPON, -1, true, false, "minecraft:skeleton"),
                threat(CombatThreat.Kind.MELEE, -1, true, false, "minecraft:zombie"),
                threat(CombatThreat.Kind.EXPLOSION, 3, true, true, "minecraft:creeper"),
                threat(CombatThreat.Kind.PROJECTILE, 4, true, false, "minecraft:skeleton"),
                threat(CombatThreat.Kind.RANGED_DRAW, 5, true, false, "minecraft:skeleton"));
        List<CombatIntent> intents = CombatThreatArbiter.rank(threats);
        assertEquals(
                List.of(
                        CombatIntent.Kind.KITE,
                        CombatIntent.Kind.PARRY,
                        CombatIntent.Kind.SHIELD,
                        CombatIntent.Kind.PARRY,
                        CombatIntent.Kind.SHIELD),
                intents.stream().map(CombatIntent::kind).toList());
        assertEquals(
                List.of(0, 1, 2, 3, 4),
                intents.stream().map(CombatIntent::priority).toList());
        assertEquals(
                Optional.of(intents.get(0)),
                CombatThreatArbiter.highest(threats));
    }

    @Test
    void ordersSameKindByImpactTicksWithUnknownLast() {
        List<CombatThreat> threats = List.of(
                threat(CombatThreat.Kind.PROJECTILE, 8, true, false, "minecraft:skeleton"),
                threat(CombatThreat.Kind.PROJECTILE, -1, true, false, "minecraft:skeleton"),
                threat(CombatThreat.Kind.PROJECTILE, 3, true, false, "minecraft:skeleton"));
        List<CombatIntent> intents = CombatThreatArbiter.rank(threats);
        assertEquals(3, intents.size());
        assertTrue(intents.get(0).reason().contains("ticks=3"));
        assertTrue(intents.get(1).reason().contains("ticks=8"));
        assertTrue(intents.get(2).reason().contains("ticks=-1"));
        assertTrue(intents.stream().allMatch(intent -> intent.priority() == 1));
    }

    @Test
    void tiesRemainDeterministicBySourceType() {
        List<CombatThreat> threats = List.of(
                threat(CombatThreat.Kind.MELEE, -1, true, false, "minecraft:zombie_b"),
                threat(CombatThreat.Kind.MELEE, -1, true, false, "minecraft:zombie_a"));
        List<CombatIntent> intents = CombatThreatArbiter.rank(threats);
        assertTrue(intents.get(0).reason().contains("source=minecraft:zombie_a"));
        assertTrue(intents.get(1).reason().contains("source=minecraft:zombie_b"));
    }

    @Test
    void nonFrontalAndLethalFactsAreCarriedInTheReason() {
        List<CombatIntent> intents = CombatThreatArbiter.rank(List.of(
                threat(CombatThreat.Kind.RANGED_DRAW, 5, false, true, "minecraft:skeleton")));
        assertEquals(1, intents.size());
        assertEquals(CombatIntent.Kind.PARRY, intents.get(0).kind());
        assertTrue(intents.get(0).reason().contains("frontal=false"));
        assertTrue(intents.get(0).reason().contains("lethal=true"));
    }

    @Test
    void nullThreatsAndNullKindsAreSkipped() {
        List<CombatIntent> intents = CombatThreatArbiter.rank(java.util.Arrays.asList(
                null,
                new CombatThreat(null, 1, true, false, "minecraft:zombie"),
                threat(CombatThreat.Kind.MELEE, -1, true, false, "minecraft:zombie")));
        assertEquals(1, intents.size());
        assertEquals(CombatIntent.Kind.SHIELD, intents.get(0).kind());
    }

    @Test
    void nullSourceTypeIsNormalised() {
        CombatThreat threat = new CombatThreat(CombatThreat.Kind.MELEE, -1, true, false, null);
        assertEquals("", threat.sourceType());
        assertFalse(CombatThreatArbiter.rank(List.of(threat)).isEmpty());
    }

    private static CombatThreat threat(
            CombatThreat.Kind kind,
            int ticksUntilImpact,
            boolean frontal,
            boolean lethal,
            String sourceType) {
        return new CombatThreat(kind, ticksUntilImpact, frontal, lethal, sourceType);
    }
}
