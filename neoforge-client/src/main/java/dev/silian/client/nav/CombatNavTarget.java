package dev.silian.client.nav;

/**
 * Immutable read-only combat target snapshot for {@link CombatNavigator}.
 *
 * <p>Coordinates are world-space feet coordinates using the same convention as
 * {@link NavPlayer}: {@code y} is the target's foot level. Velocities are in
 * blocks per tick and are informational for M3a; the combat planner does not
 * lead a moving target and the navigator re-plans from the latest snapshot.
 * {@code health} is informational as well: a target with {@code alive == false}
 * or non-positive health is treated as dead and cancels an active route.
 *
 * <p>{@code type} is optional. It is intended for the M3b controller and future
 * mode selection (for example ranged versus creeper profiles); M3a never reads
 * it. Passing {@code null}, a blank string, or an all-whitespace string stores
 * {@code null}.
 *
 * @param x target foot X
 * @param y target foot Y
 * @param z target foot Z
 * @param vx target velocity X in blocks per tick
 * @param vy target velocity Y in blocks per tick
 * @param vz target velocity Z in blocks per tick
 * @param health current health value; finite
 * @param alive whether the target is alive
 * @param type optional target type label, or {@code null}
 */
public record CombatNavTarget(
        double x,
        double y,
        double z,
        double vx,
        double vy,
        double vz,
        double health,
        boolean alive,
        String type) {

    public CombatNavTarget {
        requireFinite(x, "x");
        requireFinite(y, "y");
        requireFinite(z, "z");
        requireFinite(vx, "vx");
        requireFinite(vy, "vy");
        requireFinite(vz, "vz");
        requireFinite(health, "health");
        if (type != null && type.isBlank()) {
            type = null;
        }
    }

    /** Creates a target with a type label. */
    public CombatNavTarget(
            double x,
            double y,
            double z,
            double vx,
            double vy,
            double vz,
            double health,
            boolean alive) {
        this(x, y, z, vx, vy, vz, health, alive, null);
    }

    /** Creates a stationary target with an optional type label. */
    public CombatNavTarget(
            double x, double y, double z, double health, boolean alive, String type) {
        this(x, y, z, 0.0, 0.0, 0.0, health, alive, type);
    }

    /** Creates a stationary target without a type label. */
    public CombatNavTarget(double x, double y, double z, double health, boolean alive) {
        this(x, y, z, 0.0, 0.0, 0.0, health, alive, null);
    }

    /** True when the target is not alive or has non-positive health. */
    public boolean dead() {
        return !alive || health <= 0.0;
    }

    /** Horizontal speed implied by the velocity snapshot. */
    public double horizontalSpeed() {
        return Math.hypot(vx, vz);
    }

    /** Full 3D speed implied by the velocity snapshot. */
    public double speed() {
        return Math.sqrt(vx * vx + vy * vy + vz * vz);
    }

    /** Horizontal distance from this target to the given world point. */
    public double horizontalDistanceTo(double px, double pz) {
        return Math.hypot(x - px, z - pz);
    }

    /** Full 3D distance from this target to the given world point. */
    public double distanceTo(double px, double py, double pz) {
        double dx = x - px;
        double dy = y - py;
        double dz = z - pz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
    }
}
