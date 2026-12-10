package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** M4b1b1 pure live-world revalidation of remaining route edges and goals. */
class NavPathRevalidatorTest {

    private static final NavSettings DIG = NavTestSupport.digOnly();
    private static final NavSettings WALK = NavTestSupport.walkOnly();
    private static final NavSettings SWIM = NavTestSupport.swimOnly();
    private static final NavSettings PARKOUR = NavTestSupport.parkourOnly();

    private static NavPathNode node(int x, int y, int z, NavMove move) {
        return new NavPathNode(x, y, z, move, move == null ? 0.0 : 4.633);
    }

    private static NavPathRevalidator.Result revalidate(
            NavWorld world, NavSettings settings, NavPath path, int fromIndex) {
        return NavPathRevalidator.revalidate(world, settings, path, fromIndex);
    }

    private static void assertFailure(
            NavPathRevalidator.Result result, int index, String reason) {
        assertFalse(result.valid(), "expected failure, got " + result);
        assertEquals(index, result.failedIndex());
        assertEquals(reason, result.reason());
    }

    // ------------------------------------------------------------------
    // Basic contract
    // ------------------------------------------------------------------

    @Test
    void emptyPathIsTriviallyValid() {
        NavPathRevalidator.Result result =
                revalidate(NavBlockExecutorFixture.walkWorld(), DIG, NavPath.empty(), 0);
        assertTrue(result.valid());
        assertEquals(-1, result.failedIndex());
        assertEquals("", result.reason());
    }

    @Test
    void nullWorldRejected() {
        assertThrows(
                NullPointerException.class,
                () -> NavPathRevalidator.revalidate(
                        null, DIG, NavBlockExecutorFixture.walkPath(1), 1));
    }

    @Test
    void nullSettingsRejected() {
        assertThrows(
                NullPointerException.class,
                () -> NavPathRevalidator.revalidate(
                        NavBlockExecutorFixture.walkWorld(),
                        null,
                        NavBlockExecutorFixture.walkPath(1),
                        1));
    }

    @Test
    void nullPathRejected() {
        assertThrows(
                NullPointerException.class,
                () -> NavPathRevalidator.revalidate(
                        NavBlockExecutorFixture.walkWorld(), DIG, null, 1));
    }

