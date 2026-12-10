package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Cheap, per-tick elytra motion facts. Everything here is a public vanilla
 * getter on {@code LocalPlayer}; no block or entity scan is performed, so the
 * controller may sample it every client tick.
 *
 * <p>{@code gliding} and {@code fall_flying} both expose
 * {@code LivingEntity.isFallFlying()} (the shared flag 7 the server owns and
 * the client mirrors). {@code pose} is the vanilla pose name, so a caller can
 * tell the FALL_FLYING pose from swimming/crouching. {@code ground_distance}
 * is the bounded downward distance to the first collision shape below the
 * player (at most {@link #GROUND_SCAN_DEPTH} blocks; the cap is reported as
 * the computed distance when no ground is found inside it).
 */
public record ElytraMotion(
        double x,
        double y,
        double z,
        double eyeY,
        float yaw,
        float pitch,
        double vx,
        double vy,
        double vz,
        double horizontalSpeed,
        double verticalSpeed,
        boolean onGround,
        boolean fallFlying,
        String pose,
        int fallFlyingTicks,
        double altitude,
        double groundDistance,
        int minY,
        int maxY,
        int tickCount) {

    /** Bounded downward scan used for {@code ground_distance}. */
    static final int GROUND_SCAN_DEPTH = 64;
    /** Bounded upward scan used for the {@code headroom} hazard fact. */
    static final int HEADROOM_SCAN_HEIGHT = 8;

    static final ElytraMotion EMPTY = new ElytraMotion(
            0.0, 0.0, 0.0, 0.0, 0.0F, 0.0F, 0.0, 0.0, 0.0, 0.0, 0.0,
            false, false, "standing", 0, 0.0, 0.0, 0, 0, 0);

    public ElytraMotion {
        if (pose == null) {
            pose = "standing";
        }
    }

    boolean gliding() {
        return fallFlying;
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("z", z);
        json.addProperty("eye_y", eyeY);
        json.addProperty("yaw", yaw);
        json.addProperty("pitch", pitch);
        JsonObject velocity = new JsonObject();
        velocity.addProperty("x", vx);
        velocity.addProperty("y", vy);
        velocity.addProperty("z", vz);
        velocity.addProperty("horizontal", horizontalSpeed);
        velocity.addProperty("vertical", verticalSpeed);
        json.add("velocity", velocity);
        json.addProperty("on_ground", onGround);
        json.addProperty("gliding", gliding());
        json.addProperty("fall_flying", fallFlying);
        json.addProperty("pose", pose);
        json.addProperty("fall_flying_ticks", fallFlyingTicks);
        json.addProperty("altitude", altitude);
        json.addProperty("ground_distance", groundDistance);
        json.addProperty("min_y", minY);
        json.addProperty("max_y", maxY);
        json.addProperty("tick_count", tickCount);
        return json;
    }
}
