package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavFollowerSettings;
import dev.silian.client.nav.NavGoal;
import dev.silian.client.nav.NavGoalBlock;
import dev.silian.client.nav.NavGoalNear;
import dev.silian.client.nav.NavMove;
import dev.silian.client.nav.NavPath;
import dev.silian.client.nav.NavPathNode;
import dev.silian.client.nav.NavPlayer;
import dev.silian.client.nav.NavResult;
import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavStatus;
import dev.silian.client.nav.NavWorld;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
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
 * M2b2 v2 engine tests. All worlds/planners/players are fakes: no Minecraft,
 * NeoForge or real client is started.
 */
final class NavigationV2EngineTest {
    private static final NavPoint POINT = new NavPoint(0, 64, 3);

    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void plansThenFollowsAndArrives() throws Exception {
        FakeBody body = new FakeBody();
        NavPath path = walkPath(3);
        FakePlanner planner = new FakePlanner(NavResult.found(path, 5, 2L));
        NavigationV2Engine engine = engine(body, planner);

        NavigationStatus planning =
                engine.start("point", 16, POINT, false, "corr", config(false, 2));
        assertEquals(NavigationStatus.PLANNING, planning.state());
        assertEquals(NavigationStatus.ENGINE_V2, planning.engine());
        assertEquals(0, planning.pathNodes());
        assertNull(planning.blockedReason());

        engine.onClientTick();
        NavigationStatus navigating = engine.status();
        assertEquals(NavigationStatus.NAVIGATING, navigating.state());
        assertEquals(NavigationStatus.ENGINE_V2, navigating.engine());
        assertEquals(path.size(), navigating.pathNodes());
        assertEquals(path.totalCost(), navigating.pathCost(), 1.0e-9);
        assertEquals(0, navigating.replans());
        assertNull(navigating.blockedReason());
        assertNotNull(navigating.target());
        assertEquals("point", navigating.target().kind());
        assertNotNull(navigating.waypoint());
        assertEquals(1, navigating.waypoint().index());
        assertEquals(1, planner.calls);
        assertEquals(NavigationConfig.V2_MAX_PATH, planner.lastSettings.maxPath(),
                "toNavSettings must raise the v2 dense-path budget to 512");

        double z = 0.5;
        for (int tick = 0; tick < 60 && engine.isActive(); tick++) {
            engine.onClientTick();
            engine.onMovementInput();
            z = Math.min(3.5, z + 0.2);
            body.state = stateAt(0.5, 64.0, z);
            now.incrementAndGet();
        }

        NavigationStatus arrived = engine.status();
        assertEquals(NavigationStatus.ARRIVED, arrived.state());
        assertEquals(NavigationStatus.ENGINE_V2, arrived.engine());
        assertEquals(path.size(), arrived.pathNodes());
        assertNull(arrived.error());
        assertNull(arrived.blockedReason());
        assertTrue(body.clears > 0, "arrival must release navigation-owned input");
        assertTrue(body.inputs.stream().anyMatch(input -> input.forward() > 0.5F));
    }

    @Test
    void facesTheWaypointSoTheNextProjectionIsForward() throws Exception {
        FakeBody body = new FakeBody();
        // The route runs to -z while the player faces +z (yaw 0): the current
        // waypoint starts directly behind the body.
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(0, 64, -1, NavMove.WALK, 4.633));
        NavigationV2Engine engine = engine(body, new FakePlanner(
                NavResult.found(path, 1, 1L)));

        engine.start("point", 16, new NavPoint(0, 64, -1), false, "corr",
                config(false, 0));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertTrue(body.looks.isEmpty(),
                "beginFollowing must not turn before a movement tick");

        engine.onClientTick();
        assertEquals(1, body.looks.size());
        Look look = body.looks.get(0);
        assertEquals(0.5, look.x(), 1.0e-9);
        assertEquals(64.0 + NavigationMovement.WAYPOINT_LOOK_HEIGHT, look.y(), 1.0e-9);
        assertEquals(-0.5, look.z(), 1.0e-9);

        // Pre-fix, yaw stayed at 0 and this world direction projected to
        // forward=-1, i.e. the back key. The tick look rotates the body, so the
        // pending direction projects forward once the turn passes 90 degrees.
        engine.onMovementInput();
        float forward = lastInput(body).forward();
        int ticks = 0;
        while (forward <= 0.5F && ticks++ < 30) {
            engine.onClientTick();
            engine.onMovementInput();
            now.incrementAndGet();
            forward = lastInput(body).forward();
        }
        assertTrue(forward > 0.5F, "turned yaw must project the waypoint ahead");
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertTrue(body.looks.size() > 1, "each moving tick faces the current waypoint");

