package dev.silian.client;

import dev.silian.client.nav.CombatNavMode;
import dev.silian.client.nav.CombatNavPlanner;
import dev.silian.client.nav.CombatNavSettings;
import dev.silian.client.nav.CombatNavTarget;
import dev.silian.client.nav.CombatNavThreat;
import dev.silian.client.nav.NavPath;
import dev.silian.client.nav.NavPathNode;
import dev.silian.client.nav.NavWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.function.LongSupplier;

/**
 * M3b asynchronous facade over the synchronous {@link CombatNavPlanner}.
 *
 * <p>{@link dev.silian.client.nav.CombatNavigator} calls its planner on the
 * client thread. Combat must not run A* there, so this class accepts the call,
 * captures a fresh bounded world snapshot through {@link WorldCapture} (still on
 * the client thread, only when a route is actually requested), answers
 * {@code null} immediately (the navigator then falls back to local movement for
 * the tick), and runs the delegate on a dedicated single worker. A bounded
 * result is handed back on a later client tick. The worker never reads the live
 * world.
 *
 * <p>The {@code world} argument supplied by {@code CombatNavigator} is only a
 * non-null placeholder: the navigator passes it through unchanged, and this
 * facade ignores it in favour of the freshly captured snapshot. This keeps the
 * expensive block scan on the exact client tick that needs a plan instead of
 * scanning every combat tick.
 *
 * <p>Staleness and cancellation:
 *
 * <ul>
 *   <li>every submit gets a generation; a result whose generation no longer
 *       matches is discarded even if the worker was already running when it was
 *       cancelled;</li>
 *   <li>a {@link FutureTask} is cancelled (thread interrupt) on
 *       {@link #cancel()} and when a different start/mode/target beyond the M3a
 *       move threshold supersedes an in-flight request, so A* wakes at its next
 *       64-expansion check; a scan-sized target drift keeps the request alive
 *       instead of cancelling and re-capturing the world every two ticks;</li>
 *   <li>a cached successful route is consumed exactly once; a route planned for
 *       another mode or a target beyond the threshold is dropped, while one
 *       whose start moved within {@link #MAX_START_DRIFT} cells is trimmed to
 *       the waypoint nearest the current start so the follower does not walk
 *       back to an old origin;</li>
 *   <li>a plan watchdog cancels an in-flight request after the configured A*
 *       timeout plus {@value #TIMEOUT_MARGIN_MS} ms, and planner failures use a
 *       short tick-based backoff; a large target move or a mode change retries
 *       immediately (the M3a policy);</li>
 *   <li>a start cell outside the immutable snapshot is rejected as
 *       {@code stale_world}; the next client tick can capture a fresh
 *       bounded snapshot.</li>
 * </ul>
 *
 * <p>The class is single-flight and is used from one client thread plus one
 * executor thread. It has no Minecraft/NeoForge dependency.
 */
final class AsyncCombatNavPlanner implements CombatNavPlanner {

    /** Ticks to wait after a failed/timed-out plan before retrying. */
    static final int DEFAULT_FAILURE_COOLDOWN_TICKS = 10;
    /** Client-side watchdog margin above the A* timeout. */
    static final long TIMEOUT_MARGIN_MS = 1_000L;
    /**
     * Start-cell drift (in blocks, 3D) accepted between a submitted plan and
     * the current tick. The player keeps moving while A* runs; a route planned a
     * few cells behind is trimmed to the waypoint nearest the current start
     * instead of being followed backwards or thrown away every tick.
     */
    static final int MAX_START_DRIFT = 3;

    static final String STATE_IDLE = "idle";
    static final String STATE_PENDING = "pending";
    static final String STATE_READY = "ready";
    static final String STATE_FOUND = "found";
    static final String STATE_NO_PATH = "no_path";
    static final String STATE_TIMEOUT = "timeout";
    static final String STATE_STALE = "stale";
    static final String STATE_STALE_WORLD = "stale_world";
    static final String STATE_REJECTED = "rejected";
    static final String STATE_BACKOFF = "backoff";
    static final String STATE_CAPTURE_FAILED = "capture_failed";
    static final String STATE_CANCELLED = "cancelled";

    /** Client-thread snapshot supplier; returns {@code null} on failure. */
    @FunctionalInterface
    interface WorldCapture {
        NavWorld capture(CombatNavTarget target, int sx, int sy, int sz);
    }

    private final CombatNavPlanner delegate;
    private final WorldCapture worldCapture;
    private final Executor worker;
    private final LongSupplier clock;
    private final Object lock = new Object();

    private long generation;
    private FutureTask<Void> task;
    private Request inFlight;
    private PlanResult ready;
    private PlanResult completion;
    private PlanKey failedKey;
    private int failureCooldownTicks;
    private long deadlineAtMs;
    private String state = STATE_IDLE;

    AsyncCombatNavPlanner(
            CombatNavPlanner delegate,
            WorldCapture worldCapture,
            Executor worker,
            LongSupplier clock) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.worldCapture = Objects.requireNonNull(worldCapture, "worldCapture");
        this.worker = Objects.requireNonNull(worker, "worker");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public NavPath plan(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings) {
        return plan(world, sx, sy, sz, target, mode, settings, List.of());
    }

