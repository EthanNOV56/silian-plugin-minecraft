package dev.silian.client.debug;

import com.google.gson.JsonObject;

/**
 * Idempotent result of {@code POST /v1/debug/start}. Starting while a session
 * is already recording returns the same session, directory, trace id and start
 * timestamp without creating files.
 */
public record DebugStartResult(String session, String dir, String startedAt, String traceId) {

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        json.addProperty("session", session);
        json.addProperty("dir", dir);
        json.addProperty("started_at", startedAt);
        json.addProperty("trace_id", traceId);
        return json;
    }
}
