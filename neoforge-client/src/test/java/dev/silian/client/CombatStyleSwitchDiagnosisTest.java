package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Deterministic reproduction of the mix-loadout stale-RANGED live run. */
final class CombatStyleSwitchDiagnosisTest {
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
        System.out.println(String.format(
                Locale.ROOT,
                "%s state=%s style=%s weapon=%s target=%s attacks=%d ranged=%d useItems=%d "
                        + "slot=%d using=%s health=%.1f",
                run.name(),
                run.status().state(),
                run.status().style(),
                run.status().weapon(),
                run.status().targetType(),
                run.attacks(),
                run.rangedShots(),
                run.useItems(),
                run.selectedSlot(),
                run.usingItem(),
                run.status().health()));
        int printed = 0;
        for (CombatController.TickFacts fact : run.facts()) {
            if (fact.tick() % 4 == 0 && printed++ < 30) {
                System.out.println(String.format(
                        Locale.ROOT,
                        "t=%d target=%s d=%.2f style=%s wpn=%d sel=%d using=%s win=%s",
                        fact.tick(),
                        fact.targetType(),
                        fact.distance(),
                        fact.style(),
                        fact.weaponSlot(),
                        fact.selectedSlot(),
                        fact.usingItem(),
                        fact.attackWindow()));
            }
        }
    }

    private static CombatController.TickFacts first(
            CombatArena.Run run, String targetType, CombatPvpPolicy.Style style) {
        for (CombatController.TickFacts fact : run.facts()) {
            if (targetType.equals(fact.targetType()) && fact.style() == style) {
                return fact;
            }
        }
        return null;
    }

    @Test
    void skeletonTwentyZombieFourMixUsesMeleeOnTheNearThreat() {
        CombatArena.Run run = CombatArena.run(
                "style-s20-z4",
                spec(),
                List.of(
                        CombatArena.MobSpec.skeleton(0.0, 20.0),
                        CombatArena.MobSpec.zombie(0.0, 4.0)),
                220,
                20.0F,
                mixInventory());
        print(run);
        CombatController.TickFacts melee = first(
                run, "minecraft:zombie", CombatPvpPolicy.Style.MELEE);
        assertNotNull(melee, "near zombie must be a melee target, log=" + run.log());
        assertTrue(melee.tick() <= 4, "first melee fact tick=" + melee.tick());
        assertTrue(run.attacks() >= 5, "melee attacks=" + run.attacks() + " log=" + run.log());
        assertEquals(
                "minecraft:zombie",
                run.attackTargets().get(0),
                "the first melee attack must be the zombie, targets=" + run.attackTargets());
        assertEquals(0, run.rangedShots(), "no stale bow against the near zombie");
        // Transition: zombie phase, then the skeleton becomes the target.
        boolean sawZombie = false;
        boolean skeletonAfter = false;
        for (CombatController.TickFacts fact : run.facts()) {
            if ("minecraft:zombie".equals(fact.targetType())) {
                sawZombie = true;
            } else if (sawZombie && "minecraft:skeleton".equals(fact.targetType())) {
                skeletonAfter = true;
                break;
            }
        }
        assertTrue(sawZombie, "zombie target missing");
        assertTrue(skeletonAfter, "skeleton target must return after the zombie, log=" + run.log());
    }

    @Test
    void skeletonOnlyMixUsesTheBow() {
        CombatArena.Run run = CombatArena.run(
                "style-skeleton-only",
                spec(),
                List.of(CombatArena.MobSpec.skeleton(0.0, 20.0)),
                80,
                20.0F,
                mixInventory());
        print(run);
        assertTrue(
                run.facts().stream()
                        .anyMatch(fact -> fact.style() == CombatPvpPolicy.Style.RANGED
                                && fact.usingItem()),
                "far skeleton must start a bow draw, log=" + run.log());
        assertTrue(run.useItems() > 0, "bow use expected");
    }

    @Test
    void nearZombieOnlyNeverStartsTheBow() {
        CombatArena.Run run = CombatArena.run(
                "style-zombie-near",
                spec(),
                List.of(CombatArena.MobSpec.zombie(0.0, 4.0)),
                80,
                20.0F,
                mixInventory());
        print(run);
        assertTrue(
                run.facts().stream()
                        .allMatch(fact -> fact.style() == CombatPvpPolicy.Style.MELEE),
                "a 4-block zombie must never enter RANGED, log=" + run.log());
        assertEquals(0, run.mainHandUseItems(), "must not start a bow use at close range");
        assertTrue(run.attacks() > 0, "must melee the zombie");
        assertEquals(0, run.selectedSlot(), "sword slot");
    }

    @Test
    void farZombieMayUseTheBow() {
        CombatArena.Run run = CombatArena.run(
                "style-zombie-far",
                spec(),
                List.of(CombatArena.MobSpec.zombie(0.0, 12.0)),
                60,
                20.0F,
                mixInventory());
        print(run);
        assertTrue(
                run.facts().stream()
                        .anyMatch(fact -> fact.style() == CombatPvpPolicy.Style.RANGED),
                "a 12-block zombie leaves enough draw budget, log=" + run.log());
        assertTrue(run.useItems() > 0, "bow use expected before it closes");
    }
}
