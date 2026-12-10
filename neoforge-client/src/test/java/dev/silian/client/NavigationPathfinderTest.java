package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class NavigationPathfinderTest {
    @Test
    void findsCardinalPathOnFlatGround() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 3, NavTestWorld.GROUND, 0);
        assertTrue(result.success());
        // Smoothing collapses the straight open-ground run to start + goal.
        assertEquals(2, result.path().size());
        assertEquals(0, result.path().get(0).x());
        assertEquals(3, result.path().get(1).x());
        assertEquals(0, result.path().get(1).z());
        for (NavPathNode node : result.path()) {
            assertEquals(NavTestWorld.GROUND, node.y());
            assertEquals(0, node.z());
            assertFalse(node.jump());
        }
    }

    @Test
    void marksExactlyThePlusOneStepAsJump() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(2, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 2, NavTestWorld.GROUND + 1, 0);
        assertTrue(result.success());
        NavPathNode last = result.path().get(result.path().size() - 1);
        assertEquals(NavTestWorld.GROUND + 1, last.y());
        assertTrue(result.path().stream().anyMatch(NavPathNode::jump));
    }

    @Test
    void pathsIntoAOneBlockPickupHole() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        builder.set(5, NavTestWorld.GROUND - 1, 5, NavBlockKind.AIR, null);
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(
                world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 5, NavTestWorld.GROUND - 1, 5);
        assertTrue(result.success(), "a one-block hole floor must be a legal pickup goal");
        assertEquals(NavTestWorld.GROUND - 1, result.path().get(result.path().size() - 1).y());
    }

    @Test
    void allowsSafeTwoBlockDrop() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        for (int x = 1; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                builder.set(x, NavTestWorld.GROUND - 2, z, NavBlockKind.AIR, null);
                builder.set(x, NavTestWorld.GROUND - 1, z, NavBlockKind.AIR, null);
            }
        }
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 1, NavTestWorld.GROUND - 2, 0);
        assertTrue(result.success());
        assertEquals(
                NavTestWorld.GROUND - 2,
                result.path().get(result.path().size() - 1).y());
        assertFalse(result.path().stream().anyMatch(NavPathNode::jump));
    }

    @Test
    void allowsOneBlockDrop() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        for (int x = 1; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                builder.set(x, NavTestWorld.GROUND - 1, z, NavBlockKind.AIR, null);
            }
        }
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 1, NavTestWorld.GROUND - 1, 0);
        assertTrue(result.success());
        assertEquals(NavTestWorld.GROUND - 1, result.path().get(result.path().size() - 1).y());
        assertFalse(result.path().stream().anyMatch(NavPathNode::jump));
    }

    @Test
    void pathLongerThan128IsRejected() {
        NavWorldSnapshot world = NavTestWorld.flat(132);
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 130, NavTestWorld.GROUND, 0);
        assertFalse(result.success());
        assertEquals("no_path", result.state());
        assertEquals("path_too_long", result.error());
    }

    @Test
    void waterLavaAndWallsAreHardBlocks() {
        assertBlocked(NavBlockKind.WATER);
        assertBlocked(NavBlockKind.LAVA);
        assertBlocked(NavBlockKind.SOLID);
    }

    private static void assertBlocked(NavBlockKind kind) {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(7);
        for (int z = -7; z <= 7; z++) {
            builder.set(1, NavTestWorld.GROUND, z, kind, kind == NavBlockKind.SOLID ? "minecraft:stone" : null);
            builder.set(1, NavTestWorld.GROUND + 1, z, kind, null);
        }
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 3, NavTestWorld.GROUND, 0);
        assertFalse(result.success());
        assertEquals(
                kind == NavBlockKind.SOLID ? "no_path" : "dangerous_terrain", result.state());
    }

    @Test
    void diagonalGoalProducesDirectDiagonalLine() {
        NavWorldSnapshot world = NavTestWorld.flat(6);
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 2, NavTestWorld.GROUND, 2);
        assertTrue(result.success());
        // Open flat ground: the 45-degree line is walkable and gets smoothed.
        assertEquals(2, result.path().size());
        NavPathNode last = result.path().get(1);
        assertEquals(2, last.x());
        assertEquals(2, last.z());
        assertEquals(NavTestWorld.GROUND, last.y());
        assertFalse(last.jump());
    }

    @Test
    void unloadedGoalFailsClosed() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        builder.set(2, NavTestWorld.GROUND - 1, 0, NavBlockKind.UNLOADED, null);
        builder.set(2, NavTestWorld.GROUND, 0, NavBlockKind.UNLOADED, null);
        builder.set(2, NavTestWorld.GROUND + 1, 0, NavBlockKind.UNLOADED, null);
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 2, NavTestWorld.GROUND, 0);
        assertFalse(result.success());
        assertEquals("target_unreachable", result.state());
        assertEquals("goal_unloaded", result.error());
    }

    @Test
    void noPathAcrossClosedWall() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(7);
        for (int z = -7; z <= 7; z++) {
            builder.set(1, NavTestWorld.GROUND, z, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(1, NavTestWorld.GROUND + 1, z, NavBlockKind.SOLID, "minecraft:stone");
        }
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 3, NavTestWorld.GROUND, 0);
        assertFalse(result.success());
        assertEquals("no_path", result.state());
    }

    @Test
    void maxNodesIsBounded() {
        // The connected component must exceed the 20k node cap: a 110-radius
        // flat plane holds ~48k walkable cells and the sealed goal is unreachable.
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(110);
        int gx = 10;
        int gz = 10;
        builder.set(gx + 1, NavTestWorld.GROUND, gz, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(gx, NavTestWorld.GROUND, gz + 1, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(gx - 1, NavTestWorld.GROUND, gz, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(gx, NavTestWorld.GROUND, gz - 1, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(gx + 1, NavTestWorld.GROUND + 1, gz, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(gx, NavTestWorld.GROUND + 1, gz + 1, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(gx - 1, NavTestWorld.GROUND + 1, gz, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(gx, NavTestWorld.GROUND + 1, gz - 1, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, gx, NavTestWorld.GROUND, gz);
        assertFalse(result.success());
        assertEquals("no_path", result.state());
        assertEquals("max_nodes_exceeded", result.error());
        assertEquals(20_000, NavigationPathfinder.MAX_NODES);
    }

    @Test
    void safeSlabAndStairsStartsAreAllowed() {
        NavWorldSnapshot.Builder slab = NavTestWorld.flatBuilder(8);
        slab.set(0, NavTestWorld.GROUND, 0, NavBlockKind.OBSTACLE, "minecraft:stone_brick_slab");
        NavSnapshot slabSnapshot = NavTestWorld.snapshot(
                slab.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult slabResult = NavigationPathfinder.findPath(
                slabSnapshot, 2, NavTestWorld.GROUND, 0);
        assertTrue(slabResult.success());

        NavWorldSnapshot.Builder stairs = NavTestWorld.flatBuilder(8);
        stairs.set(0, NavTestWorld.GROUND, 0, NavBlockKind.OBSTACLE, "minecraft:stone_brick_stairs");
        NavSnapshot stairsSnapshot = NavTestWorld.snapshot(
                stairs.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        assertTrue(NavigationPathfinder.findPath(
                        stairsSnapshot, 2, NavTestWorld.GROUND, 0)
                .success());
    }

    @Test
    void leavesSolidAndLiquidsStillFailClosedAtStart() {
        NavWorldSnapshot.Builder leaves = NavTestWorld.flatBuilder(8);
        leaves.set(0, NavTestWorld.GROUND, 0, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        NavPathResult leafResult = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(leaves.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                2,
                NavTestWorld.GROUND,
                0);
        assertFalse(leafResult.success());
        assertEquals("start_not_standable", leafResult.error());

        NavWorldSnapshot.Builder solid = NavTestWorld.flatBuilder(8);
        solid.set(0, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavPathResult solidResult = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(solid.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                2,
                NavTestWorld.GROUND,
                0);
        assertFalse(solidResult.success());
        assertEquals("start_not_standable", solidResult.error());

        NavWorldSnapshot.Builder water = NavTestWorld.flatBuilder(8);
        water.set(0, NavTestWorld.GROUND, 0, NavBlockKind.WATER, null);
        NavPathResult waterResult = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(water.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                2,
                NavTestWorld.GROUND,
                0);
        assertFalse(waterResult.success());
        assertEquals("start_unsafe", waterResult.error());

        NavWorldSnapshot.Builder lava = NavTestWorld.flatBuilder(8);
        lava.set(0, NavTestWorld.GROUND, 0, NavBlockKind.LAVA, null);
        NavPathResult lavaResult = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(lava.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                2,
                NavTestWorld.GROUND,
                0);
        assertFalse(lavaResult.success());
        assertEquals("start_unsafe", lavaResult.error());
    }

    @Test
    void startOnEdgeWithAdjacentSolidSupportFindsPath() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(0, NavTestWorld.GROUND - 1, 0, NavBlockKind.AIR, null);
        NavWorldSnapshot world = builder.build();
        assertTrue(NavGeometry.hasStartSupport(world, 0, NavTestWorld.GROUND, 0));
        NavSnapshot snapshot = NavTestWorld.snapshot(
                world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 2, NavTestWorld.GROUND, 0);
        assertTrue(result.success());
        assertEquals(NavTestWorld.GROUND, result.path().get(0).y());
        assertEquals(0, result.path().get(0).x());
        assertEquals(0, result.path().get(0).z());
    }

    @Test
    void startOnEdgeWithDiagonalSolidSupportFindsPath() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                builder.set(dx, NavTestWorld.GROUND - 1, dz, NavBlockKind.AIR, null);
            }
        }
        builder.set(1, NavTestWorld.GROUND - 1, 1, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();
        assertTrue(NavGeometry.hasStartSupport(world, 0, NavTestWorld.GROUND, 0));
        NavSnapshot snapshot = NavTestWorld.snapshot(
                world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        // The diagonal block is the only support; the cleared layer below is
        // itself standable on the ground one block further down, so the start
        // can still produce a real path.
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 1, NavTestWorld.GROUND - 1, 0);
        assertTrue(result.success());
        NavPathNode last = result.path().get(result.path().size() - 1);
        assertEquals(1, last.x());
        assertEquals(NavTestWorld.GROUND - 1, last.y());
        assertEquals(0, last.z());
    }

    @Test
    void startOnEdgeWithAdjacentObstacleSupportFindsPath() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                builder.set(dx, NavTestWorld.GROUND - 1, dz, NavBlockKind.AIR, null);
            }
        }
        builder.set(
                1,
                NavTestWorld.GROUND - 1,
                0,
                NavBlockKind.OBSTACLE,
                "minecraft:stone_brick_stairs");
        NavWorldSnapshot world = builder.build();
        assertTrue(NavGeometry.hasStartSupport(world, 0, NavTestWorld.GROUND, 0));
        // Start-only tolerance: the obstacle never becomes mid-path ground.
        assertFalse(NavGeometry.isStandable(world, 1, NavTestWorld.GROUND, 0));
        NavSnapshot snapshot = NavTestWorld.snapshot(
                world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 0, NavTestWorld.GROUND - 1, 0);
        assertTrue(result.success());
        assertEquals(
                NavTestWorld.GROUND - 1,
                result.path().get(result.path().size() - 1).y());
    }

    @Test
    void onlyLeavesUnderFootDoNotSupportStart() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                builder.set(
                        dx,
                        NavTestWorld.GROUND - 1,
                        dz,
                        NavBlockKind.LEAVES,
                        "minecraft:oak_leaves");
            }
        }
        NavWorldSnapshot world = builder.build();
        assertFalse(NavGeometry.hasStartSupport(world, 0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(
                        world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                2,
                NavTestWorld.GROUND,
                0);
        assertFalse(result.success());
        assertEquals("start_not_standable", result.error());
    }

    @Test
    void liquidUnderFootNeighboursDoNotSupportStart() {
        assertLiquidUnderFootRejected(NavBlockKind.WATER);
        assertLiquidUnderFootRejected(NavBlockKind.LAVA);
    }

    private static void assertLiquidUnderFootRejected(NavBlockKind kind) {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                builder.set(dx, NavTestWorld.GROUND - 1, dz, NavBlockKind.AIR, null);
            }
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx != 0 || dz != 0) {
                    builder.set(dx, NavTestWorld.GROUND - 1, dz, kind, null);
                }
            }
        }
        NavWorldSnapshot world = builder.build();
        assertFalse(NavGeometry.hasStartSupport(world, 0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(
                        world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                2,
                NavTestWorld.GROUND,
                0);
        assertFalse(result.success());
        assertTrue(
                "start_not_standable".equals(result.error())
                        || "start_unsafe".equals(result.error()),
                "unexpected error: " + result.error());
    }

    @Test
    void startWithoutSupportOrAirborneIsRejected() {
        NavWorldSnapshot.Builder noSupport = NavTestWorld.flatBuilder(8);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                noSupport.set(dx, NavTestWorld.GROUND - 1, dz, NavBlockKind.AIR, null);
            }
        }
        NavPathResult result = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(
                        noSupport.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                2,
                NavTestWorld.GROUND,
                0);
        assertFalse(result.success());
        assertEquals("start_not_standable", result.error());

        NavPlayerState airborne = new NavPlayerState(
                0.5, NavTestWorld.GROUND, 0.5, 0.0F, 0.0F, false, 0, NavTestWorld.GROUND, 0);
        NavPathResult airborneResult = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(NavTestWorld.flat(8), airborne),
                2,
                NavTestWorld.GROUND,
                0);
        assertFalse(airborneResult.success());
        assertEquals("start_not_standable", airborneResult.error());
    }

    @Test
    void intermediateSlabIsNotTreatedAsFullGround() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, NavTestWorld.GROUND, 0, NavBlockKind.OBSTACLE, "minecraft:stone_brick_slab");
        NavPathResult result = NavigationPathfinder.findPath(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                2,
                NavTestWorld.GROUND,
                0);
        assertTrue(result.success());
        assertFalse(result.path().stream().anyMatch(node -> node.x() == 1
                && node.y() == NavTestWorld.GROUND
                && node.z() == 0));
    }

    @Test
    void dangerousStartIsReported() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        builder.set(0, NavTestWorld.GROUND, 0, NavBlockKind.WATER, null);
        NavWorldSnapshot world = builder.build();
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        NavPathResult result = NavigationPathfinder.findPath(
                snapshot, 2, NavTestWorld.GROUND, 0);
        assertFalse(result.success());
        assertEquals("dangerous_terrain", result.state());
    }
}
