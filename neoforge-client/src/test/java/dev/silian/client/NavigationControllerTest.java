package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class NavigationControllerTest {
    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void plansThenFollowsAndArrives() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(plan(64));
        NavigationController controller = controller(body, planner, Runnable::run);

        NavigationStatus planning = controller.start("tree", 8, null);
        assertEquals(NavigationStatus.PLANNING, planning.state());
        controller.onClientTick();
        NavigationStatus navigating = controller.status();
        assertEquals(NavigationStatus.NAVIGATING, navigating.state());
        assertNotNull(navigating.target());
        assertEquals(1, navigating.waypoint().index());
        assertEquals(8.0, navigating.target().distance(), 1.0e-6);

        controller.onMovementInput();
        assertFalse(body.inputs.isEmpty());
        assertTrue(body.inputs.get(body.inputs.size() - 1).forward() > 0.5F);
        assertFalse(body.inputs.get(body.inputs.size() - 1).jumping());

        body.state = NavTestWorld.player(0, 64, 8);
        controller.onClientTick();
        assertEquals(NavigationStatus.ARRIVED, controller.status().state());
        assertTrue(body.clears > 0);
    }

    @Test
    void busyAndStopAndCancellationReasons() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        ClientException busy = assertThrows(ClientException.class, () -> controller.start("tree", 8, null));
        assertEquals(409, busy.httpStatus());
        assertEquals("navigation_busy", busy.code());

        controller.onClientTick();
        body.cancellation = "screen_open";
        controller.onClientTick();
        assertEquals(NavigationStatus.CANCELLED, controller.status().state());
        assertEquals("screen_open", controller.status().error());

        FakeBody waterBody = new FakeBody();
        NavigationController water = controller(waterBody, new FakePlanner(plan(64)), Runnable::run);
        water.start("tree", 8, null);
        water.onClientTick();
        waterBody.cancellation = "water";
        water.onClientTick();
        assertEquals(NavigationStatus.DANGEROUS_TERRAIN, water.status().state());

        FakeBody autoJumpBody = new FakeBody();
        NavigationController autoJump = controller(autoJumpBody, new FakePlanner(plan(64)), Runnable::run);
        autoJump.start("tree", 8, null);
        autoJump.onClientTick();
        autoJumpBody.cancellation = "auto_jump_enabled";
        autoJump.onClientTick();
        assertEquals(NavigationStatus.UNSUPPORTED_STATE, autoJump.status().state());
    }

    @Test
    void ownerInputCancels() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        body.cancellation = "owner_input";
        controller.onClientTick();
        assertEquals(NavigationStatus.CANCELLED, controller.status().state());
        assertEquals("owner_input", controller.status().error());
    }

    @Test
    void disconnectIsTerminal() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        controller.disconnect();
        assertEquals(NavigationStatus.DISCONNECTED, controller.status().state());
        assertEquals("connection_lost", controller.status().error());
        assertTrue(body.clears > 0);
    }

    @Test
    void stopClearsOwnedInput() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        controller.onMovementInput();
        int clears = body.clears;
        controller.stop();
        assertEquals(NavigationStatus.CANCELLED, controller.status().state());
        assertEquals("stop_requested", controller.status().error());
        assertTrue(body.clears > clears);
    }

    @Test
    void nearTreeTargetArrivesBeforeStuck() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        body.state = new NavPlayerState(
                0.5, 63.0, 7.22, 0.0F, 0.0F, true, 0, 63, 7);
        for (int i = 0; i < 41; i++) {
            controller.onClientTick();
        }
        assertEquals(NavigationStatus.ARRIVED, controller.status().state());
        assertTrue(body.clears > 0);
    }

    @Test
    void twoAndHalfBlocksAwayDoesNotCountAsArrived() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        body.state = new NavPlayerState(
                0.5, 64.0, 6.0, 0.0F, 0.0F, true, 0, 64, 6);
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
    }

    @Test
    void stuckReplansFromCurrentPositionBeforeFailing() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(plan(64));
        NavigationController controller = controller(body, planner, Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        for (int i = 0; i < 200
                && !NavigationStatus.PLANNING.equals(controller.status().state()); i++) {
            controller.onClientTick();
        }
        assertEquals(2, planner.planCalls, "initial plan plus one local replan");
        assertEquals(NavigationStatus.PLANNING, controller.status().state());
        assertEquals("point", planner.lastKind);
        assertEquals(0, controller.status().target().standX());
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
    }

    @Test
    void stuckReplansAreBoundedAndThenReported() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(plan(64));
        NavigationController controller = controller(body, planner, Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();

        for (int round = 0; round < NavigationController.MAX_STUCK_REPLANS; round++) {
            for (int i = 0; i < 200
                    && !NavigationStatus.PLANNING.equals(controller.status().state()); i++) {
                controller.onClientTick();
            }
            assertEquals(NavigationStatus.PLANNING, controller.status().state());
            controller.onClientTick();
            assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        }
        for (int i = 0; i < 200
                && !NavigationStatus.STUCK.equals(controller.status().state()); i++) {
            controller.onClientTick();
        }
        assertEquals(NavigationStatus.STUCK, controller.status().state());
        assertEquals("no_progress_after_replans", controller.status().error());
        assertEquals(1 + NavigationController.MAX_STUCK_REPLANS, planner.planCalls);
    }

    @Test
    void targetLostIsCheckedPeriodically() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        body.targetPresent = false;
        for (int i = 0; i < 10; i++) {
            controller.onClientTick();
        }
        assertEquals(NavigationStatus.TARGET_LOST, controller.status().state());
    }

    @Test
    void navigationTimeoutAndPlanningFailure() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        now.addAndGet(60_001L);
        controller.onClientTick();
        assertEquals(NavigationStatus.TIMEOUT, controller.status().state());

        FakeBody failBody = new FakeBody();
        NavigationController failed = controller(
                failBody,
                new FakePlanner(NavigationPlanner.PlanResult.failure(
                        NavigationStatus.LANDMARK_NOT_FOUND, "no_tree_in_range")),
                Runnable::run);
        failed.start("tree", 8, null);
        failed.onClientTick();
        assertEquals(NavigationStatus.LANDMARK_NOT_FOUND, failed.status().state());
        assertEquals("no_tree_in_range", failed.status().error());
    }

    @Test
    void oldWorkerResultIsDiscardedByGeneration() throws Exception {
        QueueExecutor executor = new QueueExecutor();
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(plan(64));
        NavigationController controller = controller(body, planner, executor);
        controller.start("tree", 8, null);
        assertEquals(1, executor.tasks.size());
        controller.stop();
        controller.start("tree", 8, null);
        assertEquals(2, executor.tasks.size());

        executor.tasks.get(0).run();
        controller.onClientTick();
        assertEquals(NavigationStatus.PLANNING, controller.status().state());

        executor.tasks.get(1).run();
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
    }

    @Test
    void jumpNodeRequestsOneTickJump() throws Exception {
        FakeBody body = new FakeBody();
        TreeTarget target = new TreeTarget(
                "point", 0, 65, 2, 0, 65, 2, null, 2.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(0, 64, 1, false),
                new NavPathNode(0, 65, 2, true));
        NavigationController controller = controller(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.success(target, path)),
                Runnable::run);
        controller.start("point", 8, new NavPoint(0, 65, 2));
        controller.onClientTick();
        body.state = NavTestWorld.player(0, 64, 1);
        controller.onMovementInput();
        NavigationControllerTest.Input last = body.inputs.get(body.inputs.size() - 1);
        assertTrue(last.jumping());
    }

    @Test
    void collisionAssistRequestsAJumpAtAStep() throws Exception {
        FakeBody body = new FakeBody();
        body.horizontalCollision = true;
        TreeTarget target = new TreeTarget(
                "point", 0, 65, 3, 0, 65, 3, null, 3.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(0, 65, 1, false),
                new NavPathNode(0, 65, 3, false));
        NavigationController controller = controller(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.success(target, path)),
                Runnable::run);
        controller.start("point", 8, new NavPoint(0, 65, 3));
        controller.onClientTick();
        controller.onMovementInput();
        NavigationControllerTest.Input last = body.inputs.get(body.inputs.size() - 1);
        assertTrue(last.jumping());
    }

    @Test
    void sameLevelCollisionDoesNotRequestAStepUpJump() throws Exception {
        FakeBody body = new FakeBody();
        body.horizontalCollision = true;
        TreeTarget target = new TreeTarget(
                "point", 0, 64, 3, 0, 64, 3, null, 3.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(0, 64, 1, false),
                new NavPathNode(0, 64, 3, false));
        NavigationController controller = controller(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.success(target, path)),
                Runnable::run);
        controller.start("point", 8, new NavPoint(0, 64, 3));
        controller.onClientTick();
        controller.onMovementInput();
        NavigationControllerTest.Input last = body.inputs.get(body.inputs.size() - 1);
        assertFalse(last.jumping(), "a same-level waypoint is not a step-up");
    }

    @Test
    void twoBlockLedgeDoesNotRequestAJump() throws Exception {
        FakeBody body = new FakeBody();
        body.horizontalCollision = true;
        body.state = new NavPlayerState(
                0.5, 105.9, 0.5, 0.0F, 0.0F, true, 0, 105, 0);
        TreeTarget target = new TreeTarget(
                "point", 0, 107, 1, 0, 107, 1, null, 1.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 105, 0, false),
                new NavPathNode(0, 107, 1, true));
        NavigationController controller = controller(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.success(target, path)),
                Runnable::run);
        controller.start("point", 8, new NavPoint(0, 107, 1));
        controller.onClientTick();
        controller.onMovementInput();
        assertFalse(body.inputs.isEmpty());
        NavigationControllerTest.Input last = body.inputs.get(body.inputs.size() - 1);
        assertFalse(last.jumping(), "a two-block ledge must not be treated as a step-up");
    }

    @Test
    void jumpStopsAfterTwoAttemptsAtTheSameWaypoint() throws Exception {
        FakeBody body = new FakeBody();
        TreeTarget target = new TreeTarget(
                "point", 0, 65, 1, 0, 65, 1, null, 1.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(0, 65, 1, true));
        NavigationController controller = controller(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.success(target, path)),
                Runnable::run);
        controller.start("point", 8, new NavPoint(0, 65, 1));
        controller.onClientTick();
        for (int i = 0; i < 14; i++) {
            now.addAndGet(11L);
            controller.onMovementInput();
        }
        long jumps = body.inputs.stream().filter(Input::jumping).count();
        assertEquals(NavigationController.MAX_JUMPS_PER_WAYPOINT, jumps,
                "the follower must not bounce on an unlandable waypoint");
    }

    @Test
    void sameLevelGapRequestsAJump() throws Exception {
        FakeBody body = new FakeBody();
        TreeTarget target = new TreeTarget(
                "point", 0, 65, 2, 0, 65, 2, null, 2.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(0, 64, 1, false),
                new NavPathNode(0, 64, 2, true));
        NavigationController controller = controller(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.success(target, path)),
                Runnable::run);
        controller.start("point", 8, new NavPoint(0, 65, 2));
        controller.onClientTick();
        controller.onMovementInput();
        NavigationControllerTest.Input last = body.inputs.get(body.inputs.size() - 1);
        assertTrue(last.jumping());
    }

    @Test
    void exactPointNavigationDoesNotArriveFromOneLevelAbove() throws Exception {
        FakeBody body = new FakeBody();
        TreeTarget target = new TreeTarget(
                "point", 0, 64, 2, 0, 64, 2, null, 2.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(0, 64, 1, false),
                new NavPathNode(0, 64, 2, false));
        NavigationController controller = controller(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.success(target, path)),
                Runnable::run);
        controller.start("point", 8, new NavPoint(0, 64, 2), true);
        controller.onClientTick();
        body.state = new NavPlayerState(0.5, 65.0, 2.5, 0.0F, 0.0F, true, 0, 65, 2);
        controller.onMovementInput();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());

        body.state = new NavPlayerState(0.5, 64.0, 2.5, 0.0F, 0.0F, true, 0, 64, 2);
        controller.onMovementInput();
        assertEquals(NavigationStatus.ARRIVED, controller.status().state());
    }

    @Test
    void offPathReplansAreBoundedAndOnlyThenBecomeTerminal() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(plan(64));
        NavigationController controller = controller(body, planner, Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        body.state = NavTestWorld.player(10, 64, 0);

        for (int round = 0; round < NavigationController.MAX_OFF_PATH_REPLANS; round++) {
            controller.onMovementInput();
            assertEquals(NavigationStatus.PLANNING, controller.status().state());
            assertEquals("off_path_replan", controller.status().error());
            controller.onClientTick();
            assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
            assertNull(controller.status().error());
        }
        controller.onMovementInput();
        assertEquals(NavigationStatus.OFF_PATH, controller.status().state());
        assertEquals("waypoint_too_far", controller.status().error());
        assertEquals(1 + NavigationController.MAX_OFF_PATH_REPLANS, planner.planCalls);
    }

    @Test
    void offPathRecoversToANearbyForwardWaypointWithoutReplanning() throws Exception {
        FakeBody body = new FakeBody();
        TreeTarget target = new TreeTarget(
                "point", 0, 64, 8, 0, 64, 8, null, 8.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(0, 64, 1, false),
                new NavPathNode(0, 64, 2, false),
                new NavPathNode(0, 64, 3, false),
                new NavPathNode(0, 64, 4, false),
                new NavPathNode(0, 64, 5, false),
                new NavPathNode(0, 64, 6, false),
                new NavPathNode(0, 64, 7, false),
                new NavPathNode(0, 64, 8, false));
        FakePlanner planner = new FakePlanner(
                NavigationPlanner.PlanResult.success(target, path));
        List<JsonObject> records = new ArrayList<>();
        NavigationController controller = new NavigationController(
                body,
                planner,
                Runnable::run,
                now::get,
                (correlationId, event, details) -> records.add(details.deepCopy()));
        controller.start("point", 8, new NavPoint(0, 64, 8));
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());

        // Current waypoint is z=1 (distance 6.3); the next three forward nodes
        // are z=2/3/4 and z=4 is nearest within the unchanged 6.0 budget.
        body.state = new NavPlayerState(
                0.5, 64.0, 7.8, 0.0F, 0.0F, true, 0, 64, 7);
        controller.onMovementInput();

        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(4, controller.status().waypoint().index());
        assertEquals(1, planner.planCalls);
        Input last = body.inputs.get(body.inputs.size() - 1);
        assertTrue(last.forward() < 0.0F, "the recovered waypoint is behind the player");

        JsonObject offPath = records.stream()
                .filter(details -> details.has("action")
                        && "recovered".equals(details.get("action").getAsString()))
                .findFirst()
                .orElseThrow();
        assertEquals(4, offPath.get("waypoint_index").getAsInt());
        assertEquals(4, offPath.get("path_index").getAsInt());
        assertTrue(offPath.has("player_x"));
        assertTrue(offPath.has("player_y"));
        assertTrue(offPath.has("player_z"));
        assertEquals(3.3, offPath.get("distance").getAsDouble(), 1.0e-9);
    }

    @Test
    void twoBlockLedgeSurfacesStepTooHighInsteadOfOrdinaryStuck() throws Exception {
        FakeBody body = new FakeBody();
        body.state = new NavPlayerState(
                0.5, 105.9, 0.5, 0.0F, 0.0F, true, 0, 105, 0);
        List<JsonObject> records = new ArrayList<>();
        TreeTarget target = new TreeTarget(
                "point", 0, 107, 1, 0, 107, 1, null, 1.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 105, 0, false),
                new NavPathNode(0, 107, 1, true));
        NavigationController exact = new NavigationController(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.success(target, path)),
                Runnable::run,
                now::get,
                (correlationId, event, details) -> {
                    JsonObject withEvent = details.deepCopy();
                    withEvent.addProperty("event", event);
                    records.add(withEvent);
                });
        exact.start("point", 8, new NavPoint(0, 107, 1));
        exact.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, exact.status().state());
        for (int i = 0; i < 200
                && !NavigationStatus.STUCK.equals(exact.status().state()); i++) {
            exact.onClientTick();
        }

        assertEquals(NavigationStatus.STUCK, exact.status().state());
        assertEquals("step_too_high", exact.status().error());
        JsonObject step = records.stream()
                .filter(details -> "navigation_step_too_high".equals(
                        details.has("event") ? details.get("event").getAsString() : ""))
                .findFirst()
                .orElseThrow();
        assertEquals("step_too_high", step.get("error").getAsString());
        assertEquals(1, step.get("waypoint_index").getAsInt());
        assertEquals(1, step.get("path_index").getAsInt());
        assertEquals(1.1, step.get("rise").getAsDouble(), 1.0e-9);
        assertTrue(step.has("player_x"));
        assertTrue(step.has("player_z"));
        assertTrue(step.has("distance"));
        assertTrue(step.has("max_step_up"));
    }

    @Test
    void planningFailureDiagnosticsRecordStartReason() throws Exception {
        FakeBody body = new FakeBody();
        List<com.google.gson.JsonObject> records = new ArrayList<>();
        NavigationController controller = new NavigationController(
                body,
                new FakePlanner(NavigationPlanner.PlanResult.failure(
                        NavigationStatus.UNSUPPORTED_STATE, "start_not_standable")),
                Runnable::run,
                now::get,
                (correlationId, event, details) -> records.add(details.deepCopy()));
        controller.start("point", 8, new NavPoint(0, 64, 2));
        controller.onClientTick();
        assertEquals(NavigationStatus.UNSUPPORTED_STATE, controller.status().state());
        assertTrue(records.stream().anyMatch(details -> details.has("error")
                && "start_not_standable".equals(details.get("error").getAsString())));
    }

    @Test
    void badKindAndDistanceAreRejected() {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        ClientException kind = assertThrows(ClientException.class, () -> controller.start("ore", 8, null));
        assertEquals(400, kind.httpStatus());
        assertEquals("invalid_navigation_kind", kind.code());
        ClientException distance = assertThrows(ClientException.class, () -> controller.start("tree", 3, null));
        assertEquals(400, distance.httpStatus());
        assertEquals("invalid_max_distance", distance.code());
    }

    @Test
    void navigatingLooksTowardCurrentWaypoint() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        assertTrue(body.looks.isEmpty(), "planning must not turn the player");

        controller.onClientTick();
        assertEquals(1, body.looks.size());
        Look look = body.looks.get(0);
        assertEquals(0.5, look.x(), 1.0e-9);
        assertEquals(64.0 + NavigationMovement.WAYPOINT_LOOK_HEIGHT, look.y(), 1.0e-9);
        assertEquals(1.5, look.z(), 1.0e-9);
    }

    @Test
    void lookTargetFollowsWaypointAdvance() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1.5, body.looks.get(body.looks.size() - 1).z(), 1.0e-9);

        int looksBeforeAdvance = body.looks.size();
        controller.onMovementInput();
        assertEquals(looksBeforeAdvance, body.looks.size(), "movement input must not turn the player");
        controller.onClientTick();
        assertEquals(2.5, body.looks.get(body.looks.size() - 1).z(), 1.0e-9);
    }

    @Test
    void lookStopsWhenNavigationEndsOrIsCancelled() throws Exception {
        FakeBody body = new FakeBody();
        NavigationController controller = controller(body, new FakePlanner(plan(64)), Runnable::run);
        controller.onClientTick();
        assertTrue(body.looks.isEmpty(), "idle navigation must not turn the player");

        controller.start("tree", 8, null);
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(body.looks.isEmpty());
        controller.stop();
        int looksAfterStop = body.looks.size();
        controller.onClientTick();
        controller.onMovementInput();
        assertEquals(looksAfterStop, body.looks.size());

        FakeBody arrivedBody = new FakeBody();
        NavigationController arrived = controller(arrivedBody, new FakePlanner(plan(64)), Runnable::run);
        arrived.start("tree", 8, null);
        arrived.onClientTick();
        arrivedBody.state = NavTestWorld.player(0, 64, 8);
        arrived.onClientTick();
        assertEquals(NavigationStatus.ARRIVED, arrived.status().state());
        assertTrue(arrivedBody.looks.isEmpty(), "arrival tick must not turn the player");

        FakeBody screenBody = new FakeBody();
        NavigationController screen = controller(screenBody, new FakePlanner(plan(64)), Runnable::run);
        screen.start("tree", 8, null);
        screen.onClientTick();
        screenBody.cancellation = "screen_open";
        screen.onClientTick();
        assertEquals(NavigationStatus.CANCELLED, screen.status().state());
        assertTrue(screenBody.looks.isEmpty());
    }

    @Test
    void stuckEmitsBoundedNavigationDiagnostics() throws Exception {
        FakeBody body = new FakeBody();
        List<String> eventNames = new ArrayList<>();
        List<JsonObject> events = new ArrayList<>();
        List<String> correlations = new ArrayList<>();
        NavigationDiagnostics diagnostics = (correlationId, event, details) -> {
            correlations.add(correlationId);
            eventNames.add(event);
            events.add(details.deepCopy());
        };
        NavigationController controller = new NavigationController(
                body, new FakePlanner(plan(64)), Runnable::run, now::get, diagnostics);
        controller.start("tree", 8, null, "corr-nav-1");
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertTrue(eventNames.contains("navigation_state"));
        assertFalse(correlations.isEmpty());
        assertTrue(correlations.stream().allMatch("corr-nav-1"::equals), correlations.toString());

        for (int i = 0; i < 300
                && !NavigationStatus.STUCK.equals(controller.status().state()); i++) {
            controller.onClientTick();
        }
        assertEquals(NavigationStatus.STUCK, controller.status().state());
        assertTrue(eventNames.contains("navigation_stuck"));
        assertTrue(eventNames.contains("navigation_replan"));
        JsonObject stuck = events.get(events.size() - 1);
        assertEquals("stuck", stuck.get("state").getAsString());
        assertEquals("no_progress_after_replans", stuck.get("error").getAsString());
        assertEquals(NavigationController.STUCK_TICKS, stuck.get("stuck_ticks").getAsInt());
        assertEquals(9, stuck.get("path_nodes").getAsInt());
        assertEquals(1, stuck.get("waypoint_index").getAsInt());
        assertEquals(NavigationController.MAX_STUCK_REPLANS,
                stuck.get("stuck_replans").getAsInt());
        assertFalse(stuck.get("target").isJsonNull());
        assertFalse(stuck.get("waypoint").isJsonNull());
        assertTrue(stuck.has("distance"));
        assertTrue(stuck.has("elapsed_ms"));
        assertEquals("point", stuck.getAsJsonObject("target").get("kind").getAsString());
    }

    @Test
    void smoothedSegmentSixPointSixIsNotOffPath() throws Exception {
        FakeBody body = new FakeBody();
        TreeTarget target = new TreeTarget(
                "point", 4, 64, 4, 4, 64, 4, null, 1.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(4, 64, 4, false),
                new NavPathNode(8, 64, 8, false));
        FakePlanner planner = new FakePlanner(
                NavigationPlanner.PlanResult.success(target, path));
        NavigationController controller = controller(body, planner, Runnable::run);
        controller.start("point", 8, new NavPoint(4, 64, 4));
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());

        // After consuming the origin waypoint the player can legitimately sit
        // up to 1.5 (ARRIVAL_DISTANCE) behind the smoothed segment start.
        // Distance to the next node is 6.647 here, above the old fixed 6.0
        // threshold but still on the planned diagonal.
        body.state = new NavPlayerState(
                -0.2, 64.0, -0.2, 0.0F, 0.0F, true, 0, 64, 0);
        controller.onMovementInput();

        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(1, planner.planCalls);
        assertEquals(1, controller.status().waypoint().index());
    }

    @Test
    void airborneOffPathWaitsForGroundBeforeReplanning() throws Exception {
        FakeBody body = new FakeBody();
        FakePlanner planner = new FakePlanner(plan(64));
        NavigationController controller = controller(body, planner, Runnable::run);
        controller.start("tree", 8, null);
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());

        body.state = new NavPlayerState(
                10.5, 64.0, 0.5, 0.0F, 0.0F, false, 10, 64, 0);
        for (int i = 0; i < 12; i++) {
            controller.onMovementInput();
        }
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(1, planner.planCalls,
                "an airborne off-path tick must not dispatch a planner that will fail start_not_standable");

        body.state = new NavPlayerState(
                10.5, 64.0, 0.5, 0.0F, 0.0F, true, 10, 64, 0);
        controller.onMovementInput();
        assertEquals(NavigationStatus.PLANNING, controller.status().state());
        assertEquals("off_path_replan", controller.status().error());
        assertEquals(2, planner.planCalls);
    }

    @Test
    void airborneTwoBlockRiseDoesNotBecomeTerminalStuck() throws Exception {
        FakeBody body = new FakeBody();
        body.state = new NavPlayerState(
                0.5, 105.797, 0.5, 0.0F, 0.0F, false, 0, 105, 0);
        TreeTarget target = new TreeTarget(
                "point", 0, 107, 2, 0, 107, 2, null, 1.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 105, 0, false),
                new NavPathNode(0, 106, 1, false),
                new NavPathNode(0, 107, 2, true));
        FakePlanner planner = new FakePlanner(
                NavigationPlanner.PlanResult.success(target, path));
        NavigationController controller = controller(body, planner, Runnable::run);
        controller.start("point", 8, new NavPoint(0, 107, 2));
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());

        for (int i = 0; i < 100; i++) {
            controller.onMovementInput();
            controller.onClientTick();
        }
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(1, planner.planCalls, "wait for ground instead of replanning in air");

        body.state = new NavPlayerState(
                0.5, 106.0, 0.5, 0.0F, 0.0F, true, 0, 106, 0);
        controller.onMovementInput();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(2, controller.status().waypoint().index(),
                "after landing, the y=106 waypoint is consumed and the legal 1.0 step remains");
    }

    @Test
    void twoBlockLedgeReplansBeforeTerminalStuck() throws Exception {
        FakeBody body = new FakeBody();
        body.state = new NavPlayerState(
                0.5, 105.9, 0.5, 0.0F, 0.0F, true, 0, 105, 0);
        TreeTarget target = new TreeTarget(
                "point", 0, 107, 1, 0, 107, 1, null, 1.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 105, 0, false),
                new NavPathNode(0, 107, 1, true));
        FakePlanner planner = new FakePlanner(
                NavigationPlanner.PlanResult.success(target, path));
        NavigationController controller = controller(body, planner, Runnable::run);
        controller.start("point", 8, new NavPoint(0, 107, 1));
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());

        for (int i = 0; i < 60
                && !NavigationStatus.PLANNING.equals(controller.status().state()); i++) {
            controller.onClientTick();
        }
        assertEquals(NavigationStatus.PLANNING, controller.status().state(),
                "a 1.1 rise from ground is retried/replanned before it becomes terminal stuck");
        assertEquals("stuck_replan", controller.status().error());
        assertEquals(2, planner.planCalls);
    }

    @Test
    void airborneStuckWaitsForLandingThenReplans() throws Exception {
        FakeBody body = new FakeBody();
        body.state = new NavPlayerState(
                0.5, 105.797, 0.5, 0.0F, 0.0F, false, 0, 105, 0);
        TreeTarget target = new TreeTarget(
                "point", 0, 107, 1, 0, 107, 1, null, 1.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, 105, 0, false),
                new NavPathNode(0, 107, 1, true));
        FakePlanner planner = new FakePlanner(
                NavigationPlanner.PlanResult.success(target, path));
        NavigationController controller = controller(body, planner, Runnable::run);
        controller.start("point", 8, new NavPoint(0, 107, 1));
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());

        for (int i = 0; i < 60; i++) {
            controller.onMovementInput();
            controller.onClientTick();
        }
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(1, planner.planCalls);

        body.state = new NavPlayerState(
                0.5, 105.0, 0.5, 0.0F, 0.0F, true, 0, 105, 0);
        for (int i = 0; i < 60
                && !NavigationStatus.PLANNING.equals(controller.status().state()); i++) {
            controller.onClientTick();
        }
        assertEquals(NavigationStatus.PLANNING, controller.status().state(),
                "once supported, the 2.0 rise is sent to bounded replanning");
        assertEquals("stuck_replan", controller.status().error());
        assertEquals(2, planner.planCalls);
    }

    private NavigationController controller(FakeBody body, NavigationPlanner planner, Executor executor) {
        return new NavigationController(body, planner, executor, now::get);
    }

    private static NavigationPlanner.PlanResult plan(int goalY) {
        TreeTarget target = new TreeTarget(
                "tree", 0, goalY, 8, 0, goalY, 8, "minecraft:oak_log", 8.0, 0.0);
        List<NavPathNode> path = List.of(
                new NavPathNode(0, goalY, 0, false),
                new NavPathNode(0, goalY, 1, false),
                new NavPathNode(0, goalY, 2, false),
                new NavPathNode(0, goalY, 3, false),
                new NavPathNode(0, goalY, 4, false),
                new NavPathNode(0, goalY, 5, false),
                new NavPathNode(0, goalY, 6, false),
                new NavPathNode(0, goalY, 7, false),
                new NavPathNode(0, goalY, 8, false));
        return NavigationPlanner.PlanResult.success(target, path);
    }

    private static final class FakeBody implements NavBody {
        private NavPlayerState state = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        private final NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(12), NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        private String cancellation;
        private boolean targetPresent = true;
        private boolean horizontalCollision;
        private int clears;
        private final List<Input> inputs = new ArrayList<>();
        private final List<Look> looks = new ArrayList<>();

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
            return cancellation;
        }

        @Override
        public void applyInput(float forward, float left, boolean jumping) {
            inputs.add(new Input(forward, left, jumping));
        }

        @Override
        public void lookToward(double x, double y, double z) {
            looks.add(new Look(x, y, z));
        }

        @Override
        public boolean horizontalCollision() {
            return horizontalCollision;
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

    private record Input(float forward, float left, boolean jumping) {}

    private record Look(double x, double y, double z) {}

    private static final class FakePlanner implements NavigationPlanner {
        private final PlanResult result;
        private int planCalls;
        private String lastKind;
        private NavPoint lastPoint;

        private FakePlanner(PlanResult result) {
            this.result = result;
        }

        @Override
        public PlanResult plan(NavSnapshot snapshot, String kind, int maxDistance, NavPoint point) {
            planCalls++;
            lastKind = kind;
            lastPoint = point;
            if ("point".equals(kind) && point != null && result.success()) {
                TreeTarget pointTarget = TreeTarget.point(
                        point.x(), point.y(), point.z(), 1.0);
                return PlanResult.success(pointTarget, result.path());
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
    }
}
