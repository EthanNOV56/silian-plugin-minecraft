package dev.silian.client.nav;

import java.util.Objects;

/**
 * Immutable search budgets and movement policy for one A* run.
 *
 * <p>Use {@link #defaults()} or the builder when only a few values differ. Every
 * wither returns a new instance; settings are safe to share between searches.
 *
 * <p>{@link #allowWater()}, {@link #allowParkour()}, {@link #allowBreak()} and
 * {@link #allowPlace()} default to {@code false}, so the M1 movement graph is
 * unchanged unless a caller explicitly opts in. The production
 * {@link dev.silian.client.NavigationConfig} only enables water/parkour for the
 * {@code acceptance}/{@code custom} profiles; {@code safe} keeps all four off.
 * M4a does not wire the break/place flags into the controller yet.
 *
 * <p>{@link #breakCostScale()} and {@link #placeCost()} mirror the policy knobs
 * of Baritone 1.21.x's public movement costs ({@code breakCostMultiplierAt} and
 * {@code blockPlacementPenalty}) without copying its implementation. Mining
 * duration itself comes from {@link NavWorld#breakCost} as a base value and is
 * multiplied here once; an extra per-cell placement surcharge comes from
 * {@link NavWorld#placeCost} and does not include the fixed 20-tick penalty.
 *
 * @param maxNodes maximum number of expanded nodes; must be at least 1
 * @param maxPath maximum number of nodes in the reconstructed path, start
 *     included; must be at least 1
 * @param maxFallBlocks largest generated drop, 0 through 4
 * @param allowSprint whether straight, flat, forward-clear steps may become
 *     {@link NavMove#SPRINT}
 * @param allowDiagonal whether the four diagonal horizontal directions are
 *     generated for walking, jumping and drops
 * @param avoidDangerAdjacent whether a standing/water cell with
 *     danger/lava/unloaded neighbours is rejected
 * @param timeoutMs primary wall-clock search budget (Baritone
 *     {@code primaryTimeoutMS}, default 500); {@code 0} disables both search
 *     timeouts
 * @param failureTimeoutMs failure wall-clock search budget used while the
 *     search has not yet found a best-so-far candidate more than five blocks
 *     from the start (Baritone {@code failureTimeoutMS}, default 2000); must be
 *     at least {@code timeoutMs}, and {@code timeoutMs == 0} disables it too
 * @param allowWater whether {@link NavBlockKind#WATER} becomes passable through
 *     {@link NavMove#SWIM}, {@link NavMove#SWIM_UP} and
 *     {@link NavMove#SWIM_DOWN}; lava stays impassable
 * @param allowParkour whether cardinal parkour jumps are generated:
 *     {@link NavMove#PARKOUR_1}/{@link NavMove#PARKOUR_2}/
 *     {@link NavMove#PARKOUR_3} flat gaps and the sprint-only
 *     {@link NavMove#PARKOUR_UP_1}/{@link NavMove#PARKOUR_UP_2} one-block-higher
 *     landings
 * @param allowBreak whether cardinal {@link NavMove#MINE}/{@link NavMove#MINE_TWO}
 *     edges may be planned through one adjacent solid obstacle or the adjacent
 *     destination foot+head pair; default false. A pillar whose destination
 *     head must be mined also requires this flag
 * @param allowPlace whether cardinal {@link NavMove#PLACE} edges and the
 *     vertical self-scaffold {@link NavMove#PILLAR} may be planned onto a newly
 *     placed support block; default false
 * @param breakCostScale finite, non-negative multiplier applied exactly once to
 *     {@link NavWorld#breakCost} (which returns the base
 *     {@code 1/strVsBlock + 2}, not a pre-scaled value); default 1.0
 * @param placeCost finite, non-negative fixed placement penalty in ticks added
 *     exactly once to every PLACE edge; default {@link NavCosts#PLACE} (the
 *     public Baritone {@code blockPlacementPenalty} default, 20 ticks).
 *     {@link NavWorld#placeCost} is only an additional per-cell surcharge
 * @param allowLadder whether vertical {@link NavMove#LADDER_UP}/
 *     {@link NavMove#LADDER_DOWN} climbs and same-level ladder entry/exit are
 *     generated; default false
 * @param allowDoor whether a cardinal closed-door cell may be entered through
 *     the {@link NavMove#DOOR} open operation; default false. The adapter's
 *     {@link NavWorld#isClosedDoor} and {@link NavWorld#canOpenDoor} are
 *     authoritative; the core never breaks a door
 * @param allowBackplace whether the sneak backplace bridge
 *     ({@link NavMove#BACKPLACE}) may be planned when the only placement face
 *     is the support block behind the player; default false. A backplace also
 *     requires {@link #allowPlace()}
 */
