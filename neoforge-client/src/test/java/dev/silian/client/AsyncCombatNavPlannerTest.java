package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.CombatNavMode;
import dev.silian.client.nav.CombatNavPlanner;
import dev.silian.client.nav.CombatNavSettings;
import dev.silian.client.nav.CombatNavTarget;
import dev.silian.client.nav.CombatNavThreat;
import dev.silian.client.nav.NavMove;
import dev.silian.client.nav.NavPath;
import dev.silian.client.nav.NavPathNode;
import dev.silian.client.nav.NavWorld;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * Locks the M3b async planner contract: no A* on the caller thread, one
 * in-flight route, cached-result consumption, stale-generation rejection,
 * timeout/backoff and stale-world rejection.
 */
final class AsyncCombatNavPlannerTest {

    private static final int GROUND = NavTestWorld.GROUND;
    private static final CombatNavSettings SETTINGS =
            CombatNavSettings.defaults().withTargetMoveThreshold(3.0);
    private static final CombatNavTarget TARGET =
            new CombatNavTarget(0.5, GROUND, 8.5, 20.0, true, "minecraft:zombie");

    @Test
    void planIsNotRunOnTheCallingThreadAndIsDeliveredOnALaterTick() {
        QueueExecutor worker = new QueueExecutor();
        AtomicInteger captures = new AtomicInteger();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = stepPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> {
                    captures.incrementAndGet();
                    return flatWorld();
                },
                worker,
                System::currentTimeMillis);

