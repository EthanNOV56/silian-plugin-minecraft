package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Read-only snapshot of the E7 steering latch. {@code active=false} always
 * means the primitive writes no rotation/jump input. {@code kind} is
 * {@code glide}, {@code land} or {@code takeoff}; {@code pitch}/{@code yaw}
 * are the target look angles (null outside a rotation pulse) and
 * {@code target} is the fixed landing stand for a land pulse.
 *
 * <p>{@code remaining_ms} is recomputed on every status read, so an expired
 * pulse never reports a stale active latch.
 */
public record ElytraControls(
        boolean active,
        String kind,
        boolean jump,
        Float pitch,
        Float yaw,
        Integer targetX,
        Integer targetY,
        Integer targetZ,
        long remainingMs) {

    public static final ElytraControls NONE =
            new ElytraControls(false, null, false, null, null, null, null, null, 0L);

    boolean rotating() {
        return pitch != null && yaw != null;
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("active", active);
        json.addProperty("kind", kind);
        json.addProperty("jump", jump);
        json.addProperty("pitch", pitch);
        json.addProperty("yaw", yaw);
        if (targetX == null || targetY == null || targetZ == null) {
            json.add("target", JsonNull.INSTANCE);
        } else {
            JsonObject target = new JsonObject();
            target.addProperty("x", targetX);
            target.addProperty("y", targetY);
            target.addProperty("z", targetZ);
            json.add("target", target);
        }
        json.addProperty("remaining_ms", remainingMs);
        return json;
    }
}
