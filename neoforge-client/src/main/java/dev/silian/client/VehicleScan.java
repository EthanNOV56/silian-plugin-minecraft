package dev.silian.client;

import java.util.List;

/**
 * Bounded nearby-vehicle scan result. The body caps the captured entity count
 * at the requested maximum and sets {@code truncated} when more supported
 * vehicles existed than were returned; no unbounded entity list ever crosses
 * into the view or the controller.
 */
record VehicleScan(List<VehicleFact> vehicles, boolean truncated) {
    VehicleScan {
        vehicles = vehicles == null ? List.of() : List.copyOf(vehicles);
    }

    static VehicleScan empty() {
        return new VehicleScan(List.of(), false);
    }
}
