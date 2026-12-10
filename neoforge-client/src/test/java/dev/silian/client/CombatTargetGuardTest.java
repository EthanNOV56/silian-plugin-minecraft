package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * M3c attack-time target guard: identity, alive, distance cap, reach and
 * material state changes; position/health/velocity drift must stay valid.
 */
final class CombatTargetGuardTest {

    private static final UUID UUID_A =
            UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID UUID_B =
            UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String ZOMBIE = "minecraft:zombie";
    private static final double REACH = 3.2;

    @Test
    void unchangedFreshTargetIsValid() {
        CombatTargetGuard.Verdict verdict = CombatTargetGuard.validate(
                target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, false),
                target(1, ZOMBIE, UUID_A, 2.7, true, 20.0F, false, false, false),
                REACH,
                CombatTargetGuard.MAX_TARGET_DISTANCE);
        assertTrue(verdict.ok());
        assertEquals("ok", verdict.reason());
    }

    @Test
    void missingOrDeadTargetIsLost() {
        CombatTarget planned = target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, false);
        assertEquals(CombatTargetGuard.Result.TARGET_LOST,
                CombatTargetGuard.validate(planned, null, REACH, 24.0).result());
        assertEquals(CombatTargetGuard.Result.TARGET_LOST,
                CombatTargetGuard.validate(
                        planned,
                        target(1, ZOMBIE, UUID_A, 2.8, false, 0.0F, false, false, false),
                        REACH,
                        24.0).result());
    }

    @Test
    void beyondTheM3cCapIsExplicitlyTargetLost() {
        CombatTarget planned = target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, false);
        CombatTargetGuard.Verdict verdict = CombatTargetGuard.validate(
                planned,
                target(1, ZOMBIE, UUID_A, 24.5, true, 20.0F, false, false, false),
                REACH,
                24.0);
        assertEquals(CombatTargetGuard.Result.TARGET_LOST, verdict.result());
        assertEquals("target_out_of_range", verdict.reason());
    }

    @Test
    void sameTargetOutsideTheSwingReachIsNotTargetLost() {
        CombatTarget planned = target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, false);
        CombatTargetGuard.Verdict verdict = CombatTargetGuard.validate(
                planned,
                target(1, ZOMBIE, UUID_A, 3.4, true, 20.0F, false, false, false),
                REACH,
                24.0);
        assertEquals(CombatTargetGuard.Result.OUT_OF_REACH, verdict.result());
        assertFalse(verdict.ok());
    }

    @Test
    void identityChangesAreRejected() {
        CombatTarget planned = target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, false);
        assertEquals(CombatTargetGuard.Result.TARGET_CHANGED,
                CombatTargetGuard.validate(
                        planned,
                        target(2, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, false),
                        REACH,
                        24.0).result());
        assertEquals(CombatTargetGuard.Result.TARGET_CHANGED,
                CombatTargetGuard.validate(
                        planned,
                        target(1, ZOMBIE, UUID_B, 2.8, true, 20.0F, false, false, false),
                        REACH,
                        24.0).result());
        assertEquals(CombatTargetGuard.Result.TARGET_CHANGED,
                CombatTargetGuard.validate(
                        planned,
                        target(1, "minecraft:skeleton", UUID_A, 2.8, true, 20.0F,
                                false, false, false),
                        REACH,
                        24.0).result());
    }

    @Test
    void materialStateFlipsAfterTheLookDoNotDropTheSwing() {
        CombatTarget planned = target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, false);
        assertTrue(CombatTargetGuard.validate(
                        planned,
                        target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, true, false, false),
                        REACH,
                        24.0)
                .ok());
        assertTrue(CombatTargetGuard.validate(
                        planned,
                        target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, true, false),
                        REACH,
                        24.0)
                .ok());
        assertTrue(CombatTargetGuard.validate(
                        planned,
                        target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, true),
                        REACH,
                        24.0)
                .ok());
    }

    @Test
    void ordinaryPositionHealthAndVelocityDriftIsStillValid() {
        CombatTarget planned = target(1, ZOMBIE, UUID_A, 2.8, true, 20.0F, false, false, false);
        CombatTarget fresh = new CombatTarget(
                1,
                ZOMBIE,
                UUID_A,
                0.4,
                0.3,
                -2.7,
                2.75,
                16.0F,
                true,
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
                0.1,
                0.0,
                -0.2,
                false,
                false,
                0.6,
                1.95,
                false);
        assertTrue(CombatTargetGuard.validate(planned, fresh, REACH, 24.0).ok());
    }

    private static CombatTarget target(
            int id,
            String type,
            UUID uuid,
            double distance,
            boolean alive,
            float health,
            boolean blocking,
            boolean swelling,
            boolean drawingRanged) {
        return new CombatTarget(
                id,
                type,
                uuid,
                0.0,
                0.0,
                distance,
                distance,
                health,
                alive,
                distance <= REACH,
                true,
                false,
                true,
                "minecraft:creeper".equals(type),
                false,
                false,
                blocking,
                swelling,
                false,
                false,
                drawingRanged,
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
                false);
    }
}
