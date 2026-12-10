package dev.silian.client;

import com.google.gson.JsonObject;

/** Public movement snapshot embedded in /v1/status and /v1/move. */
public record MovementStatus(String state, String direction, long remainingMs) {
    public static final String IDLE = "idle";
    public static final String MOVING = "moving";

    static MovementStatus idle() {
        return new MovementStatus(IDLE, null, 0L);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("direction", direction);
        json.addProperty("remaining_ms", remainingMs);
        return json;
    }

    @Override
    public String toString() {
        return "MovementStatus[state=" + state
                + ", direction=" + direction
                + ", remainingMs=" + remainingMs
                + "]";
    }
}
