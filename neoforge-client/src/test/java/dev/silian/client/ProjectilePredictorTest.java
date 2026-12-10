package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pure C1a projectile predictor: vanilla recurrence, AABB sweep and latency. */
final class ProjectilePredictorTest {
    private static final ProjectilePredictor.Box PLAYER =
            ProjectilePredictor.Box.player(0.0, 64.0, 0.0);

    private static ProjectilePredictor.Snapshot arrow(String type, double y, double z,
            double vx, double vy, double vz) {
        return new ProjectilePredictor.Snapshot(
                type, 0.0, y, z, vx, vy, vz, null, false);
    }

    @Test
    void straightArrowHitsTheInflatedPlayerBox() {
        ProjectilePredictor.Prediction hit = ProjectilePredictor.predict(
                arrow("minecraft:arrow", 64.9, -6.0, 0.0, 0.0, 3.0), PLAYER, 0);
        assertNotNull(hit);
        assertEquals(2, hit.impactTicks());
        assertEquals(ProjectilePredictor.Kind.ARROW, hit.kind());
        assertEquals("minecraft:arrow", hit.type());
        // Swept entry point on the -Z face, not the post-tick centre.
        assertEquals(-0.6, hit.impactZ(), 0.02);
        assertTrue(hit.impactY() > 64.7 && hit.impactY() < 65.0);
    }

    @Test
    void latencyMovesTheImpactEarlierAndClampsAtZero() {
        ProjectilePredictor.Snapshot shot = arrow("minecraft:arrow", 64.9, -6.0, 0, 0, 3);
        assertEquals(2, ProjectilePredictor.predict(shot, PLAYER, 0).impactTicks());
        assertEquals(1, ProjectilePredictor.predict(shot, PLAYER, 1).impactTicks());
        assertEquals(0, ProjectilePredictor.predict(shot, PLAYER, 2).impactTicks());
        assertEquals(0, ProjectilePredictor.predict(shot, PLAYER, 5).impactTicks());
    }

    @Test
    void parabolicArrowLandsOnTheBoxAfterTheApex() {
        ProjectilePredictor.Prediction hit = ProjectilePredictor.predict(
                arrow("minecraft:arrow", 64.0, -8.0, 0.0, 0.4, 2.5), PLAYER, 0);
        assertNotNull(hit);
        assertEquals(3, hit.impactTicks());
        // The curved path is above the launch line at the hit point.
        assertTrue(hit.impactY() > 64.9);
    }

    @Test
    void fastArrowHitsOnItsFirstTick() {
        ProjectilePredictor.Prediction hit = ProjectilePredictor.predict(
                arrow("minecraft:arrow", 64.9, -20.0, 0.0, 0.0, 30.0), PLAYER, 0);
        assertNotNull(hit);
        assertEquals(1, hit.impactTicks());
    }

    @Test
    void wideOrRecedingArrowIsAMiss() {
        assertNull(ProjectilePredictor.predict(
                arrow("minecraft:arrow", 64.9, -6.0, 4.0, 0.0, 0.0), PLAYER, 0));
        assertNull(ProjectilePredictor.predict(
                arrow("minecraft:arrow", 64.9, -6.0, 0.0, 0.0, -3.0), PLAYER, 0));
    }

    @Test
    void multipleArrowsAreSortedNearestFirst() {
        ProjectilePredictor.Snapshot near =
                arrow("minecraft:arrow", 64.9, -4.0, 0.0, 0.0, 3.0);
        ProjectilePredictor.Snapshot far =
                arrow("minecraft:arrow", 64.9, -9.0, 0.0, 0.0, 3.0);
        List<ProjectilePredictor.Prediction> hits =
                ProjectilePredictor.predictAll(List.of(far, near), PLAYER, 0);
        assertEquals(2, hits.size());
        assertTrue(hits.get(0).impactTicks() <= hits.get(1).impactTicks());
        assertEquals(hits.get(0).impactTicks(), ProjectilePredictor.nearestImpactTicks(hits));
        assertEquals(hits.get(0).impactTicks(),
                ProjectilePredictor.nearest(hits).impactTicks());
    }

