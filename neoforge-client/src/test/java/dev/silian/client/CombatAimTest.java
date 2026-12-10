package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatAimTest {
    @Test
    void turnIsCappedAtFifteenDegreesPerTick() {
        CombatAim.Look look = CombatAim.step(0.0F, 0.0F, -10.0, 0.0, 0.0, 0);
        assertTrue(look.yaw() >= 14.9F && look.yaw() <= 15.4F);
        assertTrue(Math.abs(look.pitch()) <= 0.5F);
    }

    @Test
    void repeatedTicksConvergeWithoutSnapping() {
        float yaw = 0.0F;
        for (int tick = 1; tick <= 12; tick++) {
            float before = yaw;
            yaw = CombatAim.step(yaw, 0.0F, -10.0, 0.0, 0.0, tick).yaw();
            assertTrue(Math.abs(yaw - before) <= CombatAim.MAX_TURN_DEGREES_PER_TICK + 1.0E-4);
        }
        assertTrue(CombatAim.aimed(yaw, 0.0F, -10.0, 0.0, 0.0));
    }

    @Test
    void aimToleranceIsFourDegrees() {
        assertTrue(CombatAim.aimed(86.0F, 0.0F, -10.0, 0.0, 0.0));
        assertFalse(CombatAim.aimed(85.9F, 0.0F, -10.0, 0.0, 0.0));
        assertEquals(0.0, CombatAim.errorDegrees(0.0F, 0.0F, 0.0, 0.0, 5.0), 1.0E-9);
        assertEquals(4.0, CombatAim.errorDegrees(86.0F, 0.0F, -10.0, 0.0, 0.0), 1.0E-6);
    }

    @Test
    void exactSteeringHasNoJitterButKeepsTheTurnLimit() {
        float yaw = 0.0F;
        for (int tick = 0; tick < 12; tick++) {
            yaw = CombatAim.stepExact(yaw, 0.0F, -10.0, 0.0, 0.0).yaw();
            assertTrue(Math.abs(yaw) <= 90.0F);
        }
        assertEquals(90.0F, yaw, 1.0E-3F);
        CombatAim.Look exact = CombatAim.stepExact(90.0F, 0.0F, -10.0, 0.0, 0.0);
        assertEquals(90.0F, exact.yaw(), 1.0E-6F);
        assertEquals(0.0F, exact.pitch(), 1.0E-6F);
    }

    @Test
    void pitchIsClampedAndRateLimited() {
        CombatAim.Look look = CombatAim.step(0.0F, 0.0F, 0.0, 100.0, 0.0, 0);
        assertTrue(look.pitch() <= -15.0F);
        assertTrue(look.pitch() >= -90.0F);
        float pitch = 0.0F;
        for (int tick = 0; tick < 20; tick++) {
            pitch = CombatAim.step(0.0F, pitch, 0.0, 100.0, 0.0, tick).pitch();
        }
        assertEquals(-90.0F, pitch, 0.5F);
    }

    @Test
    void verticalTargetKeepsTheCurrentYaw() {
        CombatAim.Look look = CombatAim.step(35.0F, 0.0F, 0.0, 5.0, 0.0, 0);
        assertEquals(35.0F, look.yaw(), 0.5F);
    }

    @Test
    void bearingUsesTheRelativeTargetVector() {
        assertEquals(0.0, CombatAim.bearingDegrees(0.0F, 0.0, 5.0), 1.0E-6);
        assertEquals(90.0, CombatAim.bearingDegrees(0.0F, -5.0, 0.0), 1.0E-6);
        assertEquals(-90.0, CombatAim.bearingDegrees(0.0F, 5.0, 0.0), 1.0E-6);
    }
}
