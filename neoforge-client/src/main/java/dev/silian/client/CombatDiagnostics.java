package dev.silian.client;

/** Local-only combat diagnostics sink; never used for control decisions. */
@FunctionalInterface
interface CombatDiagnostics {
    CombatDiagnostics NONE = (correlationId, status) -> {};

    void record(String correlationId, CombatStatus status);
}
