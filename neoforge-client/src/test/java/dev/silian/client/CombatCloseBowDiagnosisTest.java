package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Deterministic reproduction of a secondary hostile inside the bow band. */
final class CombatCloseBowDiagnosisTest {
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
                CombatSpec.LOADOUT_AUTO);
    }

    private static InventorySnapshot mixInventory() {
        Map<Integer, String> items = new HashMap<>();
        items.put(0, "minecraft:wooden_sword");
        items.put(1, "minecraft:wooden_axe");
        items.put(2, "minecraft:bow");
        items.put(3, "minecraft:crossbow");
        items.put(4, "minecraft:arrow");
        for (int slot = 5; slot < 9; slot++) {
            items.put(slot, "minecraft:dirt");
        }
        return CombatFixtures.inventory(0, items, "minecraft:shield");
    }

    private static void print(CombatArena.Run run) {
        System.out.println(CombatArena.summary(run));
        System.out.println(String.format(
                Locale.ROOT,
                "%s state=%s style=%s weapon=%s target=%s attacks=%d ranged=%d useItems=%d "
                        + "slot=%d using=%s",
                run.name(),
                run.status().state(),
                run.status().style(),
                run.status().weapon(),
                run.status().targetType(),
                run.attacks(),
                run.rangedShots(),
                run.useItems(),
                run.selectedSlot(),
                run.usingItem()));
        for (CombatController.TickFacts fact : run.facts()) {
            if (fact.tick() % 4 == 0) {
                System.out.println(String.format(
                        Locale.ROOT,
                        "t=%d target=%s targetD=%.2f near=%s@%.2f style=%s using=%s sel=%d",
                        fact.tick(),
                        fact.targetType(),
                        fact.distance(),
                        fact.nearestHostileType(),
                        fact.nearestHostileDistance(),
                        fact.style(),
                        fact.usingItem(),
                        fact.selectedSlot()));
            }
        }
    }

    private static boolean usingRanged(CombatController.TickFacts fact) {
        return fact.usingItem()
                && ("minecraft:bow".equals(fact.useItemId())
                        || "minecraft:crossbow".equals(fact.useItemId()));
    }

    @Test
    void secondaryZombieInsideSexBlocksForbidsTheBow() {
        CombatArena.Run run = CombatArena.run(
                "close-bow-s20-z5.5",
                spec(),
                List.of(
                        CombatArena.MobSpec.skeleton(0.0, 20.0),
                        // Damage 0 isolates the bow decision from survival.
                        CombatArena.MobSpec.zombie(0.0, 5.5, 0.0F)),
                100,
                20.0F,
                mixInventory());
        print(run);
        CombatController.TickFacts first = run.facts().get(0);
        assertNotNull(first, "no facts");
        assertEquals("minecraft:zombie", first.targetType(),
                "the 5.5-block zombie must be the first target, log=" + run.log());
        assertTrue(
                run.facts().stream()
                        .allMatch(fact -> !(fact.nearestHostileDistance() <= 6.0
                                && fact.style() == CombatPvpPolicy.Style.RANGED)),
                "no RANGED while a hostile is inside six blocks, log=" + run.log());
        assertTrue(
                run.facts().stream()
                        .filter(fact -> fact.nearestHostileDistance() <= 6.0)
                        .noneMatch(CombatCloseBowDiagnosisTest::usingRanged),
                "no bow use while a hostile is inside six blocks, log=" + run.log());
        assertTrue(run.attacks() > 0, "the near zombie must be meleed, log=" + run.log());
        assertEquals("minecraft:zombie", run.attackTargets().get(0));
        assertEquals(0, run.rangedShots(), "no arrow may be released at close range");
    }

    @Test
    void nonTargetZombieInsideSixAlsoForbidsTheBow() {
        CombatSpec creeperOnly = new CombatSpec(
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
                CombatSpec.LOADOUT_AUTO);
        CombatArena.Run run = CombatArena.run(
                "close-bow-nontarget-zombie",
                creeperOnly,
                List.of(
                        CombatArena.MobSpec.creeper(0.0, 20.0),
                        CombatArena.MobSpec.zombie(0.0, 5.5, 0.0F)),
                60,
                20.0F,
                mixInventory());
        print(run);
        assertNotNull(run.facts().get(0));
        assertEquals("minecraft:creeper", run.facts().get(0).targetType(),
                "the creeper stays primary; the zombie is not targetable, log=" + run.log());
        assertTrue(
                run.facts().stream()
                        .filter(fact -> fact.nearestHostileDistance() <= 6.0)
                        .noneMatch(CombatCloseBowDiagnosisTest::usingRanged),
                "a non-target close zombie must still forbid the bow, log=" + run.log());
        assertEquals(0, run.rangedShots(), "no arrow while the close zombie is present");
    }
}
