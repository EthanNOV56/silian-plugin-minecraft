package dev.silian.client;

/**
 * Pure C2 duel rotation helper. It only chooses the eye-relative point the
 * controller feeds to the ordinary {@link CombatBody#lookToward} steering
 * (15 degrees/tick, vanilla {@code ServerboundMovePlayerPacket.Rot}); it has
 * no silent-aim channel, does not bypass the visible view, and does not change
 * the hit-validation look target.
 *
 * <p>{@code duel_rotation=true} adds two conservative behaviours:
 *
 * <ul>
 *   <li>A small deadzone: if the current view is already within
 *       {@value #DEADZONE_DEGREES} degrees of the desired point, no rotation is
 *       written, so a settled aim does not micro-jitter every tick.</li>
 *   <li>A bounded latency lead for far targets only (see
 *       {@link CombatLatency#aimLeadTicks}). Melee-range targets are never led;
 *       the swing keeps pointing at the real entity box and C1b still validates
 *       it immediately before the hit.</li>
 * </ul>
 */
final class CombatRotation {
    static final double DEADZONE_DEGREES = 1.0;
    /** Clamp one velocity component's lead contribution in blocks. */
    static final double MAX_LEAD_BLOCKS = 1.5;

    private CombatRotation() {}

    /**
     * @return the point to look at plus whether writing this tick is useful.
     *     Relative offsets are measured from the player eye.
     */
    record Aim(boolean write, double x, double y, double z, double errorDegrees) {}

    static Aim aim(
            float yaw,
            float pitch,
            double relativeX,
            double relativeY,
            double relativeZ,
            double velocityX,
            double velocityY,
            double velocityZ,
            int latencyTicks,
            double distance) {
        int leadTicks = CombatLatency.aimLeadTicks(latencyTicks, distance);
        double x = relativeX;
        double y = relativeY;
        double z = relativeZ;
        if (leadTicks > 0) {
            x += clampLead(velocityX * leadTicks);
            y += clampLead(velocityY * leadTicks);
            z += clampLead(velocityZ * leadTicks);
        }
        double error = CombatAim.errorDegrees(yaw, pitch, x, y, z);
        return new Aim(error > DEADZONE_DEGREES, x, y, z, error);
    }

    private static double clampLead(double lead) {
        if (!Double.isFinite(lead)) {
            return 0.0;
        }
        return Math.max(-MAX_LEAD_BLOCKS, Math.min(MAX_LEAD_BLOCKS, lead));
    }
}
