package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class CombatItemSwapPlannerTest {
    @Test
    void emptyOffhandPlansTwoNormalPickups() {
        InventorySnapshot snapshot =
                CombatFixtures.inventory(0, Map.of(4, "minecraft:totem_of_undying"));
        CombatItemSwapPlanner.Plan plan =
                CombatItemSwapPlanner.plan(snapshot, 4, InventoryMenuSlots.MENU_OFFHAND, false);
        assertTrue(plan.success());
        assertNull(plan.error());
        assertEquals(List.of(40, 45), plan.clicks());
    }

    @Test
    void occupiedTargetPlansThreeClickSwapWithoutDroppingItems() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(20, "minecraft:totem_of_undying"), "minecraft:shield");
        CombatItemSwapPlanner.Plan plan =
                CombatItemSwapPlanner.plan(snapshot, 20, InventoryMenuSlots.MENU_OFFHAND, true);
        assertTrue(plan.success());
        assertEquals(List.of(20, 45, 20), plan.clicks());
        assertEquals(3, plan.clicks().size());
    }

    @Test
    void armorTargetsUseTheArmorMenuSlot() {
        InventorySnapshot snapshot =
                CombatFixtures.inventory(0, Map.of(12, "minecraft:diamond_helmet"));
        CombatItemSwapPlanner.Plan plan =
                CombatItemSwapPlanner.plan(snapshot, 12, InventoryMenuSlots.menuSlot(39), false);
        assertTrue(plan.success());
        assertEquals(List.of(12, 5), plan.clicks());
    }

    @Test
    void emptySourceFailsClosed() {
        InventorySnapshot snapshot = CombatFixtures.inventory(0, Map.of());
        CombatItemSwapPlanner.Plan plan =
                CombatItemSwapPlanner.plan(snapshot, 4, InventoryMenuSlots.MENU_OFFHAND, false);
        assertFalse(plan.success());
        assertEquals(CombatItemSwapPlanner.SOURCE_EMPTY, plan.error());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void armorAndOffhandAreNotValidSources() {
        InventorySnapshot snapshot =
                CombatFixtures.inventory(0, Map.of(0, "minecraft:totem_of_undying"));
        assertFalse(
                CombatItemSwapPlanner.plan(snapshot, 36, InventoryMenuSlots.MENU_OFFHAND, false)
                        .success());
        assertFalse(
                CombatItemSwapPlanner.plan(snapshot, 40, InventoryMenuSlots.MENU_OFFHAND, false)
                        .success());
    }

    @Test
    void arbitraryMenuSlotsAreNotAcceptedAsTargets() {
        InventorySnapshot snapshot =
                CombatFixtures.inventory(0, Map.of(4, "minecraft:totem_of_undying"));
        CombatItemSwapPlanner.Plan plan =
                CombatItemSwapPlanner.plan(snapshot, 4, 20, false);
        assertFalse(plan.success());
        assertEquals(CombatItemSwapPlanner.INVALID_TARGET, plan.error());
    }

    @Test
    void nullSnapshotFailsClosed() {
        CombatItemSwapPlanner.Plan plan =
                CombatItemSwapPlanner.plan(null, 0, InventoryMenuSlots.MENU_OFFHAND, false);
        assertFalse(plan.success());
        assertEquals(CombatItemSwapPlanner.SOURCE_EMPTY, plan.error());
    }
}
