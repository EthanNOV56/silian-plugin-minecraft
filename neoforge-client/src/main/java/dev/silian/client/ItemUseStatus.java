package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Terminal/in-progress status for one item-use action. Auto-food keeps the
 * eat-specific states; an explicit slot/item use uses only the generic states.
 * The record intentionally carries no coordinates, UUIDs or player names.
 */
public record ItemUseStatus(String state, Integer slot, String item, String error) {
    public static final String STARTED = "started";
    public static final String EATING = "eating";
    public static final String USING = "using";
    public static final String DONE = "done";
    public static final String INTERRUPTED = "interrupted";
    public static final String NOT_HUNGRY = "not_hungry";
    public static final String NO_FOOD = "no_food";
    public static final String NO_ITEM = "no_item";
    public static final String NOT_USABLE = "not_usable";

    static ItemUseStatus idle() {
        return new ItemUseStatus(null, null, null, null);
    }

    boolean active() {
        return STARTED.equals(state) || EATING.equals(state) || USING.equals(state);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        if (state != null) {
            json.addProperty("state", state);
        }
        if (slot != null) {
            json.addProperty("slot", slot);
        }
        if (item != null) {
            json.addProperty("item", item);
        }
        if (error != null) {
            json.addProperty("error", error);
        }
        return json;
    }
}
