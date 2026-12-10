package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** M4a MINE edge generation, safety rejects, cost, and A* integration. */
class NavMineTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void footWallMineEdgeUsesBreakCostPlusWalk() {
        DigTestWorld world = corridorFootWallWorld(10.0);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, NavTestSupport.mineOnly(), 1, 1, 0, 2, 1, 0, NavMove.MINE);
        assertEquals(10.0 + NavCosts.WALK, step.cost(), EPSILON);
    }

    @Test
    void headWallMineEdgeUsesBreakCostPlusWalk() {
        DigTestWorld world = openHeadWallWorld(6.5);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, NavTestSupport.mineOnly(), 1, 1, 0, 2, 1, 0, NavMove.MINE);
        assertEquals(6.5 + NavCosts.WALK, step.cost(), EPSILON);
    }

    @Test
    void allowBreakOffEmitsNoMineEdge() {
        DigTestWorld world = openWallWorld(10.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.walkOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 2, 1, 0, NavMove.MINE));
    }

    @Test
    void allowBreakOffReportsNoPathThroughTheCorridorWall() {
        DigTestWorld world = corridorFootWallWorld(10.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.walkOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void canBreakFalseEmitsNoMineEdge() {
        DigTestWorld world = DigTestWorld.wrap(openWallBase());
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 2, 1, 0, NavMove.MINE));
    }

    @Test
    void canBreakFalseReportsNoPathThroughTheCorridorWall() {
        DigTestWorld world = DigTestWorld.wrap(corridorFootWallBase());
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.mineOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void protectedBlockEmitsNoMineEdge() {
        DigTestWorld world = openWallWorld(10.0).withProtected(2, 1, 0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 2, 1, 0, NavMove.MINE));
    }

    @Test
    void protectedBlockReportsNoPathThroughTheCorridorWall() {
        DigTestWorld world = corridorFootWallWorld(10.0).withProtected(2, 1, 0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.mineOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void unbreakableBedrockIsRejected() {
        DigTestWorld world = DigTestWorld.wrap(openWallBase());
        assertFalse(world.canBreak(2, 1, 0), "plain world must default to unbreakable");
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void twoBlockFootHeadWallUsesMineTwoInsteadOfSingleMine() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 2, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 0, 5.0)
                .withBreakable(2, 2, 0, 5.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE),
                "a foot+head pair must never be reported as a single-block MINE");
        NavTestSupport.Step two = NavTestSupport.findStep(
                steps, 2, 1, 0, NavMove.MINE_TWO);
        assertNotNull(two);
        assertEquals(NavCosts.WALK + 5.0 + 5.0, two.cost(), EPSILON);
    }

    @Test
    void missingSupportAfterRemovalIsRejected() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 0, 5.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 2, 1, 0, NavMove.MINE));
    }

    @Test
    void miningNeverTargetsTheSupportBelow() {
        DigTestWorld world = openWallWorld(10.0);
        for (NavTestSupport.Step step : NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0)) {
            if (step.move() == NavMove.MINE) {
                assertEquals(1, step.y(), "MINE must be level with the source: " + step);
            }
        }
        NavTestSupport.assertNoLanding(world, NavTestSupport.mineOnly(), 1, 1, 0, 2, 0, 0);
    }

    @Test
    void waterObstacleIsRejectedEvenWhenBreakable() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 0, NavBlockKind.WATER);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 0, 1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void lavaObstacleIsRejectedEvenWhenBreakable() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 0, NavBlockKind.LAVA);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 0, 1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void dangerObstacleIsRejectedEvenWhenBreakable() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 0, NavBlockKind.DANGER);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 0, 1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void unloadedTargetIsRejected() {
        ArrayNavWorld base = NavTestSupport.withUnloaded(openWallBase(), 2, 1, 0);
        DigTestWorld world = DigTestWorld.wrap(base).withBreakable(2, 1, 0, 1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void unloadedHeadIsRejected() {
        ArrayNavWorld base = NavTestSupport.withUnloaded(openHeadWallBase(), 2, 2, 0);
        DigTestWorld world = DigTestWorld.wrap(base).withBreakable(2, 2, 0, 1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void unloadedSupportBelowIsRejected() {
        ArrayNavWorld base = NavTestSupport.withUnloaded(openWallBase(), 2, 0, 0);
        DigTestWorld world = DigTestWorld.wrap(base).withBreakable(2, 1, 0, 1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void waterloggedSolidNeedsTheAdapterToRefuseCanBreak() {
        // The live adapter maps a waterlogged full block to SOLID; canBreak is
        // the contract that must keep it un-mined. The plain test world leaves
        // canBreak false, which is the required conservative answer.
        DigTestWorld world = DigTestWorld.wrap(openWallBase());
        assertFalse(world.canBreak(2, 1, 0));
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void diagonalMiningIsNotGenerated() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 1, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 1, 1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly().withAllowDiagonal(true), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void breakCostScaleMultipliesOnlyTheMiningComponent() {
        DigTestWorld world = openWallWorld(10.0);
        NavSettings settings = NavTestSupport.mineOnly().withBreakCostScale(2.5);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 1, 1, 0, 2, 1, 0, NavMove.MINE);
        assertEquals(25.0 + NavCosts.WALK, step.cost(), EPSILON);
    }

    @Test
    void zeroBreakCostStillPaysTheWalkStep() {
        DigTestWorld world = openWallWorld(0.0);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, NavTestSupport.mineOnly(), 1, 1, 0, 2, 1, 0, NavMove.MINE);
        assertEquals(NavCosts.WALK, step.cost(), EPSILON);
    }

    @Test
    void negativeBreakCostIsRejected() {
        DigTestWorld world = openWallWorld(-1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void nanBreakCostIsRejected() {
        DigTestWorld world = openWallWorld(Double.NaN);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void pathfinderMinesThroughAFootWall() {
        DigTestWorld world = corridorFootWallWorld(10.0);
        NavSettings settings = NavTestSupport.mineOnly();
        NavGoal goal = new NavGoalBlock(3, 1, 0);
        NavResult result = new AStarPathfinder().find(world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavPathNode mined = first(result.path(), NavMove.MINE);
        assertNotNull(mined);
        assertEquals(2, mined.x());
        assertEquals(1, mined.y());
        assertEquals(0, mined.z());
        assertEquals(10.0 + NavCosts.WALK, mined.cost(), EPSILON);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void minedCellIsNotAValidExactGoal() {
        DigTestWorld world = corridorFootWallWorld(10.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(2, 1, 0), NavTestSupport.mineOnly());
        assertEquals(NavStatus.INVALID_GOAL, result.status());
    }

    @Test
    void regionGoalDoesNotStopOnAMinedWallNode() {
        DigTestWorld world = corridorFootWallWorld(10.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalNear(2, 1, 0, 0),
                NavTestSupport.mineOnly());
        assertEquals(NavStatus.NO_PATH, result.status(),
                "A* must not end a region route on a still-solid MINE node");
    }

    @Test
    void pathfinderMinesThroughAHeadWall() {
        DigTestWorld world = corridorHeadWallWorld(10.0);
        NavSettings settings = NavTestSupport.mineOnly();
        NavGoal goal = new NavGoalBlock(3, 1, 0);
        NavResult result = new AStarPathfinder().find(world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavPathNode mined = first(result.path(), NavMove.MINE);
        assertNotNull(mined);
        assertEquals(2, mined.x());
        assertEquals(1, mined.y());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void pathfinderPrefersMiningWhenItIsCheaper() {
        DigTestWorld world = openWallWorld(0.1);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.mineOnly());
        assertEquals(NavStatus.FOUND, result.status());
        assertNotNull(first(result.path(), NavMove.MINE));
        assertTrue(result.path().totalCost() < NavCosts.moveCost(NavMove.JUMP_UP, false)
                + NavCosts.FALL_1, "mining route should beat jump-plus-drop");
    }

    @Test
    void pathfinderDetoursWhenMiningIsExpensive() {
        DigTestWorld world = openWallWorld(100.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.mineOnly());
        assertEquals(NavStatus.FOUND, result.status());
        assertNull(firstNullable(result.path(), NavMove.MINE));
        assertTrue(result.path().totalCost() < 100.0,
                "a detour must stay cheaper than mining");
    }

    @Test
    void miningFromAWaterNodeIsNotGenerated() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(1, 1, 0, NavBlockKind.WATER);
        builder.set(1, 2, 0, NavBlockKind.PASSABLE);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 0, 1.0);
        NavSettings settings = NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowWater(true)
                .allowBreak(true)
                .build();
        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void miningIsNotGeneratedWhenTheDestinationIsAlreadyStandable() {
        DigTestWorld world = DigTestWorld.wrap(openFlatBuilder().build());
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void miningDoesNotReachTwoCellsAway() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(3, 1, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withBreakable(3, 1, 0, 1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.mineOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 3, 1, 0, NavMove.MINE));
        assertEquals(0, count(steps, NavMove.MINE));
    }

    private static long count(List<NavTestSupport.Step> steps, NavMove move) {
        return steps.stream().filter(step -> step.move() == move).count();
    }

    private static NavPathNode first(NavPath path, NavMove move) {
        return firstNullable(path, move);
    }

    private static NavPathNode firstNullable(NavPath path, NavMove move) {
        return path.nodes().stream()
                .filter(node -> node.move() == move)
                .findFirst()
                .orElse(null);
    }

    private static NavWorldBuilder flatBuilder(
            int minX, int maxX, int minZ, int maxZ, int airTop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(minX, 0, minZ, maxX, 0, maxZ, NavBlockKind.SOLID);
        builder.fill(minX, 1, minZ, maxX, airTop, maxZ, NavBlockKind.PASSABLE);
        return builder;
    }

    private static NavWorldBuilder openFlatBuilder() {
        return flatBuilder(0, 6, -2, 2, 5);
    }

    private static ArrayNavWorld openWallBase() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        return builder.build();
    }

    private static DigTestWorld openWallWorld(double breakCost) {
        return DigTestWorld.wrap(openWallBase()).withBreakable(2, 1, 0, breakCost);
    }

    private static ArrayNavWorld openHeadWallBase() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 2, 0, NavBlockKind.SOLID);
        return builder.build();
    }

    private static DigTestWorld openHeadWallWorld(double breakCost) {
        return DigTestWorld.wrap(openHeadWallBase()).withBreakable(2, 2, 0, breakCost);
    }

    private static NavWorldBuilder corridorBuilder() {
        NavWorldBuilder builder = flatBuilder(0, 5, -1, 1, 5);
        builder.fill(0, 1, -1, 5, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 5, 5, 1, NavBlockKind.SOLID);
        return builder;
    }

    private static ArrayNavWorld corridorFootWallBase() {
        NavWorldBuilder builder = corridorBuilder();
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 3, 0, NavBlockKind.SOLID);
        return builder.build();
    }

    private static DigTestWorld corridorFootWallWorld(double breakCost) {
        return DigTestWorld.wrap(corridorFootWallBase())
                .withBreakable(2, 1, 0, breakCost);
    }

    private static DigTestWorld corridorHeadWallWorld(double breakCost) {
        NavWorldBuilder builder = corridorBuilder();
        builder.set(2, 2, 0, NavBlockKind.SOLID);
        return DigTestWorld.wrap(builder.build()).withBreakable(2, 2, 0, breakCost);
    }
}
