package dev.silian.client;

import com.google.gson.JsonObject;

/** Full status for {@code POST /v1/status views.world} plus the summary embedded in {@code /v1/status}. */
public record WorldStatus(
        String state,
        String mode,
        String id,
        String name,
        boolean playerPresent,
        boolean paused,
        String error,
        long elapsedMs,
        boolean timedOut,
        boolean published) {
    public static final String DISABLED = "disabled";
    public static final String IDLE = "idle";
    public static final String OPENING = "opening";
    public static final String WAITING_PLAYER = "waiting_player";
    public static final String LOADED = "loaded";
    public static final String FAILED = "failed";

    static WorldStatus disabled(String mode) {
        return new WorldStatus(DISABLED, mode, null, null, false, false, null, 0, false, false);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("mode", mode);
        json.addProperty("id", id);
        json.addProperty("name", name);
        json.addProperty("player_present", playerPresent);
        json.addProperty("paused", paused);
        json.addProperty("error", error);
        json.addProperty("elapsed_ms", elapsedMs);
        json.addProperty("timed_out", timedOut);
        return json;
    }

    JsonObject toSummaryJson() {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        json.addProperty("name", name);
        json.addProperty("state", state);
        json.addProperty("published", published);
        return json;
    }

    @Override
    public String toString() {
        return "WorldStatus[state=" + state
                + ", mode=" + mode
                + ", id=" + id
                + ", name=" + name
                + ", playerPresent=" + playerPresent
                + ", paused=" + paused
                + ", error=" + error
                + ", elapsedMs=" + elapsedMs
                + ", timedOut=" + timedOut
                + ", published=" + published
                + "]";
    }
}
