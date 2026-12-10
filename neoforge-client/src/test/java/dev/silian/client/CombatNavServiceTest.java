package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.AStarCombatPlanner;
import dev.silian.client.nav.CombatNavMode;
import dev.silian.client.nav.CombatNavPlanner;
import dev.silian.client.nav.CombatNavTarget;
import dev.silian.client.nav.CombatNavThreat;
import dev.silian.client.nav.NavPath;
import dev.silian.client.nav.NavPathNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M3b service contract: per-start config gating, client-thread capture bounds,
 * yaw projection, pending/no-path fallback, cancel/replan, water/lava.
 */
final class CombatNavServiceTest {

    private static final int GROUND = NavTestWorld.GROUND;
    private static final CombatNavTarget TARGET =
            new CombatNavTarget(0.5, GROUND, 8.5, 20.0, true, "minecraft:zombie");

    @TempDir
    Path gameDirectory;

    @Test
    void missingConfigLeavesTheNavigatorOffAndNeverCaptures() {
        TestNavBody body = new TestNavBody();
        CombatNavService service = service(body, null);
        service.begin();

        assertFalse(service.configured());
        assertFalse(service.enabled());
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(0, body.captures.get());
        assertEquals(CombatNavService.STATE_OFF, service.pathState());
    }

    @Test
    void configIsReReadAtEveryBegin() throws IOException {
        TestNavBody body = new TestNavBody();
        CombatNavService service = service(body, gameDirectory);
        writeNavigation("{\"preset\":\"safe\"}");
        service.begin();
        assertFalse(service.configured());

        writeNavigation("{\"preset\":\"acceptance\"}");
        service.begin();
        assertTrue(service.configured());
        service.stop();

        writeNavigation("{\"preset\":\"safe\"}");
        service.begin();
        assertFalse(service.configured());
    }

