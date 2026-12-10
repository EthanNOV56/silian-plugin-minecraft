package dev.silian.client;

/**
 * C1b melee orbit/strafe direction with a sticky side and hazard hysteresis.
 *
 * <p>The controller owns the forward/back spacing; this class only chooses the
 * lateral sign used while circling a melee target. It fixes the two failure
 * modes of the legacy 20-40 tick flip: the bot reversed even when the old side
 * was still safe, and it never looked at lateral terrain.
 *
 * <p>Rules:
 *
 * <ul>
 *   <li><b>Melee only</b>: a live non-creeper target, MELEE/AXE style, no
 *       RETREAT/EVADE and no navigator-owned movement. Ranged, lost targets and
 *       creeper hit-and-run keep their existing movement untouched.</li>
 *   <li><b>Sticky side</b>: once a side is chosen it is kept while the body's
 *       {@link ProjectileDefense.EvadeSpace} says that lateral cell is safe. No
 *       periodic reversal and no per-tick noise.</li>
 *   <li><b>Hazard switch</b>: the other side is chosen only when the current
 *       side becomes unsafe and the minimum commit time has elapsed. Before the
 *       commit expires the bot stands still laterally instead of stepping into
 *       the hazard, then switches on a later tick.</li>
 *   <li><b>No safe side</b>: both lateral cells unsafe (deep water, cliff,
 *       choke) means zero lateral input; the caller may still approach/back
 *       off, but never sideways off the ledge.</li>
 * </ul>
 *
 * <p>The body probe already folds the local terrain hazards into
 * {@code EvadeSpace} (feet/head passability, water, lava/fire/cactus/powder
 * snow/magma, one-block drop), so this class adds no pathfinding cost and no
 * global movement penalty. The reference shape is LiquidBounce's
 * {@code TargetStrafe} direction latch: keep {@code direction}, flip it when
 * the planned point is invalid/collides, and re-validate the next point;
 * Baritone/LiquidBounce's edge checks are already represented by the body's
 * cliff/void-safe {@code EvadeSpace}. No code is copied and no dependency is
 * added.
 */
final class CombatStrafe {
    /** Minimum ticks on one side before a hazard-driven reversal is allowed. */
    static final int MIN_COMMIT_TICKS = 10;

    private int direction;
    private int lastSwitchTick = Integer.MIN_VALUE / 2;
    private int targetEntityId = -1;

    /**
     * True when the C1b orbit policy may own the lateral side for this tick.
     * Pure and shared by the duel and PvE paths.
     */
    static boolean eligible(
            boolean executionEnabled,
            CombatTarget target,
            CombatPvpPolicy.Style style,
            CombatPlan.Action action,
            boolean retreating,
            boolean evading,
            boolean navigatorOwnsMovement) {
        if (!executionEnabled
                || target == null
                || !target.alive()
                || target.health() <= 0.0F
                || target.creeper()
                || retreating
                || evading
                || navigatorOwnsMovement) {
            return false;
        }
        if (style != CombatPvpPolicy.Style.MELEE && style != CombatPvpPolicy.Style.AXE) {
            return false;
        }
        return action == null
                || (action != CombatPlan.Action.EVADE && action != CombatPlan.Action.RETREAT);
    }

    /**
     * Updates and returns the sticky lateral sign: {@code 1} = left, {@code -1}
     * = right, {@code 0} = hold/no lateral.
     *
     * @param eligible whether C1b may own the side this tick
     * @param targetEntityId current primary entity id, used to reset on switch
     * @param requested preferred side when starting fresh (0 = no preference)
     * @param space body-probed safe lateral/back/jump cells
     * @param tick current session tick
     */
    int update(
            boolean eligible,
            int targetEntityId,
            int requested,
            ProjectileDefense.EvadeSpace space,
            int tick) {
        if (!eligible) {
            reset();
            return 0;
        }
        if (targetEntityId != this.targetEntityId) {
            this.targetEntityId = targetEntityId;
            direction = 0;
            lastSwitchTick = tick;
        }
        ProjectileDefense.EvadeSpace probe =
                space == null ? ProjectileDefense.EvadeSpace.UNSAFE : space;
        if (direction == 0) {
            int chosen = 0;
            if (requested != 0 && safe(probe, requested)) {
                chosen = requested > 0 ? 1 : -1;
            } else if (probe.left()) {
                chosen = 1;
            } else if (probe.right()) {
                chosen = -1;
            }
            direction = chosen;
            if (chosen != 0) {
                lastSwitchTick = tick;
            }
            return direction;
        }
        if (safe(probe, direction)) {
            return direction;
        }
        boolean otherSafe = safe(probe, -direction);
        if (otherSafe && tick - lastSwitchTick >= MIN_COMMIT_TICKS) {
            direction = -direction;
            lastSwitchTick = tick;
            return direction;
        }
        // Either no safe lateral cell, or the hazard appeared inside the commit
        // window: stand laterally still instead of stepping into it.
        return 0;
    }

    /** Current sticky side (1 left, -1 right, 0 unset). */
    int direction() {
        return direction;
    }

    /** Forgets the current side; the next eligible tick chooses a fresh one. */
    void reset() {
        direction = 0;
        lastSwitchTick = Integer.MIN_VALUE / 2;
        targetEntityId = -1;
    }

    private static boolean safe(ProjectileDefense.EvadeSpace space, int direction) {
        return direction > 0 ? space.left() : space.right();
    }
}
