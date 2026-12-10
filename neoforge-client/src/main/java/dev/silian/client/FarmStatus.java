package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Status of one farm primitive. One-shot operations (plant/bonemeal/till/feed)
 * settle immediately as {@code done}; harvest reports {@code breaking} until
 * the shared break controller confirms the crop block became air. A rejected
 * preflight is thrown as a typed {@link ClientException} and recorded in
 * {@code reason} when a later status poll reads the controller.
 */
public record FarmStatus(
        String action,
        String state,
        String reason,
        String item,
        String block,
        Integer entityId,
        Integer x,
        Integer y,
        Integer z,
        Integer age,
        Integer maxAge,
        Boolean ready) {
    public static final String IDLE = "idle";
    public static final String DONE = "done";
    public static final String BREAKING = "breaking";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";

    public static final String ACTION_PLANT = "plant";
    public static final String ACTION_HARVEST = "harvest";
    public static final String ACTION_BONEMEAL = "bonemeal";
    public static final String ACTION_FEED = "feed";
    public static final String ACTION_TILL = "till";

    static FarmStatus idle() {
        return new FarmStatus(null, IDLE, null, null, null, null, null, null, null, null, null, null);
    }

    boolean active() {
        return BREAKING.equals(state);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        if (action != null) {
            json.addProperty("action", action);
        }
        if (state != null) {
            json.addProperty("state", state);
        }
        if (reason != null) {
            json.addProperty("reason", reason);
        }
        if (item != null) {
            json.addProperty("item", item);
        }
        if (block != null) {
            json.addProperty("block", block);
        }
        if (entityId != null) {
            json.addProperty("entity_id", entityId);
        }
        if (x != null) {
            json.addProperty("x", x);
        }
        if (y != null) {
            json.addProperty("y", y);
        }
        if (z != null) {
            json.addProperty("z", z);
        }
        if (age != null) {
            json.addProperty("age", age);
        }
        if (maxAge != null) {
            json.addProperty("max_age", maxAge);
        }
        if (ready != null) {
            json.addProperty("ready", ready);
        }
        return json;
    }
}