    @Test
    void chasePlansAsynchronouslyAndReturnsProjectedMovement() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE),
                "the first tick only submits the plan");
        assertEquals(1, body.captures.get());
        assertEquals(CombatNavService.STATE_PENDING, service.pathState());

        worker.runAll();
        CombatNavService.Move move = service.tick(TARGET, 0.0F, CombatNavMode.CHASE);

        assertNotNull(move);
        assertTrue(move.forward() > 0.5F, "target is north at yaw 0: " + move);
        assertEquals(0.0F, move.left(), 1.0E-5F);
        assertEquals(CombatNavService.STATE_ACTIVE, service.pathState());
        assertEquals("chase", service.mode().name().toLowerCase(java.util.Locale.ROOT));
    }

    @Test
    void retreatMovesAwayAndProjectsBackwardsAtYawZero() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();
        CombatNavTarget close =
                new CombatNavTarget(0.5, GROUND, 6.5, 20.0, true, "minecraft:zombie");

        assertNull(service.tick(close, 0.0F, CombatNavMode.RETREAT));
        worker.runAll();
        CombatNavService.Move move = service.tick(close, 0.0F, CombatNavMode.RETREAT);

        assertNotNull(move);
        assertTrue(move.forward() < -0.5F, "retreat is south at yaw 0: " + move);
        assertEquals(CombatNavService.STATE_ACTIVE, service.pathState());
    }

    @Test
    void holdReturnsZeroMoveWithoutPlanningOrCapturing() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();

        CombatNavService.Move move = service.tick(TARGET, 0.0F, CombatNavMode.HOLD);
        assertNotNull(move);
        assertTrue(move.hold());
        assertEquals(0.0F, move.forward());
        assertEquals(0.0F, move.left());
        assertFalse(move.jump());
        assertFalse(move.sprint());
        assertTrue(worker.tasks.isEmpty());
        assertEquals(0, body.captures.get());
        assertEquals("hold", service.reason());
        assertFalse(CombatNavService.STATE_ACTIVE.equals(service.pathState()));
    }

    @Test
    void kitePlansAStandoffAndMovesAwayAtCloseRange() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();
        CombatNavTarget close =
                new CombatNavTarget(0.5, GROUND, 4.5, 20.0, true, "minecraft:zombie");

        assertNull(service.tick(close, 0.0F, CombatNavMode.KITE));
        assertEquals(1, body.captures.get());
        worker.runAll();
        CombatNavService.Move move = service.tick(close, 0.0F, CombatNavMode.KITE);

        assertNotNull(move, "KITE must produce movement at 4.5 blocks");
        assertFalse(move.hold());
        assertTrue(move.forward() < -0.1F,
                "the 10-block KITE standoff is south of the player at yaw 0: " + move);
        assertEquals(CombatNavService.STATE_ACTIVE, service.pathState());
    }

    @Test
    void goalRefreshConstantsAreTwentyTicksAndTwoBlocks() {
        assertEquals(20, CombatNavService.RETARGET_TICKS);
        assertEquals(2.0, CombatNavService.TARGET_MOVE_THRESHOLD, 1.0E-9);
    }

    @Test
    void activeGoalIsRefreshedAfterTheRetargetIntervalAndOnATwoBlockTargetMove() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(1, body.captures.get());
        worker.runAll();
        assertNotNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        int afterFirstPath = body.captures.get();

        for (int tick = 0; tick < CombatNavService.RETARGET_TICKS; tick++) {
            if (tick < CombatNavService.RETARGET_TICKS - 1) {
                assertEquals(afterFirstPath, body.captures.get(),
                        "a stationary target must not be recaptured before the safety interval");
            }
            CombatNavService.Move move = service.tick(TARGET, 0.0F, CombatNavMode.CHASE);
            if (tick == CombatNavService.RETARGET_TICKS - 1) {
                assertNotNull(move,
                        "a pending async retarget must keep the previous route input");
                assertEquals("plan_pending", service.reason());
                assertEquals(CombatNavService.STATE_ACTIVE, service.pathState());
            }
            worker.runAll();
        }
        assertTrue(body.captures.get() > afterFirstPath,
                "the periodic retarget must request a fresh goal");

        int beforeMove = body.captures.get();
        CombatNavTarget moved = new CombatNavTarget(
                0.5, GROUND, 8.5 + CombatNavService.TARGET_MOVE_THRESHOLD + 0.1,
                20.0, true, "minecraft:zombie");
        CombatNavService.Move movedTick = service.tick(moved, 0.0F, CombatNavMode.CHASE);
        assertNotNull(movedTick,
                "a target-move retarget must keep the previous route while A* runs");
        assertTrue(body.captures.get() > beforeMove,
                "a target move just beyond two blocks must request a fresh goal");
    }

    @Test
    void holdToChaseReusesTheReadyRouteWithoutRecapture() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        worker.runAll();
        assertNotNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        int afterFirstPath = body.captures.get();

        for (int cycle = 0; cycle < 8; cycle++) {
            CombatNavService.Move hold = service.tick(TARGET, 0.0F, CombatNavMode.HOLD);
            assertNotNull(hold);
            assertTrue(hold.hold(), "HOLD must return the hold marker");
            CombatNavService.Move chase = service.tick(TARGET, 0.0F, CombatNavMode.CHASE);
            assertNotNull(chase, "HOLD->CHASE must reuse the dormant route");
            worker.runAll();
        }
        assertEquals(afterFirstPath, body.captures.get(),
                "mode flapping must not force a fresh client-thread capture");
    }

    @Test
    void pendingTickFallsBackWithoutRecapturingOrBlocking() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(1, body.captures.get());
        assertEquals(1, worker.tasks.size());
        assertEquals(CombatNavService.STATE_PENDING, service.pathState());
    }

    @Test
    void noPathReturnsNullAndBacksOffBeforeCapturingAgain() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, (world, sx, sy, sz,
                target, mode, settings) -> null);
        writeAcceptance();
        service.begin();

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        worker.runAll();
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(CombatNavService.STATE_NO_PATH, service.pathState());
        int captures = body.captures.get();

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(captures, body.captures.get(), "the backoff must not recapture");
        assertEquals(CombatNavService.STATE_NO_PATH, service.pathState());
    }

    @Test
    void cancelClearsTheRouteAndTheNextTickPlansAgain() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();

        service.tick(TARGET, 0.0F, CombatNavMode.CHASE);
        worker.runAll();
        assertNotNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        int captures = body.captures.get();

        service.cancelIfActive();

        assertFalse(service.pathState().equals(CombatNavService.STATE_ACTIVE));
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertTrue(body.captures.get() > captures, "cancel must force a new plan");
        worker.runAll();
        assertNotNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
    }

    @Test
    void waterFallsBackUnlessConfigAllowsItAndLavaAlwaysFallsBack() throws IOException {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeNavigation("{\"preset\":\"custom\",\"combat_navigator\":true,\"allow_water\":false}");
        service.begin();
        body.inWater = true;

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(0, body.captures.get(), "water is cancelled by config");

        writeAcceptance(); // allow_water=true
        service.begin();
        body.inWater = true;
        service.tick(TARGET, 0.0F, CombatNavMode.CHASE);
        assertEquals(1, body.captures.get(), "allow_water=true permits planning");
        worker.runAll();
        service.stop();

        service.begin();
        body.inWater = false;
        body.inLava = true;
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(1, body.captures.get(), "lava never captures");
    }

    @Test
    void duelSessionUsesTheSameOwnerFlagAndPlansChase() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin(false, true);

        assertTrue(service.configured());
        assertTrue(service.enabled());
        assertTrue(service.pvp());
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE),
                "the first duel tick only submits the async plan");
        worker.runAll();
        CombatNavService.Move move =
                service.tick(TARGET, 0.0F, CombatNavMode.CHASE);
        assertNotNull(move);
        assertTrue(move.forward() > 0.5F, "duel CHASE must move toward the target: " + move);
        assertEquals(CombatNavService.STATE_ACTIVE, service.pathState());

        service.stop();
        assertFalse(service.pvp());
        writeNavigation("{\"preset\":\"safe\"}");
        service.begin(false);
        assertFalse(service.configured());
        assertFalse(service.enabled());
    }

    @Test
    void deadScreenAndOwnerInputCancelTheNavigator() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();

        body.dead = true;
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(0, body.captures.get());
        body.dead = false;

        body.screenOpen = true;
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(0, body.captures.get());
        body.screenOpen = false;

        service.tick(TARGET, 0.0F, CombatNavMode.CHASE);
        worker.runAll();
        assertNotNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(CombatNavService.STATE_ACTIVE, service.pathState());

        body.ownerInput = true;
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertFalse(CombatNavService.STATE_ACTIVE.equals(service.pathState()));
    }

    @Test
    void stopCancelsAnInFlightPlanAndLeavesNoRoute() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(CombatNavService.STATE_PENDING, service.pathState());
        assertEquals(1, body.captures.get());

        service.stop();
        worker.runAll(); // the cancelled FutureTask must be a no-op

        assertFalse(service.enabled());
        assertEquals(CombatNavService.STATE_OFF, service.pathState());
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(1, body.captures.get(), "a stopped session must not capture again");
    }

    @Test
    void captureDistanceIsBoundedEvenForAFarTarget() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();
        CombatNavTarget far =
                new CombatNavTarget(0.5, GROUND, 100.5, 20.0, true, "minecraft:zombie");

        assertNull(service.tick(far, 0.0F, CombatNavMode.CHASE));

        assertEquals(CombatNavService.MAX_CAPTURE_DISTANCE, body.lastCaptureDistance.get());
        assertEquals(CombatNavService.MAX_CAPTURE_DISTANCE, service.lastCaptureDistance());
    }

    @Test
    void deadTargetAndStoppedSessionFallBack() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        CombatNavService service = service(body, gameDirectory, worker, new AStarCombatPlanner());
        writeAcceptance();
        service.begin();
        CombatNavTarget dead =
                new CombatNavTarget(0.5, GROUND, 8.5, 0.0, false, "minecraft:zombie");

        assertNull(service.tick(dead, 0.0F, CombatNavMode.CHASE));
        assertEquals(0, body.captures.get());
        service.stop();
        assertFalse(service.enabled());
        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE));
        assertEquals(0, body.captures.get());
    }

    @Test
    void secondaryThreatsReachTheAsyncPlannerAndAreExposedForDiagnostics() {
        TestNavBody body = new TestNavBody();
        ManualExecutor worker = new ManualExecutor();
        ThreatPlanner planner = new ThreatPlanner();
        CombatNavService service = service(body, gameDirectory, worker, planner);
        writeAcceptance();
        service.begin();
        List<CombatNavThreat> threats = List.of(
                new CombatNavThreat(2.5, GROUND, 3.5, 3.0, "minecraft:zombie"),
                new CombatNavThreat(-2.5, GROUND, 4.5, 8.0, "minecraft:skeleton"));

        assertNull(service.tick(TARGET, 0.0F, CombatNavMode.CHASE, threats));
        worker.runAll();
        service.tick(TARGET, 0.0F, CombatNavMode.CHASE, threats);

        assertEquals(1, planner.calls.size());
        assertEquals(threats, planner.calls.get(0));
        assertEquals(threats, service.lastThreats());
        assertEquals(10.0, service.secondaryThreatRadius(), 1.0E-9);
    }

    @Test
    void customSecondaryThreatRadiusIsReadAtBegin() throws IOException {
        TestNavBody body = new TestNavBody();
        CombatNavService service = service(body, gameDirectory, new ManualExecutor(),
                new AStarCombatPlanner());
        writeNavigation("{\"preset\":\"custom\",\"combat_navigator\":true,"
                + "\"secondary_threat_radius\":7}");
        service.begin();

        assertTrue(service.configured());
        assertEquals(7.0, service.secondaryThreatRadius(), 1.0E-9);

        writeNavigation("{\"preset\":\"custom\",\"combat_navigator\":true,"
                + "\"secondary_threat_radius\":3}");
        service.begin();
        assertFalse(service.configured(), "an out-of-range radius must fail safe");
    }

    @Test
    void flagOffIgnoresThreatsAndNeverCaptures() {
        TestNavBody body = new TestNavBody();
        CombatNavService service = service(body, null);
        service.begin();

        assertNull(service.tick(
                TARGET,
                0.0F,
                CombatNavMode.CHASE,
                List.of(new CombatNavThreat(2.5, GROUND, 3.5, 3.0, "minecraft:zombie"))));
        assertEquals(0, body.captures.get());
        assertEquals(CombatNavService.STATE_OFF, service.pathState());
    }

    private void writeAcceptance() {
        writeNavigation("{\"preset\":\"acceptance\"}");
    }

    private void writeNavigation(String content) {
        try {
            SecureFiles.writeAtomically(NavigationConfig.pathInGameDirectory(gameDirectory), content);
        } catch (IOException exception) {
            throw new AssertionError("failed to write navigation config", exception);
        }
    }

    private CombatNavService service(TestNavBody body, Path directory) {
        return service(body, directory, new ManualExecutor(), new AStarCombatPlanner());
    }

    private CombatNavService service(
            TestNavBody body, Path directory, Executor worker, CombatNavPlanner planner) {
        return new CombatNavService(body, directory, worker, System::currentTimeMillis, planner);
    }

    /** Queued executor: A* never runs inside the client tick in these tests. */
    private static final class ManualExecutor implements Executor {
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

    /** Planner that records the threat list and returns a one-node no-move route. */
    private static final class ThreatPlanner implements CombatNavPlanner {
        private final List<List<CombatNavThreat>> calls = new ArrayList<>();

        @Override
        public NavPath plan(
                dev.silian.client.nav.NavWorld world,
                int sx,
                int sy,
                int sz,
                CombatNavTarget target,
                CombatNavMode mode,
                dev.silian.client.nav.CombatNavSettings settings) {
            return null;
        }

        @Override
        public NavPath plan(
                dev.silian.client.nav.NavWorld world,
                int sx,
                int sy,
                int sz,
                CombatNavTarget target,
                CombatNavMode mode,
                dev.silian.client.nav.CombatNavSettings settings,
                List<CombatNavThreat> threats) {
            calls.add(List.copyOf(threats));
            return NavPath.of(new NavPathNode(sx, sy, sz, null, 0.0));
        }
    }

    /** Minimal client-thread nav body with a flat world around the player. */
    private static final class TestNavBody implements NavBody {
        private double x = 0.5;
        private double y = GROUND;
        private double z = 0.5;
        private boolean onGround = true;
        private boolean inWater;
        private boolean inLava;
        private boolean dead;
        private boolean screenOpen;
        private boolean ownerInput;
        private final AtomicInteger captures = new AtomicInteger();
        private final AtomicInteger lastCaptureDistance = new AtomicInteger();

        @Override
        public void executeOnClientThread(Runnable task) {
            task.run();
        }

        @Override
        public NavSnapshot captureSnapshot(int maxDistance) {
            return captureCombatSnapshot(maxDistance);
        }

        @Override
        public NavSnapshot captureCombatSnapshot(int maxDistance) {
            captures.incrementAndGet();
            lastCaptureDistance.set(maxDistance);
            int cx = (int) Math.floor(x);
            int cy = (int) Math.floor(y);
            int cz = (int) Math.floor(z);
            int radius = Math.max(4, maxDistance);
            int minY = cy - 3;
            int sizeY = 8;
            NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(
                    cx - radius, minY, cz - radius, radius * 2 + 1, sizeY, radius * 2 + 1);
            for (int yy = minY; yy < minY + sizeY; yy++) {
                for (int zz = cz - radius; zz <= cz + radius; zz++) {
                    for (int xx = cx - radius; xx <= cx + radius; xx++) {
                        builder.set(
                                xx,
                                yy,
                                zz,
                                yy < cy ? NavBlockKind.SOLID : NavBlockKind.PASSABLE,
                                yy == cy - 1 ? "minecraft:stone" : null);
                    }
                }
            }
            return new NavSnapshot(
                    builder.build(),
                    new NavPlayerState(x, y, z, 0.0F, 0.0F, onGround, cx, cy, cz));
        }

        @Override
        public NavPlayerState playerState() {
            return new NavPlayerState(
                    x, y, z, 0.0F, 0.0F, onGround,
                    (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        }

        @Override
        public String cancellationReason() {
            return cancellationReason(true);
        }

        @Override
        public String cancellationReason(boolean allowWater) {
            if (dead) {
                return "dead";
            }
            if (screenOpen) {
                return "screen_open";
            }
            if (ownerInput) {
                return "owner_input";
            }
            if (inLava) {
                return "lava";
            }
            if (inWater && !allowWater) {
                return "water";
            }
            return null;
        }

        @Override
        public dev.silian.client.nav.NavPlayer navPlayer() {
            return new ClientNavPlayer(
                    x, y, z, onGround, inWater, inLava, false, dead, screenOpen);
        }

        @Override
        public void applyInput(float forward, float left, boolean jumping) {
            // The service never applies input itself.
        }

        @Override
        public void lookToward(double x, double y, double z) {}

        @Override
        public void clearInput() {}

        @Override
        public boolean targetPresent(TreeTarget target) {
            return false;
        }
    }
}
