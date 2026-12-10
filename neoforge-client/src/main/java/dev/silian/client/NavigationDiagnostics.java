package dev.silian.client;

import com.google.gson.JsonObject;

/** Local-only navigation diagnostics sink (never used for control decisions). */
@FunctionalInterface
interface NavigationDiagnostics {
    NavigationDiagnostics NONE = (correlationId, event, details) -> {};

    void record(String correlationId, String event, JsonObject details);
}
