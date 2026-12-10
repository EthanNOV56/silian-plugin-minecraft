package dev.silian.client;

/**
 * Pure local step-up fallback for combat movement.
 *
 * <p>The M3c navigator owns step-ups while a route is active, but a duel did
 * not run the navigator at all and the live report showed the bot pressing
 * forward into a one-block stone step for 30 seconds with air overhead: the
 * local {@link CombatMovement} policy only ever pressed forward and never
 * jumped. This class is the local fallback for exactly that case:
 *
 * <ul>
 *   <li>the intended movement has a forward component;</li>
 *   <li>the body is grounded and not in water/lava/climbing;</li>
 *   <li>the block straight ahead at foot level blocks the body and there is
 *       standing/head clearance one block up (a normal one-block step);</li>
 *   <li>the target is visible or above the player, so the step is not a blind
 *       hop away from the fight.</li>
 * </ul>
 *
 * <p>It is deliberately a one-block local fallback, not a second pathfinder:
 * routing around walls, drops and multi-block terrain stays with the M3c
 * navigator. If the body cannot prove the clearance fact the method returns
 * {@code false} and the tick keeps the old behaviour.
 */
final class CombatStepUp {
    /** Minimum forward input that can actually walk into the step. */
    static final float MIN_FORWARD = 0.5F;
    /** Vertical target offset that counts as "the target is above us". */
    static final double TARGET_ABOVE = 0.25;

    private CombatStepUp() {}

    /**
     * @param onGround body is supported
     * @param inWater body is in water
     * @param inLava body is in lava
     * @param onClimbable body is on a ladder/vine
     * @param forward requested local forward input
     * @param blockedAhead the foot-level block ahead is solid while the
     *     one-block-up cells are clear (body probe)
     * @param targetVisibleOrAbove target has line of sight or is above us
     */
    static boolean shouldJump(
            boolean onGround,
            boolean inWater,
            boolean inLava,
            boolean onClimbable,
            float forward,
            boolean blockedAhead,
            boolean targetVisibleOrAbove) {
        return onGround
                && !inWater
                && !inLava
                && !onClimbable
                && forward >= MIN_FORWARD
                && blockedAhead
                && targetVisibleOrAbove;
    }

    /** Target fact helper: a visible target or one standing above us. */
    static boolean targetVisibleOrAbove(boolean hasLos, double relativeY) {
        return hasLos || relativeY > TARGET_ABOVE;
    }
}
