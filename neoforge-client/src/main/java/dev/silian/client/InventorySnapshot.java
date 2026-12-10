package dev.silian.client;

import java.util.List;

/**
 * Immutable player inventory snapshot used by pure inventory/equip logic.
 * Inventory slots use the player inventory index: 0..8 hotbar, 9..35 main.
 */
record InventorySnapshot(
        int selectedSlot,
        List<InventorySlot> inventory,
        List<InventorySlot> offhand,
        List<InventorySlot> armor) {
    InventorySnapshot {
        inventory = List.copyOf(inventory);
        offhand = List.copyOf(offhand);
        armor = List.copyOf(armor);
    }

    static InventorySnapshot of(int selectedSlot, List<InventorySlot> inventory) {
        return new InventorySnapshot(selectedSlot, inventory, List.of(), List.of());
    }

    int freeSlots() {
        int free = 0;
        for (InventorySlot slot : inventory) {
            if (slot.isEmpty()) {
                free++;
            }
        }
        return free;
    }

    InventorySlot hotbarSlot(int index) {
        return slot(index);
    }

    /** Looks up a slot in the inventory-index space (0-8 hotbar, 9-35 main, 36-39 armor, 40 offhand). */
    InventorySlot slot(int index) {
        for (InventorySlot slot : inventory) {
            if (slot.slot() == index) {
                return slot;
            }
        }
        for (InventorySlot slot : armor) {
            if (slot.slot() == index) {
                return slot;
            }
        }
        for (InventorySlot slot : offhand) {
            if (slot.slot() == index) {
                return slot;
            }
        }
        return InventorySlot.empty(index);
    }
}
