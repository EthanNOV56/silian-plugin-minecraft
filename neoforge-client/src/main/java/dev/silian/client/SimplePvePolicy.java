package dev.silian.client;

/**
 * Pure creeper-blast escape planner. It compares the expected explosion damage
 * of sprinting away for the remaining fuse, standing behind a shield, and
 * sprinting for {@code t} ticks before raising the shield. The explosion damage
 * span is twice the explosion radius (normal 6, powered 12) plus a small
 * margin, so a shield is useful only when movement cannot leave that span in
 * time. A shield never stops the geometric hit by itself; it only reduces the
 * damage score.
 *
 * <p>Shield candidates pay the real startup cost: a cold shield needs
 * {@link #EFFECTIVE_COLD_SHIELD_TICKS} (5 warmup + 1 alignment/settle), an
 * already-used-but-not-blocking shield needs {@link #SHIELD_SETTLE_TICKS}, and
 * a blocking/warmed shield needs nothing. A live bow draw adds one use-lock
 * transition tick, and a creeper outside the front arc adds one facing tick.
 * A shield candidate is valid only when the remaining fuse covers that total.
 */
final class SimplePvePolicy {
    static final double CLOSE_MARGIN = 1.0;
    static final int QUICK_FUSE_TICKS = 6;
    static final double PLAYER_SPRINT_SPEED = 0.28;
    static final double DEFAULT_CREEPER_SPEED = 0.12;
    /** Planning-only shield startup: 5 real warmup ticks plus one alignment/settle tick. */
    static final int EFFECTIVE_COLD_SHIELD_TICKS = 6;
    /** A shield that has used enough ticks but is not blocking yet needs one settle tick. */
    static final int SHIELD_SETTLE_TICKS = 1;
    /** A creeper outside the shield front arc needs one tick to turn. */
    static final int FACING_TRANSITION_TICKS = 1;
    /** A live bow draw must be released before the shield can be acquired. */
    static final int USE_LOCK_TRANSITION_TICKS = 1;
    /** Conservative remaining fuse when the creeper is swelling but progress is unreadable. */
    static final int UNKNOWN_FUSE_TICKS = 30;
    /** Explosion damage span margin: damage is scored as 2*radius + this. */
    static final double DAMAGE_SPAN_MARGIN = 0.5;
    /** Fraction of the geometric damage expected to land behind a frontal shield. */
    static final double SHIELD_DAMAGE_FACTOR = 0.5;
    private static final double DAMAGE_EPSILON = 1.0E-9;

    record Decision(
            boolean dangerous, boolean sprint, boolean shield, boolean lateral, boolean backpedal) {
        static final Decision NONE = new Decision(false, false, false, false, false);
    }

    /**
     * A decision plus the planning candidate that produced it. {@code action} is
     * {@code sprint}, {@code sprint_then_shield} or {@code shield};
     * {@code expectedDamage} is the normalized damage score of that candidate,
     * and {@code shieldEligible} records whether any shield candidate met the
     * startup/transition budget.
     */
    record Choice(
            Decision decision,
            String action,
            double expectedDamage,
            boolean shieldEligible) {}

    private SimplePvePolicy() {}

    /** Compatibility shape: assume a clear direct escape and a free side. */
    static Decision creeper(
            boolean swelling,
            int fuseTicks,
            double distance,
            boolean powered,
            boolean hazardAhead,
            boolean shieldAvailable) {
        return creeper(
                swelling,
                fuseTicks,
                distance,
                powered,
                PLAYER_SPRINT_SPEED,
                DEFAULT_CREEPER_SPEED,
                !hazardAhead,
                true,
                shieldAvailable);
    }

    static Decision creeper(
            boolean swelling,
            int fuseTicks,
            double distance,
            boolean powered,
            double playerSpeed,
            double creeperSpeed,
            boolean directClear,
            boolean lateralClear,
            boolean shieldAvailable) {
        return chooseEscape(
                        swelling,
                        fuseTicks,
                        distance,
                        powered,
                        playerSpeed,
                        creeperSpeed,
                        directClear,
                        lateralClear,
                        shieldAvailable,
                        shieldAvailable ? EFFECTIVE_COLD_SHIELD_TICKS : 0,
                        0)
                .decision();
    }

    static Decision creeper(
            boolean swelling,
            int fuseTicks,
            double distance,
            boolean powered,
            double playerSpeed,
            double creeperSpeed,
            boolean directClear,
            boolean lateralClear,
            boolean shieldAvailable,
            int shieldStartupTicks,
            int shieldTransitionTicks) {
        return chooseEscape(
                        swelling,
                        fuseTicks,
                        distance,
                        powered,
                        playerSpeed,
                        creeperSpeed,
                        directClear,
                        lateralClear,
                        shieldAvailable,
                        shieldStartupTicks,
                        shieldTransitionTicks)
                .decision();
    }

