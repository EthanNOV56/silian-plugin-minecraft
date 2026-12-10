package dev.silian.client;

import java.util.Objects;

/**
 * M4b1a home/protected-cell policy used by {@link ClientNavWorld#isProtected}.
 *
 * <p>The guard has two independent layers:
 *
 * <ol>
 *   <li><b>unconditional critical blocks</b>: block entities (chests,
 *       furnaces, crafting tables, ...), doors, beds, signs and liquid
 *       sources. These are never mined or built into, regardless of
 *       {@code protectHome} or a task override;</li>
 *   <li><b>direct load-bearing support</b>: the block immediately below a
 *       critical block or a falling block is protected too. M4b1a deliberately
 *       models only the vertical "block directly below" relation; wall-mounted
 *       signs/banners (side support) and hanging signs (support above) are not
 *       modeled, nor is any multi-block structural support. M4b1b or a later
 *       guard can add those facts;</li>
 *   <li><b>home radius</b>: every cell within {@link #radius()} blocks of the
 *       captured bed/world-spawn anchor is protected while
 *       {@code protectHome} is true. An explicit task override
 *       ({@link #allowHomeOverride()}) bypasses only this radius layer, never
 *       the critical-block layer.</li>
 * </ol>
 *
 * <p>Vanilla does not synchronise the individual client respawn point. The
 * capture therefore uses the nearest bed inside the bounded snapshot, else the
 * level's shared world spawn ({@link NavHomeAnchor}). A bed outside the snapshot
 * box is not discovered; navigation is also local to that box, so the only
 * exposure is a bed just outside the box whose radius still overlaps the box
 * edge. That limitation is documented in the M4b1a README section.
 *
 * <p>The guard is pure/read-only: it only reads the captured
 * {@link NavWorldSnapshot} flags. It never loads chunks, never mutates the
 * world and is safe on the A* worker.
 */
final class HomeGuard {

    /** Default home protection radius. */
    static final int DEFAULT_RADIUS = 16;
    /** Smallest accepted configured home radius. */
    static final int MIN_RADIUS = 1;
    /** Largest accepted configured home radius. */
    static final int MAX_RADIUS = 64;

    private static final HomeGuard DISABLED =
            new HomeGuard(null, NavHomeAnchor.none(), false, DEFAULT_RADIUS, false);

    private final NavWorldSnapshot world;
    private final NavHomeAnchor home;
    private final boolean protectHome;
    private final int radius;
    private final boolean allowHomeOverride;

    private HomeGuard(
            NavWorldSnapshot world,
            NavHomeAnchor home,
            boolean protectHome,
            int radius,
            boolean allowHomeOverride) {
        if (radius < MIN_RADIUS || radius > MAX_RADIUS) {
            throw new IllegalArgumentException("homeRadius must be " + MIN_RADIUS
                    + ".." + MAX_RADIUS + ": " + radius);
        }
        this.world = world;
        this.home = Objects.requireNonNull(home, "home");
        this.protectHome = protectHome;
        this.radius = radius;
        this.allowHomeOverride = allowHomeOverride;
    }

    /** A guard that protects nothing; used by legacy adapters and fake bodies. */
    static HomeGuard disabled() {
        return DISABLED;
    }

    /** Builds a guard from a full captured snapshot and the owner policy. */
    static HomeGuard from(
            NavSnapshot snapshot, boolean protectHome, int radius, boolean allowHomeOverride) {
        Objects.requireNonNull(snapshot, "snapshot");
        return new HomeGuard(
                snapshot.world(), snapshot.home(), protectHome, radius, allowHomeOverride);
    }

    /** Builds a guard from the world half plus an explicit anchor (tests/tools). */
    static HomeGuard of(
            NavWorldSnapshot world,
            NavHomeAnchor home,
            boolean protectHome,
            int radius,
            boolean allowHomeOverride) {
        return new HomeGuard(
                Objects.requireNonNull(world, "world"),
                home,
                protectHome,
                radius,
                allowHomeOverride);
    }

    /** Returns a copy with the explicit task override toggled. */
    HomeGuard withAllowHomeOverride(boolean value) {
        if (value == allowHomeOverride) {
            return this;
        }
        return new HomeGuard(world, home, protectHome, radius, value);
    }

    NavHomeAnchor home() {
        return home;
    }

    boolean protectsHome() {
        return protectHome && home.present();
    }

    int radius() {
        return radius;
    }

    boolean allowHomeOverride() {
        return allowHomeOverride;
    }

    /** True when this guard has a world to inspect. */
    boolean active() {
        return world != null;
    }

    /**
     * Returns whether the cell must not be mined or built on.
     *
     * <p>Outside the captured box (or an unloaded cell) the guard knows
     * nothing and returns false; the adapter's loaded/kind gates reject those
     * cells separately. Critical block checks are always active; the home
     * radius is only active when {@code protectHome} is true, the anchor is
     * present and the task override is off.
     */
    boolean isProtected(int x, int y, int z) {
        if (world == null
                || !world.isWithin(x, y, z)
                || world.kindAt(x, y, z) == NavBlockKind.UNLOADED) {
            return false;
        }
        int flags = world.flagsAt(x, y, z);
        if (NavCellFlags.any(flags, NavCellFlags.CRITICAL)) {
            return true;
        }
        int above = world.flagsAt(x, y + 1, z);
        if (NavCellFlags.any(above, NavCellFlags.SUPPORTED)) {
            // Direct load-bearing support only: do not drop a protected block
            // or a gravity-affected block by mining the cell directly under it.
            // Side/above wall-support relations are intentionally out of scope.
            return true;
        }
        if (!protectsHome() || allowHomeOverride) {
            return false;
        }
        long dx = (long) x - home.x();
        long dy = (long) y - home.y();
        long dz = (long) z - home.z();
        return dx * dx + dy * dy + dz * dz <= (long) radius * radius;
    }
}
