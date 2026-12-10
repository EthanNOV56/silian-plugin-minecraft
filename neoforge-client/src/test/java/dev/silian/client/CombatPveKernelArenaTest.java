package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Deterministic arena scenarios for the PvE kernel. They exercise the full
 * controller path (facts -> engine -> plan -> body) against moving mobs, not a
 * pure helper, and pin the starvation/explosion regressions the shared policy
 * must not reintroduce:
 *
 * <ul>
 *   <li>creeper+zombie with bow+sword: no zero-attack run, no death, at least
 *       one kill in several deterministic layouts;
 *   <li>two zombies: no death;
 *   <li>skeleton+zombie: both melee and ranged behavior occur;
 *   <li>three-plus mixed threats: the fight still lands attacks;
 *   <li>wide and band-empty hitboxes: both-side reach is used and the bot never
 *       freezes when no safe melee band exists.
 * </ul>
 */
final class CombatPveKernelArenaTest {
    private static CombatSpec pve(boolean shield, CombatTargetProfile profile) {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                24,
                0.0,
                CombatSpec.WEAPON_AUTO,
                shield,
                null,
                profile,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_AUTO);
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

    private static InventorySnapshot swordShield() {
        return CombatFixtures.inventory(0, Map.of(0, "minecraft:wooden_sword"), "minecraft:shield");
    }

    private static void assertSurvivedAndFought(CombatArena.Run run, int minimumKills) {
        assertNotEquals(
                "player_dead", run.status().stopReason(), run.name() + " died: " + run.log());
        assertTrue(run.attacks() > 0, run.name() + " produced zero attacks: " + run.log());
        assertTrue(
                run.kills() >= minimumKills,
                run.name() + " needed " + minimumKills + " kill(s), got " + run.kills()
                        + " log=" + run.log());
    }

    @Test
    void creeperZombieBowSwordVariantsDoNotStarveOrDie() {
        List<List<CombatArena.MobSpec>> layouts = List.of(
                List.of(CombatArena.MobSpec.creeper(0.0, 7.5), CombatArena.MobSpec.zombie(0.0, 4.0)),
                List.of(CombatArena.MobSpec.creeper(0.0, 8.0), CombatArena.MobSpec.zombie(2.5, 5.0)),
                List.of(CombatArena.MobSpec.creeper(0.0, 7.5), CombatArena.MobSpec.zombie(0.0, 6.0)));
        int index = 0;
        for (List<CombatArena.MobSpec> layout : layouts) {
            CombatArena.Run run = CombatArena.runWithRangedUse(
                    "kernel-creeper-zombie-" + index++,
                    pve(true, CombatTargetProfile.TEST_ALL),
                    layout,
                    600,
                    20.0F,
                    bowSwordShield());
            assertSurvivedAndFought(run, 1);
        }
    }

    @Test
    void twoZombiesDoNotDie() {
        CombatArena.Run run = CombatArena.run(
                "kernel-2z",
                pve(true, CombatTargetProfile.HOSTILE),
                List.of(
                        CombatArena.MobSpec.zombie(0.0, 4.0),
                        CombatArena.MobSpec.zombie(0.0, 7.0)),
                600,
                20.0F,
                swordShield());
        assertNotEquals("player_dead", run.status().stopReason(), "2z died: " + run.log());
        assertTrue(run.attacks() > 0, "2z must attack");
    }

    @Test
    void skeletonZombieUsesMeleeAndRangedAndLandsKills() {
        CombatArena.Run run = CombatArena.runWithRangedUse(
                "kernel-skeleton-zombie",
                pve(true, CombatTargetProfile.HOSTILE),
                List.of(
                        CombatArena.MobSpec.skeleton(0.0, 14.0),
                        CombatArena.MobSpec.zombie(0.0, 9.0)),
                600,
                20.0F,
                bowSwordShield());
        assertNotEquals(
                "player_dead", run.status().stopReason(), "skeleton+zombie died: " + run.log());
        assertTrue(run.attacks() > 0, "skeleton+zombie must melee: " + run.log());
        assertTrue(
                run.facts().stream().anyMatch(fact -> fact.style() == CombatPvpPolicy.Style.RANGED),
                "the far skeleton must produce a ranged phase: " + run.log());
        assertTrue(run.kills() >= 1, "at least one body must die: " + run.log());
    }

    @Test
    void threePlusMixedThreatsKeepAttacking() {
        CombatArena.Run run = CombatArena.runWithRangedUse(
                "kernel-mixed-4",
                pve(true, CombatTargetProfile.TEST_ALL),
                List.of(
                        CombatArena.MobSpec.skeleton(0.0, 16.0),
                        // Damage 1 keeps the deterministic scenario focused on
                        // target/style switching rather than raw survival.
                        CombatArena.MobSpec.zombie(0.0, 8.0, 1.0F),
                        CombatArena.MobSpec.zombie(-3.0, 5.0, 1.0F),
                        CombatArena.MobSpec.creeper(3.0, 12.0)),
                400,
                20.0F,
                bowSwordShield());
        assertTrue(run.attacks() > 0, "3+ mixed must land attacks: " + run.log());
        assertTrue(run.kills() >= 1, "3+ mixed must kill at least one body: " + run.log());
        long distinctTargets = run.facts().stream()
                .map(CombatController.TickFacts::plan)
                .filter(plan -> plan != null)
                .mapToInt(CombatPlan::targetEntityId)
                .distinct()
                .count();
        assertTrue(
                distinctTargets >= 2,
                "the mixed fight must switch between legal targets: " + run.log());
    }