    @Test
    void negativeIndexRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> revalidate(
                        NavBlockExecutorFixture.walkWorld(),
                        DIG,
                        NavBlockExecutorFixture.walkPath(1),
                        -1));
    }

    @Test
    void indexPastSizeRejected() {
        NavPath path = NavBlockExecutorFixture.walkPath(1);
        assertThrows(
                IllegalArgumentException.class,
                () -> revalidate(NavBlockExecutorFixture.walkWorld(), DIG, path, path.size() + 1));
    }

    @Test
    void indexAtSizeChecksTheAnchorOnly() {
        NavPath path = NavBlockExecutorFixture.walkPath(1);
        NavPathRevalidator.Result result =
                revalidate(NavBlockExecutorFixture.walkWorld(), DIG, path, path.size());
        assertTrue(result.valid());
    }

    @Test
    void startWaypointMustNotCarryAMove() {
        NavPath path = NavPath.of(
                node(0, 1, 0, NavMove.WALK),
                node(1, 1, 0, NavMove.WALK));
        assertFailure(revalidate(NavBlockExecutorFixture.walkWorld(), DIG, path, 0), 0,
                NavPathRevalidator.REASON_MALFORMED_PATH);
    }

    @Test
    void intermediateWaypointWithoutMoveIsMalformed() {
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 1, 0, null));
        assertFailure(revalidate(NavBlockExecutorFixture.walkWorld(), DIG, path, 1), 1,
                NavPathRevalidator.REASON_MALFORMED_PATH);
    }

    // ------------------------------------------------------------------
    // WALK / JUMP / FALL edges and the goal
    // ------------------------------------------------------------------

    @Test
    void validWalkPathPassesFromEveryIndex() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        NavPath path = NavBlockExecutorFixture.walkPath(2);
        for (int from = 0; from <= path.size(); from++) {
            assertTrue(revalidate(world, WALK, path, from).valid(), "fromIndex=" + from);
        }
    }

    @Test
    void walkDestinationBecomingSolidIsEdgeInvalid() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        world.set(2, 1, 0, NavBlockKind.SOLID);
        assertFailure(
                revalidate(world, WALK, NavBlockExecutorFixture.walkPath(2), 2),
                2,
                NavPathRevalidator.REASON_EDGE_INVALID);
    }

    @Test
    void finalGoalBecomingUnstandableIsEdgeInvalid() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        world.set(2, 2, 0, NavBlockKind.SOLID);
        assertFailure(
                revalidate(world, WALK, NavBlockExecutorFixture.walkPath(2), 1),
                2,
                NavPathRevalidator.REASON_EDGE_INVALID);
    }

    @Test
    void intermediateAnchorBecomingUnsupportedIsAnchorInvalid() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        world.set(1, 0, 0, NavBlockKind.PASSABLE);
        assertFailure(
                revalidate(world, WALK, NavBlockExecutorFixture.walkPath(2), 2),
                1,
                NavPathRevalidator.REASON_ANCHOR_INVALID);
    }

    @Test
    void routeStartKeepsSupportedStartTolerance() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        world.set(0, 0, 0, NavBlockKind.PASSABLE);
        // (1,0,0) still supports the 3x3 edge-support rule for the start only.
        assertTrue(revalidate(world, WALK, NavBlockExecutorFixture.walkPath(1), 1).valid());
    }

    @Test
    void firstFailingEdgeIndexIsReported() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        world.set(3, 1, 0, NavBlockKind.SOLID);
        assertFailure(
                revalidate(world, WALK, NavBlockExecutorFixture.walkPath(3), 1),
                3,
                NavPathRevalidator.REASON_EDGE_INVALID);
    }

    @Test
    void validJumpUpEdgePasses() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(1, 1, 0, NavBlockKind.SOLID)
                        .build());
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 2, 0, NavMove.JUMP_UP));
        assertTrue(revalidate(world, DIG, path, 1).valid());
    }

    @Test
    void jumpUpLandingLosingSupportIsEdgeInvalid() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(1, 1, 0, NavBlockKind.SOLID)
                        .build());
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 2, 0, NavMove.JUMP_UP));
        world.set(1, 1, 0, NavBlockKind.PASSABLE);
        assertFailure(
                revalidate(world, DIG, path, 1),
                1,
                NavPathRevalidator.REASON_EDGE_INVALID);
    }

    @Test
    void validFallEdgePasses() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(0, 1, 0, NavBlockKind.SOLID)
                        .build());
        NavPath path = NavPath.of(
                node(0, 2, 0, null),
                node(1, 1, 0, NavMove.FALL_1));
        assertTrue(revalidate(world, DIG, path, 1).valid());
    }

    @Test
    void fallLandingBecomingSolidIsEdgeInvalid() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(0, 1, 0, NavBlockKind.SOLID)
                        .build());
        NavPath path = NavPath.of(
                node(0, 2, 0, null),
                node(1, 1, 0, NavMove.FALL_1));
        world.set(1, 1, 0, NavBlockKind.SOLID);
        assertFailure(
                revalidate(world, DIG, path, 1),
                1,
                NavPathRevalidator.REASON_EDGE_INVALID);
    }

    @Test
    void walkSprintPairIsInterchangeable() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        NavSettings sprint = NavTestSupport.walkOnly().withAllowSprint(true);
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 1, 0, NavMove.WALK));
        // The default sprint-capable settings may generate SPRINT here; the
        // revalidator accepts the pair because movement is still possible.
        assertTrue(revalidate(world, sprint, path, 1).valid());
    }

    @Test
    void sprintPathWithSprintDisabledIsStillValid() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 1, 0, NavMove.SPRINT));
        // Sprint-disabled settings generate WALK; the revalidator accepts the
        // pair because movement is still possible.
        assertTrue(revalidate(world, WALK, path, 1).valid());
    }

    // ------------------------------------------------------------------
    // MINE
    // ------------------------------------------------------------------

    @Test
    void validMinePathPasses() {
        NavPathRevalidator.Result result = revalidate(
                NavBlockExecutorFixture.mineWorld(), DIG, NavBlockExecutorFixture.minePath(), 1);
        assertTrue(result.valid());
    }

    @Test
    void headHeightMineTargetIsValid() {
        NavPathRevalidator.Result result = revalidate(
                NavBlockExecutorFixture.headWallWorld(),
                DIG,
                NavBlockExecutorFixture.headMinePath(),
                1);
        assertTrue(result.valid());
    }

    @Test
    void minedTargetAnchorIsValidAfterOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.set(1, 1, 0, NavBlockKind.PASSABLE);
        assertTrue(revalidate(world, DIG, NavBlockExecutorFixture.minePath(), 2).valid());
    }

    @Test
    void mineTargetAlreadyGoneIsTargetChanged() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.set(1, 1, 0, NavBlockKind.PASSABLE);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.minePath(), 1),
                1,
                NavPathRevalidator.REASON_TARGET_CHANGED);
    }

    @Test
    void mineTwoBlockWallIsTargetChanged() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.set(1, 2, 0, NavBlockKind.SOLID);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.minePath(), 1),
                1,
                NavPathRevalidator.REASON_TARGET_CHANGED);
    }

    @Test
    void mineSupportMissingIsTargetChanged() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.set(1, 0, 0, NavBlockKind.PASSABLE);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.minePath(), 1),
                1,
                NavPathRevalidator.REASON_TARGET_CHANGED);
    }

    @Test
    void protectedMineTargetIsRejected() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.protect(1, 1, 0);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.minePath(), 1),
                1,
                NavPathRevalidator.REASON_BLOCK_OP_REJECTED);
    }

    @Test
    void unbreakableMineTargetIsRejected() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.unbreakable(1, 1, 0);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.minePath(), 1),
                1,
                NavPathRevalidator.REASON_BLOCK_OP_REJECTED);
    }

    @Test
    void negativeMineCostIsRejected() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineWorld();
        world.defaultBreakCost(-1.0);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.minePath(), 1),
                1,
                NavPathRevalidator.REASON_BLOCK_OP_REJECTED);
    }

    @Test
    void mineDisabledBySettingsIsRejected() {
        assertFailure(
                revalidate(
                        NavBlockExecutorFixture.mineWorld(),
                        WALK,
                        NavBlockExecutorFixture.minePath(),
                        1),
                1,
                NavPathRevalidator.REASON_BLOCK_OP_REJECTED);
    }

    @Test
    void diagonalMineIsTargetChanged() {
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 1, 1, NavMove.MINE));
        assertFailure(
                revalidate(NavBlockExecutorFixture.mineWorld(), DIG, path, 1),
                1,
                NavPathRevalidator.REASON_TARGET_CHANGED);
    }

    // ------------------------------------------------------------------
    // PLACE
    // ------------------------------------------------------------------

    @Test
    void validBridgePlacementPasses() {
        assertTrue(revalidate(
                        NavBlockExecutorFixture.placeBridgeWorld(),
                        DIG,
                        NavBlockExecutorFixture.bridgePath(),
                        1)
                .valid());
    }

    @Test
    void validStepUpPlacementPasses() {
        assertTrue(revalidate(
                        NavBlockExecutorFixture.placeStepUpWorld(),
                        DIG,
                        NavBlockExecutorFixture.stepUpPath(),
                        1)
                .valid());
    }

    @Test
    void placedSupportAnchorIsValidAfterOperation() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.set(1, 0, 0, NavBlockKind.SOLID);
        assertTrue(revalidate(
                        world, DIG, NavBlockExecutorFixture.bridgePath(), 2)
                .valid());
    }

    @Test
    void occupiedPlacementCellIsTargetChanged() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.set(1, 0, 0, NavBlockKind.SOLID);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.bridgePath(), 1),
                1,
                NavPathRevalidator.REASON_TARGET_CHANGED);
    }

    @Test
    void blockedPlacementDestinationIsTargetChanged() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.set(1, 1, 0, NavBlockKind.SOLID);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.bridgePath(), 1),
                1,
                NavPathRevalidator.REASON_TARGET_CHANGED);
    }

    @Test
    void unplaceableCellIsRejected() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.unplaceable(1, 0, 0);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.bridgePath(), 1),
                1,
                NavPathRevalidator.REASON_BLOCK_OP_REJECTED);
    }

    @Test
    void protectedPlacementCellIsRejected() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.protect(1, 0, 0);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.bridgePath(), 1),
                1,
                NavPathRevalidator.REASON_BLOCK_OP_REJECTED);
    }

    @Test
    void negativePlacementCostIsRejected() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeBridgeWorld();
        world.defaultPlaceCost(Double.NaN);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.bridgePath(), 1),
                1,
                NavPathRevalidator.REASON_BLOCK_OP_REJECTED);
    }

    @Test
    void placementWithoutSolidFaceIsTargetChanged() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(1, 0, 0, NavBlockKind.PASSABLE)
                        .build());
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.stepUpPath(), 1),
                1,
                NavPathRevalidator.REASON_TARGET_CHANGED);
    }

    @Test
    void stepUpLaunchHeadroomBlockedIsTargetChanged() {
        ExecutorTestWorld world = NavBlockExecutorFixture.placeStepUpWorld();
        world.set(0, 3, 0, NavBlockKind.SOLID);
        assertFailure(
                revalidate(world, DIG, NavBlockExecutorFixture.stepUpPath(), 1),
                1,
                NavPathRevalidator.REASON_TARGET_CHANGED);
    }

    @Test
    void placeDisabledBySettingsIsRejected() {
        assertFailure(
                revalidate(
                        NavBlockExecutorFixture.placeBridgeWorld(),
                        WALK,
                        NavBlockExecutorFixture.bridgePath(),
                        1),
                1,
                NavPathRevalidator.REASON_BLOCK_OP_REJECTED);
    }

    // ------------------------------------------------------------------
    // Water / parkour and purity
    // ------------------------------------------------------------------

    @Test
    void validWaterEdgePasses() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(1, 1, 0, NavBlockKind.WATER)
                        .set(1, 2, 0, NavBlockKind.WATER)
                        .build());
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 1, 0, NavMove.SWIM));
        assertTrue(revalidate(world, SWIM, path, 1).valid());
    }

    @Test
    void waterEdgeWithWaterDisabledIsEdgeInvalid() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(1, 1, 0, NavBlockKind.WATER)
                        .set(1, 2, 0, NavBlockKind.WATER)
                        .build());
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 1, 0, NavMove.SWIM));
        assertFailure(revalidate(world, WALK, path, 1), 1,
                NavPathRevalidator.REASON_EDGE_INVALID);
    }

    @Test
    void waterHeadBecomingSolidIsEdgeInvalid() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(1, 1, 0, NavBlockKind.WATER)
                        .set(1, 2, 0, NavBlockKind.WATER)
                        .build());
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(1, 1, 0, NavMove.SWIM));
        world.set(1, 2, 0, NavBlockKind.SOLID);
        assertFailure(revalidate(world, SWIM, path, 1), 1,
                NavPathRevalidator.REASON_EDGE_INVALID);
    }

    @Test
    void validParkourEdgePasses() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(1, 0, 0, NavBlockKind.PASSABLE)
                        .build());
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(2, 1, 0, NavMove.PARKOUR_1));
        assertTrue(revalidate(world, PARKOUR, path, 1).valid());
    }

    @Test
    void parkourEdgeWithParkourDisabledIsEdgeInvalid() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                NavBlockExecutorFixture.flat()
                        .set(1, 0, 0, NavBlockKind.PASSABLE)
                        .build());
        NavPath path = NavPath.of(
                node(0, 1, 0, null),
                node(2, 1, 0, NavMove.PARKOUR_1));
        assertFailure(revalidate(world, WALK, path, 1), 1,
                NavPathRevalidator.REASON_EDGE_INVALID);
    }

    @Test
    void walkRevalidationDoesNotQueryBlockOperationFacts() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        assertTrue(revalidate(
                        world, WALK, NavBlockExecutorFixture.walkPath(2), 1)
                .valid());
        assertEquals(0, world.canBreakCalls());
        assertEquals(0, world.canPlaceCalls());
    }

    @Test
    void revalidationDoesNotMutateTheWorld() {
        ExecutorTestWorld world = NavBlockExecutorFixture.mineThenPlaceWorld();
        NavWorld before = world;
        NavBlockKind[][] snapshot = new NavBlockKind[5][6];
        for (int x = -1; x <= 3; x++) {
            for (int y = 0; y <= 4; y++) {
                snapshot[x + 1][y] = before.kindAt(x, y, 0);
            }
        }
        NavPath path = NavBlockExecutorFixture.mineThenPlacePath();
        NavPathRevalidator.revalidate(world, DIG, path, 1);
        for (int x = -1; x <= 3; x++) {
            for (int y = 0; y <= 4; y++) {
                assertEquals(snapshot[x + 1][y], world.kindAt(x, y, 0));
            }
        }
    }
}