    /**
     * M5 threat-aware overload. Threats are carried into the worker request so
     * the delegate can score the route against the snapshot that was current
     * when the plan was submitted. Threat changes are not part of the in-flight
     * identity: the ordinary four-tick retarget refreshes them, just like the
     * target position. This avoids cancelling A* on every two-tick scan while a
     * mob shuffles by a fraction of a block.
     */
    @Override
    public NavPath plan(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings,
            List<CombatNavThreat> threats) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(threats, "threats");
        List<CombatNavThreat> activeThreats = List.copyOf(threats);
        PlanKey key = new PlanKey(sx, sy, sz, mode, target, activeThreats);
        synchronized (lock) {
            if (pollLocked()) {
                return null;
            }
            if (ready != null) {
                if (sameIntent(ready.key, key, settings)) {
                    NavPath path = trimToStart(ready.path, sx, sy, sz);
                    ready = null;
                    state = STATE_FOUND;
                    return path;
                }
                // A route for another start/mode/target is stale.
                ready = null;
                state = STATE_STALE;
            }
            if (task != null) {
                if (inFlight != null && sameIntent(inFlight.key, key, settings)) {
                    state = STATE_PENDING;
                    return null;
                }
                // A new intent supersedes the in-flight one.
                cancelLocked();
            }
            if (failureCooldownTicks > 0) {
                if (failedKey != null && retryWarranted(failedKey, key, settings)) {
                    failureCooldownTicks = 0;
                } else {
                    failureCooldownTicks--;
                    state = STATE_BACKOFF;
                    return null;
                }
            }
            // The navigator's world argument is a placeholder; capture the
            // bounded immutable world on this client thread, only now that a
            // route is actually wanted.
            NavWorld captured;
            try {
                captured = worldCapture.capture(target, sx, sy, sz);
            } catch (RuntimeException exception) {
                failLocked(key, STATE_CAPTURE_FAILED);
                return null;
            }
            if (captured == null) {
                failLocked(key, STATE_CAPTURE_FAILED);
                return null;
            }
            if (!captured.isLoaded(sx, sy, sz) || !captured.isLoaded(sx, sy + 1, sz)) {
                // A capture that does not cover the requested start is stale;
                // the next attempt (after the backoff or a target/start move)
                // captures again.
                failLocked(key, STATE_STALE_WORLD);
                return null;
            }
            submitLocked(captured, key, settings);
            state = STATE_PENDING;
            return null;
        }
    }

    /** True when no plan is in flight and a new submit is allowed right now. */
    boolean canSubmit() {
        synchronized (lock) {
            pollLocked();
            return task == null && ready == null && failureCooldownTicks == 0;
        }
    }

    /** True while a worker plan is in flight. */
    boolean pending() {
        synchronized (lock) {
            return task != null;
        }
    }

    /**
     * Planner-level pending signal used by
     * {@link dev.silian.client.nav.CombatNavigator}: a null answer that merely
     * submitted an async plan must not be treated as a no-path failure when the
     * navigator still has a route to follow.
     */
    @Override
    public boolean pendingPlan() {
        return pending();
    }

    /** True when a finished successful route is waiting to be consumed. */
    boolean hasReadyPath() {
        synchronized (lock) {
            pollLocked();
            return ready != null;
        }
    }

    /** Remaining failure/backoff ticks exposed for tests/diagnostics. */
    int failureCooldownTicks() {
        synchronized (lock) {
            return failureCooldownTicks;
        }
    }

    /** Stable state label for diagnostics; never {@code null}. */
    String state() {
        synchronized (lock) {
            return state;
        }
    }

    /**
     * Cancels the in-flight task and discards any completed/cached route. A
     * later {@link #plan} call is a new intent and may submit again.
     */
    void cancel() {
        synchronized (lock) {
            cancelLocked();
        }
    }

    /** Cancels and returns to the neutral idle state. */
    void reset() {
        synchronized (lock) {
            cancelLocked();
            state = STATE_IDLE;
        }
    }

    /**
     * Polls the worker outcome. Returns true when a failed/timed-out plan was
     * consumed and the caller must return {@code null} for this tick without
     * submitting a new route.
     */
    private boolean pollLocked() {
        PlanResult published = completion;
        if (published != null) {
            completion = null;
            if (published.generation != generation) {
                state = STATE_STALE;
                return false;
            }
            task = null;
            inFlight = null;
            if (published.path == null || published.path.isEmpty()) {
                failLocked(published.key, STATE_NO_PATH);
                return true;
            }
            ready = published;
            state = STATE_READY;
            return false;
        }
        if (task != null && task.isDone()) {
            // Cancelled, or completed without publishing because its
            // generation was already superseded.
            task = null;
            inFlight = null;
            state = STATE_STALE;
        }
        if (task != null && clock.getAsLong() - deadlineAtMs > 0L) {
            PlanKey timedOut = inFlight == null ? null : inFlight.key;
            cancelLocked();
            failLocked(timedOut, STATE_TIMEOUT);
            return true;
        }
        return false;
    }

    private void submitLocked(NavWorld world, PlanKey key, CombatNavSettings settings) {
        long submitGeneration = ++generation;
        FutureTask<Void> newTask = new FutureTask<>(() -> {
            runPlan(world, key, settings, submitGeneration);
            return null;
        });
        task = newTask;
        inFlight = new Request(key, submitGeneration);
        deadlineAtMs = clock.getAsLong() + watchdogMs(settings);
        try {
            worker.execute(newTask);
        } catch (RuntimeException exception) {
            task = null;
            inFlight = null;
            completion = null;
            failLocked(key, STATE_REJECTED);
        }
    }

    /** Worker thread: one bounded search over the immutable snapshot. */
    private void runPlan(
            NavWorld world,
            PlanKey key,
            CombatNavSettings settings,
            long submitGeneration) {
        // A previous cancelled search may have left the interrupt flag set.
        Thread.interrupted();
        NavPath path;
        try {
            path = delegate.plan(
                    world, key.sx, key.sy, key.sz, key.target, key.mode, settings,
                    key.threats);
        } catch (RuntimeException exception) {
            path = null;
        }
        synchronized (lock) {
            if (submitGeneration == generation) {
                completion = new PlanResult(submitGeneration, key, path);
            }
        }
    }

    private void cancelLocked() {
        generation++;
        if (task != null) {
            task.cancel(true);
            task = null;
        }
        inFlight = null;
        completion = null;
        ready = null;
        failureCooldownTicks = 0;
        failedKey = null;
        state = STATE_CANCELLED;
    }

    private void failLocked(PlanKey key, String failureState) {
        failedKey = key;
        failureCooldownTicks = DEFAULT_FAILURE_COOLDOWN_TICKS;
        state = failureState;
    }

    private boolean retryWarranted(
            PlanKey failed, PlanKey requested, CombatNavSettings settings) {
        if (failed.mode != requested.mode) {
            return true;
        }
        return failed.target.distanceTo(
                        requested.target.x(), requested.target.y(), requested.target.z())
                > settings.targetMoveThreshold();
    }

    /**
     * Same mode and target identity within the M3a target-move threshold, plus
     * a start cell within the bounded drift.
     *
     * <p>{@link CombatNavTarget} has no entity id, so the adapter uses the
     * target type plus its 3D displacement as the identity/continuity proxy.
     * This deliberately ignores health and velocity: the scan refreshes those
     * every two ticks, while the route only depends on position/mode. Exact
     * record equality would cancel and re-snapshot the world on every scan of
     * a moving target.
     */
    private static boolean sameIntent(
            PlanKey planned, PlanKey requested, CombatNavSettings settings) {
        if (planned.mode != requested.mode) {
            return false;
        }
        CombatNavTarget a = planned.target;
        CombatNavTarget b = requested.target;
        if (a.alive() != b.alive() || !Objects.equals(a.type(), b.type())) {
            return false;
        }
        if (a.distanceTo(b.x(), b.y(), b.z()) > settings.targetMoveThreshold()) {
            return false;
        }
        int dx = planned.sx - requested.sx;
        int dy = planned.sy - requested.sy;
        int dz = planned.sz - requested.sz;
        return dx * dx + dy * dy + dz * dz
                <= MAX_START_DRIFT * MAX_START_DRIFT;
    }

    /**
     * The follower starts at the second waypoint and ignores the leading node,
     * so dropping already-traversed nodes is enough; when only the goal is left
     * it must carry no move (single-node follower contract).
     */
    private static NavPath trimToStart(NavPath path, int sx, int sy, int sz) {
        List<NavPathNode> nodes = path.nodes();
        if (nodes.size() <= 1) {
            return path;
        }
        int best = 0;
        long bestDistance = Long.MAX_VALUE;
        for (int index = 0; index < nodes.size(); index++) {
            NavPathNode node = nodes.get(index);
            long dx = node.x() - sx;
            long dy = node.y() - sy;
            long dz = node.z() - sz;
            long distance = dx * dx + dy * dy + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = index;
            }
        }
        if (best == 0) {
            return path;
        }
        List<NavPathNode> tail =
                new ArrayList<>(nodes.subList(best, nodes.size()));
        if (tail.size() == 1) {
            NavPathNode node = tail.get(0);
            return NavPath.of(new NavPathNode(
                    node.x(), node.y(), node.z(), null, 0.0));
        }
        return new NavPath(tail);
    }

    private static long watchdogMs(CombatNavSettings settings) {
        return (settings.timeoutMs() > 0L ? settings.timeoutMs() : 0L) + TIMEOUT_MARGIN_MS;
    }

    private record PlanKey(
            int sx,
            int sy,
            int sz,
            CombatNavMode mode,
            CombatNavTarget target,
            List<CombatNavThreat> threats) {}

    private record Request(PlanKey key, long generation) {}

    private record PlanResult(long generation, PlanKey key, NavPath path) {}
}
