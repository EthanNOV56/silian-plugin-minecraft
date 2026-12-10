package dev.silian.client;

/**
 * Pure look-at math shared by follow, break, pickup and placement. Angles use the
 * vanilla convention: yaw 0 looks toward +Z, positive yaw turns left; pitch is
 * negative when looking up.
 */
final class PlayerAim {
    static final float MAX_TURN_DEGREES_PER_TICK = 10.0F;
    static final double AIM_TOLERANCE_DEGREES = 3.0;

    private PlayerAim() {}

    static double yawTo(double eyeX, double eyeY, double eyeZ, double targetX, double targetY, double targetZ) {
        return Math.toDegrees(Math.atan2(-(targetX - eyeX), targetZ - eyeZ));
    }

    static double pitchTo(double eyeX, double eyeY, double eyeZ, double targetX, double targetY, double targetZ) {
        double dx = targetX - eyeX;
        double dy = targetY - eyeY;
        double dz = targetZ - eyeZ;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        return Math.toDegrees(-Math.atan2(dy, horizontal));
    }

    static double wrapDegrees(double value) {
        double result = value % 360.0;
        if (result >= 180.0) {
            result -= 360.0;
        }
        if (result < -180.0) {
            result += 360.0;
        }
        return result;
    }

    static float turnYaw(float current, double desired) {
        double delta = wrapDegrees(desired - current);
        double clamped = Math.max(-MAX_TURN_DEGREES_PER_TICK, Math.min(MAX_TURN_DEGREES_PER_TICK, delta));
        return (float) wrapDegrees(current + clamped);
    }

    static float turnPitch(float current, double desired) {
        double delta = desired - current;
        double clamped = Math.max(-MAX_TURN_DEGREES_PER_TICK, Math.min(MAX_TURN_DEGREES_PER_TICK, delta));
        return (float) Math.max(-90.0, Math.min(90.0, current + clamped));
    }

    static boolean aimed(float yaw, float pitch, double desiredYaw, double desiredPitch) {
        return errorDegrees(yaw, pitch, desiredYaw, desiredPitch) <= AIM_TOLERANCE_DEGREES;
    }

    static double errorDegrees(float yaw, float pitch, double desiredYaw, double desiredPitch) {
        return Math.max(
                Math.abs(wrapDegrees(desiredYaw - yaw)),
                Math.abs(desiredPitch - pitch));
    }
}
