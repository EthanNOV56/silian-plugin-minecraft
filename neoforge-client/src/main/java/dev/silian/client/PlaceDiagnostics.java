package dev.silian.client;

/** Local-only place status sink (never used for control decisions). */
@FunctionalInterface
interface PlaceDiagnostics {
    PlaceDiagnostics NONE = status -> {};

    void status(PlaceStatus status);
}
