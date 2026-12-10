package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Pure, bounded predictor for <em>incoming</em> projectiles. It consumes an
 * immutable client-side snapshot (position, velocity, type, owner, in-ground)
 * and simulates the vanilla tick recurrence against a target AABB. It never
 * reads the world, the clock or an entity.
 *
 * <p>The recurrence is the 1.21 one ported from reference client physics, not
 * invented here:
 *
 * <ul>
 *   <li>{@code AbstractArrow.tick}: {@code pos += v; v *= .99; vy -= .05}.
 *       Meteor's {@code ProjectileEntitySimulator.tick} documents the same
 *       order for arrows and LiquidBounce's {@code TrajectoryInfo.PERSISTENT}
 *       carries {@code gravity=0.05, drag=0.99}.</li>
 *   <li>{@code ThrowableProjectile.tick} (snowball/egg/potion/pearl/exp
 *       bottle): {@code gravity=0.03, drag=0.99} (Meteor {@code SNOWBALL}/
 *       {@code EGG}, LiquidBounce {@code TrajectoryInfo.GENERIC}).</li>
 *   <li>{@code ThrownTrident}: arrow recurrence with
 *       {@code gravity=0.05, drag=0.99} (Meteor {@code TRIDENT}).</li>
 * </ul>
 *
 * <p>Unlike the aiming solver ({@link CombatBallistics}, which searches for a
 * launch angle) this simulates the already-spawned entity from server-provided
 * velocity. Mineflayer does not extrapolate arrows itself; it exposes the
 * server {@code entity_velocity}/{@code sync_entity_position} velocity fact
 * ({@code mineflayer/lib/plugins/entities.js}), which is exactly the input
 * used here. When that fact is absent (NaN/zero velocity), the type is
 * unknown, or the entity is in ground, no prediction is produced.
 *
 * <p>Latency: the client packet position trails the authoritative server
 * position by roughly one-way latency. {@code latencyTicks} shifts the impact
 * estimate earlier (clamped at zero) so a stale packet cannot make the shield
 * react late. One tick is the conservative default; the value is configurable
 * and bounded so a bad ping estimate cannot stall normal fighting.
 */
final class ProjectilePredictor {
    /** Arrow/trident gravity per tick. */
    static final double ARROW_GRAVITY = 0.05;
    /** Arrow/trident horizontal and vertical drag. */
    static final double ARROW_DRAG = 0.99;
    /** Snowball/egg/potion/pearl/exp-bottle gravity per tick. */
    static final double THROWABLE_GRAVITY = 0.03;
    /** Snowball/egg/potion/pearl/exp-bottle drag. */
    static final double THROWABLE_DRAG = 0.99;

    /** Player collision box used for the incoming target. */
    static final double PLAYER_WIDTH = 0.6;
    static final double PLAYER_HEIGHT = 1.8;
    /**
     * Same inflation the legacy linear parry used: covers sampling jitter and
     * one tick of player movement without turning near-misses into hits.
     */
    static final double HITBOX_INFLATE = 0.3;

    static final int MAX_TICKS = 100;
    static final double MIN_SPEED = 1.0E-4;
    static final int DEFAULT_LATENCY_TICKS = 1;
    static final int MAX_LATENCY_TICKS = 5;
    /** Bounded projectile scan range around the player. */
    static final int SCAN_RANGE = 32;

    private ProjectilePredictor() {}

    /** Entity type ids that share a vanilla tick recurrence. */
    enum Kind {
        ARROW("minecraft:arrow", ARROW_GRAVITY, ARROW_DRAG, true),
        SPECTRAL_ARROW("minecraft:spectral_arrow", ARROW_GRAVITY, ARROW_DRAG, true),
        TRIDENT("minecraft:trident", ARROW_GRAVITY, ARROW_DRAG, true),
        SNOWBALL("minecraft:snowball", THROWABLE_GRAVITY, THROWABLE_DRAG, false),
        EGG("minecraft:egg", THROWABLE_GRAVITY, THROWABLE_DRAG, false),
        ENDER_PEARL("minecraft:ender_pearl", THROWABLE_GRAVITY, THROWABLE_DRAG, false),
        SPLASH_POTION("minecraft:splash_potion", THROWABLE_GRAVITY, THROWABLE_DRAG, false),
        LINGERING_POTION("minecraft:lingering_potion", THROWABLE_GRAVITY, THROWABLE_DRAG, false),
        EXPERIENCE_BOTTLE("minecraft:experience_bottle", THROWABLE_GRAVITY, THROWABLE_DRAG, false);

