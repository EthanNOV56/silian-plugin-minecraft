package dev.silian.client;

/**
 * Bounded arrow/crossbow hitbox solver. It uses the 1.21 arrow recurrence
 * {@code pos += velocity; vx *= .99; vy *= .99; vy -= .05; vz *= .99}, starts
 * at the vanilla eye-minus-0.1 spawn offset, and checks every tick against the
 * target's moving AABB. It searches pitch from the flattest (largest) angle
 * downward, so the first hit is a low-arc solution. Target lead is iterated
 * from the target velocity; unresolved shots fall back to the closest miss.
 */
final class CombatBallistics {
    static final double BOW_SPEED = 3.0;
    static final double CROSSBOW_SPEED = 3.15;
    static final double GRAVITY = 0.05;
    static final double DRAG = 0.99;
    static final double SPAWN_OFFSET_Y = -0.1;
    static final double DEFAULT_WIDTH = 0.6;
    static final double DEFAULT_HEIGHT = 1.8;
    static final int MAX_SIM_TICKS = 80;

    record Look(float yaw, float pitch, int flightTicks) {}

    private CombatBallistics() {}

    static Look solve(
            double tx,
            double ty,
            double tz,
            double vx,
            double vy,
            double vz,
            double speed) {
        return solve(tx, ty, tz, vx, vy, vz, speed, DEFAULT_WIDTH, DEFAULT_HEIGHT);
    }

    static Look solve(
            double tx,
            double ty,
            double tz,
            double vx,
            double vy,
            double vz,
            double speed,
            double targetWidth,
            double targetHeight) {
        return solve(
                tx,
                ty,
                tz,
                vx,
                vy,
                vz,
                speed,
                targetWidth,
                targetHeight,
                0.0,
                0.0,
                0.0,
                0);
    }

