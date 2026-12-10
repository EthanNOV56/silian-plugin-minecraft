package dev.silian.client;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

/**
 * Single-flight navigation state machine. Snapshots and Input writes happen on
 * the client thread; A* runs on the injected single worker. Every plan carries a
 * generation token so a result from a cancelled/old request is discarded.
 */
final class NavigationController implements AutoCloseable {
    static final long PLANNING_TIMEOUT_MS = 5_000L;
    static final long NAVIGATION_TIMEOUT_MS = 60_000L;
    static final int STUCK_TICKS = 40;
    /**
     * A stuck leg is re-planned from the player's current position (same target)
     * before it is reported. This is the local equivalent of the old L1 retry,
     * but bounded and without a new leg/target.
     */
    static final int MAX_STUCK_REPLANS = 2;
    /**
     * Off-path recovery is bounded separately from stuck recovery: first try a
     * nearby forward waypoint, then up to two bounded replans from the player's
     * current position, and only then report the terminal {@code off_path}.
     */
    static final int MAX_OFF_PATH_REPLANS = 2;
    /** Up to three forward nodes (excluding the current off-path node) are checked. */
    static final int OFF_PATH_LOOKAHEAD = 3;
    /** Do not bounce on the same waypoint more than twice. */
    static final int MAX_JUMPS_PER_WAYPOINT = 2;
    static final int MAX_DISTANCE = 24;
    static final int MIN_DISTANCE = 4;

    private final NavBody body;
    private final NavigationPlanner planner;
    private final Executor worker;
    private final LongSupplier clock;
    private final NavigationDiagnostics diagnostics;
    private final NavigationV2Engine v2;

    private final Object lock = new Object();
    private volatile NavigationStatus status = NavigationStatus.idle();
    /**
     * True after the most recent start selected v2. The terminal v2 status stays
     * visible until a later v1 start switches the reported engine back.
     */
    private volatile boolean v2Selected;
    private long generation;
    private String state = NavigationStatus.IDLE;
    private TreeTarget target;
    private List<NavPathNode> path;
    private int waypointIndex;
    private long startedAtMillis;
    private long finishedAtMillis;
    private double lastDistance;
    private double lastX;
    private double lastY;
    private double lastZ;
    private boolean hasPosition;
    private int stuckTicks;
    private int jumpCooldown;
    private int jumpsUsed;
    private int jumpsAtWaypoint;
    private final Set<NavPathNode> jumpBlockedNodes = new HashSet<>();
    private boolean exactFinalArrival;
    private int stuckReplans;
    private int offPathReplans;
    private int stepTooHighAtWaypoint = -1;
    /** Dedupe key for the "wait for ground" diagnostic (waypoint/action). */
    private String airborneWaitKey;
    private int maxDistance;
    private int targetCheckTicks;
    private volatile PlanEnvelope planResult;
    private String planningReason;
    private String correlationId;

    NavigationController(NavBody body, NavigationPlanner planner, Executor worker, LongSupplier clock) {
        this(body, planner, worker, clock, NavigationDiagnostics.NONE);
    }

    NavigationController(
            NavBody body,
            NavigationPlanner planner,
            Executor worker,
            LongSupplier clock,
            NavigationDiagnostics diagnostics) {
        this.body = body;
        this.planner = planner;
        this.worker = worker;
        this.clock = clock;
        this.diagnostics = diagnostics == null ? NavigationDiagnostics.NONE : diagnostics;
        this.v2 = new NavigationV2Engine(
                body, worker, clock, this.diagnostics, NavV2PathPlanner.aStar());
    }

    static NavigationController create(NavBody body) {
        return create(body, NavigationDiagnostics.NONE);
    }

    static NavigationController create(NavBody body, NavigationDiagnostics diagnostics) {
        return new NavigationController(
                body,
                new DefaultNavigationPlanner(diagnostics),
                Executors.newSingleThreadExecutor(runnable -> {
                    Thread thread = new Thread(runnable, "silian-nav-planner");
                    thread.setDaemon(true);
                    return thread;
                }),
                System::currentTimeMillis,
                diagnostics);
    }

    NavigationStatus status() {
        return v2Selected ? v2.status() : status;
    }

    /**
     * Installs the live block-operation adapter on the v2 engine. The client
     * wires it once after the gather/place bodies exist; tests inject fakes.
     */
    void setBlockOps(dev.silian.client.nav.NavBlockOps blockOps) {
        v2.setBlockOps(blockOps);
    }

    boolean isActive() {
        if (v2.isActive()) {
            return true;
        }
        synchronized (lock) {
            return isActiveLocked();
        }
    }

