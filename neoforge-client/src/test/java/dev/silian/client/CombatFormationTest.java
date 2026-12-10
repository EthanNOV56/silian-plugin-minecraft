package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatFormationTest {
    @Test
    void classifiesTheThreePointLineOrders() {
        // skeleton (primary) between the player and the zombie.
        assertEquals(
                CombatFormation.Order.ZOMBIE_SKELETON_PLAYER,
                CombatFormation.order(0.0, 5.0, 0.0, 10.0));
        // zombie (secondary) between the player and the skeleton.
        assertEquals(
                CombatFormation.Order.SKELETON_ZOMBIE_PLAYER,
                CombatFormation.order(0.0, 10.0, 0.0, 5.0));
        // Player wedged between them: the live regression.
        assertEquals(
                CombatFormation.Order.PLAYER_BETWEEN,
                CombatFormation.order(0.0, 10.0, 0.0, -10.0));
        // Both threats on the same side: not a pincer.
        assertEquals(
                CombatFormation.Order.FREE,
                CombatFormation.order(2.0, 4.0, -2.0, 4.0));
    }

    @Test
    void keepsTheSkeletonBetweenThePlayerAndAZombie() {
        CombatFormation.Output output = CombatFormation.decide(
                0.0, -2.0, 0.0, -5.0, 0.0F, 2.8, false);
        assertEquals(0.8, output.desiredZ(), 1.0E-6);
        assertTrue(output.forward() > 0.5F);
        assertEquals(0.0F, output.left(), 1.0E-6F);
        assertFalse(output.blocked());
    }

    @Test
    void aSecondaryOnEitherSideMovesTheDesiredPointOpposite() {
        CombatFormation.Output rightSide = CombatFormation.decide(
                0.0, 5.0, 3.0, 5.0, 0.0F, 2.8, false);
        assertEquals(-2.8, rightSide.desiredX(), 1.0E-6);
        assertTrue(rightSide.left() < 0.0F);

        CombatFormation.Output leftSide = CombatFormation.decide(
                0.0, 5.0, -3.0, 5.0, 0.0F, 2.8, false);
        assertEquals(2.8, leftSide.desiredX(), 1.0E-6);
        assertTrue(leftSide.left() > 0.0F);
    }

    @Test
    void rangedStyleKitesAwayFromACloseSecondary() {
        CombatFormation.Output output = CombatFormation.decide(
                0.0, 10.0, 0.0, 3.0, 0.0F, 9.0, true);
        assertTrue(output.kite());
        assertTrue(output.backOff());
        assertTrue(output.forward() < 0.0F);
    }

    @Test
    void aSecondaryBlockingTheDesiredPathIsReportedAndNotWalkedThrough() {
        CombatFormation.Output output = CombatFormation.decide(
                0.0, 10.0, 0.0, 5.0, 0.0F, 2.8, false);
        assertTrue(output.blocked());
        assertEquals(0.0F, output.forward(), 1.0E-6F);
    }

    @Test
    void aDistantSecondaryStillProducesAFormationPointForTheControllerToGate() {
        CombatFormation.Output output = CombatFormation.decide(
                0.0, 5.0, 0.0, 20.0, 0.0F, 2.8, false);
        assertTrue(output.desiredZ() < 5.0);
    }

    @Test
    void aLegalFlankLineIsHeldAndSprintsToTheSkeletonsBack() {
        CombatFormation.Decision decision = CombatFormation.select(
                null, 0.0, 6.5, 0.0, 7.9, 0.0F, 2.8, true, true, true);
        assertEquals(CombatFormation.Mode.FLANK, decision.mode());
        assertEquals(CombatFormation.Order.ZOMBIE_SKELETON_PLAYER, decision.order());
        assertTrue(decision.legal());
        assertTrue(decision.aligned());
        assertTrue(decision.output().sprint(), "a clear flank run must sprint");
        assertTrue(decision.output().forward() > 0.0F);

        CombatFormation.Decision held = CombatFormation.select(
                CombatFormation.Mode.FLANK, 0.0, 6.5, 0.0, 7.9, 0.0F, 2.8, true, true, true);
        assertEquals(CombatFormation.Mode.FLANK, held.mode());
        assertFalse(held.switched(), "a legal collinear flank must not be re-picked");
    }

    @Test
    void aLegalScreenLineIsHeldWithTheZombieBetween() {
        CombatFormation.Decision decision = CombatFormation.select(
                null, 0.0, 10.0, 0.0, 5.0, 0.0F, 2.8, true, true, true);
        assertEquals(CombatFormation.Mode.SCREEN, decision.mode());
        assertEquals(CombatFormation.Order.SKELETON_ZOMBIE_PLAYER, decision.order());
        assertTrue(decision.legal());
        assertTrue(decision.aligned());
        assertFalse(decision.output().sprint());

        CombatFormation.Decision held = CombatFormation.select(
                CombatFormation.Mode.SCREEN, 0.0, 10.0, 0.0, 5.0, 0.0F, 2.8, true, true, true);
        assertEquals(CombatFormation.Mode.SCREEN, held.mode());
        assertFalse(held.switched());
    }

    @Test
    void anLShapedLayoutIsDetectedAndCorrectedToTheNearestLine() {
        // 90 degree corner: the old policy called this FREE and kept walking
        // into the corner instead of correcting onto a legal three-point line.
        CombatFormation.Decision decision = CombatFormation.select(
                null, 0.0, 10.0, 4.0, 0.0, 0.0F, 2.8, false, true, true);
        assertTrue(decision.lShape());
        assertFalse(decision.legal());
        assertTrue(decision.angleDegrees() > 60.0, "angle=" + decision.angleDegrees());
        assertEquals(CombatFormation.Mode.SCREEN, decision.mode());
        assertTrue(
                decision.correctionDistance()
                        < Math.hypot(0.0, 10.0) + Math.hypot(4.0, 0.0),
                "the screen correction is the nearer legal line");
    }

    @Test
    void screenCorrectsASidewaysZombieWithoutChangingTheLineOrder() {
        CombatFormation.Decision decision = CombatFormation.select(
                null, 0.0, 10.0, 1.9, 5.0, 0.0F, 2.8, false, true, true);
        assertEquals(CombatFormation.Mode.SCREEN, decision.mode());
        assertEquals(CombatFormation.Order.SKELETON_ZOMBIE_PLAYER, decision.order());
        assertTrue(decision.lShape());
        assertTrue(decision.output().left() > 0.3F,
                "the zombie sits to the right, so the player corrects right");
        assertFalse(decision.output().sprint());
    }

    @Test
    void flankClearsTheZombiesSideBeforeResumingTheSprint() {
        CombatFormation.Output detour =
                CombatFormation.approach(
                        CombatFormation.Mode.FLANK, 0.0, 10.0, 0.0, 2.0, 0.0F, 2.8, true);
        assertTrue(detour.blocked());
        assertTrue(detour.detour());
        assertFalse(detour.sprint(), "the sprint starts only after the side clearance");
        assertTrue(detour.waypointX() < -2.0, "waypoint=" + detour.waypointX());

        CombatFormation.Output clear =
                CombatFormation.approach(
                        CombatFormation.Mode.FLANK, 0.0, 10.0, 3.0, 12.0, 0.0F, 2.8, true);
        assertFalse(clear.detour());
        assertTrue(clear.sprint());
    }

    @Test
    void aPinceredLayoutReportsTheIllegalOrderAndSideSteps() {
        CombatFormation.Decision decision = CombatFormation.select(
                null, 0.0, 10.0, 0.0, -10.0, 0.0F, 2.8, true, true, true);
        assertTrue(decision.pincered());
        assertEquals(CombatFormation.Order.PLAYER_BETWEEN, decision.order());
        assertFalse(decision.legal());
        assertTrue(Math.abs(decision.output().left()) > 0.5F);
    }
}
