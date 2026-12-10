package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class PlayerAimTest {
    @Test
    void waypointEyeHeightProducesNearZeroPitchOnFlatGround() {
        double eyeX = 0.5;
        double eyeY = 65.62;
        double eyeZ = 0.5;
        double targetY = 65.6;
        assertEquals(0.0, PlayerAim.yawTo(eyeX, eyeY, eyeZ, 0.5, targetY, 5.5), 1.0e-6);
        assertEquals(0.0, PlayerAim.pitchTo(eyeX, eyeY, eyeZ, 0.5, targetY, 5.5), 0.5);

        assertTrue(PlayerAim.pitchTo(eyeX, eyeY, eyeZ, 0.5, 63.6, 5.5) > 0.0);
        assertTrue(PlayerAim.pitchTo(eyeX, eyeY, eyeZ, 0.5, 67.6, 5.5) < 0.0);
        assertEquals(-90.0, PlayerAim.yawTo(eyeX, eyeY, eyeZ, 5.5, targetY, 0.5), 1.0e-6);
        assertEquals(90.0, PlayerAim.yawTo(eyeX, eyeY, eyeZ, -4.5, targetY, 0.5), 1.0e-6);
    }

    @Test
    void turnIsLimitedToTenDegreesPerTick() {
        assertEquals(10.0F, PlayerAim.MAX_TURN_DEGREES_PER_TICK, 0.0F);
        assertEquals(10.0F, PlayerAim.turnYaw(0.0F, 90.0), 1.0e-6);
        assertEquals(-10.0F, PlayerAim.turnYaw(0.0F, -90.0), 1.0e-6);
        assertEquals(5.0F, PlayerAim.turnYaw(0.0F, 5.0), 1.0e-6);
        assertEquals(-175.0F, PlayerAim.turnYaw(175.0F, -175.0), 1.0e-6);
        assertEquals(10.0F, PlayerAim.turnPitch(0.0F, 30.0), 1.0e-6);
        assertEquals(-10.0F, PlayerAim.turnPitch(0.0F, -30.0), 1.0e-6);
        assertEquals(90.0F, PlayerAim.turnPitch(85.0F, 120.0), 1.0e-6);
        assertEquals(-90.0F, PlayerAim.turnPitch(-85.0F, -120.0), 1.0e-6);
    }
}
