package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Live-like far creeper layout: creeper@7.5 + zombie@4, mixed_shield, observed
 * creeper speed 0.25 and the real arena fuse path.
 *
 * <p>Far-to-close positioning: the bot keeps committing to the low-health
 * zombie while the creeper swells, lands the finishing hits while moving, and
 * survives the final blast. Five deterministic trials must stay alive, kill at
 * least one body, and take at most one blast hit; the zero-blast close-layout
 * acceptance remains covered by {@link CombatCreeperShieldFallbackArenaTest}.
 */
final class CombatCreeperLiveLikeFarArenaTest {
    private static CombatSpec mixedShield() {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                24,
                0.0,
                CombatSpec.WEAPON_AUTO,
                true,
                null,
                CombatTargetProfile.TEST_ALL,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_AUTO,
                "mixed_shield");
    }

    private static InventorySnapshot bowSwordShield() {
        Map<Integer, String> items = new HashMap<>();
        items.put(0, "minecraft:wooden_sword");
        items.put(1, "minecraft:bow");
        items.put(2, "minecraft:arrow");
        for (int slot = 3; slot <= 8; slot++) {
            items.put(slot, "minecraft:arrow");
        }
        return CombatFixtures.inventory(0, items, "minecraft:shield");
    }

    @Test
    void liveLikeFarCreeperKillsZombieAndSurvivesInFiveTrials() {
        for (int trial = 0; trial < 5; trial++) {
            CombatArena.Run run = CombatArena.runWithRangedUse(
                    "creeper-live-like-far-" + trial,
                    mixedShield(),
                    List.of(
                            // Vanilla creeper movement speed, not the arena's
                            // older 0.12 default.
                            CombatArena.MobSpec.creeper(0.0, 7.5, 0, 0.25),
                            CombatArena.MobSpec.zombie(0.0, 4.0)),
                    600,
                    20.0F,
                    bowSwordShield());
            String context = run.name()
                    + " state=" + run.status().state()
                    + " stop=" + run.status().stopReason()
                    + " health=" + run.status().health()
                    + " attacks=" + run.attacks()
                    + " kills=" + run.kills()
                    + " explosions=" + run.status().stats().creeperExplosions()
                    + " explosionHits=" + run.status().stats().explosionHits()
                    + " shieldTicks=" + run.status().stats().shieldTicks()
                    + " damageTaken=" + run.status().damageTaken()
                    + " log=" + run.log();
            assertNotEquals("player_dead", run.status().stopReason(), context);
            assertTrue(run.status().health() > 0.0F, context);
            assertTrue(run.attacks() > 0, "the bot must not be frozen: " + context);
            assertTrue(run.kills() >= 1,
                    "the bot must finish at least one body: " + context);
            assertTrue(run.status().stats().explosionHits() <= 1,
                    "at most the final blast may hit: " + context);
            assertTrue(run.status().stats().creeperExplosions() <= 1,
                    "at most one creeper may detonate: " + context);
        }
    }
}