        private final String typeId;
        private final double gravity;
        private final double drag;
        private final boolean arrow;

        Kind(String typeId, double gravity, double drag, boolean arrow) {
            this.typeId = typeId;
            this.gravity = gravity;
            this.drag = drag;
            this.arrow = arrow;
        }

        String typeId() {
            return typeId;
        }

        double gravity() {
            return gravity;
        }

        double drag() {
            return drag;
        }

        /** Arrow/trident-like damage carrier; throwables are knockback only. */
        boolean arrow() {
            return arrow;
        }

        static Kind of(String type) {
            if (type == null || type.isBlank()) {
                return null;
            }
            for (Kind kind : values()) {
                if (kind.typeId.equals(type)) {
                    return kind;
                }
            }
            return null;
        }
    }

    /** One immutable client-side projectile fact; never leaves the client thread. */
    record Snapshot(
            String type,
            double x,
            double y,
            double z,
            double vx,
            double vy,
            double vz,
            UUID ownerUuid,
            boolean inGround) {}

    /** Axis-aligned target box in world coordinates. */
    record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        Box {
            if (minX > maxX) {
                throw new IllegalArgumentException("minX > maxX");
            }
            if (minY > maxY) {
                throw new IllegalArgumentException("minY > maxY");
            }
            if (minZ > maxZ) {
                throw new IllegalArgumentException("minZ > maxZ");
            }
        }

        static Box player(double x, double feetY, double z) {
            return of(x, feetY, z, PLAYER_WIDTH, PLAYER_HEIGHT, HITBOX_INFLATE);
        }

        static Box player(double x, double feetY, double z, double width, double height) {
            return of(x, feetY, z, width, height, HITBOX_INFLATE);
        }

