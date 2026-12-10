package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NavMoveTest {

    @Test
    void m1MovesKeepTheirPredicates() {
        for (NavMove move : new NavMove[] {
                NavMove.WALK, NavMove.SPRINT, NavMove.JUMP_UP}) {
            assertFalse(move.isFall(), move.name());
            assertFalse(move.isWater(), move.name());
            assertFalse(move.isParkour(), move.name());
            assertEquals(0, move.fallBlocks(), move.name());
            assertEquals(0, move.parkourGapBlocks(), move.name());
        }
        for (int blocks = 1; blocks <= 4; blocks++) {
            NavMove move = NavMove.fall(blocks);
            assertTrue(move.isFall());
            assertFalse(move.isWater());
            assertFalse(move.isParkour());
            assertEquals(blocks, move.fallBlocks());
            assertEquals(0, move.parkourGapBlocks());
        }
    }

    @Test
    void waterMovesAreIdentified() {
        for (NavMove move : new NavMove[] {
                NavMove.SWIM, NavMove.SWIM_UP, NavMove.SWIM_DOWN}) {
            assertTrue(move.isWater(), move.name());
            assertFalse(move.isFall(), move.name());
            assertFalse(move.isParkour(), move.name());
            assertEquals(0, move.parkourGapBlocks(), move.name());
        }
        assertFalse(NavMove.WALK.isWater());
        assertFalse(NavMove.PARKOUR_1.isWater());
    }

    @Test
    void parkourMovesCarryTheGapWidth() {
        assertTrue(NavMove.PARKOUR_1.isParkour());
        assertEquals(1, NavMove.PARKOUR_1.parkourGapBlocks());
        assertTrue(NavMove.PARKOUR_2.isParkour());
        assertEquals(2, NavMove.PARKOUR_2.parkourGapBlocks());
        assertTrue(NavMove.PARKOUR_3.isParkour());
        assertEquals(3, NavMove.PARKOUR_3.parkourGapBlocks());
        assertTrue(NavMove.PARKOUR_UP_1.isParkour());
        assertTrue(NavMove.PARKOUR_UP_1.isParkourAscend());
        assertEquals(1, NavMove.PARKOUR_UP_1.parkourGapBlocks());
        assertTrue(NavMove.PARKOUR_UP_2.isParkour());
        assertEquals(2, NavMove.PARKOUR_UP_2.parkourGapBlocks());
        assertFalse(NavMove.PARKOUR_1.isFall());
        assertFalse(NavMove.PARKOUR_2.isWater());
        assertTrue(NavMove.PARKOUR_3.isFlatParkour());
        assertEquals(0, NavMove.PARKOUR_1.fallBlocks());
        assertThrows(IllegalArgumentException.class, () -> NavMove.fall(5));
    }
}
