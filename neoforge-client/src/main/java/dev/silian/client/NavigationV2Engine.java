package dev.silian.client;

import dev.silian.client.nav.NavBlockExecutor;
import dev.silian.client.nav.NavBlockOps;
import dev.silian.client.nav.NavFollowerSettings;
import dev.silian.client.nav.NavGoal;
import dev.silian.client.nav.NavGoalBlock;
import dev.silian.client.nav.NavGoalNear;
import dev.silian.client.nav.NavInput;
import dev.silian.client.nav.NavMove;
import dev.silian.client.nav.NavPath;
import dev.silian.client.nav.NavPathFollower;
import dev.silian.client.nav.NavPathGuard;
import dev.silian.client.nav.NavPathNode;
import dev.silian.client.nav.NavPlayer;
import dev.silian.client.nav.NavResult;
import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavStart;
import dev.silian.client.nav.NavStatus;
import dev.silian.client.nav.NavWorld;
import dev.silian.client.nav.NavWorldProvider;
import dev.silian.client.nav.OpResult;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.function.LongSupplier;

/**
 * M2b2 v2 navigation engine: bounded A* on the shared planner worker plus
 * {@link NavPathFollower} execution on the client thread.
 *
 * <p>Responsibilities split:
 *
 * <ul>
 *   <li><b>client thread</b> ({@link #start}, {@link #onClientTick},
 *       {@link #onMovementInput}, {@link #stop}, {@link #disconnect}):
 *       validate the request, capture one bounded immutable {@link NavSnapshot}
 *       through {@link NavBody#captureSnapshot(int, boolean)} with the M4b1b
 *       fact capture (still never A*), sample the player, dispatch A*, turn the
 *       follower's world-space unit vector into the local forward/left input
 *       with the current player yaw, and face the current waypoint after the
 *       movement tick (presentation only, like v1). A* itself never runs on the
 *       client thread;</li>
 *   <li><b>planner worker</b>: one bounded {@link NavV2PathPlanner#plan} call
 *       over the immutable {@link ClientNavWorld}. Results carry a generation
 *       token and are discarded after cancel/stop/disconnect; the pending
 *       {@link FutureTask} is cancelled as well, and A* checks the interrupt
 *       flag every 64 expansions.</li>
 * </ul>
 *
 * <h2>Request semantics</h2>
 * <p>Both {@code kind=point} and {@code kind=tree} reach this engine when the
 * owner-selected {@link NavigationConfig} names v2. A point goal uses
 * {@code exact=true} for the exact {@link NavGoalBlock} and {@code exact=false}
 * for a one-block {@link NavGoalNear} region around the requested foot cell. A
 * tree goal resolves the tree through the shared L2
 * {@link TreeGoalResolver}/{@link LandmarkFinder} (the same parse v1 uses) and
 * plans to a one-block {@link NavGoalNear} region around the resolved stand; it
 * does not copy tree geometry or silently fall back to v1. Both goal kinds then
 * follow the dense A* route to the final waypoint with the follower's 0.25
 * final tolerance. Because {@link NavGoalNear} accepts any navigable cell in
 * that region, a non-exact request with {@code allow_water=true} may end on a
 * valid water node next to the requested dry cell/stand.
 *
 * <p><b>Start tolerance.</b> The captured foot cell may be a slab, stair,
 * carpet, snow layer or similar non-full support. When the snapshot says the
 * player is on the ground and the raw foot block is {@code OBSTACLE}/
 * {@code WATER_SOLID}, the engine enables the start-only
 * {@link NavStart#isSupportedStartCell} rule (also covers a dry foot cell
 * carried by an adjacent block); intermediate waypoints and goals are never
 * relaxed. A full solid block at the foot (embedded player) stays
 * {@code INVALID_START}.
 *
 * <h2>Replanning</h2>
 * <p>The follower reports {@code stuck}, {@code off_path} or {@code jump_budget};
 * the engine re-plans the same goal from the player's current position at most
 * {@link NavigationConfig#replanAttempts()} times. A tree replan reuses the
 * {@link TreeTarget} resolved by the first plan (it does not rescan or pick a
 * different tree); a point replan reuses the requested cell. While a replan is
 * in flight the state stays {@code planning} (non-terminal) with the replan
 * reason in {@code error}/{@code blocked_reason}; a new snapshot is captured on
 * the client thread and a new generation starts. When the budget is exhausted
 * the run ends in an existing top-level state ({@code stuck}/{@code off_path})
 * with an additive error string.
 *
 * <h2>M4b1b2 block operations</h2>
 * <p>When the planned route contains MINE/PLACE, the engine creates one
 * {@link NavBlockExecutor} for that immutable {@link NavPath} with the same
 * {@link NavSettings} used for planning. Each client tick asks the executor
 * first; {@code PAUSED} suppresses movement, {@code NEEDS_REPLAN} enters the
 * bounded replan path (preserving the executor reason as
 * {@code blocked_reason}), {@code CANCELLED} terminates navigation, and
 * {@code DONE} calls
 * {@link NavPathFollower#completeBlockOperation(int)} before the follower moves
 * through the waypoint. The executor's world provider captures a fresh
 * {@code captureLiveSnapshot} before and after every operation so the
 * post-operation revalidation sees the server-confirmed block change. The
 * additive {@code block_op} status records the current/last operation; the
 * capability flag and {@code safe} preset keep break/place off by default.
 *
 * <p><b>B4a live movement.</b> Ladder climbs only need the captured
 * {@code CLIMBABLE} kind; the engine does not add any input beyond the ordinary
 * follower. A closed wooden door reaches {@code MinecraftNavBlockOps.openDoor}
 * through the same executor. A {@code BACKPLACE} edge makes the executor pause
 * until the player is behind the gap edge: while {@code backingOff()} the
 * engine projects a world-space vector from the destination back to the source
 * into local input and sets the sneak intent; after the placement is sent it
 * holds a zero-vector sneak input until {@code DONE}. {@code safe} keeps all
 * three flags false, so no existing route changes.
 *
 * <h2>B1 segment and executor guards</h2>
 * <p>A search may return {@link NavStatus#SEGMENT}: a legal best-so-far route
 * that does not reach the goal. The engine follows it, and when the follower
 * reaches the segment end it replans through the same bounded replan budget
 * instead of reporting {@code arrived} (a repeated segment ends in
 * {@code stuck/segment_replan_exhausted}). Every v2 follower also carries a
 * {@link dev.silian.client.nav.NavPathGuard}: distance/timeout guards always
 * run; MINE/PLACE routes additionally get live cost verification and the
 * +/-10 toBreak/toPlace rescan from a fresh live world. Ordinary routes do not
 * yet have a cheap live block-state seam, so their guard does not claim live
 * cost verification.
 *
 * <h2>Arrival</h2>
 * <p>The follower already requires the final waypoint to be consumed on the
 * ground or in water. The engine requires
 * {@link #ARRIVAL_DEBOUNCE_TICKS} consecutive arrival observations before it
 * reports {@code arrived}: the first tick is the detection tick, the remaining
 * one tick is a zero-input settle tick for the physics step. Navigation-owned
 * input is then cleared. A single-node route (start already satisfies the goal)
 * arrives immediately.
 *
 * <h2>Not covered by M2b2</h2>
 * <p>No drowning/breath model, no fall-damage model, no partial-collision
 * revalidation and no real-machine claim. Camera/body rotation exists only as
 * the v1-compatible cosmetic waypoint look and never feeds planning or safety.
 * Water is allowed only while the v2 run's config has {@code allow_water=true};
 * lava always cancels. The class is package-private and single-flight: one
 * active route.
 */
