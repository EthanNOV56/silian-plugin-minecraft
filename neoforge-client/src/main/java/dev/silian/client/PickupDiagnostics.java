package dev.silian.client;

/** Local-only pickup terminal diagnostics sink (never used for control decisions). */
@FunctionalInterface
interface PickupDiagnostics {
    PickupDiagnostics NONE = (correlationId, status) -> {};

    void record(String correlationId, PickupStatus status);
}
