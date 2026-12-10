package dev.silian.client.nav;

import java.util.List;
import java.util.Objects;

/**
 * Pure combat movement navigator: CHASE / HOLD / KITE / RETREAT to
 * {@link NavInput} over the M2 navigation core.
 *
 * <p>This is M3a. It owns only movement decisions. It does not attack, aim,
 * raise a shield, use an item, open a screen, turn the camera, or talk to
 * Minecraft/NeoForge; it has no dependency on {@code CombatController},
 * {@code LocalPlayerController}, or any live client class. M3b is responsible
 * for wiring it into combat and projecting {@link NavInput} through the player's
 * yaw. The class makes no real-machine behaviour claim.
 *
 * <h2>Per-tick contract</h2>
 * <p>The caller supplies the read-only player and world snapshots, the current
 * target snapshot, and the desired mode. One call either returns the follower's
 * {@link NavInput}, or stops with {@link NavInput#NONE} (no movement needed /
 * no route / hold / dead target / RETREAT already satisfied) or
 * {@link NavInput#STOP} (dead or blocked player, or a follower replan report).
 * Planning is synchronous on the calling thread; the navigator never starts
 * threads and never touches a live world.
 *
 * <h2>Planning and replanning</h2>
 * <ul>
 *   <li>The first tick with an active mode plans.</li>
 *   <li>A re-plan is requested when the target has moved more than
 *       {@link CombatNavSettings#targetMoveThreshold()} from the snapshot used
 *       for the current route/attempt, or when
 *       {@link CombatNavSettings#retargetTicks()} ticks have elapsed.</li>
 *   <li>A mode change discards the old route and plans the new one.</li>
 *   <li>An asynchronous planner may answer {@code null} only because it
 *       submitted a plan ({@link CombatNavPlanner#pendingPlan()}). When a
 *       follower route is already active, the navigator keeps that route and
 *       its input, records {@link #REASON_PLAN_PENDING}, and consumes the new
 *       plan on a later retarget. Target movement still requests a fresh plan
 *       immediately; the async facade de-duplicates an in-flight request for
 *       the same target.</li>
 *   <li>If {@link NavPathFollower#needsReplan()} reports {@code stuck},
 *       {@code off_path}, or {@code jump_budget}, the navigator clears the route,
 *       exposes {@code needsPlan() == true}, and returns {@link NavInput#STOP};
 *       the next tick plans again.</li>
 *   <li>A planner failure (null/empty path without a pending async plan, or a
 *       {@link RuntimeException}) is a fallback, never an exception out of
 *       {@link #tick}. The navigator clears the route, keeps
 *       {@code needsPlan() == true}, records {@code no_path}/{@code plan_failed},
 *       and waits {@link CombatNavSettings#planRetryCooldownTicks()} ticks
 *       before the next full planning attempt. A target move beyond the
 *       threshold retries immediately. {@link #pending()} and
 *       {@link #retryCooldownTicks()} expose the no-route/backoff state to an
 *       M3b worker.</li>
 * </ul>
 *
 * <h2>Arrival, HOLD, and CHASE stall</h2>
 * <p>CHASE stops before planning once the target is within
 * {@link CombatNavSettings#holdRange()} (reason {@code hold}), or within
 * {@link CombatNavSettings#chaseRange()} (reason {@code in_reach}). KITE and
 * RETREAT stop when the follower reaches its goal. Arrival is latched: a
 * stationary target does not trigger an empty replan every retarget interval.
 * The latch breaks when the target moves beyond the threshold, the mode changes,
 * the player is displaced more than {@link CombatNavSettings#arrivalTolerance()}
 * from the arrival point (knockback), or {@link #cancel()} is called. This means
 * a knocked-away player re-enters KITE/RETREAT/CHASE planning instead of
 * remaining stuck in {@code arrived}.
 *
 * <p>RETREAT also stops before planning once the player is at least
 * {@code retreatDistance - arrivalTolerance} away from the target, so being
 * knocked farther out never produces a route back toward the target.
 *
 * <p>CHASE can arrive at a point slightly outside the hold band because the
 * M3a CHASE goal is a radius-2 {@link NavGoalNear} region. To avoid a one-node
 * A* loop, at most {@value #MAX_CHASE_TIGHTEN_ATTEMPTS} tightening re-plan is
 * attempted; if the route still ends outside the band, the navigator latches
 * with reason {@code chase_stalled} until the target moves, the player is
 * displaced, or the mode changes.
 *
 * <p>{@link #cancel()} clears the route and plan context. A later call to
 * {@link #tick} is a new intent and plans again; callers that need a persistent
 * stop should stop ticking.
 *
 * <p>Instances are mutable and not thread-safe; use one navigator per executing
 * combatant and tick it from one thread.
 */
