package dev.silian.client;

/** Local-only smelt terminal diagnostics sink (never used for control decisions). */
@FunctionalInterface
interface SmeltDiagnostics {
    SmeltDiagnostics NONE = (correlationId, status) -> {};

    void record(String correlationId, SmeltStatus status);
}