    /**
     * True when the request must run on the M2 engine. Default routing is v2:
     * the {@code safe} preset, a missing/invalid config (both resolve to
     * {@code safe}) and the {@code acceptance} preset all select it. v2 handles
     * both point and tree goals: tree keeps the existing v1 landmark parse
     * through {@link TreeGoalResolver} and runs the v2 A* to the resolved
     * stand, and the status reports the engine that actually ran. A v2 tree
     * failure is terminal in the existing fail-closed vocabulary; it never
     * silently switches to v1. Only a {@code null} config (legacy start
     * overload, which never calls this method) or an explicit
     * {@code engine=v1} custom config stays on the historical pipeline.
     */
    static boolean usesV2(String kind, NavigationConfig config) {
        if (config == null || !config.isV2()) {
            return false;
        }
        return "point".equals(kind) || "tree".equals(kind);
    }

    NavigationStatus start(String kind, int maxDistance, NavPoint point) throws ClientException {
        return startV1Selected(kind, maxDistance, point, false, null);
    }

    NavigationStatus start(
            String kind, int maxDistance, NavPoint point, String correlationId) throws ClientException {
        return startV1Selected(kind, maxDistance, point, false, correlationId);
    }

    /**
     * @param exactFinalArrival require the final point's vertical tolerance to be
     *     tight (pickup stands / climbing out of a one-block hole); ordinary
     *     tree/point navigation keeps the historical one-block tolerance.
     */
    NavigationStatus start(
            String kind, int maxDistance, NavPoint point, boolean exactFinalArrival)
            throws ClientException {
        return startV1Selected(kind, maxDistance, point, exactFinalArrival, null);
    }

    NavigationStatus start(
            String kind,
            int maxDistance,
            NavPoint point,
            boolean exactFinalArrival,
            String correlationId)
            throws ClientException {
        return startV1Selected(kind, maxDistance, point, exactFinalArrival, correlationId);
    }

    /**
     * M2b2 request entry point: selects v2 (the default) or the explicit v1
     * fallback from the freshly loaded {@code navigation.json}. Every legacy
     * overload keeps the v1 engine and the historical behaviour; gather/pickup
     * callers never pass a config.
     */
    NavigationStatus start(
            String kind,
            int maxDistance,
            NavPoint point,
            boolean exactFinalArrival,
            String correlationId,
            NavigationConfig config)
            throws ClientException {
        return start(
                kind,
                maxDistance,
                point,
                exactFinalArrival,
                correlationId,
                config,
                false);
    }

    /**
     * M4b2 request entry point with the explicit task-level home override.
     * Only the v2 engine consumes the flag ({@link HomeGuard}); the legacy v1
     * engine has no home policy and ignores it. The override bypasses only the
     * home-radius layer, never the unconditional critical-block layer.
     */
    NavigationStatus start(
            String kind,
            int maxDistance,
            NavPoint point,
            boolean exactFinalArrival,
            String correlationId,
            NavigationConfig config,
            boolean allowHomeOverride)
            throws ClientException {
        if (usesV2(kind, config)) {
            synchronized (lock) {
                if (isActiveLocked()) {
                    throw new ClientException(409, "navigation_busy", "A navigation is already active");
                }
            }
            // Select v2 before dispatch so a concurrent status read sees the new
            // engine, but roll back to the previously reported engine when the
            // start is rejected (water, invalid point/distance, ...); a failed
            // request must not surface a stale v2 terminal status.
            boolean previousSelection = v2Selected;
            v2Selected = true;
            try {
                return v2.start(
                        kind,
                        maxDistance,
                        point,
                        exactFinalArrival,
                        correlationId,
                        config,
                        allowHomeOverride);
            } catch (ClientException exception) {
                v2Selected = previousSelection;
                throw exception;
            } catch (RuntimeException exception) {
                v2Selected = previousSelection;
                throw exception;
            }
        }
        if (v2.isActive()) {
            throw new ClientException(409, "navigation_busy", "A navigation is already active");
        }
        v2Selected = false;
        return startV1(kind, maxDistance, point, exactFinalArrival, correlationId);
    }

    /**
     * Legacy v1 entry point: never consults navigation.json and never uses v2.
     * This is the only non-config route to v1; {@code /v1/navigate} always
     * passes a freshly loaded config and therefore defaults to v2.
     */
    private NavigationStatus startV1Selected(
            String kind,
            int maxDistance,
            NavPoint point,
            boolean exactFinalArrival,
            String correlationId)
            throws ClientException {
        if (v2.isActive()) {
            throw new ClientException(409, "navigation_busy", "A navigation is already active");
        }
        v2Selected = false;
        return startV1(kind, maxDistance, point, exactFinalArrival, correlationId);
    }