public final class CombatNavigator {

    /** Maximum CHASE tightening re-plans after an arrival outside the hold band. */
    public static final int MAX_CHASE_TIGHTEN_ATTEMPTS = 1;

    /** No route or no movement requested yet. */
    public static final String REASON_IDLE = "idle";
    /** A CHASE route is active. */
    public static final String REASON_CHASE = "chase";
    /** HOLD mode, the hold band, or CHASE arrival. */
    public static final String REASON_HOLD = "hold";
    /** A KITE route is active. */
    public static final String REASON_KITE = "kite";
    /** A RETREAT route is active. */
    public static final String REASON_RETREAT = "retreat";
    /** CHASE target is inside the tighter chase range. */
    public static final String REASON_IN_REACH = "in_reach";
    /** KITE or RETREAT reached its goal. */
    public static final String REASON_ARRIVED = "arrived";
    /** The planner returned null or an empty route. */
    public static final String REASON_NO_PATH = "no_path";
    /** The planner threw a RuntimeException or returned an unusable path. */
    public static final String REASON_PLAN_FAILED = "plan_failed";
    /** The target is dead or has non-positive health. */
    public static final String REASON_TARGET_DEAD = "target_dead";
    /** The player is dead. */
    public static final String REASON_PLAYER_DEAD = "player_dead";
    /** A screen/container blocks movement input. */
    public static final String REASON_SCREEN_OPEN = "screen_open";
    /** The player snapshot contains a non-finite coordinate. */
    public static final String REASON_INVALID_PLAYER = "invalid_player";
    /** Explicit {@link #cancel()}. */
    public static final String REASON_CANCELLED = "cancelled";
    /** Fallback reason when a follower reports a replan without one. */
    public static final String REASON_REPLAN = "replan";
    /** CHASE is latched after the tightening cap still left it outside the band. */
    public static final String REASON_CHASE_STALLED = "chase_stalled";
    /** RETREAT is already satisfied within the configured tolerance. */
    public static final String REASON_RETREAT_SATISFIED = "retreat_satisfied";
    /**
     * An async planner submitted a new route while the previous follower is
     * still active; the old route is kept until the new plan is ready.
     */
    public static final String REASON_PLAN_PENDING = "plan_pending";

    private final CombatNavPlanner planner;
    private final CombatNavSettings settings;

    private CombatNavMode lastMode;
    private CombatNavMode plannedMode;
    private CombatNavTarget plannedTarget;
    private CombatNavTarget lastAttemptTarget;
    private NavPath path;
    private NavPathFollower follower;
    private int ticksSincePlan;
    private int retryCooldownTicks;
    private boolean needsPlan = true;
    private boolean arrived;
    private boolean hasArrivedPosition;
    private double arrivedX;
    private double arrivedY;
    private double arrivedZ;
    private int chaseTightenAttempts;
    private String reason = REASON_IDLE;

