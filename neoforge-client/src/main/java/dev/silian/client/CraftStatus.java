package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Read-only craft status exposed by /v1/craft/status and /v1/status. The
 * {@code placed} and {@code equipped} fields stay in the wire schema for
 * compatibility but are always false: crafting uses an existing station and
 * leaves the crafted results in the inventory.
 */
public record CraftStatus(
        String state,
        String item,
        int requested,
        int crafted,
        String recipeId,
        boolean recipeKnown,
        String method,
        String station,
        boolean placed,
        boolean equipped,
        String missing,
        String error,
        String stopReason) {
    public static final String IDLE = "idle";
    public static final String PREPARING = "preparing";
    public static final String OPENING = "opening";
    public static final String PLACING_RECIPE = "placing_recipe";
    public static final String CRAFTING = "crafting";
    public static final String CLOSING = "closing";
    public static final String ARRIVED = "arrived";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";
    public static final String DISCONNECTED = "disconnected";

    public static final String METHOD_NONE = "none";
    public static final String METHOD_RECIPE_BOOK = "recipe_book";
    public static final String METHOD_MANUAL = "manual";

    public static final String STATION_NONE = "none";
    public static final String STATION_INVENTORY = "inventory";
    public static final String STATION_TABLE = "table";

    static CraftStatus idle() {
        return new CraftStatus(IDLE, null, 0, 0, null, false, METHOD_NONE, STATION_NONE, false, false, null, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("item", item);
        json.addProperty("requested", requested);
        json.addProperty("crafted", crafted);
        json.addProperty("recipe_id", recipeId);
        json.addProperty("recipe_known", recipeKnown);
        json.addProperty("method", method);
        json.addProperty("station", station);
        json.addProperty("placed", placed);
        json.addProperty("equipped", equipped);
        json.addProperty("missing", missing);
        json.addProperty("error", error);
        json.addProperty("stop_reason", stopReason);
        return json;
    }

    @Override
    public String toString() {
        return "CraftStatus[state=" + state
                + ", item=" + item
                + ", requested=" + requested
                + ", crafted=" + crafted
                + ", recipeId=" + recipeId
                + ", recipeKnown=" + recipeKnown
                + ", method=" + method
                + ", station=" + station
                + ", placed=" + placed
                + ", equipped=" + equipped
                + ", missing=" + missing
                + ", error=" + error
                + ", stopReason=" + stopReason + "]";
    }
}
