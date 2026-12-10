package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NavCostsTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void walkAndSprintConstantsMatchPublishedTable() {
        assertEquals(4.633, NavCosts.WALK, 0.001);
        assertEquals(3.564, NavCosts.SPRINT, 0.001);
        assertEquals(20.0 / 4.317, NavCosts.WALK, 0.001);
        assertEquals(20.0 / 5.612, NavCosts.SPRINT, 0.001);
    }

    @Test
    void jumpUpConstantMatchesPublishedTable() {
        assertEquals(3.163, NavCosts.JUMP_UP, 0.001);
        assertEquals(20.0 / 6.323, NavCosts.JUMP_UP, 0.001);
    }

    @Test
    void fallTableMatchesPublishedValues() {
        assertEquals(5.615, NavCosts.FALL_1, 0.001);
        assertEquals(7.788, NavCosts.FALL_2, 0.001);
        assertEquals(9.469, NavCosts.FALL_3, 0.001);
        assertEquals(10.912, NavCosts.FALL_4, 0.001);
        assertEquals(NavCosts.FALL_1, NavCosts.fallCost(1), EPSILON);
        assertEquals(NavCosts.FALL_4, NavCosts.fallCost(4), EPSILON);
    }

    @Test
    void invalidFallHeightsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> NavCosts.fallCost(0));
        assertThrows(IllegalArgumentException.class, () -> NavCosts.fallCost(5));
        assertThrows(IllegalArgumentException.class, () -> NavMove.fall(0));
    }

    @Test
    void octileDistanceMatchesTheMetric() {
        assertEquals(0.0, NavCosts.octile(0, 0), EPSILON);
        assertEquals(1.0, NavCosts.octile(1, 0), EPSILON);
        assertEquals(Math.sqrt(2.0), NavCosts.octile(1, 1), EPSILON);
        assertEquals(4.0 + 3.0 * (Math.sqrt(2.0) - 1.0), NavCosts.octile(3, 4), EPSILON);
        assertEquals(NavCosts.octile(-3, 4), NavCosts.octile(3, -4), EPSILON);
    }

    @Test
    void heuristicUsesSprintScalePerBlock() {
        assertEquals(NavCosts.MIN_STEP_COST, NavCosts.heuristic(1, 0, 0), EPSILON);
        assertEquals(NavCosts.MIN_STEP_COST * Math.sqrt(2.0),
                NavCosts.heuristic(1, 0, 1), EPSILON);
        assertEquals(0.0, NavCosts.heuristic(0, 0, 0), EPSILON);
    }

    @Test
    void heuristicAddsVerticalPenalty() {
        assertEquals(NavCosts.VERTICAL_HEURISTIC_WEIGHT, NavCosts.heuristic(0, 1, 0), EPSILON);
        assertEquals(2.0 * NavCosts.VERTICAL_HEURISTIC_WEIGHT,
                NavCosts.heuristic(0, -2, 0), EPSILON);
        assertEquals(NavCosts.MIN_STEP_COST + 1.0, NavCosts.heuristic(1, 1, 0), EPSILON);
    }

    @Test
    void heuristicIsSymmetric() {
        assertEquals(NavCosts.heuristic(3, -2, 5), NavCosts.heuristic(-3, 2, -5), EPSILON);
        assertEquals(NavCosts.heuristic(7, 1, -4), NavCosts.heuristic(-7, -1, 4), EPSILON);
    }

    @Test
    void diagonalWalkAndSprintScaleHorizontalCost() {
        assertEquals(NavCosts.WALK * Math.sqrt(2.0),
                NavCosts.moveCost(NavMove.WALK, true), EPSILON);
        assertEquals(NavCosts.SPRINT * Math.sqrt(2.0),
                NavCosts.moveCost(NavMove.SPRINT, true), EPSILON);
        assertEquals(NavCosts.WALK, NavCosts.moveCost(NavMove.WALK, false), EPSILON);
    }

    @Test
    void jumpUpAddsTheBaritoneJumpPenalty() {
        assertEquals(NavCosts.WALK + NavCosts.JUMP_PENALTY,
                NavCosts.moveCost(NavMove.JUMP_UP, false), EPSILON);
        assertEquals(NavCosts.WALK * Math.sqrt(2.0) + NavCosts.JUMP_PENALTY,
                NavCosts.moveCost(NavMove.JUMP_UP, true), EPSILON);
        assertTrue(NavCosts.moveCost(NavMove.JUMP_UP, false) >= NavCosts.WALK);
        assertTrue(NavCosts.moveCost(NavMove.JUMP_UP, true) >= NavCosts.WALK * Math.sqrt(2.0));
    }

    @Test
    void fallEdgesUseWalkOffPlusTheFallTable() {
        for (int blocks = 1; blocks <= 4; blocks++) {
            double expected = NavCosts.WALK_OFF
                    + Math.max(NavCosts.fallCost(blocks), NavCosts.CENTER_AFTER_FALL);
            assertEquals(expected, NavCosts.fallEdgeCost(blocks), EPSILON);
            assertEquals(expected, NavCosts.moveCost(blocks, false), EPSILON);
            assertEquals(expected * Math.sqrt(2.0),
                    NavCosts.moveCost(blocks, true), EPSILON);
        }
    }

    @Test
    void waterCostsAlignWithBaritoneAndScaleOnDiagonals() {
        assertEquals(20.0 / 2.2, NavCosts.WALK_IN_WATER, 0.001);
        assertEquals(9.091, NavCosts.WALK_IN_WATER, 0.001);
        assertEquals(20.0 / 2.86, NavCosts.SWIM_ONE_BLOCK_COST, 0.001);
        assertEquals(6.993, NavCosts.SWIM_ONE_BLOCK_COST, 0.001);
        assertEquals(NavCosts.SWIM_ONE_BLOCK_COST, NavCosts.SWIM, EPSILON);
        assertEquals(NavCosts.SWIM + 1.0, NavCosts.SWIM_UP, EPSILON);
        assertEquals(NavCosts.SWIM, NavCosts.SWIM_DOWN, EPSILON);
        assertEquals(NavCosts.SWIM, NavCosts.moveCost(NavMove.SWIM, false), EPSILON);
        assertEquals(NavCosts.SWIM * Math.sqrt(2.0),
                NavCosts.moveCost(NavMove.SWIM, true), EPSILON);
        assertEquals(NavCosts.SWIM_UP + NavCosts.JUMP_PENALTY,
                NavCosts.moveCost(NavMove.SWIM_UP, false), EPSILON);
        assertEquals(NavCosts.SWIM_DOWN,
                NavCosts.moveCost(NavMove.SWIM_DOWN, false), EPSILON);
        assertTrue(NavCosts.moveCost(NavMove.SWIM_UP, false) >= NavCosts.SWIM,
                "swim-up may not be faster than the level swim it replaces");
    }

    @Test
    void parkourCostsCoverTheWorstFallMargin() {
        assertEquals(2.0 * NavCosts.WALK + NavCosts.JUMP_PENALTY,
                NavCosts.PARKOUR_1, EPSILON);
        assertEquals(3.0 * NavCosts.WALK + NavCosts.JUMP_PENALTY,
                NavCosts.PARKOUR_2, EPSILON);
        assertEquals(NavCosts.PARKOUR_1,
                NavCosts.moveCost(NavMove.PARKOUR_1, false), EPSILON);
        assertEquals(NavCosts.PARKOUR_2,
                NavCosts.moveCost(NavMove.PARKOUR_2, false), EPSILON);
        assertEquals(NavCosts.PARKOUR_1 * Math.sqrt(2.0),
                NavCosts.moveCost(NavMove.PARKOUR_1, true), EPSILON);
        assertEquals(NavCosts.PARKOUR_2 * Math.sqrt(2.0),
                NavCosts.moveCost(NavMove.PARKOUR_2, true), EPSILON);
        assertTrue(NavCosts.PARKOUR_1 >= 2 * NavCosts.MIN_STEP_COST + 4.0);
        assertTrue(NavCosts.PARKOUR_2 >= 3 * NavCosts.MIN_STEP_COST + 4.0);
    }

    @Test
    void minimumStepCostStaysBelowSprint() {
        assertTrue(NavCosts.MIN_STEP_COST < NavCosts.SPRINT);
        assertTrue(NavCosts.SPRINT - NavCosts.MIN_STEP_COST < 0.01);
    }

    @Test
    void heuristicIsConsistentForEveryMoveType() {
        int[][] horizontal = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
        };
        int[][] goals = {
            {40, 12, -30}, {-25, -9, 18}, {0, 0, 0}, {5, 1, 5}, {-5, -20, 0}
        };
        for (int[] goal : goals) {
            for (int[] direction : horizontal) {
                int dx = direction[0];
                int dz = direction[1];
                boolean diagonal = dx != 0 && dz != 0;
                NavNode levelFrom = new NavNode(0, 10, 0);
                NavNode levelTo = new NavNode(dx, 10, dz);
                assertConsistent(levelFrom, levelTo, NavCosts.moveCost(NavMove.WALK, diagonal), goal);
                assertConsistent(levelFrom, levelTo, NavCosts.moveCost(NavMove.SPRINT, diagonal), goal);

                NavNode jumpFrom = new NavNode(0, 10, 0);
                NavNode jumpTo = new NavNode(dx, 11, dz);
                assertConsistent(jumpFrom, jumpTo, NavCosts.moveCost(NavMove.JUMP_UP, diagonal), goal);

                NavNode swimFrom = new NavNode(0, 10, 0);
                NavNode levelSwimTo = new NavNode(dx, 10, dz);
                assertConsistent(swimFrom, levelSwimTo,
                        NavCosts.moveCost(NavMove.SWIM, diagonal), goal);
                NavNode swimUpTo = new NavNode(dx, 11, dz);
                assertConsistent(swimFrom, swimUpTo,
                        NavCosts.moveCost(NavMove.SWIM_UP, diagonal), goal);
                NavNode swimDownTo = new NavNode(dx, 9, dz);
                assertConsistent(swimFrom, swimDownTo,
                        NavCosts.moveCost(NavMove.SWIM_DOWN, diagonal), goal);

                for (int fall = 0; fall <= 4; fall++) {
                    NavNode parkour1From = new NavNode(0, 10, 0);
                    NavNode parkour1To = new NavNode(2 * dx, 10 - fall, 2 * dz);
                    assertConsistent(parkour1From, parkour1To,
                            NavCosts.moveCost(NavMove.PARKOUR_1, diagonal), goal);
                    NavNode parkour2From = new NavNode(0, 10, 0);
                    NavNode parkour2To = new NavNode(3 * dx, 10 - fall, 3 * dz);
                    assertConsistent(parkour2From, parkour2To,
                            NavCosts.moveCost(NavMove.PARKOUR_2, diagonal), goal);
                }

                for (int fall = 1; fall <= 4; fall++) {
                    NavNode fallFrom = new NavNode(0, 10, 0);
                    NavNode fallTo = new NavNode(dx, 10 - fall, dz);
                    assertConsistent(fallFrom, fallTo,
                            NavCosts.moveCost(fall, diagonal), goal);
                }
            }
        }
    }

    @Test
    void verticalWeightStaysWithinConsistencyMargin() {
        assertTrue(NavCosts.VERTICAL_HEURISTIC_WEIGHT
                <= NavCosts.WALK - NavCosts.MIN_STEP_COST + EPSILON);
        assertTrue(NavCosts.MIN_STEP_COST + NavCosts.VERTICAL_HEURISTIC_WEIGHT
                <= NavCosts.moveCost(NavMove.JUMP_UP, false) + EPSILON);
    }


    @Test
    void baritoneConstantsMatchActionCostsAndPolicyDefaults() {
        assertEquals(NavCosts.WALK * 0.8, NavCosts.WALK_OFF, EPSILON);
        assertEquals(3.7064, NavCosts.WALK_OFF, 0.001);
        assertEquals(2.0, NavCosts.JUMP_PENALTY, EPSILON);
        assertEquals(NavCosts.WALK - NavCosts.WALK_OFF, NavCosts.CENTER_AFTER_FALL, EPSILON);
        assertEquals(0.9266, NavCosts.CENTER_AFTER_FALL, 0.001);
        assertEquals(20.0 / 2.35, NavCosts.LADDER_UP, 0.001);
        assertEquals(8.511, NavCosts.LADDER_UP, 0.001);
        assertEquals(20.0 / 3.0, NavCosts.LADDER_DOWN, 0.001);
        assertEquals(6.667, NavCosts.LADDER_DOWN, 0.001);
        assertEquals(20.0 / 1.3, NavCosts.SNEAK, 0.001);
        assertEquals(15.385, NavCosts.SNEAK, 0.001);
        assertEquals(2.0, NavCosts.BREAK_ADDITIONAL, EPSILON);
        assertEquals(3.0, NavCosts.WATER_WALK_PENALTY, EPSILON);
        assertEquals(3.563, NavCosts.COST_HEURISTIC, EPSILON);
        assertEquals(3, NavCosts.MAX_FALL_HEIGHT_NO_WATER);
        assertEquals(20, NavCosts.MAX_FALL_HEIGHT_BUCKET);
        assertEquals(1_000_000.0, NavCosts.COST_INF, EPSILON);
    }

    @Test
    void ascendAndFallEdgesUseTheExactBaritoneTerms() {
        assertEquals(NavCosts.WALK_OFF + NavCosts.FALL_1,
                NavCosts.moveCost(NavMove.FALL_1, false), EPSILON);
        assertEquals(NavCosts.WALK + NavCosts.JUMP_PENALTY,
                NavCosts.moveCost(NavMove.JUMP_UP, false), EPSILON);
        assertTrue(NavCosts.moveCost(NavMove.JUMP_UP, false)
                > NavCosts.WALK + NavCosts.JUMP_PENALTY - EPSILON);
    }

    @Test
    void swimUpAndDownKeepTheSafetyFloorsAfterTheWaterAlignment() {
        assertTrue(NavCosts.moveCost(NavMove.SWIM_UP, false) >= NavCosts.SWIM);
        assertTrue(NavCosts.SWIM > NavCosts.MIN_STEP_COST);
        assertTrue(NavCosts.SWIM_DOWN >= NavCosts.VERTICAL_HEURISTIC_WEIGHT,
                "the generator emits SWIM_DOWN vertically only");
        assertTrue(NavCosts.moveCost(NavMove.SWIM_UP, false)
                >= NavCosts.MIN_STEP_COST + NavCosts.VERTICAL_HEURISTIC_WEIGHT);
    }

    @Test
    void parkourEdgesFollowBaritoneJumpDistanceAndPenalty() {
        assertEquals(2.0 * NavCosts.WALK + NavCosts.JUMP_PENALTY,
                NavCosts.PARKOUR_1, EPSILON);
        assertEquals(3.0 * NavCosts.WALK + NavCosts.JUMP_PENALTY,
                NavCosts.PARKOUR_2, EPSILON);
        assertTrue(NavCosts.PARKOUR_1 >= 2 * NavCosts.MIN_STEP_COST + 4.0);
        assertTrue(NavCosts.PARKOUR_2 >= 3 * NavCosts.MIN_STEP_COST + 4.0);
    }

    @Test
    void mineAndPlaceCostShapesDoNotDoubleCountBaritoneTerms() {
        assertEquals(NavCosts.WALK + 3.0,
                NavCosts.mineCost(3.0, 1.0), EPSILON);
        assertEquals(NavCosts.WALK + 6.0,
                NavCosts.mineCost(3.0, 2.0), EPSILON);
        assertEquals(NavCosts.WALK + NavCosts.PLACE,
                NavCosts.placeCost(0.0, NavCosts.PLACE, NavMove.WALK), EPSILON);
        assertEquals(NavCosts.moveCost(NavMove.JUMP_UP, false) + NavCosts.PLACE,
                NavCosts.placeCost(0.0, NavCosts.PLACE, NavMove.JUMP_UP), EPSILON);
        assertEquals(NavCosts.WALK + NavCosts.PLACE + NavCosts.WALK_OFF,
                NavCosts.placeCost(NavCosts.WALK_OFF, NavCosts.PLACE, NavMove.WALK),
                EPSILON);
    }

    private static void assertConsistent(
            NavNode from, NavNode to, double edgeCost, int[] goal) {
        double fromHeuristic = NavCosts.heuristic(
                goal[0] - from.x, goal[1] - from.y, goal[2] - from.z);
        double toHeuristic = NavCosts.heuristic(
                goal[0] - to.x, goal[1] - to.y, goal[2] - to.z);
        assertTrue(fromHeuristic <= edgeCost + toHeuristic + 1.0e-9,
                "inconsistent edge " + from.key() + " -> " + to.key()
                        + " cost=" + edgeCost + " hFrom=" + fromHeuristic
                        + " hTo=" + toHeuristic);
    }

    @Test
    void b2bParkourThreeAndAscendUseTheBaritoneForms() {
        assertEquals(4.0 * NavCosts.SPRINT + NavCosts.JUMP_PENALTY,
                NavCosts.PARKOUR_3, EPSILON);
        assertEquals(NavCosts.PARKOUR_3,
                NavCosts.moveCost(NavMove.PARKOUR_3, false), EPSILON);
        assertEquals(NavCosts.PARKOUR_3,
                NavCosts.parkourCost(4), EPSILON);
        assertEquals(2.0 * NavCosts.WALK + NavCosts.JUMP_PENALTY,
                NavCosts.parkourCost(2), EPSILON);
        assertEquals(3.0 * NavCosts.WALK + NavCosts.JUMP_PENALTY,
                NavCosts.parkourCost(3), EPSILON);
        assertEquals(2.0 * NavCosts.SPRINT + NavCosts.JUMP_PENALTY,
                NavCosts.PARKOUR_UP_1, EPSILON);
        assertEquals(3.0 * NavCosts.SPRINT + NavCosts.JUMP_PENALTY,
                NavCosts.PARKOUR_UP_2, EPSILON);
        assertEquals(NavCosts.PARKOUR_UP_1,
                NavCosts.parkourAscendCost(2), EPSILON);
        assertEquals(NavCosts.PARKOUR_UP_2,
                NavCosts.parkourAscendCost(3), EPSILON);
        assertThrows(IllegalArgumentException.class, () -> NavCosts.parkourCost(1));
        assertThrows(IllegalArgumentException.class, () -> NavCosts.parkourCost(5));
        assertThrows(IllegalArgumentException.class, () -> NavCosts.parkourAscendCost(1));
        assertThrows(IllegalArgumentException.class, () -> NavCosts.parkourAscendCost(4));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.moveCost(NavMove.PARKOUR_PLACE, false));
    }

    @Test
    void b2bBackplaceDoorAndLadderCostsMatchTheReference() {
        assertEquals(NavCosts.SNEAK, NavCosts.BACKPLACE, EPSILON);
        assertEquals(NavCosts.SNEAK, NavCosts.moveCost(NavMove.BACKPLACE, false), EPSILON);
        assertEquals(NavCosts.SNEAK + NavCosts.PLACE + 1.5,
                NavCosts.backplaceCost(1.5, NavCosts.PLACE), EPSILON);
        assertEquals(NavCosts.WALK, NavCosts.moveCost(NavMove.DOOR, false), EPSILON);
        assertEquals(NavCosts.LADDER_UP,
                NavCosts.moveCost(NavMove.LADDER_UP, false), EPSILON);
        assertEquals(NavCosts.LADDER_DOWN,
                NavCosts.moveCost(NavMove.LADDER_DOWN, false), EPSILON);
        assertEquals(NavCosts.LADDER_UP, 20.0 / 2.35, 0.001);
        assertEquals(NavCosts.LADDER_DOWN, 20.0 / 3.0, 0.001);
        assertEquals(NavCosts.SNEAK, 20.0 / 1.3, 0.001);
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.backplaceCost(-1.0, NavCosts.PLACE));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.parkourPlaceCost(2, 0.0, -1.0));
    }

    @Test
    void b2bParkourPlaceCostAddsThePlacementPenaltyOnce() {
        assertEquals(NavCosts.parkourCost(2) + NavCosts.PLACE + 1.5,
                NavCosts.parkourPlaceCost(2, 1.5, NavCosts.PLACE), EPSILON);
        assertEquals(NavCosts.parkourCost(4) + NavCosts.PLACE,
                NavCosts.parkourPlaceCost(4, 0.0, NavCosts.PLACE), EPSILON);
    }
}