    /**
     * Creates a navigator.
     *
     * @throws NullPointerException if either argument is null
     */
    public CombatNavigator(CombatNavPlanner planner, CombatNavSettings settings) {
        this.planner = Objects.requireNonNull(planner, "planner");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /**
     * Advances one client tick.
     *
     * <p>All arguments are read-only snapshots. The method never throws for an
     * unreachable target or a planner failure; it may throw
     * {@link NullPointerException} only for a null argument.
     *
     * @param player current player snapshot
     * @param world read-only world snapshot used for planning
     * @param target current target snapshot
     * @param mode requested combat movement mode
     * @return movement intent for this tick
     */
    public NavInput tick(
            NavPlayer player,
            NavWorld world,
            CombatNavTarget target,
            CombatNavMode mode) {
        return tick(player, world, target, mode, List.of());
    }

    /**
     * Advances one client tick with read-only secondary-threat snapshots.
     *
     * <p>M5 L2 passes nearby hostiles (excluding the primary target, players,
     * pets and allowlisted/protected entities) so the planner can score flank,
     * standoff and retreat goals against their bodies and attack envelopes.
     * Threat snapshots are sampled at plan time and refreshed by the ordinary
     * target-move/retarget cadence; this method does not add a per-tick
     * avoidance loop. The four-argument overload is exactly this method with an
     * empty threat list, so pre-M5 callers and tests keep their behaviour.
     *
     * @param player current player snapshot
     * @param world read-only world snapshot used for planning
     * @param target current primary target snapshot
     * @param mode requested combat movement mode
     * @param threats immutable secondary threats; never {@code null}
     * @return movement intent for this tick
     */
    public NavInput tick(
            NavPlayer player,
            NavWorld world,
            CombatNavTarget target,
            CombatNavMode mode,
            List<CombatNavThreat> threats) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(threats, "threats");
        List<CombatNavThreat> activeThreats = List.copyOf(threats);
        lastMode = mode;

        if (!finite(player.x()) || !finite(player.y()) || !finite(player.z())) {
            stopRoute();
            reason = REASON_INVALID_PLAYER;
            return NavInput.NONE;
        }
        if (player.dead()) {
            stopRoute();
            reason = REASON_PLAYER_DEAD;
            return NavInput.STOP;
        }
        if (player.screenOpen()) {
            stopRoute();
            reason = REASON_SCREEN_OPEN;
            return NavInput.STOP;
        }
        if (target.dead()) {
            stopRoute();
            reason = REASON_TARGET_DEAD;
            return NavInput.NONE;
        }
        if (mode == CombatNavMode.HOLD) {
            if (follower == null && path == null) {
                // Nothing to keep dormant; a later CHASE still plans because
                // follower == null is an explicit needsNewPlan condition.
                needsPlan = false;
            }
            // Keep the existing route/ready plan dormant instead of tearing it
            // down. HOLD is selected at the melee band boundary and can flip
            // back to CHASE on the next 2-tick scan; discarding the route here
            // forced a fresh client-thread world capture on every flip. The
            // route is not ticked while HOLD is active, and the normal target
            // move / follower stuck path will replan if it became stale.
            reason = REASON_HOLD;
            return NavInput.NONE;
        }

        double distance = target.distanceTo(player.x(), player.y(), player.z());
        if (mode == CombatNavMode.CHASE) {
            if (distance <= settings.chaseRange()) {
                chaseTightenAttempts = 0;
                stopRoute();
                reason = REASON_IN_REACH;
                return NavInput.NONE;
            }
            if (distance <= settings.holdRange()) {
                chaseTightenAttempts = 0;
                stopRoute();
                reason = REASON_HOLD;
                return NavInput.NONE;
            }
        }

        if (mode == CombatNavMode.RETREAT) {
            double satisfiedDistance =
                    settings.retreatDistance() - settings.arrivalTolerance();
            double horizontalDistance = target.horizontalDistanceTo(player.x(), player.z());
            if (horizontalDistance >= satisfiedDistance) {
                stopRoute();
                reason = REASON_RETREAT_SATISFIED;
                return NavInput.NONE;
            }
        }

        if (arrived) {
            boolean targetMoved = plannedTarget != null
                    && target.distanceTo(plannedTarget.x(), plannedTarget.y(), plannedTarget.z())
                            > settings.targetMoveThreshold();
            boolean modeChanged = plannedMode != null && plannedMode != mode;
            boolean chaseOutOfBand =
                    mode == CombatNavMode.CHASE && distance > settings.holdRange();
            boolean playerMoved = hasArrivedPosition
                    && Math.sqrt(squared(player.x() - arrivedX)
                            + squared(player.y() - arrivedY)
                            + squared(player.z() - arrivedZ))
                            > settings.arrivalTolerance();
            if (chaseOutOfBand && !targetMoved && !modeChanged && !playerMoved
                    && chaseTightenAttempts >= MAX_CHASE_TIGHTEN_ATTEMPTS) {
                reason = REASON_CHASE_STALLED;
                return NavInput.NONE;
            }
            if (!targetMoved && !modeChanged && !chaseOutOfBand && !playerMoved) {
                return NavInput.NONE;
            }
            if (targetMoved || modeChanged || playerMoved) {
                chaseTightenAttempts = 0;
            }
            if (chaseOutOfBand) {
                chaseTightenAttempts++;
            }
            arrived = false;
            hasArrivedPosition = false;
            path = null;
            follower = null;
            ticksSincePlan = 0;
            needsPlan = true;
            retryCooldownTicks = 0;
            if (modeChanged) {
                plannedMode = null;
                plannedTarget = null;
                lastAttemptTarget = null;
            }
        }

        if (plannedMode != null && plannedMode != mode) {
            stopRoute();
            needsPlan = true;
        }

        if (follower != null && follower.needsReplan()) {
            String report = follower.replanReason();
            clearRoute();
            clearPlanContext();
            needsPlan = true;
            retryCooldownTicks = 0;
            reason = report == null ? REASON_REPLAN : report;
            return NavInput.STOP;
        }

        CombatNavTarget reference = follower != null ? plannedTarget : lastAttemptTarget;
        boolean targetMoved = reference != null
                && target.distanceTo(reference.x(), reference.y(), reference.z())
                        > settings.targetMoveThreshold();
        if (targetMoved) {
            chaseTightenAttempts = 0;
            retryCooldownTicks = 0;
            if (follower == null) {
                needsPlan = true;
            }
        }

        ticksSincePlan++;
        boolean retargetDue = follower != null && ticksSincePlan >= settings.retargetTicks();
        // Target movement always retries immediately: the async planner
        // de-duplicates an in-flight request for the same target, so this does
        // not capture a new world every tick. Periodic retargets only keep the
        // old follower until the pending plan is ready.
        boolean targetMoveDue = targetMoved;
        boolean needsNewPlan = needsPlan || follower == null || path == null
                || targetMoveDue || retargetDue;
        if (needsNewPlan) {
            if (retryCooldownTicks > 0) {
                retryCooldownTicks--;
                return NavInput.NONE;
            }
            if (!plan(player, world, target, mode, activeThreats)) {
                return NavInput.NONE;
            }
        }

        NavInput input = follower.tick(player);
        if (follower.needsReplan()) {
            String report = follower.replanReason();
            clearRoute();
            clearPlanContext();
            needsPlan = true;
            retryCooldownTicks = 0;
            reason = report == null ? REASON_REPLAN : report;
            return NavInput.STOP;
        }
        if (follower.arrived()) {
            finishArrival(mode, player);
            return NavInput.NONE;
        }
        return input;
    }

