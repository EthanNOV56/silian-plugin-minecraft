package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Baritone PathExecutor-style guard truth table. */
class NavPathGuardTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void guardConstantsMatchThePathExecutor() {
        assertEquals(2.0, NavPathGuard.MAX_DIST_FROM_PATH, EPSILON);
        assertEquals(3.0, NavPathGuard.MAX_MAX_DIST, EPSILON);
        assertEquals(200, NavPathGuard.MAX_TICKS_AWAY);
        assertEquals(100, NavPathGuard.MOVEMENT_TIMEOUT_TICKS);
        assertEquals(5, NavPathGuard.COST_VERIFICATION_LOOKAHEAD);
        assertEquals(10.0, NavPathGuard.MAX_COST_INCREASE, EPSILON);
        assertEquals(10, NavPathGuard.BLOCK_RESCAN_RADIUS);
        assertEquals(150, NavPathGuard.PLANNING_TICK_LOOKAHEAD);
    }

    @Test
    void moreThanThreeBlocksFromEveryPathNodeCancelsImmediately() {
        NavPath path = walkPath(2);
        NavPathGuard guard = new NavPathGuard(path, NavTestSupport.walkOnly());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 4.5);
        assertEquals(NavPathGuard.REASON_OFF_PATH, guard.tick(player, 1));
        assertTrue(guard.failed());
    }

    @Test
    void distanceBetweenTwoAndThreeBlocksCancelsAfterTwoHundredTicks() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1_000.0));
        NavPathGuard guard = new NavPathGuard(path, NavTestSupport.walkOnly());
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 3.0);
        for (int tick = 0; tick < 200; tick++) {
            assertNull(guard.tick(player, 1), "tick " + tick);
        }
        assertEquals(NavPathGuard.REASON_OFF_PATH, guard.tick(player, 1));
    }

    @Test
    void movementTimeoutUsesTheOriginalCostPlusOneHundredTicks() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 1.0));
        NavPathGuard guard = new NavPathGuard(path, NavTestSupport.walkOnly());
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.0, 0.5);
        for (int tick = 0; tick < 102; tick++) {
            assertNull(guard.tick(player, 1), "tick " + tick);
        }
        assertEquals(NavPathGuard.REASON_MOVEMENT_TIMEOUT, guard.tick(player, 1));
    }

    @Test
    void currentEdgeBecomingImpossibleCancels() {
        ArrayNavWorld world = flat();
        NavPath path = walkPath(1);
        NavWorldProvider provider = () -> NavTestSupport.withCell(
                world, 1, 1, 0, NavBlockKind.SOLID);
        NavPathGuard guard = new NavPathGuard(path, NavTestSupport.walkOnly(), provider);
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertEquals(NavPathGuard.REASON_COST_INF, guard.tick(player, 1));
    }

    @Test
    void lookaheadRejectsAnImpossibleFutureEdge() {
        ArrayNavWorld world = flat();
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, NavCosts.WALK),
                new NavPathNode(2, 1, 0, NavMove.WALK, NavCosts.WALK),
                new NavPathNode(3, 1, 0, NavMove.WALK, NavCosts.WALK));
        NavWorldProvider provider = () -> NavTestSupport.withCell(
                world, 2, 1, 0, NavBlockKind.SOLID);
        NavPathGuard guard = new NavPathGuard(path, NavTestSupport.walkOnly(), provider);
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertEquals(NavPathGuard.REASON_COST_INF, guard.tick(player, 1));
    }

    @Test
    void currentCostIncreaseAboveTenCancels() {
        ArrayNavWorld world = NavTestSupport.withCell(
                flat(), 1, 1, 0, NavBlockKind.SOLID);
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.MINE, 1.0));
        NavWorld breakable = new BreakableWorld(world, 20.0);
        NavPathGuard guard = new NavPathGuard(
                path, NavTestSupport.mineOnly(), () -> breakable);
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertEquals(NavPathGuard.REASON_COST_INCREASE, guard.tick(player, 1));
    }

    @Test
    void lookaheadStopsAtAnUnexecutedBlockOperation() {
        ArrayNavWorld world = NavTestSupport.withCell(
                NavTestSupport.flat(-2, 2, -2, 2, 0, 4), 2, 1, 0, NavBlockKind.SOLID);
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, NavCosts.WALK),
                new NavPathNode(2, 1, 0, NavMove.MINE, 24.633),
                new NavPathNode(3, 1, 0, NavMove.WALK, NavCosts.WALK));
        NavWorld breakable = new BreakableWorld(world, 20.0);
        NavSettings settings = NavTestSupport.mineOnly().withAvoidDangerAdjacent(false);
        NavPathGuard guard = new NavPathGuard(path, settings, () -> breakable);
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.0, 0.5);
        // The WALK after the MINE is unloaded in this snapshot. Without the
        // block-op break the guard would report COST_INF before the MINE ran.
        assertNull(guard.tick(player, 1));
    }

    @Test
    void completedCurrentBlockOperationDoesNotRejectItself() {
        ArrayNavWorld world = NavTestSupport.withCell(
                flat(), 1, 1, 0, NavBlockKind.SOLID);
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.MINE, 24.633));
        NavWorld breakable = new BreakableWorld(world, 20.0);
        NavPathGuard guard = new NavPathGuard(
                path, NavTestSupport.mineOnly(), () -> breakable);
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertNull(guard.tick(player, 1, true));
    }

    @Test
    void blockRescanDetectsAChangedMineTargetAndRefreshesRemainingSets() {
        ArrayNavWorld world = NavTestSupport.withCell(
                flat(), 1, 1, 0, NavBlockKind.SOLID);
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.MINE, 24.633));
        AtomicReference<NavWorld> current = new AtomicReference<>(
                new BreakableWorld(world, 20.0));
        NavPathGuard guard = new NavPathGuard(
                path, NavTestSupport.mineOnly(), current::get);
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertNull(guard.tick(player, 0));
        assertTrue(guard.blockScanChanged());
        assertEquals(1, guard.blockScanChanges());
        assertTrue(guard.toBreak().contains(NavNode.key(1, 1, 0)));

        current.set(new BreakableWorld(
                NavTestSupport.withCell(world, 1, 1, 0, NavBlockKind.PASSABLE), 20.0));
        assertNull(guard.tick(player, 0));
        assertEquals(2, guard.blockScanChanges());
        assertFalse(guard.toBreak().contains(NavNode.key(1, 1, 0)));
        assertTrue(guard.toBreak().contains(NavNode.key(1, 2, 0)));
    }

    @Test
    void withoutAWorldOnlyDistanceAndTimeoutRun() {
        NavPath path = walkPath(1);
        NavPathGuard guard = new NavPathGuard(path, NavTestSupport.walkOnly());
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.0, 0.5);
        assertNull(guard.tick(player, 1));
        assertFalse(guard.blockScanChanged());
        assertTrue(guard.toBreak().isEmpty());
        assertTrue(guard.toPlace().isEmpty());
    }

    @Test
    void nullWorldProviderIsSkippedNotFabricated() {
        NavPath path = walkPath(1);
        NavPathGuard guard = new NavPathGuard(
                path, NavTestSupport.walkOnly(), () -> null);
        FakeNavPlayer player = new FakeNavPlayer(0.5, 1.0, 0.5);
        assertNull(guard.tick(player, 1));
    }

    @Test
    void mineTwoCostAndBothBreakCellsPassTheLiveGuard() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -2, 5, 0, 2, NavBlockKind.SOLID);
        builder.fill(0, 1, -2, 5, 5, 2, NavBlockKind.PASSABLE);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 2, 0, NavBlockKind.SOLID);
        ExecutorTestWorld world = ExecutorTestWorld.of(builder.build());
        NavPath path = NavPath.of(
                new NavPathNode(1, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 0, NavMove.MINE_TWO,
                        NavCosts.WALK + 2 * 10.0));
        NavPathGuard guard = new NavPathGuard(
                path, NavTestSupport.digOnly(), () -> world);
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.0, 0.5);

        assertNull(guard.tick(player, 1));
        assertEquals(java.util.Set.of(
                        NavNode.key(2, 1, 0), NavNode.key(2, 2, 0)),
                guard.toBreak());
        assertEquals(java.util.Set.of(), guard.toPlace());
    }

    @Test
    void pillarPlacementCellAndCostPassTheLiveGuard() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -2, 5, 0, 2, NavBlockKind.SOLID);
        builder.fill(0, 1, -2, 5, 5, 2, NavBlockKind.PASSABLE);
        ExecutorTestWorld world = ExecutorTestWorld.of(builder.build());
        world.pillarPlaceable(1, 1, 0);
        NavPath path = NavPath.of(
                new NavPathNode(1, 1, 0, null, 0.0),
                new NavPathNode(1, 2, 0, NavMove.PILLAR,
                        NavCosts.JUMP_UP + NavCosts.JUMP_PENALTY + 20.0));
        NavPathGuard guard = new NavPathGuard(
                path, NavTestSupport.placeOnly(), () -> world);
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.0, 0.5);

        assertNull(guard.tick(player, 1));
        assertEquals(java.util.Set.of(NavNode.key(1, 1, 0)), guard.toPlace());
        assertEquals(java.util.Set.of(), guard.toBreak());
    }

    private static NavPath walkPath(int count) {
        java.util.List<NavPathNode> nodes = new java.util.ArrayList<>();
        nodes.add(new NavPathNode(0, 1, 0, null, 0.0));
        for (int x = 1; x <= count; x++) {
            nodes.add(new NavPathNode(x, 1, 0, NavMove.WALK, NavCosts.WALK));
        }
        return new NavPath(nodes);
    }

    private static ArrayNavWorld flat() {
        return NavTestSupport.flat(-2, 8, -2, 2, 0, 4);
    }

    private record BreakableWorld(NavWorld delegate, double breakCost) implements NavWorld {
        @Override
        public NavBlockKind kindAt(int x, int y, int z) {
            return delegate.kindAt(x, y, z);
        }

        @Override
        public boolean isLoaded(int x, int y, int z) {
            return delegate.isLoaded(x, y, z);
        }

        @Override
        public int minY() {
            return delegate.minY();
        }

        @Override
        public int maxY() {
            return delegate.maxY();
        }

        @Override
        public boolean canBreak(int x, int y, int z) {
            return true;
        }

        @Override
        public double breakCost(int x, int y, int z) {
            return breakCost;
        }
    }
}
