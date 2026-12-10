package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavBlockExecutor.TickResult;

import org.junit.jupiter.api.Test;

/**
 * B2a executor behaviour for the two-operation foot+head MINE_TWO edge:
 * head break, live revalidation, foot break, final revalidation.
 */
class NavBlockExecutorTwoOpTest {

    private static final NavSettings DIG = NavTestSupport.digOnly();

    @Test
    void asynchronousMineTwoBreaksHeadThenFootWithALiveCheckBetween() {
        ExecutorTestWorld world = twoBlockWallWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = new NavBlockExecutor(ops, provider, DIG);
        NavPath path = mineTwoPath();

        assertEquals(TickResult.PAUSED, executor.tick(
                new FakeNavPlayer(1.5, 1.0, 0.5), path, 1));
        assertEquals(1, ops.calls.size());
        assertEquals(new FakeNavBlockOps.Call(false, 2, 2, 0), ops.calls.get(0),
                "Baritone mines the destination head first");
        assertEquals(NavBlockKind.SOLID, world.kindAt(2, 2, 0),
                "the async operation is still in flight");

        int callsBefore = provider.calls;
        assertEquals(TickResult.PAUSED, executor.tick(
                new FakeNavPlayer(1.5, 1.0, 0.5), path, 1));
        assertTrue(provider.calls > callsBefore,
                "the executor must read the live world between the two breaks");
        assertEquals(2, ops.calls.size());
        assertEquals(new FakeNavBlockOps.Call(false, 2, 1, 0), ops.calls.get(1));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(2, 2, 0));
        assertEquals(NavBlockKind.SOLID, world.kindAt(2, 1, 0));

        assertEquals(TickResult.DONE, executor.tick(
                new FakeNavPlayer(1.5, 1.0, 0.5), path, 1));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(2, 1, 0));
        assertEquals(2, ops.calls.size());
        assertEquals(TickResult.DONE, executor.tick(
                new FakeNavPlayer(1.5, 1.0, 0.5), path, 1),
                "the completed waypoint must not run a third operation");
        assertEquals(2, ops.calls.size());
    }

    @Test
    void synchronousMineTwoRunsBothBreaksInOneTick() {
        ExecutorTestWorld world = twoBlockWallWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = new NavBlockExecutor(ops, provider, DIG);

        assertEquals(TickResult.DONE, executor.tick(
                new FakeNavPlayer(1.5, 1.0, 0.5), mineTwoPath(), 1));
        assertEquals(2, ops.calls.size());
        assertEquals(new FakeNavBlockOps.Call(false, 2, 2, 0), ops.calls.get(0));
        assertEquals(new FakeNavBlockOps.Call(false, 2, 1, 0), ops.calls.get(1));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(2, 1, 0));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(2, 2, 0));
        assertTrue(provider.calls >= 3,
                "start, between-break and post-completion worlds are read");
    }

    @Test
    void prematureFirstDoneStopsBeforeTheSecondBreak() {
        ExecutorTestWorld world = twoBlockWallWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        ops.mutateWorld = false;
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = new NavBlockExecutor(ops, provider, DIG);

        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(
                new FakeNavPlayer(1.5, 1.0, 0.5), mineTwoPath(), 1));
        assertEquals(1, ops.calls.size(), "the foot break must not be sent");
        assertEquals(NavBlockExecutor.REASON_TARGET_CHANGED, executor.reason());
        assertTrue(executor.detail().contains("completed_cell_still_solid"));
    }

    @Test
    void newlyProtectedFootStopsBeforeTheSecondBreak() {
        ExecutorTestWorld world = twoBlockWallWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        ops.afterBreakDone = () -> world.protect(2, 1, 0);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), DIG);

        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(
                new FakeNavPlayer(1.5, 1.0, 0.5), mineTwoPath(), 1));
        assertEquals(1, ops.calls.size());
        assertEquals(NavBlockExecutor.REASON_BLOCK_OP_REJECTED, executor.reason());
        assertTrue(executor.detail().contains("protected"));
        assertEquals(NavBlockKind.SOLID, world.kindAt(2, 1, 0));
    }

    @Test
    void rejectedSecondBreakRequiresReplan() {
        ExecutorTestWorld world = twoBlockWallWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.pollResults.add(OpResult.done("head_broken"));
        ops.pollResults.add(OpResult.rejected("foot_gone"));
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), DIG);
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.0, 0.5);
        NavPath path = mineTwoPath();

        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertEquals(NavBlockExecutor.REASON_BLOCK_OP_REJECTED, executor.reason());
        assertEquals("foot_gone", executor.detail());
        assertEquals(2, ops.calls.size());
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(2, 2, 0));
        assertEquals(NavBlockKind.SOLID, world.kindAt(2, 1, 0));
    }

    @Test
    void pathFinderMineTwoEdgeExecutesThroughTheWall() {
        ExecutorTestWorld world = twoBlockWallWorld();
        world.defaultBreakCost(0.1);
        NavSettings settings = NavTestSupport.digOnly();
        NavGoal goal = new NavGoalBlock(3, 1, 0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavPath path = result.path();
        int index = -1;
        for (int i = 0; i < path.size(); i++) {
            if (path.nodes().get(i).move() == NavMove.MINE_TWO) {
                index = i;
                break;
            }
        }
        assertTrue(index > 0, "expected a MINE_TWO waypoint in " + path.nodes());

        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), settings);
        assertEquals(TickResult.DONE, executor.tick(
                new FakeNavPlayer(1.5, 1.0, 0.5), path, index));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(2, 1, 0));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(2, 2, 0));
        assertFalse(executor.needsReplan());
    }

    private static NavPath mineTwoPath() {
        return NavPath.of(
                new NavPathNode(1, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 0, NavMove.MINE_TWO, 9.266));
    }

    private static ExecutorTestWorld twoBlockWallWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -2, 5, 0, 2, NavBlockKind.SOLID);
        builder.fill(0, 1, -2, 5, 5, 2, NavBlockKind.PASSABLE);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 2, 0, NavBlockKind.SOLID);
        return ExecutorTestWorld.of(builder.build());
    }
}
