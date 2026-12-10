package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Base-compatible regression for the live skeleton@10/@20 low-health case.
 * It deliberately uses only the historical seven-field {@link CombatSpec}
 * constructor and old status/stats methods, so the same class can be run
 * against the base commit: there the 20-block trial ends at health 8 with zero
 * blocked hits, because the post-shot safe window suppressed every late-draw
 * shield after the first skeleton shot.
 *
 * <p>After the modality/safe-window fix, shield-ALLOWED modes cover the final
 * ~6 late-draw ticks and release after the shot: the five trials keep health at
 * 20 (10 blocks) or 16 (20 blocks, one arrow that a 5-tick parry warmup cannot
 * beat) and block the second-cycle shot at 20 blocks.
 */
final class CombatLiveSkeletonModalityRegressionTest {
    private static CombatSpec legacyAutoShield() {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                24,
                0.0,
                CombatSpec.WEAPON_AUTO,
                true,
                null);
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
    void currentLiveSkeletonRegressionKeepsLateDrawShieldCoverage() {
        for (double distance : new double[] {10.0, 20.0}) {
            for (int trial = 0; trial < 5; trial++) {
                CombatArena.Run run = CombatArena.runWithRangedUse(
                        "live-skeleton-" + (int) distance + "-" + trial,
                        legacyAutoShield(),
                        List.of(CombatArena.MobSpec.skeleton(0.0, distance)),
                        500,
                        20.0F,
                        bowSwordShield());
                String context = run.name() + " health=" + run.status().health()
                        + " attacks=" + run.attacks()
                        + " shieldTicks=" + run.status().stats().shieldTicks()
                        + " blocked=" + run.status().stats().blockedHits()
                        + " log=" + run.log();
                assertEquals(
                        0,
                        run.simultaneousUses(),
                        "bow and shield use overlapped: " + context);
                assertNotEquals("player_dead", run.status().stopReason(), context);
                assertTrue(run.attacks() > 0, "zero melee output: " + context);
                assertTrue(
                        run.status().health() >= 16.0F,
                        "the safe window must not eat repeated arrows: " + context);
                if (distance == 20.0) {
                    assertTrue(
                            run.status().stats().blockedHits() > 0,
                            "the late-draw shield must cover the second skeleton cycle: "
                                    + context);
                    assertTrue(
                            run.status().stats().safeWindowTicks() > 0,
                            "the post-shot window must still drive the approach: " + context);
                }
            }
        }
    }
}
