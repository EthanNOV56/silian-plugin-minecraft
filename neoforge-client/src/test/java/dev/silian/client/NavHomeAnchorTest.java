package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pure bed/home-anchor selection tests for the capture helper. */
class NavHomeAnchorTest {

    @Test
    void nearestBedWins() {
        NavHomeAnchor anchor = NavHomeAnchor.nearestBedOrSpawn(
                List.of(new int[] {10, 64, 0}, new int[] {3, 64, 4}),
                0, 64, 0,
                100, 64, 100);

        assertEquals(NavHomeAnchor.Source.BED, anchor.source());
        assertEquals(3, anchor.x());
        assertEquals(64, anchor.y());
        assertEquals(4, anchor.z());
        assertTrue(anchor.present());
    }

    @Test
    void equalDistanceTiesUseLexicographicOrder() {
        NavHomeAnchor anchor = NavHomeAnchor.nearestBedOrSpawn(
                List.of(new int[] {2, 64, 0}, new int[] {-2, 64, 0}, new int[] {0, 64, 2}),
                0, 64, 0,
                0, 64, 0);

        assertEquals(-2, anchor.x());
        assertEquals(0, anchor.z());
    }

    @Test
    void emptyBedsFallBackToTheWorldSpawn() {
        NavHomeAnchor anchor = NavHomeAnchor.nearestBedOrSpawn(
                List.of(), 0, 64, 0, 12, 70, -5);

        assertEquals(NavHomeAnchor.Source.WORLD_SPAWN, anchor.source());
        assertEquals(12, anchor.x());
        assertEquals(70, anchor.y());
        assertEquals(-5, anchor.z());
    }

    @Test
    void nullBedListFallsBackToTheWorldSpawn() {
        NavHomeAnchor anchor = NavHomeAnchor.nearestBedOrSpawn(
                null, 0, 64, 0, 1, 2, 3);

        assertEquals(NavHomeAnchor.Source.WORLD_SPAWN, anchor.source());
        assertEquals(1, anchor.x());
    }

    @Test
    void bedDistanceUsesAllThreeAxes() {
        NavHomeAnchor anchor = NavHomeAnchor.nearestBedOrSpawn(
                List.of(
                        new int[] {0, 70, 0},
                        new int[] {4, 64, 0}),
                0, 64, 0,
                0, 64, 0);

        assertEquals(4, anchor.x());
        assertEquals(NavHomeAnchor.Source.BED, anchor.source());
    }

    @Test
    void malformedBedPositionsAreRejected() {
        List<int[]> beds = new ArrayList<>();
        beds.add(new int[] {1, 2});

        assertThrows(
                IllegalArgumentException.class,
                () -> NavHomeAnchor.nearestBedOrSpawn(beds, 0, 64, 0, 0, 64, 0));
    }

    @Test
    void anchorSourcesAndPresenceStayExplicit() {
        assertFalse(NavHomeAnchor.none().present());
        assertFalse(NavHomeAnchor.none().source() == NavHomeAnchor.Source.BED);
        assertTrue(NavHomeAnchor.bed(1, 2, 3).present());
        assertTrue(NavHomeAnchor.worldSpawn(1, 2, 3).present());
    }
}
