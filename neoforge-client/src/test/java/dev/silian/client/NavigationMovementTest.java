package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class NavigationMovementTest {
    @Test
    void projectsWorldDirectionThroughYaw() {
        NavigationMovement.NavProjection north = NavigationMovement.project(0.0, 1.0, 0.0F);
        assertEquals(1.0F, north.forward(), 1.0e-5F);
        assertEquals(0.0F, north.left(), 1.0e-5F);

        NavigationMovement.NavProjection east = NavigationMovement.project(1.0, 0.0, 0.0F);
        assertEquals(0.0F, east.forward(), 1.0e-5F);
        assertEquals(1.0F, east.left(), 1.0e-5F);

        NavigationMovement.NavProjection westAtYaw90 = NavigationMovement.project(-1.0, 0.0, 90.0F);
        assertEquals(1.0F, westAtYaw90.forward(), 1.0e-5F);
        assertEquals(0.0F, westAtYaw90.left(), 1.0e-5F);

        NavigationMovement.NavProjection eastAtYawMinus90 = NavigationMovement.project(1.0, 0.0, -90.0F);
        assertEquals(1.0F, eastAtYawMinus90.forward(), 1.0e-5F);

        NavigationMovement.NavProjection zero = NavigationMovement.project(0.0, 0.0, 0.0F);
        assertEquals(0.0F, zero.forward());
        assertEquals(0.0F, zero.left());
    }

    @Test
    void arrivalUsesDistanceAndVerticalTolerance() {
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        NavPathNode node = new NavPathNode(0, NavTestWorld.GROUND, 1, false);
        assertTrue(NavigationMovement.atWaypoint(player, node, false));
        assertTrue(NavigationMovement.atWaypoint(player, node, true));

        NavPathNode higher = new NavPathNode(0, NavTestWorld.GROUND + 1, 0, false);
        assertFalse(NavigationMovement.atWaypoint(player, higher, false));
        assertTrue(NavigationMovement.atWaypoint(player, higher, true));
    }

    @Test
    void jumpNodeRequiresActuallyRising() {
        NavPathNode jumpNode = new NavPathNode(0, NavTestWorld.GROUND + 1, 1, true);
        NavPlayerState ground = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        assertFalse(NavigationMovement.atWaypoint(ground, jumpNode, true));
        assertTrue(NavigationMovement.shouldJump(ground, jumpNode, true, 0, 0));
        assertFalse(NavigationMovement.shouldJump(ground, jumpNode, false, 0, 0));
        assertFalse(NavigationMovement.shouldJump(ground, jumpNode, true, 10, 0));
        assertTrue(NavigationMovement.shouldJump(ground, jumpNode, true, 0, 3));
        assertFalse(NavigationMovement.shouldJump(
                ground, jumpNode, true, 0, NavigationMovement.MAX_JUMPS));

        NavPlayerState raised = NavTestWorld.player(0, NavTestWorld.GROUND + 1, 0);
        assertTrue(NavigationMovement.atWaypoint(raised, jumpNode, true));
    }

    @Test
    void treeArrivalIsNearStandOrTrunkButNotBeyondTwoBlocks() {
        TreeTarget target = new TreeTarget(
                "tree", 0, NavTestWorld.GROUND, 8, 0, NavTestWorld.GROUND, 8,
                "minecraft:oak_log", 8.0, 0.0);
        NavPlayerState atOnePointThree = new NavPlayerState(
                0.5, NavTestWorld.GROUND, 7.22, 0.0F, 0.0F, true, 0, NavTestWorld.GROUND, 7);
        assertTrue(NavigationMovement.nearTreeTarget(atOnePointThree, target));

        NavPlayerState oneBelow = new NavPlayerState(
                0.5, NavTestWorld.GROUND - 1, 7.22, 0.0F, 0.0F, true, 0, NavTestWorld.GROUND - 1, 7);
        assertTrue(NavigationMovement.nearTreeTarget(oneBelow, target));

        NavPlayerState tooFar = new NavPlayerState(
                0.5, NavTestWorld.GROUND, 6.0, 0.0F, 0.0F, true, 0, NavTestWorld.GROUND, 6);
        assertFalse(NavigationMovement.nearTreeTarget(tooFar, target));

        TreeTarget point = TreeTarget.point(0, NavTestWorld.GROUND, 8, 1.0);
        assertFalse(NavigationMovement.nearTreeTarget(atOnePointThree, point));
    }

    @Test
    void exactFinalArrivalRejectsARimOneBlockAbove() {
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND + 1, 0);
        NavPathNode holeFloor = new NavPathNode(0, NavTestWorld.GROUND, 1, false);
        assertTrue(NavigationMovement.atWaypoint(player, holeFloor, true));
        assertFalse(NavigationMovement.atWaypoint(player, holeFloor, true, true));

        NavPlayerState inHole = NavTestWorld.player(0, NavTestWorld.GROUND, 1);
        assertTrue(NavigationMovement.atWaypoint(inHole, holeFloor, true, true));
    }

    @Test
    void exactArrivalRequiresPreciseHorizontalReach() {
        NavPathNode node = new NavPathNode(0, NavTestWorld.GROUND, 1, false);
        NavPlayerState oneBlockAway = new NavPlayerState(
                0.5, NavTestWorld.GROUND, 0.5, 0.0F, 0.0F, true,
                0, NavTestWorld.GROUND, 0);
        assertTrue(NavigationMovement.atWaypoint(oneBlockAway, node, true));
        assertFalse(NavigationMovement.atWaypoint(oneBlockAway, node, true, true));

        NavPlayerState close = new NavPlayerState(
                0.5, NavTestWorld.GROUND, 1.0, 0.0F, 0.0F, true,
                0, NavTestWorld.GROUND, 1);
        assertTrue(NavigationMovement.atWaypoint(close, node, true, true));
    }

    @Test
    void sameLevelGapNodeLaunchesBeforeArrivalRadius() {
        NavPlayerState launch = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        NavPathNode gapLanding = new NavPathNode(0, NavTestWorld.GROUND, 2, true);
        assertFalse(NavigationMovement.shouldJump(launch, gapLanding, true, 0, 0));
        assertTrue(NavigationMovement.shouldGapJump(launch, gapLanding, true, 0, 0));
        assertFalse(NavigationMovement.shouldGapJump(launch, gapLanding, false, 0, 0));
        assertFalse(NavigationMovement.shouldGapJump(launch, gapLanding, true, 5, 0));
        assertFalse(NavigationMovement.shouldGapJump(
                launch, gapLanding, true, 0, NavigationMovement.MAX_JUMPS));

        NavPlayerState alreadyThere = NavTestWorld.player(0, NavTestWorld.GROUND, 2);
        assertFalse(NavigationMovement.shouldGapJump(alreadyThere, gapLanding, true, 0, 0));
    }

    @Test
    void jumpGateRejectsAwaypointMoreThanOneBlockAbove() {
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        NavPathNode twoAbove = new NavPathNode(0, NavTestWorld.GROUND + 2, 1, true);
        assertFalse(NavigationMovement.shouldJump(player, twoAbove, true, 0, 0));

        NavPlayerState fell = NavTestWorld.player(0, NavTestWorld.GROUND - 1, 0);
        assertFalse(NavigationMovement.shouldJump(fell, twoAbove, true, 0, 0));
    }

    @Test
    void jumpGateUsesVanillaOneBlockStepLimitAtNonIntegerFootHeights() {
        NavPathNode ledge = new NavPathNode(0, 107, 0, true);

        // Foot at 105.9 (slab/partial fall) would see a two-block ledge at
        // y=107 as a 1.1 rise; that is still not a single-jump step-up.
        NavPlayerState partialFoot = new NavPlayerState(
                0.5, 105.9, 0.5, 0.0F, 0.0F, true, 0, 105, 0);
        assertFalse(NavigationMovement.shouldJump(partialFoot, ledge, true, 0, 0));

        NavPlayerState standingOnBlock = new NavPlayerState(
                0.5, 106.0, 0.5, 0.0F, 0.0F, true, 0, 106, 0);
        assertTrue(NavigationMovement.shouldJump(standingOnBlock, ledge, true, 0, 0));

        assertEquals(1.0, NavigationMovement.MAX_STEP_UP, 0.0);
    }

    @Test
    void jumpGateKeepsHorizontalReachBound() {
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        NavPathNode diagonalInReach = new NavPathNode(0, NavTestWorld.GROUND + 1, 1, true);
        assertTrue(NavigationMovement.shouldJump(player, diagonalInReach, true, 0, 0));

        NavPathNode tooFar = new NavPathNode(0, NavTestWorld.GROUND + 1, 2, true);
        assertFalse(NavigationMovement.shouldJump(player, tooFar, true, 0, 0));
    }

    @Test
    void collisionAssistJumpsOnlyForAnUpwardWaypoint() {
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        NavPathNode stepUp = new NavPathNode(0, NavTestWorld.GROUND + 1, 1, true);
        assertTrue(NavigationMovement.shouldAssistJump(
                player, stepUp, true, 0, 0, true));
        assertFalse(NavigationMovement.shouldAssistJump(
                player, stepUp, true, 0, 0, false));
        assertFalse(NavigationMovement.shouldAssistJump(
                player, stepUp, false, 0, 0, true));
        assertFalse(NavigationMovement.shouldAssistJump(
                player, stepUp, true, 10, 0, true));
        assertFalse(NavigationMovement.shouldAssistJump(
                player, stepUp, true, 0, NavigationMovement.MAX_JUMPS, true));

        NavPathNode sameLevel = new NavPathNode(0, NavTestWorld.GROUND, 1, false);
        assertFalse(NavigationMovement.shouldAssistJump(
                player, sameLevel, true, 0, 0, true));

        NavPathNode below = new NavPathNode(0, NavTestWorld.GROUND - 1, 1, false);
        assertFalse(NavigationMovement.shouldAssistJump(player, below, true, 0, 0, true));

        NavPlayerState partialFoot = new NavPlayerState(
                0.5, 105.9, 0.5, 0.0F, 0.0F, true, 0, 105, 0);
        NavPathNode twoBlockLedge = new NavPathNode(0, 107, 1, false);
        assertFalse(NavigationMovement.shouldAssistJump(
                partialFoot, twoBlockLedge, true, 0, 0, true));
    }

    @Test
    void stepTooHighIsDistinctFromOrdinaryStuck() {
        NavPlayerState ground = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        assertFalse(NavigationMovement.stepTooHigh(
                ground, new NavPathNode(0, NavTestWorld.GROUND + 1, 1, true)));
        assertTrue(NavigationMovement.stepTooHigh(
                ground, new NavPathNode(0, NavTestWorld.GROUND + 2, 1, true)));

        NavPlayerState partialFoot = new NavPlayerState(
                0.5, 105.9, 0.5, 0.0F, 0.0F, true, 0, 105, 0);
        assertFalse(NavigationMovement.stepTooHigh(
                partialFoot, new NavPathNode(0, 106, 0, true)));
        assertTrue(NavigationMovement.stepTooHigh(
                partialFoot, new NavPathNode(0, 107, 0, true)));
        assertEquals(1.0, NavigationMovement.MAX_STEP_UP, 0.0);
    }

    @Test
    void offPathIsDistanceBound() {
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        assertTrue(NavigationMovement.offPath(player, new NavPathNode(0, NavTestWorld.GROUND, 10, false)));
        assertFalse(NavigationMovement.offPath(player, new NavPathNode(0, NavTestWorld.GROUND, 3, false)));
    }

    @Test
    void airbornePlayerDoesNotConsumeALevelWaypoint() {
        // 2026-11-12 10:35 log: feet at y=105.797 in mid-air, level waypoint
        // y=106 lies 0.203 below the intermediate 0.6 tolerance. The old
        // follower consumed it and then computed the next +1 step from the
        // airborne feet.
        NavPlayerState air = new NavPlayerState(
                0.5, 105.797, 0.5, 0.0F, 0.0F, false, 0, 105, 0);
        NavPathNode level = new NavPathNode(0, 106, 1, false);
        assertFalse(NavigationMovement.atWaypoint(air, level, false));
        assertFalse(NavigationMovement.atWaypoint(air, level, true));

        NavPlayerState landed = new NavPlayerState(
                0.5, 106.0, 0.5, 0.0F, 0.0F, true, 0, 106, 0);
        assertTrue(NavigationMovement.atWaypoint(landed, level, false));
    }

    @Test
    void stepTooHighWaitsWhileAirborneAndUsesTheSupportedFeet() {
        NavPlayerState air = new NavPlayerState(
                0.5, 105.797, 0.5, 0.0F, 0.0F, false, 0, 105, 0);
        NavPathNode upper = new NavPathNode(0, 107, 1, true);
        assertFalse(NavigationMovement.stepTooHigh(air, upper),
                "airborne feet must not turn a pending jump into a terminal 1.203 step");

        NavPlayerState onLanding = NavTestWorld.player(0, 106, 0);
        assertFalse(NavigationMovement.stepTooHigh(onLanding, upper),
                "landing at y=106 leaves a legal 1.0 step");

        NavPlayerState lower = NavTestWorld.player(0, 105, 0);
        assertTrue(NavigationMovement.stepTooHigh(lower, upper),
                "from a supported y=105 the y=107 node is a genuine two-block ledge");

        // Water and ladders can gain height without a vanilla ground jump, so
        // the same "no onGround, no step verdict" rule keeps them moving.
        NavPlayerState swimming = new NavPlayerState(
                0.5, 105.0, 0.5, 0.0F, 0.0F, false, 0, 105, 0, true, false);
        NavPlayerState climbing = new NavPlayerState(
                0.5, 105.0, 0.5, 0.0F, 0.0F, false, 0, 105, 0, false, true);
        assertFalse(NavigationMovement.stepTooHigh(swimming, upper));
        assertFalse(NavigationMovement.stepTooHigh(climbing, upper));
    }

    @Test
    void jumpAndFallWaypointsKeepTheirExplicitAirborneException() {
        NavPathNode jumpLanding = new NavPathNode(0, 65, 1, true);
        NavPathNode beforeJump = new NavPathNode(0, 64, 0, false);
        NavPlayerState rising = new NavPlayerState(
                0.5, 65.05, 0.5, 0.0F, 0.0F, false, 0, 65, 0);
        assertTrue(NavigationMovement.atWaypoint(
                rising, jumpLanding, beforeJump, false, false));
        NavPlayerState belowLanding = new NavPlayerState(
                0.5, 64.8, 0.5, 0.0F, 0.0F, false, 0, 64, 0);
        assertFalse(NavigationMovement.atWaypoint(
                belowLanding, jumpLanding, beforeJump, false, false));

        NavPathNode dropLanding = new NavPathNode(0, 62, 1, false);
        NavPathNode ledge = new NavPathNode(0, 64, 0, false);
        NavPlayerState falling = new NavPlayerState(
                0.5, 62.2, 0.5, 0.0F, 0.0F, false, 0, 62, 0);
        assertTrue(NavigationMovement.atWaypoint(
                falling, dropLanding, ledge, false, false));
        NavPlayerState overshot = new NavPlayerState(
                0.5, 61.8, 0.5, 0.0F, 0.0F, false, 0, 61, 0);
        assertFalse(NavigationMovement.atWaypoint(
                overshot, dropLanding, ledge, false, false),
                "below the landing level the drop still waits for support");
    }

    @Test
    void waterAndClimbableCountAsArrivalSupport() {
        NavPathNode level = new NavPathNode(0, 64, 1, false);
        NavPlayerState swimming = new NavPlayerState(
                0.5, 64.2, 0.5, 0.0F, 0.0F, false, 0, 64, 0, true, false);
        assertTrue(NavigationMovement.atWaypoint(swimming, level, false));
        NavPlayerState climbing = new NavPlayerState(
                0.5, 64.2, 0.5, 0.0F, 0.0F, false, 0, 64, 0, false, true);
        assertTrue(NavigationMovement.atWaypoint(climbing, level, false));
        NavPlayerState air = new NavPlayerState(
                0.5, 64.2, 0.5, 0.0F, 0.0F, false, 0, 64, 0);
        assertFalse(NavigationMovement.atWaypoint(air, level, false));
    }

    @Test
    void offPathBudgetGrowsWithTheSmoothedSegment() {
        NavPathNode previous = new NavPathNode(0, 64, 0, false);
        NavPathNode diagonal = new NavPathNode(4, 64, 4, false);
        assertEquals(7.657, NavigationMovement.offPathThreshold(previous, diagonal), 1.0e-3);
        assertEquals(6.0,
                NavigationMovement.offPathThreshold(
                        previous, new NavPathNode(0, 64, 1, false)),
                0.0);

        NavPlayerState sixPointSix = new NavPlayerState(
                -0.2, 64.0, -0.2, 0.0F, 0.0F, true, 0, 64, 0);
        assertEquals(6.647,
                NavigationMovement.horizontalDistance(sixPointSix, diagonal), 1.0e-3);
        assertFalse(NavigationMovement.offPath(sixPointSix, previous, diagonal));

        // The 6.6-6.75 window from the log must stay inside the segment budget.
        NavPlayerState sixPointSevenFive = new NavPlayerState(
                -0.273, 64.0, -0.273, 0.0F, 0.0F, true, 0, 64, 0);
        assertEquals(6.75,
                NavigationMovement.horizontalDistance(sixPointSevenFive, diagonal), 1.0e-2);
        assertFalse(NavigationMovement.offPath(
                sixPointSevenFive, previous, diagonal));

        NavPathNode farther = new NavPathNode(8, 64, 8, false);
        assertTrue(NavigationMovement.offPath(
                sixPointSix, diagonal, farther),
                "another full segment away is still off path");
    }
}
