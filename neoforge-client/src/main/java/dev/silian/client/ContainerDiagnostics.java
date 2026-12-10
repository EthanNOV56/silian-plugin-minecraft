package dev.silian.client;

/** Local-only container terminal diagnostics sink (never used for control decisions). */
@FunctionalInterface
interface ContainerDiagnostics {
    ContainerDiagnostics NONE = (correlationId, status) -> {};

    void record(String correlationId, ContainerStatus status);
}