    /**
     * Moving-shooter solution. Vanilla arrows inherit the shooter's known
     * movement (Projectile.shootFromRotation adds getKnownMovement), and the
     * server spawns the arrow at its own player position, which lags the
     * client by roughly one-way latency. {@code lagTicks} shifts the origin
     * backwards by the current motion; it is not a fixed pitch fudge.
     */
    static Look solve(
            double tx,
            double ty,
            double tz,
            double vx,
            double vy,
            double vz,
            double speed,
            double targetWidth,
            double targetHeight,
            double shooterVx,
            double shooterVy,
            double shooterVz,
            int lagTicks) {
        double halfWidth = Math.max(0.05, targetWidth) * 0.5;
        double halfHeight = Math.max(0.1, targetHeight) * 0.5;
        int lag = Math.max(0, Math.min(3, lagTicks));
        double originX = -shooterVx * lag;
        double originY = -shooterVy * lag;
        double originZ = -shooterVz * lag;
        int leadFlight = estimateFlight(tx - originX, tz - originZ, speed);
        double leadX = tx;
        double leadY = ty;
        double leadZ = tz;
        for (int iteration = 0; iteration < 4; iteration++) {
            leadX = tx + vx * leadFlight;
            leadY = ty + vy * leadFlight;
            leadZ = tz + vz * leadFlight;
            int next = estimateFlight(leadX - originX, leadZ - originZ, speed);
            if (next == leadFlight) {
                break;
            }
            leadFlight = next;
        }
        double dx = leadX - originX;
        double dz = leadZ - originZ;
        double horizontalDistance = Math.hypot(dx, dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        // The arrow inherits the shooter's horizontal motion. Correct the look
        // yaw for the lateral part of that velocity; a purely forward/backward
        // shooter has no lateral component and is handled by the pitch search.
        double yawRadians = Math.toRadians(yaw);
        double lateral = shooterVx * Math.cos(yawRadians) + shooterVz * Math.sin(yawRadians);
        if (horizontalDistance > 0.2 && Math.abs(lateral) > 1.0E-6) {
            yaw += (float) Math.toDegrees(
                    Math.atan2(lateral * leadFlight, horizontalDistance));
        }
        float bestPitch = 0.0F;
        double bestMiss = Double.POSITIVE_INFINITY;
        // Highest pitch first = flattest arc that still reaches the hitbox.
        for (double pitch = 45.0; pitch >= -80.0; pitch -= 0.5) {
            Hit hit = simulate(
                    yaw,
                    (float) pitch,
                    tx,
                    ty,
                    tz,
                    vx,
                    vy,
                    vz,
                    speed,
                    halfWidth,
                    halfHeight,
                    originX,
                    originY,
                    originZ,
                    shooterVx,
                    shooterVy,
                    shooterVz);
            if (hit.hitTick() >= 0) {
                return new Look(yaw, (float) pitch, hit.hitTick());
            }
            if (hit.miss() < bestMiss) {
                bestMiss = hit.miss();
                bestPitch = (float) pitch;
            }
        }
        // No hitbox solution: tell the controller not to release. The closest
        // pitch is still useful as a last-resort aiming hint.
        return new Look(yaw, bestPitch, -1);
    }

    /** Simulated hit tick for tests and diagnostics; -1 means miss. */
    static int hitTick(
            float yaw,
            float pitch,
            double tx,
            double ty,
            double tz,
            double vx,
            double vy,
            double vz,
            double speed,
            double targetWidth,
            double targetHeight) {
        return hitTick(
                yaw,
                pitch,
                tx,
                ty,
                tz,
                vx,
                vy,
                vz,
                speed,
                targetWidth,
                targetHeight,
                0.0,
                0.0,
                0.0,
                0);
    }

    static int hitTick(
            float yaw,
            float pitch,
            double tx,
            double ty,
            double tz,
            double vx,
            double vy,
            double vz,
            double speed,
            double targetWidth,
            double targetHeight,
            double shooterVx,
            double shooterVy,
            double shooterVz,
            int lagTicks) {
        int lag = Math.max(0, Math.min(3, lagTicks));
        return simulate(
                        yaw,
                        pitch,
                        tx,
                        ty,
                        tz,
                        vx,
                        vy,
                        vz,
                        speed,
                        Math.max(0.05, targetWidth) * 0.5,
                        Math.max(0.1, targetHeight) * 0.5,
                        -shooterVx * lag,
                        -shooterVy * lag,
                        -shooterVz * lag,
                        shooterVx,
                        shooterVy,
                        shooterVz)
                .hitTick();
    }

    private static Hit simulate(
            float yaw,
            float pitch,
            double tx,
            double ty,
            double tz,
            double targetVx,
            double targetVy,
            double targetVz,
            double speed,
            double halfWidth,
            double halfHeight,
            double originX,
            double originY,
            double originZ,
            double shooterVx,
            double shooterVy,
            double shooterVz) {
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double horizontal = Math.cos(pitchRad) * speed;
        double vx = -Math.sin(yawRad) * horizontal + shooterVx;
        double vy = -Math.sin(pitchRad) * speed + shooterVy;
        double vz = Math.cos(yawRad) * horizontal + shooterVz;
        double x = originX;
        double y = SPAWN_OFFSET_Y + originY;
        double z = originZ;
        double closest = Double.POSITIVE_INFINITY;
        int closestTick = -1;
        double previousX = x;
        double previousY = y;
        double previousZ = z;
        for (int tick = 1; tick <= MAX_SIM_TICKS; tick++) {
            previousX = x;
            previousY = y;
            previousZ = z;
            x += vx;
            y += vy;
            z += vz;
            vx *= DRAG;
            vy *= DRAG;
            vy -= GRAVITY;
            vz *= DRAG;
            double targetX = tx + targetVx * tick;
            double targetY = ty + targetVy * tick;
            double targetZ = tz + targetVz * tick;
            if (segmentHitsBox(
                    previousX,
                    previousY,
                    previousZ,
                    x,
                    y,
                    z,
                    targetX,
                    targetY,
                    targetZ,
                    halfWidth,
                    halfHeight)) {
                return new Hit(tick, 0.0, tick);
            }
            double dx = x - targetX;
            double dy = y - targetY;
            double dz = z - targetZ;
            double miss = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (miss < closest) {
                closest = miss;
                closestTick = tick;
            }
        }
        return new Hit(-1, closest, closestTick);
    }

    private static boolean segmentHitsBox(
            double x0,
            double y0,
            double z0,
            double x1,
            double y1,
            double z1,
            double cx,
            double cy,
            double cz,
            double halfWidth,
            double halfHeight) {
        double enter = 0.0;
        double exit = 1.0;
        double[] starts = {x0, y0, z0};
        double[] deltas = {x1 - x0, y1 - y0, z1 - z0};
        double[] min = {cx - halfWidth, cy - halfHeight, cz - halfWidth};
        double[] max = {cx + halfWidth, cy + halfHeight, cz + halfWidth};
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(deltas[axis]) < 1.0E-9) {
                if (starts[axis] < min[axis] || starts[axis] > max[axis]) {
                    return false;
                }
                continue;
            }
            double inverse = 1.0 / deltas[axis];
            double near = (min[axis] - starts[axis]) * inverse;
            double far = (max[axis] - starts[axis]) * inverse;
            if (near > far) {
                double swap = near;
                near = far;
                far = swap;
            }
            enter = Math.max(enter, near);
            exit = Math.min(exit, far);
            if (enter > exit) {
                return false;
            }
        }
        return exit >= 0.0 && enter <= 1.0;
    }

    private static int estimateFlight(double x, double z, double speed) {
        return Math.max(
                1,
                Math.min(
                        MAX_SIM_TICKS,
                        (int) Math.ceil(Math.hypot(x, z) / Math.max(0.1, speed))));
    }

    private record Hit(int hitTick, double miss, int closestTick) {}
}
