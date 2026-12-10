package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * B2b door traversal: only an open operation, never a break; both door cells are
 * opened, the live world is revalidated and a failed open replans.
 */
class NavDoorTest {

    private static final double EPSILON = 1.0e-9;

    private final AStarPathfinder pathfinder = new AStarPathfinder();

    @Test
    void doorEdgeIsGeneratedInsteadOfWalkAndNeverBreaksTheDoor() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();

        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 1, 1, 0, NavMove.DOOR);
        assertEquals(NavCosts.WALK, step.cost(), EPSILON);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0),
                1, 1, 0, NavMove.WALK),
                "a closed door must not be entered as an ordinary walk");
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0),
                1, 1, 0, NavMove.MINE));

        NavPathRevalidator.Check check = NavPathRevalidator.checkBlockOp(
                world,
                settings,
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.DOOR, NavCosts.WALK));
        assertTrue(check.ok, check.detail);
        assertEquals(List.of(new NavBlockCell(1, 1, 0)), check.targets);
        assertTrue(NavMove.DOOR.isDoor());
        assertTrue(NavMove.DOOR.isBlockOperation());
        assertFalse(NavMove.DOOR.isPlace());
        assertFalse(NavMove.DOOR.isMine());
    }

    @Test
    void doorIsOptInAndNeedsAnOpenableUnprotectedColumn() {
        ExecutorTestWorld world = doorWorld();
        NavSettings disabled = NavTestSupport.walkOnly();
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, disabled, 0, 1, 0),
                1, 1, 0, NavMove.DOOR));

        ExecutorTestWorld unopenable = doorWorld().unopenableDoor(1, 1, 0);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(unopenable, NavTestSupport.doorOnly(), 0, 1, 0),
                1, 1, 0, NavMove.DOOR));

        ExecutorTestWorld noOpen = doorWorld().canOpenDoors(false);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(noOpen, NavTestSupport.doorOnly(), 0, 1, 0),
                1, 1, 0, NavMove.DOOR));

        ExecutorTestWorld protectedDoor = doorWorld().protect(1, 1, 0);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(protectedDoor, NavTestSupport.doorOnly(), 0, 1, 0),
                1, 1, 0, NavMove.DOOR));
    }

    @Test
    void astarPathGoesThroughTheDoorAndIsRevalidated() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        NavGoalBlock goal = new NavGoalBlock(2, 1, 0);

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(List.of(NavMove.DOOR, NavMove.WALK), moves(result.path()));
        assertTrue(result.path().requiresExecutorRevalidation());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());

        NavPathRevalidator.Result before = NavPathRevalidator.revalidate(
                world, settings, result.path(), 0);
        assertTrue(before.valid(), before.reason() + "@" + before.failedIndex());
    }

    @Test
    void executorOpensTheDoorAndRevalidatesTheCell() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        NavPath path = doorPath();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.doorStart = OpResult.done("opened");
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, () -> world, settings, 10, 4.5);

        NavBlockExecutor.TickResult result = executor.tick(
                new FakeNavPlayer(0.5, 1.0, 0.5), path, 1);
        assertEquals(NavBlockExecutor.TickResult.DONE, result);
        assertEquals(1, ops.doorCallsCount);
        assertEquals(0, ops.breakCalls);
        assertEquals(0, ops.placeCalls);
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 1, 0));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 2, 0));
        assertFalse(world.isClosedDoor(1, 1, 0));
        assertFalse(world.isClosedDoor(1, 2, 0));
    }

    @Test
    void followerWalksThroughOnlyAfterTheDoorIsOpened() {
        NavPath path = doorPath();
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        NavPathFollower paused = new NavPathFollower(path, NavFollowerSettings.defaults());
        assertTrue(paused.tick(player).stop());

        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        follower.completeBlockOperation(1);
        NavInput input = follower.tick(player);
        assertFalse(input.stop());
        assertTrue(input.dx() > 0.99);
        assertFalse(input.jump());
    }

    @Test
    void revalidationAfterOpeningAcceptsTheDoorAnchorAndTheWalk() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        NavPath path = doorPath();

        NavPathRevalidator.Result before = NavPathRevalidator.revalidate(world, settings, path, 2);
        assertEquals(NavPathRevalidator.REASON_ANCHOR_INVALID, before.reason());

        world.openDoor(1, 1, 0);
        NavPathRevalidator.Result after = NavPathRevalidator.revalidate(world, settings, path, 2);
        assertTrue(after.valid(), after.reason() + "@" + after.failedIndex());
    }

    @Test
    void asynchronousDoorOpenPausesThenCompletes() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        NavPath path = doorPath();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, () -> world, settings, 10, 4.5);

        assertEquals(NavBlockExecutor.TickResult.PAUSED,
                executor.tick(new FakeNavPlayer(0.5, 1.0, 0.5), path, 1));
        assertEquals(NavBlockExecutor.TickResult.DONE,
                executor.tick(new FakeNavPlayer(0.5, 1.0, 0.5), path, 1));
        assertEquals(1, ops.doorCallsCount);
    }

    @Test
    void rejectedDoorOpenRequiresReplan() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        NavPath path = doorPath();
        FakeNavBlockOps ops = FakeNavBlockOps.rejecting(world, "iron_door");
        ops.doorStart = OpResult.rejected("iron_door");
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, () -> world, settings, 10, 4.5);

        assertEquals(NavBlockExecutor.TickResult.NEEDS_REPLAN,
                executor.tick(new FakeNavPlayer(0.5, 1.0, 0.5), path, 1));
        assertEquals(NavBlockExecutor.REASON_BLOCK_OP_REJECTED, executor.reason());
        assertEquals(0, ops.breakCalls);
    }

    @Test
    void aPrematureDoneThatLeavesTheDoorClosedFailsRevalidation() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        NavPath path = doorPath();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.doorStart = OpResult.done("not_actually_open");
        ops.mutateWorld = false;
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, () -> world, settings, 10, 4.5);

        assertEquals(NavBlockExecutor.TickResult.NEEDS_REPLAN,
                executor.tick(new FakeNavPlayer(0.5, 1.0, 0.5), path, 1));
        assertEquals(NavBlockExecutor.REASON_REVALIDATE_FAILED, executor.reason());
        assertTrue(executor.detail().contains("door_still_closed"));
    }

    @Test
    void anAlreadyOpenDoorCellIsAValidDoorTarget() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        world.openDoor(1, 1, 0);

        NavPathRevalidator.Check check = NavPathRevalidator.checkBlockOp(
                world,
                settings,
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.DOOR, NavCosts.WALK));
        assertTrue(check.ok, check.detail);
        assertEquals("door_already_open", check.detail);
    }

    @Test
    void exactGoalMayBeTheDoorCell() {
        ExecutorTestWorld world = doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        assertTrue(new NavGoalBlock(1, 1, 0).isValidTarget(world, settings));
        assertFalse(new NavGoalBlock(1, 1, 0).isValidTarget(world, NavTestSupport.walkOnly()));
    }

    static List<NavMove> moves(NavPath path) {
        return path.nodes().stream()
                .skip(1)
                .map(NavPathNode::move)
                .toList();
    }

    static ExecutorTestWorld doorWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-2, 0, -1, 4, 0, 1, NavBlockKind.SOLID);
        builder.fill(-2, 1, -1, 4, 5, 1, NavBlockKind.PASSABLE);
        builder.fill(-2, 1, -1, 4, 5, -1, NavBlockKind.SOLID);
        builder.fill(-2, 1, 1, 4, 5, 1, NavBlockKind.SOLID);
        builder.set(1, 1, 0, NavBlockKind.SOLID);
        builder.set(1, 2, 0, NavBlockKind.SOLID);
        return ExecutorTestWorld.of(builder.build()).door(1, 1, 0);
    }

    static NavPath doorPath() {
        return NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.DOOR, NavCosts.WALK),
                new NavPathNode(2, 1, 0, NavMove.WALK, NavCosts.WALK));
    }
}
