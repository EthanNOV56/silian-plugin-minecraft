package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pure C1a projectile-defense policy: priority, evade safety, shield fallback. */
final class ProjectileDefenseTest {
    private static final double FEET_Y = 64.0;
    private static final ProjectileDefense.EvadeSpace SAFE_SIDES =
            new ProjectileDefense.EvadeSpace(true, true, false, false);

    private static ProjectilePredictor.Prediction arrow(
            int ticks, double sourceX, double sourceY, double sourceZ, double impactY) {
        return new ProjectilePredictor.Prediction(
                "minecraft:arrow",
                ProjectilePredictor.Kind.ARROW,
                UUID.fromString("33333333-3333-3333-3333-333333333333"),
                ticks,
                0.0,
                impactY,
                -0.6,
                sourceX,
                sourceY,
                sourceZ,
                3.0);
    }

    private static ProjectilePredictor.Prediction snowball(
            int ticks, double sourceX, double sourceZ, double impactY) {
        return new ProjectilePredictor.Prediction(
                "minecraft:snowball",
                ProjectilePredictor.Kind.SNOWBALL,
                null,
                ticks,
                0.0,
                impactY,
                -0.6,
                sourceX,
                FEET_Y + 1.0,
                sourceZ,
                1.5);
    }

    private static ProjectileDefense.Observation observation(
            List<ProjectilePredictor.Prediction> predictions,
            ProjectileDefense.EvadeSpace space,
            boolean shieldAvailable,
            boolean blocking,
            int shieldUseTicks,
            float health,
            boolean criticalWindow) {
        return new ProjectileDefense.Observation(
                predictions,
                0.0,
                FEET_Y,
                0.0,
                0.0F,
                health,
                true,
                false,
                false,
                false,
                shieldAvailable,
                true,
                blocking,
                shieldUseTicks,
                true,
                criticalWindow,
                space);
    }

    private static ProjectileDefense.Observation observation(
            List<ProjectilePredictor.Prediction> predictions,
            ProjectileDefense.EvadeSpace space,
            boolean shieldAvailable,
            boolean blocking,
            int shieldUseTicks,
            float health) {
        return observation(
                predictions, space, shieldAvailable, blocking, shieldUseTicks, health, false);
    }

