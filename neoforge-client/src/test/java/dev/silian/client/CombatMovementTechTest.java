package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatMovementTechTest {
    @Test
    void flagsOffNeverTouchMovement() {
        assertFalse(decide(false, false, true, true, false, false, false, true).active());
    }

    @Test
    void sprintResetDropsOnlyTheSprintBit() {
        CombatMovementTech.Output output =
                decide(true, false, true, true, false, false, false, true);
        assertTrue(output.active());
        assertTrue(output.dropSprint());
        assertFalse(output.dropForward());
        assertTrue("sprint_reset".equals(output.reason()));
    }

    @Test
    void wTapDropsSprintAndForward() {
        CombatMovementTech.Output output =
                decide(false, true, true, true, false, false, false, true);
        assertTrue(output.dropSprint());
        assertTrue(output.dropForward());
        assertTrue("w_tap".equals(output.reason()));
    }

    @Test
    void onlyTheTickAfterALandedAttackIsEligible() {
        assertFalse(decide(true, true, true, false, false, false, false, true).active());
    }

    @Test
    void shieldUseEatingAndRetreatSuppressTheTech() {
        assertFalse(decide(true, true, true, true, true, false, false, true).active());
        assertFalse(decide(true, true, true, true, false, true, false, true).active());
        assertFalse(decide(true, true, true, true, false, false, true, true).active());
    }

    @Test
    void pveSuppressesTheTech() {
        assertFalse(decide(true, true, false, true, false, false, false, true).active());
    }

    @Test
    void noSprintToResetIsANoOpUnlessWTapIsConfigured() {
        assertFalse(decide(true, false, true, true, false, false, false, false).active());
        assertTrue(decide(false, true, true, true, false, false, false, false).active());
    }

    private static CombatMovementTech.Output decide(
            boolean sprintReset,
            boolean wTap,
            boolean duel,
            boolean attackLastTick,
            boolean shielding,
            boolean usingItem,
            boolean retreating,
            boolean sprinting) {
        return CombatMovementTech.decide(new CombatMovementTech.Observation(
                sprintReset,
                wTap,
                duel,
                attackLastTick,
                shielding,
                usingItem,
                retreating,
                sprinting));
    }
}