        static Box of(
                double x,
                double feetY,
                double z,
                double width,
                double height,
                double inflate) {
            double half = Math.max(0.05, width) * 0.5 + Math.max(0.0, inflate);
            double top = feetY + Math.max(0.1, height) + Math.max(0.0, inflate);
            return new Box(
                    x - half,
                    feetY - Math.max(0.0, inflate),
                    z - half,
                    x + half,
                    top,
                    z + half);
        }
    }

    /**
     * One predicted hit. {@code impactTicks} is the whole number of client
     * ticks until the swept segment first touches the box, already reduced by
     * the configured latency and clamped at zero. The point is the slab entry
     * point on the swept segment.
     */
    record Prediction(
            String type,
            Kind kind,
            UUID ownerUuid,
            int impactTicks,
            double impactX,
            double impactY,
            double impactZ,
            double sourceX,
            double sourceY,
            double sourceZ,
            double speed) {
        boolean arrowLike() {
            return kind != null && kind.arrow();
        }
    }

    /**
     * Predicts the first hit for one snapshot, or {@code null} when the fact is
     * insufficient (unknown type/velocity, in-ground) or the trajectory never
     * touches the box inside {@link #MAX_TICKS}.
     */
    static Prediction predict(Snapshot snapshot, Box box, int latencyTicks) {
        if (snapshot == null || box == null) {
            return null;
        }
        if (snapshot.inGround()) {
            return null;
        }
        Kind kind = Kind.of(snapshot.type());
        if (kind == null) {
            return null;
        }
        double vx = snapshot.vx();
        double vy = snapshot.vy();
        double vz = snapshot.vz();
        if (!Double.isFinite(vx)
                || !Double.isFinite(vy)
                || !Double.isFinite(vz)
                || !Double.isFinite(snapshot.x())
                || !Double.isFinite(snapshot.y())
                || !Double.isFinite(snapshot.z())) {
            return null;
        }
        double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (speed < MIN_SPEED) {
            // The server did not expose a usable velocity yet; a zero vector
            // is "unknown", not a stationary arrow at the player's feet.
            return null;
        }
        int latency = Math.max(0, Math.min(MAX_LATENCY_TICKS, latencyTicks));
        double x = snapshot.x();
        double y = snapshot.y();
        double z = snapshot.z();
        double drag = kind.drag();
        double gravity = kind.gravity();
        for (int tick = 1; tick <= MAX_TICKS; tick++) {
            double previousX = x;
            double previousY = y;
            double previousZ = z;
            x += vx;
            y += vy;
            z += vz;
            vx *= drag;
            vy *= drag;
            vy -= gravity;
            vz *= drag;
            double enter = segmentEnter(previousX, previousY, previousZ, x, y, z, box);
            if (enter >= 0.0) {
                double hitX = previousX + (x - previousX) * enter;
                double hitY = previousY + (y - previousY) * enter;
                double hitZ = previousZ + (z - previousZ) * enter;
                int impactTicks = Math.max(0, tick - latency);
                return new Prediction(
                        kind.typeId,
                        kind,
                        snapshot.ownerUuid(),
                        impactTicks,
                        hitX,
                        hitY,
                        hitZ,
                        snapshot.x(),
                        snapshot.y(),
                        snapshot.z(),
                        speed);
            }
        }
        return null;
    }

    /**
     * Predicts every projectile, sorted by impact ticks then type so callers
     * and tests have a deterministic "nearest first" list.
     */
    static List<Prediction> predictAll(List<Snapshot> snapshots, Box box, int latencyTicks) {
        if (snapshots == null || snapshots.isEmpty() || box == null) {
            return List.of();
        }
        List<Prediction> predictions = new ArrayList<>();
        for (Snapshot snapshot : snapshots) {
            Prediction prediction = predict(snapshot, box, latencyTicks);
            if (prediction != null) {
                predictions.add(prediction);
            }
        }
        predictions.sort(Comparator.comparingInt(Prediction::impactTicks)
                .thenComparing(prediction -> prediction.type() == null ? "" : prediction.type()));
        return List.copyOf(predictions);
    }

    /** Nearest predicted hit, or {@code null} when none can hit. */
    static Prediction nearest(List<Prediction> predictions) {
        Prediction best = null;
        if (predictions == null) {
            return null;
        }
        for (Prediction prediction : predictions) {
            if (prediction == null) {
                continue;
            }
            if (best == null
                    || prediction.impactTicks() < best.impactTicks()
                    || (prediction.impactTicks() == best.impactTicks()
                            && prediction.type() != null
                            && (best.type() == null
                                    || prediction.type().compareTo(best.type()) < 0))) {
                best = prediction;
            }
        }
        return best;
    }

    /** Slab entry parameter in [0,1], or -1 on a miss. */
    private static double segmentEnter(
            double x0,
            double y0,
            double z0,
            double x1,
            double y1,
            double z1,
            Box box) {
        double enter = 0.0;
        double exit = 1.0;
        double[] starts = {x0, y0, z0};
        double[] deltas = {x1 - x0, y1 - y0, z1 - z0};
        double[] min = {box.minX(), box.minY(), box.minZ()};
        double[] max = {box.maxX(), box.maxY(), box.maxZ()};
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(deltas[axis]) < 1.0E-9) {
                if (starts[axis] < min[axis] || starts[axis] > max[axis]) {
                    return -1.0;
                }
                continue;
            }
            double inverse = 1.0 / deltas[axis];
            double near = (min[axis] - starts[axis]) * inverse;
            double far = (max[axis] - starts[axis]) * inverse;
            if (near > far) {
                double swap = near;
                near = far;
                far = swap;
            }
            enter = Math.max(enter, near);
            exit = Math.min(exit, far);
            if (enter > exit) {
                return -1.0;
            }
        }
        return exit >= 0.0 && enter <= 1.0 ? Math.max(0.0, enter) : -1.0;
    }

    /** Convenience for tests and diagnostics: the nearest hit tick or -1. */
    static int nearestImpactTicks(List<Prediction> predictions) {
        Prediction nearest = nearest(predictions);
        return nearest == null ? -1 : nearest.impactTicks();
    }
}
