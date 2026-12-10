package dev.silian.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure chest-slot equip planner for E7. It reuses the E1
 * {@link InventoryMenuSlots} mapping and the normal PICKUP click path: pick up
 * the chosen elytra, drop it into the chest armour slot (vanilla swaps the old
 * chest stack onto the cursor) and put the old chest stack back into the
 * source slot. An empty chest needs two clicks; an occupied chest needs three.
 * No item is moved with a hand-written packet.
 *
 * <p>Selection is limited to the inventory, hotbar and offhand. When more than
 * one elytra exists the one with the most remaining durability wins (lowest
 * slot on a tie); a chest elytra that is already at least as good as every
 * spare makes the operation a no-op instead of churning clicks. A damaged
 * elytra is still equipable: {@link ElytraPolicy#takeoffReason} refuses the
 * automatic takeoff, so L1 can equip and then decide.
 */
final class ElytraEquipPlanner {
    private ElytraEquipPlanner() {}

    static Plan plan(InventorySnapshot snapshot) {
        if (snapshot == null) {
            return Plan.failure(ElytraPolicy.NO_ELYTRA);
        }
        InventorySlot chest = snapshot.slot(ElytraEquipment.CHEST_SLOT);
        int chestRemaining = remaining(chest);
        int bestSlot = -1;
        int bestRemaining = -1;
        List<InventorySlot> candidates = new ArrayList<>();
        candidates.addAll(snapshot.inventory());
        candidates.addAll(snapshot.offhand());
        for (InventorySlot slot : candidates) {
            if (!ElytraEquipment.ELYTRA_ID.equals(slot.id()) || slot.count() <= 0) {
                continue;
            }
            int remaining = remaining(slot);
            if (remaining > bestRemaining
                    || (remaining == bestRemaining && (bestSlot < 0 || slot.slot() < bestSlot))) {
                bestRemaining = remaining;
                bestSlot = slot.slot();
            }
        }
        boolean chestElytra = ElytraEquipment.ELYTRA_ID.equals(chest.id());
        if (chestElytra && bestSlot < 0) {
            return Plan.already(ElytraEquipment.CHEST_SLOT);
        }
        if (chestElytra && chestRemaining >= bestRemaining) {
            return Plan.already(ElytraEquipment.CHEST_SLOT);
        }
        if (bestSlot < 0) {
            return Plan.failure(ElytraPolicy.NO_ELYTRA);
        }
        List<Integer> clicks = new ArrayList<>(3);
        clicks.add(menuSlot(bestSlot));
        clicks.add(menuSlot(ElytraEquipment.CHEST_SLOT));
        if (!chest.isEmpty()) {
            clicks.add(menuSlot(bestSlot));
        }
        return new Plan(List.copyOf(clicks), bestSlot, null);
    }

    private static int menuSlot(int playerSlot) {
        return InventoryMenuSlots.menuSlot(playerSlot);
    }

    private static int remaining(InventorySlot slot) {
        if (slot == null || slot.maxDamage() <= 0) {
            return 0;
        }
        return Math.max(0, slot.maxDamage() - slot.damage());
    }

    /**
     * {@code clicks} are {@code InventoryMenu} slot ids (not player inventory
     * ids). {@code sourceSlot} is the chosen player inventory index.
     */
    record Plan(List<Integer> clicks, int sourceSlot, String error) {
        Plan {
            clicks = clicks == null ? List.of() : List.copyOf(clicks);
        }

        static Plan already(int sourceSlot) {
            return new Plan(List.of(), sourceSlot, null);
        }

        static Plan failure(String error) {
            return new Plan(List.of(), -1, error);
        }

        boolean success() {
            return error == null;
        }

        boolean alreadyEquipped() {
            return success() && clicks.isEmpty();
        }
    }
}
