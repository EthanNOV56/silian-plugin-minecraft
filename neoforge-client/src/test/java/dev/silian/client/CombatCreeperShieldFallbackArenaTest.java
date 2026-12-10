package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Arena regression for the live mixed_shield creeper+zombie blast death.
 *
 * <p>The zombie is closer than the creeper so the creeper is the secondary
 * target when it starts blinking. The creeper fuses through the real
 * {@link CombatArena} creeper path (within three blocks, explode at 30). The
 * old shield-as-escape branch stopped movement and produced an explosion hit
 * with zero kills; the fixed policy always keeps an escape movement and only
 * uses the shield as a parry for non-blast threats.
 */
final class CombatCreeperShieldFallbackArenaTest {
    private static CombatSpec modality(CombatOutputMode mode) {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                24,
                0.0,
                CombatSpec.WEAPON_AUTO,
                mode.allowsShield(),
                null,
                CombatTargetProfile.TEST_ALL,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_AUTO,
                mode.id());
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

    /** Closer zombie owns the target; creeper at 2.0 starts its real fuse. */
    private static List<CombatArena.MobSpec> creeperAndZombie() {
        return List.of(
                CombatArena.MobSpec.creeper(0.0, 2.0),
                CombatArena.MobSpec.zombie(0.0, 1.0));
    }

    private static void assertAccepted(CombatArena.Run run) {
        String context = run.name()
                + " state=" + run.status().state()
                + " stop=" + run.status().stopReason()
                + " health=" + run.status().health()
                + " attacks=" + run.attacks()
                + " shots=" + run.status().stats().rangedShots()
                + " kills=" + run.kills()
                + " explosions=" + run.status().stats().creeperExplosions()
                + " explosionHits=" + run.status().stats().explosionHits()
                + " log=" + run.log();
        assertNotEquals("player_dead", run.status().stopReason(), context);
        assertTrue(run.status().health() > 0.0F, "player must stay alive: " + context);
        assertTrue(run.kills() >= 1, "at least one kill is required: " + context);
        assertEquals(0, run.status().stats().explosionHits(),
                "the blast must not hit the player: " + context);
        assertEquals(0, run.status().stats().creeperExplosions(),
                "the creeper must never reach detonation: " + context);
        assertEquals(0, run.simultaneousUses(),
                "bow and shield use must not overlap: " + context);
    }

    @Test
    void mixedShieldCreeperZombieFiveTrialsSurviveWithoutBlast() {
        for (int trial = 0; trial < 5; trial++) {
            CombatArena.Run run = CombatArena.runWithRangedUse(
                    "creeper-shield-mixed-" + trial,
                    modality(CombatOutputMode.MIXED_SHIELD),
                    creeperAndZombie(),
                    600,
                    20.0F,
                    bowSwordShield());
            assertAccepted(run);
        }
    }

    @Test
    void mixedNoShieldCreeperZombieFiveTrialsSurviveWithoutBlast() {
        for (int trial = 0; trial < 5; trial++) {
            CombatArena.Run run = CombatArena.runWithRangedUse(
                    "creeper-mixed-" + trial,
                    modality(CombatOutputMode.MIXED),
                    creeperAndZombie(),
                    600,
                    20.0F,
                    bowSwordShield());
            assertAccepted(run);
        }
    }
}
