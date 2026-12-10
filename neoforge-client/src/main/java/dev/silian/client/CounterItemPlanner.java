package dev.silian.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure hotbar fallback for a single empty-hand retaliation when every hotbar
 * slot is occupied. It only reads the inventory snapshot and returns normal
 * InventoryMenu PICKUP clicks; the caller performs them and restores the exact
 * reverse clicks after the attack.
 *
 * <p>Ordering is by the real main-hand ATTACK_DAMAGE modifier, low to high;
 * items with no modifier (food, blocks, tools) therefore sort ahead of swords.
 * Slot order is the deterministic fallback when modifiers are unavailable.
 */
final class CounterItemPlanner {
    private CounterItemPlanner() {}

    record Plan(
            int attackSlot,
            boolean emptyHand,
            List<Integer> preClicks,
            List<Integer> postClicks,
            String error) {
        Plan {
            preClicks = List.copyOf(preClicks);
            postClicks = List.copyOf(postClicks);
        }

        static Plan failure(String error) {
            return new Plan(-1, false, List.of(), List.of(), error);
        }

        boolean success() {
            return error == null;
        }
    }

    static Plan plan(InventorySnapshot inventory) {
        if (inventory == null || inventory.inventory() == null) {
            return Plan.failure("inventory_unavailable");
        }
        for (int hotbar = 0; hotbar <= 8; hotbar++) {
            if (inventory.hotbarSlot(hotbar).isEmpty()) {
                return new Plan(hotbar, true, List.of(), List.of(), null);
            }
        }
        int bag = firstEmptyBagSlot(inventory);
        if (bag >= 0) {
            InventorySlot source = lowestInRange(inventory, 0, 8);
            if (source == null) {
                return Plan.failure("no_item");
            }
            int sourceMenu = EquipPlanner.inventorySlotToMenuSlot(source.slot());
            int bagMenu = EquipPlanner.inventorySlotToMenuSlot(bag);
            return new Plan(
                    source.slot(),
                    true,
                    List.of(sourceMenu, bagMenu),
                    List.of(bagMenu, sourceMenu),
                    null);
        }
        InventorySlot source = lowestInRange(inventory, 0, 35);
        if (source == null) {
            return Plan.failure("no_item");
        }
        if (source.slot() <= 8) {
            return new Plan(source.slot(), false, List.of(), List.of(), null);
        }
        int target = inventory.selectedSlot();
        if (target < 0 || target > 8) {
            target = 0;
        }
        int targetMenu = EquipPlanner.inventorySlotToMenuSlot(target);
        int sourceMenu = EquipPlanner.inventorySlotToMenuSlot(source.slot());
        return new Plan(
                target,
                false,
                List.of(targetMenu, sourceMenu, targetMenu),
                List.of(targetMenu, sourceMenu, targetMenu),
                null);
    }

    private static int firstEmptyBagSlot(InventorySnapshot inventory) {
        for (int slot = 9; slot < 36; slot++) {
            if (inventory.slot(slot).isEmpty()) {
                return slot;
            }
        }
        return -1;
    }

    private static InventorySlot lowestInRange(
            InventorySnapshot inventory, int from, int to) {
        InventorySlot best = null;
        for (int slot = from; slot <= to; slot++) {
            InventorySlot candidate = inventory.slot(slot);
            if (candidate.isEmpty()) {
                continue;
            }
            double damage = candidate.attackDamage();
            if (best == null
                    || damage < best.attackDamage()
                    || (damage == best.attackDamage() && candidate.slot() < best.slot())) {
                best = candidate;
            }
        }
        return best;
    }
}
