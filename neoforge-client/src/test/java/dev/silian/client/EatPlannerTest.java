package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

final class EatPlannerTest {
    @Test
    void choosesHighestNutritionThenSaturation() {
        InventorySnapshot inventory = new InventorySnapshot(
                0,
                List.of(
                        CombatFixtures.foodSlot(0, "minecraft:apple", 4, 2.4F),
                        CombatFixtures.foodSlot(1, "minecraft:cooked_beef", 8, 12.8F),
                        CombatFixtures.foodSlot(2, "minecraft:bread", 5, 6.0F)),
                List.of(),
                List.of());
        EatPlanner.Choice choice = EatPlanner.choose(inventory, 10, 20.0F, null, null);
        assertEquals(1, choice.slot());
        assertEquals("minecraft:cooked_beef", choice.id());
    }

    @Test
    void avoidsGoldenAppleUnlessHealthIsLow() {
        InventorySnapshot inventory = new InventorySnapshot(
                0,
                List.of(
                        CombatFixtures.foodSlot(0, "minecraft:golden_apple", 4, 9.6F),
                        CombatFixtures.foodSlot(1, "minecraft:apple", 4, 2.4F)),
                List.of(),
                List.of());
        assertEquals(1, EatPlanner.choose(inventory, 10, 20.0F, null, null).slot());
        assertEquals(0, EatPlanner.choose(inventory, 10, 5.0F, null, null).slot());
    }

    @Test
    void explicitItemOrSlotAndNonFood() {
        InventorySnapshot inventory = new InventorySnapshot(
                0,
                List.of(
                        CombatFixtures.foodSlot(2, "minecraft:bread", 5, 6.0F),
                        new InventorySlot(3, "minecraft:iron_sword", 1)),
                List.of(),
                List.of());
        assertEquals(2, EatPlanner.choose(inventory, 10, 20.0F, null, "minecraft:bread").slot());
        assertNull(EatPlanner.choose(inventory, 10, 20.0F, 3, null));
        assertNull(EatPlanner.choose(inventory, 10, 20.0F, 0, "minecraft:bread"));
    }
}
