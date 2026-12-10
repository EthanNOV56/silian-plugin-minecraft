package dev.silian.client.nav;

/**
 * One tick of horizontal movement intent produced by {@link NavPathFollower}.
 *
 * <p>{@code dx} and {@code dz} are a world-space horizontal unit vector, or
 * {@code (0, 0)} when there is no horizontal direction. The compact constructor
 * enforces this contract (length 1 within a small floating-point tolerance, or
 * exactly zero). The live adapter is expected to rotate this vector into the
 * player's local forward/left input using the player's current yaw. The follower
 * never turns the camera itself.
 *
 * <p>{@code jump}, {@code sprint} and {@code sneak} are key intents.
 * {@code stop} is {@code true} only when the follower is already terminal
 * (arrived, cancelled, or requesting a replan) or is waiting at the final
 * waypoint for a landing. An active follower may return a zero horizontal
 * vector with {@code stop == false}; for example an exact vertical swim or drop
 * still needs the physics tick to run.
 *
 * <p>B4a adds the {@code sneak} intent for the live backplace executor. The pure
 * follower never sneaks; the engine sets it only while
 * {@link dev.silian.client.nav.NavBlockExecutor#backingOff()} or while a
 * backplace placement is being confirmed, so the live adapter can hold shift
 * without changing any non-backplace route.
 *
 * @param dx world-space horizontal X component, finite
 * @param dz world-space horizontal Z component, finite
 * @param jump whether the jump key should be pressed this tick
 * @param sprint whether the sprint key should be held this tick
 * @param stop whether the adapter should stop navigation input this tick
 * @param sneak whether the sneak/shift key should be held this tick
 */
public record NavInput(
        double dx, double dz, boolean jump, boolean sprint, boolean stop, boolean sneak) {

    /**
     * Pre-B4a constructor: no sneak intent. Kept so existing followers, combat
     * navigators and tests stay source compatible.
     */
    public NavInput(double dx, double dz, boolean jump, boolean sprint, boolean stop) {
        this(dx, dz, jump, sprint, stop, false);
    }

    /** No movement and no keys. */
    public static final NavInput NONE = new NavInput(0.0, 0.0, false, false, false);

    /** No movement and an explicit stop request. */
    public static final NavInput STOP = new NavInput(0.0, 0.0, false, false, true);

    public NavInput {
        if (!Double.isFinite(dx) || !Double.isFinite(dz)) {
            throw new IllegalArgumentException("direction must be finite: " + dx + "," + dz);
        }
        double lengthSquared = dx * dx + dz * dz;
        if (lengthSquared != 0.0 && Math.abs(lengthSquared - 1.0) > 1.0e-9) {
            throw new IllegalArgumentException(
                    "direction must be a unit vector or zero: " + dx + "," + dz);
        }
    }

    /** Creates a non-stopping input. */
    public static NavInput of(double dx, double dz, boolean jump, boolean sprint) {
        return new NavInput(dx, dz, jump, sprint, false, false);
    }

    /** Creates a non-stopping input with an explicit sneak intent. */
    public static NavInput of(
            double dx, double dz, boolean jump, boolean sprint, boolean sneak) {
        return new NavInput(dx, dz, jump, sprint, false, sneak);
    }

    /** True when this input has a non-zero horizontal direction. */
    public boolean moving() {
        return dx != 0.0 || dz != 0.0;
    }
}
