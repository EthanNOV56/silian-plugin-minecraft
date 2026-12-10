package dev.silian.client;

/** Local-only break terminal diagnostics sink (never used for control decisions). */
@FunctionalInterface
interface BreakDiagnostics {
    BreakDiagnostics NONE = (correlationId, status) -> {};

    void record(String correlationId, BreakStatus status);
}
