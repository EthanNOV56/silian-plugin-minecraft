package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class NavPathTest {

    @Test
    void emptyPathHasNoWaypointsAndZeroCost() {
        NavPath empty = NavPath.empty();
        assertTrue(empty.isEmpty());
        assertEquals(0, empty.size());
        assertEquals(0.0, empty.totalCost());
        assertNull(empty.start());
        assertNull(empty.end());
    }

    @Test
    void totalCostIsTheSumOfEdgeCosts() {
        NavPath path = new NavPath(List.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 4.633),
                new NavPathNode(2, 1, 0, NavMove.SPRINT, 3.564)));
        assertEquals(8.197, path.totalCost(), 1.0e-9);
        assertEquals(3, path.size());
        assertEquals(0, path.start().x());
        assertEquals(2, path.end().x());
    }

    @Test
    void constructorCopiesTheInputList() {
        List<NavPathNode> source = new ArrayList<>();
        source.add(new NavPathNode(0, 1, 0, null, 0.0));
        NavPath path = new NavPath(source);
        source.clear();
        assertEquals(1, path.size());
        assertThrows(UnsupportedOperationException.class,
                () -> path.nodes().add(new NavPathNode(1, 1, 0, NavMove.WALK, 4.633)));
    }

    @Test
    void varargsFactoryWorks() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 4.633));
        assertEquals(2, path.size());
        assertEquals(4.633, path.totalCost(), 1.0e-9);
    }

    @Test
    void negativeCostIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new NavPathNode(0, 1, 0, NavMove.WALK, -0.1));
    }

    @Test
    void nonFiniteCostIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new NavPathNode(0, 1, 0, NavMove.WALK, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> new NavPathNode(0, 1, 0, NavMove.WALK, Double.POSITIVE_INFINITY));
    }

    @Test
    void spliceReplacesTheTailAtAMatchingWaypoint() {
        NavPath base = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 4.633),
                new NavPathNode(2, 1, 0, NavMove.WALK, 4.633));
        NavPath next = NavPath.of(
                new NavPathNode(1, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 1, NavMove.WALK, 4.633));
        NavPath spliced = base.splice(1, next);
        assertEquals(3, spliced.size());
        assertEquals(1, spliced.end().x());
        assertEquals(1, spliced.end().z());
        assertEquals(4.633 + 4.633, spliced.totalCost(), 1.0e-9);
        assertEquals(3, base.size(), "the source path is immutable");
    }

    @Test
    void spliceRejectsMismatchedOrInvalidInputs() {
        NavPath base = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 4.633));
        NavPath elsewhere = NavPath.of(
                new NavPathNode(5, 1, 5, null, 0.0),
                new NavPathNode(6, 1, 5, NavMove.WALK, 4.633));
        assertThrows(IllegalArgumentException.class, () -> base.splice(1, elsewhere));
        assertThrows(IllegalArgumentException.class, () -> base.splice(2, base));
        assertThrows(IllegalArgumentException.class, () -> base.splice(-1, base));
        assertThrows(IllegalArgumentException.class, () -> base.splice(1, NavPath.empty()));
    }

    @Test
    void emptySingletonIsShared() {
        assertSame(NavPath.empty(), NavPath.empty());
        assertFalse(NavPath.empty().nodes().iterator().hasNext());
    }

    @Test
    void ordinaryPathsDoNotRequireExecutorRevalidation() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 4.633),
                new NavPathNode(1, 2, 0, NavMove.JUMP_UP, 4.633));
        assertFalse(path.requiresExecutorRevalidation());
        assertFalse(NavPath.empty().requiresExecutorRevalidation());
    }

    @Test
    void mineAndPlacePathsRequireExecutorRevalidation() {
        NavPath mined = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.MINE, 14.633));
        assertTrue(mined.requiresExecutorRevalidation());
        NavPath placed = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.PLACE, 24.633));
        assertTrue(placed.requiresExecutorRevalidation());
    }
}
