package dev.silian.client;

/**
 * Pure bow/crossbow use state. The controller samples the player and calls
 * {@link CombatBody#useItem}, {@link CombatBody#holdUseKey} and
 * {@link CombatBody#releaseUsingItem}; this class only decides edges and never
 * touches Minecraft.
 *
 * <p>A pre-charged crossbow is a single quick shot: vanilla fires it on the use
 * edge without a 25-tick draw. Any other ranged choice uses the normal
 * draw/hold/release cycle (20 ticks bow, 25 ticks uncharged crossbow).
 */
final class CombatRanged {
    enum State {
        IDLE,
        EQUIP,
        DRAWING,
        QUICK_SHOT,
        RELEASE,
        COOLDOWN,
        UNAVAILABLE
    }

    record Observation(
            boolean combatEnabled,
            boolean wantRanged,
            boolean hasRanged,
            int ammo,
            int rangedSlot,
            int selectedSlot,
            boolean usingItem,
            String useItemId,
            int useTicks,
            int chargeTicks,
            double targetDistance,
            boolean targetBlocking,
            double projectileImpactTicks,
            boolean shieldRequested,
            int cooldownTicks,
            CombatLoadout.RangedChoice rangedChoice,
            boolean crossbowCharged) {
        Observation {
            ammo = Math.max(0, ammo);
            chargeTicks = Math.max(1, chargeTicks);
            cooldownTicks = Math.max(0, cooldownTicks);
            rangedChoice = rangedChoice == null
                    ? CombatLoadout.RangedChoice.NONE
                    : rangedChoice;
        }
    }

    record Decision(
            State next,
            boolean switchToRanged,
            boolean startUse,
            boolean holdUse,
            boolean release,
            boolean switchToMelee,
            boolean quickShot,
            String reason) {}

    static final double CLOSE_FALLBACK_DISTANCE = 6.0;

    private CombatRanged() {}

    static Decision decide(Observation observation) {
        if (observation == null
                || !observation.combatEnabled()
                || !observation.wantRanged()
                || !observation.hasRanged()
                || observation.ammo() <= 0
                || observation.shieldRequested()) {
            return melee(observation, "ranged_unavailable");
        }
        if (observation.targetBlocking()
                || observation.targetDistance() < CLOSE_FALLBACK_DISTANCE) {
            return melee(observation, "target_too_close_or_blocking");
        }
        if (observation.cooldownTicks() > 0) {
            return new Decision(
                    State.COOLDOWN, false, false, false, false, false, false, "cooldown");
        }
        if (observation.selectedSlot() != observation.rangedSlot()) {
            return new Decision(
                    State.EQUIP, true, false, false, false, false, false, "equip");
        }
        boolean chargedCrossbow = observation.rangedChoice() == CombatLoadout.RangedChoice.CROSSBOW
                && observation.crossbowCharged();
        if (chargedCrossbow) {
            if (observation.usingItem()) {
                // A stale draw from the other hand/weapon must be cancelled
                // before the instant shot; next tick can fire cleanly.
                return melee(observation, "wrong_use_item");
            }
            return new Decision(
                    State.QUICK_SHOT,
                    false,
                    false,
                    false,
                    false,
                    false,
                    true,
                    "charged_crossbow");
        }
        if (!observation.usingItem()) {
            return new Decision(
                    State.DRAWING, false, true, true, false, false, false, "start_draw");
        }
        if (!isRangedUseItem(observation.useItemId())) {
            return melee(observation, "wrong_use_item");
        }
        if (observation.useTicks() < observation.chargeTicks()) {
            return new Decision(
                    State.DRAWING, false, false, true, false, false, false, "charging");
        }
        return new Decision(
                State.RELEASE, false, false, false, true, false, false, "charged");
    }

    private static Decision melee(Observation observation, String reason) {
        boolean using = observation != null && observation.usingItem();
        return new Decision(
                State.UNAVAILABLE,
                false,
                false,
                false,
                using,
                true,
                false,
                reason);
    }

    private static boolean isRangedUseItem(String itemId) {
        return "minecraft:bow".equals(itemId) || "minecraft:crossbow".equals(itemId);
    }
}
