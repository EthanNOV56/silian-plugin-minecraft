package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class NavNodeTest {

    @Test
    void keyIsStableForTheSameCoordinates() {
        assertEquals(NavNode.key(3, -7, 11), NavNode.key(3, -7, 11));
        assertEquals(NavNode.key(3, -7, 11), new NavNode(3, -7, 11).key());
    }

    @Test
    void keyDistinguishesAxes() {
        assertNotEquals(NavNode.key(1, 0, 0), NavNode.key(0, 1, 0));
        assertNotEquals(NavNode.key(1, 0, 0), NavNode.key(0, 0, 1));
        assertNotEquals(NavNode.key(0, 1, 0), NavNode.key(0, 0, 1));
    }

    @Test
    void keyIsUniqueAcrossSignedNeighbourhood() {
        Set<Long> keys = new HashSet<>();
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                for (int y = -2; y <= 4; y++) {
                    assertTrue(keys.add(NavNode.key(x, y, z)),
                            "duplicate key at " + x + "," + y + "," + z);
                }
            }
        }
        assertEquals(9 * 9 * 7, keys.size());
    }

    @Test
    void keyCoversVanillaWorldLimits() {
        int[] xz = {-30_000_000, -1, 0, 1, 30_000_000};
        int[] y = {-64, 0, 320};
        Set<Long> keys = new HashSet<>();
        for (int x : xz) {
            for (int z : xz) {
                for (int yi : y) {
                    assertTrue(NavNode.isRepresentable(x, yi, z));
                    keys.add(NavNode.key(x, yi, z));
                }
            }
        }
        assertEquals(xz.length * xz.length * y.length, keys.size());
    }

    @Test
    void representableBoundsAreInclusive() {
        assertTrue(NavNode.isRepresentable(NavNode.MIN_COORD, NavNode.MIN_Y, NavNode.MIN_COORD));
        assertTrue(NavNode.isRepresentable(NavNode.MAX_COORD, NavNode.MAX_Y, NavNode.MAX_COORD));
        assertFalse(NavNode.isRepresentable(NavNode.MIN_COORD - 1, 0, 0));
        assertFalse(NavNode.isRepresentable(0, 0, NavNode.MAX_COORD + 1));
        assertFalse(NavNode.isRepresentable(0, NavNode.MIN_Y - 1, 0));
        assertFalse(NavNode.isRepresentable(0, NavNode.MAX_Y + 1, 0));
    }

    @Test
    void newNodesHaveDefaultSearchState() {
        NavNode node = new NavNode(1, 2, 3);
        assertEquals(1, node.x);
        assertEquals(2, node.y);
        assertEquals(3, node.z);
        assertEquals(0.0, node.g);
        assertEquals(0.0, node.f);
        assertNull(node.prev);
        assertNull(node.move);
        assertEquals(-1, node.heapIndex);
    }

    @Test
    void resetClearsPreviousSearchLinks() {
        NavNode node = new NavNode(1, 2, 3);
        node.g = 9.5;
        node.f = 12.5;
        node.prev = new NavNode(0, 2, 3);
        node.move = NavMove.WALK;
        node.heapIndex = 4;
        node.reset(-5, 6, 7);
        assertEquals(-5, node.x);
        assertEquals(6, node.y);
        assertEquals(7, node.z);
        assertEquals(0.0, node.g);
        assertEquals(0.0, node.f);
        assertNull(node.prev);
        assertNull(node.move);
        assertEquals(-1, node.heapIndex);
    }
}
