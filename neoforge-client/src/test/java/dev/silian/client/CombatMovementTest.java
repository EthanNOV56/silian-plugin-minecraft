package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatMovementTest {
    @Test
    void approachSprintsBeyondSprintDistance() {
        CombatMovement.Output output = decide(obs(5.0).build());
        assertEquals(1.0F, output.forward(), 1.0E-6);
        assertTrue(output.sprint());
        assertFalse(output.jump());
        assertFalse(output.leashExceeded());
    }

    @Test
    void walkApproachBetweenHoldAndSprintDistance() {
        CombatMovement.Output output = decide(obs(3.1).build());
        assertEquals(1.0F, output.forward(), 1.0E-6);
        assertFalse(output.sprint());
    }

    @Test
    void holdBandStrafesWithoutApproaching() {
        CombatMovement.Output output = decide(obs(2.8).strafe(1).build());
        assertEquals(0.0F, output.forward(), 1.0E-6);
        assertEquals(0.6F, output.left(), 1.0E-6);
        assertFalse(output.sprint());
    }

    @Test
    void strafeDirectionChangesTheSide() {
        CombatMovement.Output left = decide(obs(2.8).strafe(1).build());
        CombatMovement.Output right = decide(obs(2.8).strafe(-1).build());
        assertEquals(0.6F, left.left(), 1.0E-6);
        assertEquals(-0.6F, right.left(), 1.0E-6);
    }

    @Test
    void backoffBandMovesAwayGently() {
        CombatMovement.Output output = decide(obs(2.4).build());
        assertEquals(-0.4F, output.forward(), 1.0E-6);
        assertFalse(output.sprint());
    }

    @Test
    void tooCloseRetreatsHard() {
        CombatMovement.Output output = decide(obs(2.1).build());
        assertEquals(-1.0F, output.forward(), 1.0E-6);
        assertEquals(0.0F, output.left(), 1.0E-6);
    }

    @Test
    void lowHealthRetreatAlwaysBacksOff() {
        CombatMovement.Output output = decide(obs(8.0).retreating(true).build());
        assertEquals(-1.0F, output.forward(), 1.0E-6);
        assertFalse(output.sprint());
        assertFalse(output.jump());
    }

    @Test
    void sprintRetreatRunsForwardForACriticalCreeperWithoutAShield() {
        // The controller has already turned away from the creeper, so the
        // escape direction is forward, not the normal slow backward retreat.
        CombatMovement.Output output = decide(obs(5.0).retreating(true).sprintRetreat(true).build());
        assertEquals(1.0F, output.forward(), 1.0E-6);
        assertTrue(output.sprint());
        assertFalse(output.jump());
    }

    @Test
    void sprintRetreatSideStepsInsteadOfRunningIntoAHazardAhead() {
        CombatMovement.Output output = decide(
                obs(5.0).retreating(true).sprintRetreat(true).hazard(true).build());
        assertEquals(0.0F, output.forward(), 1.0E-6);
        assertEquals(0.6F, output.left(), 1.0E-6);
        assertFalse(output.sprint());
        assertFalse(output.jump());
    }

    @Test
    void sprintRetreatIgnoresAHazardBehindBecauseItRunsForward() {
        CombatMovement.Output output = decide(
                obs(5.0).retreating(true).sprintRetreat(true).hazardBehind(true).build());
        assertEquals(1.0F, output.forward(), 1.0E-6);
        assertTrue(output.sprint());
    }

    @Test
    void creeperNearbyBacksOffEvenWithATargetInRange() {
        CombatMovement.Output output = decide(obs(2.7).creeper(true).jump(true).build());
        assertEquals(-1.0F, output.forward(), 1.0E-6);
        assertFalse(output.jump());
        assertFalse(output.sprint());
    }

    @Test
    void lowHealthRetreatSideStepsInsteadOfBackingIntoAHazard() {
        CombatMovement.Output output = decide(obs(8.0).retreating(true).hazardBehind(true).build());
        assertEquals(0.0F, output.forward(), 1.0E-6);
        assertEquals(0.6F, output.left(), 1.0E-6);
        assertFalse(output.sprint());
        assertFalse(output.jump());
    }

    @Test
    void creeperNearbySideStepsInsteadOfBackingIntoAHazard() {
        CombatMovement.Output output = decide(
                obs(2.7).creeper(true).hazardBehind(true).strafe(-1).build());
        assertEquals(0.0F, output.forward(), 1.0E-6);
        assertEquals(-0.6F, output.left(), 1.0E-6);
        assertFalse(output.sprint());
        assertFalse(output.jump());
    }

    @Test
    void hazardBehindDoesNotChangeNormalApproachMovement() {
        CombatMovement.Output output = decide(obs(5.0).hazardBehind(true).build());
        assertEquals(1.0F, output.forward(), 1.0E-6);
        assertTrue(output.sprint());
    }

    @Test
    void hazardAheadStopsForwardMovementAndSprint() {
        CombatMovement.Output output = decide(obs(5.0).hazard(true).build());
        assertEquals(0.0F, output.forward(), 1.0E-6);
        assertEquals(0.6F, output.left(), 1.0E-6);
        assertFalse(output.sprint());
        assertFalse(output.jump());
    }

    @Test
    void jumpIsForwardedOnlyWhenRequestedAndAllowed() {
        assertTrue(decide(obs(2.8).jump(true).build()).jump());
        assertFalse(decide(obs(2.8).jump(false).build()).jump());
        assertFalse(decide(obs(2.8).jump(true).onGround(false).build()).jump());
        assertFalse(decide(obs(2.8).jump(true).inWater(true).build()).jump());
        assertFalse(decide(obs(2.8).jump(true).inLava(true).build()).jump());
        assertFalse(decide(obs(2.8).jump(true).onClimbable(true).build()).jump());
        assertFalse(decide(obs(2.8).jump(true).hazard(true).build()).jump());
    }

    @Test
    void forceBackOffWalksAwayInsideTheHoldBand() {
        CombatMovement.Output output = decide(
                obs(3.0).strafe(1).forceBackOff(true).build());
        assertEquals(-1.0F, output.forward(), 1.0E-6);
        assertEquals(0.6F, output.left(), 1.0E-6);
        assertFalse(output.sprint());
    }

    @Test
    void forceBackOffDoesNotBackIntoAHazardBehind() {
        CombatMovement.Output output = decide(
                obs(3.0).strafe(1).forceBackOff(true).hazardBehind(true).build());
        assertEquals(0.0F, output.forward(), 1.0E-6);
        assertEquals(0.6F, output.left(), 1.0E-6);
    }

    @Test
    void forceBackOffDoesNotOverrideCreeperSprintRetreat() {
        CombatMovement.Output output = decide(
                obs(3.0)
                        .retreating(true)
                        .creeper(true)
                        .sprintRetreat(true)
                        .forceBackOff(true)
                        .build());
        assertEquals(1.0F, output.forward(), 1.0E-6);
        assertTrue(output.sprint());
    }

    @Test
    void leashStopsAllMovementBeyondRadius() {
        CombatMovement.Output output = decide(obs(20.1).radius(16).build());
        assertEquals(0.0F, output.forward(), 1.0E-6);
        assertEquals(0.0F, output.left(), 1.0E-6);
        assertFalse(output.jump());
        assertFalse(output.sprint());
        assertTrue(output.leashExceeded());
    }

    @Test
    void exactlyAtLeashBoundaryIsStillPursued() {
        CombatMovement.Output output = decide(obs(20.0).radius(16).build());
        assertFalse(output.leashExceeded());
        assertEquals(1.0F, output.forward(), 1.0E-6);
    }

    private static CombatMovement.Output decide(CombatMovement.Observation observation) {
        return CombatMovement.decide(observation);
    }

    private static ObservationBuilder obs(double distance) {
        return new ObservationBuilder(distance);
    }

    private static final class ObservationBuilder {
        private final double distance;
        private int radius = 16;
        private boolean retreating;
        private int strafeDirection = 1;
        private boolean jumpRequested;
        private boolean onGround = true;
        private boolean inWater;
        private boolean inLava;
        private boolean onClimbable;
        private boolean hazardAhead;
        private boolean hazardBehind;
        private boolean creeperNearby;
        private boolean sprintRetreat;
        private boolean forceBackOff;

        private ObservationBuilder(double distance) {
            this.distance = distance;
        }

        private ObservationBuilder radius(int value) {
            radius = value;
            return this;
        }

        private ObservationBuilder retreating(boolean value) {
            retreating = value;
            return this;
        }

        private ObservationBuilder strafe(int value) {
            strafeDirection = value;
            return this;
        }

        private ObservationBuilder jump(boolean value) {
            jumpRequested = value;
            return this;
        }

        private ObservationBuilder onGround(boolean value) {
            onGround = value;
            return this;
        }

        private ObservationBuilder inWater(boolean value) {
            inWater = value;
            return this;
        }

        private ObservationBuilder inLava(boolean value) {
            inLava = value;
            return this;
        }

        private ObservationBuilder onClimbable(boolean value) {
            onClimbable = value;
            return this;
        }

        private ObservationBuilder hazard(boolean value) {
            hazardAhead = value;
            return this;
        }

        private ObservationBuilder hazardBehind(boolean value) {
            hazardBehind = value;
            return this;
        }

        private ObservationBuilder creeper(boolean value) {
            creeperNearby = value;
            return this;
        }

        private ObservationBuilder sprintRetreat(boolean value) {
            sprintRetreat = value;
            return this;
        }

        private ObservationBuilder forceBackOff(boolean value) {
            forceBackOff = value;
            return this;
        }

        private CombatMovement.Observation build() {
            return new CombatMovement.Observation(
                    distance,
                    radius,
                    retreating,
                    strafeDirection,
                    jumpRequested,
                    onGround,
                    inWater,
                    inLava,
                    onClimbable,
                    hazardAhead,
                    hazardBehind,
                    creeperNearby,
                    sprintRetreat,
                    forceBackOff);
        }
    }
}