    private NavigationStatus startV1(
            String kind,
            int maxDistance,
            NavPoint point,
            boolean exactFinalArrival,
            String correlationId)
            throws ClientException {
        validateStart(kind, maxDistance, point);
        String reason = body.cancellationReason();
        if (reason != null) {
            throw cancellationException(reason);
        }
        long startGeneration;
        synchronized (lock) {
            if (isActiveLocked()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            startGeneration = ++generation;
            this.correlationId = correlationId;
            state = NavigationStatus.PLANNING;
            target = null;
            path = null;
            waypointIndex = 0;
            startedAtMillis = clock.getAsLong();
            finishedAtMillis = 0L;
            lastDistance = 0.0;
            hasPosition = false;
            stuckTicks = 0;
            jumpCooldown = 0;
            jumpsUsed = 0;
            jumpsAtWaypoint = 0;
            jumpBlockedNodes.clear();
            this.exactFinalArrival = exactFinalArrival && "point".equals(kind);
            this.stuckReplans = 0;
            this.offPathReplans = 0;
            this.stepTooHighAtWaypoint = -1;
            this.airborneWaitKey = null;
            this.maxDistance = maxDistance;
            targetCheckTicks = 0;
            planResult = null;
            planningReason = null;
            status = new NavigationStatus(
                    NavigationStatus.PLANNING, null, 0.0, null, 0L, null,
                    NavigationStatus.ENGINE_V1, 0, 0.0, 0, 0L, null);
        }
        try {
            body.executeOnClientThread(() -> captureAndPlan(startGeneration, kind, maxDistance, point));
        } catch (Throwable throwable) {
            finish(startGeneration, NavigationStatus.UNSUPPORTED_STATE, "navigation_unavailable");
            throw new ClientException(503, "navigation_unavailable", "The client could not start navigation");
        }
        return status;
    }

    /** Called from MovementInputUpdateEvent on the client thread while navigating. */
    void onMovementInput() {
        if (v2.isActive()) {
            v2.onMovementInput();
            return;
        }
        long now = clock.getAsLong();
        boolean clear = false;
        synchronized (lock) {
            if (!NavigationStatus.NAVIGATING.equals(state)) {
                return;
            }
            String reason = body.cancellationReason();
            if (reason != null) {
                finishLocked(stateForReason(reason), reason, now);
                clear = true;
            } else {
                NavPlayerState player;
                try {
                    player = body.playerState();
                } catch (ClientException exception) {
                    finishLocked(NavigationStatus.DISCONNECTED, exception.code(), now);
                    clear = true;
                    player = null;
                }
                if (player != null) {
                    if (NavigationMovement.nearTreeTarget(player, target)) {
                        finishLocked(NavigationStatus.ARRIVED, null, now);
                        clear = true;
                    } else if (path == null || waypointIndex >= path.size()) {
                        finishLocked(NavigationStatus.ARRIVED, null, now);
                        clear = true;
                    } else {
                        NavPathNode node = path.get(waypointIndex);
                        NavPathNode previous =
                                waypointIndex > 0 ? path.get(waypointIndex - 1) : null;
                        boolean finalNode = waypointIndex == path.size() - 1;
                        while (NavigationMovement.atWaypoint(
                                player, node, previous, finalNode, exactFinalArrival)) {
                            if (finalNode) {
                                finishLocked(NavigationStatus.ARRIVED, null, now);
                                clear = true;
                                break;
                            }
                            previous = node;
                            waypointIndex++;
                            node = path.get(waypointIndex);
                            finalNode = waypointIndex == path.size() - 1;
                            hasPosition = false;
                            stuckTicks = 0;
                            jumpsAtWaypoint = 0;
                            stepTooHighAtWaypoint = -1;
                        }
                        if (!clear) {
                            if (NavigationMovement.offPath(player, previous, node)) {
                                if (!player.onGround()) {
                                    // Never dispatch a planner in the air: the
                                    // v1 A* start gate reports
                                    // unsupported_state/start_not_standable and
                                    // two such attempts used to burn the whole
                                    // off-path budget inside 100 ms.
                                    recordAirborneWaitDiagnosticLocked(
                                            player, node, "off_path");
                                } else {
                                    int recovered = recoverWaypointLocked(player);
                                    if (recovered >= 0) {
                                        int previousIndex = waypointIndex;
                                        waypointIndex = recovered;
                                        node = path.get(waypointIndex);
                                        previous = waypointIndex > 0
                                                ? path.get(waypointIndex - 1)
                                                : null;
                                        finalNode = waypointIndex == path.size() - 1;
                                        hasPosition = false;
                                        stuckTicks = 0;
                                        jumpsAtWaypoint = 0;
                                        stepTooHighAtWaypoint = -1;
                                        recordOffPathDiagnosticLocked(
                                                player, node, "recovered", previousIndex);
                                    } else {
                                        boolean canReplan =
                                                offPathReplans < MAX_OFF_PATH_REPLANS;
                                        recordOffPathDiagnosticLocked(
                                                player,
                                                node,
                                                canReplan ? "replan" : "exhausted",
                                                waypointIndex);
                                        if (canReplan && beginOffPathReplanLocked(player, now)) {
                                            clear = true;
                                        } else {
                                            finishLocked(
                                                    NavigationStatus.OFF_PATH,
                                                    "waypoint_too_far",
                                                    now);
                                            clear = true;
                                        }
                                    }
                                }
                            }
                            if (!clear) {
                                if (NavigationMovement.stepTooHigh(player, node)) {
                                    recordStepTooHighDiagnosticLocked(player, node);
                                }
                                String jumpReason = jumpReason(player, node);
                                boolean jumping = jumpReason != null;
                                if (jumping) {
                                    jumpsUsed++;
                                    jumpsAtWaypoint++;
                                    if (jumpsAtWaypoint >= MAX_JUMPS_PER_WAYPOINT) {
                                        jumpBlockedNodes.add(node);
                                    }
                                    jumpCooldown = 10;
                                    recordJumpDiagnosticLocked(player, node, jumpReason);
                                } else if (jumpCooldown > 0) {
                                    jumpCooldown--;
                                }
                                double dx = node.x() + 0.5 - player.x();
                                double dz = node.z() + 0.5 - player.z();
                                NavigationMovement.NavProjection projection =
                                        NavigationMovement.project(dx, dz, player.yaw());
                                try {
                                    body.applyInput(projection.forward(), projection.left(), jumping);
                                } catch (Throwable throwable) {
                                    finishLocked(NavigationStatus.UNSUPPORTED_STATE, "input_failed", now);
                                    clear = true;
                                }
                                if (!clear) {
                                    lastDistance = player.distanceTo(
                                            target.standX(), target.standY(), target.standZ());
                                    updateStatusLocked(now, null);
                                }
                            }
                        }
                    }
                }
            }
        }
        if (clear) {
            clearInputSoon();
        }
    }

    /** ClientTickEvent.Post. Never scans blocks or recomputes A*. */
    void onClientTick() {
        if (v2.isActive()) {
            v2.onClientTick();
            return;
        }
        long now = clock.getAsLong();
        boolean clear = false;
        synchronized (lock) {
            if (!isActiveLocked()) {
                return;
            }
            String reason = body.cancellationReason();
            if (reason != null) {
                finishLocked(stateForReason(reason), reason, now);
                clear = true;
            } else if (NavigationStatus.PLANNING.equals(state)) {
                if (now - startedAtMillis > PLANNING_TIMEOUT_MS) {
                    finishLocked(NavigationStatus.TIMEOUT, "planning_timeout", now);
                    clear = true;
                } else {
                    PlanEnvelope envelope = planResult;
                    if (envelope != null && envelope.generation == generation) {
                        planResult = null;
                        if (!envelope.result.success()) {
                            String failureState = envelope.result.state() == null
                                    ? NavigationStatus.NO_PATH
                                    : envelope.result.state();
                            String failureError = envelope.result.error() == null
                                    ? "planning_failed"
                                    : envelope.result.error();
                            logPlanningFailure(failureState, failureError);
                            finishLocked(failureState, failureError, now);
                            clear = true;
                        } else {
                            target = envelope.result.target();
                            path = envelope.result.path();
                            lastDistance = target.distance();
                            if (path == null || path.isEmpty()) {
                                finishLocked(NavigationStatus.NO_PATH, "empty_path", now);
                                clear = true;
                            } else if (path.size() <= 1) {
                                finishLocked(NavigationStatus.ARRIVED, null, now);
                                clear = true;
                            } else {
                                state = NavigationStatus.NAVIGATING;
                                waypointIndex = 1;
                                startedAtMillis = now;
                                finishedAtMillis = 0L;
                                hasPosition = false;
                                stuckTicks = 0;
                                jumpCooldown = 0;
                                jumpsUsed = 0;
                                targetCheckTicks = 0;
                                stepTooHighAtWaypoint = -1;
                                planningReason = null;
                                updateStatusLocked(now, null);
                                recordStateDiagnosticLocked("navigation_state", null);
                            }
                        }
                    } else {
                        updateStatusLocked(now, planningReason);
                    }
                }
            } else if (NavigationStatus.NAVIGATING.equals(state)) {
                if (now - startedAtMillis > NAVIGATION_TIMEOUT_MS) {
                    finishLocked(NavigationStatus.TIMEOUT, "navigation_timeout", now);
                    clear = true;
                } else if (++targetCheckTicks % 10 == 0 && !targetPresent(target)) {
                    finishLocked(NavigationStatus.TARGET_LOST, "target_block_missing", now);
                    clear = true;
                } else {
                    NavPlayerState player;
                    try {
                        player = body.playerState();
                    } catch (ClientException exception) {
                        finishLocked(NavigationStatus.DISCONNECTED, exception.code(), now);
                        clear = true;
                        player = null;
                    }
                    if (player != null) {
                        if (NavigationMovement.nearTreeTarget(player, target)) {
                            finishLocked(NavigationStatus.ARRIVED, null, now);
                            clear = true;
                        } else if (path == null || waypointIndex >= path.size()) {
                            finishLocked(NavigationStatus.ARRIVED, null, now);
                            clear = true;
                        } else {
                            NavPathNode node = path.get(waypointIndex);
                            NavPathNode previous =
                                    waypointIndex > 0 ? path.get(waypointIndex - 1) : null;
                            boolean finalNode = waypointIndex == path.size() - 1;
                            if (NavigationMovement.atWaypoint(
                                    player, node, previous, finalNode, exactFinalArrival)) {
                                if (finalNode) {
                                    finishLocked(NavigationStatus.ARRIVED, null, now);
                                    clear = true;
                                }
                            }
                            if (!clear) {
                                if (hasPosition) {
                                    double moved = Math.pow(player.x() - lastX, 2.0)
                                            + Math.pow(player.y() - lastY, 2.0)
                                            + Math.pow(player.z() - lastZ, 2.0);
                                    if (moved < 1.0e-4) {
                                        stuckTicks++;
                                    } else {
                                        stuckTicks = 0;
                                    }
                                }
                                lastX = player.x();
                                lastY = player.y();
                                lastZ = player.z();
                                hasPosition = true;
                                if (stuckTicks >= STUCK_TICKS) {
                                    boolean tooHigh =
                                            NavigationMovement.stepTooHigh(player, node);
                                    if (!player.onGround()) {
                                        // Airborne is not a terminal navigation
                                        // state: wait for the landing, then
                                        // re-evaluate the step or replan. This
                                        // avoids both the old immediate
                                        // step_too_high terminal and planner
                                        // attempts that fail start_not_standable.
                                        recordAirborneWaitDiagnosticLocked(
                                                player, node, "stuck");
                                    } else {
                                        if (tooHigh) {
                                            recordStepTooHighDiagnosticLocked(player, node);
                                        }
                                        if (beginStuckReplanLocked(player, now)) {
                                            clear = true;
                                        } else {
                                            String stuckError = tooHigh
                                                    ? "step_too_high"
                                                    : jumpBudgetExhausted(node)
                                                            ? "jump_budget_exhausted"
                                                            : "no_progress_after_replans";
                                            finishLocked(
                                                    NavigationStatus.STUCK, stuckError, now);
                                            clear = true;
                                        }
                                    }
                                }
                            }
                            if (!clear) {
                                lastDistance = player.distanceTo(
                                        target.standX(), target.standY(), target.standZ());
                                lookAtCurrentWaypoint();
                                updateStatusLocked(now, null);
                            }
                        }
                    }
                }
            }
        }
        if (clear) {
            clearInputSoon();
        }
    }

    void stop() {
        v2.stop();
        boolean clear = false;
        synchronized (lock) {
            if (isActiveLocked()) {
                finishLocked(NavigationStatus.CANCELLED, "stop_requested", clock.getAsLong());
                clear = true;
            }
        }
        if (clear) {
            clearInputSoon();
        }
    }

    void disconnect() {
        v2.disconnect();
        boolean clear = false;
        synchronized (lock) {
            if (isActiveLocked()) {
                finishLocked(NavigationStatus.DISCONNECTED, "connection_lost", clock.getAsLong());
                clear = true;
            }
        }
        if (clear) {
            clearInputSoon();
        }
    }

    @Override
    public void close() {
        stop();
        if (worker instanceof ExecutorService executorService) {
            executorService.shutdownNow();
        }
    }

    private void captureAndPlan(long planGeneration, String kind, int maxDistance, NavPoint point) {
        synchronized (lock) {
            if (planGeneration != generation || !NavigationStatus.PLANNING.equals(state)) {
                return;
            }
        }
        NavSnapshot snapshot;
        try {
            snapshot = body.captureSnapshot(maxDistance);
        } catch (ClientException exception) {
            finish(planGeneration, stateForReason(exception.code()), exception.code());
            return;
        } catch (Throwable throwable) {
            finish(planGeneration, NavigationStatus.UNSUPPORTED_STATE, "snapshot_failed");
            return;
        }
        try {
            worker.execute(() -> {
                NavigationPlanner.PlanResult result;
                try {
                    result = planner.plan(snapshot, kind, maxDistance, point);
                } catch (Throwable throwable) {
                    result = NavigationPlanner.PlanResult.failure(NavigationStatus.NO_PATH, "planner_failed");
                }
                if (result == null) {
                    result = NavigationPlanner.PlanResult.failure(NavigationStatus.NO_PATH, "planner_failed");
                }
                synchronized (lock) {
                    if (planGeneration == generation && NavigationStatus.PLANNING.equals(state)) {
                        planResult = new PlanEnvelope(planGeneration, result);
                    }
                }
            });
        } catch (Throwable throwable) {
            finish(planGeneration, NavigationStatus.UNSUPPORTED_STATE, "planner_unavailable");
        }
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
        generation++;
        finishedAtMillis = now;
        updateStatusLocked(now, error);
        recordStateDiagnosticLocked(
                NavigationStatus.STUCK.equals(newState) ? "navigation_stuck" : "navigation_state", error);
    }

    private void updateStatusLocked(long now, String error) {
        long elapsed = startedAtMillis == 0L ? 0L : Math.max(0L, now - startedAtMillis);
        if (finishedAtMillis > 0L) {
            elapsed = Math.max(0L, finishedAtMillis - startedAtMillis);
        }
        NavigationStatus.NavWaypoint waypoint = null;
        if (path != null && waypointIndex >= 0 && waypointIndex < path.size()) {
            NavPathNode node = path.get(waypointIndex);
            waypoint = new NavigationStatus.NavWaypoint(waypointIndex, node.x(), node.y(), node.z());
        }
        // v1 keeps the M2b2 telemetry fields at their documented defaults. The
        // JSON keys are still emitted, so L1 can read them unconditionally.
        status = new NavigationStatus(
                state,
                target,
                lastDistance,
                waypoint,
                elapsed,
                error,
                NavigationStatus.ENGINE_V1,
                0,
                0.0,
                0,
                0L,
                null);
    }

    private boolean isActiveLocked() {
        return NavigationStatus.PLANNING.equals(state) || NavigationStatus.NAVIGATING.equals(state);
    }

    /**
     * Presentation only: turn toward the current path waypoint while navigating.
     * Called after this tick's movement so the next input projection is computed
     * from the rotated yaw; a failed turn must never fail navigation.
     */
    private void lookAtCurrentWaypoint() {
        if (path == null || waypointIndex < 0 || waypointIndex >= path.size()) {
            return;
        }
        NavPathNode node = path.get(waypointIndex);
        try {
            body.lookToward(
                    node.x() + 0.5,
                    node.y() + NavigationMovement.WAYPOINT_LOOK_HEIGHT,
                    node.z() + 0.5);
        } catch (Throwable ignored) {
            // Cosmetic only.
        }
    }

    private void clearInputSoon() {
        try {
            body.executeOnClientThread(body::clearInput);
        } catch (Throwable throwable) {
            body.clearInput();
        }
    }

    private String jumpReason(NavPlayerState player, NavPathNode node) {
        if (jumpBlockedNodes.contains(node)
                || jumpsAtWaypoint >= MAX_JUMPS_PER_WAYPOINT) {
            return null;
        }
        if (NavigationMovement.shouldJump(
                player, node, player.onGround(), jumpCooldown, jumpsUsed)) {
            return "step_up";
        }
        if (NavigationMovement.shouldGapJump(
                player, node, player.onGround(), jumpCooldown, jumpsUsed)) {
            return "gap";
        }
        if (NavigationMovement.shouldAssistJump(
                player,
                node,
                player.onGround(),
                jumpCooldown,
                jumpsUsed,
                horizontalCollision())) {
            return "collision";
        }
        return null;
    }

    private boolean horizontalCollision() {
        try {
            return body.horizontalCollision();
        } catch (Throwable throwable) {
            return false;
        }
    }

    /**
     * Nearest waypoint among up to {@link #OFF_PATH_LOOKAHEAD} forward nodes
     * whose horizontal distance is
     * within the unchanged {@code OFF_PATH_DISTANCE}. Returns -1 when none is
     * close enough. Recovery keeps the same path/target.
     */
    private int recoverWaypointLocked(NavPlayerState player) {
        if (path == null || path.isEmpty() || waypointIndex >= path.size()) {
            return -1;
        }
        int last = Math.min(path.size() - 1, waypointIndex + OFF_PATH_LOOKAHEAD);
        int best = -1;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int index = waypointIndex + 1; index <= last; index++) {
            double distance = NavigationMovement.horizontalDistance(player, path.get(index));
            if (distance <= NavigationMovement.OFF_PATH_DISTANCE && distance < bestDistance) {
                best = index;
                bestDistance = distance;
            }
        }
        return best;
    }

