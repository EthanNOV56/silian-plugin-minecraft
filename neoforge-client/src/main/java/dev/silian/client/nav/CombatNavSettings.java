package dev.silian.client.nav;

import java.util.Objects;

/**
 * Immutable tuning for {@link CombatNavigator} and {@link AStarCombatPlanner}.
 *
 * <p>Ranges are world-space block distances measured between feet positions.
 * The defaults are deliberately conservative and match the existing movement
 * graph: water and parkour are disabled, drops are limited to the NavSettings
 * default of three blocks, and a single A* search is bounded by 20,000 expanded
 * nodes / 500 ms.
 *
 * <p>{@link #chaseRange()} is the "inside melee reach" threshold used for the
 * CHASE terminal reason; {@link #holdRange()} is the slightly wider band at
 * which {@link CombatNavigator} stops an active CHASE route. Both are
 * non-negative and {@code chaseRange <= holdRange}.
 *
 * <p>{@link #kiteRange()} is the preferred horizontal standoff distance from the
 * target. The default {@code 10.0} sits in the recommended 8-12 block ranged /
 * creeper band; KITE routes always target that radial distance (they close when
 * the player is farther out and back away when closer). The value itself is not
 * clamped to the band so callers can test other weapon ranges.
 *
 * <p>{@link #retreatDistance()} is the minimum radial distance a RETREAT route
 * tries to reach. The navigator does not plan while the player is already at
 * least {@code retreatDistance - arrivalTolerance} away, so being knocked out
 * beyond the minimum does not produce a route back toward the target. A direct
 * planner call with a player already farther than {@code retreatDistance} gets a
 * one-block goal on the player's own cell.
 *
 * <p>{@link #retargetTicks()} and {@link #targetMoveThreshold()} control
 * replanning: a route is re-planned when the target has moved more than the
 * threshold (3D Euclidean distance from the target snapshot used for the last
 * plan) or when the tick interval elapses. Arrival is latched, so a stationary
 * target does not cause a no-op replan every interval after the route ends.
 * {@link #arrivalTolerance()} is the player displacement from the arrival point
 * that also breaks the latch, so being knocked away re-enters KITE/RETREAT/
 * CHASE planning. A target move beyond the threshold or a mode change resumes
 * planning as well.
 *
 * <p>{@link #planRetryCooldownTicks()} is the failure backoff: after the planner
 * returns null/empty or throws, the navigator waits this many ticks before the
 * next automatic attempt instead of running a full A* on every tick. A
 * sufficiently large target move during the cooldown retries immediately.
 * {@code 0} restores immediate retry (the M3a pre-review behaviour) for tests
 * or callers that manage the cost themselves.
 *
 * <p>{@link #secondaryThreatRadius()} bounds the read-only secondary-hostile
 * list used by the M5 planner (default 10, accepted 4..16). It is a collection
 * radius, not a combat target filter: the primary target is still chosen by the
 * existing policy, and the M5 client adapter removes players, pets/passives,
 * allowlisted/protected entities and the primary target before calling the
 * navigator. With {@code combat_navigator=false} the value has no effect.
 *
 * <p>{@link #maxFallBlocks()}, {@link #allowWater()}, {@link #allowParkour()},
 * {@link #maxNodes()} and {@link #timeoutMs()} map directly onto
 * {@link NavSettings}. {@link #allowSupportedStart()} is passed as the
 * start-only tolerance of the seven-argument A* overload; it must be enabled by
 * the live adapter only after the raw foot block is known to be a partial
 * support (slab/stairs/carpet), never for a full solid block the player is
 * embedded in. Sprint, diagonal movement, danger avoidance, and the maximum path
 * length keep their {@link NavSettings} defaults; this record does not expose
 * them. {@link #followerSettings()} is passed unchanged to every
 * {@link NavPathFollower} this navigator creates.
 *
 * @param chaseRange distance at or below which CHASE reports {@code in_reach};
 *     finite and {@code > 0}
 * @param holdRange distance at or below which CHASE stops; finite,
 *     {@code >= chaseRange}
 * @param kiteRange preferred radial standoff for KITE; finite and {@code > 0}
 * @param retreatDistance minimum radial distance for RETREAT; finite and
 *     {@code > 0}
 * @param retargetTicks number of client ticks between periodic re-plans;
 *     {@code >= 1}
 * @param targetMoveThreshold target displacement from the last plan that forces
 *     a re-plan; finite and {@code >= 0}
 * @param arrivalTolerance player displacement from an arrival point that breaks
 *     the arrival latch, and the tolerance below {@code retreatDistance} at
 *     which RETREAT counts as satisfied; finite and {@code >= 0}
 * @param planRetryCooldownTicks ticks to wait after a planner failure before
 *     retrying; {@code >= 0}
 * @param maxFallBlocks largest drop the search may generate, {@code 0..4}
 * @param allowWater whether swimming edges are generated
 * @param allowParkour whether the full parkour family (flat distances 2/3/4,
 *     one-block-higher and place landings) is generated; ladder, door and
 *     backplace stay at their default-off values
 * @param allowSupportedStart whether A* may accept a start-only supported cell
 *     (slab/stairs/carpet/3x3 edge support); the adapter must raw-gate this
 * @param maxNodes A* node-expansion budget; {@code >= 1}
 * @param timeoutMs A* wall-clock budget; {@code 0} disables the timeout
 * @param secondaryThreatRadius radius around the player/target in which secondary
 *     hostiles are considered for avoidance and path risk; finite and in
 *     {@value #MIN_SECONDARY_THREAT_RADIUS}..{@value #MAX_SECONDARY_THREAT_RADIUS}
 * @param followerSettings follower tolerances and jump/stuck budgets
 */
