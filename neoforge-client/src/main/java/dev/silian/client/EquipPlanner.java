package dev.silian.client;

import java.util.List;

/** Pure hotbar/inventory placement plan for /v1/equip. */
final class EquipPlanner {
    static final String ITEM_NOT_FOUND = "item_not_found";
    static final String HOTBAR_FULL = "hotbar_full";

    private EquipPlanner() {}

    static Plan plan(InventorySnapshot snapshot, String itemId) {
        if (snapshot == null || itemId == null || itemId.isEmpty()) {
            return Plan.failure(ITEM_NOT_FOUND);
        }
        int hotbar = find(snapshot, itemId, 0, 9);
        if (hotbar >= 0) {
            return new Plan(List.of(), hotbar, null);
        }
        int inventory = find(snapshot, itemId, 9, 36);
        if (inventory < 0) {
            return Plan.failure(ITEM_NOT_FOUND);
        }
        int target = firstEmptyHotbar(snapshot);
        if (target < 0) {
            target = snapshot.selectedSlot();
        }
        if (target < 0 || target > 8) {
            return Plan.failure(HOTBAR_FULL);
        }
        return new Plan(List.of(inventorySlotToMenuSlot(inventory), inventorySlotToMenuSlot(target)), target, null);
    }

    static int inventorySlotToMenuSlot(int inventoryIndex) {
        // One authoritative mapping shared with the C2 combat inventory plans;
        // this E1 planner still rejects armor/offhand (36..40) because it only
        // moves hotbar/main stacks.
        return InventoryMenuSlots.hotbarOrMainMenuSlot(inventoryIndex);
    }

    private static int find(InventorySnapshot snapshot, String itemId, int from, int to) {
        for (InventorySlot slot : snapshot.inventory()) {
            if (slot.slot() >= from && slot.slot() < to
                    && !slot.isEmpty()
                    && itemId.equals(slot.id())) {
                return slot.slot();
            }
        }
        return -1;
    }

    private static int firstEmptyHotbar(InventorySnapshot snapshot) {
        for (int index = 0; index < 9; index++) {
            if (snapshot.hotbarSlot(index).isEmpty()) {
                return index;
            }
        }
        return -1;
    }

    /** Clicks are InventoryMenu slot ids sent through normal PICKUP clicks. */
    record Plan(List<Integer> clicks, int hotbarSlot, String error) {
        Plan {
            clicks = List.copyOf(clicks);
        }

        static Plan failure(String error) {
            return new Plan(List.of(), -1, error);
        }

        boolean success() {
            return error == null;
        }
    }
}