    @Test
    void snowballUsesTheThrowableRecurrence() {
        // Snowball gravity is 0.03, so the same launch drops less than an arrow.
        ProjectilePredictor.Snapshot snowball =
                arrow("minecraft:snowball", 65.5, -4.0, 0.0, 0.0, 2.0);
        ProjectilePredictor.Prediction snow = ProjectilePredictor.predict(snowball, PLAYER, 0);
        ProjectilePredictor.Prediction shaft = ProjectilePredictor.predict(
                new ProjectilePredictor.Snapshot(
                        "minecraft:arrow", 0.0, 65.5, -4.0, 0.0, 0.0, 2.0, null, false),
                PLAYER,
                0);
        assertNotNull(snow);
        assertNotNull(shaft);
        assertFalse(snow.arrowLike());
        assertTrue(snow.impactY() > shaft.impactY());
    }

    @Test
    void unknownTypeVelocityOrInGroundFactsProduceNoPrediction() {
        assertNull(ProjectilePredictor.predict(
                arrow("minecraft:fireball", 64.9, -6.0, 0.0, 0.0, 3.0), PLAYER, 0));
        assertNull(ProjectilePredictor.predict(
                arrow("modded:unknown_projectile", 64.9, -6.0, 0.0, 0.0, 3.0), PLAYER, 0));
        ProjectilePredictor.Snapshot unknownVelocity = new ProjectilePredictor.Snapshot(
                "minecraft:arrow", 0.0, 64.9, -6.0,
                Double.NaN, Double.NaN, Double.NaN, null, false);
        assertNull(ProjectilePredictor.predict(unknownVelocity, PLAYER, 0));
        assertNull(ProjectilePredictor.predict(
                arrow("minecraft:arrow", 64.9, -6.0, 0.0, 0.0, 0.0), PLAYER, 0));
        ProjectilePredictor.Snapshot inGround = new ProjectilePredictor.Snapshot(
                "minecraft:arrow", 0.0, 64.9, -6.0, 0.0, 0.0, 3.0, null, true);
        assertNull(ProjectilePredictor.predict(inGround, PLAYER, 0));
    }

    @Test
    void arrowHittingTheBoxEdgeStillCounts() {
        // The inflated box bottom is 63.7; a shaft passing at 63.75 is a hit.
        ProjectilePredictor.Prediction hit = ProjectilePredictor.predict(
                arrow("minecraft:arrow", 63.75, -6.0, 0.0, 0.0, 3.0), PLAYER, 0);
        assertNotNull(hit);
        assertTrue(hit.impactY() >= 63.7);
    }

    @Test
    void ownerIsCarriedForShieldFacingAndDiagnostics() {
        UUID owner = UUID.fromString("22222222-2222-2222-2222-222222222222");
        ProjectilePredictor.Snapshot shot = new ProjectilePredictor.Snapshot(
                "minecraft:arrow", 0.0, 64.9, -6.0, 0.0, 0.0, 3.0, owner, false);
        ProjectilePredictor.Prediction hit =
                ProjectilePredictor.predict(shot, PLAYER, 0);
        assertNotNull(hit);
        assertEquals(owner, hit.ownerUuid());
        assertEquals(shot.x(), hit.sourceX(), 1.0E-9);
        assertEquals(shot.z(), hit.sourceZ(), 1.0E-9);
    }

    @Test
    void emptyInputsAreSafe() {
        assertTrue(ProjectilePredictor.predictAll(null, PLAYER, 1).isEmpty());
        assertTrue(ProjectilePredictor.predictAll(List.of(), PLAYER, 1).isEmpty());
        assertNull(ProjectilePredictor.nearest(null));
        assertEquals(-1, ProjectilePredictor.nearestImpactTicks(List.of()));
    }
}