    static Choice chooseEscape(
            boolean swelling,
            int fuseTicks,
            double distance,
            boolean powered,
            double playerSpeed,
            double creeperSpeed,
            boolean directClear,
            boolean lateralClear,
            boolean shieldAvailable,
            int shieldStartupTicks,
            int shieldTransitionTicks) {
        boolean fuseKnown = fuseTicks >= 0;
        boolean dangerous = swelling || (fuseKnown && fuseTicks <= QUICK_FUSE_TICKS);
        if (!dangerous) {
            return new Choice(Decision.NONE, "none", 0.0, false);
        }
        int fuse = fuseKnown
                ? Math.max(0, fuseTicks)
                : (swelling ? UNKNOWN_FUSE_TICKS : 0);
        double sprintDistance = finalDistance(
                distance, fuse, fuse, playerSpeed, creeperSpeed, directClear, lateralClear);
        double sprintDamage = damageScore(sprintDistance, powered);
        boolean lateralSprint = !directClear && lateralClear;

        // A blocked direct path with a free lateral direction is answered by a
        // lateral sprint rather than standing in the hazard-adjacent blast.
        boolean shieldViable = shieldAvailable && (directClear || !lateralClear);
        int startup = Math.max(0, shieldStartupTicks);
        int transition = Math.max(0, shieldTransitionTicks);
        double bestShieldDamage = Double.POSITIVE_INFINITY;
        int bestShieldSprintTicks = -1;
        if (shieldViable) {
            for (int sprintTicks = 0; sprintTicks < fuse; sprintTicks++) {
                int remaining = fuse - sprintTicks;
                if (remaining < startup + transition) {
                    continue;
                }
                double finalDistance = finalDistance(
                        distance,
                        sprintTicks,
                        fuse,
                        playerSpeed,
                        creeperSpeed,
                        directClear,
                        lateralClear);
                double damage = damageScore(finalDistance, powered) * SHIELD_DAMAGE_FACTOR;
                if (damage < bestShieldDamage - DAMAGE_EPSILON
                        || (Math.abs(damage - bestShieldDamage) <= DAMAGE_EPSILON
                                && sprintTicks > bestShieldSprintTicks)) {
                    bestShieldDamage = damage;
                    bestShieldSprintTicks = sprintTicks;
                }
            }
        }

        // Tie-break: sprint (zero-hit if possible) > sprint-then-shield > stand shield.
        if (bestShieldSprintTicks < 0
                || sprintDamage <= bestShieldDamage + DAMAGE_EPSILON) {
            return new Choice(
                    new Decision(true, true, false, lateralSprint, false),
                    "sprint",
                    sprintDamage,
                    bestShieldSprintTicks >= 0);
        }
        if (bestShieldSprintTicks > 0) {
            return new Choice(
                    new Decision(true, true, false, lateralSprint, false),
                    "sprint_then_shield",
                    bestShieldDamage,
                    true);
        }
        return new Choice(
                new Decision(true, false, true, false, false),
                "shield",
                bestShieldDamage,
                true);
    }

    /** Distance after sprinting {@code sprintTicks} then standing for the rest. */
    static double finalDistance(
            double distance,
            int sprintTicks,
            int fuseTicks,
            double playerSpeed,
            double creeperSpeed,
            boolean directClear,
            boolean lateralClear) {
        double movement = Math.max(0.0, playerSpeed) * Math.max(0, sprintTicks);
        double closing = Math.max(0.0, creeperSpeed) * Math.max(0, fuseTicks);
        if (directClear) {
            return Math.max(0.0, distance + movement - closing);
        }
        if (lateralClear) {
            return Math.max(0.0, Math.hypot(distance, movement) - closing);
        }
        return Math.max(0.0, distance - closing);
    }

    /** Explosion damage span: 2 * radius plus a small margin. */
    static double blastDamageSpan(boolean powered) {
        return 2.0 * CombatCreeperPolicy.blastRadius(powered) + DAMAGE_SPAN_MARGIN;
    }

    /** Monotonic normalized damage score in {@code [0, 1]}; zero outside the span. */
    static double damageScore(double distance, boolean powered) {
        double span = blastDamageSpan(powered);
        if (distance >= span || span <= 0.0) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, 1.0 - distance / span));
    }
}