    @Test
    void lateralEvadeIsPreferredOverShield() {
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(arrow(4, 0.0, 64.9, -6.0, 64.9)),
                SAFE_SIDES,
                true,
                false,
                0,
                20.0F));
        assertTrue(decision.evading());
        assertEquals(0.0F, decision.movement().forward(), 1.0E-6);
        assertTrue(Math.abs(decision.movement().left()) == 1.0F);
        assertFalse(decision.shield().active(), "an evade must not raise the shield");
        assertFalse(decision.faceSource(), "movement already owns the tick");
        assertEquals(ProjectileDefense.REASON_EVADE, decision.reason());
    }

    @Test
    void strafeDirectionMovesAwayFromTheSourceSide() {
        // Negative X is the player's left at yaw 0, so dodge to the right.
        ProjectileDefense.Decision leftSource = ProjectileDefense.decide(observation(
                List.of(arrow(4, -6.0, 64.9, -3.0, 64.9)),
                SAFE_SIDES,
                true,
                false,
                0,
                20.0F));
        assertTrue(leftSource.movement().left() < 0.0F);

        ProjectileDefense.Decision rightSource = ProjectileDefense.decide(observation(
                List.of(arrow(4, 6.0, 64.9, -3.0, 64.9)),
                SAFE_SIDES,
                true,
                false,
                0,
                20.0F));
        assertTrue(rightSource.movement().left() > 0.0F);
    }

    @Test
    void unsafeWaterCliffOrChokeFallsBackToShield() {
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(arrow(5, 0.0, 64.9, -6.0, 64.9)),
                ProjectileDefense.EvadeSpace.UNSAFE,
                true,
                false,
                0,
                20.0F));
        assertTrue(decision.shielding());
        assertTrue(decision.shield().raise());
        assertTrue(decision.faceSource(), "the shield must turn to the projectile source");
        assertEquals(ProjectileDefense.REASON_SHIELD, decision.reason());
    }

    @Test
    void backpedalIsUsedWhenBothLateralSidesAreUnsafe() {
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(arrow(4, 0.0, 64.9, 6.0, 64.9)),
                new ProjectileDefense.EvadeSpace(false, false, true, false),
                true,
                false,
                0,
                20.0F));
        assertTrue(decision.evading());
        assertEquals(-1.0F, decision.movement().forward(), 1.0E-6);
        assertEquals(ProjectileDefense.REASON_EVADE, decision.reason());
    }

    @Test
    void backpedalIsNotUsedForAnArrowFromBehind() {
        // A yaw-0 player faces +Z, so a -Z source is behind: backing up would
        // walk into it.
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(arrow(4, 0.0, 64.9, -6.0, 64.9)),
                new ProjectileDefense.EvadeSpace(false, false, true, false),
                true,
                false,
                0,
                20.0F));
        assertTrue(decision.shielding());
        assertTrue(decision.shield().raise());
    }

    @Test
    void blockingShieldIsHeldAndTurnedInsteadOfLowered() {
        ProjectileDefense.Decision frontal = ProjectileDefense.decide(observation(
                List.of(arrow(4, 0.0, 64.9, 6.0, 64.9)),
                SAFE_SIDES,
                true,
                true,
                5,
                20.0F));
        assertTrue(frontal.shielding());
        assertTrue(frontal.shield().hold());
        assertFalse(frontal.faceSource());
        assertEquals(ProjectileDefense.REASON_SHIELD_HOLD, frontal.reason());

        ProjectileDefense.Decision side = ProjectileDefense.decide(observation(
                List.of(arrow(4, 6.0, 64.9, -2.0, 64.9)),
                SAFE_SIDES,
                true,
                true,
                5,
                20.0F));
        assertTrue(side.faceSource(), "a side/back projectile must turn the guard");
    }

    @Test
    void neverShieldPolicyNeverRaisesTheShield() {
        ProjectileDefense.Observation observation = new ProjectileDefense.Observation(
                List.of(arrow(4, 0.0, 64.9, -6.0, 64.9)),
                0.0,
                FEET_Y,
                0.0,
                0.0F,
                20.0F,
                true,
                false,
                false,
                false,
                true,
                false,
                false,
                0,
                true,
                false,
                ProjectileDefense.EvadeSpace.UNSAFE);
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation);
        assertTrue(decision.evading());
        assertFalse(decision.shield().active());
        assertEquals(ProjectileDefense.REASON_BRACE, decision.reason());
    }

    @Test
    void criticalAttackWindowSuppressesOnlyNonLethalProjectiles() {
        ProjectileDefense.Decision suppressed = ProjectileDefense.decide(observation(
                List.of(arrow(3, 0.0, 64.9, -6.0, 64.9)),
                SAFE_SIDES,
                true,
                false,
                0,
                20.0F,
                true));
        assertFalse(suppressed.active());
        assertEquals(ProjectileDefense.REASON_CRIT_WINDOW, suppressed.reason());

        ProjectileDefense.Decision lethal = ProjectileDefense.decide(observation(
                List.of(arrow(3, 0.0, 64.9, -6.0, 64.9)),
                SAFE_SIDES,
                true,
                false,
                0,
                4.0F,
                true));
        assertTrue(lethal.evading());
        assertEquals(ProjectileDefense.REASON_EVADE_LETHAL, lethal.reason());
    }

    @Test
    void lethalArrowOutranksACloserSnowball() {
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(
                        snowball(1, 0.0, -4.0, 64.8),
                        arrow(6, 0.0, 64.9, -8.0, 64.9)),
                ProjectileDefense.EvadeSpace.UNSAFE,
                true,
                false,
                0,
                4.0F));
        assertTrue(decision.shielding());
        assertNotNull(decision.threat());
        assertEquals("minecraft:arrow", decision.threat().type());
        assertEquals(3, ProjectileDefense.rank(decision.threat(), 4.0F));
        assertEquals(1, ProjectileDefense.rank(snowball(1, 0.0, -4.0, 64.8), 4.0F));
    }

    @Test
    void normalArrowOutranksASnowballEvenWhenTheSnowballIsCloser() {
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(
                        snowball(2, 0.0, -3.0, 64.8),
                        arrow(7, 0.0, 64.9, -9.0, 64.9)),
                SAFE_SIDES,
                true,
                false,
                0,
                20.0F));
        assertTrue(decision.evading());
        assertEquals("minecraft:arrow", decision.threat().type());
    }

    @Test
    void lowHitAddsAJumpWhenHeadroomExists() {
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(arrow(4, 0.0, 64.2, -6.0, 64.2)),
                new ProjectileDefense.EvadeSpace(true, true, false, true),
                true,
                false,
                0,
                20.0F));
        assertTrue(decision.evading());
        assertTrue(decision.movement().jump());
    }

    @Test
    void chestHighHitDoesNotJump() {
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(arrow(4, 0.0, 65.5, -6.0, 65.5)),
                new ProjectileDefense.EvadeSpace(true, true, false, true),
                true,
                false,
                0,
                20.0F));
        assertTrue(decision.evading());
        assertFalse(decision.movement().jump());
    }

    @Test
    void coldShieldFallbackReportsLateWarmup() {
        ProjectileDefense.Decision decision = ProjectileDefense.decide(observation(
                List.of(arrow(3, 0.0, 64.9, -6.0, 64.9)),
                ProjectileDefense.EvadeSpace.UNSAFE,
                true,
                false,
                0,
                20.0F));
        assertTrue(decision.shielding());
        assertEquals(ProjectileDefense.REASON_SHIELD_LATE, decision.reason());
    }

    @Test
    void farOrMissingProjectileIsNotAThreat() {
        assertFalse(ProjectileDefense.decide(observation(
                List.of(arrow(12, 0.0, 64.9, -30.0, 64.9)),
                SAFE_SIDES,
                true,
                false,
                0,
                20.0F)).active());
        assertFalse(ProjectileDefense.decide(observation(
                List.of(),
                SAFE_SIDES,
                true,
                false,
                0,
                20.0F)).active());
    }

    @Test
    void lethalClassificationIsConservativeAndSpeedBased() {
        ProjectilePredictor.Prediction fullSpeed = arrow(4, 0.0, 64.9, -6.0, 64.9);
        assertEquals(6.0, ProjectileDefense.estimatedArrowDamage(fullSpeed), 1.0E-9);
        assertTrue(ProjectileDefense.lethal(fullSpeed, 6.0F));
        assertFalse(ProjectileDefense.lethal(fullSpeed, 7.0F));
        assertFalse(ProjectileDefense.lethal(snowball(1, 0.0, -3.0, 64.9), 1.0F));
    }

    @Test
    void reasonTokensIdentifyProjectileDefensePlans() {
        assertTrue(ProjectileDefense.reasonIsProjectileDefense(
                "projectile_evade_lethal:style"));
        assertTrue(ProjectileDefense.reasonIsProjectileDefense(
                "projectile_shield_hold"));
        assertTrue(ProjectileDefense.reasonIsShield("projectile_shield_late"));
        assertFalse(ProjectileDefense.reasonIsShield("projectile_evade"));
        assertFalse(ProjectileDefense.reasonIsProjectileDefense("blast_escape"));
    }
}
