package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class AStarPathfinderTest {

    private static final double EPSILON = 1.0e-6;
    private static final NavSettings WALK = NavTestSupport.walkOnly();

    private final AStarPathfinder pathfinder = new AStarPathfinder();

    @Test
    void straightPathIsFoundAndUsesSprintOnOpenGround() {
        ArrayNavWorld world = openWorld();
        NavGoal goal = new NavGoalBlock(5, 1, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(5, result.path().size() - 1);
        assertEquals(5 * NavCosts.SPRINT, result.path().totalCost(), EPSILON);
        assertTrue(goal.isGoal(new NavNode(5, 1, 0)));
        for (int i = 1; i < result.path().size(); i++) {
            assertEquals(NavMove.SPRINT, result.path().nodes().get(i).move());
        }
        NavTestSupport.assertLegalPath(world, NavSettings.defaults(), goal, result.path());
        assertTrue(result.expanded() > 0);
        assertTrue(result.elapsedMs() >= 0);
    }

    @Test
    void sprintCanBeDisabledForTheWholeSearch() {
        ArrayNavWorld world = openWorld();
        NavGoal goal = new NavGoalBlock(5, 1, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(5 * NavCosts.WALK, result.path().totalCost(), EPSILON);
        for (int i = 1; i < result.path().size(); i++) {
            assertEquals(NavMove.WALK, result.path().nodes().get(i).move());
        }
    }

    @Test
    void diagonalPathIsFoundWithDiagonalCosts() {
        ArrayNavWorld world = openWorld();
        NavGoal goal = new NavGoalBlock(5, 1, 5);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(5, result.path().size() - 1);
        assertEquals(5 * NavCosts.WALK * Math.sqrt(2.0),
                result.path().totalCost(), EPSILON);
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
    }

    @Test
    void diagonalDisabledFallsBackToCardinalSteps() {
        ArrayNavWorld world = openWorld();
        NavGoal goal = new NavGoalBlock(2, 1, 2);
        NavSettings settings = NavSettings.builder()
                .allowDiagonal(false)
                .allowSprint(false)
                .build();
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(4, result.path().size() - 1);
        assertEquals(4 * NavCosts.WALK, result.path().totalCost(), EPSILON);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void wallDetourIsFoundAndStaysOutOfTheWall() {
        NavWorldBuilder builder = flatBuilder(-2, 8, -3, 3, 0, 4);
        for (int z = -1; z <= 1; z++) {
            for (int y = 1; y <= 3; y++) {
                builder.set(3, y, z, NavBlockKind.SOLID);
            }
        }
        ArrayNavWorld world = builder.build();
        NavGoal goal = new NavGoalBlock(5, 1, 0);
        NavResult result = pathfinder.find(world, 1, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
        for (NavPathNode node : result.path().nodes()) {
            if (node.x() == 3) {
                assertTrue(Math.abs(node.z()) >= 2, "path entered the wall: " + node);
            }
        }
        assertTrue(result.path().totalCost() > 4 * NavCosts.WALK);
    }

    @Test
    void oneBlockStepIsJumpedAndFollowedByADrop() {
        NavWorldBuilder builder = flatBuilder(-4, 8, -4, 4, 0, 5);
        for (int z = -4; z <= 4; z++) {
            builder.set(2, 1, z, NavBlockKind.SOLID);
        }
        ArrayNavWorld world = builder.build();
        NavGoal goal = new NavGoalBlock(3, 1, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
        assertTrue(result.path().nodes().stream()
                .anyMatch(node -> node.move() == NavMove.JUMP_UP));
        assertTrue(result.path().nodes().stream()
                .anyMatch(node -> node.move() == NavMove.FALL_1));
    }

    @Test
    void twoBlockStepIsNotReachable() {
        NavWorldBuilder builder = flatBuilder(-4, 8, -4, 4, 0, 5);
        for (int z = -4; z <= 4; z++) {
            builder.set(2, 1, z, NavBlockKind.SOLID);
            builder.set(2, 2, z, NavBlockKind.SOLID);
        }
        ArrayNavWorld world = builder.build();
        NavGoal goal = new NavGoalBlock(3, 1, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.NO_PATH, result.status());
        assertTrue(result.expanded() > 0);
    }

    @Test
    void oneBlockDropIsFound() {
        ArrayNavWorld world = shelfWorld(0, 6);
        NavGoal goal = new NavGoalBlock(2, 0, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
        assertTrue(result.path().nodes().stream()
                .anyMatch(node -> node.move() == NavMove.FALL_1));
    }

    @Test
    void threeBlockDropIsFound() {
        ArrayNavWorld world = shelfWorld(2, 7);
        NavGoal goal = new NavGoalBlock(2, 0, 0);
        NavResult result = pathfinder.find(world, 0, 3, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
        assertTrue(result.path().nodes().stream()
                .anyMatch(node -> node.move() == NavMove.FALL_3));
    }

    @Test
    void fourBlockDropIsBlockedByDefault() {
        ArrayNavWorld world = shelfWorld(3, 8);
        NavGoal goal = new NavGoalBlock(2, 0, 0);
        NavResult result = pathfinder.find(world, 0, 4, 0, goal, WALK);
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void fourBlockDropIsFoundWhenMaxFallAllowsIt() {
        ArrayNavWorld world = shelfWorld(3, 8);
        NavGoal goal = new NavGoalBlock(2, 0, 0);
        NavSettings settings = NavSettings.builder()
                .maxFallBlocks(4)
                .allowSprint(false)
                .build();
        NavResult result = pathfinder.find(world, 0, 4, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
        assertTrue(result.path().nodes().stream()
                .anyMatch(node -> node.move() == NavMove.FALL_4));
    }

    @Test
    void unloadedGapMakesTheGoalUnreachable() {
        NavWorldBuilder builder = flatBuilder(-1, 5, -2, 2, 0, 4);
        for (int y = 1; y <= 4; y++) {
            builder.unload(2, y, 0);
            for (int z = -2; z <= 2; z++) {
                builder.unload(2, y, z);
            }
        }
        ArrayNavWorld world = builder.build();
        NavGoal goal = new NavGoalBlock(4, 1, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void unloadedGoalIsRejectedBeforeSearch() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(40, 1, 0));
        assertEquals(NavStatus.INVALID_GOAL, result.status());
        assertEquals(0, result.expanded());
        assertTrue(result.path().isEmpty());
    }

    @Test
    void solidGoalIsRejectedBeforeSearch() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(2, 0, 0));
        assertEquals(NavStatus.INVALID_GOAL, result.status());
    }

    @Test
    void unsupportedGoalIsRejectedBeforeSearch() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(2, 2, 0));
        assertEquals(NavStatus.INVALID_GOAL, result.status());
    }

    @Test
    void unloadedStartIsRejected() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 40, 1, 0, new NavGoalBlock(2, 1, 0));
        assertEquals(NavStatus.INVALID_START, result.status());
    }

    @Test
    void solidStartIsRejected() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 2, 0, 0, new NavGoalBlock(5, 1, 0));
        assertEquals(NavStatus.INVALID_START, result.status());
    }

    @Test
    void blockedStartHeadroomIsRejected() {
        ArrayNavWorld world = groundBuilder(5).set(0, 2, 0, NavBlockKind.SOLID).build();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(3, 1, 0));
        assertEquals(NavStatus.INVALID_START, result.status());
    }

    @Test
    void dangerAdjacentStartIsRejectedByDefault() {
        ArrayNavWorld world = groundBuilder(5).set(1, 1, 0, NavBlockKind.DANGER).build();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(3, 1, 0));
        assertEquals(NavStatus.INVALID_START, result.status());
    }

    @Test
    void dangerAdjacentStartIsAllowedWhenTheSettingIsOff() {
        ArrayNavWorld world = groundBuilder(5).set(1, 1, 0, NavBlockKind.DANGER).build();
        NavSettings settings = NavSettings.builder().avoidDangerAdjacent(false).build();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(3, 1, 0), settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavTestSupport.assertLegalPath(world, settings, new NavGoalBlock(3, 1, 0), result.path());
    }

    @Test
    void enclosedStartHasNoPath() {
        NavWorldBuilder builder = flatBuilder(-3, 5, -3, 3, 0, 5);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                builder.set(dx, 1, dz, NavBlockKind.SOLID);
                builder.set(dx, 2, dz, NavBlockKind.SOLID);
            }
        }
        ArrayNavWorld world = builder.build();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(3, 1, 0));
        assertEquals(NavStatus.NO_PATH, result.status());
        assertEquals(1, result.expanded());
    }

    @Test
    void maxNodesBudgetIsReported() {
        ArrayNavWorld world = openWorld(12);
        NavSettings settings = NavSettings.builder().maxNodes(5).build();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(10, 1, 10), settings);
        assertEquals(NavStatus.MAX_NODES, result.status());
        assertEquals(5, result.expanded());
        assertTrue(result.path().isEmpty());
    }

    @Test
    void maxPathBudgetIsReportedAfterFindingTheOptimalRoute() {
        ArrayNavWorld world = openWorld(12);
        NavSettings settings = NavSettings.builder().maxPath(5).build();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(10, 1, 0), settings);
        assertEquals(NavStatus.PATH_TOO_LONG, result.status());
        assertTrue(result.expanded() > 0);
        assertTrue(result.path().isEmpty());
    }

    @Test
    void timeoutIsCheckedEverySixtyFourExpansions() {
        ArrayNavWorld world = openWorld(80);
        AtomicLong now = new AtomicLong();
        AStarPathfinder timed = new AStarPathfinder(() -> now.addAndGet(1000L));
        NavSettings settings = NavSettings.builder()
                .timeoutMs(100L)
                .maxNodes(1000)
                .build();
        NavResult result = timed.find(world, 0, 1, 0, new NavGoalBlock(70, 1, 70), settings);
        assertEquals(NavStatus.SEGMENT, result.status());
        assertEquals(64, result.expanded(),
                "the >5-block best candidate switches the search to the primary deadline");
        assertFalse(result.path().isEmpty());
        assertTrue(NavCosts.octile(
                result.path().end().x(), result.path().end().z()) > 5.0);
    }

    @Test
    void zeroTimeoutDisablesTheTimeout() {
        ArrayNavWorld world = openWorld(40);
        AtomicLong now = new AtomicLong();
        AStarPathfinder timed = new AStarPathfinder(() -> now.addAndGet(1000L));
        NavSettings settings = NavSettings.builder()
                .timeoutMs(0L)
                .maxNodes(20_000)
                .build();
        NavResult result = timed.find(world, 0, 1, 0, new NavGoalBlock(30, 1, 30), settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(result.expanded() >= 64, "expected a search long enough to hit a timeout check");
    }

    @Test
    void startEqualToGoalReturnsASingleNodePath() {
        ArrayNavWorld world = openWorld();
        NavGoal goal = new NavGoalBlock(0, 1, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(1, result.path().size());
        assertEquals(0.0, result.path().totalCost());
        assertNull(result.path().start().move());
        assertEquals(1, result.expanded());
        NavTestSupport.assertLegalPath(world, NavSettings.defaults(), goal, result.path());
    }

    @Test
    void foundRouteIsCostOptimal() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(4, 1, 0));
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(4 * NavCosts.SPRINT, result.path().totalCost(), EPSILON);
    }

    @Test
    void dangerAdjacentCellsAreAvoidedOnTheRoute() {
        NavWorldBuilder builder = flatBuilder(-6, 6, -4, 4, 0, 5);
        builder.set(2, 1, 0, NavBlockKind.DANGER);
        ArrayNavWorld world = builder.build();
        NavGoal goal = new NavGoalBlock(4, 1, 0);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal);
        assertEquals(NavStatus.FOUND, result.status());
        NavTestSupport.assertLegalPath(world, NavSettings.defaults(), goal, result.path());
        for (NavPathNode node : result.path().nodes()) {
            assertFalse(Math.abs(node.x() - 2) <= 1 && Math.abs(node.z()) <= 1,
                    "path entered danger adjacency: " + node);
        }
    }

    @Test
    void nearGoalIsReached() {
        ArrayNavWorld world = openWorld();
        NavGoalNear goal = new NavGoalNear(5, 1, 0, 1);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(goal.isGoal(new NavNode(
                result.path().end().x(), result.path().end().y(), result.path().end().z())));
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
    }

    @Test
    void xzGoalIsReachedAtAnyHeight() {
        ArrayNavWorld world = openWorld();
        NavGoalXZ goal = new NavGoalXZ(5, 0, 1);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(goal.isGoal(new NavNode(
                result.path().end().x(), result.path().end().y(), result.path().end().z())));
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
    }

    @Test
    void compositeAnyGoalIsReached() {
        ArrayNavWorld world = openWorld();
        NavGoalComposite goal = NavGoalComposite.any(
                new NavGoalBlock(5, 1, 0), new NavGoalBlock(-5, 1, 0));
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(goal.isGoal(new NavNode(
                result.path().end().x(), result.path().end().y(), result.path().end().z())));
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
    }

    @Test
    void compositeAllGoalIsReached() {
        ArrayNavWorld world = openWorld();
        NavGoalComposite goal = NavGoalComposite.all(
                new NavGoalBlock(5, 1, 0), new NavGoalXZ(5, 0, 1));
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(goal.isGoal(new NavNode(
                result.path().end().x(), result.path().end().y(), result.path().end().z())));
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
    }

    @Test
    void invertedGoalFindsAnyOtherStandableNode() {
        ArrayNavWorld world = openWorld();
        NavGoalInverted goal = new NavGoalInverted(new NavGoalBlock(0, 1, 0));
        NavResult result = pathfinder.find(world, 0, 1, 0, goal, WALK);
        assertEquals(NavStatus.FOUND, result.status());
        NavPathNode end = result.path().end();
        assertNotEquals(NavNode.key(0, 1, 0), NavNode.key(end.x(), end.y(), end.z()));
        assertTrue(goal.isGoal(new NavNode(end.x(), end.y(), end.z())));
        NavTestSupport.assertLegalPath(world, WALK, goal, result.path());
    }

    @Test
    void supportedStartToleranceIsOptInAndStartOnly() {
        NavWorldBuilder builder = groundBuilder(4);
        builder.set(0, 1, 0, NavBlockKind.SOLID); // slab/stairs reach the core as SOLID
        ArrayNavWorld world = builder.build();
        NavGoal goal = new NavGoalBlock(2, 1, 0);

        assertEquals(
                NavStatus.INVALID_START,
                pathfinder.find(world, 0, 1, 0, goal, WALK).status(),
                "strict start validation stays the default");

        NavResult supported = pathfinder.find(world, 0, 1, 0, goal, WALK, true);
        assertEquals(NavStatus.FOUND, supported.status());
        assertTrue(supported.path().size() > 1);
        for (int index = 1; index < supported.path().size(); index++) {
            NavPathNode node = supported.path().nodes().get(index);
            assertTrue(
                    NavStanding.isNavigableCell(world, node.x(), node.y(), node.z(), WALK),
                    "intermediate waypoints must remain strictly navigable: " + node);
        }
    }

    @Test
    void interruptedSearchStopsAtTheNextCheckpoint() {
        ArrayNavWorld world = openWorld(80);
        NavSettings settings = NavSettings.builder().maxNodes(1000).build();
        Thread.currentThread().interrupt();
        try {
            NavResult result = pathfinder.find(
                    world, 0, 1, 0, new NavGoalXZ(200, 200, 0), settings);
            assertEquals(NavStatus.SEGMENT, result.status());
            assertEquals(64, result.expanded());
            assertFalse(result.path().isEmpty());
            assertFalse(
                    Thread.currentThread().isInterrupted(),
                    "the 64-expansion checkpoint consumes the interrupt flag");
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void invalidStartWinsOverInvalidGoal() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 40, 1, 40, new NavGoalBlock(40, 1, 0));
        assertEquals(NavStatus.INVALID_START, result.status());
    }

    @Test
    void unrepresentableStartIsRejected() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(
                world, NavNode.MAX_COORD + 1, 1, 0, new NavGoalBlock(2, 1, 0));
        assertEquals(NavStatus.INVALID_START, result.status());
    }

    @Test
    void inconsistentHeuristicStillReopensAndFindsTheOptimalRoute() {
        ArrayNavWorld world = openWorld(25);
        NavGoal goal = new InconsistentGoal(18, 1, 0);
        AStarPathfinder finder = new AStarPathfinder();
        NavResult result = finder.find(world, 0, 1, 0, goal);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(18 * NavCosts.SPRINT, result.path().totalCost(), EPSILON);
        assertTrue(finder.lastReopenCount() > 0,
                "expected at least one reopened node, got " + finder.lastReopenCount());
        NavTestSupport.assertLegalPath(world, NavSettings.defaults(), goal, result.path());
    }

    @Test
    void negativeStartAndGoalCoordinatesAreSupported() {
        ArrayNavWorld world = openWorld();
        NavGoal goal = new NavGoalBlock(-1, 1, -1);
        NavResult result = pathfinder.find(world, -4, 1, -4, goal);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(-1, result.path().end().x());
        assertEquals(-1, result.path().end().z());
        NavTestSupport.assertLegalPath(world, NavSettings.defaults(), goal, result.path());
    }

    @Test
    void startAtMinYIsRejected() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 0, world.minY(), 0, new NavGoalBlock(3, 1, 0));
        assertEquals(NavStatus.INVALID_START, result.status());
    }

    @Test
    void startAtMaxYIsRejected() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 0, world.maxY(), 0, new NavGoalBlock(3, 1, 0));
        assertEquals(NavStatus.INVALID_START, result.status());
    }

    @Test
    void goalAtMaxYIsRejected() {
        ArrayNavWorld world = openWorld();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(3, world.maxY(), 0));
        assertEquals(NavStatus.INVALID_GOAL, result.status());
    }

    @Test
    void maxNodesIntegerMaximumDoesNotOverflowTheReconstructGuard() {
        ArrayNavWorld world = openWorld();
        NavSettings settings = NavSettings.builder().maxNodes(Integer.MAX_VALUE).build();
        NavResult result = pathfinder.find(world, 0, 1, 0, new NavGoalBlock(3, 1, 0), settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavTestSupport.assertLegalPath(world, settings, new NavGoalBlock(3, 1, 0), result.path());
    }

    @Test
    void diagonalJumpUpIsUsedWhenItIsTheCheapestRoute() {
        ArrayNavWorld world = groundBuilder(5).set(1, 1, 1, NavBlockKind.SOLID).build();
        NavGoal goal = new NavGoalBlock(1, 2, 1);
        NavResult result = pathfinder.find(world, 0, 1, 0, goal);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(2, result.path().size());
        assertEquals(NavMove.JUMP_UP, result.path().end().move());
        assertEquals(NavCosts.moveCost(NavMove.JUMP_UP, true),
                result.path().totalCost(), EPSILON);
        NavTestSupport.assertLegalPath(world, NavSettings.defaults(), goal, result.path());
    }

    @Test
    void nullArgumentsAreRejected() {
        ArrayNavWorld world = openWorld();
        NavGoalBlock goal = new NavGoalBlock(2, 1, 0);
        assertThrows(NullPointerException.class,
                () -> pathfinder.find(null, 0, 1, 0, goal));
        assertThrows(NullPointerException.class,
                () -> pathfinder.find(world, 0, 1, 0, (NavGoal) null));
        assertThrows(NullPointerException.class,
                () -> pathfinder.find(world, 0, 1, 0, goal, null));
    }

    /** Deliberately inconsistent but admissible goal used to force re-opening. */
    private static final class InconsistentGoal implements NavGoal {
        private final int x;
        private final int y;
        private final int z;

        private InconsistentGoal(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public boolean isGoal(NavNode node) {
            return node.x == x && node.y == y && node.z == z;
        }

        @Override
        public double heuristic(NavNode node) {
            if (node.z >= 1) {
                return 0.0;
            }
            if (node.x == 2 && node.y == 1 && node.z == 0) {
                return 0.0;
            }
            return NavCosts.heuristic(x - node.x, y - node.y, z - node.z);
        }
    }

    private static ArrayNavWorld openWorld() {
        return openWorld(10);
    }

    private static ArrayNavWorld openWorld(int radius) {
        return NavTestSupport.flat(-radius, radius, -radius, radius, 0, 4);
    }

    private static NavWorldBuilder groundBuilder(int airTop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-4, 0, -4, 4, 0, 4, NavBlockKind.SOLID);
        builder.fill(-4, 1, -4, 4, airTop, 4, NavBlockKind.PASSABLE);
        return builder;
    }

    private static NavWorldBuilder flatBuilder(
            int minX, int maxX, int minZ, int maxZ, int groundY, int airTop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(minX, groundY, minZ, maxX, groundY, maxZ, NavBlockKind.SOLID);
        builder.fill(minX, groundY + 1, minZ, maxX, airTop, maxZ, NavBlockKind.PASSABLE);
        return builder;
    }

    private static ArrayNavWorld shelfWorld(int shelfTopY, int airTop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-4, -1, -4, 4, -1, 4, NavBlockKind.SOLID);
        builder.fill(-4, 0, -4, 4, airTop, 4, NavBlockKind.PASSABLE);
        builder.fill(-4, 0, -4, 0, shelfTopY, 4, NavBlockKind.SOLID);
        return builder.build();
    }
}
