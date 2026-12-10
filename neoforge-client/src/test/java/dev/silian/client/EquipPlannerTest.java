package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class EquipPlannerTest {
    private static final String PICKAXE = "minecraft:stone_pickaxe";

    @Test
    void itemAlreadyInHotbarOnlySelectsThatSlot() {
        InventorySnapshot snapshot = snapshot(0, slot(2, PICKAXE, 1));
        EquipPlanner.Plan plan = EquipPlanner.plan(snapshot, PICKAXE);
        assertTrue(plan.success());
        assertEquals(2, plan.hotbarSlot());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void itemInMainMovesToFirstEmptyHotbarSlot() {
        InventorySnapshot snapshot = snapshot(0, slot(12, PICKAXE, 1), slot(1, "minecraft:coal", 4));
        EquipPlanner.Plan plan = EquipPlanner.plan(snapshot, PICKAXE);
        assertTrue(plan.success());
        assertEquals(0, plan.hotbarSlot());
        // Inventory index 12 maps to InventoryMenu slot 12; hotbar 0 maps to 36.
        assertEquals(List.of(12, 36), plan.clicks());
    }

    @Test
    void fullHotbarSwapsWithSelectedSlot() {
        InventorySnapshot snapshot = snapshot(
                4,
                slot(0, "minecraft:coal", 4),
                slot(1, "minecraft:torch", 2),
                slot(2, "minecraft:dirt", 1),
                slot(3, "minecraft:cobblestone", 1),
                slot(4, "minecraft:bread", 3),
                slot(5, "minecraft:oak_log", 1),
                slot(6, "minecraft:stick", 1),
                slot(7, "minecraft:iron_ingot", 1),
                slot(8, "minecraft:apple", 1),
                slot(20, PICKAXE, 1));
        EquipPlanner.Plan plan = EquipPlanner.plan(snapshot, PICKAXE);
        assertTrue(plan.success());
        assertEquals(4, plan.hotbarSlot());
        assertEquals(List.of(20, 40), plan.clicks());
    }

    @Test
    void missingItemFailsExplicitly() {
        EquipPlanner.Plan plan = EquipPlanner.plan(snapshot(0), PICKAXE);
        assertFalse(plan.success());
        assertEquals(EquipPlanner.ITEM_NOT_FOUND, plan.error());
        assertEquals(-1, plan.hotbarSlot());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void malformedSelectedSlotFailsAsHotbarFull() {
        InventorySnapshot snapshot = snapshot(
                9,
                slot(0, "minecraft:coal", 4),
                slot(1, "minecraft:torch", 2),
                slot(2, "minecraft:dirt", 1),
                slot(3, "minecraft:cobblestone", 1),
                slot(4, "minecraft:bread", 3),
                slot(5, "minecraft:oak_log", 1),
                slot(6, "minecraft:stick", 1),
                slot(7, "minecraft:iron_ingot", 1),
                slot(8, "minecraft:apple", 1),
                slot(20, PICKAXE, 1));
        EquipPlanner.Plan plan = EquipPlanner.plan(snapshot, PICKAXE);
        assertFalse(plan.success());
        assertEquals(EquipPlanner.HOTBAR_FULL, plan.error());
    }

    @Test
    void menuSlotMappingCoversHotbarMainAndRejectsOthers() {
        assertEquals(36, EquipPlanner.inventorySlotToMenuSlot(0));
        assertEquals(44, EquipPlanner.inventorySlotToMenuSlot(8));
        assertEquals(9, EquipPlanner.inventorySlotToMenuSlot(9));
        assertEquals(35, EquipPlanner.inventorySlotToMenuSlot(35));
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> EquipPlanner.inventorySlotToMenuSlot(36));
    }

    private static InventorySnapshot snapshot(int selected, InventorySlot... extra) {
        List<InventorySlot> inventory = InventoryStatusTest.emptyInventory();
        for (InventorySlot slot : extra) {
            inventory.set(slot.slot(), slot);
        }
        return new InventorySnapshot(selected, inventory, List.of(), List.of());
    }

    private static InventorySlot slot(int index, String id, int count) {
        return new InventorySlot(index, id, count);
    }
}
