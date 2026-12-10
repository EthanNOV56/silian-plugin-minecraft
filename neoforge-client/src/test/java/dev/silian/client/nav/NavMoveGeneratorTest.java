package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class NavMoveGeneratorTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void levelCardinalMovesAreGeneratedAsWalkWhenSprintIsOff() {
        ArrayNavWorld world = groundWorld(4);
        NavSettings settings = NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .build();
        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 0, 1, 0);
        assertEquals(4, steps.size());
        NavTestSupport.assertGenerated(world, settings, 0, 1, 0, 1, 1, 0, NavMove.WALK);
        NavTestSupport.assertGenerated(world, settings, 0, 1, 0, -1, 1, 0, NavMove.WALK);
        NavTestSupport.assertGenerated(world, settings, 0, 1, 0, 0, 1, 1, NavMove.WALK);
        NavTestSupport.assertGenerated(world, settings, 0, 1, 0, 0, 1, -1, NavMove.WALK);
    }

    @Test
    void diagonalWalksUseTheSqrtTwoHorizontalCost() {
        ArrayNavWorld world = groundWorld(4);
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 1, 1, 1, NavMove.WALK);
        assertEquals(NavCosts.WALK * Math.sqrt(2.0), step.cost(), EPSILON);
    }

    @Test
    void diagonalMovesCanBeDisabled() {
        ArrayNavWorld world = groundWorld(4);
        NavSettings settings = NavSettings.builder().allowDiagonal(false).build();
        for (NavTestSupport.Step step : NavTestSupport.generate(world, settings, 0, 1, 0)) {
            assertTrue(step.x() == 0 || step.z() == 0, "diagonal edge emitted: " + step);
        }
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0), 1, 1, 1, NavMove.WALK));
    }

    @Test
    void diagonalFootCornerCutIsRejected() {
        ArrayNavWorld world = groundBuilder(5).set(1, 1, 0, NavBlockKind.SOLID).build();
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 1, 1);
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 2, 1);
    }

    @Test
    void diagonalHeadCornerCutIsRejected() {
        ArrayNavWorld world = groundBuilder(5).set(1, 2, 0, NavBlockKind.SOLID).build();
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 1, 1);
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 2, 1);
    }

    @Test
    void blockedDestinationColumnHasNoLevelMove() {
        ArrayNavWorld world = groundBuilder(5)
                .set(1, 1, 0, NavBlockKind.SOLID)
                .set(1, 2, 0, NavBlockKind.SOLID)
                .build();
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 1, 0);
    }

    @Test
    void jumpUpIsGeneratedOntoAOneBlockStep() {
        ArrayNavWorld world = groundBuilder(5).set(1, 1, 0, NavBlockKind.SOLID).build();
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 1, 2, 0, NavMove.JUMP_UP);
        assertEquals(NavCosts.moveCost(NavMove.JUMP_UP, false), step.cost(), EPSILON);
    }

    @Test
    void jumpUpRequiresLaunchAboveHeadSpace() {
        ArrayNavWorld world = groundBuilder(5)
                .set(1, 1, 0, NavBlockKind.SOLID)
                .set(0, 3, 0, NavBlockKind.SOLID)
                .build();
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 2, 0);
    }

    @Test
    void jumpUpRequiresLandingAboveHeadSpace() {
        ArrayNavWorld world = groundBuilder(5)
                .set(1, 1, 0, NavBlockKind.SOLID)
                .set(1, 4, 0, NavBlockKind.SOLID)
                .build();
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 2, 0);
    }

    @Test
    void twoBlockStepIsNotReachableWithTheOneBlockJump() {
        ArrayNavWorld world = groundBuilder(5)
                .set(1, 1, 0, NavBlockKind.SOLID)
                .set(1, 2, 0, NavBlockKind.SOLID)
                .build();
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 2, 0);
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 3, 0);
    }

    @Test
    void fallOneIsGeneratedAtAShelfEdge() {
        ArrayNavWorld world = shelfWorld(0, 6);
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 1, 0, 0, NavMove.FALL_1);
        assertEquals(NavCosts.fallEdgeCost(1), step.cost(), EPSILON);
        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 1, 1, 0);
    }

    @Test
    void fallThreeIsGeneratedAtADeepShelfEdge() {
        ArrayNavWorld world = shelfWorld(2, 7);
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 3, 0, 1, 0, 0, NavMove.FALL_3);
        assertEquals(NavCosts.fallEdgeCost(3), step.cost(), EPSILON);
    }

    @Test
    void fallFourRequiresExplicitMaxFall() {
        ArrayNavWorld world = shelfWorld(3, 8);
        NavTestSupport.assertNoLanding(
                world, NavTestSupport.walkOnly(), 0, 4, 0, 1, 0, 0);
        NavSettings allowFour = NavSettings.builder()
                .maxFallBlocks(4)
                .allowSprint(false)
                .build();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, allowFour, 0, 4, 0, 1, 0, 0, NavMove.FALL_4);
        assertEquals(NavCosts.fallEdgeCost(4), step.cost(), EPSILON);
    }

    @Test
    void zeroMaxFallDisablesAllFallEdges() {
        ArrayNavWorld world = shelfWorld(0, 6);
        NavSettings settings = NavSettings.builder()
                .maxFallBlocks(0)
                .allowSprint(false)
                .build();
        for (NavTestSupport.Step step : NavTestSupport.generate(world, settings, 0, 1, 0)) {
            assertFalse(step.move().isFall(), "unexpected fall edge: " + step);
        }
    }

    @Test
    void fallIsBlockedByAnIntermediateSolid() {
        NavWorldBuilder builder = shelfWorldBuilder(2, 7);
        builder.set(1, 1, 0, NavBlockKind.SOLID);
        ArrayNavWorld world = builder.build();
        NavSettings settings = NavTestSupport.walkOnly();
        assertNotNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 3, 0), 1, 2, 0, NavMove.FALL_1));
        NavTestSupport.assertNoLanding(world, settings, 0, 3, 0, 1, 0, 0);
    }

    @Test
    void fallIsBlockedByLavaInTheColumn() {
        NavWorldBuilder builder = shelfWorldBuilder(2, 7);
        builder.set(1, 1, 0, NavBlockKind.LAVA);
        ArrayNavWorld world = builder.build();
        NavSettings settings = NavTestSupport.walkOnly();
        for (NavTestSupport.Step step : NavTestSupport.generate(world, settings, 0, 3, 0)) {
            assertFalse(step.x() == 1 && step.z() == 0, "fall through lava emitted: " + step);
        }
    }

    @Test
    void waterLandingIsNotStandable() {
        NavWorldBuilder builder = shelfWorldBuilder(2, 7);
        builder.set(1, 0, 0, NavBlockKind.WATER);
        ArrayNavWorld world = builder.build();
        NavTestSupport.assertNoLanding(
                world, NavTestSupport.walkOnly(), 0, 3, 0, 1, 0, 0);
    }

    @Test
    void diagonalJumpUpIsGeneratedWhenTheRaisedSideColumnsAreClear() {
        ArrayNavWorld world = groundBuilder(5).set(1, 1, 1, NavBlockKind.SOLID).build();
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 1, 2, 1, NavMove.JUMP_UP);
        assertEquals(NavCosts.moveCost(NavMove.JUMP_UP, true), step.cost(), EPSILON);
    }

    @Test
    void diagonalJumpUpRejectsASolidBesideTheRaisedHead() {
        ArrayNavWorld world = groundBuilder(5)
                .set(1, 1, 1, NavBlockKind.SOLID)
                .set(1, 3, 0, NavBlockKind.SOLID)
                .build();
        NavTestSupport.assertNoLanding(
                world, NavTestSupport.walkOnly(), 0, 1, 0, 1, 2, 1);
    }

    @Test
    void diagonalJumpUpRejectsASolidBesideTheOtherOrthogonalColumn() {
        ArrayNavWorld world = groundBuilder(5)
                .set(1, 1, 1, NavBlockKind.SOLID)
                .set(0, 3, 1, NavBlockKind.SOLID)
                .build();
        NavTestSupport.assertNoLanding(
                world, NavTestSupport.walkOnly(), 0, 1, 0, 1, 2, 1);
    }

    @Test
    void diagonalDropChecksTheLandingLayerOrthogonalColumn() {
        NavWorldBuilder builder = cornerShelfWorldBuilder(2, 7);
        builder.set(1, 0, 0, NavBlockKind.SOLID);
        ArrayNavWorld world = builder.build();
        NavTestSupport.assertNoLanding(
                world, NavTestSupport.walkOnly(), 0, 3, 0, 1, 0, 1);
    }

    @Test
    void diagonalFallUsesTheDiagonalCost() {
        ArrayNavWorld world = cornerShelfWorld(2, 7);
        NavSettings settings = NavTestSupport.walkOnly();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 3, 0, 1, 0, 1, NavMove.FALL_3);
        assertEquals(NavCosts.fallEdgeCost(3) * Math.sqrt(2.0), step.cost(), EPSILON);
    }

    @Test
    void diagonalFallCornerCutIsRejected() {
        ArrayNavWorld world = shelfWorld(2, 7);
        NavTestSupport.assertNoLanding(
                world, NavTestSupport.walkOnly(), 0, 3, 0, 1, 0, 1);
    }

    @Test
    void sprintIsGeneratedOnAnOpenFlatRun() {
        ArrayNavWorld world = groundWorld(4);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, NavSettings.defaults(), 0, 1, 0, 1, 1, 0, NavMove.SPRINT);
        assertEquals(NavCosts.SPRINT, step.cost(), EPSILON);
        assertNotNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, NavTestSupport.walkOnly(), 0, 1, 0),
                1, 1, 0, NavMove.WALK));
    }

    @Test
    void sprintRequiresClearSpaceBeyondTheLanding() {
        ArrayNavWorld world = groundBuilder(4).set(2, 3, 0, NavBlockKind.SOLID).build();
        NavSettings settings = NavSettings.defaults();
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0), 1, 1, 0, NavMove.SPRINT));
        assertNotNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0), 1, 1, 0, NavMove.WALK));
    }

    @Test
    void sprintRequiresLandingAboveHeadSpace() {
        ArrayNavWorld world = groundBuilder(4).set(1, 3, 0, NavBlockKind.SOLID).build();
        NavSettings settings = NavSettings.defaults();
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0), 1, 1, 0, NavMove.SPRINT));
    }

    @Test
    void sprintIsNotEmittedForDiagonalEdges() {
        ArrayNavWorld world = groundWorld(4);
        for (NavTestSupport.Step step : NavTestSupport.generate(
                world, NavSettings.defaults(), 0, 1, 0)) {
            if (step.x() != 0 && step.z() != 0) {
                assertFalse(step.move() == NavMove.SPRINT, "diagonal sprint: " + step);
            }
        }
    }

    @Test
    void sprintDisabledEmitsWalkForTheSameEdge() {
        ArrayNavWorld world = groundWorld(4);
        NavSettings settings = NavTestSupport.walkOnly();
        assertNotNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0), 1, 1, 0, NavMove.WALK));
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0), 1, 1, 0, NavMove.SPRINT));
    }

    @Test
    void dangerAdjacentLandingIsRejectedByDefault() {
        ArrayNavWorld world = groundBuilder(4).set(2, 1, 0, NavBlockKind.DANGER).build();
        NavTestSupport.assertNoLanding(
                world, NavSettings.defaults(), 0, 1, 0, 1, 1, 0);
    }

    @Test
    void dangerAdjacentLandingIsAllowedWhenTheSettingIsOff() {
        ArrayNavWorld world = groundBuilder(4).set(2, 1, 0, NavBlockKind.DANGER).build();
        NavSettings settings = NavSettings.builder().avoidDangerAdjacent(false).build();
        assertNotNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0), 1, 1, 0, NavMove.WALK));
    }

    @Test
    void unloadedNeighbourRejectsLanding() {
        ArrayNavWorld world = NavTestSupport.flat(0, 1, -2, 2, 0, 4);
        NavTestSupport.assertNoLanding(
                world, NavSettings.defaults(), 0, 1, 0, 1, 1, 0);
        NavSettings relaxed = NavSettings.builder().avoidDangerAdjacent(false).build();
        assertNotNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, relaxed, 0, 1, 0), 1, 1, 0, NavMove.WALK));
    }

    @Test
    void waterAndLavaAreImpassableOccupancy() {
        for (NavBlockKind kind : new NavBlockKind[] {NavBlockKind.WATER, NavBlockKind.LAVA}) {
            ArrayNavWorld world = groundBuilder(4)
                    .set(1, 1, 0, kind)
                    .set(1, 2, 0, kind)
                    .build();
            NavTestSupport.assertNoLanding(
                    world, NavTestSupport.walkOnly(), 0, 1, 0, 1, 1, 0);
        }
    }

    @Test
    void climbableCellIsPassableOccupancy() {
        ArrayNavWorld world = groundBuilder(4).set(1, 1, 0, NavBlockKind.CLIMBABLE).build();
        assertNotNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, NavTestSupport.walkOnly(), 0, 1, 0),
                1, 1, 0, NavMove.WALK));
    }

    @Test
    void climbableBlockCannotSupportAStandingBody() {
        ArrayNavWorld world = groundBuilder(4).set(1, 0, 0, NavBlockKind.CLIMBABLE).build();
        NavTestSupport.assertNoLanding(
                world, NavTestSupport.walkOnly(), 0, 1, 0, 1, 1, 0);
    }

    @Test
    void everyGeneratedCostMatchesTheCentralCostTable() {
        ArrayNavWorld world = shelfWorld(2, 7);
        for (NavTestSupport.Step step : NavTestSupport.generate(
                world, NavSettings.defaults(), 0, 3, 0)) {
            boolean diagonal = step.x() != 0 && step.z() != 0;
            assertEquals(NavCosts.moveCost(step.move(), diagonal), step.cost(), EPSILON);
        }
    }

    @Test
    void placeGenerationConsumesTheCanPlaceAgainstHook() {
        ArrayNavWorld base = groundBuilder(2)
                .set(1, 0, 0, NavBlockKind.PASSABLE)
                .build();
        NavSettings settings = NavTestSupport.placeOnly();
        List<NavTestSupport.Step> allowed =
                NavTestSupport.generate(placingWorld(base, true), settings, 0, 1, 0);
        assertNotNull(NavTestSupport.findStep(allowed, 1, 1, 0, NavMove.PLACE),
                "the default hook accepts the stone side face");

        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(placingWorld(base, false), settings, 0, 1, 0),
                1,
                1,
                0,
                NavMove.PLACE));
    }

    /** Test world that enables placement and controls only the place-against hook. */
    private static NavWorld placingWorld(ArrayNavWorld base, boolean faceAllowed) {
        return new NavWorld() {
            @Override
            public NavBlockKind kindAt(int x, int y, int z) {
                return base.kindAt(x, y, z);
            }

            @Override
            public boolean isLoaded(int x, int y, int z) {
                return base.isLoaded(x, y, z);
            }

            @Override
            public int minY() {
                return base.minY();
            }

            @Override
            public int maxY() {
                return base.maxY();
            }

            @Override
            public boolean canPlace(int x, int y, int z) {
                return true;
            }

            @Override
            public double placeCost(int x, int y, int z) {
                return 0.0;
            }

            @Override
            public boolean canPlaceAgainst(int x, int y, int z) {
                return faceAllowed;
            }
        };
    }

    private static ArrayNavWorld groundWorld(int airTop) {
        return groundBuilder(airTop).build();
    }

    private static NavWorldBuilder groundBuilder(int airTop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-4, 0, -4, 4, 0, 4, NavBlockKind.SOLID);
        builder.fill(-4, 1, -4, 4, airTop, 4, NavBlockKind.PASSABLE);
        return builder;
    }

    private static ArrayNavWorld shelfWorld(int shelfTopY, int airTop) {
        return shelfWorldBuilder(shelfTopY, airTop).build();
    }

    private static NavWorldBuilder shelfWorldBuilder(int shelfTopY, int airTop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-4, -1, -4, 4, -1, 4, NavBlockKind.SOLID);
        builder.fill(-4, 0, -4, 4, airTop, 4, NavBlockKind.PASSABLE);
        builder.fill(-4, 0, -4, 0, shelfTopY, 4, NavBlockKind.SOLID);
        return builder;
    }

    private static ArrayNavWorld cornerShelfWorld(int shelfTopY, int airTop) {
        return cornerShelfWorldBuilder(shelfTopY, airTop).build();
    }

    private static NavWorldBuilder cornerShelfWorldBuilder(int shelfTopY, int airTop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-4, -1, -4, 4, -1, 4, NavBlockKind.SOLID);
        builder.fill(-4, 0, -4, 4, airTop, 4, NavBlockKind.PASSABLE);
        builder.fill(-4, 0, -4, 0, shelfTopY, 0, NavBlockKind.SOLID);
        return builder;
    }
}
