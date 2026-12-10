package dev.silian.client;

import java.util.List;

/**
 * Immutable snapshot of the currently open container window. This is the L2
 * equivalent of mineflayer's {@code bot.currentWindow}: id/type/title, indexed
 * slots including the player inventory section, and the carried (cursor) item.
 */
record ContainerSnapshot(
        int containerId,
        String type,
        String title,
        List<ContainerSlot> slots,
        ContainerSlot cursor,
        NavPlayerState player) {
    ContainerSnapshot {
        slots = List.copyOf(slots);
        if (cursor == null) {
            cursor = ContainerSlot.empty(-1, "cursor", -1);
        }
    }

    ContainerSlot slot(int menuSlot) {
        if (menuSlot >= 0 && menuSlot < slots.size()) {
            return slots.get(menuSlot);
        }
        return ContainerSlot.empty(menuSlot, "unknown", -1);
    }

    boolean cursorEmpty() {
        return cursor.isEmpty();
    }

    List<ContainerSlot> containerSlots() {
        return slots.stream().filter(ContainerSlot::containerSlot).toList();
    }

    List<ContainerSlot> playerSlots() {
        return slots.stream().filter(ContainerSlot::playerSlot).toList();
    }
}
