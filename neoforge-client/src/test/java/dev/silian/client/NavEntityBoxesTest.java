package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pure capture-helper tests for the bounded entity AABB list. */
class NavEntityBoxesTest {

    @Test
    void emptyCaptureHasNoBoxesAndNeverIntersects() {
        NavEntityBoxes boxes = NavEntityBoxes.empty();

        assertEquals(0, boxes.count());
        assertFalse(boxes.intersects(0.0, 0.0, 0.0, 1.0, 1.0, 1.0));
    }

    @Test
    void overlappingBoxIsDetected() {
        NavEntityBoxes boxes =
                NavEntityBoxes.single(0.2, 0.2, 0.2, 0.8, 0.8, 0.8);

        assertEquals(1, boxes.count());
        assertTrue(boxes.intersects(0.0, 0.0, 0.0, 1.0, 1.0, 1.0));
        assertTrue(boxes.intersects(-1.0, -1.0, -1.0, 0.5, 0.5, 0.5));
    }

    @Test
    void touchingFacesDoNotCountAsOverlap() {
        NavEntityBoxes boxes =
                NavEntityBoxes.single(1.0, 0.0, 0.0, 2.0, 1.0, 1.0);

        assertFalse(boxes.intersects(0.0, 0.0, 0.0, 1.0, 1.0, 1.0));
    }

    @Test
    void captureTruncatesAtTheHardCapAndKeepsTheFirstBoxes() {
        List<double[]> boxes = new ArrayList<>();
        for (int index = 0; index < NavEntityBoxes.MAX_BOXES + 25; index++) {
            double offset = index;
            boxes.add(new double[] {
                offset, 0.0, 0.0, offset + 0.5, 0.5, 0.5
            });
        }

        NavEntityBoxes captured = NavEntityBoxes.of(boxes);

        assertEquals(NavEntityBoxes.MAX_BOXES, captured.count());
        assertEquals(0.0, captured.minX(0), 1.0e-9);
        assertEquals(NavEntityBoxes.MAX_BOXES - 1.0,
                captured.minX(NavEntityBoxes.MAX_BOXES - 1), 1.0e-9);
    }

    @Test
    void capturePredicateKeepsMobsPlayersAnimalsBoatsItemsAndExperienceOrbs() {
        // self, removed, spectator are the only exclusions.
        assertTrue(NavEntityBoxes.shouldCapture(false, false, false), "mob");
        assertTrue(NavEntityBoxes.shouldCapture(false, false, false), "other player");
        assertTrue(NavEntityBoxes.shouldCapture(false, false, false), "animal");
        assertTrue(NavEntityBoxes.shouldCapture(false, false, false), "boat");
        assertTrue(NavEntityBoxes.shouldCapture(false, false, false), "armor stand");
        assertTrue(NavEntityBoxes.shouldCapture(false, false, false), "item entity");
        assertTrue(NavEntityBoxes.shouldCapture(false, false, false), "experience orb");
        assertFalse(NavEntityBoxes.shouldCapture(true, false, false), "capturing player itself");
        assertFalse(NavEntityBoxes.shouldCapture(false, true, false), "removed entity");
        assertFalse(NavEntityBoxes.shouldCapture(false, false, true), "spectator");
        assertFalse(NavEntityBoxes.shouldCapture(true, true, true), "self/removed/spectator");
    }

    @Test
    void malformedBoxesAreRejected() {
        List<double[]> boxes = new ArrayList<>();
        boxes.add(new double[] {0.0, 0.0});
        assertThrows(IllegalArgumentException.class, () -> NavEntityBoxes.of(boxes));

        List<double[]> withNull = new ArrayList<>();
        withNull.add(null);
        assertThrows(IllegalArgumentException.class, () -> NavEntityBoxes.of(withNull));
    }

    @Test
    void factoryCopiesTheInputCoordinates() {
        double[] coordinates = {0.0, 0.0, 0.0, 1.0, 1.0, 1.0};
        List<double[]> boxes = new ArrayList<>();
        boxes.add(coordinates);
        NavEntityBoxes captured = NavEntityBoxes.of(boxes);

        coordinates[3] = 99.0;

        assertEquals(1.0, captured.maxX(0), 1.0e-9);
    }
}
