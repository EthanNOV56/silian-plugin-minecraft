package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Deterministic fake-world diagnosis for the three encounters the live run
 * reported (two zombies, skeleton+zombie, creeper+zombie). Every tick writes
 * distance / attack window / formation / shield / movement evidence to
 * {@code build/combat-diagnosis/<scenario>.log}; the assertions pin the
 * starvation-free behavior the fix must deliver.
 *
 * <p>The arena is intentionally harsher than the live client: mobs path
 * straight at the player and never miss, so a wooden sword against two zombies
 * still loses on damage. That is why the two-zombie assertions are about
 * attack conversion (the old code produced zero attacks in 62 open attack
 * windows) rather than about surviving 35 seconds.
 */
final class CombatStarvationDiagnosisTest {
    private static final int TWO_ZOMBIES_TICKS = 400;
    private static final int CREEPER_TICKS = 500;

    private static CombatSpec spec(CombatTargetProfile profile, boolean shield) {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                16,
                6.0,
                CombatSpec.WEAPON_AUTO,
                shield,
                null,
                profile,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_SWORD);
    }

    private static void assertNoDroppedCritJump(CombatArena.Run run) {
        for (CombatController.TickFacts fact : run.facts()) {
            assertFalse(
                    fact.jumpRequested() && !fact.movement().jump(),
                    run.name() + " dropped the crit setup jump at tick " + fact.tick()
                            + ": distance=" + fact.distance()
                            + " formation=" + fact.formation()
                            + " movement=" + fact.movement()
                            + " log=" + run.log());
        }
    }

    private static void assertAttacksAndKills(CombatArena.Run run, int attacks, int kills) {
        System.out.println(CombatArena.summary(run));
        assertNoDroppedCritJump(run);
        assertTrue(
                run.attacks() >= attacks,
                run.name() + " must attack; got " + run.attacks() + " log=" + run.log());
        assertTrue(
                run.kills() >= kills,
                run.name() + " must kill; got " + run.kills() + " log=" + run.log());
    }

    private static void assertCreeperEscapedWithoutShield(CombatArena.Run run, int kills) {
        System.out.println(CombatArena.summary(run));
        System.out.println(run.name() + " stats=" + run.status().stats());
        assertNoDroppedCritJump(run);
        assertEquals(
                0,
                run.status().stats().explosionHits(),
                run.name() + " escaped with no blast damage, stats="
                        + run.status().stats() + " log=" + run.log());
        assertEquals(
                0,
                run.status().stats().explosionsWithShield(),
                run.name() + " must not count a shield explosion, stats="
                        + run.status().stats() + " log=" + run.log());
        if (kills > 0) {
            assertTrue(
                    run.kills() >= kills,
                    run.name() + " must keep the remaining kill; got " + run.kills()
                            + " stats=" + run.status().stats() + " log=" + run.log());
        }
    }

    private static void assertAttacks(CombatArena.Run run, int attacks) {
        System.out.println(CombatArena.summary(run));
        assertNoDroppedCritJump(run);
        assertTrue(
                run.attacks() >= attacks,
                run.name() + " must attack; got " + run.attacks() + " log=" + run.log());
    }

    @Test
    void twoZombiesSameRayConvertOpenAttackWindows() {
        CombatArena.Run run = CombatArena.run(
                "2z-same-ray",
                spec(CombatTargetProfile.HOSTILE, true),
                List.of(CombatArena.MobSpec.zombie(0.0, 4.0), CombatArena.MobSpec.zombie(0.0, 7.0)),
                TWO_ZOMBIES_TICKS);
        assertAttacks(run, 3);
    }

    @Test
    void twoZombiesSideBySideConvertOpenAttackWindows() {
        CombatArena.Run run = CombatArena.run(
                "2z-side-by-side",
                spec(CombatTargetProfile.HOSTILE, true),
                List.of(
                        CombatArena.MobSpec.zombie(1.8, 3.8),
                        CombatArena.MobSpec.zombie(-1.8, 3.8)),
                TWO_ZOMBIES_TICKS);
        assertAttacks(run, 3);
    }

    @Test
    void twoZombiesFrontAndBackConvertOpenAttackWindows() {
        CombatArena.Run run = CombatArena.run(
                "2z-front-back",
                spec(CombatTargetProfile.HOSTILE, true),
                List.of(CombatArena.MobSpec.zombie(0.0, 3.5), CombatArena.MobSpec.zombie(0.0, -4.0)),
                TWO_ZOMBIES_TICKS);
        assertAttacks(run, 3);
    }

    @Test
    void twoZombiesStaggeredConvertOpenAttackWindows() {
        CombatArena.Run run = CombatArena.run(
                "2z-staggered",
                spec(CombatTargetProfile.HOSTILE, true),
                List.of(
                        CombatArena.MobSpec.zombie(0.8, 4.5),
                        CombatArena.MobSpec.zombie(-2.2, 5.8)),
                TWO_ZOMBIES_TICKS);
        assertAttacks(run, 3);
    }

    @Test
    void twoZombiesWithoutShieldConvertOpenAttackWindows() {
        CombatArena.Run run = CombatArena.run(
                "2z-no-shield",
                spec(CombatTargetProfile.HOSTILE, false),
                List.of(CombatArena.MobSpec.zombie(0.0, 4.0), CombatArena.MobSpec.zombie(0.0, 7.0)),
                TWO_ZOMBIES_TICKS);
        assertFalse(run.status().shieldReady(), "no shield requested");
        assertAttacks(run, 3);
    }

    @Test
    void skeletonZombieCatchesAndKillsTheSkeleton() {
        CombatArena.Run run = CombatArena.run(
                "skeleton-zombie",
                spec(CombatTargetProfile.HOSTILE, true),
                List.of(
                        CombatArena.MobSpec.skeleton(0.0, 14.0),
                        CombatArena.MobSpec.zombie(0.0, 9.0)),
                300);
        assertAttacksAndKills(run, 6, 1);
    }



    @Test
    void creeperSecondaryWithoutAShieldStillFights() {
        CombatArena.Run run = CombatArena.run(
                "zombie-creeper-no-shield",
                spec(CombatTargetProfile.TEST_ALL, false),
                List.of(
                        CombatArena.MobSpec.zombie(0.0, 6.0),
                        CombatArena.MobSpec.creeper(0.0, 9.0)),
                CREEPER_TICKS);
        assertCreeperEscapedWithoutShield(run, 0);
    }
}
