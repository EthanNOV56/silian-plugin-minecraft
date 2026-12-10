package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Read-only navigation snapshot exposed by /v1/navigation/status and /v1/status.
 *
 * <p>The original six fields ({@code state}, {@code target}, {@code distance},
 * {@code waypoint}, {@code elapsed_ms}, {@code error}) keep their exact meaning.
 * M2b2 appends telemetry fields without changing the top-level state vocabulary:
 *
 * <ul>
 *   <li>{@code engine}: {@code "v1"} or {@code "v2"}. It always names the engine
 *       that actually ran, so a {@code kind=tree} request with
 *       {@code engine=v2} in {@code navigation.json} reports {@code "v2"}
 *       (the tree target is still the v1-parsed {@code TreeTarget});</li>
 *   <li>{@code path_nodes}: number of planned waypoints, start included;</li>
 *   <li>{@code path_cost}: {@code NavPath#totalCost()} of the v2 route;</li>
 *   <li>{@code replans}: bounded v2 replans started for this navigation;</li>
 *   <li>{@code plan_ms}: wall-clock time of the most recent v2 A* run;</li>
 *   <li>{@code blocked_reason}: stable terminal/replan reason for the latest
 *       non-success decision (for example {@code no_progress_after_replans}),
 *       or null;</li>
 *   <li>{@code block_op}: M4b1b2 additive state of the current/last MINE/PLACE
 *       operation ({@code kind}, {@code state}, {@code reason}, waypoint
 *       {@code index} and coordinates), or null for ordinary routes.</li>
 * </ul>
 *
 * <p>v1 keeps the historical behaviour and the additive fields at their
 * defaults ({@code engine="v1"}, {@code path_nodes=0}, {@code path_cost=0},
 * {@code replans=0}, {@code plan_ms=0}, {@code blocked_reason=null},
 * {@code block_op=null}). The JSON keys are always emitted, never omitted, so
 * the Python L1 parser can read them unconditionally.
 */
public record NavigationStatus(
        String state,
        TreeTarget target,
        double distance,
        NavWaypoint waypoint,
        long elapsedMs,
        String error,
        String engine,
        int pathNodes,
        double pathCost,
        int replans,
        long planMs,
        String blockedReason,
        BlockOp blockOp) {
    public static final String IDLE = "idle";
    public static final String PLANNING = "planning";
    public static final String NAVIGATING = "navigating";
    public static final String ARRIVED = "arrived";
    public static final String LANDMARK_NOT_FOUND = "landmark_not_found";
    public static final String TARGET_UNREACHABLE = "target_unreachable";
    public static final String NO_PATH = "no_path";
    public static final String DANGEROUS_TERRAIN = "dangerous_terrain";
    public static final String STUCK = "stuck";
    public static final String OFF_PATH = "off_path";
    public static final String TIMEOUT = "timeout";
    public static final String TARGET_LOST = "target_lost";
    public static final String CANCELLED = "cancelled";
    public static final String DISCONNECTED = "disconnected";
    public static final String UNSUPPORTED_STATE = "unsupported_state";

    /** Engine name reported by the historical snapshot follower. */
    static final String ENGINE_V1 = "v1";
    /** Engine name reported by the M2 core + NavPathFollower executor. */
    static final String ENGINE_V2 = "v2";

    public NavigationStatus {
        if (engine == null) {
            engine = ENGINE_V1;
        }
        if (pathNodes < 0) {
            throw new IllegalArgumentException("pathNodes must be >= 0: " + pathNodes);
        }
        if (!Double.isFinite(pathCost) || pathCost < 0.0) {
            throw new IllegalArgumentException("pathCost must be finite and >= 0: " + pathCost);
        }
        if (replans < 0) {
            throw new IllegalArgumentException("replans must be >= 0: " + replans);
        }
        if (planMs < 0L) {
            throw new IllegalArgumentException("planMs must be >= 0: " + planMs);
        }
    }

    /**
     * Pre-M4b1b2 full constructor: keeps every existing caller/tests source
     * compatible and fills {@code block_op} with null.
     */
    public NavigationStatus(
            String state,
            TreeTarget target,
            double distance,
            NavWaypoint waypoint,
            long elapsedMs,
            String error,
            String engine,
            int pathNodes,
            double pathCost,
            int replans,
            long planMs,
            String blockedReason) {
        this(state, target, distance, waypoint, elapsedMs, error,
                engine, pathNodes, pathCost, replans, planMs, blockedReason, null);
    }

    /**
     * Historical six-field constructor: keeps every pre-M2b2 caller and test
     * source-compatible and fills the additive fields with v1 defaults.
     */
    public NavigationStatus(
            String state,
            TreeTarget target,
            double distance,
            NavWaypoint waypoint,
            long elapsedMs,
            String error) {
        this(state, target, distance, waypoint, elapsedMs, error,
                ENGINE_V1, 0, 0.0, 0, 0L, null, null);
    }

    static NavigationStatus idle() {
        return new NavigationStatus(IDLE, null, 0.0, null, 0L, null);
    }

    static NavigationStatus planning() {
        return new NavigationStatus(PLANNING, null, 0.0, null, 0L, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.add("target", target == null ? JsonNull.INSTANCE : target.toJson());
        json.addProperty("distance", distance);
        json.add("waypoint", waypoint == null ? JsonNull.INSTANCE : waypoint.toJson());
        json.addProperty("elapsed_ms", elapsedMs);
        json.addProperty("error", error);
        json.addProperty("engine", engine);
        json.addProperty("path_nodes", pathNodes);
        json.addProperty("path_cost", pathCost);
        json.addProperty("replans", replans);
        json.addProperty("plan_ms", planMs);
        json.addProperty("blocked_reason", blockedReason);
        json.add("block_op", blockOp == null ? JsonNull.INSTANCE : blockOp.toJson());
        return json;
    }

    public record NavWaypoint(int index, int x, int y, int z) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("index", index);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }

    /**
     * Additive M4b1b2 block-operation telemetry.
     *
     * <p>{@code kind} is {@code "mine"} or {@code "place"}; {@code state} is
     * {@code "waiting"}, {@code "done"} or {@code "needs_replan"}; {@code reason}
     * is the executor's stable token (for example {@code block_op_rejected},
     * {@code block_op_timeout} or {@code revalidate_failed}) or null.
     */
    public record BlockOp(
            String kind, String state, String reason, int index, int x, int y, int z) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("kind", kind);
            json.addProperty("state", state);
            json.addProperty("reason", reason);
            json.addProperty("index", index);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }

    @Override
    public String toString() {
        return "NavigationStatus[state=" + state
                + ", target=" + target
                + ", distance=" + distance
                + ", waypoint=" + waypoint
                + ", elapsedMs=" + elapsedMs
                + ", error=" + error
                + ", engine=" + engine
                + ", pathNodes=" + pathNodes
                + ", pathCost=" + pathCost
                + ", replans=" + replans
                + ", planMs=" + planMs
                + ", blockedReason=" + blockedReason
                + ", blockOp=" + blockOp
                + "]";
    }
}
