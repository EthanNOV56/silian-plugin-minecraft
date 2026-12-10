package dev.silian.client;

/**
 * One bounded nearby-drop pickup request. {@code filter} is an optional
 * namespace:path item id ({@code null} means any dropped item); {@code radius}
 * is the client-side scan radius around the player.
 *
 * <p>{@code walk} is additive and defaults to false: the historical primitive
 * only waits for vanilla auto-pickup, while {@code walk=true} additionally
 * navigates to a safe stand near a tracked drop using the existing L2
 * navigation/stand planners. It never decides on its own that a block break
 * must be followed by a pickup; L1/L0 callers choose that.
 */
public record PickupSpec(String filter, double radius, boolean walk) {
    static final double DEFAULT_RADIUS = 1.5;
    static final double MIN_RADIUS = 1.0;
    static final double MAX_RADIUS = 6.0;

    /** Legacy scan-only request. */
    public PickupSpec(String filter, double radius) {
        this(filter, radius, false);
    }
}