        Look lastLook = body.looks.get(body.looks.size() - 1);
        assertEquals(0.5, lastLook.x(), 1.0e-9);
        assertEquals(-0.5, lastLook.z(), 1.0e-9);
        double dx = lastLook.x() - body.state.x();
        double dz = lastLook.z() - body.state.z();
        assertTrue(NavigationMovement.project(dx, dz, body.state.yaw()).forward() > 0.5F,
                "looking at the waypoint must make project() report forward > 0");
    }

    @Test
    void failedWaypointLookDoesNotFailNavigation() throws Exception {
        FakeBody body = new FakeBody();
        body.lookFailure = true;
        NavigationV2Engine engine = engine(body, new FakePlanner(
                NavResult.found(walkPath(3), 1, 1L)));

        engine.start("point", 16, POINT, false, "corr", config(false, 0));
        engine.onClientTick();
        engine.onClientTick();
        engine.onMovementInput();

        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertEquals(1, body.looks.size(),
                "the engine must still attempt the cosmetic turn");
        assertTrue(lastInput(body).forward() > 0.0F,
                "a failed turn must not change movement");
    }

    private static Input lastInput(FakeBody body) {
        return body.inputs.get(body.inputs.size() - 1);
    }

    @Test
    void homeOverrideIsForwardedToTheClientWorldGuard() throws Exception {
        NavPath path = NavPath.of(new NavPathNode(0, 64, 0, null, 0.0));
        for (boolean override : new boolean[] {false, true}) {
            FakeBody body = new FakeBody();
            body.snapshot = new NavSnapshot(
                    NavTestWorld.flat(12),
                    NavTestWorld.player(0, 64, 0),
                    NavHomeAnchor.bed(3, 64, 0));
            ProtectionCapturingPlanner planner =
                    new ProtectionCapturingPlanner(NavResult.found(path, 1, 1L));
            NavigationV2Engine engine = engine(body, planner);

            engine.start(
                    "point",
                    16,
                    new NavPoint(2, 64, 0),
                    false,
                    "corr",
                    config(false, 0),
                    override);

            assertNotNull(planner.protectedNearHome);
            assertEquals(
                    !override,
                    planner.protectedNearHome,
                    "explicit task override must bypass only the home-radius layer");
        }
    }

    @Test
    void exactPointUsesGoalBlockAndNonExactUsesGoalNear() throws Exception {
        FakePlanner exactPlanner = new FakePlanner(NavResult.found(walkPath(3), 1, 1L));
        FakeBody exactBody = new FakeBody();
        NavigationV2Engine exactEngine = engine(exactBody, exactPlanner);
        exactEngine.start("point", 16, POINT, true, "corr", config(false, 0));
        assertInstanceOf(NavGoalBlock.class, exactPlanner.lastGoal);

        FakePlanner nearPlanner = new FakePlanner(NavResult.found(walkPath(3), 1, 1L));
        FakeBody nearBody = new FakeBody();
        NavigationV2Engine nearEngine = engine(nearBody, nearPlanner);
        nearEngine.start("point", 16, POINT, false, "corr", config(false, 0));
        NavGoal goal = nearPlanner.lastGoal;
        assertInstanceOf(NavGoalNear.class, goal);
        assertEquals(1, ((NavGoalNear) goal).radius());
    }

    @Test
    void treeGoalResolvesTheV1TargetAndArrivesAtItsStand() throws Exception {
        FakeBody body = new FakeBody();
        body.snapshot = treeSnapshot();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(4), 5, 1L));
        NavigationV2Engine engine = engine(body, planner);

        NavigationStatus planning =
                engine.start("tree", 16, null, false, "corr", config(false, 2));
        assertEquals(NavigationStatus.PLANNING, planning.state());
        assertEquals(NavigationStatus.ENGINE_V2, planning.engine());

        engine.onClientTick();
        NavigationStatus navigating = engine.status();
        assertEquals(NavigationStatus.NAVIGATING, navigating.state());
        assertEquals(NavigationStatus.ENGINE_V2, navigating.engine());
        TreeTarget target = navigating.target();
        assertNotNull(target);
        assertEquals("tree", target.kind());
        assertEquals(0, target.trunkX());
        assertEquals(64, target.trunkY());
        assertEquals(5, target.trunkZ());
        assertEquals(0, target.standX());
        assertEquals(64, target.standY());
        assertEquals(4, target.standZ());
        assertEquals("minecraft:oak_log", target.blockId());
        assertEquals(5, navigating.pathNodes());

        NavGoal goal = planner.lastGoal;
        assertInstanceOf(NavGoalNear.class, goal);
        NavGoalNear standGoal = (NavGoalNear) goal;
        assertEquals(target.standX(), standGoal.x());
        assertEquals(target.standY(), standGoal.y());
        assertEquals(target.standZ(), standGoal.z());
        assertEquals(TreeGoalResolver.STAND_GOAL_RADIUS, standGoal.radius());

        double z = 0.5;
        for (int tick = 0; tick < 40 && engine.isActive(); tick++) {
            engine.onClientTick();
            engine.onMovementInput();
            z = Math.min(4.5, z + 0.2);
            body.state = stateAt(0.5, 64.0, z);
            now.incrementAndGet();
        }
        assertEquals(NavigationStatus.ARRIVED, engine.status().state());
        assertNull(engine.status().error());
        assertTrue(body.clears > 0);
    }

    @Test
    void treeWithoutAnyCandidateFailsClosed() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(3), 1, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("tree", 16, null, false, "corr", config(false, 2));
        engine.onClientTick();

        NavigationStatus failed = engine.status();
        assertEquals(NavigationStatus.LANDMARK_NOT_FOUND, failed.state());
        assertEquals("no_tree_in_range", failed.error());
        assertEquals("no_tree_in_range", failed.blockedReason());
        assertEquals(NavigationStatus.ENGINE_V2, failed.engine());
        assertNull(failed.target());
        assertEquals(0, planner.calls, "tree resolution must fail before A*");
        assertTrue(body.clears > 0);
    }

    @Test
    void treeWithoutStandableSideFailsClosed() throws Exception {
        FakeBody body = new FakeBody();
        body.snapshot = treeWithoutStandSnapshot();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(3), 1, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("tree", 16, null, false, "corr", config(false, 2));
        engine.onClientTick();

        assertEquals(NavigationStatus.LANDMARK_NOT_FOUND, engine.status().state());
        assertEquals("no_standable_side", engine.status().error());
        assertNull(engine.status().target());
        assertEquals(0, planner.calls);
    }

    @Test
    void unloadedTreeSnapshotFailsClosed() throws Exception {
        FakeBody body = new FakeBody();
        body.snapshot = unloadedSnapshot();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(3), 1, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("tree", 16, null, false, "corr", config(false, 2));
        engine.onClientTick();

        assertEquals(NavigationStatus.LANDMARK_NOT_FOUND, engine.status().state());
        assertEquals("no_tree_in_range", engine.status().error());
        assertEquals(0, planner.calls);
    }

    @Test
    void treeSearchFailureMapsToTheExistingNoPathVocabulary() throws Exception {
        FakeBody body = new FakeBody();
        body.snapshot = treeSnapshot();
        FakePlanner planner = new FakePlanner(NavResult.failure(NavStatus.NO_PATH, 1, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("tree", 16, null, false, "corr", config(false, 0));
        engine.onClientTick();

        assertEquals(NavigationStatus.NO_PATH, engine.status().state());
        assertEquals("unreachable", engine.status().error());
        assertEquals(NavigationStatus.ENGINE_V2, engine.status().engine());
        assertNull(engine.status().target());
        assertEquals(1, planner.calls);
    }

    @Test
    void treeReplanReusesTheResolvedTreeTarget() throws Exception {
        FakeBody body = new FakeBody();
        body.snapshot = treeSnapshot();
        FakePlanner planner = new FakePlanner(
                NavResult.found(walkPath(4), 3, 1L),
                NavResult.found(walkPath(4), 3, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("tree", 16, null, false, "corr", config(false, 1));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        TreeTarget first = engine.status().target();
        assertNotNull(first);

        // The replan snapshot has no tree at all. Reusing the resolved target
        // (instead of re-running the landmark parse) is what keeps this replan
        // on the same stand and in the v2 engine.
        body.snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(12), NavTestWorld.player(0, 64, 0));
        tickStationary(engine, NavigationController.STUCK_TICKS + 1);
        assertEquals(NavigationStatus.PLANNING, engine.status().state());
        assertEquals(1, engine.status().replans());
        assertEquals("stuck_replan", engine.status().blockedReason());

        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertEquals(NavigationStatus.ENGINE_V2, engine.status().engine());
        assertEquals(1, engine.status().replans());
        assertEquals(2, planner.calls);
        assertEquals(first, engine.status().target());
    }

    @Test
    void treeStopAbortsLikePoint() throws Exception {
        FakeBody body = new FakeBody();
        body.snapshot = treeSnapshot();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(4), 1, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("tree", 16, null, false, "corr", config(false, 2));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        engine.stop();

        assertEquals(NavigationStatus.CANCELLED, engine.status().state());
        assertEquals("stop_requested", engine.status().error());
        assertFalse(engine.isActive());
        assertTrue(body.clears > 0);
    }

    @Test
    void treeTargetLostEndsNavigation() throws Exception {
        FakeBody body = new FakeBody();
        body.snapshot = treeSnapshot();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(4), 1, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("tree", 16, null, false, "corr", config(false, 2));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        body.targetPresent = false;
        for (int tick = 0; tick < NavigationV2Engine.TREE_TARGET_CHECK_TICKS; tick++) {
            engine.onClientTick();
        }

        assertEquals(NavigationStatus.TARGET_LOST, engine.status().state());
        assertEquals("target_block_missing", engine.status().error());
        assertFalse(engine.isActive());
    }

    @Test
    void terminalSearchStatusesMapToExistingTopLevelStates() throws Exception {
        NavStatus[] statuses = {
            NavStatus.NO_PATH,
            NavStatus.MAX_NODES,
            NavStatus.PATH_TOO_LONG,
            NavStatus.TIMEOUT,
            NavStatus.INVALID_START,
            NavStatus.INVALID_GOAL
        };
        for (NavStatus status : statuses) {
            FakeBody body = new FakeBody();
            FakePlanner planner = new FakePlanner(NavResult.failure(status, 3, 1L));
            NavigationV2Engine engine = engine(body, planner);
            engine.start("point", 16, POINT, false, "corr", config(false, 0));
            engine.onClientTick();

            NavigationV2Engine.Failure expected = NavigationV2Engine.failureFor(status);
            NavigationStatus result = engine.status();
            assertEquals(expected.state(), result.state(), status.name());
            assertEquals(expected.error(), result.error(), status.name());
            assertEquals(expected.error(), result.blockedReason(), status.name());
            assertNull(result.target());
            assertTrue(body.clears > 0);
        }
    }

    @Test
    void foundButEmptyPathIsNoPath() throws Exception {
        FakePlanner planner = new FakePlanner(NavResult.found(NavPath.empty(), 1, 1L));
        NavigationV2Engine engine = engine(new FakeBody(), planner);
        engine.start("point", 16, POINT, false, "corr", config(false, 0));
        engine.onClientTick();

        assertEquals(NavigationStatus.NO_PATH, engine.status().state());
        assertEquals("empty_path", engine.status().error());
        assertEquals("empty_path", engine.status().blockedReason());
    }

    @Test
    void singleNodePathArrivesImmediately() throws Exception {
        NavPath path = NavPath.of(new NavPathNode(0, 64, 0, null, 0.0));
        FakePlanner planner = new FakePlanner(NavResult.found(path, 1, 1L));
        NavigationV2Engine engine = engine(new FakeBody(), planner);
        engine.start("point", 16, new NavPoint(0, 64, 0), false, "corr", config(false, 0));
        engine.onClientTick();

        assertEquals(NavigationStatus.ARRIVED, engine.status().state());
        assertEquals(1, engine.status().pathNodes());
        assertNull(engine.status().error());
    }

    @Test
    void planningRunsOnTheWorkerNotOnTheClientTick() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(2), 2, 1L));
        QueueExecutor worker = new QueueExecutor();
        NavigationV2Engine engine = new NavigationV2Engine(
                body, worker, now::get, NavigationDiagnostics.NONE, planner);

        engine.start("point", 16, POINT, false, "corr", config(false, 0));
        assertEquals(NavigationStatus.PLANNING, engine.status().state());
        assertEquals(0, planner.calls, "A* must never run on the client thread");

        engine.onClientTick();
        assertEquals(NavigationStatus.PLANNING, engine.status().state());
        assertEquals(0, planner.calls);

        worker.runAll();
        assertEquals(1, planner.calls);
        assertEquals(NavigationStatus.PLANNING, engine.status().state(),
                "the plan result is only consumed by a client tick");

        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
    }

    @Test
    void planningTimeoutCancelsThePendingWorkerTask() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(2), 1, 1L));
        QueueExecutor worker = new QueueExecutor();
        NavigationV2Engine engine = new NavigationV2Engine(
                body, worker, now::get, NavigationDiagnostics.NONE, planner);

        engine.start("point", 16, POINT, false, "corr", config(false, 0));
        now.addAndGet(NavigationController.PLANNING_TIMEOUT_MS + 1L);
        engine.onClientTick();

        assertEquals(NavigationStatus.TIMEOUT, engine.status().state());
        assertEquals("planning_timeout", engine.status().error());
        assertEquals("planning_timeout", engine.status().blockedReason());
        worker.runAll();
        assertEquals(0, planner.calls, "a cancelled FutureTask must not run the search");
        engine.onClientTick();
        assertEquals(NavigationStatus.TIMEOUT, engine.status().state());
        assertTrue(body.clears > 0);
    }

    @Test
    void stuckReplansAreBoundedThenReported() throws Exception {
        FakeBody body = new FakeBody();
        NavPath path = walkPath(4);
        FakePlanner planner = new FakePlanner(NavResult.found(path, 3, 1L));
        NavigationV2Engine engine = engine(body, planner);
        engine.start("point", 16, POINT, false, "corr", config(false, 1));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());

        tickStationary(engine, NavigationController.STUCK_TICKS + 1);
        NavigationStatus replanning = engine.status();
        assertEquals(NavigationStatus.PLANNING, replanning.state());
        assertEquals("stuck_replan", replanning.error());
        assertEquals("stuck_replan", replanning.blockedReason());
        assertEquals(1, replanning.replans());
        assertEquals(0, replanning.pathNodes());

        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertEquals(1, engine.status().replans());

        tickStationary(engine, NavigationController.STUCK_TICKS + 1);
        NavigationStatus stuck = engine.status();
        assertEquals(NavigationStatus.STUCK, stuck.state());
        assertEquals("no_progress_after_replans", stuck.error());
        assertEquals("no_progress_after_replans", stuck.blockedReason());
        assertEquals(1, stuck.replans());
        assertEquals(2, planner.calls, "one original plan plus one bounded replan");
    }

    @Test
    void offPathReplansAreBoundedThenReported() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(4), 1, 1L));
        NavigationV2Engine engine = engine(body, planner);
        engine.start("point", 16, POINT, false, "corr", config(false, 0));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());

        body.state = stateAt(0.5, 64.0, 40.5);
        engine.onClientTick();
        assertEquals(NavigationStatus.OFF_PATH, engine.status().state());
        assertEquals("waypoint_too_far", engine.status().error());
        assertEquals("waypoint_too_far", engine.status().blockedReason());

        FakeBody secondBody = new FakeBody();
        FakePlanner secondPlanner = new FakePlanner(NavResult.found(walkPath(4), 1, 1L));
        NavigationV2Engine second = engine(secondBody, secondPlanner);
        second.start("point", 16, POINT, false, "corr", config(false, 1));
        second.onClientTick();
        secondBody.state = stateAt(0.5, 64.0, 40.5);
        second.onClientTick();
        assertEquals(NavigationStatus.PLANNING, second.status().state());
        assertEquals("off_path_replan", second.status().error());
        assertEquals(1, second.status().replans());
    }

    @Test
    void waterIsAllowedOnlyWhenTheV2ConfigAllowsIt() throws Exception {
        FakeBody body = new FakeBody();
        body.state = stateAt(0.5, 63.0, 0.5);
        body.inWater = true;
        FakePlanner planner = new FakePlanner(NavResult.found(swimPath(), 1, 1L));
        NavigationV2Engine engine = engine(body, planner);

        NavigationConfig allowWater = config(true, 0);
        engine.start("point", 16, new NavPoint(0, 63, 1), false, "corr", allowWater);
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state(),
                "v2 + allow_water must keep navigating while swimming");

        body.inLava = true;
        engine.onClientTick();
        assertEquals(NavigationStatus.DANGEROUS_TERRAIN, engine.status().state());
        assertEquals("lava", engine.status().error(),
                "lava stays terminal even with allow_water=true");

        FakeBody forbidden = new FakeBody();
        forbidden.state = stateAt(0.5, 63.0, 0.5);
        forbidden.inWater = true;
        NavigationV2Engine noWater = engine(forbidden, new FakePlanner(
                NavResult.found(swimPath(), 1, 1L)));
        ClientException denied = assertThrows(
                ClientException.class,
                () -> noWater.start("point", 16, new NavPoint(0, 63, 1), false, "corr",
                        config(false, 0)));
        assertEquals("dangerous_terrain", denied.code());

        FakeBody midRun = new FakeBody();
        NavigationV2Engine midRunEngine = engine(midRun, new FakePlanner(
                NavResult.found(swimPath(), 1, 1L)));
        midRunEngine.start("point", 16, new NavPoint(0, 63, 1), false, "corr",
                config(false, 0));
        midRunEngine.onClientTick();
        midRun.state = stateAt(0.5, 63.0, 0.5);
        midRun.inWater = true;
        midRunEngine.onClientTick();
        assertEquals(NavigationStatus.DANGEROUS_TERRAIN, midRunEngine.status().state());
        assertEquals("water", midRunEngine.status().error());
    }

    @Test
    void deadPlayerAndOpenScreenCancelWithoutMoving() throws Exception {
        FakeBody deadBody = new FakeBody();
        NavigationV2Engine deadEngine = engine(deadBody, new FakePlanner(
                NavResult.found(walkPath(3), 1, 1L)));
        deadEngine.start("point", 16, POINT, false, "corr", config(false, 0));
        deadEngine.onClientTick();
        deadBody.playerDead = true;
        deadEngine.onClientTick();
        assertEquals(NavigationStatus.CANCELLED, deadEngine.status().state());
        assertEquals("cancelled", deadEngine.status().error());
        assertTrue(deadBody.clears > 0);

        FakeBody screenBody = new FakeBody();
        NavigationV2Engine screenEngine = engine(screenBody, new FakePlanner(
                NavResult.found(walkPath(3), 1, 1L)));
        screenEngine.start("point", 16, POINT, false, "corr", config(false, 0));
        screenEngine.onClientTick();
        screenBody.screenOpen = true;
        screenEngine.onClientTick();
        assertEquals(NavigationStatus.CANCELLED, screenEngine.status().state());
        assertEquals("cancelled", screenEngine.status().error());
        assertTrue(screenBody.clears > 0);
    }

    @Test
    void stopAndDisconnectCancelAndReleaseInput() throws Exception {
        FakeBody stopBody = new FakeBody();
        NavigationV2Engine stopEngine = engine(stopBody, new FakePlanner(
                NavResult.found(walkPath(3), 1, 1L)));
        stopEngine.start("point", 16, POINT, false, "corr", config(false, 0));
        stopEngine.onClientTick();
        stopEngine.onMovementInput();
        int clears = stopBody.clears;
        stopEngine.stop();

        assertEquals(NavigationStatus.CANCELLED, stopEngine.status().state());
        assertEquals("stop_requested", stopEngine.status().error());
        assertTrue(stopBody.clears > clears);
        assertFalse(stopEngine.isActive());

        FakeBody disconnectBody = new FakeBody();
        NavigationV2Engine disconnectEngine = engine(disconnectBody, new FakePlanner(
                NavResult.found(walkPath(3), 1, 1L)));
        disconnectEngine.start("point", 16, POINT, false, "corr", config(false, 0));
        disconnectEngine.onClientTick();
        disconnectEngine.disconnect();
        assertEquals(NavigationStatus.DISCONNECTED, disconnectEngine.status().state());
        assertEquals("connection_lost", disconnectEngine.status().error());
        assertTrue(disconnectBody.clears > 0);
    }

    @Test
    void staleWorkerResultAfterStopIsDiscarded() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(3), 1, 1L));
        QueueExecutor worker = new QueueExecutor();
        NavigationV2Engine engine = new NavigationV2Engine(
                body, worker, now::get, NavigationDiagnostics.NONE, planner);
        engine.start("point", 16, POINT, false, "corr", config(false, 0));
        worker.runAll();
        engine.stop();
        engine.onClientTick();
        assertEquals(NavigationStatus.CANCELLED, engine.status().state());

        engine.start("point", 16, POINT, false, "corr2", config(false, 0));
        engine.onClientTick();
        worker.runAll();
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertEquals(2, planner.calls);
    }

    @Test
    void followerDrivesJumpFallSwimAndParkourInputs() throws Exception {
        // JUMP_UP: jump is pressed at the launch cell.
        FakeBody jumpBody = new FakeBody();
        NavigationV2Engine jumpEngine = engine(jumpBody, new FakePlanner(NavResult.found(
                NavPath.of(
                        new NavPathNode(0, 64, 0, null, 0.0),
                        new NavPathNode(0, 65, 1, NavMove.JUMP_UP, 4.0)),
                1, 1L)));
        jumpEngine.start("point", 16, new NavPoint(0, 65, 1), false, "corr", config(false, 0));
        jumpEngine.onClientTick();
        jumpEngine.onClientTick();
        jumpEngine.onMovementInput();
        assertTrue(jumpBody.inputs.get(jumpBody.inputs.size() - 1).jumping());

        // FALL_1: walk off the ledge, never jump.
        FakeBody fallBody = new FakeBody();
        NavigationV2Engine fallEngine = engine(fallBody, new FakePlanner(NavResult.found(
                NavPath.of(
                        new NavPathNode(0, 64, 0, null, 0.0),
                        new NavPathNode(0, 63, 1, NavMove.FALL_1, 5.6)),
                1, 1L)));
        fallEngine.start("point", 16, new NavPoint(0, 63, 1), false, "corr", config(false, 0));
        fallEngine.onClientTick();
        fallEngine.onClientTick();
        fallEngine.onMovementInput();
        Input fallInput = fallBody.inputs.get(fallBody.inputs.size() - 1);
        assertFalse(fallInput.jumping());
        assertTrue(fallInput.forward() > 0.5F);

        // SWIM_UP: in water below the target level, jump rises.
        FakeBody swimBody = new FakeBody();
        swimBody.state = stateAt(0.5, 63.0, 0.5);
        swimBody.inWater = true;
        NavigationV2Engine swimEngine = engine(swimBody, new FakePlanner(NavResult.found(
                NavPath.of(
                        new NavPathNode(0, 63, 0, null, 0.0),
                        new NavPathNode(0, 64, 1, NavMove.SWIM_UP, 7.0)),
                1, 1L)));
        swimEngine.start("point", 16, new NavPoint(0, 64, 1), false, "corr", config(true, 0));
        swimEngine.onClientTick();
        swimEngine.onClientTick();
        swimEngine.onMovementInput();
        assertTrue(swimBody.inputs.get(swimBody.inputs.size() - 1).jumping());

        // PARKOUR_1: sprint always; jump only after leaving the launch centre.
        FakeBody parkourBody = new FakeBody();
        NavigationV2Engine parkourEngine = engine(parkourBody, new FakePlanner(NavResult.found(
                NavPath.of(
                        new NavPathNode(0, 64, 0, null, 0.0),
                        new NavPathNode(0, 64, 2, NavMove.PARKOUR_1, 12.0)),
                1, 1L)));
        parkourEngine.start("point", 16, new NavPoint(0, 64, 2), false, "corr", config(false, 0));
        parkourEngine.onClientTick();
        parkourEngine.onClientTick();
        parkourEngine.onMovementInput();
        Input launch = parkourBody.inputs.get(parkourBody.inputs.size() - 1);
        assertTrue(launch.sprint());
        assertFalse(launch.jumping());
        parkourBody.state = stateAt(0.5, 64.0, 0.85);
        parkourEngine.onClientTick();
        parkourEngine.onMovementInput();
        Input takeoff = parkourBody.inputs.get(parkourBody.inputs.size() - 1);
        assertTrue(takeoff.sprint());
        assertTrue(takeoff.jumping());
    }

    @Test
    void jumpBudgetIsRaisedForThePlannedRouteAndHardCapped() {
        NavSettings settings = NavigationConfig.acceptance().toNavSettings();

        assertEquals(
                NavFollowerSettings.DEFAULT_JUMP_BUDGET,
                NavigationV2Engine.followerSettings(settings, jumps(2)).jumpBudget());
        assertEquals(
                22,
                NavigationV2Engine.followerSettings(settings, jumps(20)).jumpBudget());
        assertEquals(
                NavigationV2Engine.MAX_JUMP_BUDGET,
                NavigationV2Engine.followerSettings(settings, jumps(100)).jumpBudget());
        assertTrue(NavigationV2Engine.followerSettings(settings, jumps(2)).sprintEnabled());
        assertFalse(NavigationV2Engine.followerSettings(
                        NavigationConfig.safe().toNavSettings().withAllowSprint(false), jumps(2))
                .sprintEnabled());

        assertEquals(
                NavigationStatus.STUCK,
                NavigationV2Engine.terminalReplanState(
                        dev.silian.client.nav.NavPathFollower.REASON_JUMP_BUDGET));
        assertEquals(
                "jump_budget_exhausted",
                NavigationV2Engine.terminalReplanError(
                        dev.silian.client.nav.NavPathFollower.REASON_JUMP_BUDGET));
        assertEquals(
                "jump_budget_replan",
                NavigationV2Engine.replanCode(
                        dev.silian.client.nav.NavPathFollower.REASON_JUMP_BUDGET));
    }

    @Test
    void invalidStartRequestsAreRejectedBeforePlanning() {
        NavigationV2Engine engine = engine(new FakeBody(), new FakePlanner(
                NavResult.found(walkPath(2), 1, 1L)));

        ClientException wrongKind = assertThrows(
                ClientException.class,
                () -> engine.start("mine", 16, POINT, false, "corr", config(false, 0)));
        assertEquals("invalid_navigation_kind", wrongKind.code());

        ClientException badPoint = assertThrows(
                ClientException.class,
                () -> engine.start("point", 16, null, false, "corr", config(false, 0)));
        assertEquals("invalid_point", badPoint.code());

        ClientException badDistance = assertThrows(
                ClientException.class,
                () -> engine.start("point", 99, POINT, false, "corr", config(false, 0)));
        assertEquals("invalid_max_distance", badDistance.code());
    }

    @Test
    void statusJsonCarriesV2Telemetry() throws Exception {
        NavPath path = walkPath(3);
        NavigationV2Engine engine = engine(new FakeBody(), new FakePlanner(
                NavResult.found(path, 5, 2L)));
        engine.start("point", 16, POINT, false, "corr", config(false, 0));
        engine.onClientTick();

        com.google.gson.JsonObject json = engine.status().toJson();
        assertEquals("v2", json.get("engine").getAsString());
        assertEquals(path.size(), json.get("path_nodes").getAsInt());
        assertEquals(path.totalCost(), json.get("path_cost").getAsDouble(), 1.0e-9);
        assertEquals(0, json.get("replans").getAsInt());
        assertTrue(json.has("plan_ms"));
        assertTrue(json.get("blocked_reason").isJsonNull());
    }

    @Test
    void bottomSlabStairAndCarpetStartsUseTheSupportedStartTolerance() throws Exception {
        assertSupportedStartAccepted("minecraft:oak_slab", 64.5);
        assertSupportedStartAccepted("minecraft:oak_stairs", 64.5);
        assertSupportedStartAccepted("minecraft:white_carpet", 64.0625);
    }

    private void assertSupportedStartAccepted(String blockId, double feetY) throws Exception {
        FakeBody body = new FakeBody();
        body.snapshot = snapshotWithFoot(NavBlockKind.OBSTACLE, blockId, feetY, true);
        NavigationV2Engine engine = new NavigationV2Engine(
                body, Runnable::run, now::get, NavigationDiagnostics.NONE, NavV2PathPlanner.aStar());
        engine.start("point", 16, new NavPoint(0, 64, 3), false, "corr", config(false, 0));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state(), blockId);
        assertTrue(engine.status().pathNodes() > 1, blockId);
        assertNull(engine.status().error(), blockId);
    }

    @Test
    void supportedStartFlagIsPassedToThePlannerForPartialFeetOnly() throws Exception {
        FakeBody partial = new FakeBody();
        partial.snapshot = snapshotWithFoot(
                NavBlockKind.OBSTACLE, "minecraft:oak_slab", 64.5, true);
        FakePlanner partialPlanner = new FakePlanner(NavResult.found(walkPath(3), 1, 1L));
        NavigationV2Engine partialEngine = engine(partial, partialPlanner);
        partialEngine.start("point", 16, POINT, false, "corr", config(false, 0));
        assertTrue(partialPlanner.lastAllowSupportedStart);
        assertEquals(64, partialPlanner.lastStartY);

        FakeBody plain = new FakeBody();
        FakePlanner plainPlanner = new FakePlanner(NavResult.found(walkPath(3), 1, 1L));
        NavigationV2Engine plainEngine = engine(plain, plainPlanner);
        plainEngine.start("point", 16, POINT, false, "corr", config(false, 0));
        assertFalse(plainPlanner.lastAllowSupportedStart);
    }

    @Test
    void edgeSupportStartIsAcceptedButEmbeddedFullSolidIsNot() throws Exception {
        FakeBody edgeBody = new FakeBody();
        NavWorldSnapshot.Builder edgeBuilder = NavTestWorld.flatBuilder(12);
        edgeBuilder.set(0, 63, 0, NavBlockKind.AIR, null);
        edgeBody.snapshot = NavTestWorld.snapshot(
                edgeBuilder.build(),
                new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0));
        NavigationV2Engine edgeEngine = new NavigationV2Engine(
                edgeBody, Runnable::run, now::get, NavigationDiagnostics.NONE,
                NavV2PathPlanner.aStar());
        edgeEngine.start("point", 16, new NavPoint(0, 64, 3), false, "corr", config(false, 0));
        edgeEngine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, edgeEngine.status().state());
        assertNull(edgeEngine.status().error());

        FakeBody embeddedBody = new FakeBody();
        embeddedBody.snapshot = snapshotWithFoot(
                NavBlockKind.SOLID, "minecraft:stone", 64.0, true);
        NavigationV2Engine embeddedEngine = new NavigationV2Engine(
                embeddedBody, Runnable::run, now::get, NavigationDiagnostics.NONE,
                NavV2PathPlanner.aStar());
        embeddedEngine.start("point", 16, new NavPoint(0, 64, 3), false, "corr", config(false, 0));
        embeddedEngine.onClientTick();
        assertEquals(NavigationStatus.NO_PATH, embeddedEngine.status().state());
        assertEquals("invalid_start", embeddedEngine.status().error());
        assertEquals("invalid_start", embeddedEngine.status().blockedReason());
    }

    @Test
    void blockedWaterStartIsStillRejectedAndLavaStaysTerminal() throws Exception {
        FakeBody waterBody = new FakeBody();
        waterBody.inWater = true;
        NavWorldSnapshot.Builder waterBuilder = NavTestWorld.flatBuilder(12);
        waterBuilder.set(0, 64, 0, NavBlockKind.WATER, "minecraft:water");
        waterBuilder.set(0, 65, 0, NavBlockKind.SOLID, "minecraft:stone");
        waterBody.snapshot = NavTestWorld.snapshot(
                waterBuilder.build(),
                new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, false, 0, 64, 0));
        NavigationV2Engine waterEngine = new NavigationV2Engine(
                waterBody, Runnable::run, now::get, NavigationDiagnostics.NONE,
                NavV2PathPlanner.aStar());
        waterEngine.start("point", 16, new NavPoint(0, 64, 3), false, "corr", config(true, 0));
        waterEngine.onClientTick();
        assertEquals(NavigationStatus.NO_PATH, waterEngine.status().state());
        assertEquals("invalid_start", waterEngine.status().error());

        FakeBody lavaBody = new FakeBody();
        lavaBody.inLava = true;
        NavigationV2Engine lavaEngine = engine(lavaBody, new FakePlanner(
                NavResult.found(walkPath(2), 1, 1L)));
        ClientException lava = assertThrows(
                ClientException.class,
                () -> lavaEngine.start("point", 16, POINT, false, "corr", config(true, 0)));
        assertEquals("dangerous_terrain", lava.code());
    }

    @Test
    void arrivalDebounceRequiresTwoArrivalTicks() throws Exception {
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(0, 64, 1, NavMove.WALK, 4.633));
        FakeBody body = new FakeBody();
        NavigationV2Engine engine = engine(body, new FakePlanner(
                NavResult.found(path, 1, 1L)));
        engine.start("point", 16, new NavPoint(0, 64, 1), false, "corr", config(false, 0));

        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());

        body.state = stateAt(0.5, 64.0, 1.5);
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state(),
                "the arrival detection tick must not finish yet");
        engine.onClientTick();
        assertEquals(NavigationStatus.ARRIVED, engine.status().state(),
                "the second consecutive arrival observation is terminal");
        assertEquals(2, NavigationV2Engine.ARRIVAL_DEBOUNCE_TICKS);
    }

    @Test
    void ownerInputCancelsBeforeNavigationWritesInput() throws Exception {
        FakeBody body = new FakeBody();
        NavigationV2Engine engine = engine(body, new FakePlanner(
                NavResult.found(walkPath(3), 1, 1L)));
        engine.start("point", 16, POINT, false, "corr", config(false, 0));
        engine.onClientTick();
        engine.onClientTick();
        int writes = body.inputs.size();

        body.cancellation = "owner_input";
        engine.onMovementInput();

        assertEquals(NavigationStatus.CANCELLED, engine.status().state());
        assertEquals("owner_input", engine.status().error());
        assertEquals(writes, body.inputs.size(), "owner input must not be overwritten");
        assertTrue(body.clears > 0);
    }

    @Test
    void staleRunningPlanResultIsDiscardedAfterStopAndNewGeneration() throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            FakeBody body = new FakeBody();
            LatchedPlanner planner = new LatchedPlanner(
                    NavResult.found(walkPath(2), 1, 1L));
            NavigationV2Engine engine = new NavigationV2Engine(
                    body, worker, now::get, NavigationDiagnostics.NONE, planner);
            engine.start("point", 16, POINT, false, "corr", config(false, 0));
            assertTrue(planner.firstEntered.await(2, TimeUnit.SECONDS));
            engine.stop();
            assertEquals(NavigationStatus.CANCELLED, engine.status().state());

            engine.start("point", 16, POINT, false, "corr2", config(false, 0));
            planner.releaseFirst.countDown();
            assertTrue(planner.secondEntered.await(2, TimeUnit.SECONDS));
            worker.submit(() -> {}).get(2, TimeUnit.SECONDS);

            engine.onClientTick();
            assertEquals(NavigationStatus.NAVIGATING, engine.status().state(),
                    "the cancelled generation-1 result must not be applied");
            assertEquals(2, planner.calls.get());
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void jumpBudgetExhaustionIsTerminal() throws Exception {
        NavPath path = jumps(33);
        FakeBody body = new FakeBody();
        NavigationV2Engine engine = engine(body, new FakePlanner(
                NavResult.found(path, 1, 1L)));
        engine.start("point", 16, new NavPoint(0, 64, 3), false, "corr", config(false, 0));

        driveJumpPath(engine, body, path);

        NavigationStatus status = engine.status();
        assertEquals(NavigationStatus.STUCK, status.state());
        assertEquals("jump_budget_exhausted", status.error());
        assertEquals("jump_budget_exhausted", status.blockedReason());
        assertEquals(0, status.replans());
    }

    private void driveJumpPath(NavigationV2Engine engine, FakeBody body, NavPath path) {
        for (int index = 1; index < path.size() && engine.isActive(); index++) {
            NavPathNode launch = path.nodes().get(index - 1);
            body.state = stateAt(launch.x() + 0.5, launch.y(), launch.z() + 0.5);
            boolean jumped = false;
            for (int tick = 0; tick < 16 && engine.isActive() && !jumped; tick++) {
                engine.onClientTick();
                if (engine.isActive()) {
                    engine.onMovementInput();
                }
                now.incrementAndGet();
                jumped = lastInputJump(body);
            }
            if (!engine.isActive()) {
                return;
            }
            NavPathNode target = path.nodes().get(index);
            body.state = stateAt(target.x() + 0.5, target.y(), target.z() + 0.5);
        }
    }

    private static boolean lastInputJump(FakeBody body) {
        return !body.inputs.isEmpty()
                && body.inputs.get(body.inputs.size() - 1).jumping();
    }

    private static NavSnapshot snapshotWithFoot(
            NavBlockKind kind, String blockId, double feetY, boolean onGround) {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(0, 64, 0, kind, blockId);
        return NavTestWorld.snapshot(
                builder.build(),
                new NavPlayerState(0.5, feetY, 0.5, 0.0F, 0.0F, onGround, 0, 64, 0));
    }

    @Test
    void segmentEndReplansInsteadOfReportingArrived() throws Exception {
        FakeBody body = new FakeBody();
        NavPath first = walkPath(1);
        NavPath second = walkPath(2);
        FakePlanner planner = new FakePlanner(
                NavResult.segment(first, 7, 1L),
                NavResult.found(second, 9, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("point", 16, new NavPoint(0, 64, 2), false, "corr", config(false, 2));
        engine.onClientTick();
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertNotNull(engine.activeGuard());

        body.state = NavTestWorld.player(0, 64, 1);
        engine.onClientTick();
        assertEquals(NavigationStatus.PLANNING, engine.status().state());
        assertEquals(1, engine.status().replans());
        assertEquals("segment_end_replan", engine.status().blockedReason());
        assertEquals(1, engine.pathHistorySize());

        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        engine.onClientTick();
        body.state = NavTestWorld.player(0, 64, 2);
        engine.onClientTick();
        engine.onClientTick();
        assertEquals(NavigationStatus.ARRIVED, engine.status().state());
        assertNull(engine.status().error());
        assertEquals(2, planner.calls);
    }

    @Test
    void pathExecutorGuardTriggersReplanBeforeTheLegacySixBlockTolerance() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(NavResult.found(walkPath(3), 7, 1L));
        NavigationV2Engine engine = engine(body, planner);

        engine.start("point", 16, POINT, false, "corr", config(false, 2));
        engine.onClientTick();
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertNotNull(engine.activeGuard());

        // 3.04 blocks from the nearest route node: beyond PathExecutor's 3-block
        // immediate guard, still inside the legacy follower's 6-block waypoint
        // tolerance, so only the B1 guard can trigger this replan.
        body.state = NavTestWorld.player(0, 64, -3);
        engine.onClientTick();
        assertEquals(NavigationStatus.PLANNING, engine.status().state());
        assertEquals(1, engine.status().replans());
        assertEquals("off_path_replan", engine.status().blockedReason());
    }

    @Test
    void pathHistoryDropsTheOldestFiftyAboveThreeHundred() {
        java.util.ArrayDeque<NavPath> history = new java.util.ArrayDeque<>();
        for (int index = 0; index <= 300; index++) {
            history.addLast(NavPath.of(new NavPathNode(index, 1, 0, null, 0.0)));
        }
        NavigationV2Engine.trimPathHistory(history);
        assertEquals(251, history.size());
        assertEquals(50, history.peekFirst().start().x());
    }

    private NavigationV2Engine engine(FakeBody body, NavV2PathPlanner planner) {
        return new NavigationV2Engine(
                body, Runnable::run, now::get, NavigationDiagnostics.NONE, planner);
    }

    private static NavigationConfig config(boolean allowWater, int replanAttempts) {
        return new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                false,
                false,
                false,
                allowWater,
                true,
                3,
                20_000,
                500,
                replanAttempts,
                false,
                1.0,
                20.0,
                true,
                16,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    private static NavPlayerState stateAt(double x, double y, double z) {
        return new NavPlayerState(
                x,
                y,
                z,
                0.0F,
                0.0F,
                true,
                (int) Math.floor(x),
                (int) Math.floor(y),
                (int) Math.floor(z));
    }

    private static NavSnapshot treeSnapshot() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        return NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));
    }

    private static NavSnapshot treeWithoutStandSnapshot() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        for (int y = NavTestWorld.GROUND; y <= NavTestWorld.GROUND + 1; y++) {
            builder.set(1, y, 5, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(-1, y, 5, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(0, y, 4, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(0, y, 6, NavBlockKind.SOLID, "minecraft:stone");
        }
        return NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));
    }

    private static NavSnapshot unloadedSnapshot() {
        // Entire snapshot UNLOADED: the finder must report no tree instead of
        // inventing geometry from missing chunks.
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-8, 48, -8, 17, 32, 17);
        return new NavSnapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));
    }

    private static NavPath walkPath(int endZ) {
        List<NavPathNode> nodes = new ArrayList<>();
        nodes.add(new NavPathNode(0, 64, 0, null, 0.0));
        for (int z = 1; z <= endZ; z++) {
            nodes.add(new NavPathNode(0, 64, z, NavMove.WALK, 4.633));
        }
        return new NavPath(nodes);
    }

    private static NavPath swimPath() {
        return NavPath.of(
                new NavPathNode(0, 63, 0, null, 0.0),
                new NavPathNode(0, 63, 1, NavMove.SWIM, 6.0));
    }

    private static NavPath jumps(int count) {
        List<NavPathNode> nodes = new ArrayList<>();
        nodes.add(new NavPathNode(0, 64, 0, null, 0.0));
        for (int index = 0; index < count; index++) {
            nodes.add(new NavPathNode(0, 65 + index, index + 1, NavMove.JUMP_UP, 4.0));
        }
        return new NavPath(nodes);
    }

    private void tickStationary(NavigationV2Engine engine, int ticks) {
        for (int tick = 0; tick < ticks && engine.isActive(); tick++) {
            engine.onClientTick();
            now.incrementAndGet();
        }
    }

    private static final class FakeBody implements NavBody {
        private NavPlayerState state = NavTestWorld.player(0, 64, 0);
        private NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(12), NavTestWorld.player(0, 64, 0));
        private boolean inWater;
        private boolean inLava;
        private boolean playerDead;
        private boolean screenOpen;
        private String cancellation;
        private int clears;
        private boolean targetPresent = true;
        private final List<Input> inputs = new ArrayList<>();
        private final List<Look> looks = new ArrayList<>();
        private boolean lookFailure;

        @Override
        public void executeOnClientThread(Runnable task) {
            task.run();
        }

        @Override
        public NavSnapshot captureSnapshot(int maxDistance) {
            return snapshot;
        }

        @Override
        public NavPlayerState playerState() {
            return state;
        }

        @Override
        public String cancellationReason() {
            return cancellationReason(false);
        }

        @Override
        public String cancellationReason(boolean allowWater) {
            if (cancellation != null) {
                return cancellation;
            }
            if (inWater && !allowWater) {
                return "water";
            }
            if (inLava) {
                return "lava";
            }
            return null;
        }

        @Override
        public NavPlayer navPlayer() {
            return new ClientNavPlayer(
                    state.x(),
                    state.y(),
                    state.z(),
                    state.onGround(),
                    inWater,
                    inLava,
                    false,
                    playerDead,
                    screenOpen);
        }

        @Override
        public void applyInput(float forward, float left, boolean jumping) {
            applyInput(forward, left, jumping, false);
        }

        @Override
        public void applyInput(float forward, float left, boolean jumping, boolean sprint) {
            inputs.add(new Input(forward, left, jumping, sprint));
        }

        @Override
        public void lookToward(double x, double y, double z) {
            looks.add(new Look(x, y, z));
            if (lookFailure) {
                throw new IllegalStateException("look failed");
            }
            // Model the live body's smooth turn (PlayerAim caps it per tick) so
            // the next input projection sees the rotated yaw.
            double desiredYaw = PlayerAim.yawTo(state.x(), state.y(), state.z(), x, y, z);
            float yaw = PlayerAim.turnYaw(state.yaw(), desiredYaw);
            state = new NavPlayerState(
                    state.x(),
                    state.y(),
                    state.z(),
                    yaw,
                    state.pitch(),
                    state.onGround(),
                    state.footX(),
                    state.footY(),
                    state.footZ(),
                    state.inWater(),
                    state.onClimbable());
        }

        @Override
        public void clearInput() {
            clears++;
        }

        @Override
        public boolean targetPresent(TreeTarget target) {
            return targetPresent;
        }
    }

    private record Input(float forward, float left, boolean jumping, boolean sprint) {}

    private record Look(double x, double y, double z) {}

    private static final class FakePlanner implements NavV2PathPlanner {
        private final ArrayDeque<NavResult> results = new ArrayDeque<>();
        private int calls;
        private NavGoal lastGoal;
        private NavSettings lastSettings;
        private boolean lastAllowSupportedStart;
        private int lastStartY;

        private FakePlanner(NavResult... results) {
            Collections.addAll(this.results, results);
        }

        @Override
        public NavResult plan(
                NavWorld world,
                int startX,
                int startY,
                int startZ,
                NavGoal goal,
                NavSettings settings,
                boolean allowSupportedStart) {
            calls++;
            lastGoal = goal;
            lastSettings = settings;
            lastAllowSupportedStart = allowSupportedStart;
            lastStartY = startY;
            return results.size() > 1 ? results.pollFirst() : results.peekFirst();
        }
    }

    private static final class ProtectionCapturingPlanner implements NavV2PathPlanner {
        private final NavResult result;
        private Boolean protectedNearHome;

        private ProtectionCapturingPlanner(NavResult result) {
            this.result = result;
        }

        @Override
        public NavResult plan(
                NavWorld world,
                int startX,
                int startY,
                int startZ,
                NavGoal goal,
                NavSettings settings,
                boolean allowSupportedStart) {
            // One air cell beside the captured bed anchor: protected only by
            // the home-radius layer, never by the critical/support layer.
            protectedNearHome = world.isProtected(1, 64, 0);
            return result;
        }
    }

    private static final class LatchedPlanner implements NavV2PathPlanner {
        private final CountDownLatch firstEntered = new CountDownLatch(1);
        private final CountDownLatch releaseFirst = new CountDownLatch(1);
        private final CountDownLatch secondEntered = new CountDownLatch(1);
        private final AtomicInteger calls = new AtomicInteger();
        private final NavResult result;

        private LatchedPlanner(NavResult result) {
            this.result = result;
        }

        @Override
        public NavResult plan(
                NavWorld world,
                int startX,
                int startY,
                int startZ,
                NavGoal goal,
                NavSettings settings,
                boolean allowSupportedStart) {
            int call = calls.incrementAndGet();
            if (call == 1) {
                firstEntered.countDown();
                boolean released = false;
                while (!released) {
                    try {
                        releaseFirst.await();
                        released = true;
                    } catch (InterruptedException ignored) {
                        // Model an A* run that only observes an interrupt at its
                        // 64-expansion checkpoint; the controller must still
                        // discard this stale generation.
                    }
                }
            } else {
                secondEntered.countDown();
            }
            return result;
        }
    }

    private static final class QueueExecutor implements Executor {
        private final List<Runnable> tasks = new ArrayList<>();

        @Override
        public void execute(Runnable command) {
            tasks.add(command);
        }

        private void runAll() {
            List<Runnable> pending = new ArrayList<>(tasks);
            tasks.clear();
            pending.forEach(Runnable::run);
        }
    }
}