        NavPath immediate = planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);

        assertNull(immediate, "the client tick must not wait for A*");
        assertEquals(0, delegate.calls.get(), "delegate must not run inline");
        assertEquals(1, captures.get());
        assertTrue(planner.pending());
        assertEquals(AsyncCombatNavPlanner.STATE_PENDING, planner.state());

        assertFalse(worker.tasks.isEmpty());
        worker.runAll();
        assertEquals(1, delegate.calls.get());

        NavPath delivered = planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);
        assertNotNull(delivered);
        assertTrue(delivered == delegate.next);
        assertFalse(planner.pending());
        assertEquals(AsyncCombatNavPlanner.STATE_FOUND, planner.state());
    }

    @Test
    void pendingRequestDoesNotCaptureOrSubmitAgain() {
        QueueExecutor worker = new QueueExecutor();
        AtomicInteger captures = new AtomicInteger();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = stepPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> {
                    captures.incrementAndGet();
                    return flatWorld();
                },
                worker,
                System::currentTimeMillis);

        planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);
        NavPath second = planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);

        assertNull(second);
        assertEquals(1, captures.get(), "an in-flight route is not re-captured every tick");
        assertEquals(1, worker.tasks.size());
    }

    @Test
    void routeForAnotherTargetIsDroppedInsteadOfFollowed() {
        QueueExecutor worker = new QueueExecutor();
        AtomicInteger captures = new AtomicInteger();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = stepPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> {
                    captures.incrementAndGet();
                    return flatWorld();
                },
                worker,
                System::currentTimeMillis);

        planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);
        worker.runAll();
        CombatNavTarget moved =
                new CombatNavTarget(6.5, GROUND, 8.5, 20.0, true, "minecraft:zombie");

        NavPath stale = planner.plan(
                flatWorld(), 0, GROUND, 0, moved, CombatNavMode.CHASE, SETTINGS);

        assertNull(stale, "a route planned for another target snapshot is stale");
        assertEquals(2, captures.get());
        assertEquals(1, worker.tasks.size());
        worker.runAll();
        assertNotNull(planner.plan(
                flatWorld(), 0, GROUND, 0, moved, CombatNavMode.CHASE, SETTINGS));
    }

    @Test
    void completedRouteIsTrimmedToTheCurrentStartInsteadOfFollowedBackwards() {
        QueueExecutor worker = new QueueExecutor();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = longStraightPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate, (target, sx, sy, sz) -> flatWorld(), worker,
                System::currentTimeMillis);

        planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);
        worker.runAll();
        // The player moved one cell while A* ran.
        NavPath delivered = planner.plan(
                flatWorld(), 0, GROUND, 1, TARGET, CombatNavMode.CHASE, SETTINGS);

        assertNotNull(delivered);
        assertEquals(1, delivered.start().z(),
                "already-traversed leading nodes must be trimmed");
        assertTrue(delivered.start().z() >= 1);
    }

    @Test
    void routeTooFarBehindTheCurrentStartIsReplanned() {
        QueueExecutor worker = new QueueExecutor();
        AtomicInteger captures = new AtomicInteger();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = longStraightPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> {
                    captures.incrementAndGet();
                    return flatWorld();
                },
                worker,
                System::currentTimeMillis);

        planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);
        worker.runAll();

        NavPath stale = planner.plan(
                flatWorld(), 0, GROUND, 5, TARGET, CombatNavMode.CHASE, SETTINGS);

        assertNull(stale);
        assertEquals(2, captures.get(), "a far-behind route is replanned from the current start");
        assertFalse(worker.tasks.isEmpty());
        worker.runAll();
        assertNotNull(planner.plan(
                flatWorld(), 0, GROUND, 5, TARGET, CombatNavMode.CHASE, SETTINGS));
    }

    @Test
    void movingTargetWithinThresholdDoesNotCancelInFlightPlan() throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.started = started;
        delegate.release = release;
        delegate.next = stepPath();
        AtomicInteger captures = new AtomicInteger();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> {
                    captures.incrementAndGet();
                    return flatWorld();
                },
                worker,
                System::currentTimeMillis);
        CombatNavTarget last = TARGET;
        try {
            assertNull(planner.plan(
                    flatWorld(), 0, GROUND, 0, last, CombatNavMode.CHASE, SETTINGS));
            assertTrue(started.await(2, TimeUnit.SECONDS));

            // Simulate the controller's every-two-tick target scan while A*
            // is still running. A 0.5-block drift per scan is inside the M3a
            // target-move threshold and must not cancel/recapture the route.
            for (int scan = 1; scan <= 3; scan++) {
                last = new CombatNavTarget(
                        0.5, GROUND, 8.5 + scan * 0.5, 20.0, true, "minecraft:zombie");
                for (int tick = 0; tick < 2; tick++) {
                    assertNull(planner.plan(
                            flatWorld(), 0, GROUND, 0, last, CombatNavMode.CHASE, SETTINGS));
                }
                assertTrue(planner.pending(), "the in-flight plan must survive a scan");
            }
            assertEquals(1, captures.get(),
                    "small target drift must not trigger another bounded capture");
            assertEquals(1, delegate.calls.get());

            release.countDown();
            NavPath delivered = awaitPath(planner, last);
            assertNotNull(delivered, "the completed route must be delivered to the moved target");
            assertEquals(1, captures.get());
            assertEquals(1, delegate.calls.get());
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    void readyRouteIsKeptForTargetDriftWithinThreshold() {
        QueueExecutor worker = new QueueExecutor();
        AtomicInteger captures = new AtomicInteger();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = stepPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> {
                    captures.incrementAndGet();
                    return flatWorld();
                },
                worker,
                System::currentTimeMillis);

        planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);
        worker.runAll();
        CombatNavTarget moved =
                new CombatNavTarget(0.5, GROUND, 9.5, 20.0, true, "minecraft:zombie");

        NavPath delivered = planner.plan(
                flatWorld(), 0, GROUND, 0, moved, CombatNavMode.CHASE, SETTINGS);

        assertNotNull(delivered);
        assertEquals(1, captures.get(), "a ready route is reused inside the move threshold");
        assertEquals(1, delegate.calls.get());
    }

    @Test
    void cancelledGenerationResultIsNeverDelivered() throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.started = started;
        delegate.release = release;
        delegate.next = stepPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate, (target, sx, sy, sz) -> flatWorld(), worker,
                System::currentTimeMillis);
        try {
            planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);
            assertTrue(started.await(2, TimeUnit.SECONDS));

            planner.cancel();
            assertEquals(AsyncCombatNavPlanner.STATE_CANCELLED, planner.state());
            assertFalse(planner.hasReadyPath());

            // The worker may finish after cancel, but the generation check must
            // discard the result before it can be followed.
            release.countDown();
            while (delegate.calls.get() < 1) {
                Thread.sleep(5L);
            }
            Thread.sleep(50L);
            assertFalse(planner.hasReadyPath());
            assertFalse(planner.pending());
            assertEquals(AsyncCombatNavPlanner.STATE_CANCELLED, planner.state());
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void noPathUsesABackoffAndALargeTargetMoveRetriesImmediately() {
        QueueExecutor worker = new QueueExecutor();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = null;
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate, (target, sx, sy, sz) -> flatWorld(), worker,
                System::currentTimeMillis);

        planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);
        worker.runAll();
        assertNull(planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS));
        assertEquals(AsyncCombatNavPlanner.STATE_NO_PATH, planner.state());
        assertEquals(
                AsyncCombatNavPlanner.DEFAULT_FAILURE_COOLDOWN_TICKS,
                planner.failureCooldownTicks());

        // Same target inside the backoff: no new submit.
        assertNull(planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS));
        assertEquals(1, delegate.calls.get());

        // A move beyond the M3a threshold clears the backoff immediately.
        CombatNavTarget far =
                new CombatNavTarget(9.5, GROUND, 8.5, 20.0, true, "minecraft:zombie");
        assertNull(planner.plan(
                flatWorld(), 0, GROUND, 0, far, CombatNavMode.CHASE, SETTINGS));
        worker.runAll();
        assertEquals(2, delegate.calls.get());
    }

    @Test
    void watchdogCancelsAnInFlightPlan() {
        QueueExecutor worker = new QueueExecutor(); // never runs
        AtomicLong clock = new AtomicLong();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = stepPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate, (target, sx, sy, sz) -> flatWorld(), worker, clock::get);
        CombatNavSettings fast = SETTINGS.withTimeoutMs(100L);

        planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, fast);
        assertTrue(planner.pending());
        clock.addAndGet(AsyncCombatNavPlanner.TIMEOUT_MARGIN_MS + 200L);

        NavPath timedOut = planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, fast);

        assertNull(timedOut);
        assertFalse(planner.pending());
        assertEquals(AsyncCombatNavPlanner.STATE_TIMEOUT, planner.state());
        assertFalse(planner.canSubmit(), "timeout must back off");
    }

    @Test
    void staleWorldStartIsRejectedBeforeSubmitting() {
        QueueExecutor worker = new QueueExecutor();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = stepPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> new NavWorld() {
                    @Override
                    public dev.silian.client.nav.NavBlockKind kindAt(int x, int y, int z) {
                        return dev.silian.client.nav.NavBlockKind.SOLID;
                    }

                    @Override
                    public boolean isLoaded(int x, int y, int z) {
                        return false;
                    }

                    @Override
                    public int minY() {
                        return GROUND - 2;
                    }

                    @Override
                    public int maxY() {
                        return GROUND + 2;
                    }
                },
                worker,
                System::currentTimeMillis);

        NavPath path = planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS);

        assertNull(path);
        assertEquals(0, delegate.calls.get());
        assertTrue(worker.tasks.isEmpty());
        assertEquals(AsyncCombatNavPlanner.STATE_STALE_WORLD, planner.state());
    }

    @Test
    void captureFailureBacksOffInsteadOfCapturingEveryTick() {
        QueueExecutor worker = new QueueExecutor();
        AtomicInteger captures = new AtomicInteger();
        RecordingPlanner delegate = new RecordingPlanner();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> {
                    captures.incrementAndGet();
                    throw new IllegalStateException("not ready");
                },
                worker,
                System::currentTimeMillis);

        assertNull(planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS));
        assertEquals(AsyncCombatNavPlanner.STATE_CAPTURE_FAILED, planner.state());
        assertEquals(1, captures.get());
        assertFalse(planner.canSubmit());
        assertNull(planner.plan(
                flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE, SETTINGS));
        assertEquals(1, captures.get());
    }

    private static NavWorld flatWorld() {
        return ClientNavWorld.of(new NavSnapshot(
                NavTestWorld.flat(12), NavTestWorld.player(0, GROUND, 0)));
    }

    private static NavPath stepPath() {
        return NavPath.of(
                new NavPathNode(0, GROUND, 0, null, 0.0),
                new NavPathNode(0, GROUND, 1, NavMove.WALK, 1.0));
    }

    private static NavPath longStraightPath() {
        return NavPath.of(
                new NavPathNode(0, GROUND, 0, null, 0.0),
                new NavPathNode(0, GROUND, 1, NavMove.WALK, 1.0),
                new NavPathNode(0, GROUND, 2, NavMove.WALK, 1.0),
                new NavPathNode(0, GROUND, 3, NavMove.WALK, 1.0));
    }

    private static NavPath awaitPath(AsyncCombatNavPlanner planner, CombatNavTarget target)
            throws InterruptedException {
        for (int attempt = 0; attempt < 200; attempt++) {
            NavPath path = planner.plan(
                    flatWorld(), 0, GROUND, 0, target, CombatNavMode.CHASE, SETTINGS);
            if (path != null) {
                return path;
            }
            Thread.sleep(5L);
        }
        return null;
    }

    /** Executor that queues tasks until the test decides to run them. */
    private static final class QueueExecutor implements Executor {
        private final Deque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable command) {
            tasks.add(command);
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                tasks.removeFirst().run();
            }
        }
    }

    /** Delegate planner with optional blocking latches for generation tests. */
    @Test
    void secondaryThreatsAreCarriedIntoTheWorkerRequest() {
        QueueExecutor worker = new QueueExecutor();
        RecordingPlanner delegate = new RecordingPlanner();
        delegate.next = stepPath();
        AsyncCombatNavPlanner planner = new AsyncCombatNavPlanner(
                delegate,
                (target, sx, sy, sz) -> flatWorld(),
                worker,
                System::currentTimeMillis);
        List<CombatNavThreat> threats = List.of(
                new CombatNavThreat(2.5, GROUND, 3.5, 3.0, "minecraft:zombie"));

        planner.plan(flatWorld(), 0, GROUND, 0, TARGET, CombatNavMode.CHASE,
                SETTINGS, threats);
        worker.runAll();

        assertEquals(threats, delegate.lastThreats);
        assertNotNull(planner.plan(flatWorld(), 0, GROUND, 0, TARGET,
                CombatNavMode.CHASE, SETTINGS, threats));
    }

    private static final class RecordingPlanner implements CombatNavPlanner {
        private final AtomicInteger calls = new AtomicInteger();
        private volatile NavPath next;
        private volatile List<CombatNavThreat> lastThreats = List.of();
        private CountDownLatch started;
        private CountDownLatch release;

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
            lastThreats = List.copyOf(threats);
            calls.incrementAndGet();
            if (started != null) {
                started.countDown();
            }
            if (release != null) {
                boolean released = false;
                while (!released) {
                    try {
                        released = release.await(10, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException exception) {
                        // Ignore the cancel interrupt and keep the test
                        // deterministic; the planner must still return so the
                        // stale-generation path can be exercised.
                    }
                }
            }
            return next;
        }
    }
}
