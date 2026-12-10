package dev.silian.client;

/**
 * Pure critical-hit gates. A jump crit needs a charged attack (>= 0.9), a real
 * fall ({@code fallDistance > 0} and airborne), no sprinting/water/lava/
 * climbing/blindness/passenger state and a target inside 2.2..3.0 blocks.
 */
final class CombatCrit {
    static final double MIN_CHARGE = 0.9;
    static final double MIN_DISTANCE = 2.2;
    static final double MAX_DISTANCE = 3.0;
    /**
     * Maximum ticks to hold a charged swing while the jump rises into its
     * falling crit window. Vanilla jump apex is about six ticks and the whole
     * hop about eleven ticks; the extra margin covers one-tick server latency
     * and a body that samples a tick late.
     */
    static final int CRIT_WINDOW_TICKS = 20;

    private CombatCrit() {}

    record State(
            float attackStrength,
            double fallDistance,
            boolean onGround,
            boolean sprinting,
            boolean inWater,
            boolean inLava,
            boolean onClimbable,
            boolean blind,
            boolean passenger,
            double distance) {}

    /** Grounded, charged jump request that starts the falling crit window. */
    static boolean shouldJump(State state) {
        return jumpReady(state) && state != null && !state.sprinting();
    }

    /**
     * Everything {@link #shouldJump} requires except the sprint fact. The
     * controller uses this to distinguish "cannot jump" from "only sprinting
     * blocks the jump": vanilla allows starting the hop while sprinting, but
     * the sprint input must be released before the falling hit for the server
     * to classify it as a crit. The live duel report was exactly that case
     * ({@code sprinting=true} made {@link #shouldJump} permanently false, so
     * the jump never started).
     */
    static boolean canStartJumpWhileSprinting(State state) {
        return jumpReady(state) && state.sprinting();
    }

    /**
     * True when the controller should release sprint on this tick so the crit
     * jump can start. Only a state that is otherwise a legal jump qualifies;
     * an uncharged/airborne/hazardous/out-of-band state must not lose sprint
     * for a jump that will not happen.
     */
    static boolean shouldStopSprintForJump(State state) {
        return canStartJumpWhileSprinting(state);
    }

    private static boolean jumpReady(State state) {
        return state != null
                && charged(state.attackStrength())
                && state.onGround()
                && !state.inWater()
                && !state.inLava()
                && !state.onClimbable()
                && !state.blind()
                && !state.passenger()
                && inCritDistance(state.distance());
    }

    /** Airborne attack window after a crit jump. */
    static boolean canCrit(State state) {
        return state != null
                && charged(state.attackStrength())
                && !state.onGround()
                && state.fallDistance() > 0.0
                && !state.sprinting()
                && !state.inWater()
                && !state.inLava()
                && !state.onClimbable()
                && !state.blind()
                && !state.passenger()
                && inCritDistance(state.distance());
    }

    /**
     * True while a requested crit jump is still rising and the charged swing
     * must be held instead of spent on an ascending (non-crit) hit. The
     * controller only holds when a real crit can still land; anything that
     * invalidates the window falls through to the normal swing/abort decision.
     *
     * @param ticksSinceJump session ticks since the jump input, {@code 0} on
     *     the jump tick
     */
    static boolean shouldWaitForCrit(State state, int ticksSinceJump) {
        if (state == null
                || ticksSinceJump < 0
                || ticksSinceJump > CRIT_WINDOW_TICKS) {
            return false;
        }
        return charged(state.attackStrength())
                && !state.onGround()
                && state.fallDistance() <= 0.0
                && !state.sprinting()
                && !state.inWater()
                && !state.inLava()
                && !state.onClimbable()
                && !state.blind()
                && !state.passenger()
                && inCritDistance(state.distance());
    }

    static boolean inCritDistance(double distance) {
        return distance >= MIN_DISTANCE && distance <= MAX_DISTANCE;
    }

    private static boolean charged(float attackStrength) {
        // 0.9F is 0.899999976; accept the intended float charge exactly.
        return attackStrength + 1.0E-6F >= MIN_CHARGE;
    }
}
