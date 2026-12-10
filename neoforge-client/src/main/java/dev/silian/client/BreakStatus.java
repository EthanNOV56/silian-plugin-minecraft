package dev.silian.client;

import com.google.gson.JsonObject;

/** Read-only status of the L2 single-block break primitive. */
public record BreakStatus(
        String state,
        String block,
        int progress,
        String tool,
        String face,
        String error,
        String stopReason) {
    public static final String IDLE = "idle";
    public static final String BREAKING = "breaking";
    public static final String DONE = "done";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";

    static BreakStatus idle() {
        return new BreakStatus(IDLE, null, 0, null, null, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("block", block);
        json.addProperty("progress", progress);
        json.addProperty("tool", tool);
        json.addProperty("face", face);
        json.addProperty("error", error);
        json.addProperty("stop_reason", stopReason);
        return json;
    }

    @Override
    public String toString() {
        return "BreakStatus[state=" + state
                + ", block=" + block
                + ", progress=" + progress
                + ", tool=" + tool
                + ", face=" + face
                + ", error=" + error
                + ", stopReason=" + stopReason + "]";
    }
}
