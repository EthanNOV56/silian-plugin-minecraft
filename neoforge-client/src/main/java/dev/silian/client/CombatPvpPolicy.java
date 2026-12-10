package dev.silian.client;

/**
 * Pure combat style selection for a duel or PvE session. It chooses between
 * melee, ranged (bow/crossbow) and — for duels only — axe shield-break from
 * already sampled facts; it does not read the world, switch hotbar slots or
 * issue actions.
 *
 * <p>The controller remains responsible for draw/cancel timing, shield
 * warmup, hotbar cooldowns and vanilla reach. Distances are deliberately
 * hysteresis-banded so a target hovering at the range edge cannot flap the
 * style every tick.
 *
 * <p>PvE uses the same ranged distance band as a duel (has a bow/crossbow,
 * ammo and line of sight), but never enters {@link Style#AXE}: a non-player
 * target's {@code blocking} fact is ignored, and axe shield-break stays a
 * player-duel mechanic. {@code CombatLoadout.canMelee()} is always true
 * because an empty hand is a valid melee attack.
 */
final class CombatPvpPolicy {
    enum Style {
        MELEE,
        RANGED,
        AXE,
        AUTO
    }

    static final double MELEE_RANGE = 3.0;
    static final double RANGED_ENTER = 6.0;
    static final double RANGED_EXIT = 6.0;
    /**
     * Centre-distance budget for the axe, derived from the same reach the
     * final melee swing uses. A separate 3.0 constant used to disagree with
     * the C1b AABB gate and left a 2.95-3.0 dead band; the axe now enters at
     * the same {@link CombatReach#attackReach} budget as the sword and the
     * C1b fresh AABB check stays the final authority.
     */
    static final double AXE_RANGE = CombatReach.PLAYER_MELEE_REACH
            + CombatReach.DEFAULT_TARGET_HALF_WIDTH
            - CombatReach.ATTACK_MARGIN;
    static final double RANGED_DESIRED_DISTANCE = 9.0;
    static final double MELEE_DESIRED_DISTANCE = 2.8;
    /**
     * Conservative effective bow/crossbow range for a duel. Beyond this the
     * target can still be hit by a full-charge arrow in theory, but the drop
     * and the vanilla draw time make it a wasted shot; the live report showed
     * eight arrows at 13-27 blocks with zero damage. Past the cap the policy
     * hands the tick back to melee (which closes the gap) instead of holding
     * RANGED. The value is intentionally below the navigator's 24-block
     * capture bound so a legitimately shootable target still gets KITE.
     */
    static final double RANGED_MAX_RANGE = 20.0;
    static final int STYLE_HYSTERESIS_TICKS = 10;

    record Observation(
            boolean combatEnabled,
            boolean duel,
            Style requested,
            Style current,
            int ticksInStyle,
            double distance,
            boolean targetBlocking,
            boolean targetDrawing,
            boolean hasRanged,
            int ammo,
            boolean hasAxe,
            boolean incomingProjectile,
            boolean lowHealth,
            boolean targetHasLos) {
        Observation {
            requested = requested == null ? Style.AUTO : requested;
            current = current == null ? Style.MELEE : current;
            ammo = Math.max(0, ammo);
        }
    }

    record Decision(
            Style style,
            double desiredDistance,
            boolean shield,
            boolean useAxe,
            String reason) {}

    private CombatPvpPolicy() {}

    static Decision decide(Observation observation) {
        if (observation == null || !observation.combatEnabled()) {
            return melee("no_combat", false, false);
        }
        // blocking is a player-only fact: PvE mobs never raise a shield, so a
        // stale/synthetic non-player blocking flag must not select the axe or
        // suppress ranged.
        boolean targetBlocking = observation.duel() && observation.targetBlocking();
        // Shield-break outranks an explicit melee/ranged request: in a live
        // duel, a visibly blocking opponent at axe reach must get the axe,
        // otherwise style=melee silently disables the only counter.
        boolean canAxe = observation.duel()
                && targetBlocking
                && observation.hasAxe()
                && observation.distance() <= AXE_RANGE;
        if (canAxe) {
            return new Decision(
                    Style.AXE,
                    MELEE_DESIRED_DISTANCE,
                    observation.incomingProjectile(),
                    true,
                    "opponent_blocking");
        }
        if (observation.requested() == Style.MELEE) {
            return melee("requested_melee", false, false);
        }
        if (observation.requested() == Style.RANGED) {
            if (!canRange(observation, targetBlocking)) {
                // Explicit ranged without a bow/crossbow, arrows, line of
                // sight, or at melee distance soft-falls back instead of
                // retrying an impossible style forever.
                return melee("requested_ranged_unavailable", false, false);
            }
            return ranged("requested_ranged", observation);
        }

        boolean canRange = canRange(observation, targetBlocking);
        boolean currentRanged = observation.current() == Style.RANGED;
        boolean holdRanged = currentRanged
                && canRange
                && observation.ticksInStyle() < STYLE_HYSTERESIS_TICKS * 4
                && observation.distance() >= RANGED_EXIT;
        boolean enterRanged = canRange && observation.distance() >= RANGED_ENTER;
        if (holdRanged || enterRanged) {
            return ranged("ranged_band", observation);
        }
        return melee("melee_band", observation.incomingProjectile(), false);
    }

    /**
     * A ranged step needs the weapon, at least one arrow, a clear line of
     * sight, a target that is not visibly blocking (duel only), more than
     * melee distance and no more than the effective {@link #RANGED_MAX_RANGE}
     * band. Failing any of these is a normal melee state, not an error.
     */
    private static boolean canRange(Observation observation, boolean targetBlocking) {
        return observation.hasRanged()
                && observation.ammo() > 0
                && !targetBlocking
                && observation.targetHasLos()
                && observation.distance() >= RANGED_ENTER
                && observation.distance() <= RANGED_MAX_RANGE;
    }

    private static Decision melee(String reason, boolean incoming, boolean useAxe) {
        return new Decision(
                Style.MELEE,
                MELEE_DESIRED_DISTANCE,
                incoming,
                useAxe,
                reason);
    }

    private static Decision ranged(String reason, Observation observation) {
        // A raised shield is incompatible with drawing a bow/crossbow. The
        // controller cancels or releases the draw before following this flag.
        return new Decision(
                Style.RANGED,
                RANGED_DESIRED_DISTANCE,
                false,
                false,
                reason);
    }
}
