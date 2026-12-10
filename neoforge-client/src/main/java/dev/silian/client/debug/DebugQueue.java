package dev.silian.client.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded, non-blocking hand-off queue between the client tick thread and the
 * debug writer thread. Producers never block: a full queue rejects the task and
 * increments the dropped counter that is exposed in status/stop.
 */
final class DebugQueue<T> {
    private final ArrayBlockingQueue<T> queue;
    private final AtomicLong dropped = new AtomicLong();

    DebugQueue(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    boolean offer(T item) {
        if (queue.offer(item)) {
            return true;
        }
        dropped.incrementAndGet();
        return false;
    }

    T poll(long timeoutMillis) throws InterruptedException {
        return queue.poll(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    T pollNow() {
        return queue.poll();
    }

    int size() {
        return queue.size();
    }

    boolean isEmpty() {
        return queue.isEmpty();
    }

    long dropped() {
        return dropped.get();
    }

    /** Drain everything still queued, reporting the number of discarded tasks. */
    int drainDiscarded() {
        int discarded = 0;
        while (queue.poll() != null) {
            discarded++;
        }
        return discarded;
    }

    List<T> drain() {
        List<T> drained = new ArrayList<>();
        queue.drainTo(drained);
        return drained;
    }
}
