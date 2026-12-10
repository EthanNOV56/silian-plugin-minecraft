package dev.silian.client.nav;

/**
 * Immutable tolerances and safety budgets for {@link NavPathFollower}.
 *
 * <p>Distances are measured horizontally to the centre of a waypoint cell
 * ({@code x + 0.5}, {@code z + 0.5}); vertical distances are measured between
 * foot coordinates. {@link #finalTolerance()} is used for the last waypoint and
 * must not be larger than {@link #waypointTolerance()}.
 *
 * <p>The default horizontal tolerances are deliberately smaller than the
 * minimum A* node spacing: cardinal nodes are 1.0 apart and diagonal nodes are
 * about 1.414 apart. A tolerance equal to one node spacing consumes the next
 * waypoint on the first tick and makes the follower turn diagonally into the
 * inside corner of a one-cell-wide corridor. A quarter block keeps the turn
 * close enough to the waypoint centre for a 0.6-wide player to clear the corner
 * even at sprint speed. The follower therefore assumes the dense node-by-node
 * path produced by {@link AStarPathfinder}; M2b2 must not feed a sparse or
 * string-pulled waypoint list.
 *
 * <p>{@link #jumpBudget()} is the number of jump key presses the follower may
 * emit for one path. A further requested jump reports a replan instead of
 * pressing jump again. {@link #jumpCooldownTicks()} is the minimum number of
 * ticks between two emitted jump presses, including swim-up presses. A long
 * staircase can legitimately exceed the default budget; M2b2 must estimate the
 * jump-edge count before starting a route and decide whether a new path is
 * cheaper than repeated {@code jump_budget} reports.
 *
 * <p>{@link #offPathDistance()} is measured to the current waypoint, not to the
 * nearest point on a route segment. It is meaningful only for a dense A* path
 * whose consecutive nodes are one move apart; a sparse or smoothed route can be
 * geometrically close to the player while every node is far away.
 *
 * @param waypointTolerance horizontal arrival tolerance for non-final
 *     waypoints; defaults below the minimum A* node spacing
 * @param finalTolerance horizontal arrival tolerance for the final waypoint
 * @param verticalTolerance maximum foot-Y difference for waypoint arrival
 * @param stuckTicks consecutive stationary ticks before a {@code stuck} report
 * @param offPathDistance horizontal distance from the current waypoint that is
 *     considered off-path
 * @param jumpCooldownTicks minimum ticks between two emitted jumps
 * @param jumpBudget maximum number of emitted jumps for this path
 * @param sprintEnabled whether ordinary {@link NavMove#SPRINT} edges hold
 *     sprint; parkour always requests sprint
 */
