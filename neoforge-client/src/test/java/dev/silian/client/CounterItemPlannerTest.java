package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

final class CounterItemPlannerTest {
    @Test
    void anEmptyHotbarUsesFistsWithoutMovingAnything() {
        List<InventorySlot> slots = fullHotbar();
        slots.set(3, InventorySlot.empty(3));
        CounterItemPlanner.Plan plan = CounterItemPlanner.plan(snapshot(0, slots));
        assertTrue(plan.success());
        assertTrue(plan.emptyHand());
        assertEquals(3, plan.attackSlot());
        assertTrue(plan.preClicks().isEmpty());
        assertTrue(plan.postClicks().isEmpty());
    }

    @Test
    void aFullHotbarWithAnEmptyBagSlotMovesTheLowestDamageItemOut() {
        List<InventorySlot> slots = fullHotbar();
        slots.set(0, item(0, "minecraft:iron_sword", 3.0));
        slots.set(1, item(1, "minecraft:bread", 0.0));
        CounterItemPlanner.Plan plan = CounterItemPlanner.plan(snapshot(0, slots));
        assertTrue(plan.success());
        assertTrue(plan.emptyHand());
        assertEquals(1, plan.attackSlot());
        assertEquals(List.of(37, 9), plan.preClicks());
        assertEquals(List.of(9, 37), plan.postClicks());
    }

    @Test
    void aFullHotbarAndBagSwapsTheLowestDamageBackpackItemIntoTheSelectedSlot() {
        List<InventorySlot> slots = fullHotbar();
        slots.set(0, item(0, "minecraft:iron_sword", 3.0));
        for (int slot = 9; slot < 36; slot++) {
            slots.add(item(slot, "minecraft:stone", 0.0));
        }
        CounterItemPlanner.Plan plan = CounterItemPlanner.plan(snapshot(0, slots));
        assertTrue(plan.success());
        assertEquals(0, plan.attackSlot());
        assertEquals(List.of(36, 9, 36), plan.preClicks());
        assertEquals(List.of(36, 9, 36), plan.postClicks());
    }

    @Test
    void aLowestDamageHotbarItemIsUsedWithoutMovingTheBag() {
        List<InventorySlot> slots = fullHotbar();
        slots.set(0, item(0, "minecraft:iron_sword", 3.0));
        slots.set(4, item(4, "minecraft:stick", 0.0));
        for (int slot = 9; slot < 36; slot++) {
            slots.add(item(slot, "minecraft:stone", 0.0));
        }
        CounterItemPlanner.Plan plan = CounterItemPlanner.plan(snapshot(0, slots));
        assertTrue(plan.success());
        assertEquals(4, plan.attackSlot());
        assertTrue(plan.preClicks().isEmpty());
        assertTrue(plan.postClicks().isEmpty());
    }

    private static InventorySnapshot snapshot(int selected, List<InventorySlot> slots) {
        return new InventorySnapshot(selected, slots, List.of(), List.of());
    }

    private static List<InventorySlot> fullHotbar() {
        List<InventorySlot> slots = new ArrayList<>();
        for (int slot = 0; slot <= 8; slot++) {
            slots.add(item(slot, "minecraft:stone", 1.0));
        }
        return slots;
    }

    private static InventorySlot item(int slot, String id, double damage) {
        return new InventorySlot(slot, id, 1, false, false, 0, 0.0F, false, damage);
    }
}
