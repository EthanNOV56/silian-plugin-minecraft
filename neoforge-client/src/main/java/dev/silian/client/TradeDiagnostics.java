package dev.silian.client;

/** Local-only merchant terminal diagnostics sink (never used for control decisions). */
@FunctionalInterface
interface TradeDiagnostics {
    TradeDiagnostics NONE = (correlationId, status) -> {};

    void record(String correlationId, TradeStatus status);
}
