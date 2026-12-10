package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Deterministic fake-world reproduction of the reported skeleton+zombie
 * regression: with a sword the bot walked to the nearby zombie and was shot by
 * the skeleton that still had line of sight, instead of keeping the skeleton
 * as primary or attacking the zombie only while it body-blocked the shot.
 */
final class CombatFormationModesDiagnosisTest {
    private static CombatArena.Run run(
            String name, double skeletonX, double skeletonZ, double zombieX, double zombieZ, int ticks) {
        return CombatArena.run(
                name,
                new CombatSpec(
                        CombatSpec.MODE_PVE,
                        300_000,
                        16,
                        6.0,
                        CombatSpec.WEAPON_AUTO,
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        CombatSpec.LOADOUT_SWORD),
                List.of(
                        CombatArena.MobSpec.skeleton(skeletonX, skeletonZ),
                        CombatArena.MobSpec.zombie(zombieX, zombieZ)),
                ticks);
    }

    @Test
    void attacksTheNearZombieEvenWhenTheSkeletonHasLineOfSight() {
        // The near melee body is the immediate threat regardless of whether the
        // distant skeleton has a clear line; style/target must not stay RANGED
        // on the skeleton while the zombie is already in reach.
        CombatArena.Run run = run("formation-modes-skeleton-los", 0.0, 8.0, 3.0, 3.0, 220);
        System.out.println(CombatArena.summary(run));
        assertNotNull(run.facts().get(0));
        assertTrue(
                run.attackTargets().contains(CombatArena.ZOMBIE),
                "the near zombie must be attacked, targets=" + run.attackTargets()
                        + " log=" + run.log());
    }

}