    @Test
    void wideTargetUsesTheGrownReachAndIsKilled() {
        CombatArena.Run run = CombatArena.run(
                "kernel-wide-target",
                pve(true, CombatTargetProfile.HOSTILE),
                List.of(CombatArena.MobSpec.wideZombie(0.0, 4.0, 2.0)),
                400,
                20.0F,
                swordShield());
        assertSurvivedAndFought(run, 1);
        assertTrue(
                run.facts().stream().anyMatch(fact -> fact.plan() != null
                        && fact.plan().bandOuter() > 3.3),
                "a width-2 body must grow our melee band beyond the vanilla 3.0: " + run.log());
    }

    @Test
    void singleSkeletonNeverHasAZeroOutputSessionAcrossFiveTrials() {
        for (double distance : new double[] {10.0, 20.0}) {
            for (int trial = 0; trial < 5; trial++) {
                CombatArena.Run run = CombatArena.runWithRangedUse(
                        "kernel-skeleton-" + (int) distance + "-trial-" + trial,
                        pve(true, CombatTargetProfile.HOSTILE),
                        List.of(CombatArena.MobSpec.skeleton(0.0, distance)),
                        500,
                        20.0F,
                        bowSwordShield());
                assertNotEquals(
                        "player_dead",
                        run.status().stopReason(),
                        "skeleton@" + distance + " trial " + trial + " died: " + run.log());
                int output = run.attacks() + run.status().stats().rangedShots();
                assertTrue(
                        output > 0,
                        "skeleton@" + distance + " trial " + trial
                                + " produced zero attacks and zero shots: " + run.log());
                assertTrue(
                        run.status().stats().styleSwitches() < 8,
                        "skeleton@" + distance + " trial " + trial + " style churn="
                                + run.status().stats().styleSwitches() + " log=" + run.log());
                if (distance == 10.0) {
                    assertTrue(
                            run.attacks() > 0,
                            "skeleton@10 must close to melee: " + run.log());
                }
                if (distance == 20.0) {
                    assertTrue(
                            run.status().stats().safeWindowTicks() > 0,
                            "skeleton@20 must open the post-shot window: " + run.log());
                }
            }
        }
    }

    @Test
    void mediumWideTargetWithAnEmptyBandStillTradesAttacks() {
        CombatArena.Run run = CombatArena.run(
                "kernel-width4",
                pve(true, CombatTargetProfile.HOSTILE),
                List.of(CombatArena.MobSpec.wideZombie(0.0, 4.0, 4.0)),
                400,
                20.0F,
                swordShield());
        assertNotEquals("player_dead", run.status().stopReason(), "log=" + run.log());
        assertTrue(run.attacks() > 0, "width 4 must trade attacks: " + run.log());
        assertTrue(
                run.facts().stream().anyMatch(
                        fact -> fact.plan() != null && !fact.plan().bandExists()),
                "width 4 must report an empty band: " + run.log());
        long moving = run.facts().stream()
                .filter(fact -> fact.movement() != null
                        && (Math.abs(fact.movement().forward()) > 0.0F
                                || Math.abs(fact.movement().left()) > 0.0F))
                .count();
        assertTrue(
                moving > 0 && moving * 2 > run.facts().size(),
                "the width-4 trade must keep moving: moving=" + moving
                        + " ticks=" + run.facts().size());
    }

    @Test
    void bandEmptyTargetNeverStandsStillAndStillTrades() {
        CombatArena.Run run = CombatArena.run(
                "kernel-band-empty",
                pve(true, CombatTargetProfile.HOSTILE),
                List.of(CombatArena.MobSpec.wideZombie(0.0, 5.0, 6.0)),
                400,
                20.0F,
                swordShield());
        assertNotEquals("player_dead", run.status().stopReason(), "log=" + run.log());
        assertTrue(
                run.facts().stream().anyMatch(
                        fact -> fact.plan() != null && !fact.plan().bandExists()),
                "the width-6 body must produce an empty melee band: " + run.log());
        long moving = run.facts().stream()
                .filter(fact -> fact.movement() != null
                        && (Math.abs(fact.movement().forward()) > 0.0F
                                || Math.abs(fact.movement().left()) > 0.0F))
                .count();
        assertTrue(
                moving * 2 > run.facts().size(),
                "an empty band must never freeze the bot: moving=" + moving
                        + " ticks=" + run.facts().size());
        assertTrue(run.attacks() > 0, "the trade must land attacks: " + run.log());
        assertFalse(run.facts().isEmpty());
    }
}
