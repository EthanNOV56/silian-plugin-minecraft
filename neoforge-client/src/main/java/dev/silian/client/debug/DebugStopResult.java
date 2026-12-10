package dev.silian.client.debug;

import com.google.gson.JsonObject;

/**
 * Result of {@code POST /v1/debug/stop}. A stop with no active session returns
 * the recorded {@code not_recording} marker instead of throwing, so the L1
 * caller can treat a repeated stop as a no-op without matching an HTTP error
 * string.
 */
public record DebugStopResult(
        boolean ok,
        String error,
        String session,
        String dir,
        long frames,
        long sections,
        long deltas,
        long bytes,
        long dropped,
        String stoppedAt,
        String stopReason) {

    public static final String NOT_RECORDING = "not_recording";

    public static DebugStopResult notRecording() {
        return new DebugStopResult(false, NOT_RECORDING, null, null, 0L, 0L, 0L, 0L, 0L, null, null);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("ok", ok);
        if (!ok) {
            json.addProperty("error", error);
            return json;
        }
        json.addProperty("session", session);
        json.addProperty("dir", dir);
        json.addProperty("frames", frames);
        json.addProperty("sections", sections);
        json.addProperty("deltas", deltas);
        json.addProperty("bytes", bytes);
        json.addProperty("dropped", dropped);
        json.addProperty("stopped_at", stoppedAt);
        json.addProperty("stop_reason", stopReason);
        return json;
    }
}
