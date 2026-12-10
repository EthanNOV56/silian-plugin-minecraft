package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * P0 regression coverage for the live creeper+zombie zero-attack session: a
 * bow commit must be feasible (the full draw has to finish outside the enemy
 * reach) or the controller must melee in the same tick. These scenarios use
 * the deterministic fake world so they fail deterministically on the old
 * unconditional creeper-triggered bow entry.
 */
final class CombatRangedFeasibilityTest {
    private static CombatSpec pveSpec() {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                64,
                6.0,
                CombatSpec.WEAPON_AUTO,
                true,
                null,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_AUTO);
    }

    private static InventorySnapshot bowSwordShield() {
        return CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:wooden_sword",
                        1, "minecraft:bow",
                        2, "minecraft:arrow"),
                "minecraft:shield");
    }

    private static boolean usingRanged(CombatController.TickFacts fact) {
        return fact.usingItem()
                && ("minecraft:bow".equals(fact.useItemId())
                        || "minecraft:crossbow".equals(fact.useItemId()));
    }

    @Test
    void bowAtFourDoesNotDrawAndMeleesInstead() {
        CombatArena.Run run = CombatArena.runWithRangedUse(
                "p0-bow-at-four",
                pveSpec(),
                List.of(
                        CombatArena.MobSpec.zombie(0.0, 4.0),
                        CombatArena.MobSpec.creeper(0.0, 8.0)),
                30,
                20.0F,
                bowSwordShield());
        assertNotNull(run.facts().get(0), "no combat facts, log=" + run.log());
        assertEquals("minecraft:zombie", run.facts().get(0).targetType(),
                "the four-block zombie must be primary, log=" + run.log());
        assertTrue(
                run.facts().stream()
                        .filter(fact -> fact.tick() <= 12)
                        .allMatch(fact -> fact.style() == CombatPvpPolicy.Style.MELEE
                                && !usingRanged(fact)),
                "no RANGED/draw inside the impossible four-block band, log=" + run.log());
        assertTrue(run.attacks() > 0, "the four-block zombie must be meleed, log=" + run.log());
        assertEquals("minecraft:zombie", run.attackTargets().get(0));
        assertEquals(0, run.rangedShots(), "no arrow may be attempted at four blocks");
        assertFalse(CombatStatus.FAILED.equals(run.status().state()),
                "the deterministic arena must not end in player death, log=" + run.log());
    }

    @Test
    void creeperZombieScenarioNeverHasZeroAttacks() {
        CombatArena.Run run = CombatArena.runWithRangedUse(
                "p0-creeper-zombie-no-zero-attack",
                pveSpec(),
                List.of(
                        CombatArena.MobSpec.zombie(0.0, 4.0),
                        CombatArena.MobSpec.creeper(0.0, 8.0)),
                45,
                20.0F,
                bowSwordShield());
        assertTrue(run.attacks() > 0,
                "creeper+zombie must not produce a zero-attack session, log=" + run.log());
        assertEquals("minecraft:zombie", run.attackTargets().get(0),
                "the zombie must be hit first, log=" + run.log());
        assertFalse(CombatStatus.FAILED.equals(run.status().state()),
                "no player death in the baseline-legal scenario, log=" + run.log());
        assertTrue(run.status().health() > 0.0F);
    }

    @Test
    void bowAtNineStartsAndCompletesTheDraw() {
        CombatArena.Run run = CombatArena.runWithRangedUse(
                "p0-bow-at-nine",
                pveSpec(),
                List.of(
                        CombatArena.MobSpec.zombie(0.0, 9.5),
                        CombatArena.MobSpec.creeper(0.0, 14.0)),
                60,
                20.0F,
                bowSwordShield());
        assertTrue(
                run.facts().stream().anyMatch(CombatRangedFeasibilityTest::usingRanged),
                "a nine-block target must start a bow draw, log=" + run.log());
        assertTrue(run.rangedShots() > 0,
                "the draw must complete and fire, log=" + run.log());
    }
}
