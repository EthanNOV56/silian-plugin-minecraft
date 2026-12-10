package dev.silian.client;

import com.google.gson.JsonObject;

/** Read-only status for the async inventory move/drop controller. */
public record InventoryActionStatus(
        String state,
        String action,
        int fromSlot,
        int toSlot,
        int slot,
        int requested,
        int moved,
        int dropped,
        String error,
        String stopReason) {
    public static final String IDLE = "idle";
    public static final String APPLYING = "applying";
    public static final String DONE = "done";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";
    public static final String DISCONNECTED = "disconnected";

    public static final String ACTION_NONE = "none";
    public static final String ACTION_MOVE = "move";
    public static final String ACTION_DROP = "drop";

    static InventoryActionStatus idle() {
        return new InventoryActionStatus(
                IDLE, ACTION_NONE, -1, -1, -1, 0, 0, 0, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("action", action);
        json.addProperty("from_slot", fromSlot);
        json.addProperty("to_slot", toSlot);
        json.addProperty("slot", slot);
        json.addProperty("requested", requested);
        json.addProperty("moved", moved);
        json.addProperty("dropped", dropped);
        json.addProperty("error", error);
        json.addProperty("stop_reason", stopReason);
        return json;
    }

    @Override
    public String toString() {
        return "InventoryActionStatus[state=" + state
                + ", action=" + action
                + ", fromSlot=" + fromSlot
                + ", toSlot=" + toSlot
                + ", slot=" + slot
                + ", requested=" + requested
                + ", moved=" + moved
                + ", dropped=" + dropped
                + ", error=" + error
                + ", stopReason=" + stopReason + "]";
    }
}
