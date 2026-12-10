package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** M2a parkour edges: 1/2-cell gaps, safety, fall bound, and conservative limits. */
class NavParkourTest {

    private static final double EPSILON = 1.0e-9;

    private final AStarPathfinder pathfinder = new AStarPathfinder();

    @Test
    void oneCellGapGeneratesParkourOne() {
        ArrayNavWorld world = corridorWorld(1);
        NavSettings settings = NavTestSupport.parkourOnly();

        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 2, 1, 0, NavMove.PARKOUR_1);

        assertEquals(NavCosts.PARKOUR_1, step.cost(), EPSILON);
    }

    @Test
    void twoCellGapGeneratesParkourTwoAndNotAShortParkourOne() {
        ArrayNavWorld world = corridorWorld(1, 2);
        NavSettings settings = NavTestSupport.parkourOnly();

        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 3, 1, 0, NavMove.PARKOUR_2);

        assertEquals(NavCosts.PARKOUR_2, step.cost(), EPSILON);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0), 2, 1, 0, NavMove.PARKOUR_1));
    }

    @Test
    void threeCellGapIsNeverGenerated() {
        ArrayNavWorld world = corridorWorld(1, 2, 3);
        NavSettings settings = NavTestSupport.parkourOnly();

        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 0, 1, 0);
        for (NavTestSupport.Step step : steps) {
            assertFalse(step.move().isParkour(), "three-cell gap edge emitted: " + step);
        }
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 4, 1, 0);

        NavResult result = pathfinder.find(
                world, 0, 1, 0, new NavGoalBlock(4, 1, 0), settings);
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void parkourIsDisabledByDefault() {
        ArrayNavWorld world = corridorWorld(1);
        NavSettings settings = NavTestSupport.walkOnly();

        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 0, 1, 0);
        for (NavTestSupport.Step step : steps) {
            assertFalse(step.move().isParkour(), "parkour edge emitted while disabled: " + step);
        }
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 2, 1, 0);

        NavResult result = pathfinder.find(
                world, 0, 1, 0, new NavGoalBlock(4, 1, 0), settings);
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void parkourDoesNotShortcutFlatGround() {
        ArrayNavWorld world = NavTestSupport.flat(-2, 4, -2, 2, 0, 5);
        NavSettings settings = NavTestSupport.parkourOnly();

        for (NavTestSupport.Step step : NavTestSupport.generate(world, settings, 0, 1, 0)) {
            assertFalse(step.move().isParkour(),
                    "parkour over standable ground must not be generated: " + step);
        }
    }

    @Test
    void unsafeParkourLandingsAreRejected() {
        NavSettings settings = NavTestSupport.parkourOnly();

        ArrayNavWorld blockedHeadroom = NavTestSupport.withCell(
                corridorWorld(1), 2, 3, 0, NavBlockKind.SOLID);
        NavTestSupport.assertNoLanding(blockedHeadroom, settings, 0, 1, 0, 2, 1, 0);

        ArrayNavWorld dangerAdjacent = NavTestSupport.withCell(
                corridorWorld(1), 2, 1, 1, NavBlockKind.DANGER);
        NavTestSupport.assertNoLanding(dangerAdjacent, settings, 0, 1, 0, 2, 1, 0);

        ArrayNavWorld waterLanding = NavTestSupport.withCell(
                corridorWorld(1), 2, 1, 0, NavBlockKind.WATER);
        NavTestSupport.assertNoLanding(waterLanding, settings, 0, 1, 0, 2, 1, 0);

        ArrayNavWorld noSupport = corridorWorld(1, 2);
        NavTestSupport.assertNoLanding(noSupport, settings, 0, 1, 0, 2, 1, 0);
    }

    @Test
    void parkourDoesNotJumpDownward() {
        ArrayNavWorld world = dropWorld(4);
        NavSettings allowFour = NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowParkour(true)
                .maxFallBlocks(4)
                .build();
        NavSettings allowThree = allowFour.withMaxFallBlocks(3);

        // Baritone MovementParkour only produces flat or one-block-higher
        // landings. The two-cell-away lower platform below is not an adjacent
        // fall either, so no edge may reach it at all.
        for (NavTestSupport.Step step : NavTestSupport.generate(world, allowFour, 0, 4, 0)) {
            assertFalse(step.move().isParkour(), "downward parkour edge emitted: " + step);
        }
        NavTestSupport.assertNoLanding(world, allowFour, 0, 4, 0, 2, 0, 0);

        NavResult allowed = pathfinder.find(
                world, 0, 4, 0, new NavGoalBlock(2, 0, 0), allowFour);
        assertEquals(NavStatus.NO_PATH, allowed.status());

        NavResult rejected = pathfinder.find(
                world, 0, 4, 0, new NavGoalBlock(2, 0, 0), allowThree);
        assertEquals(NavStatus.NO_PATH, rejected.status());
    }

    @Test
    void parkourPathIsFoundAcrossAOneCellGap() {
        ArrayNavWorld world = corridorWorld(1);
        NavSettings settings = NavTestSupport.parkourOnly();
        NavGoal goal = new NavGoalBlock(4, 1, 0);

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);

        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(NavCosts.PARKOUR_1 + 2 * NavCosts.WALK,
                result.path().totalCost(), EPSILON);
        assertTrue(result.path().nodes().stream()
                .anyMatch(node -> node.move() == NavMove.PARKOUR_1));
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void parkourPathIsFoundAcrossATwoCellGap() {
        ArrayNavWorld world = corridorWorld(1, 2);
        NavSettings settings = NavTestSupport.parkourOnly();
        NavGoal goal = new NavGoalBlock(4, 1, 0);

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);

        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(NavCosts.PARKOUR_2 + NavCosts.WALK,
                result.path().totalCost(), EPSILON);
        assertTrue(result.path().nodes().stream()
                .anyMatch(node -> node.move() == NavMove.PARKOUR_2));
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void diagonalParkourIsNotGenerated() {
        ArrayNavWorld base = NavTestSupport.flat(-2, 4, -2, 2, 0, 5);
        ArrayNavWorld world = NavTestSupport.withCell(base, 1, 0, 0, NavBlockKind.PASSABLE);
        NavSettings settings = NavTestSupport.parkourOnly();

        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 0, 1, 0);
        assertNotNull(NavTestSupport.findStep(steps, 2, 1, 0, NavMove.PARKOUR_1),
                "the cardinal one-cell gap must still be generated");
        assertNull(NavTestSupport.findStep(steps, 2, 1, 2, NavMove.PARKOUR_1));
        for (NavTestSupport.Step step : steps) {
            if (step.move().isParkour()) {
                assertTrue(step.x() == 0 || step.z() == 0,
                        "diagonal parkour edge emitted: " + step);
            }
        }
    }

    @Test
    void upwardParkourIsNotGenerated() {
        ArrayNavWorld world = raisedLandingWorld();
        NavSettings settings = NavTestSupport.parkourOnly();

        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 2, 2, 0);
        // Positive control: the same one-cell gap at the launch height is legal.
        NavTestSupport.assertGenerated(
                corridorWorld(1), settings, 0, 1, 0, 2, 1, 0, NavMove.PARKOUR_1);
    }

    @Test
    void diagonalParkourIsNotGeneratedEvenWithDiagonalMovementEnabled() {
        ArrayNavWorld world = NavTestSupport.withCell(
                NavTestSupport.flat(-2, 4, -2, 2, 0, 5), 1, 0, 0, NavBlockKind.PASSABLE);
        NavSettings settings = NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(true)
                .allowParkour(true)
                .build();

        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 0, 1, 0);
        assertNotNull(NavTestSupport.findStep(steps, 1, 1, 1, NavMove.WALK),
                "diagonal movement must be active for this test");
        assertNotNull(NavTestSupport.findStep(steps, 2, 1, 0, NavMove.PARKOUR_1));
        assertNull(NavTestSupport.findStep(steps, 2, 1, 2, NavMove.PARKOUR_1));
        for (NavTestSupport.Step step : steps) {
            if (step.move().isParkour()) {
                assertTrue(step.x() == 0 || step.z() == 0,
                        "diagonal parkour edge emitted: " + step);
            }
        }
    }

    private static ArrayNavWorld corridorWorld(int... gapXs) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 5, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 5, 5, 1, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -1, 5, 4, -1, NavBlockKind.SOLID);
        builder.fill(-1, 1, 1, 5, 4, 1, NavBlockKind.SOLID);
        for (int gapX : gapXs) {
            builder.set(gapX, 0, 0, NavBlockKind.PASSABLE);
        }
        return builder.build();
    }

    /** Start foot at {@code drop}, landing foot 0, with a one-cell gap between. */
    private static ArrayNavWorld dropWorld(int drop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, -1, -1, 3, drop + 4, 1, NavBlockKind.PASSABLE);
        builder.set(0, drop - 1, 0, NavBlockKind.SOLID);
        builder.set(2, -1, 0, NavBlockKind.SOLID);
        return builder.build();
    }

    /** Start foot y=1, one-cell gap, landing one block higher (foot y=2). */
    private static ArrayNavWorld raisedLandingWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, -1, -1, 3, 5, 1, NavBlockKind.PASSABLE);
        builder.set(0, 0, 0, NavBlockKind.SOLID);
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        return builder.build();
    }
}