final class NavigationV2Engine {
    static final String ENGINE = NavigationStatus.ENGINE_V2;
    /**
     * Consecutive client ticks that must observe the follower as arrived before
     * the engine reports {@code arrived}. The first tick is the detection tick,
     * so {@code 2} means exactly one extra zero-input settle tick.
     */
    static final int ARRIVAL_DEBOUNCE_TICKS = 2;
    /** Hard cap for a route-specific jump budget; a longer route replans/fails. */
    static final int MAX_JUMP_BUDGET = 32;
    /** Extra jump presses allowed above the planned jump-edge count. */
    static final int JUMP_BUDGET_MARGIN = 2;
    /**
     * v1 checks the tree trunk every 10 navigating ticks; v2 keeps the same
     * cadence so a chopped target ends in {@code target_lost} instead of walking
     * to a stale stand.
     */
    static final int TREE_TARGET_CHECK_TICKS = 10;
    /** Client-side planning watchdog margin above the configured A* timeout. */
    static final long PLANNING_MARGIN_MS = 1_000L;
    /**
     * Route executor per-operation budget. It is longer than the live adapter's
     * own {@link MinecraftNavBlockOps#CONFIRM_TIMEOUT_TICKS} (80) and
     * deliberately much shorter than the pure executor default (200).
     */
    static final int BLOCK_OP_TIMEOUT_TICKS = 120;

    private static final NavBlockOps UNAVAILABLE_BLOCK_OPS = new NavBlockOps() {
        @Override
        public OpResult breakBlock(int x, int y, int z) {
            return OpResult.rejected("block_ops_unavailable");
        }

        @Override
        public OpResult placeBlock(int x, int y, int z) {
            return OpResult.rejected("block_ops_unavailable");
        }

        @Override
        public OpResult poll() {
            return OpResult.failed("block_ops_unavailable");
        }

        @Override
        public boolean isBusy() {
            return false;
        }

        @Override
        public void cancel() {}
    };

    private final NavBody body;
    private final NavV2PathPlanner planner;
    private final Executor worker;
    private final LongSupplier clock;
    private final NavigationDiagnostics diagnostics;
    private final Object lock = new Object();

    private volatile NavigationStatus status = NavigationStatus.idle();
    private long generation;
    private String state = NavigationStatus.IDLE;
    private NavigationConfig config = NavigationConfig.safe();
    /** Requested kind; decides whether a replan reuses the resolved tree target. */
    private String goalKind = "point";
    private NavPoint goalPoint;
    private boolean exactFinalArrival;
    private int maxDistance;
    private TreeTarget target;
    /** Client-tick cadence for the v1-compatible tree target-present check. */
    private int targetCheckTicks;
    private NavPath path;
    private NavPathFollower follower;
    private NavPathGuard guard;
    /**
     * True when the active path reaches the requested goal; false for a
     * Baritone best-so-far {@code SEGMENT}. A segment end triggers a bounded
     * replan instead of a false {@code arrived}.
     */
    private boolean completeRoute;
    /** Completed/replaced routes, capped at 300 with the oldest 50 dropped. */
    private final Deque<NavPath> pathHistory = new ArrayDeque<>();
    private NavBlockOps blockOps;
    private NavBlockExecutor blockExecutor;
    private NavigationStatus.BlockOp blockOp;
    private String blockExecutorFailureReason;
    private boolean allowHomeOverride;
    /** Desired input for the current tick; applied on MovementInputUpdateEvent. */
    private NavInput pendingInput;
    private int arrivalTicks;
    private long startedAtMillis;
    private long finishedAtMillis;
    private double lastDistance;
    private int replans;
    private long planMs;
    private String planningReason;
    private String blockedReason;
    private String correlationId;
    private volatile PlanEnvelope planResult;
    private FutureTask<Void> planTask;

    NavigationV2Engine(
            NavBody body,
            Executor worker,
            LongSupplier clock,
            NavigationDiagnostics diagnostics,
            NavV2PathPlanner planner) {
        this.body = Objects.requireNonNull(body, "body");
        this.worker = Objects.requireNonNull(worker, "worker");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.diagnostics = diagnostics == null ? NavigationDiagnostics.NONE : diagnostics;
        this.planner = Objects.requireNonNull(planner, "planner");
    }

    NavigationStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return isActiveLocked();
        }
    }

    /**
     * Installs the live block-operation adapter. Called once at client
     * construction; tests inject a fake. A null adapter keeps block-operation
     * routes fail-closed through {@link #UNAVAILABLE_BLOCK_OPS}.
     */
    void setBlockOps(NavBlockOps blockOps) {
        this.blockOps = blockOps;
    }

    /**
     * Starts one v2 navigation for a point or tree goal. Called on the client
     * thread.
     *
     * @throws ClientException for invalid kind/distance/point, an active
     *     navigation, or an immediate cancellation reason
     */
    NavigationStatus start(
            String kind,
            int maxDistance,
            NavPoint point,
            boolean exactFinalArrival,
            String correlationId,
            NavigationConfig config) throws ClientException {
        return start(kind, maxDistance, point, exactFinalArrival, correlationId, config, false);
    }

    /**
     * Starts one v2 navigation with the explicit task-level home override hook.
     * The production controller always passes {@code false}; a later task layer
     * may opt in. The override only bypasses the home radius inside
     * {@link HomeGuard}, never the unconditional critical-block layer.
     */
    NavigationStatus start(
            String kind,
            int maxDistance,
            NavPoint point,
            boolean exactFinalArrival,
            String correlationId,
            NavigationConfig config,
            boolean allowHomeOverride) throws ClientException {
        Objects.requireNonNull(config, "config");
        if (!"point".equals(kind) && !"tree".equals(kind)) {
            throw new ClientException(
                    400, "invalid_navigation_kind", "kind must be tree or point");
        }
        NavigationController.validateStart(kind, maxDistance, point);
        String reason = body.cancellationReason(config.allowWater());
        if (reason != null) {
            throw NavigationController.cancellationException(reason);
        }
        long startGeneration;
        synchronized (lock) {
            if (isActiveLocked()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            startGeneration = ++generation;
            this.config = config;
            this.allowHomeOverride = allowHomeOverride;
            this.correlationId = correlationId;
            this.goalKind = kind;
            this.goalPoint = point;
            this.exactFinalArrival = exactFinalArrival && "point".equals(kind);
            this.maxDistance = maxDistance;
            state = NavigationStatus.PLANNING;
            target = null;
            targetCheckTicks = 0;
            path = null;
            follower = null;
            guard = null;
            completeRoute = false;
            pathHistory.clear();
            blockOp = null;
            cancelBlockExecutorLocked();
            pendingInput = null;
            arrivalTicks = 0;
            startedAtMillis = clock.getAsLong();
            finishedAtMillis = 0L;
            lastDistance = 0.0;
            replans = 0;
            planMs = 0L;
            planningReason = null;
            blockedReason = null;
            planResult = null;
            cancelPlanTaskLocked();
            status = new NavigationStatus(
                    NavigationStatus.PLANNING, null, 0.0, null, 0L, null,
                    ENGINE, 0, 0.0, 0, 0L, null, null);
        }
        try {
            body.executeOnClientThread(() -> captureAndPlan(startGeneration));
        } catch (Throwable throwable) {
            finish(startGeneration, NavigationStatus.UNSUPPORTED_STATE, "navigation_unavailable");
            throw new ClientException(503, "navigation_unavailable", "The client could not start navigation");
        }
        return status;
    }

    /** ClientTickEvent.Post: planning poll, follower tick and arrival checks. */
    void onClientTick() {
        long now = clock.getAsLong();
        boolean clear = false;
        synchronized (lock) {
            if (!isActiveLocked()) {
                return;
            }
            String reason = body.cancellationReason(config.allowWater());
            if (reason != null) {
                finishLocked(NavigationController.stateForReason(reason), reason, now);
                clear = true;
            } else if (NavigationStatus.PLANNING.equals(state)) {
                if (now - startedAtMillis > planningTimeoutMs()) {
                    finishLocked(NavigationStatus.TIMEOUT, "planning_timeout", now);
                    clear = true;
                } else {
                    PlanEnvelope envelope = planResult;
                    if (envelope != null && envelope.generation == generation) {
                        planResult = null;
                        planMs = envelope.planMs;
                        if (envelope.failure != null) {
                            recordPlanningFailure(
                                    envelope.failure.state, envelope.failure.error);
                            finishLocked(
                                    envelope.failure.state, envelope.failure.error, now);
                            clear = true;
                        } else if (!envelope.result.hasPath()) {
                            Failure failure = failureFor(envelope.result.status());
                            recordPlanningFailure(failure.state, failure.error);
                            finishLocked(failure.state, failure.error, now);
                            clear = true;
                        } else {
                            beginFollowingLocked(envelope, now);
                            if (!isActiveLocked()) {
                                clear = true;
                            }
                        }
                    } else {
                        updateStatusLocked(now, planningReason);
                    }
                }
            } else if (NavigationStatus.NAVIGATING.equals(state)) {
                if (now - startedAtMillis > NavigationController.NAVIGATION_TIMEOUT_MS) {
                    finishLocked(NavigationStatus.TIMEOUT, "navigation_timeout", now);
                    clear = true;
                } else if ("tree".equals(goalKind)
                        && ++targetCheckTicks % TREE_TARGET_CHECK_TICKS == 0
                        && !targetPresent(target)) {
                    finishLocked(NavigationStatus.TARGET_LOST, "target_block_missing", now);
                    clear = true;
                } else {
                    NavPlayer player;
                    try {
                        player = body.navPlayer();
                    } catch (ClientException exception) {
                        finishLocked(NavigationStatus.DISCONNECTED, exception.code(), now);
                        clear = true;
                        player = null;
                    } catch (Throwable throwable) {
                        finishLocked(NavigationStatus.UNSUPPORTED_STATE, "player_state_failed", now);
                        clear = true;
                        player = null;
                    }
                    if (player != null && !followLocked(player, now)) {
                        clear = true;
                    }
                }
            }
        }
        if (clear) {
            clearInputSoon();
        }
    }

    /** MovementInputUpdateEvent: project the pending world vector into local input. */
    void onMovementInput() {
        long now = clock.getAsLong();
        boolean clear = false;
        synchronized (lock) {
            if (!NavigationStatus.NAVIGATING.equals(state)) {
                return;
            }
            // v1 checks cancellation here too: the movement event can fire
            // before the next client tick, and a fresh owner key press must not
            // be overwritten by navigation input for even one tick.
            String reason = body.cancellationReason(config.allowWater());
            if (reason != null) {
                finishLocked(NavigationController.stateForReason(reason), reason, now);
                clear = true;
            } else if (pendingInput == null) {
                return;
            } else {
                NavInput input = pendingInput;
                if (input.stop()) {
                    try {
                        body.applyInput(0.0F, 0.0F, false, false);
                    } catch (Throwable ignored) {
                        // A failed zero-input write is not actionable; the tick
                        // path will notice the disconnect.
                    }
                    return;
                }
                NavPlayerState player;
                try {
                    player = body.playerState();
                } catch (ClientException exception) {
                    finishLocked(NavigationStatus.DISCONNECTED, exception.code(), now);
                    clear = true;
                    player = null;
                } catch (Throwable throwable) {
                    finishLocked(NavigationStatus.UNSUPPORTED_STATE, "player_state_failed", now);
                    clear = true;
                    player = null;
                }
                if (player != null) {
                    NavigationMovement.NavProjection projection =
                            NavigationMovement.project(input.dx(), input.dz(), player.yaw());
                    try {
                        body.applyInput(
                                projection.forward(),
                                projection.left(),
                                input.jump(),
                                input.sprint(),
                                input.sneak());
                    } catch (Throwable throwable) {
                        finishLocked(NavigationStatus.UNSUPPORTED_STATE, "input_failed", now);
                        clear = true;
                    }
                }
            }
        }
        if (clear) {
            clearInputSoon();
        }
    }

    void stop() {
        boolean clear = false;
        synchronized (lock) {
            if (isActiveLocked()) {
                finishLocked(
                        NavigationStatus.CANCELLED, "stop_requested", clock.getAsLong());
                clear = true;
            }
        }
        if (clear) {
            clearInputSoon();
        }
    }

    void disconnect() {
        boolean clear = false;
        synchronized (lock) {
            if (isActiveLocked()) {
                finishLocked(
                        NavigationStatus.DISCONNECTED, "connection_lost", clock.getAsLong());
                clear = true;
            }
        }
        if (clear) {
            clearInputSoon();
        }
    }

    /** Stops the state machine; the shared worker is owned by NavigationController. */
    void close() {
        stop();
    }

    /**
     * Advances the follower for one tick. Returns false when navigation became
     * terminal (the caller must clear input).
     */
    private boolean followLocked(NavPlayer player, long now) {
        if (arrivalTicks > 0) {
            pendingInput = NavInput.STOP;
            blockOp = null;
            arrivalTicks++;
            if (arrivalTicks >= ARRIVAL_DEBOUNCE_TICKS) {
                finishLocked(NavigationStatus.ARRIVED, null, now);
                return false;
            }
            updateStatusLocked(now, null);
            return true;
        }
        NavBlockExecutor.TickResult blockResult = tickBlockExecutor(player);
        if (blockResult == NavBlockExecutor.TickResult.PAUSED) {
            pendingInput = blockOperationInput();
            lastDistance = distanceToTarget(player);
            updateStatusLocked(now, null);
            return true;
        }
        if (blockResult == NavBlockExecutor.TickResult.NEEDS_REPLAN) {
            handleBlockOpReplanLocked(now);
            return isActiveLocked();
        }
        if (blockResult == NavBlockExecutor.TickResult.CANCELLED) {
            finishLocked(NavigationStatus.CANCELLED, "block_op_cancelled", now);
            return false;
        }
        NavInput input;
        try {
            input = follower.tick(player);
        } catch (Throwable throwable) {
            finishLocked(NavigationStatus.UNSUPPORTED_STATE, "follower_failed", now);
            return false;
        }
        pendingInput = input;
        if (!input.stop() && !follower.arrived()) {
            lookAtCurrentWaypointLocked();
        }
        if (follower.arrived()) {
            if (!completeRoute) {
                handleSegmentEndLocked(now);
                return isActiveLocked();
            }
            arrivalTicks = 1;
            pendingInput = NavInput.STOP;
            updateStatusLocked(now, null);
            return true;
        }
        if (follower.cancelled()) {
            finishLocked(NavigationStatus.CANCELLED, "cancelled", now);
            return false;
        }
        if (follower.needsReplan()) {
            handleReplanLocked(now);
            return isActiveLocked();
        }
        lastDistance = distanceToTarget(player);
        updateStatusLocked(now, null);
        return true;
    }

    /**
     * Presentation only: turn the body toward the follower's current waypoint
     * after this tick's movement input was computed, matching v1's
     * {@code lookAtCurrentWaypoint()} order. The next {@link #onMovementInput()}
     * therefore projects the pending world direction with the rotated yaw
     * instead of pressing the back key for a target behind the old facing.
     *
     * <p>Never called for a stop input (arrival settlement, block-operation
     * pause, replan) or an already arrived follower. Navigation state, A* and
     * the safety guards do not depend on the rotation, and a failed turn must
     * not fail navigation, so exceptions are swallowed.
     */
    private void lookAtCurrentWaypointLocked() {
        if (path == null || follower == null) {
            return;
        }
        int index = follower.nodeIndex();
        if (follower.arrived() || index < 0 || index >= path.size()) {
            return;
        }
        NavPathNode node = path.nodes().get(index);
        try {
            body.lookToward(
                    node.x() + 0.5,
                    node.y() + NavigationMovement.WAYPOINT_LOOK_HEIGHT,
                    node.z() + 0.5);
        } catch (Throwable ignored) {
            // Cosmetic only; a failed turn must never fail navigation.
        }
    }

    /**
     * Runs the M4b1b2 block executor for the follower's current waypoint and
     * records the additive {@code block_op} telemetry.
     *
     * <p>No exception can escape: a broken executor is converted into a
     * bounded replan through the same path as {@code adapter_exception}.
     */
    private NavBlockExecutor.TickResult tickBlockExecutor(NavPlayer player) {
        NavBlockExecutor executor = blockExecutor;
        if (executor == null) {
            blockOp = null;
            return NavBlockExecutor.TickResult.IDLE;
        }
        int index = follower.nodeIndex();
        NavBlockExecutor.TickResult result;
        try {
            result = executor.tick(player, path, index);
        } catch (RuntimeException exception) {
            blockOp = blockOpAt(index, "needs_replan", "adapter_exception", null);
            blockExecutorFailureReason = "adapter_exception";
            return NavBlockExecutor.TickResult.NEEDS_REPLAN;
        }
        switch (result) {
            case IDLE -> blockOp = null;
            case PAUSED -> blockOp = blockOpAt(index, "waiting", executor.reason(), executor);
            case DONE -> {
                follower.completeBlockOperation(index);
                blockOp = blockOpAt(index, "done", null, executor);
            }
            case NEEDS_REPLAN -> {
                String code = blockOperationCode(executor.reason(), executor.detail());
                blockExecutorFailureReason = code;
                blockOp = blockOpAt(index, "needs_replan", code, executor);
            }
            case CANCELLED -> blockOp = blockOpAt(index, "cancelled", executor.reason(), executor);
        }
        return result;
    }

    /**
     * B4a input while the block executor is paused.
     *
     * <p>Ordinary MINE/PLACE operations keep {@link NavInput#STOP}: the
     * follower must not move while the adapter works. A backplace that is still
     * backing away from the gap edge gets a world-space vector from the target
     * centre back to the source centre plus the sneak intent; the existing
     * {@link #onMovementInput()} projection rotates it into the player's local
     * forward/left keys. Once the executor has sent the placement it returns a
     * zero-vector sneak hold until {@code DONE}, so the player never releases
     * shift in the middle of the sneak-backplace ordering. Every other paused
     * operation remains a stop.
     */
    private NavInput blockOperationInput() {
        NavBlockExecutor executor = blockExecutor;
        if (executor == null) {
            return NavInput.STOP;
        }
        if (executor.backingOff() && path != null && follower != null) {
            int index = follower.nodeIndex();
            if (index > 0 && index < path.size()) {
                NavPathNode source = path.nodes().get(index - 1);
                NavPathNode target = path.nodes().get(index);
                double dx = source.x() - target.x();
                double dz = source.z() - target.z();
                double length = Math.hypot(dx, dz);
                if (length > 1.0e-9) {
                    return NavInput.of(dx / length, dz / length, false, false, true);
                }
            }
        }
        if (executor.holdingSneak()) {
            return NavInput.of(0.0, 0.0, false, false, true);
        }
        return NavInput.STOP;
    }

    /**
     * World box needed by the next live refresh: the remaining route from the
     * current anchor through the final waypoint, padded by one cell on every
     * side. The path was produced from one bounded planning snapshot, so this
     * box stays within that already-accepted scan size even when the player has
     * moved and the tail would fall outside a player-centred
     * {@code maxDistance + 4} box.
     */
    private int[] liveCaptureBounds() {
        if (path == null || path.isEmpty()) {
            return new int[] {-1, 0, -1, 1, 1, 1};
        }
        int from = 0;
        if (follower != null) {
            from = Math.max(0, Math.min(follower.nodeIndex() - 1, path.size() - 1));
        }
        NavPathNode first = path.nodes().get(from);
        int minX = first.x();
        int maxX = first.x();
        int minY = first.y();
        int maxY = first.y();
        int minZ = first.z();
        int maxZ = first.z();
        for (int index = from + 1; index < path.size(); index++) {
            NavPathNode node = path.nodes().get(index);
            minX = Math.min(minX, node.x());
            maxX = Math.max(maxX, node.x());
            minY = Math.min(minY, node.y());
            maxY = Math.max(maxY, node.y());
            minZ = Math.min(minZ, node.z());
            maxZ = Math.max(maxZ, node.z());
        }
        return new int[] {minX - 1, minY - 1, minZ - 1, maxX + 1, maxY + 1, maxZ + 1};
    }

    private NavigationStatus.BlockOp blockOpAt(
            int index, String state, String reason, NavBlockExecutor executor) {
        if (path == null || index < 0 || index >= path.size()) {
            return null;
        }
        NavPathNode node = path.nodes().get(index);
        NavMove move = node.move();
        if (move == null || !move.isBlockOperation()) {
            return null;
        }
        int x = node.x();
        int y = node.y();
        int z = node.z();
        if (executor != null && executor.hasOperationTarget()) {
            x = executor.operationX();
            y = executor.operationY();
            z = executor.operationZ();
        }
        return new NavigationStatus.BlockOp(
                move.isMine() ? "mine" : "place", state, reason, index, x, y, z);
    }

    /**
     * Replans after a failed/rejected/timed-out block operation or a failed
     * post-operation revalidation. The executor terminal reason is preserved as
     * the stable {@code blocked_reason} (for example {@code block_op_rejected},
     * {@code block_op_timeout} or {@code revalidate_failed}) instead of being
     * folded into the generic {@code no_progress_after_replans}.
     */
    private void handleBlockOpReplanLocked(long now) {
        String reason = blockExecutorFailureReason;
        blockExecutorFailureReason = null;
        pendingInput = NavInput.STOP;
        String code = blockOperationCode(reason);
        if (replans < config.replanAttempts() && beginReplanLocked(code, now)) {
            return;
        }
        finishLocked(NavigationStatus.STUCK, code, now);
    }

    private void handleReplanLocked(long now) {
        String reason = follower.replanReason();
        pendingInput = NavInput.STOP;
        if (replans < config.replanAttempts() && beginReplanLocked(reason, now)) {
            return;
        }
        finishLocked(terminalReplanState(reason), terminalReplanError(reason), now);
    }

    /**
     * Handles the end of a Baritone best-so-far {@code SEGMENT}: the route was
     * legal but did not reach the goal. Replan from the segment end through the
     * ordinary bounded replan path instead of reporting {@code arrived}.
     */
    private void handleSegmentEndLocked(long now) {
        pendingInput = NavInput.STOP;
        if (replans < config.replanAttempts() && beginReplanLocked("segment_end", now)) {
            return;
        }
        finishLocked(NavigationStatus.STUCK, "segment_replan_exhausted", now);
    }

    /**
     * Re-plans the same point from the player's current position. The status
     * stays non-terminal ({@code planning}) with the replan reason until the
     * worker result arrives.
     */
    private boolean beginReplanLocked(String reason, long now) {
        if (goalPoint == null) {
            return false;
        }
        replans++;
        long planGeneration = ++generation;
        rememberPathLocked(path);
        cancelPlanTaskLocked();
        cancelBlockExecutorLocked();
        blockOp = null;
        blockExecutorFailureReason = null;
        state = NavigationStatus.PLANNING;
        path = null;
        follower = null;
        guard = null;
        completeRoute = false;
        pendingInput = null;
        arrivalTicks = 0;
        planResult = null;
        targetCheckTicks = 0;
        startedAtMillis = now;
        finishedAtMillis = 0L;
        lastDistance = 0.0;
        planningReason = replanCode(reason);
        blockedReason = planningReason;
        updateStatusLocked(now, planningReason);
        recordReplanDiagnosticLocked(planningReason);
        try {
            body.executeOnClientThread(() -> captureAndPlan(planGeneration));
        } catch (Throwable throwable) {
            finishLocked(NavigationStatus.UNSUPPORTED_STATE, "replan_failed", now);
            return false;
        }
        return true;
    }

    /**
     * Records one replaced/finished route. Baritone keeps a path history for
     * backtracking/splicing; this engine caps it at 300 entries and drops the
     * oldest 50 in one batch when the cap is crossed, so trimming is amortised
     * instead of running on every replan.
     */
    private void rememberPathLocked(NavPath finished) {
        if (finished == null || finished.isEmpty()) {
            return;
        }
        if (!pathHistory.isEmpty() && pathHistory.peekLast() == finished) {
            return;
        }
        pathHistory.addLast(finished);
        trimPathHistory(pathHistory);
    }

    /**
     * Drops the oldest 50 routes once the history exceeds 300, matching the
     * Baritone history cap. Package-visible so the trim batch can be tested
     * without 300 real navigations.
     */
    static void trimPathHistory(Deque<NavPath> history) {
        while (history.size() > 300) {
            for (int i = 0; i < 50 && !history.isEmpty(); i++) {
                history.removeFirst();
            }
        }
    }

    /** Current path-history size; package-visible for tests/diagnostics. */
    int pathHistorySize() {
        synchronized (lock) {
            return pathHistory.size();
        }
    }

    /** Active PathExecutor guard, or null outside navigation; test seam. */
    NavPathGuard activeGuard() {
        synchronized (lock) {
            return guard;
        }
    }

    /** Client thread: capture the immutable snapshot and dispatch one A* run. */
    private void captureAndPlan(long planGeneration) {
        NavigationConfig activeConfig;
        String kind;
        NavPoint point;
        boolean exact;
        int distance;
        TreeTarget knownTreeTarget;
        synchronized (lock) {
            if (planGeneration != generation || !NavigationStatus.PLANNING.equals(state)) {
                return;
            }
            activeConfig = config;
            kind = goalKind;
            point = goalPoint;
            exact = exactFinalArrival;
            distance = maxDistance;
            // A tree replan reuses the target resolved for the first plan; only
            // the initial tree plan scans candidates. A point target is null
            // here (its status target is built from the requested cell later).
            knownTreeTarget = "tree".equals(kind) ? target : null;
        }
        NavSnapshot snapshot;
        try {
            snapshot = body.captureSnapshot(distance, true);
        } catch (ClientException exception) {
            finish(
                    planGeneration,
                    NavigationController.stateForReason(exception.code()),
                    exception.code());
            return;
        } catch (Throwable throwable) {
            finish(planGeneration, NavigationStatus.UNSUPPORTED_STATE, "snapshot_failed");
            return;
        }
        NavGoal requestedPointGoal;
        if ("point".equals(kind)) {
            try {
                requestedPointGoal = goalFor(point, exact);
            } catch (RuntimeException exception) {
                finish(planGeneration, NavigationStatus.TARGET_UNREACHABLE, "invalid_goal");
                return;
            }
        } else {
            requestedPointGoal = null;
        }
        NavSettings settings = activeConfig.toNavSettings();
        HomeGuard homeGuard = HomeGuard.from(
                snapshot,
                activeConfig.protectHome(),
                activeConfig.homeRadius(),
                allowHomeOverride);
        NavWorld world = ClientNavWorld.of(snapshot, settings, homeGuard);
        NavPlayerState startPlayer = snapshot.player();
        boolean allowSupportedStart = supportedStart(snapshot, world, startPlayer, settings);
        long planStartedAt = clock.getAsLong();
        FutureTask<Void> task = new FutureTask<>(
                () -> runPlan(
                        planGeneration,
                        snapshot,
                        world,
                        startPlayer,
                        kind,
                        requestedPointGoal,
                        knownTreeTarget,
                        distance,
                        settings,
                        allowSupportedStart,
                        planStartedAt),
                null);
        synchronized (lock) {
            if (planGeneration != generation || !NavigationStatus.PLANNING.equals(state)) {
                task.cancel(false);
                return;
            }
            planTask = task;
        }
        try {
            worker.execute(task);
        } catch (Throwable throwable) {
            finish(planGeneration, NavigationStatus.UNSUPPORTED_STATE, "planner_unavailable");
        }
    }

    /**
     * Worker thread: resolve a tree target when needed, then run one bounded
     * search; never touches the client world.
     *
     * <p>Tree resolution stays on the worker because it scans the captured
     * snapshot just like v1's planner does. A resolved target is carried to the
     * status/follower; a failure is carried as the existing
     * {@code landmark_not_found}/{@code no_path} vocabulary instead of falling
     * back to v1.
     */
    private void runPlan(
            long planGeneration,
            NavSnapshot snapshot,
            NavWorld world,
            NavPlayerState startPlayer,
            String kind,
            NavGoal pointGoal,
            TreeTarget knownTreeTarget,
            int maxDistance,
            NavSettings settings,
            boolean allowSupportedStart,
            long planStartedAt) {
        // A previous cancelled search may have left its interrupt flag on this
        // shared worker thread; a fresh bounded search must not inherit it.
        Thread.interrupted();
        TreeTarget resolvedTarget = knownTreeTarget;
        NavGoal goal = pointGoal;
        Failure failure = null;
        if ("tree".equals(kind)) {
            if (resolvedTarget == null) {
                try {
                    TreeGoalResolver.Resolution resolution =
                            TreeGoalResolver.resolve(snapshot, maxDistance, diagnostics);
                    if (resolution.found()) {
                        resolvedTarget = resolution.target();
                        goal = resolution.goal();
                    } else {
                        failure = new Failure(
                                NavigationStatus.LANDMARK_NOT_FOUND, resolution.error());
                    }
                } catch (RuntimeException exception) {
                    failure = new Failure(
                            NavigationStatus.TARGET_UNREACHABLE, "invalid_goal");
                }
            } else {
                try {
                    goal = TreeGoalResolver.goalFor(resolvedTarget);
                } catch (RuntimeException exception) {
                    failure = new Failure(
                            NavigationStatus.TARGET_UNREACHABLE, "invalid_goal");
                }
            }
        }
        NavResult result;
        if (failure != null) {
            result = NavResult.failure(NavStatus.NO_PATH, 0, 0L);
        } else {
            try {
                result = planner.plan(
                        world,
                        startPlayer.footX(),
                        startPlayer.footY(),
                        startPlayer.footZ(),
                        goal,
                        settings,
                        allowSupportedStart);
            } catch (Throwable throwable) {
                result = NavResult.failure(NavStatus.NO_PATH, 0, 0L);
            }
            if (result == null) {
                result = NavResult.failure(NavStatus.NO_PATH, 0, 0L);
            }
        }
        long elapsed = Math.max(0L, clock.getAsLong() - planStartedAt);
        synchronized (lock) {
            if (planGeneration == generation && NavigationStatus.PLANNING.equals(state)) {
                planResult = new PlanEnvelope(
                        planGeneration,
                        result,
                        elapsed,
                        startPlayer,
                        settings,
                        world,
                        resolvedTarget,
                        failure);
            }
        }
    }

    private void beginFollowingLocked(PlanEnvelope envelope, long now) {
        NavPath planned = envelope.result.path();
        if (planned.isEmpty()) {
            finishLocked(NavigationStatus.NO_PATH, "empty_path", now);
            return;
        }
        rememberPathLocked(path);
        path = planned;
        completeRoute = envelope.result.complete();
        if (envelope.resolvedTarget != null) {
            // Tree goal: keep the v1-compatible tree target in status and use
            // its stand for distance/replan bookkeeping.
            target = envelope.resolvedTarget;
            goalPoint = new NavPoint(
                    target.standX(), target.standY(), target.standZ());
        } else {
            target = TreeTarget.point(
                    goalPoint.x(),
                    goalPoint.y(),
                    goalPoint.z(),
                    pointDistance(envelope.player, goalPoint));
        }
        if (planned.size() <= 1) {
            lastDistance = distanceToTarget(envelope.player);
            if (completeRoute) {
                finishLocked(NavigationStatus.ARRIVED, null, now);
            } else {
                finishLocked(NavigationStatus.NO_PATH, "segment_only", now);
            }
            return;
        }
        NavSettings settings = envelope.settings;
        cancelBlockExecutorLocked();
        blockOp = null;
        blockExecutorFailureReason = null;
        NavWorldProvider liveProvider = null;
        if (planned.requiresExecutorRevalidation()) {
            NavBlockOps ops = blockOps == null ? UNAVAILABLE_BLOCK_OPS : blockOps;
            liveProvider = new LiveNavWorldProvider(
                    () -> {
                        int[] bounds = liveCaptureBounds();
                        return body.captureLiveSnapshot(
                                bounds[0], bounds[1], bounds[2],
                                bounds[3], bounds[4], bounds[5]);
                    },
                    settings,
                    config.protectHome(),
                    config.homeRadius(),
                    allowHomeOverride);
            blockExecutor = new NavBlockExecutor(
                    ops,
                    liveProvider,
                    settings,
                    BLOCK_OP_TIMEOUT_TICKS,
                    NavBlockExecutor.DEFAULT_MAX_REACH);
        } else {
            blockExecutor = null;
        }
        // Baritone PathExecutor guards are active for every v2 route. The
        // distance/timeout guards always run; world-backed cost verification
        // and the +/-10 toBreak/toPlace rescan are wired only for MINE/PLACE
        // routes, which already need a fresh live world per tick. Ordinary
        // routes have no cheap live block-state seam yet, so the guard does not
        // pretend the planning snapshot is a live view.
        guard = new NavPathGuard(planned, settings, liveProvider);
        follower = new NavPathFollower(
                planned, followerSettings(settings, planned), guard);
        pendingInput = NavInput.STOP;
        arrivalTicks = 0;
        planningReason = null;
        blockedReason = null;
        lastDistance = distanceToTarget(envelope.player);
        state = NavigationStatus.NAVIGATING;
        startedAtMillis = now;
        finishedAtMillis = 0L;
        updateStatusLocked(now, null);
        recordStateDiagnosticLocked("navigation_state", null);
    }

    private void finish(long finishGeneration, String newState, String error) {
        synchronized (lock) {
            if (finishGeneration != generation || !isActiveLocked()) {
                return;
            }
            finishLocked(newState, error, clock.getAsLong());
        }
        clearInputSoon();
    }

    private void finishLocked(String newState, String error, long now) {
        state = newState;
        planningReason = null;
        blockedReason = error;
        generation++;
        cancelPlanTaskLocked();
        cancelBlockExecutorLocked();
        blockExecutorFailureReason = null;
        pendingInput = NavInput.STOP;
        if (follower != null) {
            follower.cancel();
        }
        blockOp = null;
        finishedAtMillis = now;
        updateStatusLocked(now, error);
        recordStateDiagnosticLocked(
                NavigationStatus.STUCK.equals(newState) ? "navigation_stuck" : "navigation_state",
                error);
    }

    private void cancelBlockExecutorLocked() {
        NavBlockExecutor executor = blockExecutor;
        blockExecutor = null;
        if (executor == null) {
            return;
        }
        try {
            executor.cancel();
        } catch (RuntimeException ignored) {
            // Cancellation is best effort and must never affect navigation.
        }
    }

    /**
     * Maps an executor terminal reason onto the additive status token. The
     * executor already uses the documented tokens; unknown reasons keep their
     * own value instead of being hidden behind a generic replan code.
     */
    static String blockOperationCode(String reason) {
        String value = reason == null ? "" : reason;
        return switch (value) {
            case "" -> "block_op_failed";
            case NavBlockExecutor.REASON_BLOCK_OP_REJECTED -> "block_op_rejected";
            case NavBlockExecutor.REASON_BLOCK_OP_FAILED -> "block_op_failed";
            case NavBlockExecutor.REASON_BLOCK_OP_TIMEOUT -> "block_op_timeout";
            case NavBlockExecutor.REASON_REVALIDATE_FAILED -> "revalidate_failed";
            default -> value;
        };
    }

    /**
     * B4b: a failed/timed-out placement must keep its concrete acknowledgement
     * reason instead of collapsing into {@code block_op_failed}. Only the
     * explicit place ack tokens are promoted; every other adapter detail stays
     * behind the generic executor code so pre-B4b status values do not change.
     */
    static String blockOperationCode(String reason, String detail) {
        String generic = blockOperationCode(reason);
        if (detail != null && isPlaceAckCode(detail)
                && ("block_op_failed".equals(generic)
                        || "block_op_rejected".equals(generic)
                        || "block_op_timeout".equals(generic))) {
            return detail;
        }
        return generic;
    }

    /** True for the stable B4b placement acknowledgement reasons. */
    static boolean isPlaceAckCode(String reason) {
        return switch (reason == null ? "" : reason) {
            case "place_rolled_back",
                    "place_replaced",
                    "place_not_observed",
                    "place_timeout",
                    "place_support_lost",
                    "place_out_of_reach" -> true;
            default -> false;
        };
    }

    private void cancelPlanTaskLocked() {
        FutureTask<Void> task = planTask;
        planTask = null;
        if (task != null) {
            task.cancel(true);
        }
    }

    private void updateStatusLocked(long now, String error) {
        long elapsed = startedAtMillis == 0L ? 0L : Math.max(0L, now - startedAtMillis);
        if (finishedAtMillis > 0L) {
            elapsed = Math.max(0L, finishedAtMillis - startedAtMillis);
        }
        NavigationStatus.NavWaypoint waypoint = null;
        if (path != null
                && follower != null
                && !follower.arrived()
                && follower.nodeIndex() >= 0
                && follower.nodeIndex() < path.size()) {
            NavPathNode node = path.nodes().get(follower.nodeIndex());
            waypoint = new NavigationStatus.NavWaypoint(
                    follower.nodeIndex(), node.x(), node.y(), node.z());
        }
        status = new NavigationStatus(
                state,
                target,
                lastDistance,
                waypoint,
                elapsed,
                error,
                ENGINE,
                path == null ? 0 : path.size(),
                path == null ? 0.0 : path.totalCost(),
                replans,
                planMs,
                blockedReason,
                blockOp);
    }

    private boolean isActiveLocked() {
        return NavigationStatus.PLANNING.equals(state) || NavigationStatus.NAVIGATING.equals(state);
    }

    /** Client-thread tree target presence check; failures stay fail-closed. */
    private boolean targetPresent(TreeTarget treeTarget) {
        try {
            return body.targetPresent(treeTarget);
        } catch (Throwable throwable) {
            return false;
        }
    }

    private long planningTimeoutMs() {
        return Math.max(
                NavigationController.PLANNING_TIMEOUT_MS,
                config.planTimeoutMs() + PLANNING_MARGIN_MS);
    }

    private void clearInputSoon() {
        try {
            body.executeOnClientThread(body::clearInput);
        } catch (Throwable throwable) {
            body.clearInput();
        }
    }

    private double pointDistance(NavPlayerState player, NavPoint point) {
        double dx = point.x() + 0.5 - player.x();
        double dy = point.y() - player.y();
        double dz = point.z() + 0.5 - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private double distanceToTarget(NavPlayerState player) {
        return player.distanceTo(goalPoint.x(), goalPoint.y(), goalPoint.z());
    }

    private double distanceToTarget(NavPlayer player) {
        double dx = goalPoint.x() + 0.5 - player.x();
        double dy = goalPoint.y() - player.y();
        double dz = goalPoint.z() + 0.5 - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Goal mapping for a point request: exact points use the exact foot cell,
     * non-exact points accept any navigable cell within one block of it. Both
     * are followed with the dense route and the follower's 0.25 final tolerance.
     */
    static NavGoal goalFor(NavPoint point, boolean exact) {
        if (exact) {
            return new NavGoalBlock(point.x(), point.y(), point.z());
        }
        return new NavGoalNear(point.x(), point.y(), point.z(), 1);
    }

    /**
     * Decides whether the start-only supported-cell tolerance applies.
     *
     * <p>The raw client classification is required because the coarse core world
     * maps a partial block (slab/stairs/carpet/snow layer/waterlogged partial)
     * and an embedded full block to the same {@code SOLID}. Only a dry
     * {@code AIR}/{@code PASSABLE} foot cell (3x3 edge support) or a raw
     * {@code OBSTACLE}/{@code WATER_SOLID} foot cell may use the tolerance; a raw
     * {@code SOLID}, {@code LAVA}, {@code UNLOADED}, log or leaves foot never
     * does. Intermediate waypoints and goals are unaffected.
     */
    static boolean supportedStart(
            NavSnapshot snapshot, NavWorld world, NavPlayerState player, NavSettings settings) {
        int x = player.footX();
        int y = player.footY();
        int z = player.footZ();
        if (!player.onGround()) {
            return false;
        }
        if (NavStart.isNavigableCell(world, x, y, z, settings)) {
            return false;
        }
        if (!NavStart.isSupportedStartCell(world, x, y, z, settings)) {
            return false;
        }
        NavBlockKind raw = snapshot.world().kindAt(x, y, z);
        return raw == NavBlockKind.AIR
                || raw == NavBlockKind.PASSABLE
                || raw == NavBlockKind.OBSTACLE
                || raw == NavBlockKind.WATER_SOLID;
    }

    /**
     * Follower settings for one planned route. The jump budget is raised above
     * the default only when the route itself contains more jump edges, and is
     * hard-capped at {@link #MAX_JUMP_BUDGET}; a longer staircase therefore
     * reports {@code jump_budget} and uses the bounded replan path instead of
     * silently ignoring the follower safety cap.
     */
    static NavFollowerSettings followerSettings(NavSettings settings, NavPath path) {
        int pathJumps = countJumpEdges(path);
        int budget = Math.min(
                MAX_JUMP_BUDGET,
                Math.max(
                        NavFollowerSettings.DEFAULT_JUMP_BUDGET,
                        pathJumps + JUMP_BUDGET_MARGIN));
        return NavFollowerSettings.defaults()
                .withSprintEnabled(settings.allowSprint())
                .withJumpBudget(budget);
    }

    static int countJumpEdges(NavPath path) {
        if (path == null) {
            return 0;
        }
        int count = 0;
        for (NavPathNode node : path.nodes()) {
            NavMove move = node.move();
            if (move == NavMove.JUMP_UP
                    || move == NavMove.SWIM_UP
                    || move == NavMove.PARKOUR_1
                    || move == NavMove.PARKOUR_2) {
                count++;
            }
        }
        return count;
    }

    /**
     * Maps a terminal A* status to an existing top-level navigation state plus an
     * additive, documented error string. No new top-level state is introduced.
     */
    static Failure failureFor(NavStatus status) {
        return switch (status) {
            case NO_PATH -> new Failure(NavigationStatus.NO_PATH, "unreachable");
            case MAX_NODES -> new Failure(NavigationStatus.NO_PATH, "max_nodes_exceeded");
            case PATH_TOO_LONG -> new Failure(NavigationStatus.NO_PATH, "path_too_long");
            case TIMEOUT -> new Failure(NavigationStatus.TIMEOUT, "planning_timeout");
            case INVALID_START -> new Failure(NavigationStatus.NO_PATH, "invalid_start");
            case INVALID_GOAL -> new Failure(
                    NavigationStatus.TARGET_UNREACHABLE, "invalid_goal");
            case FOUND -> new Failure(NavigationStatus.NO_PATH, "empty_path");
            case SEGMENT -> new Failure(NavigationStatus.NO_PATH, "segment_only");
        };
    }

    static String terminalReplanState(String reason) {
        return NavPathFollower.REASON_OFF_PATH.equals(reason)
                ? NavigationStatus.OFF_PATH
                : NavigationStatus.STUCK;
    }

    static String terminalReplanError(String reason) {
        String value = reason == null ? "" : reason;
        if (isBlockOperationCode(value)) {
            return value;
        }
        return switch (value) {
            case NavPathFollower.REASON_OFF_PATH -> "waypoint_too_far";
            case NavPathFollower.REASON_JUMP_BUDGET -> "jump_budget_exhausted";
            case NavPathGuard.REASON_MOVEMENT_TIMEOUT -> "movement_timeout";
            case NavPathGuard.REASON_COST_INF -> "path_changed";
            case NavPathGuard.REASON_COST_INCREASE -> "cost_increase";
            case "segment_end" -> "segment_replan_exhausted";
            default -> "no_progress_after_replans";
        };
    }

    static String replanCode(String reason) {
        String value = reason == null ? "" : reason;
        if (isBlockOperationCode(value)) {
            return value;
        }
        return switch (value) {
            case NavPathFollower.REASON_OFF_PATH -> "off_path_replan";
            case NavPathFollower.REASON_JUMP_BUDGET -> "jump_budget_replan";
            case NavPathGuard.REASON_MOVEMENT_TIMEOUT -> "movement_timeout_replan";
            case NavPathGuard.REASON_COST_INF -> "path_changed_replan";
            case NavPathGuard.REASON_COST_INCREASE -> "cost_increase_replan";
            case "segment_end" -> "segment_end_replan";
            default -> "stuck_replan";
        };
    }

    /**
     * Stable tokens emitted by {@link NavBlockExecutor} (or its adapter) that
     * must survive as the additive {@code blocked_reason} rather than collapsing
     * into a generic follower replan code.
     */
    static boolean isBlockOperationCode(String reason) {
        return switch (reason == null ? "" : reason) {
            case "block_op_rejected",
                    "block_op_failed",
                    "block_op_timeout",
                    "revalidate_failed",
                    "target_changed",
                    "out_of_reach",
                    "anchor_invalid",
                    "adapter_exception",
                    "world_unavailable",
                    "unsupported_move",
                    "stale",
                    "cancelled",
                    "place_rolled_back",
                    "place_replaced",
                    "place_not_observed",
                    "place_timeout",
                    "place_support_lost",
                    "place_out_of_reach" -> true;
            default -> false;
        };
    }

    private void recordPlanningFailure(String failureState, String failureError) {
        try {
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("engine", ENGINE);
            details.addProperty("state", failureState);
            details.addProperty("error", failureError);
            diagnostics.record(correlationId, "navigation_plan_failed", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    private void recordReplanDiagnosticLocked(String reason) {
        try {
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("engine", ENGINE);
            details.addProperty("state", state);
            details.addProperty("reason", reason);
            details.addProperty("error", reason);
            details.addProperty("replans", replans);
            details.addProperty("max_replans", config.replanAttempts());
            details.addProperty("target_x", goalPoint.x());
            details.addProperty("target_y", goalPoint.y());
            details.addProperty("target_z", goalPoint.z());
            diagnostics.record(correlationId, "navigation_replan", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    private void recordStateDiagnosticLocked(String event, String error) {
        try {
            NavigationStatus current = status;
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("engine", ENGINE);
            details.addProperty("state", current == null ? state : current.state());
            details.addProperty("error", error);
            details.add(
                    "target",
                    current == null || current.target() == null
                            ? com.google.gson.JsonNull.INSTANCE
                            : current.target().toJson());
            details.add(
                    "waypoint",
                    current == null || current.waypoint() == null
                            ? com.google.gson.JsonNull.INSTANCE
                            : current.waypoint().toJson());
            details.addProperty("distance", current == null ? lastDistance : current.distance());
            details.addProperty("elapsed_ms", current == null ? 0L : current.elapsedMs());
            details.addProperty("path_nodes", path == null ? 0 : path.size());
            details.addProperty("path_cost", path == null ? 0.0 : path.totalCost());
            details.addProperty("replans", replans);
            details.addProperty("plan_ms", planMs);
            details.addProperty("blocked_reason", blockedReason);
            diagnostics.record(correlationId, event, details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    private record PlanEnvelope(
            long generation,
            NavResult result,
            long planMs,
            NavPlayerState player,
            NavSettings settings,
            NavWorld world,
            TreeTarget resolvedTarget,
            Failure failure) {}

    /** Existing top-level state plus additive error for a terminal A* status. */
    record Failure(String state, String error) {}
}
