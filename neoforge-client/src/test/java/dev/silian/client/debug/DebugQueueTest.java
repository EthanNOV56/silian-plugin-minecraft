package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class DebugQueueTest {

    @Test
    void offerNeverBlocksAndCountsDroppedWhenFull() {
        DebugQueue<String> queue = new DebugQueue<>(2);
        assertTrue(queue.offer("a"));
        assertTrue(queue.offer("b"));
        assertFalse(queue.offer("c"));
        assertEquals(2, queue.size());
        assertEquals(1L, queue.dropped());
        assertTrue(queue.offer("d") == false);
        assertEquals(2L, queue.dropped());
    }

    @Test
    void pollNowAndDrainDiscarded() {
        DebugQueue<String> queue = new DebugQueue<>(3);
        queue.offer("a");
        queue.offer("b");
        queue.offer("c");
        assertEquals("a", queue.pollNow());
        assertEquals(2, queue.drainDiscarded());
        assertTrue(queue.isEmpty());
        assertNull(queue.pollNow());
    }

    @Test
    void capacityMustBePositive() {
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> new DebugQueue<>(0));
    }
}
