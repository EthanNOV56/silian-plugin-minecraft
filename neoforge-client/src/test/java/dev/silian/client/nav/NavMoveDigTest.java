package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Block-operation move-kind predicates, including the B2a moves. */
class NavMoveDigTest {

    @Test
    void mineIsItsOwnMoveKind() {
        assertTrue(NavMove.MINE.isMine());
        assertFalse(NavMove.MINE.isMineTwo());
        assertFalse(NavMove.MINE.isPlace());
        assertTrue(NavMove.MINE.isBlockOperation());
        assertEquals(1, NavMove.MINE.mineBlocks());
        assertFalse(NavMove.WALK.isMine());
    }

    @Test
    void mineTwoIsTheFootHeadMiningMove() {
        assertTrue(NavMove.MINE_TWO.isMine());
        assertTrue(NavMove.MINE_TWO.isMineTwo());
        assertFalse(NavMove.MINE_TWO.isPlace());
        assertTrue(NavMove.MINE_TWO.isBlockOperation());
        assertEquals(2, NavMove.MINE_TWO.mineBlocks());
        assertFalse(NavMove.MINE_TWO.isFall());
        assertFalse(NavMove.MINE_TWO.isWater());
        assertFalse(NavMove.MINE_TWO.isParkour());
    }

    @Test
    void placeIsItsOwnMoveKind() {
        assertTrue(NavMove.PLACE.isPlace());
        assertFalse(NavMove.PLACE.isPillar());
        assertFalse(NavMove.PLACE.isMine());
        assertTrue(NavMove.PLACE.isBlockOperation());
        assertFalse(NavMove.PLACE.isMineTwo());
    }

    @Test
    void pillarIsTheVerticalSelfPlacementMove() {
        assertTrue(NavMove.PILLAR.isPlace());
        assertTrue(NavMove.PILLAR.isPillar());
        assertFalse(NavMove.PILLAR.isMine());
        assertTrue(NavMove.PILLAR.isBlockOperation());
        assertFalse(NavMove.PILLAR.isFall());
        assertFalse(NavMove.PILLAR.isWater());
        assertFalse(NavMove.PILLAR.isParkour());
        assertEquals(0, NavMove.PILLAR.fallBlocks());
        assertEquals(0, NavMove.PILLAR.parkourGapBlocks());
        assertEquals(0, NavMove.PILLAR.mineBlocks());
    }

    @Test
    void blockOperationCoversExactlyTheSevenMoves() {
        for (NavMove move : NavMove.values()) {
            boolean expected = move == NavMove.MINE
                    || move == NavMove.MINE_TWO
                    || move == NavMove.PLACE
                    || move == NavMove.PILLAR
                    || move == NavMove.BACKPLACE
                    || move == NavMove.PARKOUR_PLACE
                    || move == NavMove.DOOR;
            assertEquals(expected, move.isBlockOperation(), move.name());
        }
    }

    @Test
    void b2bBlockMovesHaveTheRightPredicates() {
        assertTrue(NavMove.BACKPLACE.isPlace());
        assertTrue(NavMove.BACKPLACE.isBlockOperation());
        assertTrue(NavMove.BACKPLACE.isBackplace());
        assertTrue(NavMove.PARKOUR_PLACE.isPlace());
        assertTrue(NavMove.PARKOUR_PLACE.isBlockOperation());
        assertTrue(NavMove.PARKOUR_PLACE.isParkour());
        assertTrue(NavMove.PARKOUR_PLACE.isParkourPlace());
        assertTrue(NavMove.DOOR.isBlockOperation());
        assertTrue(NavMove.DOOR.isDoor());
        assertFalse(NavMove.DOOR.isPlace());
        assertFalse(NavMove.DOOR.isMine());
        assertFalse(NavMove.LADDER_UP.isBlockOperation());
        assertFalse(NavMove.LADDER_UP.isPlace());
        assertFalse(NavMove.BACKPLACE.isParkour());
    }

    @Test
    void nonBlockMovesAreNotMineOrPlace() {
        for (NavMove move : new NavMove[] {
                NavMove.WALK, NavMove.SPRINT, NavMove.JUMP_UP,
                NavMove.FALL_1, NavMove.SWIM, NavMove.PARKOUR_1}) {
            assertFalse(move.isMine(), move.name());
            assertFalse(move.isMineTwo(), move.name());
            assertFalse(move.isPlace(), move.name());
            assertFalse(move.isPillar(), move.name());
        }
    }

    @Test
    void existingFactoriesNeverReturnDigMoves() {
        for (int blocks = 1; blocks <= 4; blocks++) {
            assertFalse(NavMove.fall(blocks).isBlockOperation());
        }
        assertFalse(NavMove.PARKOUR_1.isBlockOperation());
        assertFalse(NavMove.PARKOUR_2.isBlockOperation());
    }
}
