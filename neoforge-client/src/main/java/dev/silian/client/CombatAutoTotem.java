package dev.silian.client;

/**
 * Pure C2 auto-totem decision. It decides <em>whether</em> to move a
 * {@code minecraft:totem_of_undying} from the hotbar/main inventory into the
 * offhand; the actual click plan is the shared {@link CombatItemSwapPlanner}
 * and the controller executes at most one click per two ticks.
 *
 * <p>Shape informed by Meteor's {@code AutoTotem} smart mode (clean-room:
 * health threshold plus a "possible incoming reductions" check, a totem in the
 * offhand short-circuits, and no totem means no action) and LiquidBounce's
 * inventory priority idea (survival items outrank a held shield). Local
 * differences: the incoming-damage estimate comes from the C1a projectile
 * predictor and the current melee target swing, the swap is refused while the
 * player is actively using an item/shield or another subsystem owns the use
 * channel, and a bounded cooldown avoids click spam.
 *
 * <p>Only the exact vanilla totem id is accepted. Modded/unknown offhand items
 * are never touched.
 */
final class CombatAutoTotem {
    static final String TOTEM_ITEM = "minecraft:totem_of_undying";
    /** Ticks between completed/in-flight totem swaps; a click costs a tick. */
    static final int MIN_SWAP_INTERVAL_TICKS = 10;
    /** Hard cap on the configured health threshold (half a player bar). */
    static final int MAX_HEALTH_THRESHOLD = 20;

    private CombatAutoTotem() {}

    enum Action {
        NONE,
        SWAP
    }

    record Decision(Action action, int sourceSlot, String reason) {
        static final Decision NONE = new Decision(Action.NONE, -1, "none");

        Decision {
            action = action == null ? Action.NONE : action;
            reason = reason == null ? "none" : reason;
        }

        boolean swap() {
            return action == Action.SWAP;
        }
    }

    /**
     * @param enabled config gate
     * @param health current player health
     * @param threshold low-health swap threshold (1..20)
     * @param inventory current inventory (offhand and armour excluded as sources)
     * @param canSwap no active item/shield use, empty cursor, no other inventory plan
     * @param incomingDamageEstimate best conservative estimate of the next hit
     *     ({@code <= 0} when unknown)
     * @param ticksSinceLastSwap ticks since the last completed swap plan
     */
    static Decision decide(
            boolean enabled,
            float health,
            int threshold,
            InventorySnapshot inventory,
            boolean canSwap,
            double incomingDamageEstimate,
            int ticksSinceLastSwap) {
        if (!enabled) {
            return new Decision(Action.NONE, -1, "disabled");
        }
        if (inventory == null) {
            return new Decision(Action.NONE, -1, "inventory_unavailable");
        }
        InventorySlot offhand = inventory.slot(InventoryMenuSlots.PLAYER_OFFHAND);
        if (!offhand.isEmpty() && TOTEM_ITEM.equals(offhand.id())) {
            return new Decision(Action.NONE, -1, "already_offhand");
        }
        int source = CombatOffhandPlanner.findSource(inventory, TOTEM_ITEM);
        if (source < 0) {
            return new Decision(Action.NONE, -1, "no_totem");
        }
        float safeHealth = Float.isFinite(health) ? Math.max(0.0F, health) : 20.0F;
        int safeThreshold = Math.max(1, Math.min(MAX_HEALTH_THRESHOLD, threshold));
        boolean low = safeHealth <= safeThreshold;
        boolean lethal = Float.isFinite((float) incomingDamageEstimate)
                && incomingDamageEstimate > 0.0
                && incomingDamageEstimate >= safeHealth;
        if (!low && !lethal) {
            return new Decision(Action.NONE, -1, "not_threatened");
        }
        if (!canSwap) {
            return new Decision(Action.NONE, -1, "busy");
        }
        if (ticksSinceLastSwap >= 0
                && ticksSinceLastSwap < MIN_SWAP_INTERVAL_TICKS) {
            return new Decision(Action.NONE, -1, "cooldown");
        }
        return new Decision(Action.SWAP, source, lethal ? "lethal" : "low_health");
    }
}