    /**
     * Re-plan the same target as a point from the current player position. The
     * controller is already inside the tick/lock; planning is dispatched to the
     * client thread exactly like a fresh navigation. The status stays
     * non-terminal ({@code planning}) and carries an additive replan reason
     * until the planner result arrives. Returns false when the budget is
     * exhausted.
     */
    private boolean beginReplanLocked(
            NavPlayerState player, long now, String replanReason) {
        if (target == null || player == null || !player.onGround()) {
            // A v1 A* start requires onGround; dispatching here would return
            // unsupported_state/start_not_standable. Wait for the landing.
            return false;
        }
        NavPoint point = new NavPoint(
                target.standX(), target.standY(), target.standZ());
        long planGeneration = ++generation;
        state = NavigationStatus.PLANNING;
        path = null;
        waypointIndex = 0;
        startedAtMillis = now;
        finishedAtMillis = 0L;
        lastDistance = 0.0;
        hasPosition = false;
        stuckTicks = 0;
        jumpCooldown = 0;
        jumpsUsed = 0;
        jumpsAtWaypoint = 0;
        targetCheckTicks = 0;
        stepTooHighAtWaypoint = -1;
        airborneWaitKey = null;
        planResult = null;
        planningReason = replanReason;
        // The status remains planning (never a terminal state while a replan is
        // in flight); error is the stable L1-readable replan reason.
        updateStatusLocked(now, replanReason);
        recordReplanDiagnosticLocked(replanReason, point);
        try {
            body.executeOnClientThread(() -> captureAndPlan(
                    planGeneration, "point", maxDistance, point));
        } catch (Throwable throwable) {
            finishLocked(NavigationStatus.UNSUPPORTED_STATE, "replan_failed", now);
        }
        return true;
    }

