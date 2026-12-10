package dev.silian.client.nav;

import java.util.Objects;

/**
 * Read-only start-cell helpers for the controller/executor integration.
 *
 * <p>{@link #isNavigableCell} is the strict rule used for every ordinary
 * waypoint and for exact goals. It accepts a dry standing cell, a water node
 * when swimming is enabled, and a ladder/vine climb node when ladder movement
 * is enabled. {@link #isSupportedStartCell} is the
 * start-only tolerance ported from the v1
 * {@code dev.silian.client.NavGeometry.startFailureReason} rule, so a v2 run
 * may begin on a slab, stair, carpet or other non-full support. It must never
 * be used to accept an intermediate node or a goal.
 *
 * <p>The live adapter is responsible for the extra distinction the coarse
 * {@link NavWorld} cannot express: a core {@code SOLID} foot cell may be a
 * partial support or a full block the player is embedded in. Only a client
 * {@code OBSTACLE}/{@code WATER_SOLID} foot cell should enable the supported
 * start; an embedded full block must stay {@code INVALID_START}.
 */
public final class NavStart {

    private NavStart() {}

    /** Strict navigable cell: a dry stand or a valid water node. */
    public static boolean isNavigableCell(
            NavWorld world, int x, int y, int z, NavSettings settings) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(settings, "settings");
        return NavStanding.isNavigableCell(world, x, y, z, settings);
    }

    /**
     * Start-only tolerance for a supported column or a 3x3 edge-support cell.
     * Never relaxes an intermediate waypoint or a goal.
     */
    public static boolean isSupportedStartCell(
            NavWorld world, int x, int y, int z, NavSettings settings) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(settings, "settings");
        return NavStanding.isSupportedStartCell(world, x, y, z, settings);
    }
}
