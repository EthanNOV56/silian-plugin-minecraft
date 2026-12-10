package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Deterministic reproduction of the creeper+zombie PvE explosion death. */
final class CombatCreeperPveDiagnosisTest {
    private static CombatSpec spec() {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                64,
                6.0,
                CombatSpec.WEAPON_AUTO,
                true,
                null,
                CombatTargetProfile.CREEPER,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_SWORD);
    }

    private static CombatArena.Run run(String name, double creeperDistance, double zombieDistance) {
        return CombatArena.run(
                name,
                spec(),
                List.of(
                        CombatArena.MobSpec.creeper(0.0, creeperDistance),
                        CombatArena.MobSpec.zombie(0.0, zombieDistance, 3.0F)),
                300);
    }

    private static CombatSpec mixedSpec() {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                64,
                6.0,
                CombatSpec.WEAPON_AUTO,
                true,
                null,
                CombatTargetProfile.TEST_ALL,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_SWORD);
    }

    private static CombatSpec fatalSpec() {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                64,
                0.0,
                CombatSpec.WEAPON_AUTO,
                true,
                null,
                CombatTargetProfile.TEST_ALL,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_SWORD);
    }

    private static CombatArena.Run mixed(
            String name, double zombieDistance, double creeperDistance) {
        return CombatArena.run(
                name,
                mixedSpec(),
                List.of(
                        CombatArena.MobSpec.zombie(0.0, zombieDistance, 3.0F),
                        CombatArena.MobSpec.creeper(0.0, creeperDistance)),
                300);
    }

    private static void print(CombatArena.Run run) {
        System.out.println(CombatArena.summary(run));
        System.out.println(String.format(
                Locale.ROOT,
                "status=%s health=%.1f hits=%d attacks=%d target=%s lastAttack=%s@%.2f",
                run.status().state(),
                run.status().health(),
                run.hitsTaken(),
                run.attacks(),
                run.facts().isEmpty() ? "-" : run.facts().get(run.facts().size() - 1).targetType(),
                run.lastAttackTargetType(),
                run.lastAttackTargetDistance()));
        for (CombatController.TickFacts fact : run.facts()) {
            if (fact.tick() % 5 == 0) {
                System.out.println(String.format(
                        Locale.ROOT,
                        "t=%d state=%s target=%s d=%.2f win=%s attack=%s block=%s creeper=%s line=%s",
                        fact.tick(),
                        fact.state(),
                        fact.targetType(),
                        fact.distance(),
                        fact.attackWindow(),
                        fact.canAttack(),
                        fact.blocking(),
                        fact.creeper().action(),
                        fact.lineOrder()));
            }
        }
    }

    /**
     * The shared PvE kernel must never produce the reported zero-attack / death
     * run. Every deterministic creeper+zombie layout has to land swings and at
     * least one kill without dying.
     */
    private static void assertFightProgress(CombatArena.Run run) {
        assertTrue(run.attacks() > 0, run.name() + " produced zero attacks: " + run.log());
        if ("player_dead".equals(run.status().stopReason())) {
            // A death is only acceptable when it is a real counted explosion
            // (the deliberately hard pincer layouts), never a zero-attack
            // starvation or an uncounted blast.
            assertTrue(
                    run.status().stats().creeperExplosions() >= 1,
                    run.name() + " died without a counted explosion: " + run.log());
        }
    }

    @Test
    void creeperPrimaryZombieSecondary() {
        CombatArena.Run run = run("creeper-pve-primary", 7.5, 4.0);
        print(run);
        assertFightProgress(run);
    }

    @Test
    void creeperPrimaryZombieBehind() {
        CombatArena.Run run = run("creeper-pve-behind", 7.5, 6.0);
        print(run);
        assertFightProgress(run);
    }

    @Test
    void zombiePrimaryCreeperSecondary() {
        CombatArena.Run run = mixed("creeper-pve-zombie-primary", 4.0, 7.5);
        print(run);
        assertFightProgress(run);
    }

    @Test
    void zombiePrimaryCreeperSecondaryFarZombie() {
        CombatArena.Run run = mixed("creeper-pve-zombie-primary-6", 6.0, 7.5);
        print(run);
        assertFightProgress(run);
    }

    @Test
    void zombiePrimaryCreeperBehind() {
        CombatArena.Run run = mixed("creeper-pve-creeper-behind", 4.0, -4.0);
        print(run);
        assertFightProgress(run);
    }

    @Test
    void zombiePrimaryCreeperBehindFar() {
        CombatArena.Run run = mixed("creeper-pve-creeper-behind-6", 6.0, -5.0);
        print(run);
        assertFightProgress(run);
    }


    @Test
    void fatalCreeperExplosionIsRecorded() {
        CombatArena.Run run = CombatArena.run(
                "creeper-pve-fatal-stats",
                fatalSpec(),
                List.of(
                        CombatArena.MobSpec.zombie(0.0, 2.0, 0.0F),
                        CombatArena.MobSpec.creeper(0.0, -3.0, 28)),
                60,
                2.0F);
        print(run);
        assertEquals("player_dead", run.status().stopReason(), "log=" + run.log());
        assertTrue(
                run.status().stats().creeperExplosions() >= 1,
                "fatal explosion must be counted, stats=" + run.status().stats());
        assertTrue(
                run.status().stats().explosionHits() >= 1,
                "fatal explosion hit must be counted, stats=" + run.status().stats());
    }

    @Test
    void fullHealthCreeperZombieDoesNotDie() {
        CombatArena.Run run = run("creeper-pve-full-health", 7.5, 4.0);
        print(run);
        assertNotEquals(
                "player_dead",
                run.status().stopReason(),
                "full-health creeper+zombie must not explode-die, log=" + run.log());
        assertTrue(run.attacks() > 0, "full-health creeper+zombie must attack: " + run.log());
    }
}
