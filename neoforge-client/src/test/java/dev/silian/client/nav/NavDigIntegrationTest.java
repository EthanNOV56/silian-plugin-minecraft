package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/** Cross-cutting M4a integration: flags, combined paths, follower fail-safe. */
class NavDigIntegrationTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void allowBreakOnlyDoesNotEnablePlacement() {
        DigTestWorld world = corridorGapWorld(0.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.mineOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void allowPlaceOnlyDoesNotEnableMining() {
        DigTestWorld world = corridorFootWallWorld();
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.placeOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void combinedPathMinesThenBridgesThenWalks() {
        DigTestWorld world = combinedWorld();
        NavSettings settings = NavTestSupport.digOnly();
        NavGoal goal = new NavGoalBlock(4, 1, 0);
        NavResult result = new AStarPathfinder().find(world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        List<NavMove> moves = result.path().nodes().stream()
                .map(NavPathNode::move)
                .filter(move -> move != null)
                .toList();
        assertEquals(List.of(NavMove.MINE, NavMove.PLACE, NavMove.WALK), moves);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void combinedWorldWithoutFlagsReportsNoPath() {
        DigTestWorld world = combinedWorld();
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(4, 1, 0), NavTestSupport.walkOnly());
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void digFlagsOnlyAddEdgesToTheExistingGraph() {
        DigTestWorld world = combinedWorld();
        Set<NavTestSupport.Step> base = NavTestSupport.generate(
                        world, NavTestSupport.walkOnly(), 1, 1, 0)
                .stream()
                .filter(step -> !step.move().isBlockOperation())
                .collect(Collectors.toSet());
        Set<NavTestSupport.Step> dig = NavTestSupport.generate(
                        world, NavTestSupport.digOnly(), 1, 1, 0)
                .stream()
                .filter(step -> !step.move().isBlockOperation())
                .collect(Collectors.toSet());
        assertEquals(base, dig, "M4a must not change existing edge legality or costs");
    }

    @Test
    void digFlagsDoNotChangeStartOrGoalValidation() {
        DigTestWorld world = combinedWorld();
        NavSettings settings = NavTestSupport.digOnly();
        NavResult badStart = new AStarPathfinder().find(
                world, 2, 1, 0, new NavGoalBlock(4, 1, 0), settings);
        assertEquals(NavStatus.INVALID_START, badStart.status());
        NavResult badGoal = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(2, 1, 0), settings);
        assertEquals(NavStatus.INVALID_GOAL, badGoal.status());
    }

    @Test
    void emptyLikeWorldEmitsNoBlockOperationEdges() {
        NavWorld world = NavWorldBuilder.of(0, ".").build();
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.digOnly(), 0, 0, 0);
        assertTrue(steps.isEmpty(), "unloaded neighbours must not produce edges: " + steps);
    }

    @Test
    void followerReportsUnsupportedMineInsteadOfWalkingIntoTheWall() {
        NavPath path = NavPath.of(
                new NavPathNode(1, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 0, NavMove.MINE, 14.633));
        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavInput input = follower.tick(player);
        assertTrue(input.stop());
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_UNSUPPORTED_MOVE, follower.replanReason());
        assertFalse(follower.arrived());
        assertFalse(follower.cancelled());
        assertTrue(follower.tick(player).stop());
        assertEquals(NavPathFollower.REASON_UNSUPPORTED_MOVE, follower.replanReason());
    }

    @Test
    void followerReportsUnsupportedPlaceInsteadOfSteppingIntoAir() {
        NavPath path = NavPath.of(
                new NavPathNode(1, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 0, NavMove.PLACE, 24.633));
        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());
        NavInput input = follower.tick(player);
        assertTrue(input.stop());
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_UNSUPPORTED_MOVE, follower.replanReason());
        assertFalse(follower.arrived());
    }

    @Test
    void completedMineBehavesLikeAWalkIntoTheClearedCell() {
        NavPath path = NavPath.of(
                new NavPathNode(1, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 0, NavMove.MINE, 14.633));
        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        follower.completeBlockOperation(1);
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());

        NavInput input = follower.tick(player);

        assertFalse(input.stop());
        assertTrue(input.dx() > 0.5, "the cleared cell must be walked into: " + input);
        assertFalse(follower.needsReplan());
    }

    @Test
    void completedStepUpPlaceJumpsOntoThePlacedBlock() {
        NavPath path = NavPath.of(
                new NavPathNode(1, 1, 0, null, 0.0),
                new NavPathNode(2, 2, 0, NavMove.PLACE, 24.633));
        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        follower.completeBlockOperation(1);
        FakeNavPlayer player = FakeNavPlayer.atNode(path.start());

        NavInput input = follower.tick(player);

        assertFalse(input.stop());
        assertTrue(input.jump(), "a PLACE step-up needs the same launch jump as JUMP_UP");
        assertFalse(follower.needsReplan());
    }

    @Test
    void followerPausesWhenAdvancingOntoAnUnexecutedBlockOperation() {
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(1, 1, 0, NavMove.WALK, 4.633),
                new NavPathNode(2, 1, 0, NavMove.MINE, 14.633));
        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(1.5, 1.0, 0.5);
        player.onGround(true);

        NavInput input = follower.tick(player);

        assertTrue(input.stop());
        assertFalse(follower.needsReplan(), "the engine gets a chance to execute the operation");
        assertEquals(2, follower.nodeIndex());
    }

    @Test
    void digPathTotalCostIsTheSumOfItsEdges() {
        DigTestWorld world = combinedWorld();
        NavSettings settings = NavTestSupport.digOnly();
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(4, 1, 0), settings);
        assertEquals(NavStatus.FOUND, result.status());
        double sum = result.path().nodes().stream()
                .mapToDouble(NavPathNode::cost)
                .sum();
        assertEquals(sum, result.path().totalCost(), EPSILON);
        NavPathNode mined = result.path().nodes().stream()
                .filter(node -> node.move() == NavMove.MINE)
                .findFirst()
                .orElse(null);
        assertNotNull(mined);
        assertEquals(10.0 + NavCosts.WALK, mined.cost(), EPSILON);
        NavPathNode placed = result.path().nodes().stream()
                .filter(node -> node.move() == NavMove.PLACE)
                .findFirst()
                .orElse(null);
        assertNotNull(placed);
        assertEquals(NavCosts.placeCost(3.5, settings.placeCost(), NavMove.WALK),
                placed.cost(), EPSILON);
    }

    @Test
    void blockOperationFlagsAreIndependentOfWaterAndParkour() {
        ArrayNavWorld flat = NavTestSupport.flat(0, 5, -2, 2, 0, 4);
        List<NavTestSupport.Step> base = NavTestSupport.generate(
                flat, NavSettings.builder().allowSprint(false).build(), 1, 1, 0);
        List<NavTestSupport.Step> dig = NavTestSupport.generate(
                flat, NavSettings.builder()
                        .allowSprint(false)
                        .allowBreak(true)
                        .allowPlace(true)
                        .build(),
                1, 1, 0);
        assertEquals(base.size(), dig.size());
        assertNull(dig.stream()
                .filter(step -> step.move().isBlockOperation())
                .findFirst()
                .orElse(null));
    }

    private static DigTestWorld combinedWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -1, 6, 0, 1, NavBlockKind.SOLID);
        builder.fill(0, 1, -1, 6, 5, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 1, -1, 6, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 6, 5, 1, NavBlockKind.SOLID);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 3, 0, NavBlockKind.SOLID);
        builder.set(3, 0, 0, NavBlockKind.PASSABLE);
        builder.set(3, 1, 0, NavBlockKind.PASSABLE);
        builder.set(3, 2, 0, NavBlockKind.PASSABLE);
        return DigTestWorld.wrap(builder.build())
                .withBreakable(2, 1, 0, 10.0)
                .withPlaceable(3, 0, 0, 3.5);
    }

    private static DigTestWorld corridorFootWallWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -1, 5, 0, 1, NavBlockKind.SOLID);
        builder.fill(0, 1, -1, 5, 5, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 1, -1, 5, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 5, 5, 1, NavBlockKind.SOLID);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 3, 0, NavBlockKind.SOLID);
        return DigTestWorld.wrap(builder.build()).withBreakable(2, 1, 0, 10.0);
    }

    private static DigTestWorld corridorGapWorld(double placeCost) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -1, 5, 0, 1, NavBlockKind.SOLID);
        builder.fill(0, 1, -1, 5, 5, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 1, -1, 5, 5, -1, NavBlockKind.SOLID);
        builder.fill(0, 1, 1, 5, 5, 1, NavBlockKind.SOLID);
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        return DigTestWorld.wrap(builder.build()).withPlaceable(2, 0, 0, placeCost);
    }
}
