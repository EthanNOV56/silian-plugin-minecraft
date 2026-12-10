package dev.silian.client;

import com.google.gson.JsonObject;

/** Read-only status of the L2 single-block place primitive. */
public record PlaceStatus(
        String state,
        String block,
        int progress,
        String face,
        String error,
        String stopReason) {
    public static final String IDLE = "idle";
    public static final String PLACING = "placing";
    public static final String DONE = "done";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";

    static PlaceStatus idle() {
        return new PlaceStatus(IDLE, null, 0, null, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("block", block);
        json.addProperty("progress", progress);
        json.addProperty("face", face);
        json.addProperty("error", error);
        json.addProperty("stop_reason", stopReason);
        return json;
    }

    @Override
    public String toString() {
        return "PlaceStatus[state=" + state
                + ", block=" + block
                + ", progress=" + progress
                + ", face=" + face
                + ", error=" + error
                + ", stopReason=" + stopReason + "]";
    }
}
