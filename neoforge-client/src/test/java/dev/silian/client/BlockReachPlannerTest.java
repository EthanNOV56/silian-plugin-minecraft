package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class BlockReachPlannerTest {
    private static final String LOG = "minecraft:acacia_log";
    private static final String STONE = "minecraft:stone";
    private static final String ORE = "minecraft:coal_ore";
    private static final GatherBlock TARGET = new GatherBlock(0, 64, 0);
    private static final GatherBlock HIGH_TARGET = new GatherBlock(0, 70, 0);
    private static final NavPlayerState PLAYER = NavTestWorld.player(0, 64, 0);
    private static final double REACH = 4.25;

    @Test
    void reachableChoosesNearestStableStandAndNearestExposedFace() throws Exception {
        BlockReachResult result = plan(baseWorld().build(), TARGET, LOG, false, REACH);

        assertTrue(result.reachable());
        assertEquals(LOG, result.block());
        assertEquals(TARGET.x(), result.x());
        assertEquals(TARGET.y(), result.y());
        assertEquals(TARGET.z(), result.z());
        assertNull(result.error());
        assertEquals(new NavPoint(-1, 64, 0), result.stand());
        assertEquals(Direction.UP, result.face());
        assertEquals(1.50, result.distance(), 0.01);
    }

    @Test
    void topOnlyExposedOreIsReachableFromAdjacentStand() throws Exception {
        BlockReachResult result = plan(topOnlyWorld(ORE).build(), TARGET, ORE, false, REACH);

        assertTrue(result.reachable());
        assertNull(result.error());
        assertEquals(Direction.UP, result.face());
        assertNotNull(result.stand());
        assertFalse(isDirectlyAbove(result.stand()), "must not choose the stand on top of the target");
        assertTrue(result.distance() <= REACH);
    }

    @Test
    void exposedFacesKeepStableDirectionOrder() {
        List<Direction> faces = BlockReachPlanner.exposedFaces(baseWorld().build(), TARGET);

        assertEquals(
                List.of(Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST),
                faces);
    }

    @Test
    void occludedStandStillReachableWithoutLineOfSight() throws Exception {
        BlockReachResult result = plan(occludedStandWorld(), TARGET, ORE, false, REACH);

        assertTrue(result.reachable());
        assertNull(result.error());
        assertEquals(new NavPoint(2, 64, 0), result.stand());
        assertEquals(Direction.UP, result.face());
        assertEquals(2.29, result.distance(), 0.01);
    }

    @Test
    void avoidsTheStandDirectlyAboveTheTargetWhenAnAlternativeExists() throws Exception {
        // Stone target + sealed 3x3 ring: the only nearby standable cell is
        // directly above the target (eye distance 2.12) while the nearest
        // alternative stand is farther away (2.29) but still within reach.
        BlockReachResult result = plan(stoneTargetWorld().build(), TARGET, STONE, false, REACH);

        assertTrue(result.reachable());
        assertNotNull(result.stand());
        assertFalse(isDirectlyAbove(result.stand()), "must not choose the stand on top of the target");
        assertTrue(result.distance() <= REACH);
    }

    @Test
    void keepsTheDirectlyAboveStandWhenItIsTheOnlyAlternative() throws Exception {
        BlockReachResult result = plan(aboveOnlyWorld(), TARGET, STONE, false, REACH);

        assertTrue(result.reachable());
        assertEquals(new NavPoint(0, 65, 0), result.stand());
        assertNotNull(result.face());
    }

    @Test
    void sealedTargetIsNotExposed() throws Exception {
        NavWorldSnapshot.Builder builder = baseWorld();
        sealAllFaces(builder, TARGET);
        BlockReachResult result = plan(builder.build(), TARGET, LOG, false, REACH);

        assertFalse(result.reachable());
        assertEquals("not_exposed", result.error());
        assertNull(result.stand());
        assertNull(result.face());
        assertNull(result.distance());
    }

    @Test
    void voidTargetHasNoStand() throws Exception {
        NavWorldSnapshot world = voidTargetWorld();
        BlockReachResult result = plan(world, HIGH_TARGET, LOG, false, REACH);

        assertFalse(result.reachable());
        assertEquals("no_stand", result.error());
        assertNull(result.stand());
        assertNull(result.distance());
    }

    @Test
    void standsOutsideReachAreOutOfRange() throws Exception {
        BlockReachResult result = plan(baseWorld().build(), TARGET, LOG, false, 1.0);

        assertFalse(result.reachable());
        assertEquals("out_of_range", result.error());
        assertNull(result.stand());
        assertNull(result.distance());
    }

    @Test
    void targetMismatchIsSoftAndWinsOverUnbreakable() throws Exception {
        NavWorldSnapshot world = baseWorld()
                .set(TARGET.x(), TARGET.y(), TARGET.z(), NavBlockKind.LOG, "minecraft:dirt")
                .build();
        BlockReachResult result = plan(world, TARGET, LOG, true, REACH);

        assertFalse(result.reachable());
        assertEquals("target_mismatch", result.error());
        assertNull(result.stand());
    }

    @Test
    void unbreakableTargetIsSoftFailure() throws Exception {
        BlockReachResult result = plan(baseWorld().build(), TARGET, LOG, true, REACH);

        assertFalse(result.reachable());
        assertEquals("unbreakable", result.error());
        assertNull(result.stand());
    }

    @Test
    void missingOrAirTargetIsHardNotFound() {
        NavWorldSnapshot air = NavTestWorld.flat(4);
        ClientException airFailure = assertThrows(
                ClientException.class, () -> plan(air, new GatherBlock(0, 64, 0), LOG, false, REACH));
        assertEquals(404, airFailure.httpStatus());
        assertEquals("invalid_target", airFailure.code());

        NavWorldSnapshot unloaded = NavWorldSnapshot.builder(-1, 63, -1, 3, 3, 3).build();
        ClientException unloadedFailure = assertThrows(
                ClientException.class, () -> plan(unloaded, TARGET, LOG, false, REACH));
        assertEquals(404, unloadedFailure.httpStatus());
    }

    @Test
    void checkReturnNeverSelectsTheGroundLevelTargetCellAsTheStand() throws Exception {
        // Live regression: a stone at foot height on flat ground (target y=99
        // in the report) was returned as its own stand because the virtual
        // removal view was reused for pre-break stand selection. Before the
        // break the target is still solid, so the plan must pick a real
        // adjacent surface foot cell; otherwise L1 navigation fails with
        // goal_not_standable before the first break.
        NavWorldSnapshot world = NavTestWorld.flatBuilder(4)
                .set(0, 64, 0, NavBlockKind.SOLID, STONE)
                .build();
        NavPlayerState player = NavTestWorld.player(2, 64, 0);
        GatherBlock target = new GatherBlock(0, 64, 0);
        BlockReachResult result = planChecked(world, player, target, STONE, REACH, true);

        assertTrue(result.reachable());
        assertNull(result.error());
        assertNotEquals(new NavPoint(target.x(), target.y(), target.z()), result.stand());
        assertEquals(new NavPoint(1, 64, 0), result.stand());
        assertTrue(NavGeometry.isStandable(world, 1, 64, 0));
        assertEquals(Direction.UP, result.face());
        assertEquals(1.50, result.distance(), 0.01);
        assertEquals(Boolean.TRUE, result.returnable());
        assertEquals(1, result.pathLength());
    }

    @Test
    void checkReturnKeepsThePreBreakSurfaceStandAboveAOneBlockHole() throws Exception {
        // A ground-layer block at (0,63,0) opens a one-cell hole after the
        // break. Candidate stands still come from the captured world, so the
        // plan never stands in that future hole; the adjacent surface cell is
        // a genuine pre-break foot position and the removed-target BFS proves
        // the return. The opened hole itself stays in the return graph and can
        // be left with the one-block jump edge (covered by ReachReturnPathTest).
        NavWorldSnapshot world = NavTestWorld.flatBuilder(4)
                .set(0, 63, 0, NavBlockKind.LOG, LOG)
                .build();
        NavPlayerState player = NavTestWorld.player(2, 64, 0);
        GatherBlock target = new GatherBlock(0, 63, 0);
        BlockReachResult result = planChecked(world, player, target, LOG, REACH, true);

        assertTrue(result.reachable());
        assertNull(result.error());
        assertNotEquals(new NavPoint(target.x(), target.y(), target.z()), result.stand());
        assertEquals(new NavPoint(1, 64, 0), result.stand());
        assertTrue(NavGeometry.isStandable(world, 1, 64, 0));
        assertEquals(Direction.UP, result.face());
        assertEquals(2.34, result.distance(), 0.01);
        assertEquals(Boolean.TRUE, result.returnable());
        assertEquals(1, result.pathLength());
    }

    @Test
    void checkReturnStillDropsTheStandDirectlyAboveTheTarget() throws Exception {
        // (0,65,0) sits directly on the target and is the closest eye-distance
        // stand. break preflight rejects it with unsafe_support, so the
        // avoid-above rule must still win when the return check is enabled.
        NavWorldSnapshot world = NavTestWorld.flatBuilder(4)
                .set(0, 64, 0, NavBlockKind.SOLID, STONE)
                .build();
        NavPlayerState player = NavTestWorld.player(2, 64, 0);
        GatherBlock target = new GatherBlock(0, 64, 0);
        BlockReachResult result = planChecked(world, player, target, STONE, REACH, true);

        assertTrue(result.reachable());
        assertFalse(isDirectlyAbove(result.stand()));
        assertEquals(new NavPoint(1, 64, 0), result.stand());
        assertEquals(Boolean.TRUE, result.returnable());
    }

    @Test
    void checkReturnDoesNotFabricateTheSoleDirectlyAboveStandAfterRemoval() throws Exception {
        // aboveOnlyWorld has exactly one standable original-world foot cell:
        // (0,65,0) directly above the target. The avoid-above rule keeps it
        // only because it is the sole candidate, but its support is the target
        // itself, so after the virtual removal it is no longer standable. The
        // checked plan must return no_return rather than a fake returnable
        // stand that L1 would navigate to.
        BlockReachResult result = planChecked(
                aboveOnlyWorld(), PLAYER, TARGET, STONE, REACH, true);

        assertFalse(result.reachable());
        assertEquals("no_return", result.error());
        assertEquals(Boolean.FALSE, result.returnable());
        assertNull(result.stand());
        assertNull(result.face());
        assertNull(result.distance());
    }

    @Test
    void uncheckedReachKeepsLegacyStandAndOmitsReturnFields() throws Exception {
        NavWorldSnapshot world = NavTestWorld.flatBuilder(4)
                .set(0, 63, 0, NavBlockKind.LOG, LOG)
                .build();
        NavPlayerState player = NavTestWorld.player(2, 64, 0);
        BlockReachResult result = planChecked(
                world, player, new GatherBlock(0, 63, 0), LOG, REACH, false);

        assertTrue(result.reachable());
        assertEquals(new NavPoint(1, 64, 0), result.stand());
        assertNull(result.returnable());
        assertNull(result.pathLength());
    }

    @Test
    void twoLevelDropWithNoReturnPathIsNoReturn() throws Exception {
        NavWorldSnapshot world = twoLevelDropWorld();
        NavPlayerState player = NavTestWorld.player(0, 66, 0);
        BlockReachResult result = planChecked(
                world, player, new GatherBlock(4, 64, 0), LOG, REACH, true);

        assertFalse(result.reachable());
        assertEquals("no_return", result.error());
        assertEquals(Boolean.FALSE, result.returnable());
        assertNull(result.pathLength());
        assertNull(result.stand());
        assertNull(result.face());
        assertNull(result.distance());
    }

    @Test
    void wallBlocksTheReturnGraphAndReportsNoReturn() throws Exception {
        NavWorldSnapshot world = wallWorld();
        NavPlayerState player = NavTestWorld.player(-2, 64, 0);
        BlockReachResult result = planChecked(
                world, player, new GatherBlock(3, 64, 0), LOG, REACH, true);

        assertFalse(result.reachable());
        assertEquals("no_return", result.error());
        assertEquals(Boolean.FALSE, result.returnable());
    }

    @Test
    void nodeCapExhaustionIsConservativeNoReturn() throws Exception {
        NavWorldSnapshot world = longCorridorWorld();
        NavPlayerState player = NavTestWorld.player(0, 61, 1);
        BlockReachResult result = planChecked(
                world, player, new GatherBlock(0, 61, 4500), LOG, REACH, true);

        assertFalse(result.reachable());
        assertEquals("no_return", result.error());
        assertEquals(Boolean.FALSE, result.returnable());
    }

    private static BlockReachResult planChecked(
            NavWorldSnapshot world,
            NavPlayerState player,
            GatherBlock target,
            String expectedBlock,
            double reach,
            boolean checkReturn)
            throws ClientException {
        return BlockReachPlanner.plan(
                world, player, target, expectedBlock, reach, false, checkReturn);
    }

    /** Player sealed in a pocket two levels above a target chamber. */
    private static NavWorldSnapshot twoLevelDropWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-4, 60, -4, 11, 12, 9);
        for (int y = 60; y <= 71; y++) {
            for (int z = -4; z <= 4; z++) {
                for (int x = -4; x <= 6; x++) {
                    builder.set(x, y, z, NavBlockKind.SOLID, STONE);
                }
            }
        }
        builder.set(0, 66, 0, NavBlockKind.AIR, null);
        builder.set(0, 67, 0, NavBlockKind.AIR, null);
        for (int y = 64; y <= 66; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = 3; x <= 5; x++) {
                    builder.set(x, y, z, NavBlockKind.AIR, null);
                }
            }
        }
        builder.set(4, 64, 0, NavBlockKind.LOG, LOG);
        return builder.build();
    }

    /** Player on the west side of a full-height wall; target on the east side. */
    private static NavWorldSnapshot wallWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-4, 61, -3, 9, 9, 7);
        for (int y = 61; y <= 69; y++) {
            for (int z = -3; z <= 3; z++) {
                for (int x = -4; x <= 4; x++) {
                    builder.set(x, y, z, NavBlockKind.SOLID, STONE);
                }
            }
        }
        for (int y = 64; y <= 68; y++) {
            for (int z = -3; z <= 3; z++) {
                for (int x = -4; x <= 4; x++) {
                    if (x != 0) {
                        builder.set(x, y, z, NavBlockKind.AIR, null);
                    }
                }
            }
        }
        builder.set(3, 64, 0, NavBlockKind.LOG, LOG);
        return builder.build();
    }

    /** Corridor long enough that the 4096-node cap cannot reach the target. */
    private static NavWorldSnapshot longCorridorWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-2, 60, 0, 5, 3, 5000);
        for (int z = 0; z < 5000; z++) {
            for (int x = -2; x <= 2; x++) {
                builder.set(x, 60, z, NavBlockKind.SOLID, STONE);
                builder.set(x, 61, z, NavBlockKind.AIR, null);
                builder.set(x, 62, z, NavBlockKind.AIR, null);
            }
        }
        builder.set(0, 61, 4500, NavBlockKind.LOG, LOG);
        return builder.build();
    }

    private static NavWorldSnapshot.Builder baseWorld() {
        return NavTestWorld.flatBuilder(4)
                .set(TARGET.x(), TARGET.y(), TARGET.z(), NavBlockKind.LOG, LOG);
    }

    /** Target at (0,64,0) with a sealed 3x3 ring at its own level; only UP is exposed. */
    private static NavWorldSnapshot.Builder topOnlyWorld(String blockId) {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(4)
                .set(TARGET.x(), TARGET.y(), TARGET.z(), NavBlockKind.SOLID, blockId);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                builder.set(
                        TARGET.x() + dx, TARGET.y(), TARGET.z() + dz, NavBlockKind.SOLID, STONE);
            }
        }
        return builder;
    }

    private static NavWorldSnapshot.Builder stoneTargetWorld() {
        return topOnlyWorld(STONE);
    }

    /**
     * Solid stone cube with a top-only exposed coal ore at (0,64,0) and exactly
     * one standable foot cell at (2,64,0). The solid block at (1,65,0) sits on
     * the straight line from that stand's eye to the ore's top face centre, so
     * an outline-clip LOS gate would reject the pair; reach must still succeed
     * because breaking only needs distance plus an exposed face.
     */
    private static NavWorldSnapshot occludedStandWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-4, 58, -4, 9, 12, 9);
        for (int y = 58; y <= 69; y++) {
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    builder.set(x, y, z, NavBlockKind.SOLID, STONE);
                }
            }
        }
        builder.set(TARGET.x(), TARGET.y(), TARGET.z(), NavBlockKind.SOLID, ORE);
        builder.set(TARGET.x(), TARGET.y() + 1, TARGET.z(), NavBlockKind.AIR, null);
        builder.set(2, 64, 0, NavBlockKind.AIR, null);
        builder.set(2, 65, 0, NavBlockKind.AIR, null);
        return builder.build();
    }

    /** Solid world whose only standable foot cell is directly above the target. */
    private static NavWorldSnapshot aboveOnlyWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-4, 60, -4, 9, 9, 9);
        for (int y = 60; y <= 68; y++) {
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    builder.set(x, y, z, NavBlockKind.SOLID, STONE);
                }
            }
        }
        builder.set(TARGET.x(), TARGET.y(), TARGET.z(), NavBlockKind.SOLID, STONE);
        builder.set(TARGET.x(), TARGET.y() + 1, TARGET.z(), NavBlockKind.AIR, null);
        builder.set(TARGET.x(), TARGET.y() + 2, TARGET.z(), NavBlockKind.AIR, null);
        return builder.build();
    }

    private static boolean isDirectlyAbove(NavPoint stand) {
        return stand.x() == TARGET.x()
                && stand.z() == TARGET.z()
                && stand.y() == TARGET.y() + 1;
    }

    private static void sealAllFaces(NavWorldSnapshot.Builder builder, GatherBlock target) {
        for (Direction direction : Direction.values()) {
            builder.set(
                    target.x() + direction.getStepX(),
                    target.y() + direction.getStepY(),
                    target.z() + direction.getStepZ(),
                    NavBlockKind.SOLID,
                    "minecraft:stone");
        }
    }

    private static NavWorldSnapshot voidTargetWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-4, 65, -4, 9, 9, 9);
        for (int y = 65; y <= 73; y++) {
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    builder.set(x, y, z, NavBlockKind.SOLID, "minecraft:stone");
                }
            }
        }
        builder.set(HIGH_TARGET.x(), HIGH_TARGET.y(), HIGH_TARGET.z(), NavBlockKind.LOG, LOG);
        for (Direction direction : Direction.values()) {
            builder.set(
                    HIGH_TARGET.x() + direction.getStepX(),
                    HIGH_TARGET.y() + direction.getStepY(),
                    HIGH_TARGET.z() + direction.getStepZ(),
                    NavBlockKind.AIR,
                    null);
        }
        return builder.build();
    }

    private static BlockReachResult plan(
            NavWorldSnapshot world,
            GatherBlock target,
            String expectedBlock,
            boolean unbreakable,
            double reach)
            throws ClientException {
        return BlockReachPlanner.plan(world, PLAYER, target, expectedBlock, reach, unbreakable);
    }
}