public record CombatNavSettings(
        double chaseRange,
        double holdRange,
        double kiteRange,
        double retreatDistance,
        int retargetTicks,
        double targetMoveThreshold,
        double arrivalTolerance,
        int planRetryCooldownTicks,
        int maxFallBlocks,
        boolean allowWater,
        boolean allowParkour,
        boolean allowSupportedStart,
        int maxNodes,
        long timeoutMs,
        double secondaryThreatRadius,
        NavFollowerSettings followerSettings) {

    /** Default distance at which CHASE considers the target in reach. */
    public static final double DEFAULT_CHASE_RANGE = 2.5;
    /** Default distance at which CHASE stops and holds. */
    public static final double DEFAULT_HOLD_RANGE = 2.8;
    /** Default preferred KITE standoff. */
    public static final double DEFAULT_KITE_RANGE = 10.0;
    /** Lower end of the recommended ranged/creeper KITE band. */
    public static final double RECOMMENDED_KITE_MIN_RANGE = 8.0;
    /** Upper end of the recommended ranged/creeper KITE band. */
    public static final double RECOMMENDED_KITE_MAX_RANGE = 12.0;
    /** Default minimum RETREAT distance. */
    public static final double DEFAULT_RETREAT_DISTANCE = 8.0;
    /** Default number of ticks between periodic re-plans. */
    public static final int DEFAULT_RETARGET_TICKS = 4;
    /** Default target movement that forces a re-plan. */
    public static final double DEFAULT_TARGET_MOVE_THRESHOLD = 1.5;
    /** Default arrival/retreat displacement tolerance. */
    public static final double DEFAULT_ARRIVAL_TOLERANCE = 1.0;
    /** Default planner-failure retry cooldown. */
    public static final int DEFAULT_PLAN_RETRY_COOLDOWN_TICKS = 10;
    /** Default radius in which secondary hostiles are considered. */
    public static final double DEFAULT_SECONDARY_THREAT_RADIUS = 10.0;
    /** Smallest accepted secondary-threat collection radius. */
    public static final double MIN_SECONDARY_THREAT_RADIUS = 4.0;
    /** Largest accepted secondary-threat collection radius. */
    public static final double MAX_SECONDARY_THREAT_RADIUS = 16.0;

    public CombatNavSettings {
        requirePositiveFinite(chaseRange, "chaseRange");
        requirePositiveFinite(holdRange, "holdRange");
        if (chaseRange > holdRange) {
            throw new IllegalArgumentException(
                    "chaseRange must be <= holdRange: " + chaseRange + " > " + holdRange);
        }
        requirePositiveFinite(kiteRange, "kiteRange");
        requirePositiveFinite(retreatDistance, "retreatDistance");
        if (retargetTicks < 1) {
            throw new IllegalArgumentException("retargetTicks must be >= 1: " + retargetTicks);
        }
        requireNonNegativeFinite(targetMoveThreshold, "targetMoveThreshold");
        requireNonNegativeFinite(arrivalTolerance, "arrivalTolerance");
        if (planRetryCooldownTicks < 0) {
            throw new IllegalArgumentException(
                    "planRetryCooldownTicks must be >= 0: " + planRetryCooldownTicks);
        }
        if (maxFallBlocks < 0 || maxFallBlocks > 4) {
            throw new IllegalArgumentException(
                    "maxFallBlocks must be 0..4: " + maxFallBlocks);
        }
        if (maxNodes < 1) {
            throw new IllegalArgumentException("maxNodes must be >= 1: " + maxNodes);
        }
        if (timeoutMs < 0) {
            throw new IllegalArgumentException("timeoutMs must be >= 0: " + timeoutMs);
        }
        if (!Double.isFinite(secondaryThreatRadius)
                || secondaryThreatRadius < MIN_SECONDARY_THREAT_RADIUS
                || secondaryThreatRadius > MAX_SECONDARY_THREAT_RADIUS) {
            throw new IllegalArgumentException(
                    "secondaryThreatRadius must be "
                            + MIN_SECONDARY_THREAT_RADIUS + ".." + MAX_SECONDARY_THREAT_RADIUS
                            + ": " + secondaryThreatRadius);
        }
        Objects.requireNonNull(followerSettings, "followerSettings");
    }

    /**
     * Backward-compatible constructor for callers compiled against the pre-M5
     * shape. The secondary-threat radius defaults to
     * {@link #DEFAULT_SECONDARY_THREAT_RADIUS}; use the builder/wither when a
     * custom radius is required.
     */
    public CombatNavSettings(
            double chaseRange,
            double holdRange,
            double kiteRange,
            double retreatDistance,
            int retargetTicks,
            double targetMoveThreshold,
            double arrivalTolerance,
            int planRetryCooldownTicks,
            int maxFallBlocks,
            boolean allowWater,
            boolean allowParkour,
            boolean allowSupportedStart,
            int maxNodes,
            long timeoutMs,
            NavFollowerSettings followerSettings) {
        this(
                chaseRange,
                holdRange,
                kiteRange,
                retreatDistance,
                retargetTicks,
                targetMoveThreshold,
                arrivalTolerance,
                planRetryCooldownTicks,
                maxFallBlocks,
                allowWater,
                allowParkour,
                allowSupportedStart,
                maxNodes,
                timeoutMs,
                DEFAULT_SECONDARY_THREAT_RADIUS,
                followerSettings);
    }

    /** Returns the conservative production defaults documented on this record. */
    public static CombatNavSettings defaults() {
        return new CombatNavSettings(
                DEFAULT_CHASE_RANGE,
                DEFAULT_HOLD_RANGE,
                DEFAULT_KITE_RANGE,
                DEFAULT_RETREAT_DISTANCE,
                DEFAULT_RETARGET_TICKS,
                DEFAULT_TARGET_MOVE_THRESHOLD,
                DEFAULT_ARRIVAL_TOLERANCE,
                DEFAULT_PLAN_RETRY_COOLDOWN_TICKS,
                NavSettings.DEFAULT_MAX_FALL_BLOCKS,
                NavSettings.DEFAULT_ALLOW_WATER,
                NavSettings.DEFAULT_ALLOW_PARKOUR,
                false,
                NavSettings.DEFAULT_MAX_NODES,
                NavSettings.DEFAULT_TIMEOUT_MS,
                DEFAULT_SECONDARY_THREAT_RADIUS,
                NavFollowerSettings.defaults());
    }

    /**
     * Maps the A* subset onto {@link NavSettings}, keeping the remaining movement
     * policy at its documented defaults. Break/place movement stays disabled:
     * M4a is a library-only stage and combat wiring keeps the pre-M4a graph.
     * {@link #allowSupportedStart()} is not a {@link NavSettings} field; the
     * planner passes it to the start-tolerant seven-argument
     * {@link AStarPathfinder#find} overload.
     */
    public NavSettings toNavSettings() {
        return new NavSettings(
                maxNodes,
                NavSettings.DEFAULT_MAX_PATH,
                maxFallBlocks,
                NavSettings.DEFAULT_ALLOW_SPRINT,
                NavSettings.DEFAULT_ALLOW_DIAGONAL,
                NavSettings.DEFAULT_AVOID_DANGER_ADJACENT,
                timeoutMs,
                Math.max(timeoutMs, NavSettings.DEFAULT_FAILURE_TIMEOUT_MS),
                allowWater,
                allowParkour,
                NavSettings.DEFAULT_ALLOW_BREAK,
                NavSettings.DEFAULT_ALLOW_PLACE,
                NavSettings.DEFAULT_BREAK_COST_SCALE,
                NavSettings.DEFAULT_PLACE_COST,
                NavSettings.DEFAULT_ALLOW_LADDER,
                NavSettings.DEFAULT_ALLOW_DOOR,
                NavSettings.DEFAULT_ALLOW_BACKPLACE);
    }

    /** Returns a builder initialised with these values. */
    public Builder toBuilder() {
        return new Builder(this);
    }

    /** Returns a builder initialised with the defaults. */
    public static Builder builder() {
        return new Builder();
    }

    public CombatNavSettings withChaseRange(double value) {
        return new CombatNavSettings(value, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withHoldRange(double value) {
        return new CombatNavSettings(chaseRange, value, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withKiteRange(double value) {
        return new CombatNavSettings(chaseRange, holdRange, value, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withRetreatDistance(double value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, value,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withRetargetTicks(int value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                value, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withTargetMoveThreshold(double value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, value, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withArrivalTolerance(double value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, value, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withPlanRetryCooldownTicks(int value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, value,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withMaxFallBlocks(int value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                value, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withAllowWater(boolean value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, value, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withAllowParkour(boolean value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, value, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withAllowSupportedStart(boolean value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, value,
                maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withMaxNodes(int value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                value, timeoutMs, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withTimeoutMs(long value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, value, secondaryThreatRadius, followerSettings);
    }

    public CombatNavSettings withSecondaryThreatRadius(double value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, value, followerSettings);
    }

    public CombatNavSettings withFollowerSettings(NavFollowerSettings value) {
        return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                maxNodes, timeoutMs, secondaryThreatRadius, value);
    }

    private static void requirePositiveFinite(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and > 0: " + value);
        }
    }

    private static void requireNonNegativeFinite(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(name + " must be finite and >= 0: " + value);
        }
    }

    /** Mutable builder for {@link CombatNavSettings}. */
    public static final class Builder {
        private double chaseRange = DEFAULT_CHASE_RANGE;
        private double holdRange = DEFAULT_HOLD_RANGE;
        private double kiteRange = DEFAULT_KITE_RANGE;
        private double retreatDistance = DEFAULT_RETREAT_DISTANCE;
        private int retargetTicks = DEFAULT_RETARGET_TICKS;
        private double targetMoveThreshold = DEFAULT_TARGET_MOVE_THRESHOLD;
        private double arrivalTolerance = DEFAULT_ARRIVAL_TOLERANCE;
        private int planRetryCooldownTicks = DEFAULT_PLAN_RETRY_COOLDOWN_TICKS;
        private int maxFallBlocks = NavSettings.DEFAULT_MAX_FALL_BLOCKS;
        private boolean allowWater = NavSettings.DEFAULT_ALLOW_WATER;
        private boolean allowParkour = NavSettings.DEFAULT_ALLOW_PARKOUR;
        private boolean allowSupportedStart;
        private int maxNodes = NavSettings.DEFAULT_MAX_NODES;
        private long timeoutMs = NavSettings.DEFAULT_TIMEOUT_MS;
        private double secondaryThreatRadius = DEFAULT_SECONDARY_THREAT_RADIUS;
        private NavFollowerSettings followerSettings = NavFollowerSettings.defaults();

        private Builder() {}

        private Builder(CombatNavSettings source) {
            Objects.requireNonNull(source, "source");
            chaseRange = source.chaseRange;
            holdRange = source.holdRange;
            kiteRange = source.kiteRange;
            retreatDistance = source.retreatDistance;
            retargetTicks = source.retargetTicks;
            targetMoveThreshold = source.targetMoveThreshold;
            arrivalTolerance = source.arrivalTolerance;
            planRetryCooldownTicks = source.planRetryCooldownTicks;
            maxFallBlocks = source.maxFallBlocks;
            allowWater = source.allowWater;
            allowParkour = source.allowParkour;
            allowSupportedStart = source.allowSupportedStart;
            maxNodes = source.maxNodes;
            timeoutMs = source.timeoutMs;
            secondaryThreatRadius = source.secondaryThreatRadius;
            followerSettings = source.followerSettings;
        }

        public Builder chaseRange(double value) {
            this.chaseRange = value;
            return this;
        }

        public Builder holdRange(double value) {
            this.holdRange = value;
            return this;
        }

        public Builder kiteRange(double value) {
            this.kiteRange = value;
            return this;
        }

        public Builder retreatDistance(double value) {
            this.retreatDistance = value;
            return this;
        }

        public Builder retargetTicks(int value) {
            this.retargetTicks = value;
            return this;
        }

        public Builder targetMoveThreshold(double value) {
            this.targetMoveThreshold = value;
            return this;
        }

        public Builder arrivalTolerance(double value) {
            this.arrivalTolerance = value;
            return this;
        }

        public Builder planRetryCooldownTicks(int value) {
            this.planRetryCooldownTicks = value;
            return this;
        }

        public Builder maxFallBlocks(int value) {
            this.maxFallBlocks = value;
            return this;
        }

        public Builder allowWater(boolean value) {
            this.allowWater = value;
            return this;
        }

        public Builder allowParkour(boolean value) {
            this.allowParkour = value;
            return this;
        }

        public Builder allowSupportedStart(boolean value) {
            this.allowSupportedStart = value;
            return this;
        }

        public Builder maxNodes(int value) {
            this.maxNodes = value;
            return this;
        }

        public Builder timeoutMs(long value) {
            this.timeoutMs = value;
            return this;
        }

        public Builder secondaryThreatRadius(double value) {
            this.secondaryThreatRadius = value;
            return this;
        }

        public Builder followerSettings(NavFollowerSettings value) {
            this.followerSettings = value;
            return this;
        }

        public CombatNavSettings build() {
            return new CombatNavSettings(chaseRange, holdRange, kiteRange, retreatDistance,
                    retargetTicks, targetMoveThreshold, arrivalTolerance, planRetryCooldownTicks,
                    maxFallBlocks, allowWater, allowParkour, allowSupportedStart,
                    maxNodes, timeoutMs, secondaryThreatRadius, followerSettings);
        }
    }
}
