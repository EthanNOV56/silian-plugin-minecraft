package dev.silian.client.nav;

import java.util.Arrays;
import java.util.Objects;

/**
 * Array-backed binary min-heap of {@link NavNode} with decrease-key support.
 *
 * <p>The heap owns each node's {@link NavNode#heapIndex}. A node that is already
 * present is re-sifted in place by {@link #addOrDecrease(NavNode)}, so A* does not
 * need to insert duplicate entries when a cheaper route is found. Nodes are
 * ordered by {@code f} and then by packed coordinate, which keeps equal-cost
 * searches deterministic.
 */
public final class BinaryHeapOpenSet {

    private static final int DEFAULT_CAPACITY = 64;

    private NavNode[] heap;
    private int size;

    /** Creates an open set with the default initial capacity. */
    public BinaryHeapOpenSet() {
        this(DEFAULT_CAPACITY);
    }

    /** Creates an open set with the given initial capacity. */
    public BinaryHeapOpenSet(int initialCapacity) {
        if (initialCapacity < 1) {
            throw new IllegalArgumentException("initialCapacity must be >= 1: " + initialCapacity);
        }
        this.heap = new NavNode[initialCapacity];
    }

    /** Number of queued nodes. */
    public int size() {
        return size;
    }

    /** True when no node is queued. */
    public boolean isEmpty() {
        return size == 0;
    }

    /**
     * Adds {@code node}, or restores heap order if it is already queued.
     *
     * <p>Callers update {@link NavNode#g} and {@link NavNode#f} before invoking
     * this method. A queued node whose key decreased is the normal A*
     * decrease-key case; both directions are sifted so the method also tolerates
     * a key increase.
     *
     * @throws IllegalStateException if {@code heapIndex} claims membership in a
     *     different heap entry
     */
    public void addOrDecrease(NavNode node) {
        Objects.requireNonNull(node, "node");
        if (node.heapIndex >= 0) {
            if (node.heapIndex >= size || heap[node.heapIndex] != node) {
                throw new IllegalStateException("node heapIndex does not belong to this heap");
            }
            siftUp(node.heapIndex);
            siftDown(node.heapIndex);
            return;
        }
        if (size == heap.length) {
            heap = Arrays.copyOf(heap, heap.length * 2);
        }
        heap[size] = node;
        node.heapIndex = size;
        size++;
        siftUp(size - 1);
    }

    /** Removes and returns the least node, or {@code null} when empty. */
    public NavNode poll() {
        if (size == 0) {
            return null;
        }
        NavNode result = heap[0];
        result.heapIndex = -1;
        size--;
        if (size > 0) {
            heap[0] = heap[size];
            heap[0].heapIndex = 0;
            heap[size] = null;
            siftDown(0);
        } else {
            heap[0] = null;
        }
        return result;
    }

    /** Removes all nodes and clears their heap indices. */
    public void clear() {
        for (int i = 0; i < size; i++) {
            heap[i].heapIndex = -1;
            heap[i] = null;
        }
        size = 0;
    }

    private void siftUp(int index) {
        NavNode node = heap[index];
        while (index > 0) {
            int parent = (index - 1) >>> 1;
            if (compare(heap[parent], node) <= 0) {
                break;
            }
            heap[index] = heap[parent];
            heap[index].heapIndex = index;
            index = parent;
        }
        heap[index] = node;
        node.heapIndex = index;
    }

    private void siftDown(int index) {
        NavNode node = heap[index];
        int half = size >>> 1;
        while (index < half) {
            int left = (index << 1) + 1;
            int right = left + 1;
            int best = left;
            if (right < size && compare(heap[right], heap[left]) < 0) {
                best = right;
            }
            if (compare(node, heap[best]) <= 0) {
                break;
            }
            heap[index] = heap[best];
            heap[index].heapIndex = index;
            index = best;
        }
        heap[index] = node;
        node.heapIndex = index;
    }

    private static int compare(NavNode a, NavNode b) {
        int byF = Double.compare(a.f, b.f);
        if (byF != 0) {
            return byF;
        }
        return Long.compare(a.key(), b.key());
    }
}