public record NavSettings(
        int maxNodes,
        int maxPath,
        int maxFallBlocks,
        boolean allowSprint,
        boolean allowDiagonal,
        boolean avoidDangerAdjacent,
        long timeoutMs,
        long failureTimeoutMs,
        boolean allowWater,
        boolean allowParkour,
        boolean allowBreak,
        boolean allowPlace,
        double breakCostScale,
        double placeCost,
        boolean allowLadder,
        boolean allowDoor,
        boolean allowBackplace) {

    /** Default node expansion budget. */
    public static final int DEFAULT_MAX_NODES = 20_000;
    /** Default maximum path size, start included. */
    public static final int DEFAULT_MAX_PATH = 128;
    /** Default largest drop. */
    public static final int DEFAULT_MAX_FALL_BLOCKS = 3;
    /** Sprint is enabled by default. */
    public static final boolean DEFAULT_ALLOW_SPRINT = true;
    /** Diagonal movement is enabled by default. */
    public static final boolean DEFAULT_ALLOW_DIAGONAL = true;
    /** Danger-adjacent cells are rejected by default. */
    public static final boolean DEFAULT_AVOID_DANGER_ADJACENT = true;
    /** Default primary search timeout in milliseconds. */
    public static final long DEFAULT_TIMEOUT_MS = 500L;
    /** Default failure search timeout in milliseconds (Baritone failureTimeoutMS). */
    public static final long DEFAULT_FAILURE_TIMEOUT_MS = 2_000L;
    /** Swimming is disabled by default; the safe profile keeps it off. */
    public static final boolean DEFAULT_ALLOW_WATER = false;
    /** Parkour is disabled by default; the safe profile keeps it off. */
    public static final boolean DEFAULT_ALLOW_PARKOUR = false;
    /** Mining is disabled by default; M4a only plans it when explicitly enabled. */
    public static final boolean DEFAULT_ALLOW_BREAK = false;
    /** Placement is disabled by default; M4a only plans it when explicitly enabled. */
    public static final boolean DEFAULT_ALLOW_PLACE = false;
    /** Default mining-duration multiplier. */
    public static final double DEFAULT_BREAK_COST_SCALE = 1.0;
    /** Default fixed placement penalty in ticks (Baritone blockPlacementPenalty default). */
    public static final double DEFAULT_PLACE_COST = NavCosts.PLACE;
    /** Ladder climbs are disabled by default; the old graph is unchanged. */
    public static final boolean DEFAULT_ALLOW_LADDER = false;
    /** Door opening is disabled by default; the old graph is unchanged. */
    public static final boolean DEFAULT_ALLOW_DOOR = false;
    /** Sneak backplace is disabled by default; ordinary PLACE is unchanged. */
    public static final boolean DEFAULT_ALLOW_BACKPLACE = false;

    public NavSettings {
        if (maxNodes < 1) {
            throw new IllegalArgumentException("maxNodes must be >= 1: " + maxNodes);
        }
        if (maxPath < 1) {
            throw new IllegalArgumentException("maxPath must be >= 1: " + maxPath);
        }
        if (maxFallBlocks < 0 || maxFallBlocks > 4) {
            throw new IllegalArgumentException("maxFallBlocks must be 0..4: " + maxFallBlocks);
        }
        if (timeoutMs < 0) {
            throw new IllegalArgumentException("timeoutMs must be >= 0: " + timeoutMs);
        }
        if (failureTimeoutMs < timeoutMs) {
            throw new IllegalArgumentException(
                    "failureTimeoutMs must be >= timeoutMs: "
                            + failureTimeoutMs + " < " + timeoutMs);
        }
        if (!Double.isFinite(breakCostScale) || breakCostScale < 0.0) {
            throw new IllegalArgumentException(
                    "breakCostScale must be finite and >= 0: " + breakCostScale);
        }
        if (!Double.isFinite(placeCost) || placeCost < 0.0) {
            throw new IllegalArgumentException(
                    "placeCost must be finite and >= 0: " + placeCost);
        }
    }

    /** Returns the production defaults documented on this record. */
    public static NavSettings defaults() {
        return new NavSettings(
                DEFAULT_MAX_NODES,
                DEFAULT_MAX_PATH,
                DEFAULT_MAX_FALL_BLOCKS,
                DEFAULT_ALLOW_SPRINT,
                DEFAULT_ALLOW_DIAGONAL,
                DEFAULT_AVOID_DANGER_ADJACENT,
                DEFAULT_TIMEOUT_MS,
                DEFAULT_FAILURE_TIMEOUT_MS,
                DEFAULT_ALLOW_WATER,
                DEFAULT_ALLOW_PARKOUR,
                DEFAULT_ALLOW_BREAK,
                DEFAULT_ALLOW_PLACE,
                DEFAULT_BREAK_COST_SCALE,
                DEFAULT_PLACE_COST,
                DEFAULT_ALLOW_LADDER,
                DEFAULT_ALLOW_DOOR,
                DEFAULT_ALLOW_BACKPLACE);
    }

    /** Returns a builder initialised with the defaults. */
    public static Builder builder() {
        return new Builder();
    }

    /** Returns a builder initialised with this instance's values. */
    public Builder toBuilder() {
        return new Builder(this);
    }

    public NavSettings withMaxNodes(int value) {
        return new NavSettings(value, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, allowPlace,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withMaxPath(int value) {
        return new NavSettings(maxNodes, value, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, allowPlace,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withMaxFallBlocks(int value) {
        return new NavSettings(maxNodes, maxPath, value, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, allowPlace,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withAllowSprint(boolean value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, value, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, allowPlace,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withAllowDiagonal(boolean value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, value,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, allowPlace,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withAvoidDangerAdjacent(boolean value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                value, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, allowPlace,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withTimeoutMs(long value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, value, Math.max(value, failureTimeoutMs), allowWater,
                allowParkour, allowBreak, allowPlace, breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withFailureTimeoutMs(long value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, value, allowWater, allowParkour, allowBreak,
                allowPlace, breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withAllowWater(boolean value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, value, allowParkour, allowBreak,
                allowPlace, breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withAllowParkour(boolean value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, value, allowBreak, allowPlace,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withAllowBreak(boolean value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, value, allowPlace,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withAllowPlace(boolean value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, value,
                breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withBreakCostScale(double value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, allowPlace,
                value, placeCost, allowLadder, allowDoor, allowBackplace);
    }

    public NavSettings withPlaceCost(double value) {
        return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint, allowDiagonal,
                avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater, allowParkour, allowBreak, allowPlace,
                breakCostScale, value, allowLadder, allowDoor, allowBackplace);
    }

    /** Mutable builder for {@link NavSettings}. */
    public static final class Builder {
        private int maxNodes = DEFAULT_MAX_NODES;
        private int maxPath = DEFAULT_MAX_PATH;
        private int maxFallBlocks = DEFAULT_MAX_FALL_BLOCKS;
        private boolean allowSprint = DEFAULT_ALLOW_SPRINT;
        private boolean allowDiagonal = DEFAULT_ALLOW_DIAGONAL;
        private boolean avoidDangerAdjacent = DEFAULT_AVOID_DANGER_ADJACENT;
        private long timeoutMs = DEFAULT_TIMEOUT_MS;
        private long failureTimeoutMs = DEFAULT_FAILURE_TIMEOUT_MS;
        private boolean allowWater = DEFAULT_ALLOW_WATER;
        private boolean allowParkour = DEFAULT_ALLOW_PARKOUR;
        private boolean allowBreak = DEFAULT_ALLOW_BREAK;
        private boolean allowPlace = DEFAULT_ALLOW_PLACE;
        private double breakCostScale = DEFAULT_BREAK_COST_SCALE;
        private double placeCost = DEFAULT_PLACE_COST;
        private boolean allowLadder = DEFAULT_ALLOW_LADDER;
        private boolean allowDoor = DEFAULT_ALLOW_DOOR;
        private boolean allowBackplace = DEFAULT_ALLOW_BACKPLACE;

        private Builder() {}

        private Builder(NavSettings source) {
            Objects.requireNonNull(source, "source");
            this.maxNodes = source.maxNodes;
            this.maxPath = source.maxPath;
            this.maxFallBlocks = source.maxFallBlocks;
            this.allowSprint = source.allowSprint;
            this.allowDiagonal = source.allowDiagonal;
            this.avoidDangerAdjacent = source.avoidDangerAdjacent;
            this.timeoutMs = source.timeoutMs;
            this.failureTimeoutMs = source.failureTimeoutMs;
            this.allowWater = source.allowWater;
            this.allowParkour = source.allowParkour;
            this.allowBreak = source.allowBreak;
            this.allowPlace = source.allowPlace;
            this.breakCostScale = source.breakCostScale;
            this.placeCost = source.placeCost;
            this.allowLadder = source.allowLadder;
            this.allowDoor = source.allowDoor;
            this.allowBackplace = source.allowBackplace;
        }

        public Builder maxNodes(int value) {
            this.maxNodes = value;
            return this;
        }

        public Builder maxPath(int value) {
            this.maxPath = value;
            return this;
        }

        public Builder maxFallBlocks(int value) {
            this.maxFallBlocks = value;
            return this;
        }

        public Builder allowSprint(boolean value) {
            this.allowSprint = value;
            return this;
        }

        public Builder allowDiagonal(boolean value) {
            this.allowDiagonal = value;
            return this;
        }

        public Builder avoidDangerAdjacent(boolean value) {
            this.avoidDangerAdjacent = value;
            return this;
        }

        public Builder timeoutMs(long value) {
            this.timeoutMs = value;
            if (value > this.failureTimeoutMs) {
                this.failureTimeoutMs = value;
            }
            return this;
        }

        public Builder failureTimeoutMs(long value) {
            this.failureTimeoutMs = value;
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

        public Builder allowBreak(boolean value) {
            this.allowBreak = value;
            return this;
        }

        public Builder allowPlace(boolean value) {
            this.allowPlace = value;
            return this;
        }

        public Builder breakCostScale(double value) {
            this.breakCostScale = value;
            return this;
        }

        public Builder placeCost(double value) {
            this.placeCost = value;
            return this;
        }

        public Builder allowLadder(boolean value) {
            this.allowLadder = value;
            return this;
        }

        public Builder allowDoor(boolean value) {
            this.allowDoor = value;
            return this;
        }

        public Builder allowBackplace(boolean value) {
            this.allowBackplace = value;
            return this;
        }

        public NavSettings build() {
            return new NavSettings(maxNodes, maxPath, maxFallBlocks, allowSprint,
                    allowDiagonal, avoidDangerAdjacent, timeoutMs, failureTimeoutMs, allowWater,
                    allowParkour, allowBreak, allowPlace, breakCostScale, placeCost, allowLadder, allowDoor, allowBackplace);
        }
    }
}
