package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** M4a PLACE edge generation, safety rejects, cost, and A* integration. */
class NavPlaceTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void oneCellBridgePlacementUsesPlaceCostPlusWalk() {
        DigTestWorld world = corridorGapWorld(3.5);
        NavSettings settings = NavTestSupport.placeOnly().withPlaceCost(2.0);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 1, 1, 0, 2, 1, 0, NavMove.PLACE);
        assertEquals(3.5 + 2.0 + NavCosts.WALK, step.cost(), EPSILON);
    }

    @Test
    void stepUpPlacementUsesPlaceCostPlusJumpUp() {
        DigTestWorld world = stepUpWorld(1.5);
        NavSettings settings = NavTestSupport.placeOnly().withPlaceCost(2.0);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 1, 1, 0, 2, 2, 0, NavMove.PLACE);
        assertEquals(1.5 + 2.0 + NavCosts.moveCost(NavMove.JUMP_UP, false),
                step.cost(), EPSILON);
    }

    @Test
    void allowPlaceOffEmitsNoPlaceEdge() {
        DigTestWorld world = corridorGapWorld(0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.walkOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void allowPlaceOffReportsNoPathAcrossTheGap() {
        DigTestWorld world = corridorGapWorld(0.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.walkOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void canPlaceFalseEmitsNoPlaceEdge() {
        DigTestWorld world = DigTestWorld.wrap(corridorGapBase());
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void canPlaceFalseReportsNoPathAcrossTheGap() {
        DigTestWorld world = DigTestWorld.wrap(corridorGapBase());
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.placeOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void protectedPlacementCellEmitsNoPlaceEdge() {
        DigTestWorld world = corridorGapWorld(0.0).withProtected(2, 0, 0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void waterPlacementCellIsRejected() {
        NavWorldBuilder builder = corridorGapBuilder();
        builder.set(2, 0, 0, NavBlockKind.WATER);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void lavaPlacementCellIsRejected() {
        NavWorldBuilder builder = corridorGapBuilder();
        builder.set(2, 0, 0, NavBlockKind.LAVA);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void dangerPlacementCellIsRejected() {
        NavWorldBuilder builder = corridorGapBuilder();
        builder.set(2, 0, 0, NavBlockKind.DANGER);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void dangerDestinationIsRejected() {
        NavWorldBuilder builder = corridorGapBuilder();
        builder.set(2, 1, 0, NavBlockKind.DANGER);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void climbablePlacementCellIsRejected() {
        NavWorldBuilder builder = corridorGapBuilder();
        builder.set(2, 0, 0, NavBlockKind.CLIMBABLE);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void unloadedPlacementCellIsRejected() {
        ArrayNavWorld base = NavTestSupport.withUnloaded(corridorGapBase(), 2, 0, 0);
        DigTestWorld world = DigTestWorld.wrap(base).withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void unloadedDestinationIsRejected() {
        ArrayNavWorld base = NavTestSupport.withUnloaded(corridorGapBase(), 2, 1, 0);
        DigTestWorld world = DigTestWorld.wrap(base).withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void solidDestinationFootRejectsPlacement() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0)
                .withPlaceable(2, 1, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void solidDestinationHeadRejectsPlacement() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 2, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0)
                .withPlaceable(2, 1, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void waterDestinationFootRejectsPlacement() {
        NavWorldBuilder builder = corridorGapBuilder();
        builder.set(2, 1, 0, NavBlockKind.WATER);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void waterDestinationHeadRejectsPlacement() {
        NavWorldBuilder builder = corridorGapBuilder();
        builder.set(2, 2, 0, NavBlockKind.WATER);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void nonReplaceablePassableNeedsTheAdapterToRefuseCanPlace() {
        // A torch/flower/grass can reach the coarse core as PASSABLE; canPlace is
        // the contract that must reject it. The plain world leaves canPlace
        // false, which is the required conservative answer.
        DigTestWorld world = DigTestWorld.wrap(corridorGapBase());
        assertFalse(world.canPlace(2, 0, 0));
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void everyHorizontalFaceOrTheDownFaceCanSupportPlacement() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        ArrayNavWorld noFaces = builder.build();
        assertFalse(NavStanding.hasPlaceAgainstFace(noFaces, 2, 1, 0));

        int[][] faces = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] face : faces) {
            ArrayNavWorld withFace = NavTestSupport.withCell(
                    noFaces, 2 + face[0], 1, face[1], NavBlockKind.SOLID);
            assertTrue(NavStanding.hasPlaceAgainstFace(withFace, 2, 1, 0),
                    "horizontal face " + face[0] + "," + face[1]);
        }
        ArrayNavWorld withDownFace = NavTestSupport.withCell(
                noFaces, 2, 0, 0, NavBlockKind.SOLID);
        assertTrue(NavStanding.hasPlaceAgainstFace(withDownFace, 2, 1, 0));
    }

    @Test
    void negativeWorldPlaceCostIsRejected() {
        DigTestWorld world = corridorGapWorld(-1.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void nanWorldPlaceCostIsRejected() {
        DigTestWorld world = corridorGapWorld(Double.NaN);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.PLACE));
    }

    @Test
    void placementRequiresASolidFaceToPlaceAgainst() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        builder.set(3, 1, 0, NavBlockKind.PASSABLE);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 1, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 2, 2, 0, NavMove.PLACE));
    }

    @Test
    void stepUpRequiresLaunchHeadroom() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(1, 3, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 1, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 2, 2, 0, NavMove.PLACE));
    }

    @Test
    void stepUpRequiresDestinationHeadroom() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 3, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 1, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 2, 2, 0, NavMove.PLACE));
    }

    @Test
    void existingSupportIsNotDuplicatedAsPlacement() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 1, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 2, 2, 0, NavMove.PLACE));
        assertNotNull(NavTestSupport.findStep(steps, 2, 2, 0, NavMove.JUMP_UP));
    }

    @Test
    void placementNeverTargetsThePlayersOwnColumn() {
        DigTestWorld world = stepUpWorld(0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertNull(NavTestSupport.findStep(steps, 1, 2, 0, NavMove.PLACE));
        assertNull(NavTestSupport.findStep(steps, 1, 1, 0, NavMove.PLACE));
    }

    @Test
    void diagonalPlacementIsNotGenerated() {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 0, 2, NavBlockKind.PASSABLE);
        DigTestWorld world = DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 2, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly().withAllowDiagonal(true), 1, 1, 1);
        assertNull(NavTestSupport.findStep(steps, 2, 1, 2, NavMove.PLACE));
    }

    @Test
    void placementDoesNotEnableMining() {
        DigTestWorld world = corridorFootWallWorld();
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, 1, 0);
        assertEquals(0, count(steps, NavMove.MINE));
    }

    @Test
    void pathfinderAcceptsThePlacedCellAsAnExactGoal() {
        DigTestWorld world = stepUpWorld(0.0);
        NavSettings settings = NavTestSupport.placeOnly();
        NavGoal goal = new NavGoalBlock(2, 2, 0);
        NavResult result = new AStarPathfinder().find(world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(NavMove.PLACE, result.path().end().move());
        assertEquals(2, result.path().end().x());
        assertEquals(2, result.path().end().y());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void exactPlacementGoalIsRejectedWhenPlacementIsDisabled() {
        DigTestWorld world = stepUpWorld(0.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(2, 2, 0), NavTestSupport.walkOnly());
        assertEquals(NavStatus.INVALID_GOAL, result.status());
    }

    @Test
    void exactPlacementGoalIsRejectedWithoutAPlaceableSupportCell() {
        DigTestWorld world = DigTestWorld.wrap(openFlatBuilder().build());
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(2, 2, 0), NavTestSupport.placeOnly());
        assertEquals(NavStatus.INVALID_GOAL, result.status());
    }

    @Test
    void pathfinderBridgesOneCellGap() {
        DigTestWorld world = corridorGapWorld(3.5);
        NavSettings settings = NavTestSupport.placeOnly().withPlaceCost(2.0);
        NavGoal goal = new NavGoalBlock(3, 1, 0);
        NavResult result = new AStarPathfinder().find(world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavPathNode placed = first(result.path(), NavMove.PLACE);
        assertNotNull(placed);
        assertEquals(2, placed.x());
        assertEquals(1, placed.y());
        assertEquals(3.5 + 2.0 + NavCosts.WALK, placed.cost(), EPSILON);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void pathfinderWithoutPlacementReportsNoPathAcrossTheGap() {
        DigTestWorld world = corridorGapWorld(0.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.walkOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void pathfinderBridgesATwoCellGapWithTwoPlacements() {
        DigTestWorld world = corridorTwoGapWorld(0.0);
        NavSettings settings = NavTestSupport.placeOnly();
        NavGoal goal = new NavGoalBlock(4, 1, 0);
        NavResult result = new AStarPathfinder().find(world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(2, result.path().nodes().stream()
                .filter(node -> node.move() == NavMove.PLACE)
                .count());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void pathfinderClimbsAOneBlockStepWithPlacement() {
        DigTestWorld world = stepUpIntegrationWorld(0.0);
        NavSettings settings = NavTestSupport.placeOnly();
        NavGoal goal = new NavGoalBlock(3, 2, 0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavPathNode placed = first(result.path(), NavMove.PLACE);
        assertNotNull(placed);
        assertEquals(2, placed.x());
        assertEquals(2, placed.y());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void pathfinderWithoutPlacementReportsNoPathUpTheStep() {
        DigTestWorld world = stepUpIntegrationWorld(0.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 2, 0), NavTestSupport.walkOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void pathfinderPrefersPlacementWhenItIsCheaper() {
        DigTestWorld world = openGapWorld(0.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0),
                NavTestSupport.placeOnly().withPlaceCost(0.0));
        assertEquals(NavStatus.FOUND, result.status());
        assertNotNull(first(result.path(), NavMove.PLACE));
    }

    @Test
    void pathfinderDetoursWhenPlacementIsExpensive() {
        DigTestWorld world = openGapWorld(0.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0),
                NavTestSupport.placeOnly().withPlaceCost(100.0));
        assertEquals(NavStatus.FOUND, result.status());
        assertNull(firstNullable(result.path(), NavMove.PLACE));
        assertTrue(result.path().totalCost() < 100.0,
                "detour must stay cheaper than the expensive placement");
    }

    @Test
    void placedWaypointIsMarkedAndLegal() {
        DigTestWorld world = corridorGapWorld(0.0);
        NavSettings settings = NavTestSupport.placeOnly();
        NavGoal goal = new NavGoalBlock(3, 1, 0);
        NavPath path = new AStarPathfinder().find(world, 1, 1, 0, goal, settings).path();
        NavPathNode placed = first(path, NavMove.PLACE);
        assertNotNull(placed);
        assertTrue(NavTestSupport.isNavigableAfterMove(world, settings, placed));
        assertEquals(NavCosts.placeCost(0.0, settings.placeCost(), NavMove.WALK),
                placed.cost(), EPSILON);
        assertFalse(placed.move() == NavMove.WALK);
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

    private static NavWorldBuilder corridorGapBuilder() {
        NavWorldBuilder builder = flatBuilder(0, 5, -1, 1, 5);
        builder.fill(0, 1, -1, 5, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 5, 5, 1, NavBlockKind.SOLID);
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        return builder;
    }

    private static ArrayNavWorld corridorGapBase() {
        return corridorGapBuilder().build();
    }

    private static DigTestWorld corridorGapWorld(double placeCost) {
        return DigTestWorld.wrap(corridorGapBase()).withPlaceable(2, 0, 0, placeCost);
    }

    private static DigTestWorld corridorTwoGapWorld(double placeCost) {
        NavWorldBuilder builder = corridorGapBuilder();
        builder.set(3, 0, 0, NavBlockKind.PASSABLE);
        return DigTestWorld.wrap(builder.build())
                .withPlaceable(2, 0, 0, placeCost)
                .withPlaceable(3, 0, 0, placeCost);
    }

    private static DigTestWorld stepUpWorld(double placeCost) {
        return DigTestWorld.wrap(openFlatBuilder().build())
                .withPlaceable(2, 1, 0, placeCost);
    }

    private static DigTestWorld stepUpIntegrationWorld(double placeCost) {
        NavWorldBuilder builder = flatBuilder(0, 5, -1, 1, 5);
        builder.fill(0, 1, -1, 5, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 5, 5, 1, NavBlockKind.SOLID);
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        builder.set(3, 1, 0, NavBlockKind.SOLID);
        return DigTestWorld.wrap(builder.build()).withPlaceable(2, 1, 0, placeCost);
    }

    private static DigTestWorld openGapWorld(double placeCost) {
        NavWorldBuilder builder = openFlatBuilder();
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        return DigTestWorld.wrap(builder.build()).withPlaceable(2, 0, 0, placeCost);
    }

    private static DigTestWorld corridorFootWallWorld() {
        NavWorldBuilder builder = flatBuilder(0, 5, -1, 1, 5);
        builder.fill(0, 1, -1, 5, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 5, 5, 1, NavBlockKind.SOLID);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        return DigTestWorld.wrap(builder.build()).withBreakable(2, 1, 0, 1.0);
    }
}
