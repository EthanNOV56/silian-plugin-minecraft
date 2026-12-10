package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** C3 local step-up fallback: forward into a one-block step with air above. */
final class CombatStepUpTest {

    @Test
    void jumpsWhenForwardMovementIsPinnedByAOneBlockStep() {
        assertTrue(CombatStepUp.shouldJump(
                true, false, false, false, 1.0F, true, true));
        assertTrue(CombatStepUp.shouldJump(
                true, false, false, false, 0.5F, true, true));
    }

    @Test
    void doesNotJumpWithoutAProvenForwardStep() {
        assertFalse(CombatStepUp.shouldJump(
                true, false, false, false, 0.49F, true, true),
                "a small strafe-only forward nudge is not a walk into the step");
        assertFalse(CombatStepUp.shouldJump(
                true, false, false, false, 1.0F, false, true),
                "clear ground ahead is just walking");
        assertFalse(CombatStepUp.shouldJump(
                true, false, false, false, 1.0F, true, false),
                "a blind hop away from the fight is not a step-up");
    }

    @Test
    void airborneFluidAndClimbableStatesNeverStepUp() {
        assertFalse(CombatStepUp.shouldJump(
                false, false, false, false, 1.0F, true, true));
        assertFalse(CombatStepUp.shouldJump(
                true, true, false, false, 1.0F, true, true));
        assertFalse(CombatStepUp.shouldJump(
                true, false, true, false, 1.0F, true, true));
        assertFalse(CombatStepUp.shouldJump(
                true, false, false, true, 1.0F, true, true));
    }

    @Test
    void targetAboveUsCountsEvenWithoutLineOfSight() {
        assertTrue(CombatStepUp.targetVisibleOrAbove(true, 0.0));
        assertTrue(CombatStepUp.targetVisibleOrAbove(false, 0.5));
        assertFalse(CombatStepUp.targetVisibleOrAbove(false, 0.0));
        assertFalse(CombatStepUp.targetVisibleOrAbove(false, 0.25));
    }
}
