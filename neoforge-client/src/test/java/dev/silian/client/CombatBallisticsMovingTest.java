package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Moving shooter + authoritative server spawn lag, without live Minecraft. */
final class CombatBallisticsMovingTest {
    private static final double TARGET_X = 24.0;
    private static final double BOW = CombatBallistics.BOW_SPEED;

    private static CombatBallistics.Look solve(
            double shooterVx, double shooterVy, double shooterVz, int lag) {
        return CombatBallistics.solve(
                TARGET_X,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                BOW,
                0.6,
                1.8,
                shooterVx,
                shooterVy,
                shooterVz,
                lag);
    }

    private static int hit(
            CombatBallistics.Look look,
            double shooterVx,
            double shooterVy,
            double shooterVz,
            int lag) {
        return CombatBallistics.hitTick(
                look.yaw(),
                look.pitch(),
                TARGET_X,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                BOW,
                0.6,
                1.8,
                shooterVx,
                shooterVy,
                shooterVz,
                lag);
    }

    @Test
    void stationaryRegressionStillHits() {
        CombatBallistics.Look look = solve(0.0, 0.0, 0.0, 0);
        assertTrue(look.flightTicks() > 0);
        assertTrue(hit(look, 0.0, 0.0, 0.0, 0) > 0);
    }

    @Test
    void movingForwardWithServerLagHits() {
        double vx = 0.25;
        CombatBallistics.Look look = solve(vx, 0.0, 0.0, 1);
        assertTrue(look.flightTicks() > 0, "forward solution");
        assertTrue(hit(look, vx, 0.0, 0.0, 1) > 0, "forward moving shot");
    }

    @Test
    void movingBackwardWithServerLagHits() {
        double vx = -0.25;
        CombatBallistics.Look look = solve(vx, 0.0, 0.0, 1);
        assertTrue(look.flightTicks() > 0, "backward solution");
        assertTrue(hit(look, vx, 0.0, 0.0, 1) > 0, "backward moving shot");
    }

    @Test
    void strafingWithServerLagHits() {
        double vz = 0.25;
        CombatBallistics.Look look = solve(0.0, 0.0, vz, 1);
        assertTrue(look.flightTicks() > 0, "strafe solution");
        assertTrue(hit(look, 0.0, 0.0, vz, 1) > 0, "strafing shot");
    }

    @Test
    void ignoringShooterVelocityAndServerLagMissesTheSameShot() {
        double vz = 0.25;
        CombatBallistics.Look oldLook = CombatBallistics.solve(
                TARGET_X, 0.0, 0.0, 0.0, 0.0, 0.0, BOW);
        int oldHit = hit(oldLook, 0.0, 0.0, vz, 1);
        CombatBallistics.Look fixed = solve(0.0, 0.0, vz, 1);
        int fixedHit = hit(fixed, 0.0, 0.0, vz, 1);
        System.out.println("oldHit=" + oldHit + " fixedHit=" + fixedHit
                + " oldPitch=" + oldLook.pitch() + " fixedPitch=" + fixed.pitch());
        assertTrue(oldHit <= 0, "old solver must miss with lateral motion + lag");
        assertTrue(fixedHit > 0, "corrected solver must hit");
    }
}
