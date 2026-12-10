package dev.silian.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure offhand shield plan for the combat starting phase. Shields come from
 * inventory slots 0..35 only; armor (36..39) and the offhand itself are never
 * scanned as sources.
 *
 * <ul>
 *   <li>Offhand already holds a shield: ready, no clicks.
 *   <li>Empty offhand + a shield in inventory: two PICKUP clicks
 *       {@code [sourceMenu, 45]}.
 *   <li>Occupied non-shield offhand + a shield in inventory: three PICKUP
 *       clicks {@code [sourceMenu, 45, sourceMenu]}. The shield is picked up,
 *       swapped with the offhand item, and the previous offhand item is put
 *       back into the now-empty source slot; no item is lost or duplicated.
 * </ul>
 *
 * <p>The plan ends with the cursor empty (shields are not stackable). The
 * controller still verifies both the offhand and the cursor before reporting
 * {@code shield_ready}. Missing shields and an occupied offhand without a
 * spare shield both fail as {@link #SHIELD_MISSING}.
 *
 * <p>The click geometry itself lives in {@link CombatItemSwapPlanner}; this
 * class only resolves the shield source and target item. C2 auto-totem uses
 * the same shared swap planner for its offhand swap.
 */
final class CombatOffhandPlanner {
    static final int OFFHAND_MENU_SLOT = InventoryMenuSlots.MENU_OFFHAND;
    static final int OFFHAND_INVENTORY_SLOT = InventoryMenuSlots.PLAYER_OFFHAND;
    static final int MIN_INVENTORY_SLOT = 0;
    static final int MAX_INVENTORY_SLOT = 35;
    static final String SHIELD_ITEM = "minecraft:shield";
    static final String SHIELD_MISSING = "shield_missing";

    private CombatOffhandPlanner() {}

    record Plan(List<Integer> clicks, boolean shieldReady, String error) {
        Plan {
            clicks = List.copyOf(clicks);
        }

        static Plan ready() {
            return new Plan(List.of(), true, null);
        }

        static Plan failure(String error) {
            return new Plan(List.of(), false, error);
        }
    }

    static Plan plan(InventorySnapshot snapshot) {
        if (snapshot == null) {
            return Plan.failure(SHIELD_MISSING);
        }
        InventorySlot offhand = snapshot.slot(OFFHAND_INVENTORY_SLOT);
        boolean offhandOccupied = !offhand.isEmpty();
        if (offhandOccupied && SHIELD_ITEM.equals(offhand.id())) {
            return Plan.ready();
        }
        int source = findSource(snapshot, SHIELD_ITEM);
        if (source < 0) {
            // Covers both "no shield anywhere" and "offhand occupied without a
            // spare shield": combat degrades to shieldless instead of pretending
            // a swap is possible.
            return Plan.failure(SHIELD_MISSING);
        }
        CombatItemSwapPlanner.Plan swap =
                CombatItemSwapPlanner.plan(snapshot, source, OFFHAND_MENU_SLOT, offhandOccupied);
        if (!swap.success()) {
            return Plan.failure(SHIELD_MISSING);
        }
        return new Plan(swap.clicks(), false, null);
    }

    /** First inventory slot 0..35 holding {@code itemId}, or -1. */
    static int findSource(InventorySnapshot snapshot, String itemId) {
        if (snapshot == null || itemId == null || itemId.isBlank()) {
            return -1;
        }
        List<InventorySlot> candidates = new ArrayList<>(snapshot.inventory());
        for (InventorySlot slot : candidates) {
            if (slot == null
                    || slot.isEmpty()
                    || slot.slot() < MIN_INVENTORY_SLOT
                    || slot.slot() > MAX_INVENTORY_SLOT
                    || !itemId.equals(slot.id())) {
                continue;
            }
            return slot.slot();
        }
        return -1;
    }
}
