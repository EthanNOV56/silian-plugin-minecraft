package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import dev.silian.client.nav.NavBlockExecutor.TickResult;

import org.junit.jupiter.api.Test;

/** M4b1b1 pure MINE/PLACE executor state machine against fake block operations. */
class NavBlockExecutorTest {

    private static final NavSettings DIG = NavTestSupport.digOnly();
    private static final NavSettings WALK = NavTestSupport.walkOnly();

    private static NavBlockExecutor executor(
            FakeNavBlockOps ops, FakeNavWorldProvider provider) {
        return new NavBlockExecutor(ops, provider, DIG);
    }

    private static NavBlockExecutor executor(
            FakeNavBlockOps ops, FakeNavWorldProvider provider, int timeoutTicks) {
        return new NavBlockExecutor(ops, provider, DIG, timeoutTicks, 4.5);
    }

    private static TickResult runToTerminal(
            NavBlockExecutor executor, FakeNavPlayer player, NavPath path, int index) {
        TickResult result = executor.tick(player, path, index);
        for (int guard = 0; result == TickResult.PAUSED && guard < 20; guard++) {
            result = executor.tick(player, path, index);
        }
        return result;
    }

    private static void assertReason(NavBlockExecutor executor, String reason) {
        assertTrue(executor.needsReplan(), "expected NEEDS_REPLAN, state=" + executor.state());
        assertEquals(reason, executor.reason());
    }

    // ------------------------------------------------------------------
    // Idle / argument contract
    // ------------------------------------------------------------------

