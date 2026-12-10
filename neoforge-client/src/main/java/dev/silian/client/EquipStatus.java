package dev.silian.client;

import com.google.gson.JsonObject;

/** Short-lived equip state exposed by /v1/equip and helper logs. */
public record EquipStatus(String state, String item, int slot, String error) {
    public static final String IDLE = "idle";
    public static final String APPLYING = "applying";
    public static final String DONE = "done";
    public static final String FAILED = "failed";

    static EquipStatus idle() {
        return new EquipStatus(IDLE, null, -1, null);
    }

    static EquipStatus applying(String item, int slot) {
        return new EquipStatus(APPLYING, item, slot, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("item", item);
        json.addProperty("slot", slot);
        json.addProperty("error", error);
        return json;
    }

    @Override
    public String toString() {
        return "EquipStatus[state=" + state + ", item=" + item + ", slot=" + slot + ", error=" + error + "]";
    }
}
