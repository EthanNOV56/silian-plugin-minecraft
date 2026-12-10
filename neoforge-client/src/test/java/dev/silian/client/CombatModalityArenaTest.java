package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Deterministic full-controller arena coverage for the six output modalities.
 * The arena models a moving player and mobs, so these tests observe real
 * attacks, bow use and shield coverage instead of only the pure policy plan.
 *
 * <p>The legacy auto+shield regression uses the historical seven-field
 * {@link CombatSpec} constructor on purpose: the same scenario passes after
 * the modality/safe-window fix and drops to low health with no late-draw
 * shield in the old behaviour.
 */
final class CombatModalityArenaTest {
    private static final List<CombatOutputMode> CONCRETE = List.of(
            CombatOutputMode.PURE_MELEE,
            CombatOutputMode.MELEE_SHIELD,
            CombatOutputMode.PURE_RANGED,
            CombatOutputMode.RANGED_SHIELD,
            CombatOutputMode.MIXED,
            CombatOutputMode.MIXED_SHIELD);

    private static CombatSpec modality(CombatOutputMode mode) {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                24,
                0.0,
                CombatSpec.WEAPON_AUTO,
                mode.allowsShield(),
                null,
                CombatTargetProfile.HOSTILE,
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

    private static InventorySnapshot emptyHands() {
        return CombatFixtures.inventory(0, Map.of());
    }

    private static List<CombatArena.MobSpec> singleSkeleton(double distance) {
        return List.of(CombatArena.MobSpec.skeleton(0.0, distance));
    }

    private static List<CombatArena.MobSpec> skeletonAndZombie() {
        return List.of(
                CombatArena.MobSpec.skeleton(0.0, 14.0),
                // Damage 1 keeps the deterministic scenario about modality
                // output instead of raw survival.
                CombatArena.MobSpec.zombie(0.0, 9.0, 1.0F));
    }

    private static CombatArena.Run run(
            String name, CombatOutputMode mode, List<CombatArena.MobSpec> mobs) {
        return CombatArena.runWithRangedUse(
                name, modality(mode), mobs, 400, 20.0F, bowSwordShield());
    }

    private static void assertOutput(CombatArena.Run run) {
        int output = run.attacks() + run.status().stats().rangedShots();
        assertTrue(
                output > 0,
                run.name() + " produced zero attacks and zero ranged shots: " + run.log());
        assertEquals(
                0,
                run.simultaneousUses(),
                run.name() + " ran a bow and a shield use at the same time: " + run.log());
    }

    @Test
    void sixModalitiesProduceOutputForSingleAndMultiThreats() {
        for (CombatOutputMode mode : CONCRETE) {
            CombatArena.Run single = run(
                    "modality-" + mode.id() + "-single", mode, singleSkeleton(10.0));
            assertOutput(single);
            CombatArena.Run multi = run(
                    "modality-" + mode.id() + "-multi", mode, skeletonAndZombie());
            assertOutput(multi);
        }
    }

    @Test
    void shieldModalitiesNeverDieAgainstSkeletons() {
        for (CombatOutputMode mode : List.of(
                CombatOutputMode.MELEE_SHIELD,
                CombatOutputMode.RANGED_SHIELD,
                CombatOutputMode.MIXED_SHIELD)) {
            for (List<CombatArena.MobSpec> mobs : List.of(
                    singleSkeleton(10.0), singleSkeleton(20.0), skeletonAndZombie())) {
                CombatArena.Run run = run(
                        "shield-" + mode.id() + "-" + mobs.size() + "-" + (int) mobs.get(0).z(),
                        mode,
                        mobs);
                assertNotEquals(
                        "player_dead",
                        run.status().stopReason(),
                        run.name() + " died: " + run.log());
                assertTrue(run.status().health() > 0.0F, run.name() + " health");
                assertTrue(
                        run.status().stats().shieldTicks() > 0,
                        run.name() + " never used the allowed shield: " + run.log());
                assertOutput(run);
            }
        }
    }

    @Test
    void pureMeleeNeverFiresAndPureRangedFallsBackWhenTheShotIsImpossible() {
        CombatArena.Run melee = run(
                "pure-melee-bow-inventory",
                CombatOutputMode.PURE_MELEE,
                singleSkeleton(20.0));
        assertEquals(0, melee.status().stats().rangedShots(),
                "pure_melee must never fire even with a bow: " + melee.log());
        assertTrue(melee.attacks() > 0, "pure_melee must melee: " + melee.log());

        CombatArena.Run fallback = run(
                "pure-ranged-close-skeleton",
                CombatOutputMode.PURE_RANGED,
                singleSkeleton(10.0));
        assertEquals(0, fallback.status().stats().rangedShots(),
                "a ten-block skeleton has no draw budget, so the fallback is melee");
        assertTrue(fallback.attacks() > 0, "pure_ranged must fall back to melee: "
                + fallback.log());
        assertTrue(fallback.kills() >= 1, "the fallback must still kill: " + fallback.log());

        CombatArena.Run empty = CombatArena.runWithRangedUse(
                "pure-ranged-empty-hands",
                modality(CombatOutputMode.PURE_RANGED),
                List.of(CombatArena.MobSpec.zombie(0.0, 3.0)),
                120,
                20.0F,
                emptyHands());
        assertTrue(empty.attacks() > 0,
                "an empty hand must still melee in pure_ranged: " + empty.log());
        assertEquals(0, empty.status().stats().rangedShots());
    }

    @Test
    void rangedShieldSkeletonDoesNotTimeoutAndOutputsWithoutOverlappingUse() {
        CombatArena.Run run = CombatArena.runWithRangedUse(
                "ranged-shield-skeleton-20",
                modality(CombatOutputMode.RANGED_SHIELD),
                singleSkeleton(20.0),
                500,
                20.0F,
                bowSwordShield());
        assertNotEquals(
                CombatStatus.FIGHTING,
                run.status().state(),
                "ranged_shield must not sit in a 25s-style timeout: " + run.log());
        assertOutput(run);
        assertEquals(0, run.simultaneousUses());
    }

    @Test
    void mixedDeliversBothMeleeAndRangedOutput() {
        CombatArena.Run multi = run(
                "mixed-both-multi", CombatOutputMode.MIXED, skeletonAndZombie());
        assertTrue(multi.attacks() > 0, "mixed must melee: " + multi.log());
        assertTrue(multi.status().stats().rangedShots() > 0,
                "mixed must also fire a bow: " + multi.log());

        CombatArena.Run single = run(
                "mixed-both-single-20", CombatOutputMode.MIXED, singleSkeleton(20.0));
        assertTrue(single.attacks() > 0, "mixed single must melee: " + single.log());
        assertTrue(single.status().stats().rangedShots() > 0,
                "mixed single must also fire: " + single.log());
    }
}
