package dev.silian.client;

/** Pure action choice after a temporary-aggro decision. */
final class TemporaryAggroAction {
    enum Action {
        EMPTY_ATTACK,
        PENDING,
        DUEL,
        NONE
    }

    private TemporaryAggroAction() {}

    static int emptyHotbarSlot(InventorySnapshot inventory) {
        if (inventory == null) {
            return -1;
        }
        for (int slot = 0; slot <= 8; slot++) {
            if (inventory.hotbarSlot(slot).isEmpty()) {
                return slot;
            }
        }
        return -1;
    }

    static Action decide(
            TemporaryAggroTracker.Decision decision,
            boolean inReach,
            boolean hasLos,
            boolean charged,
            boolean emptySlotAvailable) {
        if (TemporaryAggroTracker.startsDuel(decision)) {
            return Action.DUEL;
        }
        if (!TemporaryAggroTracker.counters(decision)) {
            return Action.NONE;
        }
        return inReach && hasLos && charged && emptySlotAvailable
                ? Action.EMPTY_ATTACK
                : Action.PENDING;
    }
}
