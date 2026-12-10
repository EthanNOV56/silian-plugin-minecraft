package dev.silian.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure normal-PICKUP click plan that moves one hotbar/main stack into an
 * arbitrary {@code InventoryMenu} target slot (offhand or an armour slot).
 *
 * <p>This is the single C2 implementation of the swap geometry; the offhand
 * shield plan and the auto-totem/auto-armour plans all delegate here instead
 * of copying the click sequence:
 *
 * <ul>
 *   <li><b>Target empty</b>: click the source menu slot, then the target. The
 *       source is now empty and the cursor is empty.</li>
 *   <li><b>Target occupied</b>: click the source, the target (swaps the held
 *       stack with the target), then the source again to put the old target
 *       item back. No stack is dropped or duplicated.</li>
 * </ul>
 *
 * <p>All clicks are ordinary {@code ClickType.PICKUP} left clicks; the caller
 * executes at most one per client tick and retries on failure. The plan assumes
 * an empty cursor and does not model server stack-size changes: the controller
 * re-reads the inventory afterwards and fails closed when the expected item is
 * not where the plan intended.
 */
final class CombatItemSwapPlanner {
    static final String SOURCE_EMPTY = "source_empty";
    static final String INVALID_SLOT = "invalid_slot";
    static final String INVALID_TARGET = "invalid_target";

    private CombatItemSwapPlanner() {}

    record Plan(List<Integer> clicks, int sourceSlot, int targetMenuSlot, String error) {
        Plan {
            clicks = List.copyOf(clicks);
        }

        static Plan failure(int sourceSlot, int targetMenuSlot, String error) {
            return new Plan(List.of(), sourceSlot, targetMenuSlot, error);
        }

        boolean success() {
            return error == null;
        }
    }

    /**
     * @param snapshot current inventory
     * @param sourceSlot player inventory index 0..35
     * @param targetMenuSlot target {@code InventoryMenu} slot (45 offhand or
     *     5..8 armour)
     * @param targetOccupied whether the target slot currently holds a stack
     */
    static Plan plan(
            InventorySnapshot snapshot, int sourceSlot, int targetMenuSlot, boolean targetOccupied) {
        if (!InventoryMenuSlots.isHotbarSlot(sourceSlot)
                && (sourceSlot < InventoryMenuSlots.PLAYER_MAIN_START
                        || sourceSlot > InventoryMenuSlots.PLAYER_MAIN_END)) {
            return Plan.failure(sourceSlot, targetMenuSlot, INVALID_SLOT);
        }
        if (targetMenuSlot != InventoryMenuSlots.MENU_OFFHAND
                && (targetMenuSlot < InventoryMenuSlots.MENU_ARMOR_START
                        || targetMenuSlot > InventoryMenuSlots.MENU_ARMOR_END)) {
            return Plan.failure(sourceSlot, targetMenuSlot, INVALID_TARGET);
        }
        if (snapshot == null || snapshot.slot(sourceSlot).isEmpty()) {
            return Plan.failure(sourceSlot, targetMenuSlot, SOURCE_EMPTY);
        }
        int sourceMenuSlot = InventoryMenuSlots.hotbarOrMainMenuSlot(sourceSlot);
        List<Integer> clicks = new ArrayList<>(3);
        clicks.add(sourceMenuSlot);
        clicks.add(targetMenuSlot);
        if (targetOccupied) {
            // The target now holds the cursor stack's previous content; return
            // it to the source slot that the first click emptied.
            clicks.add(sourceMenuSlot);
        }
        return new Plan(clicks, sourceSlot, targetMenuSlot, null);
    }
}