    /** Last mode passed to {@link #tick}, or {@code null} before the first tick. */
    public CombatNavMode mode() {
        return lastMode;
    }

    /**
     * True while no route is active and the navigator still wants a plan. This
     * includes the planner-failure backoff; {@link #retryCooldownTicks()} tells
     * an M3b worker how long to wait before the next attempt.
     */
    public boolean pending() {
        return needsPlan;
    }

    /** True while the navigator wants a (new) route before it can move. */
    public boolean needsPlan() {
        return needsPlan;
    }

    /** Remaining planner-failure backoff ticks; 0 when an attempt is allowed. */
    public int retryCooldownTicks() {
        return retryCooldownTicks;
    }

    /** Human-readable reason for the current state; never {@code null}. */
    public String reason() {
        return reason;
    }

    /** True while an active follower route is being executed. */
    public boolean hasPath() {
        return path != null
                && follower != null
                && !needsPlan
                && !arrived
                && !follower.arrived()
                && !follower.needsReplan();
    }

    /**
     * Cancels the current route and clears all plan context. A later
     * {@link #tick} is treated as a new intent and plans again.
     */
    public void cancel() {
        stopRoute();
        reason = REASON_CANCELLED;
    }

    private boolean plan(
            NavPlayer player,
            NavWorld world,
            CombatNavTarget target,
            CombatNavMode mode,
            List<CombatNavThreat> threats) {
        lastAttemptTarget = target;
        NavPath newPath;
        NavPathFollower newFollower;
        try {
            newPath = planner.plan(
                    world,
                    cell(player.x()),
                    cell(player.y()),
                    cell(player.z()),
                    target,
                    mode,
                    settings,
                    threats);
            if (newPath == null || newPath.isEmpty()) {
                if (follower != null && planner.pendingPlan()) {
                    // A periodic retarget only submitted an async plan. Keep
                    // the current follower so the route does not drop back to
                    // local movement for the ticks needed to finish A*.
                    ticksSincePlan = 0;
                    needsPlan = false;
                    retryCooldownTicks = 0;
                    reason = REASON_PLAN_PENDING;
                    return true;
                }
                failPlan(REASON_NO_PATH);
                return false;
            }
            newFollower = new NavPathFollower(newPath, settings.followerSettings());
        } catch (RuntimeException exception) {
            failPlan(REASON_PLAN_FAILED);
            return false;
        }
        path = newPath;
        follower = newFollower;
        plannedTarget = target;
        plannedMode = mode;
        ticksSincePlan = 0;
        needsPlan = false;
        arrived = false;
        hasArrivedPosition = false;
        retryCooldownTicks = 0;
        reason = reasonFor(mode);
        return true;
    }

