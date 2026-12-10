package dev.silian.client;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

final class CombatCreeperAvoidDiagnosisTest {
    private static CombatSpec spec() {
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

    private static void print(CombatArena.Run run) {
        System.out.println(CombatArena.summary(run));
        System.out.println(String.format(
                Locale.ROOT,
                "%s state=%s stop=%s hp=%.1f attacks=%d hits=%d exp=%d expHits=%d kills=%s",
                run.name(),
                run.status().state(),
                run.status().stopReason(),
                run.status().health(),
                run.attacks(),
                run.hitsTaken(),
                run.status().stats().creeperExplosions(),
                run.status().stats().explosionHits(),
                run.status().stats().killsByType()));
    }

    @Test
    void zombieNearCreeperSideFullHealth() {
        CombatArena.Run run = CombatArena.run(
                "avoid-full-health",
                spec(),
                List.of(
                        CombatArena.MobSpec.zombie(0.0, 2.5, 3.0F),
                        CombatArena.MobSpec.creeper(1.5, 2.0)),
                240);
        print(run);
        org.junit.jupiter.api.Assertions.assertNotEquals(
                "player_dead",
                run.status().stopReason(),
                "full-health creeper+zombie must not explode-die, log=" + run.log());
        org.junit.jupiter.api.Assertions.assertFalse(
                run.attackTargets().contains("minecraft:creeper"),
                "must never melee-contain the creeper, targets=" + run.attackTargets());
    }
}
