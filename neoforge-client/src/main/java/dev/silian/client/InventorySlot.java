package dev.silian.client;

/**
 * One inventory slot as read by the client-thread inventory body.
 *
 * <p>Slots use the vanilla player-inventory index: 0..8 hotbar, 9..35 main,
 * 36..39 armor (feet to head), 40 offhand. Item facts follow prismarine-item:
 * {@code maxStackSize} is {@code stackSize}, {@code maxDamage}/{@code damage}
 * are the durability pair used to derive {@code durabilityUsed}. Empty slots
 * carry zero/default values.
 */
record InventorySlot(
        int slot,
        String id,
        int count,
        boolean infiniteAmmo,
        boolean edible,
        int nutrition,
        float saturation,
        boolean crossbowCharged,
        double attackDamage,
        int maxStackSize,
        int maxDamage,
        int damage) {
    /** Shape before max-stack/durability facts were sampled. */
    InventorySlot(
            int slot,
            String id,
            int count,
            boolean infiniteAmmo,
            boolean edible,
            int nutrition,
            float saturation,
            boolean crossbowCharged,
            double attackDamage) {
        this(
                slot,
                id,
                count,
                infiniteAmmo,
                edible,
                nutrition,
                saturation,
                crossbowCharged,
                attackDamage,
                id == null || count <= 0 ? 0 : 64,
                0,
                0);
    }

    /** Historical shape without main-hand attack damage was sampled. */
    InventorySlot(
            int slot,
            String id,
            int count,
            boolean infiniteAmmo,
            boolean edible,
            int nutrition,
            float saturation,
            boolean crossbowCharged) {
        this(slot, id, count, infiniteAmmo, edible, nutrition, saturation, crossbowCharged, 0.0);
    }

    /** Historical shape without Infinity/food/charge facts. */
    InventorySlot(int slot, String id, int count) {
        this(slot, id, count, false, false, 0, 0.0F, false, 0.0);
    }

    /** Historical shape without food/charge facts. */
    InventorySlot(int slot, String id, int count, boolean infiniteAmmo) {
        this(slot, id, count, infiniteAmmo, false, 0, 0.0F, false, 0.0);
    }

    /** Historical shape before the crossbow charge fact was added. */
    InventorySlot(
            int slot,
            String id,
            int count,
            boolean infiniteAmmo,
            boolean edible,
            int nutrition,
            float saturation) {
        this(slot, id, count, infiniteAmmo, edible, nutrition, saturation, false, 0.0);
    }

    /** Historical bow shape carrying only the crossbow charge fact. */
    InventorySlot(
            int slot,
            String id,
            int count,
            boolean infiniteAmmo,
            boolean crossbowCharged) {
        this(slot, id, count, infiniteAmmo, false, 0, 0.0F, crossbowCharged, 0.0);
    }

    static InventorySlot empty(int slot) {
        return new InventorySlot(slot, null, 0, false, false, 0, 0.0F, false, 0.0, 0, 0, 0);
    }

    boolean isEmpty() {
        return id == null || count <= 0;
    }

    /** True when the item exposes vanilla durability (tools/armor/weapons). */
    boolean hasDurability() {
        return !isEmpty() && maxDamage > 0;
    }

    int remainingDurability() {
        return hasDurability() ? Math.max(0, maxDamage - damage) : 0;
    }

    /** Remaining fraction in [0, 1]; 0.0 for non-damageable/empty slots. */
    double durabilityRatio() {
        if (!hasDurability()) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, (double) (maxDamage - damage) / (double) maxDamage));
    }

    int freeCapacity() {
        if (isEmpty()) {
            return Math.max(0, maxStackSize);
        }
        return Math.max(0, maxStackSize - count);
    }
}
