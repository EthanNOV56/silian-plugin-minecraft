package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Read-only smelt status exposed by /v1/smelt/status and /v1/status. The
 * {@code placed} field stays in the wire schema for compatibility but is always
 * false: smelting uses an existing furnace and never places one.
 */
public record SmeltStatus(
        String state,
        String input,
        String fuel,
        int requested,
        int inserted,
        int collected,
        boolean lit,
        double burnProgress,
        double cookProgress,
        boolean placed,
        String error,
        String stopReason) {
    public static final String IDLE = "idle";
    public static final String OPENING = "opening";
    public static final String INSERTING = "inserting";
    public static final String SMELTING = "smelting";
    public static final String COLLECTING = "collecting";
    public static final String CLOSING = "closing";
    public static final String ARRIVED = "arrived";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";
    public static final String DISCONNECTED = "disconnected";

    static SmeltStatus idle() {
        return new SmeltStatus(IDLE, null, null, 0, 0, 0, false, 0.0, 0.0, false, null, null);
    }

    static SmeltStatus starting(String input, String fuel, int requested) {
        return new SmeltStatus(OPENING, input, fuel, requested, 0, 0, false, 0.0, 0.0, false, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("input", input);
        json.addProperty("fuel", fuel);
        json.addProperty("requested", requested);
        json.addProperty("inserted", inserted);
        json.addProperty("collected", collected);
        json.addProperty("lit", lit);
        json.addProperty("burn_progress", burnProgress);
        json.addProperty("cook_progress", cookProgress);
        json.addProperty("placed", placed);
        json.addProperty("error", error);
        json.addProperty("stop_reason", stopReason);
        return json;
    }

    @Override
    public String toString() {
        return "SmeltStatus[state=" + state
                + ", input=" + input
                + ", fuel=" + fuel
                + ", requested=" + requested
                + ", inserted=" + inserted
                + ", collected=" + collected
                + ", lit=" + lit
                + ", burnProgress=" + burnProgress
                + ", cookProgress=" + cookProgress
                + ", placed=" + placed
                + ", error=" + error
                + ", stopReason=" + stopReason + "]";
    }
}
