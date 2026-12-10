package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatRotationTest {
    @Test
    void settledAimInsideTheDeadzoneIsNotRewritten() {
        CombatRotation.Aim aim = CombatRotation.aim(
                0.0F, 0.0F, 0.0, 0.0, 3.0, 0.0, 0.0, 0.0, 0, 3.0);
        assertFalse(aim.write());
        assertEquals(0.0, aim.errorDegrees(), 1.0E-6);
    }

    @Test
    void aTargetOutsideTheDeadzoneIsWritten() {
        CombatRotation.Aim aim = CombatRotation.aim(
                0.0F, 0.0F, 0.0, 0.0, 3.0, 0.0, 0.0, 0.0, 0, 3.0);
        // Same direction is inside the deadzone; rotate the requested point 45
        // degrees to prove the edge.
        CombatRotation.Aim off = CombatRotation.aim(
                0.0F, 0.0F, 3.0, 0.0, 3.0, 0.0, 0.0, 0.0, 0, 3.0);
        assertFalse(aim.write());
        assertTrue(off.write());
        assertTrue(off.errorDegrees() > CombatRotation.DEADZONE_DEGREES);
    }

    @Test
    void meleeTargetsAreNeverLed() {
        CombatRotation.Aim aim = CombatRotation.aim(
                0.0F, 0.0F, 0.0, 0.0, 2.5, 0.5, 0.0, 0.0, 3, 2.5);
        assertEquals(0.0, aim.x(), 1.0E-6);
        assertEquals(2.5, aim.z(), 1.0E-6);
    }

    @Test
    void farTargetsGetABoundedLatencyLead() {
        CombatRotation.Aim aim = CombatRotation.aim(
                0.0F, 0.0F, 0.0, 0.0, 10.0, 0.5, 0.0, 0.0, 3, 10.0);
        assertEquals(1.0, aim.x(), 1.0E-6);
        assertEquals(10.0, aim.z(), 1.0E-6);
    }

    @Test
    void leadContributionIsClamped() {
        CombatRotation.Aim aim = CombatRotation.aim(
                0.0F, 0.0F, 0.0, 0.0, 10.0, 100.0, 0.0, 0.0, 3, 10.0);
        assertEquals(CombatRotation.MAX_LEAD_BLOCKS, aim.x(), 1.0E-6);
    }

    @Test
    void zeroLatencyKeepsTheRealPosition() {
        CombatRotation.Aim aim = CombatRotation.aim(
                0.0F, 0.0F, 0.0, 0.0, 10.0, 0.5, 0.0, 0.0, 0, 10.0);
        assertEquals(0.0, aim.x(), 1.0E-6);
    }
}