    private boolean beginStuckReplanLocked(NavPlayerState player, long now) {
        if (target == null || stuckReplans >= MAX_STUCK_REPLANS) {
            return false;
        }
        stuckReplans++;
        return beginReplanLocked(player, now, "stuck_replan");
    }

    private boolean beginOffPathReplanLocked(NavPlayerState player, long now) {
        if (target == null || offPathReplans >= MAX_OFF_PATH_REPLANS) {
            return false;
        }
        offPathReplans++;
        return beginReplanLocked(player, now, "off_path_replan");
    }

    /** Diagnostics for a bounded off-path recovery/replan decision. */
    private void recordOffPathDiagnosticLocked(
            NavPlayerState player, NavPathNode node, String action, int previousIndex) {
        try {
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("state", state);
            details.addProperty("action", action);
            details.addProperty("player_x", player.x());
            details.addProperty("player_y", player.y());
            details.addProperty("player_z", player.z());
            details.addProperty("waypoint_index", waypointIndex);
            details.addProperty("previous_waypoint_index", previousIndex);
            details.addProperty("path_index", waypointIndex);
            details.addProperty("path_nodes", path == null ? 0 : path.size());
            details.addProperty(
                    "distance", NavigationMovement.horizontalDistance(player, node));
            details.addProperty("off_path_replans", offPathReplans);
            details.addProperty("max_off_path_replans", MAX_OFF_PATH_REPLANS);
            diagnostics.record(correlationId, "navigation_off_path", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    /**
     * Emit the two-block-ledge diagnostic once per waypoint. The terminal
     * {@code step_too_high} error is surfaced by the stuck branch through
     * {@link NavigationStatus#error}. The rise is only sampled while the feet
     * are supported, so an airborne 105.797 sample can never be reported as a
     * 1.203 ledge.
     */
    private void recordStepTooHighDiagnosticLocked(NavPlayerState player, NavPathNode node) {
        if (stepTooHighAtWaypoint == waypointIndex) {
            return;
        }
        stepTooHighAtWaypoint = waypointIndex;
        try {
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("state", state);
            details.addProperty("error", "step_too_high");
            details.addProperty("player_x", player.x());
            details.addProperty("player_y", player.y());
            details.addProperty("player_z", player.z());
            details.addProperty("waypoint_index", waypointIndex);
            details.addProperty("path_index", waypointIndex);
            details.addProperty("path_nodes", path == null ? 0 : path.size());
            details.addProperty(
                    "distance", NavigationMovement.horizontalDistance(player, node));
            details.addProperty("rise", node.y() - player.y());
            details.addProperty("max_step_up", NavigationMovement.MAX_STEP_UP);
            diagnostics.record(correlationId, "navigation_step_too_high", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    /**
     * Record (once per waypoint/action) that navigation is waiting for ground
     * instead of replanning. v1 A* only starts from onGround; dispatching in
     * the air produced {@code navigation_plan_failed unsupported_state} and
     * could drain both off-path attempts within 100 ms.
     */
    private void recordAirborneWaitDiagnosticLocked(
            NavPlayerState player, NavPathNode node, String action) {
        String key = waypointIndex + ":" + action;
        if (key.equals(airborneWaitKey)) {
            return;
        }
        airborneWaitKey = key;
        try {
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("state", state);
            details.addProperty("action", action);
            details.addProperty("player_x", player.x());
            details.addProperty("player_y", player.y());
            details.addProperty("player_z", player.z());
            details.addProperty("on_ground", player.onGround());
            details.addProperty("in_water", player.inWater());
            details.addProperty("on_climbable", player.onClimbable());
            details.addProperty("stuck_ticks", stuckTicks);
            details.addProperty("waypoint_index", waypointIndex);
            details.addProperty("path_index", waypointIndex);
            details.addProperty("path_nodes", path == null ? 0 : path.size());
            details.addProperty("waypoint_y", node.y());
            details.addProperty(
                    "distance", NavigationMovement.horizontalDistance(player, node));
            diagnostics.record(correlationId, "navigation_airborne_wait", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    private void recordReplanDiagnosticLocked(String reason, NavPoint point) {
        try {
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("state", state);
            details.addProperty("reason", reason);
            details.addProperty("error", reason);
            details.addProperty("waypoint_index", waypointIndex);
            details.addProperty("path_index", waypointIndex);
            details.addProperty("stuck_replans", stuckReplans);
            details.addProperty("off_path_replans", offPathReplans);
            details.addProperty("target_x", point.x());
            details.addProperty("target_y", point.y());
            details.addProperty("target_z", point.z());
            if (hasPosition) {
                details.addProperty("player_x", lastX);
                details.addProperty("player_y", lastY);
                details.addProperty("player_z", lastZ);
            } else {
                details.add("player_x", com.google.gson.JsonNull.INSTANCE);
                details.add("player_y", com.google.gson.JsonNull.INSTANCE);
                details.add("player_z", com.google.gson.JsonNull.INSTANCE);
            }
            diagnostics.record(correlationId, "navigation_replan", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    private boolean jumpBudgetExhausted(NavPathNode node) {
        return jumpsUsed >= NavigationMovement.MAX_JUMPS
                && (node.jump() || path != null && path.stream().anyMatch(NavPathNode::jump));
    }

    private void recordJumpDiagnosticLocked(
            NavPlayerState player, NavPathNode node, String reason) {
        try {
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("waypoint_index", waypointIndex);
            details.addProperty(
                    "same_level",
                    Math.abs(player.y() - node.y())
                            <= NavigationMovement.SAME_LEVEL_JUMP_TOLERANCE);
            details.addProperty(
                    "distance",
                    NavigationMovement.horizontalDistance(player, node));
            details.addProperty("reason", reason);
            details.addProperty("jumps_used", jumpsUsed);
            diagnostics.record(correlationId, "navigation_jump", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    private int pathJumps() {
        if (path == null) {
            return 0;
        }
        int count = 0;
        for (NavPathNode node : path) {
            if (node.jump()) {
                count++;
            }
        }
        return count;
    }

    private void logPlanningFailure(String failureState, String failureError) {
        try {
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
            details.addProperty("state", failureState);
            details.addProperty("error", failureError);
            diagnostics.record(correlationId, "navigation_plan_failed", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    /**
     * Local-only state diagnostic for stuck/failed/finished navigation. Emits
     * bounded scalar/coordinate data only (no snapshot dump, chat or secrets).
     */
    private void recordStateDiagnosticLocked(String event, String error) {
        try {
            NavigationStatus current = status;
            com.google.gson.JsonObject details = new com.google.gson.JsonObject();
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
            details.addProperty("stuck_ticks", stuckTicks);
            details.addProperty("path_nodes", path == null ? 0 : path.size());
            details.addProperty("waypoint_index", waypointIndex);
            details.addProperty("path_index", waypointIndex);
            details.addProperty("jumps_attempted", jumpsUsed);
            details.addProperty("path_jumps", pathJumps());
            details.addProperty("exact_arrival", exactFinalArrival);
            details.addProperty("stuck_replans", stuckReplans);
            details.addProperty("off_path_replans", offPathReplans);
            if (hasPosition) {
                details.addProperty("player_x", lastX);
                details.addProperty("player_y", lastY);
                details.addProperty("player_z", lastZ);
                if (path != null && waypointIndex >= 0 && waypointIndex < path.size()) {
                    NavPathNode currentWaypoint = path.get(waypointIndex);
                    details.addProperty(
                            "waypoint_distance",
                            Math.hypot(
                                    currentWaypoint.x() + 0.5 - lastX,
                                    currentWaypoint.z() + 0.5 - lastZ));
                }
            } else {
                details.add("player_x", com.google.gson.JsonNull.INSTANCE);
                details.add("player_y", com.google.gson.JsonNull.INSTANCE);
                details.add("player_z", com.google.gson.JsonNull.INSTANCE);
            }
            diagnostics.record(correlationId, event, details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    private boolean targetPresent(TreeTarget target) {
        try {
            return body.targetPresent(target);
        } catch (Throwable throwable) {
            return false;
        }
    }

    static String stateForReason(String reason) {
        if (reason == null) {
            return NavigationStatus.CANCELLED;
        }
        return switch (reason) {
            case "disconnected", "player_not_ready" -> NavigationStatus.DISCONNECTED;
            case "water", "lava" -> NavigationStatus.DANGEROUS_TERRAIN;
            case "auto_jump_enabled", "vehicle", "flying", "dead", "spectator" ->
                NavigationStatus.UNSUPPORTED_STATE;
            case "screen_open", "paused", "owner_input" -> NavigationStatus.CANCELLED;
            default -> NavigationStatus.CANCELLED;
        };
    }

    static ClientException cancellationException(String reason) {
        String code = switch (reason) {
            case "disconnected", "player_not_ready" -> "player_not_ready";
            case "water", "lava" -> "dangerous_terrain";
            case "auto_jump_enabled", "vehicle", "flying", "dead", "spectator" ->
                "unsupported_state";
            case "screen_open" -> "screen_open";
            case "owner_input", "paused" -> "unsupported_state";
            default -> "unsupported_state";
        };
        return new ClientException(409, code, "Navigation cannot start: " + reason);
    }

    static void validateStart(String kind, int maxDistance, NavPoint point) throws ClientException {
        if (!"tree".equals(kind) && !"point".equals(kind)) {
            throw new ClientException(400, "invalid_navigation_kind", "kind must be tree or point");
        }
        if (maxDistance < MIN_DISTANCE || maxDistance > MAX_DISTANCE) {
            throw new ClientException(400, "invalid_max_distance", "max_distance must be between 4 and 24");
        }
        if ("point".equals(kind) && point == null) {
            throw new ClientException(400, "invalid_point", "point navigation requires x, y and z");
        }
    }

    private record PlanEnvelope(long generation, NavigationPlanner.PlanResult result) {}
}
