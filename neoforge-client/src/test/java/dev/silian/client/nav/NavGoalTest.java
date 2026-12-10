package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class NavGoalTest {

    private static final double EPSILON = 1.0e-9;
    private static final ArrayNavWorld WORLD = NavTestSupport.flat(0, 12, 0, 12, 0, 4);
    private static final NavSettings SETTINGS = NavSettings.defaults();

    @Test
    void blockGoalMatchesOnlyTheExactFootCell() {
        NavGoalBlock goal = new NavGoalBlock(3, 1, 3);
        assertTrue(goal.isGoal(node(3, 1, 3)));
        assertFalse(goal.isGoal(node(3, 1, 4)));
        assertFalse(goal.isGoal(node(4, 1, 3)));
        assertFalse(goal.isGoal(node(3, 2, 3)));
    }

    @Test
    void blockGoalHeuristicIsTheWeightedOctileDistance() {
        NavGoalBlock goal = new NavGoalBlock(3, 1, 3);
        double expected = NavCosts.MIN_STEP_COST * 3.0 * Math.sqrt(2.0);
        assertEquals(expected, goal.heuristic(node(0, 1, 0)), EPSILON);
        assertEquals(0.0, goal.heuristic(node(3, 1, 3)), EPSILON);
        assertEquals(NavCosts.VERTICAL_HEURISTIC_WEIGHT,
                goal.heuristic(node(3, 0, 3)), EPSILON);
    }

    @Test
    void blockGoalValidatesLoadedStandableTarget() {
        NavGoalBlock goal = new NavGoalBlock(3, 1, 3);
        assertTrue(goal.isValidTarget(WORLD, SETTINGS));
        assertFalse(new NavGoalBlock(3, 0, 3).isValidTarget(WORLD, SETTINGS));
        assertFalse(new NavGoalBlock(30, 1, 3).isValidTarget(WORLD, SETTINGS));
    }

    @Test
    void blockGoalRejectsBlockedHeadroom() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, 0, 4, 0, 4, NavBlockKind.SOLID);
        builder.fill(0, 1, 0, 4, 2, 4, NavBlockKind.PASSABLE);
        builder.set(2, 2, 2, NavBlockKind.SOLID);
        ArrayNavWorld world = builder.build();
        assertFalse(new NavGoalBlock(2, 1, 2).isValidTarget(world, SETTINGS));
    }

    @Test
    void nearGoalUsesEuclideanRadius() {
        NavGoalNear goal = new NavGoalNear(3, 1, 3, 2);
        assertTrue(goal.isGoal(node(5, 1, 3)));
        assertTrue(goal.isGoal(node(3, 3, 3)));
        assertTrue(goal.isGoal(node(4, 2, 4)));
        assertFalse(goal.isGoal(node(6, 1, 3)));
        assertFalse(goal.isGoal(node(3, 4, 3)));
    }

    @Test
    void nearGoalWithZeroRadiusIsAnExactGoal() {
        NavGoalNear goal = new NavGoalNear(3, 1, 3, 0);
        assertTrue(goal.isGoal(node(3, 1, 3)));
        assertFalse(goal.isGoal(node(4, 1, 3)));
    }

    @Test
    void nearGoalHeuristicIsZeroInsideTheRegion() {
        NavGoalNear goal = new NavGoalNear(3, 1, 3, 2);
        assertEquals(0.0, goal.heuristic(node(3, 1, 3)), EPSILON);
        assertEquals(0.0, goal.heuristic(node(5, 1, 3)), EPSILON);
        assertEquals(0.0, goal.heuristic(node(3, 3, 3)), EPSILON);
        assertTrue(goal.heuristic(node(3, 1, 15)) > 0.0);
    }

    @Test
    void nearGoalValidatesOnlyTheCentreCell() {
        assertTrue(new NavGoalNear(3, 1, 3, 2).isValidTarget(WORLD, SETTINGS));
        assertFalse(new NavGoalNear(30, 1, 3, 2).isValidTarget(WORLD, SETTINGS));
    }

    @Test
    void regionGoalsRejectMineTerminals() {
        NavGoalNear near = new NavGoalNear(3, 1, 3, 0);
        assertFalse(near.isGoal(moveNode(3, 1, 3, NavMove.MINE)));
        assertTrue(near.isGoal(moveNode(3, 1, 3, NavMove.PLACE)),
                "a PLACE node is standable after the planned placement");
        assertTrue(near.isGoal(moveNode(3, 1, 3, NavMove.WALK)));

        NavGoalXZ xz = new NavGoalXZ(3, 3, 0);
        assertFalse(xz.isGoal(moveNode(3, 1, 3, NavMove.MINE)));
        assertTrue(xz.isGoal(moveNode(3, 1, 3, NavMove.PLACE)));
    }

    @Test
    void invertedGoalRejectsMineTerminals() {
        NavGoalInverted inverted = new NavGoalInverted(new NavGoalBlock(3, 1, 3));
        assertFalse(inverted.isGoal(moveNode(0, 1, 0, NavMove.MINE)),
                "negating a false delegate must not turn a MINE node into a goal");
        assertTrue(inverted.isGoal(moveNode(0, 1, 0, NavMove.WALK)));
        assertTrue(inverted.isGoal(moveNode(0, 1, 0, NavMove.PLACE)));
    }

    @Test
    void nearGoalRejectsNegativeRadius() {
        assertThrows(IllegalArgumentException.class, () -> new NavGoalNear(0, 1, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> new NavGoalXZ(0, 0, -1));
    }

    @Test
    void goalConstructorsRejectUnrepresentableCoordinates() {
        assertThrows(IllegalArgumentException.class,
                () -> new NavGoalBlock(NavNode.MAX_COORD + 1, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new NavGoalBlock(0, NavNode.MAX_Y + 1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new NavGoalNear(0, 0, NavNode.MIN_COORD - 1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new NavGoalXZ(Integer.MAX_VALUE, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new NavGoalXZ(0, Integer.MAX_VALUE, 0));
    }

    @Test
    void maximumRadiusDoesNotOverflowTheGoalSquareTest() {
        NavGoalXZ xz = new NavGoalXZ(0, 0, Integer.MAX_VALUE);
        assertTrue(xz.isGoal(node(0, 1, 0)));
        assertTrue(xz.isValidTarget(WORLD, SETTINGS));
        NavGoalNear near = new NavGoalNear(0, 0, 0, Integer.MAX_VALUE);
        assertTrue(near.isGoal(node(0, 1, 0)));
        assertTrue(near.isValidTarget(WORLD, SETTINGS));
    }

    @Test
    void xzGoalIgnoresY() {
        NavGoalXZ goal = new NavGoalXZ(3, 3, 1);
        assertTrue(goal.isGoal(node(3, 1, 3)));
        assertTrue(goal.isGoal(node(4, 1, 3)));
        assertTrue(goal.isGoal(node(3, 5, 3)));
        assertFalse(goal.isGoal(node(5, 1, 3)));
        assertFalse(goal.isGoal(node(3, 1, 5)));
    }

    @Test
    void xzGoalHeuristicIsZeroWithinTheCylinder() {
        NavGoalXZ goal = new NavGoalXZ(3, 3, 1);
        assertEquals(0.0, goal.heuristic(node(3, 80, 3)), EPSILON);
        assertEquals(0.0, goal.heuristic(node(4, -40, 3)), EPSILON);
        assertTrue(goal.heuristic(node(10, 1, 3)) > 0.0);
    }

    @Test
    void xzGoalSkipsAnchorValidation() {
        assertTrue(new NavGoalXZ(1_000_000, -1_000_000, 1).isValidTarget(WORLD, SETTINGS));
    }

    @Test
    void anyCompositeAcceptsEitherGoalAndUsesTheMinimumHeuristic() {
        NavGoalComposite goal = NavGoalComposite.any(
                new NavGoalBlock(3, 1, 3), new NavGoalBlock(5, 1, 3));
        assertTrue(goal.isGoal(node(3, 1, 3)));
        assertTrue(goal.isGoal(node(5, 1, 3)));
        assertFalse(goal.isGoal(node(4, 1, 3)));
        assertEquals(3.563, goal.heuristic(node(4, 1, 3)), EPSILON);
        assertTrue(goal.isValidTarget(WORLD, SETTINGS));
    }

    @Test
    void anyCompositeIsValidWhenOneChildIsValid() {
        NavGoalComposite goal = NavGoalComposite.any(
                new NavGoalBlock(30, 1, 3), new NavGoalBlock(5, 1, 3));
        assertTrue(goal.isValidTarget(WORLD, SETTINGS));
    }

    @Test
    void allCompositeRequiresEveryGoalAndUsesTheMaximumHeuristic() {
        NavGoalComposite goal = NavGoalComposite.all(
                new NavGoalBlock(3, 1, 3), new NavGoalXZ(3, 3, 1));
        assertTrue(goal.isGoal(node(3, 1, 3)));
        assertFalse(goal.isGoal(node(4, 1, 3)));
        assertFalse(goal.isGoal(node(3, 1, 6)));
        assertEquals(3.563, goal.heuristic(node(4, 1, 3)), EPSILON);
    }

    @Test
    void allCompositeInvalidWhenAnyChildIsInvalid() {
        NavGoalComposite goal = NavGoalComposite.all(
                new NavGoalBlock(30, 1, 3), new NavGoalBlock(5, 1, 3));
        assertFalse(goal.isValidTarget(WORLD, SETTINGS));
    }

    @Test
    void compositeRequiresAtLeastOneGoal() {
        assertThrows(IllegalArgumentException.class,
                () -> new NavGoalComposite(NavGoalComposite.Mode.ANY, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> NavGoalComposite.any());
    }

    @Test
    void invertedGoalFlipsThePredicateAndUsesZeroHeuristic() {
        NavGoalBlock delegate = new NavGoalBlock(3, 1, 3);
        NavGoalInverted inverted = new NavGoalInverted(delegate);
        assertFalse(inverted.isGoal(node(3, 1, 3)));
        assertTrue(inverted.isGoal(node(0, 1, 0)));
        assertEquals(0.0, inverted.heuristic(node(0, 1, 0)), EPSILON);
        assertTrue(inverted.isValidTarget(WORLD, SETTINGS));
    }

    private static NavNode node(int x, int y, int z) {
        return new NavNode(x, y, z);
    }

    private static NavNode moveNode(int x, int y, int z, NavMove move) {
        NavNode node = new NavNode(x, y, z);
        node.move = move;
        return node;
    }
}
