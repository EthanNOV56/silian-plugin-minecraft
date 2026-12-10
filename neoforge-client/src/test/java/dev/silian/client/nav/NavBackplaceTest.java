package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * B2b sneak backplace: the only placement face is the support behind the
 * player. Covers the Baritone MovementTraverse cost shape, the no-own-column
 * rule, executor backoff->place->forward ordering and failure/replan.
 */
class NavBackplaceTest {

    private static final double EPSILON = 1.0e-9;

    private final AStarPathfinder pathfinder = new AStarPathfinder();

    @Test
    void backplaceIsGeneratedOnlyWhenTheSourceSupportIsTheOnlyFace() {
        ExecutorTestWorld world = bridgeWorld();
        NavSettings settings = NavTestSupport.backplaceOnly();

        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 1, 1, 0, NavMove.BACKPLACE);

        assertEquals(NavCosts.SNEAK + NavCosts.PLACE, step.cost(), EPSILON);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0),
                1, 1, 0, NavMove.PLACE),
                "the backplace shape must not also be emitted as an ordinary PLACE");
        assertTrue(NavMove.BACKPLACE.isBlockOperation());
        assertTrue(NavMove.BACKPLACE.isPlace());
        assertTrue(NavMove.BACKPLACE.isBackplace());
        assertTrue(NavMove.BACKPLACE.isSneakPlace());
        assertFalse(NavMove.PLACE.isSneakPlace());
        assertFalse(NavMove.BACKPLACE.isPillar());
        assertFalse(NavMove.BACKPLACE.isParkour());
    }

    @Test
    void backplaceIsOptInAndTheLegacyPlaceShapeRemainsWithoutIt() {
        ExecutorTestWorld world = bridgeWorld();
        NavSettings settings = NavTestSupport.placeOnly();

        NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 1, 1, 0, NavMove.PLACE);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0),
                1, 1, 0, NavMove.BACKPLACE));
    }

    @Test
    void backplacePlacementNeverTargetsThePlayersOwnColumn() {
        ExecutorTestWorld world = bridgeWorld();
        NavSettings settings = NavTestSupport.backplaceOnly();

        NavPathRevalidator.Check check = NavPathRevalidator.checkBlockOp(
                world,
                settings,
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.BACKPLACE, 35.385));
        assertTrue(check.ok, check.detail);
        assertEquals(List.of(new NavBlockCell(1, 0, 0)), check.targets);
    }

    @Test
    void backplaceIsRejectedWithoutAPlaceableCellOrAProtectedCell() {
        NavSettings settings = NavTestSupport.backplaceOnly();

        ExecutorTestWorld unplaceable = bridgeWorld().placeableByDefault(false);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(unplaceable, settings, 0, 1, 0),
                1, 1, 0, NavMove.BACKPLACE));

        ExecutorTestWorld protectedCell = bridgeWorld().protect(1, 0, 0);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(protectedCell, settings, 0, 1, 0),
                1, 1, 0, NavMove.BACKPLACE));
    }

    @Test
    void backplaceRejectsLiquidDestinationSourceOrHead() {
        NavSettings settings = NavTestSupport.backplaceOnly();

        ExecutorTestWorld water = bridgeWorld().set(1, 1, 0, NavBlockKind.WATER);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(water, settings, 0, 1, 0),
                1, 1, 0, NavMove.BACKPLACE));

        ExecutorTestWorld lava = bridgeWorld().set(1, 1, 0, NavBlockKind.LAVA);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(lava, settings, 0, 1, 0),
                1, 1, 0, NavMove.BACKPLACE));

        ExecutorTestWorld blockedHead = bridgeWorld().set(1, 2, 0, NavBlockKind.SOLID);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(blockedHead, settings, 0, 1, 0),
                1, 1, 0, NavMove.BACKPLACE));

        ExecutorTestWorld sourceWater = bridgeWorld().set(0, 1, 0, NavBlockKind.WATER);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(sourceWater, settings, 0, 1, 0),
                1, 1, 0, NavMove.BACKPLACE));
    }

    @Test
    void backplaceRejectsAMissingSourceSupport() {
        ExecutorTestWorld world = bridgeWorld().set(0, 0, 0, NavBlockKind.PASSABLE);
        NavSettings settings = NavTestSupport.backplaceOnly();

        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0),
                1, 1, 0, NavMove.BACKPLACE));
    }

    @Test
    void astarFindsAndRevalidatesTheBackplaceRoute() {
        ExecutorTestWorld world = bridgeWorld();
        NavSettings settings = NavTestSupport.backplaceOnly();
        NavGoalBlock goal = new NavGoalBlock(1, 1, 0);

        assertTrue(goal.isValidTarget(world, settings));
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);

        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(1, result.path().size() - 1);
        assertEquals(NavMove.BACKPLACE, result.path().nodes().get(1).move());
        assertTrue(result.path().requiresExecutorRevalidation());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());

        NavPathRevalidator.Result before = NavPathRevalidator.revalidate(
                world, settings, result.path(), 0);
        assertTrue(before.valid(), before.reason() + "@" + before.failedIndex());
        NavPathRevalidator.Result anchored = NavPathRevalidator.revalidate(
                world, settings, result.path(), 1);
        assertTrue(anchored.valid(), anchored.reason() + "@" + anchored.failedIndex());

        // Before the block exists the target is not yet an anchor.
        NavPathRevalidator.Result target = NavPathRevalidator.revalidate(
                world, settings, result.path(), 2);
        assertEquals(NavPathRevalidator.REASON_ANCHOR_INVALID, target.reason());

        world.set(1, 0, 0, NavBlockKind.SOLID);
        NavPathRevalidator.Result afterPlacement = NavPathRevalidator.revalidate(
                world, settings, result.path(), 2);
        assertTrue(afterPlacement.valid(),
                afterPlacement.reason() + "@" + afterPlacement.failedIndex());
    }

    @Test
    void executorWaitsForBackoffThenPlacesAndRevalidates() {
        ExecutorTestWorld world = bridgeWorld();
        NavSettings settings = NavTestSupport.backplaceOnly();
        NavPath path = backplacePath();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.placeStart = OpResult.done("placed");
        NavBlockExecutor executor = new NavBlockExecutor(ops, () -> world, settings, 10, 4.5);

        FakeNavPlayer tooClose = new FakeNavPlayer(1.5, 1.0, 0.5);
        assertEquals(NavBlockExecutor.TickResult.PAUSED, executor.tick(tooClose, path, 1));
        assertTrue(executor.backingOff());
        assertEquals(0, ops.placeCalls, "no placement may be sent before backing off");

        FakeNavPlayer behind = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertEquals(NavBlockExecutor.TickResult.DONE, executor.tick(behind, path, 1));
        assertFalse(executor.backingOff());
        assertEquals(1, ops.placeCalls);
        assertEquals(1, ops.calls.get(0).x());
        assertEquals(0, ops.calls.get(0).y());
        assertEquals(0, ops.calls.get(0).z());
        assertTrue(world.isLoaded(1, 0, 0));
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, 0, 0));
    }

    @Test
    void executorReportsNeedsReplanForRejectedPlacement() {
        ExecutorTestWorld world = bridgeWorld();
        NavSettings settings = NavTestSupport.backplaceOnly();
        NavPath path = backplacePath();
        FakeNavBlockOps ops = FakeNavBlockOps.rejecting(world, "no_throwaway");
        NavBlockExecutor executor = new NavBlockExecutor(ops, () -> world, settings, 10, 4.5);

        assertEquals(NavBlockExecutor.TickResult.NEEDS_REPLAN,
                executor.tick(new FakeNavPlayer(0.5, 1.0, 0.5), path, 1));
        assertEquals(NavBlockExecutor.REASON_BLOCK_OP_REJECTED, executor.reason());
    }

    @Test
    void executorTimesOutWhenThePlayerNeverBacksOff() {
        ExecutorTestWorld world = bridgeWorld();
        NavSettings settings = NavTestSupport.backplaceOnly();
        NavPath path = backplacePath();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = new NavBlockExecutor(ops, () -> world, settings, 2, 4.5);

        FakeNavPlayer tooClose = new FakeNavPlayer(1.5, 1.0, 0.5);
        assertEquals(NavBlockExecutor.TickResult.PAUSED, executor.tick(tooClose, path, 1));
        assertEquals(NavBlockExecutor.TickResult.PAUSED, executor.tick(tooClose, path, 1));
        assertEquals(NavBlockExecutor.TickResult.NEEDS_REPLAN,
                executor.tick(tooClose, path, 1));
        assertEquals(NavBlockExecutor.REASON_BACKPLACE_NOT_BACKED_OFF, executor.reason());
        assertEquals(0, ops.placeCalls);
    }

    @Test
    void followerMovesForwardOnlyAfterTheOperationIsComplete() {
        NavSettings settings = NavTestSupport.backplaceOnly();
        NavPath path = backplacePath();
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        NavPathFollower pausedFollower = new NavPathFollower(
                path, NavFollowerSettings.defaults());
        NavInput pending = pausedFollower.tick(player);
        assertTrue(pending.stop(), "an unexecuted block operation must pause");

        // The live engine runs the executor before the follower, so completion
        // is already recorded when this follower first sees the waypoint.
        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        follower.completeBlockOperation(1);
        NavInput forward = follower.tick(player);
        assertFalse(forward.stop());
        assertTrue(forward.dx() > 0.99);
        assertEquals(0.0, forward.dz(), EPSILON);
    }

    static NavPath backplacePath() {
        return NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.BACKPLACE,
                        NavCosts.SNEAK + NavCosts.PLACE));
    }

    /**
     * A one-wide ledge ending at x=0. The destination floor at x=1 is missing
     * and every non-source face is air, so the source support (0,0,0) is the
     * only block the bridge can be placed against.
     */
    static ExecutorTestWorld bridgeWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-3, -1, -2, 5, 6, 2, NavBlockKind.PASSABLE);
        builder.fill(-2, 0, 0, 0, 0, 0, NavBlockKind.SOLID);
        return ExecutorTestWorld.of(builder.build());
    }
}
