package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * C1b pre-swing hit validation: AABB surface reach, line of sight, height,
 * identity/movement re-check and bounded latency projection.
 */
final class CombatHitValidationTest {
    private static final UUID UUID_A =
            UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID UUID_B =
            UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String ZOMBIE = "minecraft:zombie";

    @Test
    void inRangeVisibleTargetPasses() {
        CombatTarget target = target(1, UUID_A, 0.0, 0.0, 2.8, 0.6, 1.95, true, 0.0, 0.0);
        CombatHitValidation.Verdict verdict = CombatHitValidation.validate(target, target, 0);
        assertTrue(verdict.ok());
        assertEquals("ok", verdict.reason());
        assertEquals(2.5, verdict.surfaceDistance(), 1.0E-6);
    }

    @Test
    void aabbSurfaceUsesTheTargetBoxNotTheCentreDistance() {
        // A wide body whose centre is beyond 3.0 is still freely hittable at
        // its near face; the vanilla server checks the AABB distance.
        CombatTarget wide = target(1, UUID_A, 3.6, 0.0, 0.0, 4.0, 1.8, true, 0.0, 0.0);
        assertTrue(CombatHitValidation.validate(wide, wide, 0).ok());

        CombatTarget narrow = target(1, UUID_A, 3.05, 0.0, 0.0, 0.2, 1.8, true, 0.0, 0.0);
        assertTrue(CombatHitValidation.validate(narrow, narrow, 0).ok());
    }

    @Test
    void outsideTheServerReachIsOutOfReach() {
        CombatTarget target = target(1, UUID_A, 0.0, 0.0, 3.4, 0.6, 1.95, true, 0.0, 0.0);
        CombatHitValidation.Verdict verdict = CombatHitValidation.validate(target, target, 0);
        assertEquals(CombatHitValidation.Result.OUT_OF_REACH, verdict.result());
        assertEquals("out_of_reach", verdict.reason());
    }

    @Test
    void noLineOfSightIsRejected() {
        CombatTarget target = target(1, UUID_A, 0.0, 0.0, 2.8, 0.6, 1.95, false, 0.0, 0.0);
        CombatHitValidation.Verdict verdict = CombatHitValidation.validate(target, target, 0);
        assertEquals(CombatHitValidation.Result.NO_LOS, verdict.result());
        assertEquals("no_los", verdict.reason());
    }

    @Test
    void highOrLowTargetsAreRejectedAsHeight() {
        CombatTarget above = target(1, UUID_A, 0.0, 3.0, 1.0, 0.6, 1.95, true, 0.0, 0.0);
        assertEquals(
                CombatHitValidation.Result.HEIGHT,
                CombatHitValidation.validate(above, above, 0).result());
        assertEquals("height", CombatHitValidation.validate(above, above, 0).reason());

        CombatTarget below = target(1, UUID_A, 0.0, -3.2, 1.0, 0.6, 1.95, true, 0.0, 0.0);
        assertEquals(
                CombatHitValidation.Result.HEIGHT,
                CombatHitValidation.validate(below, below, 0).result());
    }

    @Test
    void targetMovedWhenIdentityChangesOrDisappears() {
        CombatTarget planned = target(1, UUID_A, 0.0, 0.0, 2.8, 0.6, 1.95, true, 0.0, 0.0);
        CombatTarget other = target(2, UUID_B, 0.0, 0.0, 2.8, 0.6, 1.95, true, 0.0, 0.0);
        CombatHitValidation.Verdict changed = CombatHitValidation.validate(planned, other, 0);
        assertEquals(CombatHitValidation.Result.TARGET_MOVED, changed.result());
        assertEquals("target_moved", changed.reason());
        assertEquals(
                CombatHitValidation.Result.TARGET_MOVED,
                CombatHitValidation.validate(planned, null, 0).result());
    }

    @Test
    void targetMovedWhenLatencyProjectionLeavesReach() {
        CombatTarget planned = target(1, UUID_A, 0.0, 0.0, 2.8, 0.6, 1.95, true, 0.0, 0.0);
        CombatTarget moving = target(1, UUID_A, 0.0, 0.0, 2.8, 0.6, 1.95, true, 0.0, 0.5);
        CombatHitValidation.Verdict moved = CombatHitValidation.validate(planned, moving, 3);
        assertEquals(CombatHitValidation.Result.TARGET_MOVED, moved.result());
        assertEquals("target_moved", moved.reason());
        assertFalse(moved.ok());
        // The same movement is harmless with no sampled latency.
        assertTrue(CombatHitValidation.validate(planned, moving, 0).ok());
    }

    @Test
    void movingTowardThePlayerStaysLegalUnderLatency() {
        CombatTarget planned = target(1, UUID_A, 0.0, 0.0, 2.9, 0.6, 1.95, true, 0.0, 0.0);
        CombatTarget closing = target(1, UUID_A, 0.0, 0.0, 2.9, 0.6, 1.95, true, 0.0, -0.4);
        assertTrue(CombatHitValidation.validate(planned, closing, 3).ok());
    }

    @Test
    void deadTargetIsMoved() {
        CombatTarget planned = target(1, UUID_A, 0.0, 0.0, 2.8, 0.6, 1.95, true, 0.0, 0.0);
        CombatTarget dead = new CombatTarget(
                1,
                ZOMBIE,
                UUID_A,
                0.0,
                0.0,
                2.8,
                2.8,
                0.0F,
                false,
                true,
                true,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.23,
                0.0,
                0.0,
                0.0,
                false,
                false,
                0.6,
                1.95,
                false,
                false,
                0.0F);
        assertEquals(
                CombatHitValidation.Result.TARGET_MOVED,
                CombatHitValidation.validate(planned, dead, 0).result());
    }

    @Test
    void attackVolumeUsesTheSameBoxRules() {
        assertTrue(CombatHitValidation.inAttackVolume(
                target(1, UUID_A, 0.0, 0.0, 2.8, 0.6, 1.95, true, 0.0, 0.0)));
        assertFalse(CombatHitValidation.inAttackVolume(
                target(1, UUID_A, 0.0, 0.0, 3.4, 0.6, 1.95, true, 0.0, 0.0)));
        assertFalse(CombatHitValidation.inAttackVolume(
                target(1, UUID_A, 0.0, 3.0, 1.0, 0.6, 1.95, true, 0.0, 0.0)));
    }

    private static CombatTarget target(
            int entityId,
            UUID uuid,
            double relativeX,
            double relativeY,
            double relativeZ,
            double width,
            double height,
            boolean hasLos,
            double velocityX,
            double velocityZ) {
        double distance = Math.sqrt(
                relativeX * relativeX + relativeY * relativeY + relativeZ * relativeZ);
        return new CombatTarget(
                entityId,
                ZOMBIE,
                uuid,
                relativeX,
                relativeY,
                relativeZ,
                distance,
                20.0F,
                true,
                distance <= 3.0,
                hasLos,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.23,
                velocityX,
                0.0,
                velocityZ,
                false,
                false,
                width,
                height,
                false,
                false,
                0.0F);
    }
}
