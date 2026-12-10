package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Deterministic reproduction of the live skeleton-20 / zombie-4 scenario under
 * the new priority rule: a distant skeleton with line of sight stays the
 * primary even while a non-contact zombie approaches. Self-defence against the
 * zombie is only allowed when it is actually touching/swinging and the skeleton
 * shot is blocked by its body; the bot must still land attacks and must never
 * die with zero swings.
 */
final class CombatThreatPriorityDiagnosisTest {
    private static CombatSpec spec() {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                64,
                0.0,
                CombatSpec.WEAPON_AUTO,
                true,
                null,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_SWORD);
    }

    private static CombatArena.Run run(String name, double zombieDistance, int ticks) {
        return CombatArena.run(
                name,
                spec(),
                List.of(
                        CombatArena.MobSpec.skeleton(0.0, 20.0),
                        CombatArena.MobSpec.zombie(0.0, zombieDistance, 4.0F)),
                ticks);
    }

    private static void assertNearZombieGetsSelfDefence(CombatArena.Run run) {
        System.out.println(CombatArena.summary(run));
        assertNotNull(run.facts().get(0));
        assertEquals(
                "minecraft:zombie",
                run.facts().get(0).targetType(),
                "a 4-block zombie must be the immediate target, log=" + run.log());
        assertTrue(run.attacks() >= 1, "attacks=" + run.attacks() + " log=" + run.log());
        assertTrue(
                run.attackTargets().contains(CombatArena.ZOMBIE),
                "attacks must reach the zombie, targets=" + run.attackTargets()
                        + " log=" + run.log());
    }

    @Test
    void skeletonTwentyZombieFourUsesNearZombieSelfDefence() {
        assertNearZombieGetsSelfDefence(run("threat-s20-z4", 4.0, 300));
    }

    @Test
    void selfDefenceTargetStillSwitchesBackToTheVisibleSkeleton() {
        // The near zombie is the immediate target while alive; after it dies
        // the distant skeleton must return as primary.
        CombatArena.Run run = run("threat-s20-z4-return", 4.0, 300);
        assertFalse(run.facts().isEmpty());
        boolean sawZombie = false;
        boolean sawSkeletonAfterZombie = false;
        for (CombatController.TickFacts fact : run.facts()) {
            if ("minecraft:zombie".equals(fact.targetType())) {
                sawZombie = true;
            } else if (sawZombie && "minecraft:skeleton".equals(fact.targetType())) {
                sawSkeletonAfterZombie = true;
                break;
            }
        }
        assertTrue(sawSkeletonAfterZombie, "the skeleton must return as primary, log=" + run.log());
    }
}
