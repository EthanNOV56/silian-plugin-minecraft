package dev.silian.client;

/**
 * One slot of an open vanilla container menu, mirroring prismarine-windows'
 * window slot facts (menu slot index, containing section, item, stack size) and
 * prismarine-item durability/food facts.
 *
 * <p>{@code kind} is {@code container}, {@code result}, {@code inventory},
 * {@code hotbar}, {@code armor} or {@code offhand}. {@code containerIndex} is
 * the player-inventory index for player sections and the block-container slot
 * index otherwise. {@code craftingResult} marks the 2x2/3x3 crafting result
 * (vanilla {@code ResultSlot}) so the quick-move primitive can refuse it
 * without also blocking a furnace output slot.
 */
record ContainerSlot(
        int menuSlot,
        String kind,
        int containerIndex,
        String id,
        int count,
        int maxStackSize,
        int maxDamage,
        int damage,
        boolean edible,
        int nutrition,
        float saturation,
        boolean mayPickup,
        boolean craftingResult) {

    static ContainerSlot empty(int menuSlot, String kind, int containerIndex) {
        return new ContainerSlot(
                menuSlot, kind, containerIndex, null, 0, 0, 0, 0, false, 0, 0.0F, false, false);
    }

    boolean isEmpty() {
        return id == null || count <= 0;
    }

    /** Empty-slot capacity uses vanilla's default 64 when the slot reports none. */
    int freeCapacity() {
        int max = maxStackSize > 0 ? maxStackSize : 64;
        if (isEmpty()) {
            return max;
        }
        return Math.max(0, max - count);
    }

    boolean playerSlot() {
        return "inventory".equals(kind) || "hotbar".equals(kind);
    }

    boolean containerSlot() {
        return "container".equals(kind) || "result".equals(kind);
    }

    ItemDetail detail() {
        if (isEmpty()) {
            return ItemDetail.empty();
        }
        ItemDetail.Durability durability = maxDamage > 0
                ? new ItemDetail.Durability(
                        maxDamage,
                        Math.min(damage, maxDamage),
                        Math.max(0, maxDamage - damage),
                        Math.max(0.0, Math.min(1.0, (double) (maxDamage - damage) / (double) maxDamage)))
                : null;
        ItemDetail.Food food = edible ? new ItemDetail.Food(nutrition, saturation) : null;
        return new ItemDetail(id, count, Math.max(1, maxStackSize), durability, food);
    }
}
