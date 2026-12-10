package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** Baritone best-so-far, segment, budget and cost-validation semantics. */
class AStarBaritoneTest {

    @Test
    void timeoutReturnsBestSoFarAsAnIncompleteSegment() {
        ArrayNavWorld world = NavTestSupport.flat(-80, 80, -80, 80, 0, 4);
        AtomicLong now = new AtomicLong();
        AStarPathfinder finder = new AStarPathfinder(() -> now.addAndGet(1_000L));
        NavSettings settings = NavSettings.builder()
                .timeoutMs(100L)
                .failureTimeoutMs(2_000L)
                .maxNodes(1_000)
                .build();
        NavResult result = finder.find(
                world, 0, 1, 0, new NavGoalBlock(70, 1, 70), settings);
        assertEquals(NavStatus.SEGMENT, result.status());
        assertFalse(result.found());
        assertFalse(result.complete());
        assertTrue(result.hasPath());
        assertFalse(result.path().isEmpty());
        assertTrue(finder.lastBestSoFarUpdates() > 0);
        assertTrue(finder.lastBestSoFarDistance() > AStarPathfinder.MIN_DIST_PATH);
        assertEquals(64, result.expanded(),
                "the first 64-node checkpoint finds a >5-block candidate and the primary deadline applies");
    }

    @Test
    void allSevenCoefficientsKeepABestCandidate() {
        ArrayNavWorld world = NavTestSupport.flat(-80, 80, -80, 80, 0, 4);
        AtomicLong now = new AtomicLong();
        AStarPathfinder finder = new AStarPathfinder(() -> now.addAndGet(1_000L));
        NavSettings settings = NavSettings.builder()
                .timeoutMs(100L)
                .failureTimeoutMs(2_000L)
                .maxNodes(1_000)
                .build();
        NavResult result = finder.find(
                world, 0, 1, 0, new NavGoalBlock(70, 1, 70), settings);
        assertEquals(NavStatus.SEGMENT, result.status());
        assertEquals(AStarPathfinder.COEFFICIENTS.length,
                finder.lastBestSoFarCandidates());
    }

    @Test
    void aShortNonGoalBestIsNotReturned() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-3, 0, -3, 3, 0, 3, NavBlockKind.SOLID);
        builder.fill(-3, 1, -3, 3, 4, 3, NavBlockKind.PASSABLE);
        builder.set(1, 1, 0, NavBlockKind.SOLID);
        builder.set(1, 2, 0, NavBlockKind.SOLID);
        builder.set(-1, 1, 0, NavBlockKind.SOLID);
        builder.set(-1, 2, 0, NavBlockKind.SOLID);
        builder.set(0, 1, 1, NavBlockKind.SOLID);
        builder.set(0, 2, 1, NavBlockKind.SOLID);
        builder.set(0, 1, -1, NavBlockKind.SOLID);
        builder.set(0, 2, -1, NavBlockKind.SOLID);
        ArrayNavWorld world = builder.build();
        NavResult result = new AStarPathfinder().find(
                world, 0, 1, 0, new NavGoalBlock(2, 1, 0), NavSettings.defaults());
        assertEquals(NavStatus.NO_PATH, result.status());
        assertTrue(result.path().isEmpty());
        assertFalse(result.hasPath());
    }

    @Test
    void budgetPolicyFollowsBaritoneFailingFlag() {
        assertFalse(AStarPathfinder.budgetExpired(499, 0, 500, 2_000, true));
        assertFalse(AStarPathfinder.budgetExpired(500, 0, 500, 2_000, true),
                "a failing search may run to the failure budget");
        assertFalse(AStarPathfinder.budgetExpired(1_999, 0, 500, 2_000, true));
        assertTrue(AStarPathfinder.budgetExpired(2_000, 0, 500, 2_000, true));
        assertFalse(AStarPathfinder.budgetExpired(499, 0, 500, 2_000, false));
        assertTrue(AStarPathfinder.budgetExpired(500, 0, 500, 2_000, false),
                "a non-failing search stops at the primary budget");
        assertFalse(AStarPathfinder.budgetExpired(Long.MAX_VALUE / 2, 0, 0, 0, true),
                "primary timeout zero disables both budgets");
    }

    @Test
    void invalidActionCostsAreRejectedAndCostInfIsSkipped() {
        assertTrue(AStarPathfinder.acceptableActionCost(NavCosts.WALK));
        assertTrue(AStarPathfinder.acceptableActionCost(NavCosts.COST_INF - 1.0));
        assertFalse(AStarPathfinder.acceptableActionCost(NavCosts.COST_INF));
        assertThrows(IllegalStateException.class,
                () -> AStarPathfinder.acceptableActionCost(0.0));
        assertThrows(IllegalStateException.class,
                () -> AStarPathfinder.acceptableActionCost(-1.0));
        assertThrows(IllegalStateException.class,
                () -> AStarPathfinder.acceptableActionCost(Double.NaN));
        assertThrows(IllegalStateException.class,
                () -> AStarPathfinder.acceptableActionCost(Double.POSITIVE_INFINITY));
    }

    @Test
    void segmentResultIsUsableButNotComplete() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(6, 1, 0, NavMove.WALK, NavCosts.WALK));
        NavResult segment = NavResult.segment(path, 7, 3L);
        assertEquals(NavStatus.SEGMENT, segment.status());
        assertTrue(segment.hasPath());
        assertFalse(segment.found());
        assertFalse(segment.complete());
        assertEquals(path, segment.path());
        assertThrows(IllegalArgumentException.class,
                () -> NavResult.segment(NavPath.empty(), 0, 0L));
    }

    @Test
    void defaultFailureBudgetIsTwoSecondsAndPrimaryIsFiveHundred() {
        NavSettings defaults = NavSettings.defaults();
        assertEquals(500L, defaults.timeoutMs());
        assertEquals(2_000L, defaults.failureTimeoutMs());
        assertEquals(AStarPathfinder.TIMEOUT_CHECK_INTERVAL, 64);
        assertEquals(0.01, AStarPathfinder.MIN_IMPROVEMENT);
        assertEquals(5.0, AStarPathfinder.MIN_DIST_PATH);
    }
}
