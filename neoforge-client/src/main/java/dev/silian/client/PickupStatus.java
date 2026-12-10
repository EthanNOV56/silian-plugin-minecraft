package dev.silian.client;

import com.google.gson.JsonObject;

/** Read-only status of the L2 nearby-drop pickup primitive. */
public record PickupStatus(
        String state,
        String filter,
        double radius,
        int remaining,
        int collected,
        String error,
        String stopReason) {
    public static final String IDLE = "idle";
    public static final String PICKING = "picking";
    public static final String DONE = "done";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";

    static PickupStatus idle() {
        return new PickupStatus(IDLE, null, PickupSpec.DEFAULT_RADIUS, 0, 0, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("filter", filter);
        json.addProperty("radius", radius);
        json.addProperty("remaining", remaining);
        json.addProperty("collected", collected);
        json.addProperty("error", error);
        json.addProperty("stop_reason", stopReason);
        return json;
    }

    @Override
    public String toString() {
        return "PickupStatus[state=" + state
                + ", filter=" + filter
                + ", radius=" + radius
                + ", remaining=" + remaining
                + ", collected=" + collected
                + ", error=" + error
                + ", stopReason=" + stopReason + "]";
    }
}
