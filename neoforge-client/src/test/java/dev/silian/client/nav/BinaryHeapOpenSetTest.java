package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

class BinaryHeapOpenSetTest {

    @Test
    void newHeapIsEmpty() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        assertTrue(heap.isEmpty());
        assertEquals(0, heap.size());
        assertNull(heap.poll());
    }

    @Test
    void pollReturnsNodesInFOrder() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        heap.addOrDecrease(node(1, 9.0));
        heap.addOrDecrease(node(2, 3.0));
        heap.addOrDecrease(node(3, 7.0));
        heap.addOrDecrease(node(4, 1.0));
        assertEquals(4, heap.size());
        assertEquals(1.0, heap.poll().f);
        assertEquals(3.0, heap.poll().f);
        assertEquals(7.0, heap.poll().f);
        assertEquals(9.0, heap.poll().f);
        assertTrue(heap.isEmpty());
    }

    @Test
    void decreaseKeySiftsTheNodeToTheFront() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        NavNode late = node(1, 10.0);
        heap.addOrDecrease(node(0, 1.0));
        heap.addOrDecrease(late);
        heap.addOrDecrease(node(2, 5.0));
        late.f = 0.5;
        heap.addOrDecrease(late);
        assertEquals(3, heap.size());
        assertEquals(0.5, heap.poll().f);
        assertEquals(1.0, heap.poll().f);
    }

    @Test
    void decreasingTheSameNodeTwiceKeepsOneEntry() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        NavNode node = node(0, 10.0);
        heap.addOrDecrease(node);
        node.f = 6.0;
        heap.addOrDecrease(node);
        node.f = 2.0;
        heap.addOrDecrease(node);
        assertEquals(1, heap.size());
        assertEquals(2.0, heap.poll().f);
        assertTrue(heap.isEmpty());
    }

    @Test
    void increaseKeyIsAlsoReordered() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        NavNode node = node(0, 1.0);
        heap.addOrDecrease(node);
        heap.addOrDecrease(node(1, 2.0));
        node.f = 50.0;
        heap.addOrDecrease(node);
        assertEquals(2.0, heap.poll().f);
        assertEquals(50.0, heap.poll().f);
    }

    @Test
    void pollClearsHeapIndex() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        NavNode node = node(0, 1.0);
        heap.addOrDecrease(node);
        assertEquals(0, node.heapIndex);
        heap.poll();
        assertEquals(-1, node.heapIndex);
    }

    @Test
    void addOrDecreaseAfterPollReopensTheNode() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        NavNode node = node(0, 10.0);
        heap.addOrDecrease(node);
        assertEquals(10.0, heap.poll().f);
        assertEquals(-1, node.heapIndex);
        node.f = 4.0;
        heap.addOrDecrease(node);
        assertEquals(1, heap.size());
        assertEquals(4.0, heap.poll().f);
    }

    @Test
    void clearResetsNodesAndSize() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        NavNode a = node(0, 1.0);
        NavNode b = node(1, 2.0);
        heap.addOrDecrease(a);
        heap.addOrDecrease(b);
        heap.clear();
        assertTrue(heap.isEmpty());
        assertEquals(-1, a.heapIndex);
        assertEquals(-1, b.heapIndex);
        assertNull(heap.poll());
    }

    @Test
    void capacityGrowsBeyondInitialSize() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet(2);
        for (int i = 0; i < 200; i++) {
            heap.addOrDecrease(node(i, 200 - i));
        }
        assertEquals(200, heap.size());
        for (int i = 0; i < 200; i++) {
            assertEquals(i + 1.0, heap.poll().f);
        }
        assertTrue(heap.isEmpty());
    }

    @Test
    void equalCostsAreOrderedByPackedCoordinate() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        NavNode c = node(3, 5.0);
        NavNode a = node(1, 5.0);
        NavNode b = node(2, 5.0);
        heap.addOrDecrease(c);
        heap.addOrDecrease(a);
        heap.addOrDecrease(b);
        assertEquals(1, heap.poll().x);
        assertEquals(2, heap.poll().x);
        assertEquals(3, heap.poll().x);
    }

    @Test
    void randomizedInsertAndPollStaysSorted() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet(1);
        Random random = new Random(42L);
        List<NavNode> nodes = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            NavNode node = node(i, random.nextDouble() * 1000.0);
            nodes.add(node);
            heap.addOrDecrease(node);
        }
        nodes.sort(Comparator.comparingDouble(n -> n.f));
        double previous = Double.NEGATIVE_INFINITY;
        for (NavNode expected : nodes) {
            NavNode actual = heap.poll();
            assertTrue(actual.f >= previous);
            previous = actual.f;
            assertEquals(expected.f, actual.f);
        }
        assertTrue(heap.isEmpty());
    }

    @Test
    void invalidHeapIndexIsDetected() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        NavNode foreign = node(0, 1.0);
        foreign.heapIndex = 0;
        assertThrows(IllegalStateException.class, () -> heap.addOrDecrease(foreign));
    }

    @Test
    void negativeCapacityIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new BinaryHeapOpenSet(0));
    }

    private static NavNode node(int x, double f) {
        NavNode node = new NavNode(x, 1, 0);
        node.f = f;
        return node;
    }

    @Test
    void sizeAndIsEmptyTrackPolls() {
        BinaryHeapOpenSet heap = new BinaryHeapOpenSet();
        assertTrue(heap.isEmpty());
        heap.addOrDecrease(node(0, 1.0));
        heap.addOrDecrease(node(1, 2.0));
        assertEquals(2, heap.size());
        assertFalse(heap.isEmpty());
        heap.poll();
        assertEquals(1, heap.size());
        heap.poll();
        assertEquals(0, heap.size());
    }
}