    private void failPlan(String failureReason) {
        clearRoute();
        clearPlanContext();
        needsPlan = true;
        retryCooldownTicks = settings.planRetryCooldownTicks();
        reason = failureReason;
    }

    private void finishArrival(CombatNavMode mode, NavPlayer player) {
        path = null;
        follower = null;
        ticksSincePlan = 0;
        needsPlan = false;
        arrived = true;
        hasArrivedPosition = true;
        arrivedX = player.x();
        arrivedY = player.y();
        arrivedZ = player.z();
        retryCooldownTicks = 0;
        reason = mode == CombatNavMode.CHASE ? REASON_HOLD : REASON_ARRIVED;
    }

    private void stopRoute() {
        if (follower != null) {
            follower.cancel();
        }
        clearRoute();
        clearPlanContext();
        needsPlan = false;
        retryCooldownTicks = 0;
        lastAttemptTarget = null;
        chaseTightenAttempts = 0;
    }

    private void clearRoute() {
        path = null;
        follower = null;
        ticksSincePlan = 0;
        arrived = false;
        hasArrivedPosition = false;
    }

    private void clearPlanContext() {
        plannedTarget = null;
        plannedMode = null;
    }

    private static String reasonFor(CombatNavMode mode) {
        return switch (mode) {
            case CHASE -> REASON_CHASE;
            case KITE -> REASON_KITE;
            case RETREAT -> REASON_RETREAT;
            case HOLD -> REASON_HOLD;
        };
    }

    private static int cell(double coordinate) {
        return (int) Math.floor(coordinate);
    }

    private static boolean finite(double value) {
        return Double.isFinite(value);
    }

    private static double squared(double value) {
        return value * value;
    }
}
