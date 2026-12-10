package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class ElytraEquipPlannerTest {
    @Test
    void emptyChestNeedsTwoClicksFromMainInventory() {
        InventorySnapshot snapshot = snapshot(
                List.of(ElytraFixtures.elytraSlot(10, 300)), List.of());
        ElytraEquipPlanner.Plan plan = ElytraEquipPlanner.plan(snapshot);
        assertTrue(plan.success());
        assertFalse(plan.alreadyEquipped());
        assertEquals(10, plan.sourceSlot());
        assertEquals(List.of(10, InventoryMenuSlots.menuSlot(ElytraEquipment.CHEST_SLOT)), plan.clicks());
    }

    @Test
    void occupiedChestSwapsTheOldItemBackIntoTheSourceSlot() {
        InventorySnapshot snapshot = snapshot(
                List.of(ElytraFixtures.elytraSlot(10, 300)),
                List.of(ElytraFixtures.inventorySlot(
                        38, "minecraft:diamond_chestplate", 1, 528, 10)));
        ElytraEquipPlanner.Plan plan = ElytraEquipPlanner.plan(snapshot);
        assertEquals(10, plan.sourceSlot());
        assertEquals(List.of(10, 6, 10), plan.clicks());
    }

    @Test
    void hotbarAndOffhandSourcesUseTheSharedMenuMapping() {
        ElytraEquipPlanner.Plan hotbar = ElytraEquipPlanner.plan(
                snapshot(List.of(ElytraFixtures.elytraSlot(3, 300)), List.of()));
        assertEquals(List.of(36 + 3, 6), hotbar.clicks());

        InventorySnapshot offhand = new InventorySnapshot(
                0,
                List.of(),
                List.of(ElytraFixtures.elytraSlot(40, 300)),
                List.of());
        ElytraEquipPlanner.Plan plan = ElytraEquipPlanner.plan(offhand);
        assertEquals(40, plan.sourceSlot());
        assertEquals(List.of(InventoryMenuSlots.MENU_OFFHAND, 6), plan.clicks());
    }

    @Test
    void alreadyEquippedBestElytraIsANoOp() {
        InventorySnapshot snapshot = snapshot(
                List.of(), List.of(ElytraFixtures.elytraSlot(38, 300)));
        ElytraEquipPlanner.Plan plan = ElytraEquipPlanner.plan(snapshot);
        assertTrue(plan.success());
        assertTrue(plan.alreadyEquipped());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void betterSpareReplacesAWornChestElytra() {
        InventorySnapshot snapshot = snapshot(
                List.of(ElytraFixtures.elytraSlot(20, 50), ElytraFixtures.elytraSlot(10, 300)),
                List.of(ElytraFixtures.elytraSlot(38, 100)));
        ElytraEquipPlanner.Plan plan = ElytraEquipPlanner.plan(snapshot);
        assertEquals(10, plan.sourceSlot(), "the highest remaining durability wins");
        assertEquals(List.of(10, 6, 10), plan.clicks());
    }

    @Test
    void equalChestElytraIsNotChurned() {
        InventorySnapshot snapshot = snapshot(
                List.of(ElytraFixtures.elytraSlot(10, 300)),
                List.of(ElytraFixtures.elytraSlot(38, 300)));
        assertTrue(ElytraEquipPlanner.plan(snapshot).alreadyEquipped());
    }

    @Test
    void missingElytraFailsClosed() {
        ElytraEquipPlanner.Plan plan = ElytraEquipPlanner.plan(snapshot(List.of(), List.of()));
        assertFalse(plan.success());
        assertEquals(ElytraPolicy.NO_ELYTRA, plan.error());
        assertEquals(-1, plan.sourceSlot());
    }

    @Test
    void onlyChestElytraCountsAsAlreadyEquippedEvenWhenDamaged() {
        InventorySnapshot snapshot = snapshot(
                List.of(), List.of(ElytraFixtures.elytraSlot(38, 2)));
        ElytraEquipPlanner.Plan plan = ElytraEquipPlanner.plan(snapshot);
        assertTrue(plan.alreadyEquipped());
    }

    private static InventorySnapshot snapshot(
            List<InventorySlot> inventory, List<InventorySlot> armor) {
        return new InventorySnapshot(0, inventory, List.of(), armor);
    }
}