    @Test
    void initialStateIsIdle() {
        FakeNavBlockOps ops = new FakeNavBlockOps(NavBlockExecutorFixture.mineWorld());
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(ops.world()));
        assertEquals(NavBlockExecutor.State.IDLE, executor.state());
        assertNull(executor.reason());
        assertNull(executor.detail());
        assertFalse(executor.needsReplan());
        assertFalse(executor.isWaiting());
    }

    @Test
    void noBlockOperationReturnsIdle() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        TickResult result = executor.tick(
                NavBlockExecutorFixture.player(),
                NavBlockExecutorFixture.walkPath(2),
                1);
        assertEquals(TickResult.IDLE, result);
        assertEquals(NavBlockExecutor.State.IDLE, executor.state());
        assertEquals(0, ops.calls.size());
    }

    @Test
    void emptyPathReturnsIdle() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.IDLE,
                executor.tick(NavBlockExecutorFixture.player(), NavPath.empty(), 0));
    }

    @Test
    void nodeIndexAtPathSizeReturnsIdle() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.walkPath(1);
        assertEquals(
                TickResult.IDLE,
                executor.tick(NavBlockExecutorFixture.player(), path, path.size()));
    }

    @Test
    void nullPlayerRejected() {
        FakeNavBlockOps ops = new FakeNavBlockOps(NavBlockExecutorFixture.mineWorld());
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(ops.world()));
        assertThrows(
                NullPointerException.class,
                () -> executor.tick(null, NavBlockExecutorFixture.minePath(), 1));
    }

    @Test
    void nullPathRejected() {
        FakeNavBlockOps ops = new FakeNavBlockOps(NavBlockExecutorFixture.mineWorld());
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(ops.world()));
        assertThrows(
                NullPointerException.class,
                () -> executor.tick(NavBlockExecutorFixture.player(), null, 1));
    }

    @Test
    void negativeNodeIndexRejected() {
        FakeNavBlockOps ops = new FakeNavBlockOps(NavBlockExecutorFixture.mineWorld());
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(ops.world()));
        assertThrows(
                IllegalArgumentException.class,
                () -> executor.tick(NavBlockExecutorFixture.player(), NavBlockExecutorFixture.minePath(), -1));
    }

    @Test
    void nodeIndexPastSizeRejected() {
        FakeNavBlockOps ops = new FakeNavBlockOps(NavBlockExecutorFixture.mineWorld());
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(ops.world()));
        NavPath path = NavBlockExecutorFixture.minePath();
        assertThrows(
                IllegalArgumentException.class,
                () -> executor.tick(
                        NavBlockExecutorFixture.player(), path, path.size() + 1));
    }

    @Test
    void timeoutMustBePositive() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        assertThrows(
                IllegalArgumentException.class,
                () -> new NavBlockExecutor(ops, new FakeNavWorldProvider(world), DIG, 0, 4.5));
    }

    @Test
    void reachMustBePositiveAndFinite() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        assertThrows(
                IllegalArgumentException.class,
                () -> new NavBlockExecutor(ops, new FakeNavWorldProvider(world), DIG, 200, 0.0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new NavBlockExecutor(
                        ops, new FakeNavWorldProvider(world), DIG, 200, Double.NaN));
    }

    @Test
    void defaultBudgetAndReachAreDocumentedValues() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = new NavBlockExecutor(ops, new FakeNavWorldProvider(world));
        assertEquals(NavBlockExecutor.DEFAULT_TIMEOUT_TICKS, executor.timeoutTicks());
        assertEquals(NavBlockExecutor.DEFAULT_MAX_REACH, executor.maxReachBlocks());
        assertTrue(executor.settings().allowBreak());
        assertTrue(executor.settings().allowPlace());
    }

    @Test
    void blockOperationAtPathStartIsUnsupported() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath malformed = NavPath.of(
                new NavPathNode(0, 1, 0, NavMove.MINE, 1.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(NavBlockExecutorFixture.player(), malformed, 0));
        assertReason(executor, NavBlockExecutor.REASON_UNSUPPORTED_MOVE);
        assertEquals(0, ops.calls.size());
    }

    // ------------------------------------------------------------------
    // MINE success
    // ------------------------------------------------------------------

    @Test
    void mineAsyncPausesThenDone() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = executor(ops, provider);
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(NavBlockExecutor.State.WAITING, executor.state());
        assertTrue(executor.isWaiting());
        assertEquals(0, executor.waitingTicks());
        assertEquals(List.of(new FakeNavBlockOps.Call(false, 1, 1, 0)), ops.calls);

        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        assertEquals(NavBlockExecutor.State.DONE, executor.state());
        assertFalse(executor.isWaiting());
        assertNull(executor.reason());
        assertEquals(0, executor.waitingTicks());
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 1, 0));
    }

    @Test
    void mineImmediateDoneRunsBreakAtTargetCell() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.DONE,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertEquals(List.of(new FakeNavBlockOps.Call(false, 1, 1, 0)), ops.calls);
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 1, 0));
    }

    @Test
    void headHeightMineTargetsTheHeadCell() {
        ExecutorTestWorld world = NavBlockExecutorFixture.headWallWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.DONE,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.headMinePath(),
                        1));
        assertEquals(List.of(new FakeNavBlockOps.Call(false, 1, 2, 0)), ops.calls);
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 2, 0));
    }

    @Test
    void mineWorldChangesOnlyWhenTheOperationCompletes() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, 1, 0));
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 1, 0));
    }

    @Test
    void sameIndexAfterDoneDoesNotRunASecondOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        for (int i = 0; i < 5; i++) {
            assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        }
        assertEquals(1, ops.breakCalls);
        assertEquals(1, ops.calls.size());
    }

    @Test
    void mineThenWalkRevalidationPassesAndResumesMovement() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenWalkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = executor(ops, provider);
        NavPath path = NavBlockExecutorFixture.mineThenWalkPath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        assertEquals(TickResult.IDLE, executor.tick(player, path, 2));
        assertEquals(NavBlockExecutor.State.IDLE, executor.state());
        assertEquals(1, ops.breakCalls);
        assertEquals(2, provider.calls, "preflight + post-operation revalidation");
    }

    @Test
    void mineAsFinalWaypointIsDoneAfterLiveRevalidation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        assertEquals(
                TickResult.DONE,
                executor.tick(NavBlockExecutorFixture.player(), path, 1));
        assertFalse(executor.needsReplan());
    }

    @Test
    void mineThenPlaceAlternatesWithRevalidationBetweenOperations() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenPlaceWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = executor(ops, provider);
        NavPath path = NavBlockExecutorFixture.mineThenPlacePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        assertEquals(TickResult.DONE, runToTerminal(executor, player, path, 1));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 1, 0));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(2, 0, 0));
        assertEquals(2, provider.calls);

        assertEquals(TickResult.DONE, runToTerminal(executor, player, path, 2));
        assertEquals(NavBlockKind.SOLID, world.kindAt(2, 0, 0));
        assertEquals(
                List.of(
                        new FakeNavBlockOps.Call(false, 1, 1, 0),
                        new FakeNavBlockOps.Call(true, 2, 0, 0)),
                ops.calls);
        assertEquals(4, provider.calls);
        assertEquals(NavBlockExecutor.State.DONE, executor.state());
    }

    @Test
    void consecutiveMinesExecuteOneAtATime() {
        ExecutorTestWorld world = NavBlockExecutorFixture.twoMineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = executor(ops, provider);
        NavPath path = NavBlockExecutorFixture.twoMinePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        assertEquals(TickResult.DONE, runToTerminal(executor, player, path, 1));
        assertEquals(1, ops.breakCalls);
        assertEquals(TickResult.DONE, runToTerminal(executor, player, path, 2));
        assertEquals(2, ops.breakCalls);
        assertEquals(
                List.of(
                        new FakeNavBlockOps.Call(false, 1, 1, 0),
                        new FakeNavBlockOps.Call(false, 2, 1, 0)),
                ops.calls);
        assertEquals(4, provider.calls);
    }

    @Test
    void skippingAnUnexecutedBlockOperationIsStale() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenPlaceWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.mineThenPlacePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        assertEquals(TickResult.CANCELLED, executor.tick(player, path, 3));
        assertEquals(NavBlockExecutor.State.CANCELLED, executor.state());
        assertEquals(NavBlockExecutor.REASON_STALE, executor.reason());
        assertEquals(1, ops.breakCalls);
    }

    @Test
    void backwardsIndexAfterDoneIsStale() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        assertEquals(TickResult.CANCELLED, executor.tick(player, path, 0));
        assertEquals(NavBlockExecutor.REASON_STALE, executor.reason());
    }

    @Test
    void newPathAfterDoneResetsAndRunsTheNewOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath first = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.DONE, runToTerminal(executor, player, first, 1));
        world.set(1, 1, 0, NavBlockKind.SOLID);
        NavPath second = NavBlockExecutorFixture.minePath();
        assertEquals(TickResult.PAUSED, executor.tick(player, second, 1));
        assertEquals(2, ops.breakCalls);
    }

    // ------------------------------------------------------------------
    // PLACE success
    // ------------------------------------------------------------------

    @Test
    void placeAsyncPausesThenDoneAtTheSupportCell() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.bridgePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 0, 0));
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, 0, 0));
        assertEquals(List.of(new FakeNavBlockOps.Call(true, 1, 0, 0)), ops.calls);
    }

    @Test
    void immediatePlaceReportsDone() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.DONE,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.bridgePath(),
                        1));
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, 0, 0));
    }

    @Test
    void stepUpPlacementTargetsTheSupportAtOriginLevel() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeStepUpWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.DONE,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.stepUpPath(),
                        1));
        assertEquals(List.of(new FakeNavBlockOps.Call(true, 1, 1, 0)), ops.calls);
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, 1, 0));
    }

    @Test
    void placeThenWalkRevalidationPassesAndResumesMovement() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.bridgeThenWalkPath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        assertEquals(TickResult.IDLE, executor.tick(player, path, 2));
        assertFalse(executor.needsReplan());
    }

    // ------------------------------------------------------------------
    // Operation failures
    // ------------------------------------------------------------------

    @Test
    void rejectedOperationNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.rejecting(world, "inventory_empty");
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_REJECTED);
        assertEquals("inventory_empty", executor.detail());
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, 1, 0));
    }

    @Test
    void failedOperationNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.failing(world, "session_failed");
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_FAILED);
        assertEquals("session_failed", executor.detail());
    }

    @Test
    void adapterTimeoutResultNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.breakStart = OpResult.timeout("server_timeout");
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_TIMEOUT);
        assertEquals("server_timeout", executor.detail());
    }

    @Test
    void pollTimeoutNeedsReplanAndCancelsTheAdapter() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.defaultPoll = OpResult.accepted("still_running");
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world), 3);
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_TIMEOUT);
        assertEquals(1, ops.cancelCalls);
        assertTrue(ops.cancelled);
        assertEquals(1, ops.breakCalls);
    }

    @Test
    void busyAdapterIsWaitedForWithoutSendingASecondOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.busy = true;
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(NavBlockExecutor.State.WAITING, executor.state());
        assertEquals(0, ops.breakCalls);
        assertEquals(0, ops.calls.size());

        ops.busy = false;
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(1, ops.breakCalls);
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
    }

    @Test
    void busyAdapterThatNeverFreesTimesOut() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.busy = true;
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world), 2);
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_TIMEOUT);
        assertEquals(1, ops.cancelCalls);
        assertEquals(0, ops.calls.size());
    }

    @Test
    void throwingStartIsContainedAsAdapterException() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.throwOnStart = new IllegalStateException("boom");
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertTrue(executor.detail().contains("boom"));
    }

    @Test
    void throwingPollIsContainedAsAdapterException() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        ops.throwOnPoll = new IllegalStateException("poll boom");
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertTrue(executor.detail().contains("poll boom"));
    }

    @Test
    void nullStartResultIsAnAdapterException() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.breakStart = null;
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertEquals("null_operation_result", executor.detail());
    }

    @Test
    void nullPollResultIsAnAdapterException() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.defaultPoll = null;
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertEquals("poll_null_result", executor.detail());
    }

    @Test
    void nullWorldProviderIsRejectedBeforeAnyOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = new NavBlockExecutor(ops, () -> null, DIG);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_WORLD_UNAVAILABLE);
        assertEquals("world_unavailable", executor.detail());
        assertEquals(0, ops.calls.size());
    }

    // ------------------------------------------------------------------
    // Live preflight failures
    // ------------------------------------------------------------------

    @Test
    void mineTargetChangedBeforeTheOperationNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_TARGET_CHANGED);
        assertEquals(0, ops.breakCalls);
    }

    @Test
    void protectedMineTargetIsRejectedBeforeTheOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.protect(1, 1, 0);
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_REJECTED);
        assertEquals("protected", executor.detail());
        assertEquals(0, ops.breakCalls);
    }

    @Test
    void unbreakableMineTargetIsRejectedBeforeTheOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.unbreakable(1, 1, 0);
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_REJECTED);
        assertEquals("unbreakable", executor.detail());
        assertEquals(0, ops.breakCalls);
    }

    @Test
    void mineDisabledBySettingsIsRejectedBeforeTheOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), WALK);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_REJECTED);
        assertEquals("break_disabled", executor.detail());
        assertEquals(0, ops.breakCalls);
    }

    @Test
    void placeDisabledBySettingsIsRejectedBeforeTheOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), WALK);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.bridgePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_REJECTED);
        assertEquals("place_disabled", executor.detail());
        assertEquals(0, ops.placeCalls);
    }

    @Test
    void occupiedPlacementCellNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.set(1, 0, 0, NavBlockKind.SOLID);
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.bridgePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_TARGET_CHANGED);
        assertEquals(0, ops.placeCalls);
    }

    @Test
    void unplaceableCellIsRejectedBeforeTheOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.unplaceable(1, 0, 0);
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.bridgePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_REJECTED);
        assertEquals("place_refused", executor.detail());
        assertEquals(0, ops.placeCalls);
    }

    @Test
    void protectedPlacementCellIsRejectedBeforeTheOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.protect(1, 0, 0);
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.bridgePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_REJECTED);
        assertEquals("protected", executor.detail());
    }

    @Test
    void outOfReachTargetNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        FakeNavPlayer player = new FakeNavPlayer(10.5, 1.0, 10.5);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(player, NavBlockExecutorFixture.minePath(), 1));
        assertReason(executor, NavBlockExecutor.REASON_OUT_OF_REACH);
        assertEquals(0, ops.breakCalls);
    }

    @Test
    void tightConfiguredReachRejectsAnAdjacentBlock() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), DIG, 200, 0.5);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_OUT_OF_REACH);
    }

    @Test
    void generousConfiguredReachAllowsAnAdjacentBlock() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), DIG, 200, 2.0);
        assertEquals(
                TickResult.DONE,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
    }

    // ------------------------------------------------------------------
    // Post-operation revalidation failures
    // ------------------------------------------------------------------

    @Test
    void doneWithoutWorldUpdateFailsRevalidation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        ops.mutateWorld = false;
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_REVALIDATE_FAILED);
        assertTrue(executor.detail().contains("anchor_invalid"));
    }

    @Test
    void laterWalkEdgeInvalidatedByTheOperationNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenWalkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.afterBreakDone = () -> world.set(2, 1, 0, NavBlockKind.SOLID);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.mineThenWalkPath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_REVALIDATE_FAILED);
        assertTrue(executor.detail().contains("edge_invalid"));
    }

    @Test
    void laterMineTargetInvalidatedByTheOperationNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.twoMineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.afterBreakDone = () -> world.set(2, 1, 0, NavBlockKind.PASSABLE);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.twoMinePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_REVALIDATE_FAILED);
        assertTrue(executor.detail().contains("target_changed"));
    }

    @Test
    void finalOperationLeavingAnInvalidAnchorNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        ops.afterBreakDone = () -> world.set(1, 2, 0, NavBlockKind.SOLID);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_REVALIDATE_FAILED);
        assertTrue(executor.detail().contains("anchor_invalid"));
    }

    // ------------------------------------------------------------------
    // Cancel / stale / terminal states
    // ------------------------------------------------------------------

    @Test
    void deadPlayerCancelsBeforeStartingAnOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        FakeNavPlayer player = NavBlockExecutorFixture.player().dead(true);
        assertEquals(
                TickResult.CANCELLED,
                executor.tick(player, NavBlockExecutorFixture.minePath(), 1));
        assertEquals(NavBlockExecutor.State.CANCELLED, executor.state());
        assertEquals(NavBlockExecutor.REASON_CANCELLED, executor.reason());
        assertEquals(0, ops.calls.size());
    }

    @Test
    void openScreenCancelsBeforeStartingAnOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        FakeNavPlayer player = NavBlockExecutorFixture.player().screenOpen(true);
        assertEquals(
                TickResult.CANCELLED,
                executor.tick(player, NavBlockExecutorFixture.minePath(), 1));
        assertEquals(0, ops.calls.size());
    }

    @Test
    void deadPlayerWhileWaitingCancelsTheInFlightOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        player.dead(true);
        assertEquals(TickResult.CANCELLED, executor.tick(player, path, 1));
        assertEquals(1, ops.cancelCalls);
        assertEquals(NavBlockExecutor.State.CANCELLED, executor.state());
    }

    @Test
    void explicitCancelWhileIdleIsTerminal() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        executor.cancel();
        assertEquals(NavBlockExecutor.State.CANCELLED, executor.state());
        assertEquals(NavBlockExecutor.REASON_CANCELLED, executor.reason());
        assertEquals(0, ops.cancelCalls);
        assertEquals(
                TickResult.CANCELLED,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
    }

    @Test
    void explicitCancelWhileWaitingCancelsTheAdapterOnce() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        executor.cancel();
        assertEquals(1, ops.cancelCalls);
        assertEquals(NavBlockExecutor.State.CANCELLED, executor.state());
        executor.cancel();
        assertEquals(1, ops.cancelCalls, "cancel is idempotent");
        assertEquals(TickResult.CANCELLED, executor.tick(player, path, 1));
    }

    @Test
    void needsReplanIsTerminal() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.rejecting(world, "no");
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertEquals(1, ops.breakCalls);
        assertTrue(executor.needsReplan());
    }

    @Test
    void cancelledIsTerminal() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        executor.cancel();
        assertEquals(
                TickResult.CANCELLED,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertEquals(
                TickResult.CANCELLED,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
    }

    @Test
    void differentPathWhileWaitingIsStaleAndCancelsTheAdapter() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        NavPath replacement = NavBlockExecutorFixture.minePath();
        assertEquals(TickResult.CANCELLED, executor.tick(player, replacement, 1));
        assertEquals(NavBlockExecutor.REASON_STALE, executor.reason());
        assertEquals(1, ops.cancelCalls);
    }

    @Test
    void advancedIndexWhileWaitingIsStaleAndCancelsTheAdapter() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenWalkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.mineThenWalkPath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.CANCELLED, executor.tick(player, path, 2));
        assertEquals(NavBlockExecutor.REASON_STALE, executor.reason());
        assertEquals(1, ops.cancelCalls);
    }

    @Test
    void everyOperationRevalidatesAgainstAFreshWorldRead() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenPlaceWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = executor(ops, provider);
        NavPath path = NavBlockExecutorFixture.mineThenPlacePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.DONE, runToTerminal(executor, player, path, 1));
        assertEquals(2, provider.calls, "one preflight and one post-op read");
        assertEquals(TickResult.DONE, runToTerminal(executor, player, path, 2));
        assertEquals(4, provider.calls, "each operation re-reads and revalidates");
    }

    @Test
    void waitingTickCounterAdvancesOnPendingPolls() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.defaultPoll = OpResult.accepted("pending");
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(0, executor.waitingTicks());
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(1, executor.waitingTicks());
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(2, executor.waitingTicks());
    }

    // ------------------------------------------------------------------
    // Adapter / world exception containment (review P1)
    // ------------------------------------------------------------------

    @Test
    void isBusyExceptionIsContainedAsAdapterException() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.throwOnBusy = new IllegalStateException("busy boom");
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertTrue(executor.detail().contains("busy boom"));
        assertEquals(0, ops.breakCalls);
    }

    @Test
    void providerExceptionAtPreflightIsContained() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        provider.throwOnCall = 1;
        NavBlockExecutor executor = executor(ops, provider);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertTrue(executor.detail().contains("world_exception:provider boom"));
        assertEquals(0, ops.calls.size());
    }

    @Test
    void providerExceptionAtRevalidationIsContained() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        provider.throwOnCall = 2;
        NavBlockExecutor executor = executor(ops, provider);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertTrue(executor.detail().contains("world_exception:provider boom"));
        assertEquals(2, provider.calls);
    }

    @Test
    void nullProviderAtPreflightIsWorldUnavailable() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        provider.nullOnCall = 1;
        NavBlockExecutor executor = executor(ops, provider);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_WORLD_UNAVAILABLE);
        assertEquals("world_unavailable", executor.detail());
        assertEquals(0, ops.calls.size());
    }

    @Test
    void nullProviderAtRevalidationIsWorldUnavailable() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        provider.nullOnCall = 2;
        NavBlockExecutor executor = executor(ops, provider);
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_WORLD_UNAVAILABLE);
        assertEquals("world_unavailable", executor.detail());
    }

    @Test
    void worldReadExceptionAtPreflightIsContained() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.throwOnIsLoaded = new IllegalStateException("world boom");
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.NEEDS_REPLAN,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.minePath(),
                        1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertTrue(executor.detail().contains("preflight_exception:world boom"));
        assertEquals(0, ops.calls.size());
    }

    @Test
    void worldReadExceptionAtRevalidationIsContained() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.mutateWorld = false;
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        world.throwOnKindAt = new IllegalStateException("kind boom");
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertTrue(executor.detail().contains("revalidate_exception:kind boom"));
    }

    @Test
    void cancelExceptionIsContained() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        ops.throwOnCancel = new IllegalStateException("cancel boom");
        executor.cancel();
        assertEquals(NavBlockExecutor.State.CANCELLED, executor.state());
        assertEquals(0, ops.cancelCalls);
    }

    // ------------------------------------------------------------------
    // Async terminal results and P2 hardening
    // ------------------------------------------------------------------

    @Test
    void asyncPollFailedResultNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.pollResults.add(OpResult.failed("async_failed"));
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_FAILED);
        assertEquals("async_failed", executor.detail());
    }

    @Test
    void asyncPollRejectedResultNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.pollResults.add(OpResult.rejected("async_rejected"));
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_REJECTED);
        assertEquals("async_rejected", executor.detail());
    }

    @Test
    void asyncPollTimeoutResultNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.pollResults.add(OpResult.timeout("async_timeout"));
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_TIMEOUT);
        assertEquals("async_timeout", executor.detail());
    }

    @Test
    void originAnchorInvalidatedWhileBusyIsDetectedBeforeTheOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.busy = true;
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        world.unload(0, 1, 0);
        ops.busy = false;
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_ANCHOR_INVALID);
        assertEquals(0, ops.breakCalls);
    }

    @Test
    void originAnchorInvalidatedBeforeASecondOperationNeedsReplan() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenPlaceWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.mineThenPlacePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        // The mined destination is the anchor for the PLACE at index 2; remove
        // its support after the first operation.
        world.set(1, 0, 0, NavBlockKind.PASSABLE);
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 2));
        assertReason(executor, NavBlockExecutor.REASON_ANCHOR_INVALID);
        assertEquals(0, ops.placeCalls);
    }

    @Test
    void coldStartSkippingAnEarlierBlockOperationIsStale() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenWalkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.CANCELLED,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.mineThenWalkPath(),
                        2));
        assertEquals(NavBlockExecutor.REASON_STALE, executor.reason());
        assertEquals(0, ops.calls.size());
    }

    @Test
    void coldStartAtALandWaypointWithoutEarlierOperationsIsIdle() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        assertEquals(
                TickResult.IDLE,
                executor.tick(
                        NavBlockExecutorFixture.player(),
                        NavBlockExecutorFixture.walkPath(2),
                        2));
    }

    @Test
    void newPathAtALaterIndexWithAnEarlierOperationIsStale() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenWalkWorld();
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath first = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.DONE, executor.tick(player, first, 1));
        NavPath replacement = NavBlockExecutorFixture.mineThenWalkPath();
        assertEquals(TickResult.CANCELLED, executor.tick(player, replacement, 2));
        assertEquals(NavBlockExecutor.REASON_STALE, executor.reason());
    }

    @Test
    void isBusyExceptionWhileWaitingForTheAdapterIsContained() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.busy = true;
        NavBlockExecutor executor = executor(ops, new FakeNavWorldProvider(world));
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        ops.throwOnBusy = new IllegalStateException("busy wait boom");
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertReason(executor, NavBlockExecutor.REASON_ADAPTER_EXCEPTION);
        assertTrue(executor.detail().contains("busy wait boom"));
    }

    @Test
    void timeoutAccountingIsStartTickPlusTimeoutPolls() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.defaultPoll = OpResult.accepted("pending");
        NavBlockExecutor executor = executor(
                ops, new FakeNavWorldProvider(world), 2);
        NavPath path = NavBlockExecutorFixture.minePath();
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.PAUSED, executor.tick(player, path, 1));
        assertEquals(TickResult.NEEDS_REPLAN, executor.tick(player, path, 1));
        assertEquals(2, ops.pollCalls);
        assertReason(executor, NavBlockExecutor.REASON_BLOCK_OP_TIMEOUT);
    }
}
