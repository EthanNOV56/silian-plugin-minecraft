package dev.silian.client;

/**
 * Pure E7 gate and reason policy shared by the facts view, the controller and
 * the request layer. Keeping the gates here (rather than duplicating them in
 * the view and each primitive) means {@code views.elytra.can_takeoff} and
 * {@code /v1/elytra/takeoff} can never disagree.
 *
 * <p>The reasons are stable codes. The spec-required set is
 * {@code no_elytra/not_equipped/no_firework/on_ground/not_gliding/
 * low_durability/hazard/no_landing/server_rejected/screen_open}; E7 additionally
 * uses {@code disconnected}, {@code player_not_ready}, {@code paused},
 * {@code dead}, {@code spectator}, {@code invalid_state}, {@code elytra_busy},
 * {@code boost_active} and {@code equip_timeout} for the same fail-closed
 * lifecycle cases E6 models.
 *
 * <p>Durability: vanilla {@code ElytraItem.isFlyEnabled} requires at least 2
 * remaining points (one point left cannot glide). E7 additionally refuses an
 * automatic takeoff below {@link #MIN_FLIGHT_DURABILITY} points so a client
 * cannot launch into an immediate elytra break. Equip is not gated by the
 * safety floor; L1 may equip a damaged elytra and then decide not to fly.
 */
final class ElytraPolicy {
    /** Vanilla needs >= 2 remaining points to keep flying; this is the E7 floor. */
    static final int MIN_FLIGHT_DURABILITY = 10;

    /** A takeoff needs feet, head and one more block of collision-free space. */
    static final int MIN_TAKEOFF_HEADROOM = 3;

    /** Keep this far from the world border when starting flight. */
    static final double BORDER_MARGIN = 8.0;

    static final String NO_ELYTRA = "no_elytra";
    static final String NOT_EQUIPPED = "not_equipped";
    static final String NO_FIREWORK = "no_firework";
    static final String ON_GROUND = "on_ground";
    static final String NOT_GLIDING = "not_gliding";
    static final String LOW_DURABILITY = "low_durability";
    static final String HAZARD = "hazard";
    static final String NO_LANDING = "no_landing";
    static final String SERVER_REJECTED = "server_rejected";
    static final String SCREEN_OPEN = "screen_open";
    static final String DISCONNECTED = "disconnected";
    static final String PLAYER_NOT_READY = "player_not_ready";
    static final String PAUSED = "paused";
    static final String DEAD = "dead";
    static final String SPECTATOR = "spectator";
    static final String INVALID_STATE = "invalid_state";
    static final String ELYTRA_BUSY = "elytra_busy";
    static final String BOOST_ACTIVE = "boost_active";
    static final String ITEM_USE_BUSY = "item_use_busy";
    static final String EQUIP_TIMEOUT = "equip_timeout";
    static final String LAND_TIMEOUT = "land_timeout";

    static final String CONTROL_GLIDE = "glide";
    static final String CONTROL_LAND = "land";
    static final String CONTROL_TAKEOFF = "takeoff";

    private ElytraPolicy() {}

    /**
     * Reason an automatic takeoff must not start, or null when it may.
     * Already-flying is idempotent (the primitive can still apply a requested
     * boost) and therefore not a block. Order is deterministic so tests and
     * L1 messages are stable.
     */
    static String takeoffReason(
            ElytraEquipment equipment,
            ElytraMotion motion,
            ElytraHazards hazards,
            boolean boostRequested) {
        if (motion.fallFlying()) {
            return null;
        }
        if (hazards.passenger()) {
            return INVALID_STATE;
        }
        if (hazards.creativeFlying()) {
            return INVALID_STATE;
        }
        if (!equipment.chest().elytra()) {
            return equipment.elytraCount() > 0 ? NOT_EQUIPPED : NO_ELYTRA;
        }
        if (!equipment.chest().flyEnabled()) {
            return LOW_DURABILITY;
        }
        if (equipment.chest().durability() != null
                && equipment.chest().durability().remaining() < MIN_FLIGHT_DURABILITY) {
            return LOW_DURABILITY;
        }
        if (hazards.inWater() || hazards.inLava()) {
            return HAZARD;
        }
        if (hazards.outsideBorder() || hazards.nearBorder()) {
            return HAZARD;
        }
        if (hazards.ceilingBlocked()) {
            return HAZARD;
        }
        if (hazards.levitation()) {
            return HAZARD;
        }
        if (boostRequested && !equipment.fireworks().usable()) {
            return NO_FIREWORK;
        }
        return null;
    }

    /**
     * Reason a glide/boost/land primitive must not start from the current
     * equipment and flight state, or null. {@code on_ground}/{@code
     * not_gliding} keep the two negative flight states distinct for L1.
     */
    static String flightReason(ElytraEquipment equipment, ElytraMotion motion) {
        if (!equipment.chest().elytra()) {
            return NOT_EQUIPPED;
        }
        if (!equipment.chest().flyEnabled()) {
            return LOW_DURABILITY;
        }
        if (!motion.fallFlying()) {
            return motion.onGround() ? ON_GROUND : NOT_GLIDING;
        }
        return null;
    }

    /** Vanilla flight-end durability check (at least one point left after damage). */
    static boolean canContinueFlying(ElytraItemFact chest) {
        return chest.elytra() && chest.flyEnabled();
    }
}
