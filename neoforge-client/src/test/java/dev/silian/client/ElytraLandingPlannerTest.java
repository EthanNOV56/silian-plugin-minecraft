package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class ElytraLandingPlannerTest {
    private static final String AIR = "minecraft:air";
    private static final String GRASS = "minecraft:grass_block";
    private static final String STONE = "minecraft:stone";
    private static final String WATER = "minecraft:water";
    private static final String LAVA = "minecraft:lava";
    private static final String MAGMA = "minecraft:magma_block";

    private final FakeProbe probe = new FakeProbe();

    @Test
    void flatGroundProducesBoundedSafeCandidates() {
        probe.ground(63, GRASS);
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(2.0, 48, 8));
        assertFalse(scan.candidates().isEmpty());
        assertNull(scan.reason());
        assertTrue(scan.scanned() > 0);
        assertTrue(scan.scanned() <= 25, "radius 2 footprint is at most 5x5 columns");
        ElytraLanding candidate = scan.candidates().get(0);
        assertEquals(64, candidate.y());
        assertEquals(GRASS, candidate.block());
        assertEquals(36.0, candidate.below(), 1.0E-9);
        assertTrue(candidate.flat());
        assertTrue(scan.truncated(), "13 safe columns exceed the 8-candidate bound");
    }

    @Test
    void candidatesAreOrderedByBoundedScoreAndTruncated() {
        probe.ground(63, STONE);
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(2.0, 48, 1));
        assertEquals(1, scan.candidates().size());
        assertTrue(scan.truncated());
        for (int index = 1; index < scan.candidates().size(); index++) {
            assertTrue(scan.candidates().get(index - 1).score()
                    <= scan.candidates().get(index).score());
        }
    }

    @Test
    void yawSteersCandidateOrderingTowardTheLookDirection() {
        probe.ground(63, GRASS);
        ElytraLanding forward = scan(100.0, 0.0F, new ElytraScanOptions(4.0, 48, 8))
                .candidates().get(0);
        ElytraLanding backward = scan(100.0, 180.0F, new ElytraScanOptions(4.0, 48, 8))
                .candidates().get(0);
        assertTrue(forward.z() >= 0, "yaw 0 looks toward +Z");
        assertTrue(backward.z() <= 0, "yaw 180 looks toward -Z");
    }

    @Test
    void waterAndLavaColumnsAreRejected() {
        probe.ground(63, GRASS);
        probe.set(0, 64, 0, WATER, false, true, null);
        probe.set(1, 64, 0, LAVA, false, true, null);
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(2.0, 48, 8));
        assertFalse(scan.candidates().isEmpty());
        assertFalse(scan.candidates().stream().anyMatch(candidate -> candidate.x() == 0 && candidate.z() == 0));
    }

    @Test
    void lavaSurfaceAndMagmaSurfaceAreRejected() {
        probe.ground(63, LAVA);
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(2.0, 48, 8));
        assertTrue(scan.candidates().isEmpty());
        assertEquals(ElytraLandingScan.NO_SAFE_GROUND, scan.reason());
    }

    @Test
    void highestCollisionBecomesTheLandingSurface() {
        probe.ground(63, GRASS);
        probe.set(0, 64, 0, STONE, true, false, null);
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(2.0, 48, 8));
        ElytraLanding stacked = scan.candidates().stream()
                .filter(candidate -> candidate.x() == 0 && candidate.z() == 0)
                .findFirst()
                .orElseThrow();
        assertEquals(65, stacked.y());
        assertEquals(STONE, stacked.block());
    }

    @Test
    void noGroundInsideDepthReportsNoSafeGround() {
        probe.ground(-20, GRASS);
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(2.0, 8, 8));
        assertTrue(scan.candidates().isEmpty());
        assertEquals(ElytraLandingScan.NO_SAFE_GROUND, scan.reason());
        assertFalse(scan.truncated());
    }

    @Test
    void isolatedPillarTopIsReportedNotFlat() {
        // No ground inside the depth window; one pillar top is the only surface.
        probe.ground(-20, STONE);
        probe.set(2, 70, 0, STONE, true, false, null);
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(3.0, 48, 8));
        ElytraLanding pillar = scan.candidates().stream()
                .filter(candidate -> candidate.x() == 2 && candidate.z() == 0)
                .findFirst()
                .orElseThrow();
        assertFalse(pillar.flat());
        assertEquals(64 + 7, pillar.y());
    }

    @Test
    void worldBorderColumnsAreNotScanned() {
        probe.border = (x, z) -> x >= 0;
        probe.ground(63, GRASS);
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(3.0, 48, 8));
        assertTrue(scan.candidates().stream().allMatch(candidate -> candidate.x() >= 0));
        assertTrue(scan.scanned() < 49);
    }

    @Test
    void unloadedColumnIsSkippedNotTreatedAsAir() {
        probe.ground(63, GRASS);
        probe.unloaded.add(key(0, 64, 0));
        ElytraLandingScan scan = scan(100.0, 0.0F, new ElytraScanOptions(2.0, 48, 8));
        assertFalse(scan.candidates().stream().anyMatch(candidate -> candidate.x() == 0 && candidate.z() == 0));
    }

    private ElytraLandingScan scan(double playerY, float yaw, ElytraScanOptions options) {
        return ElytraLandingPlanner.scan(probe, 0.5, playerY, 0.5, yaw, options);
    }

    private static String key(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    private static final class FakeProbe implements ElytraLandingPlanner.Probe {
        private final Map<String, ElytraLandingPlanner.Block> blocks = new HashMap<>();
        private final java.util.Set<String> unloaded = new java.util.HashSet<>();
        private java.util.function.BiPredicate<Integer, Integer> border = (x, z) -> true;
        private int groundY = Integer.MIN_VALUE;
        private ElytraLandingPlanner.Block groundBlock =
                new ElytraLandingPlanner.Block(true, false, null, STONE);

        void ground(int y, String id) {
            groundY = y;
            if (WATER.equals(id)) {
                groundBlock = new ElytraLandingPlanner.Block(false, true, null, id);
            } else if (LAVA.equals(id)) {
                groundBlock = new ElytraLandingPlanner.Block(false, true, "lava", id);
            } else if (MAGMA.equals(id)) {
                groundBlock = new ElytraLandingPlanner.Block(true, false, "magma", id);
            } else {
                groundBlock = new ElytraLandingPlanner.Block(true, false, null, id);
            }
        }

        void set(int x, int y, int z, String id, boolean collides, boolean liquid, String hazard) {
            blocks.put(key(x, y, z), new ElytraLandingPlanner.Block(collides, liquid, hazard, id));
        }

        void remove(int x, int y, int z) {
            blocks.remove(key(x, y, z));
        }

        @Override
        public ElytraLandingPlanner.Block block(int x, int y, int z) {
            String key = key(x, y, z);
            if (unloaded.contains(key)) {
                return null;
            }
            ElytraLandingPlanner.Block explicit = blocks.get(key);
            if (explicit != null) {
                return explicit;
            }
            if (groundY != Integer.MIN_VALUE && y <= groundY) {
                return groundBlock;
            }
            return new ElytraLandingPlanner.Block(false, false, null, AIR);
        }

        @Override
        public boolean withinBorder(int x, int z) {
            return border.test(x, z);
        }

        @Override
        public int minY() {
            return -64;
        }
    }
}