public record NavFollowerSettings(
        double waypointTolerance,
        double finalTolerance,
        double verticalTolerance,
        int stuckTicks,
        double offPathDistance,
        int jumpCooldownTicks,
        int jumpBudget,
        boolean sprintEnabled) {

    /**
     * Default horizontal tolerance for intermediate waypoints.
     *
     * <p>Must stay below the 1.0 minimum A* node spacing so a waypoint is not
     * consumed before the player has actually rounded the turn.
     */
    public static final double DEFAULT_WAYPOINT_TOLERANCE = 0.25;
    /** Default horizontal tolerance for the final waypoint. */
    public static final double DEFAULT_FINAL_TOLERANCE = 0.25;
    /** Default vertical foot tolerance for waypoint arrival. */
    public static final double DEFAULT_VERTICAL_TOLERANCE = 1.0;
    /** Default number of stationary ticks that reports {@code stuck}. */
    public static final int DEFAULT_STUCK_TICKS = 40;
    /** Default horizontal off-path distance. */
    public static final double DEFAULT_OFF_PATH_DISTANCE = 6.0;
    /** Default minimum ticks between jumps. */
    public static final int DEFAULT_JUMP_COOLDOWN_TICKS = 5;
    /** Default number of jumps allowed for one path. */
    public static final int DEFAULT_JUMP_BUDGET = 12;
    /** Sprint is enabled by default. */
    public static final boolean DEFAULT_SPRINT_ENABLED = true;

    public NavFollowerSettings {
        requirePositiveFinite(waypointTolerance, "waypointTolerance");
        requirePositiveFinite(finalTolerance, "finalTolerance");
        requirePositiveFinite(verticalTolerance, "verticalTolerance");
        requirePositiveFinite(offPathDistance, "offPathDistance");
        if (finalTolerance > waypointTolerance) {
            throw new IllegalArgumentException(
                    "finalTolerance must be <= waypointTolerance: "
                            + finalTolerance + " > " + waypointTolerance);
        }
        if (stuckTicks < 1) {
            throw new IllegalArgumentException("stuckTicks must be >= 1: " + stuckTicks);
        }
        if (jumpCooldownTicks < 0) {
            throw new IllegalArgumentException(
                    "jumpCooldownTicks must be >= 0: " + jumpCooldownTicks);
        }
        if (jumpBudget < 0) {
            throw new IllegalArgumentException("jumpBudget must be >= 0: " + jumpBudget);
        }
    }

    /** Returns the production defaults documented on this record. */
    public static NavFollowerSettings defaults() {
        return new NavFollowerSettings(
                DEFAULT_WAYPOINT_TOLERANCE,
                DEFAULT_FINAL_TOLERANCE,
                DEFAULT_VERTICAL_TOLERANCE,
                DEFAULT_STUCK_TICKS,
                DEFAULT_OFF_PATH_DISTANCE,
                DEFAULT_JUMP_COOLDOWN_TICKS,
                DEFAULT_JUMP_BUDGET,
                DEFAULT_SPRINT_ENABLED);
    }

    public NavFollowerSettings withWaypointTolerance(double value) {
        return new NavFollowerSettings(value, finalTolerance, verticalTolerance, stuckTicks,
                offPathDistance, jumpCooldownTicks, jumpBudget, sprintEnabled);
    }

    public NavFollowerSettings withFinalTolerance(double value) {
        return new NavFollowerSettings(waypointTolerance, value, verticalTolerance, stuckTicks,
                offPathDistance, jumpCooldownTicks, jumpBudget, sprintEnabled);
    }

    public NavFollowerSettings withVerticalTolerance(double value) {
        return new NavFollowerSettings(waypointTolerance, finalTolerance, value, stuckTicks,
                offPathDistance, jumpCooldownTicks, jumpBudget, sprintEnabled);
    }

    public NavFollowerSettings withStuckTicks(int value) {
        return new NavFollowerSettings(waypointTolerance, finalTolerance, verticalTolerance, value,
                offPathDistance, jumpCooldownTicks, jumpBudget, sprintEnabled);
    }

    public NavFollowerSettings withOffPathDistance(double value) {
        return new NavFollowerSettings(waypointTolerance, finalTolerance, verticalTolerance,
                stuckTicks, value, jumpCooldownTicks, jumpBudget, sprintEnabled);
    }

    public NavFollowerSettings withJumpCooldownTicks(int value) {
        return new NavFollowerSettings(waypointTolerance, finalTolerance, verticalTolerance,
                stuckTicks, offPathDistance, value, jumpBudget, sprintEnabled);
    }

    public NavFollowerSettings withJumpBudget(int value) {
        return new NavFollowerSettings(waypointTolerance, finalTolerance, verticalTolerance,
                stuckTicks, offPathDistance, jumpCooldownTicks, value, sprintEnabled);
    }

    public NavFollowerSettings withSprintEnabled(boolean value) {
        return new NavFollowerSettings(waypointTolerance, finalTolerance, verticalTolerance,
                stuckTicks, offPathDistance, jumpCooldownTicks, jumpBudget, value);
    }

    private static void requirePositiveFinite(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and > 0: " + value);
        }
    }
}
