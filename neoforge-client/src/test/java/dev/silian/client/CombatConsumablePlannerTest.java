package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class CombatConsumablePlannerTest {
    @Test
    void goldenAppleIsChosenAtOrBelowItsThreshold() {
        InventorySnapshot inventory = CombatFixtures.inventory(
                0, Map.of(3, CombatConsumablePlanner.GOLDEN_APPLE));
        CombatConsumablePlanner.Choice choice = plan(inventory, Set.of(), 12.0F);
        assertNotNull(choice);
        assertEquals(3, choice.slot());
        assertEquals(CombatConsumablePlanner.GOLDEN_APPLE, choice.itemId());
        assertEquals(CombatConsumablePlanner.Kind.GOLDEN_APPLE, choice.kind());
    }

    @Test
    void regularGoldenAppleIsPreferredOverEnchanted() {
        InventorySnapshot inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        1, CombatConsumablePlanner.ENCHANTED_GOLDEN_APPLE,
                        5, CombatConsumablePlanner.GOLDEN_APPLE));
        CombatConsumablePlanner.Choice choice = plan(inventory, Set.of(), 6.0F);
        assertNotNull(choice);
        assertEquals(5, choice.slot());
    }

    @Test
    void enchantedGoldenAppleIsTheFallback() {
        InventorySnapshot inventory = CombatFixtures.inventory(
                0, Map.of(1, CombatConsumablePlanner.ENCHANTED_GOLDEN_APPLE));
        CombatConsumablePlanner.Choice choice = plan(inventory, Set.of(), 6.0F);
        assertNotNull(choice);
        assertEquals(CombatConsumablePlanner.ENCHANTED_GOLDEN_APPLE, choice.itemId());
    }

    @Test
    void beneficialPotionIsUsedOnlyWhenTheBodyVerifiedTheExactSlot() {
        InventorySnapshot inventory = CombatFixtures.inventory(
                0, Map.of(2, CombatConsumablePlanner.POTION));
        CombatConsumablePlanner.Choice choice = plan(inventory, Set.of(2), 8.0F);
        assertNotNull(choice);
        assertEquals(CombatConsumablePlanner.Kind.POTION, choice.kind());
        assertNull(plan(inventory, Set.of(), 8.0F), "unverified potion must never be used");
        assertNull(plan(inventory, Set.of(4), 8.0F), "another slot's verification is not reused");
    }

    @Test
    void splashAndLingeringPotionsAreNeverAutoUsed() {
        for (String id : new String[] {
            "minecraft:splash_potion", "minecraft:lingering_potion", "mod:weird_potion"
        }) {
            InventorySnapshot inventory = CombatFixtures.inventory(0, Map.of(2, id));
            assertNull(plan(inventory, Set.of(2), 4.0F), id);
        }
    }

    @Test
    void potionsAreOnlyReadFromTheHotbar() {
        InventorySnapshot inventory = CombatFixtures.inventory(
                0, Map.of(20, CombatConsumablePlanner.POTION));
        assertNull(plan(inventory, Set.of(20), 4.0F));
    }

    @Test
    void unsafeWindowOrBusyUseChannelSuppressesEverything() {
        InventorySnapshot inventory = CombatFixtures.inventory(
                0, Map.of(3, CombatConsumablePlanner.GOLDEN_APPLE));
        assertNull(CombatConsumablePlanner.plan(
                true, true, inventory, Set.of(), 10.0F, 12, 8, false, true));
        assertNull(CombatConsumablePlanner.plan(
                true, true, inventory, Set.of(), 10.0F, 12, 8, true, false));
    }

    @Test
    void healthAboveBothThresholdsDoesNothing() {
        InventorySnapshot inventory = CombatFixtures.inventory(
                0, Map.of(3, CombatConsumablePlanner.GOLDEN_APPLE));
        assertNull(plan(inventory, Set.of(), 16.0F));
    }

    @Test
    void disabledGatesLeaveTheItemAlone() {
        InventorySnapshot inventory = CombatFixtures.inventory(
                0, Map.of(3, CombatConsumablePlanner.GOLDEN_APPLE));
        assertNull(CombatConsumablePlanner.plan(
                false, false, inventory, Set.of(), 2.0F, 20, 20, true, true));
    }

    private static CombatConsumablePlanner.Choice plan(
            InventorySnapshot inventory, Set<Integer> potionSlots, float health) {
        return CombatConsumablePlanner.plan(
                true, true, inventory, potionSlots, health, 12, 8, true, true);
    }
}
