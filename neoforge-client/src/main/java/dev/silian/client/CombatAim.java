package dev.silian.client;

/**
 * Rate-limited combat look-at math. Reuses {@link PlayerAim}'s vanilla angle
 * convention but caps each tick at 15 degrees (never an instant snap) and uses
 * a 4 degree hit tolerance. A deterministic sub-degree jitter keeps the view
 * organic without ever moving the aim outside the tolerance band.
 */
final class CombatAim {
    static final float MAX_TURN_DEGREES_PER_TICK = 15.0F;
    static final double AIM_TOLERANCE_DEGREES = 4.0;
    static final double JITTER_DEGREES = 0.35;

    private CombatAim() {}

    record Look(float yaw, float pitch) {}

    /** Relative target offsets are measured from the player's eye. */
    static Look step(float yaw, float pitch, double relativeX, double relativeY, double relativeZ) {
        return step(yaw, pitch, relativeX, relativeY, relativeZ, 0L);
    }

    static Look step(
            float yaw, float pitch, double relativeX, double relativeY, double relativeZ, long tick) {
        double desiredYaw = PlayerAim.yawTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        double desiredPitch = PlayerAim.pitchTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        if (relativeX * relativeX + relativeZ * relativeZ < 1.0e-4) {
            // Looking straight up/down at a point over the player is undefined
            // and only produces a vertical snap; keep the current yaw.
            desiredYaw = yaw;
        }
        double jitterYaw = jitter(tick * 0.73 + 0.4);
        double jitterPitch = jitter(tick * 0.61 + 1.7) * 0.8;
        double deltaYaw = PlayerAim.wrapDegrees(desiredYaw + jitterYaw - yaw);
        double deltaPitch = desiredPitch + jitterPitch - pitch;
        double clampedYaw = Math.max(
                -MAX_TURN_DEGREES_PER_TICK, Math.min(MAX_TURN_DEGREES_PER_TICK, deltaYaw));
        double clampedPitch = Math.max(
                -MAX_TURN_DEGREES_PER_TICK, Math.min(MAX_TURN_DEGREES_PER_TICK, deltaPitch));
        float nextYaw = (float) PlayerAim.wrapDegrees(yaw + clampedYaw);
        float nextPitch = (float) Math.max(-90.0, Math.min(90.0, pitch + clampedPitch));
        return new Look(nextYaw, nextPitch);
    }

    /** Same steering limit as {@link #step} but without organic jitter. */
    static Look stepExact(
            float yaw, float pitch, double relativeX, double relativeY, double relativeZ) {
        double desiredYaw = PlayerAim.yawTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        double desiredPitch = PlayerAim.pitchTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        if (relativeX * relativeX + relativeZ * relativeZ < 1.0e-4) {
            desiredYaw = yaw;
        }
        double deltaYaw = PlayerAim.wrapDegrees(desiredYaw - yaw);
        double deltaPitch = desiredPitch - pitch;
        double clampedYaw = Math.max(
                -MAX_TURN_DEGREES_PER_TICK, Math.min(MAX_TURN_DEGREES_PER_TICK, deltaYaw));
        double clampedPitch = Math.max(
                -MAX_TURN_DEGREES_PER_TICK, Math.min(MAX_TURN_DEGREES_PER_TICK, deltaPitch));
        return new Look(
                (float) PlayerAim.wrapDegrees(yaw + clampedYaw),
                (float) Math.max(-90.0, Math.min(90.0, pitch + clampedPitch)));
    }

    static boolean aimed(
            float yaw, float pitch, double relativeX, double relativeY, double relativeZ) {
        return errorDegrees(yaw, pitch, relativeX, relativeY, relativeZ) <= AIM_TOLERANCE_DEGREES;
    }

    static double errorDegrees(
            float yaw, float pitch, double relativeX, double relativeY, double relativeZ) {
        double desiredYaw = PlayerAim.yawTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        double desiredPitch = PlayerAim.pitchTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        if (relativeX * relativeX + relativeZ * relativeZ < 1.0e-4) {
            desiredYaw = yaw;
        }
        return Math.max(
                Math.abs(PlayerAim.wrapDegrees(desiredYaw - yaw)),
                Math.abs(desiredPitch - pitch));
    }

    /** Relative angle from the current look to the target, used by shield rules. */
    static double bearingDegrees(float yaw, double relativeX, double relativeZ) {
        if (relativeX * relativeX + relativeZ * relativeZ < 1.0e-6) {
            return 0.0;
        }
        double desired = PlayerAim.yawTo(0.0, 0.0, 0.0, relativeX, 0.0, relativeZ);
        return PlayerAim.wrapDegrees(desired - yaw);
    }

    private static double jitter(double phase) {
        return Math.sin(phase) * JITTER_DEGREES;
    }
}
