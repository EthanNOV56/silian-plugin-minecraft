package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** M4a composite edge costs and their heuristic consistency margins. */
class NavCostsDigTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void defaultPlacePenaltyMatchesThePublicBaritoneSetting() {
        assertEquals(20.0, NavCosts.PLACE, EPSILON);
        assertEquals(NavCosts.PLACE, NavSettings.DEFAULT_PLACE_COST, EPSILON);
    }

    @Test
    void mineCostIsWalkPlusScaledMiningDuration() {
        assertEquals(4.633 + 10.0, NavCosts.mineCost(10.0, 1.0), EPSILON);
        assertEquals(NavCosts.WALK, NavCosts.mineCost(0.0, 1.0), EPSILON);
    }

    @Test
    void mineCostAppliesTheBreakScale() {
        assertEquals(4.633 + 25.0, NavCosts.mineCost(10.0, 2.5), EPSILON);
        assertEquals(4.633, NavCosts.mineCost(10.0, 0.0), EPSILON);
    }

    @Test
    void breakCostContractIsBaseBeforeMultiplier() {
        double base = 1.0 / 8.0 + 2.0;
        assertEquals(NavCosts.WALK + base * 2.0,
                NavCosts.mineCost(base, 2.0), EPSILON);
        assertEquals(NavCosts.WALK + base,
                NavCosts.mineCost(base, 1.0), EPSILON);
    }

    @Test
    void mineTwoCostIsWalkPlusBothMiningDurationsAndTheScale() {
        assertEquals(NavCosts.WALK + 5.0 + 7.0,
                NavCosts.mineTwoCost(5.0, 7.0, 1.0), EPSILON);
        assertEquals(NavCosts.WALK + (5.0 + 7.0) * 2.5,
                NavCosts.mineTwoCost(5.0, 7.0, 2.5), EPSILON);
        assertEquals(NavCosts.WALK,
                NavCosts.mineTwoCost(0.0, 0.0, 1.0), EPSILON);
        // Each base already includes blockBreakAdditionalPenalty(2): Baritone
        // is WC + hardness(head) + hardness(foot), not an extra +2 term.
        double footBase = 1.0 / 8.0 + NavCosts.BREAK_ADDITIONAL;
        double headBase = 1.0 / 4.0 + NavCosts.BREAK_ADDITIONAL;
        assertEquals(NavCosts.WALK + footBase + headBase,
                NavCosts.mineTwoCost(footBase, headBase, 1.0), EPSILON);
    }

    @Test
    void pillarCostIsJumpPlusPenaltyPlusPlacementPlusHeadMining() {
        assertEquals(NavCosts.JUMP_UP + NavCosts.JUMP_PENALTY + 20.0,
                NavCosts.pillarCost(0.0, 20.0, 0.0, 1.0), EPSILON);
        assertEquals(NavCosts.JUMP_UP + NavCosts.JUMP_PENALTY + 20.0 + 3.5 + 6.0,
                NavCosts.pillarCost(3.5, 20.0, 6.0, 1.0), EPSILON);
        assertEquals(NavCosts.JUMP_UP + NavCosts.JUMP_PENALTY + 20.0 + 12.0,
                NavCosts.pillarCost(0.0, 20.0, 6.0, 2.0), EPSILON);
        assertEquals(NavCosts.JUMP_UP, NavCosts.moveCost(NavMove.PILLAR, false),
                EPSILON);
        assertEquals(NavCosts.WALK, NavCosts.moveCost(NavMove.MINE_TWO, false),
                EPSILON);
    }

    @Test
    void mineTwoAndPillarCostsRejectInvalidInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.mineTwoCost(-1.0, 1.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.mineTwoCost(1.0, Double.NaN, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.mineTwoCost(1.0, 1.0, -1.0));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.pillarCost(-1.0, 20.0, 0.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.pillarCost(0.0, -1.0, 0.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.pillarCost(0.0, 20.0, Double.POSITIVE_INFINITY, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.pillarCost(0.0, 20.0, 0.0, Double.NaN));
    }

    @Test
    void placeCostForABridgeIsWalkPlusBothPlacementTerms() {
        assertEquals(NavCosts.WALK + 20.0 + 3.5,
                NavCosts.placeCost(3.5, 20.0, NavMove.WALK), EPSILON);
    }

    @Test
    void placeSurchargeIsAddedExactlyOnceOnTopOfTheFixedPenalty() {
        assertEquals(NavCosts.WALK + 20.0,
                NavCosts.placeCost(0.0, 20.0, NavMove.WALK), EPSILON);
        assertEquals(NavCosts.WALK + 20.0 + 3.5,
                NavCosts.placeCost(3.5, 20.0, NavMove.WALK), EPSILON);
        assertTrue(NavCosts.placeCost(0.0, 20.0, NavMove.WALK) < 25.0,
                "the 20-tick penalty must not be applied twice");
    }

    @Test
    void placeCostForAStepUpUsesTheJumpUpTravelComponent() {
        assertEquals(NavCosts.moveCost(NavMove.JUMP_UP, false) + 20.0 + 3.5,
                NavCosts.placeCost(3.5, 20.0, NavMove.JUMP_UP), EPSILON);
        assertEquals(NavCosts.WALK, NavCosts.moveCost(NavMove.PLACE, false), EPSILON);
    }

    @Test
    void compositeMoveCostIsOnlyTheTravelComponent() {
        assertEquals(NavCosts.WALK, NavCosts.moveCost(NavMove.MINE, false), EPSILON);
        assertEquals(NavCosts.WALK, NavCosts.moveCost(NavMove.PLACE, false), EPSILON);
        assertEquals(NavCosts.WALK * Math.sqrt(2.0),
                NavCosts.moveCost(NavMove.MINE, true), EPSILON);
    }

    @Test
    void mineCostRejectsNegativeAndNonFiniteInputs() {
        assertThrows(IllegalArgumentException.class, () -> NavCosts.mineCost(-1.0, 1.0));
        assertThrows(IllegalArgumentException.class, () -> NavCosts.mineCost(1.0, -1.0));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.mineCost(Double.NaN, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.mineCost(1.0, Double.POSITIVE_INFINITY));
    }

    @Test
    void placeCostRejectsNegativeAndNonFiniteInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.placeCost(-1.0, 0.0, NavMove.WALK));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.placeCost(0.0, -1.0, NavMove.WALK));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.placeCost(Double.NaN, 0.0, NavMove.WALK));
        assertThrows(IllegalArgumentException.class,
                () -> NavCosts.placeCost(0.0, Double.POSITIVE_INFINITY, NavMove.WALK));
    }

    @Test
    void blackCostsStillNeverFallBelowTheHeuristicStep() {
        double mine = NavCosts.mineCost(0.0, 1.0);
        double bridge = NavCosts.placeCost(0.0, 0.0, NavMove.WALK);
        double stepUp = NavCosts.placeCost(0.0, 0.0, NavMove.JUMP_UP);
        assertTrue(mine >= NavCosts.MIN_STEP_COST + NavCosts.VERTICAL_HEURISTIC_WEIGHT);
        assertTrue(bridge >= NavCosts.MIN_STEP_COST);
        assertTrue(stepUp >= NavCosts.MIN_STEP_COST + NavCosts.VERTICAL_HEURISTIC_WEIGHT);
    }

    @Test
    void mineAndPlaceEdgesAreHeuristicConsistent() {
        int[][] directions = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int[][] goals = {
            {40, 12, -30}, {-25, -9, 18}, {0, 0, 0}, {5, 1, 5}, {-5, -20, 0}
        };
        for (int[] goal : goals) {
            for (int[] direction : directions) {
                int dx = direction[0];
                int dz = direction[1];
                NavNode from = new NavNode(0, 10, 0);
                NavNode mineTo = new NavNode(dx, 10, dz);
                assertConsistent(from, mineTo, NavCosts.mineCost(0.0, 1.0), goal);

                NavNode bridgeTo = new NavNode(dx, 10, dz);
                assertConsistent(from, bridgeTo,
                        NavCosts.placeCost(0.0, 0.0, NavMove.WALK), goal);

                NavNode stepUpTo = new NavNode(dx, 11, dz);
                assertConsistent(from, stepUpTo,
                        NavCosts.placeCost(0.0, 0.0, NavMove.JUMP_UP), goal);

                NavNode mineTwoTo = new NavNode(dx, 10, dz);
                assertConsistent(from, mineTwoTo,
                        NavCosts.mineTwoCost(0.0, 0.0, 1.0), goal);

                NavNode pillarTo = new NavNode(0, 11, 0);
                assertConsistent(from, pillarTo,
                        NavCosts.pillarCost(0.0, 0.0, 0.0, 1.0), goal);
            }
        }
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
}
