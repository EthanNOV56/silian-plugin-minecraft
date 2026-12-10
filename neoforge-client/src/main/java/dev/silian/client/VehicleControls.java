package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Immutable snapshot of the E6 vehicle control latch. The controller holds the
 * requested controls for a bounded wall-clock duration; {@code remaining_ms}
 * is recomputed at status time. {@code active=false} always means no input is
 * written to the client.
 *
 * <p>The booleans mirror mineflayer's {@code bot.setControlState} vocabulary
 * for the subset a riding player can steer with: forward/back/left/right/jump.
 * {@code stop} is represented by the inactive snapshot, not by a sixth flag.
 */
public record VehicleControls(
        boolean active,
        boolean forward,
        boolean back,
        boolean left,
        boolean right,
        boolean jump,
        long remainingMs) {
    public static final VehicleControls NONE =
            new VehicleControls(false, false, false, false, false, false, 0L);

    /** True when at least one movement control is currently held. */
    boolean any() {
        return forward || back || left || right || jump;
    }

    /** Vanilla forward impulse: forward=+1, back=-1, else 0. */
    float forwardImpulse() {
        return forward ? 1.0F : back ? -1.0F : 0.0F;
    }

    /** Vanilla left impulse: left=+1, right=-1, else 0. */
    float leftImpulse() {
        return left ? 1.0F : right ? -1.0F : 0.0F;
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("active", active);
        json.addProperty("forward", forward);
        json.addProperty("back", back);
        json.addProperty("left", left);
        json.addProperty("right", right);
        json.addProperty("jump", jump);
        json.addProperty("remaining_ms", remainingMs);
        return json;
    }
}
