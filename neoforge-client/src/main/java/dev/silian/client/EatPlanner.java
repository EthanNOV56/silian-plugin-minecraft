package dev.silian.client;

/** Pure hotbar food selection. */
final class EatPlanner {
    record Choice(int slot, String id, int nutrition, float saturation) {}

    private EatPlanner() {}

    static Choice choose(
            InventorySnapshot inventory, int food, float health, Integer requestedSlot, String requestedItem) {
        if (inventory == null) {
            return null;
        }
        if (requestedSlot != null || requestedItem != null) {
            if (requestedSlot != null) {
                int slot = requestedSlot;
                if (slot < 0 || slot > 8) {
                    return null;
                }
                InventorySlot candidate = inventory.slot(slot);
                if (candidate.isEmpty() || !candidate.edible()) {
                    return null;
                }
                if (requestedItem != null && !requestedItem.equals(candidate.id())) {
                    return null;
                }
                return new Choice(slot, candidate.id(), candidate.nutrition(), candidate.saturation());
            }
            for (InventorySlot slot : inventory.inventory()) {
                if (slot != null
                        && slot.slot() >= 0
                        && slot.slot() <= 8
                        && !slot.isEmpty()
                        && slot.edible()
                        && requestedItem.equals(slot.id())) {
                    return new Choice(slot.slot(), slot.id(), slot.nutrition(), slot.saturation());
                }
            }
            return null;
        }
        Choice best = null;
        for (InventorySlot slot : inventory.inventory()) {
            if (slot == null
                    || slot.slot() < 0
                    || slot.slot() > 8
                    || slot.isEmpty()
                    || !slot.edible()) {
                continue;
            }
            if (isGolden(slot.id()) && health > 6.0F) {
                continue;
            }
            if (best == null
                    || slot.nutrition() > best.nutrition()
                    || (slot.nutrition() == best.nutrition()
                            && slot.saturation() > best.saturation())
                    || (slot.nutrition() == best.nutrition()
                            && slot.saturation() == best.saturation()
                            && slot.slot() < best.slot())) {
                best = new Choice(slot.slot(), slot.id(), slot.nutrition(), slot.saturation());
            }
        }
        return best;
    }

    private static boolean isGolden(String id) {
        return id != null && id.contains("golden_apple");
    }
}
