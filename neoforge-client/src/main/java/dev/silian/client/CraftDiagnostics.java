package dev.silian.client;

/** Local-only craft terminal diagnostics sink (never used for control decisions). */
@FunctionalInterface
interface CraftDiagnostics {
    CraftDiagnostics NONE = (correlationId, status) -> {};

    void record(String correlationId, CraftStatus status);
}
