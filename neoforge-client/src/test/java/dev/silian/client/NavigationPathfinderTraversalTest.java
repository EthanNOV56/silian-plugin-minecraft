package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Behaviour tests for the A* core: diagonals, corner cutting, drops, gap jumps,
 * hazards, smoothing, determinism and bounded search.
 */
final class NavigationPathfinderTraversalTest {
    private static final int G = NavTestWorld.GROUND;

    @Test
    void diagonalStepIsTheOnlyRouteAcrossHoleDiagonal() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        // Orthogonal neighbours of the diagonal platforms are deep bottomless
        // holes: no cardinal step, drop or jump can use them.
        for (int[] hole : new int[][] {{1, 0}, {0, 1}, {2, 1}, {1, 2}}) {
            for (int y = G - 3; y < G; y++) {
                builder.set(hole[0], y, hole[1], NavBlockKind.AIR, null);
            }
        }
        NavWorldSnapshot world = builder.build();
        assertFalse(NavGeometry.isStandable(world, 1, G, 0));
        assertFalse(NavGeometry.isStandable(world, 0, G, 1));

        NavPathResult result = path(world, 0, G, 0, 2, G, 2);
        assertTrue(result.success());
        assertEquals(2, result.path().size());
        assertEquals(2, result.path().get(1).x());
        assertEquals(2, result.path().get(1).z());
        assertEquals(G, result.path().get(1).y());
    }

    @Test
    void diagonalMovementIsRejectedWhenOneOrthogonalIsBlocked() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, G, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();

        NavPathResult result = path(world, 0, G, 0, 1, G, 1);
        assertTrue(result.success());
        // No corner cut: the only route is (0,0) -> (0,1) -> (1,1).
        assertEquals(3, result.path().size());
        assertFalse(NavigationPathfinder.canWalkDirect(
                world,
                List.of(node(0, G, 0), node(1, G, 1)),
                0,
                1));
    }

    @Test
    void diagonalMovementIsRejectedWhenBothOrthogonalsAreBlocked() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, G, 0, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(0, G, 1, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();
        assertFalse(NavigationPathfinder.canWalkDirect(
                world,
                List.of(node(0, G, 0), node(1, G, 1)),
                0,
                1));
        NavPathResult result = path(world, 0, G, 0, 1, G, 1);
        assertTrue(result.success());
        assertTrue(result.path().size() > 2, "corner cut must not short-circuit the detour");
    }

    @Test
    void allowsSafeThreeBlockDrop() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8, G - 5, 14);
        for (int x = 1; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = G - 3; y < G; y++) {
                    builder.set(x, y, z, NavBlockKind.AIR, null);
                }
            }
        }
        NavWorldSnapshot world = builder.build();
        assertTrue(NavigationPathfinder.isSafeLanding(world, 1, G - 3, 0));

        NavPathResult result = path(world, 0, G, 0, 2, G - 3, 0);
        assertTrue(result.success());
        assertEquals(G - 3, result.path().get(result.path().size() - 1).y());
        assertFalse(result.path().stream().anyMatch(NavPathNode::jump));
    }

    @Test
    void refusesFourBlockDrop() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8, G - 6, 15);
        for (int x = 1; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = G - 4; y < G; y++) {
                    builder.set(x, y, z, NavBlockKind.AIR, null);
                }
            }
        }
        NavWorldSnapshot world = builder.build();
        assertTrue(NavigationPathfinder.isSafeLanding(world, 1, G - 4, 0));

        NavPathResult result = path(world, 0, G, 0, 2, G - 4, 0);
        assertFalse(result.success());
        assertEquals("no_path", result.state());
    }

    @Test
    void dropCannotPassThroughASolidFloor() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8, G - 5, 14);
        builder.set(1, G - 1, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();
        assertFalse(NavigationPathfinder.isDropPathClear(world, 1, G, G - 3, 0));
        assertTrue(NavigationPathfinder.isDropPathClear(world, 1, G, G - 2, 0));
    }

    @Test
    void safeLandingRejectsHazardsAndUnloadedCells() {
        NavBlockKind[] blocked = {
            NavBlockKind.WATER,
            NavBlockKind.LAVA,
            NavBlockKind.FIRE,
            NavBlockKind.CACTUS,
            NavBlockKind.POWDER_SNOW,
            NavBlockKind.UNLOADED
        };
        for (NavBlockKind kind : blocked) {
            NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(4);
            builder.set(2, G, 0, kind, null);
            assertFalse(
                    NavigationPathfinder.isSafeLanding(builder.build(), 2, G, 0),
                    "foot " + kind);
        }

        NavWorldSnapshot.Builder head = NavTestWorld.flatBuilder(4);
        head.set(2, G + 1, 0, NavBlockKind.WATER, null);
        assertFalse(NavigationPathfinder.isSafeLanding(head.build(), 2, G, 0));

        NavWorldSnapshot.Builder ground = NavTestWorld.flatBuilder(4);
        ground.set(2, G - 1, 0, NavBlockKind.LAVA, null);
        assertFalse(NavigationPathfinder.isSafeLanding(ground.build(), 2, G, 0));

        assertTrue(NavigationPathfinder.isSafeLanding(NavTestWorld.flat(4), 2, G, 0));
        assertFalse(NavigationPathfinder.isSafeLanding(NavTestWorld.flat(4), 99, G, 0));
    }

    @Test
    void twoBlockGapJumpIsUsedWhenEnabled() {
        NavWorldSnapshot world = gapWorld(8, 2);
        NavPathResult result = pathWithGapJumps(world, 0, G, 0, 4, G, 0);
        assertTrue(result.success());
        assertEquals(3, result.path().size());
        NavPathNode landing = result.path().get(1);
        assertEquals(3, landing.x());
        assertEquals(G, landing.y());
        assertTrue(landing.jump());
        assertEquals(4, result.path().get(2).x());
    }

    @Test
    void threeBlockGapJumpIsUsedWhenEnabled() {
        NavWorldSnapshot world = gapWorld(8, 3);
        NavPathResult result = pathWithGapJumps(world, 0, G, 0, 5, G, 0);
        assertTrue(result.success());
        assertEquals(3, result.path().size());
        NavPathNode landing = result.path().get(1);
        assertEquals(4, landing.x());
        assertEquals(G, landing.y());
        assertTrue(landing.jump());
        assertEquals(5, result.path().get(2).x());
    }

    @Test
    void fourBlockGapIsRejected() {
        NavWorldSnapshot world = gapWorld(8, 4);
        NavPathResult result = pathWithGapJumps(world, 0, G, 0, 6, G, 0);
        assertFalse(result.success());
        assertEquals("no_path", result.state());
    }

    @Test
    void defaultFindPathUsesOneCellGapButNotTwo() {
        assertTrue(NavigationPathfinder.ENABLE_GAP_JUMPS);
        NavWorldSnapshot oneCell = gapWorld(8, 1);
        NavPathResult oneCellPath = path(oneCell, 0, G, 0, 2, G, 0);
        assertTrue(oneCellPath.success());
        assertTrue(oneCellPath.path().stream().anyMatch(NavPathNode::jump));

        NavWorldSnapshot twoCells = gapWorld(8, 2);
        // Production max gap is one empty cell; a two-cell hole has no route.
        NavPathResult gated = path(twoCells, 0, G, 0, 3, G, 0);
        assertFalse(gated.success());
        assertEquals("no_path", gated.state());
        NavPathResult enabled = pathWithGapJumps(twoCells, 0, G, 0, 3, G, 0);
        assertTrue(enabled.success());
        assertTrue(enabled.path().stream().anyMatch(NavPathNode::jump));
    }

    @Test
    void gapJumpRequiresHeadroom() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        carveGap(builder, 8, 1, 2);
        for (int z = -8; z <= 8; z++) {
            builder.set(2, G + 2, z, NavBlockKind.SOLID, "minecraft:stone");
        }
        NavWorldSnapshot world = builder.build();
        assertFalse(NavigationPathfinder.canGapJump(world, 0, G, 0, 1, 0, 3));
        NavPathResult result = pathWithGapJumps(world, 0, G, 0, 4, G, 0);
        assertFalse(result.success());
    }

    @Test
    void gapJumpPredicateRequiresSafeClearGapAndLanding() {
        NavWorldSnapshot open = gapWorld(6, 2);
        assertTrue(NavigationPathfinder.canGapJump(open, 0, G, 0, 1, 0, 3));
        assertTrue(NavigationPathfinder.canGapJump(open, 0, G, 0, 1, 0, 4));
        assertFalse(NavigationPathfinder.canGapJump(open, 0, G, 0, 1, 0, 5));

        NavWorldSnapshot oneGap = gapWorld(6, 1);
        assertTrue(NavigationPathfinder.canGapJump(oneGap, 0, G, 0, 1, 0, 2));

        NavWorldSnapshot.Builder waterGap = NavTestWorld.flatBuilder(6);
        carveGap(waterGap, 6, 1, 2);
        waterGap.set(2, G, 0, NavBlockKind.WATER, null);
        assertFalse(NavigationPathfinder.canGapJump(waterGap.build(), 0, G, 0, 1, 0, 3));

        NavWorldSnapshot.Builder unloadedGap = NavTestWorld.flatBuilder(6);
        carveGap(unloadedGap, 6, 1, 2);
        unloadedGap.set(1, G, 0, NavBlockKind.UNLOADED, null);
        assertFalse(NavigationPathfinder.canGapJump(
                unloadedGap.build(), 0, G, 0, 1, 0, 3));

        NavWorldSnapshot.Builder ceiling = NavTestWorld.flatBuilder(6);
        carveGap(ceiling, 6, 1, 2);
        ceiling.set(1, G + 2, 0, NavBlockKind.SOLID, "minecraft:stone");
        assertFalse(NavigationPathfinder.canGapJump(ceiling.build(), 0, G, 0, 1, 0, 3));

        NavWorldSnapshot.Builder waterLanding = NavTestWorld.flatBuilder(6);
        carveGap(waterLanding, 6, 1, 2);
        waterLanding.set(3, G, 0, NavBlockKind.WATER, null);
        assertFalse(NavigationPathfinder.canGapJump(
                waterLanding.build(), 0, G, 0, 1, 0, 3));

        NavWorldSnapshot.Builder unloadedLanding = NavTestWorld.flatBuilder(6);
        carveGap(unloadedLanding, 6, 1, 2);
        unloadedLanding.set(3, G, 0, NavBlockKind.UNLOADED, null);
        assertFalse(NavigationPathfinder.canGapJump(
                unloadedLanding.build(), 0, G, 0, 1, 0, 3));
    }

    @Test
    void unloadedWallBlocksPath() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(7);
        for (int z = -7; z <= 7; z++) {
            builder.set(2, G, z, NavBlockKind.UNLOADED, null);
            builder.set(2, G + 1, z, NavBlockKind.UNLOADED, null);
        }
        NavWorldSnapshot world = builder.build();
        NavPathResult result = path(world, 0, G, 0, 4, G, 0);
        assertFalse(result.success());
        assertEquals("no_path", result.state());
    }

    @Test
    void findsDetourThroughMazeDoorway() {
        NavWorldSnapshot world = mazeWorld();
        NavPathResult result = path(world, 0, G, 0, 4, G, 0);
        assertTrue(result.success());
        assertEquals(4, result.path().get(result.path().size() - 1).x());
        assertTrue(result.path().size() >= 3);
        for (NavPathNode node : result.path()) {
            assertTrue(
                    NavGeometry.isStandable(world, node.x(), node.y(), node.z()),
                    "path node not standable: " + node);
        }
        for (int i = 1; i < result.path().size(); i++) {
            assertTrue(
                    NavigationPathfinder.canWalkDirect(world, result.path(), i - 1, i),
                    "smoothed segment is not directly walkable");
        }
        // The crossing segment must pass through the open doorway; the direct
        // walkability check above is what proves it did not cut the wall.
        boolean crossed = false;
        for (int i = 1; i < result.path().size(); i++) {
            if (result.path().get(i - 1).x() < 2 && result.path().get(i).x() > 2) {
                crossed = true;
            }
        }
        assertTrue(crossed, "path must cross the wall through the doorway");
    }

    @Test
    void smoothingDoesNotExceedFollowerOffPathBudget() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        List<NavPathNode> raw = new java.util.ArrayList<>();
        for (int z = 0; z <= 6; z++) {
            raw.add(node(0, G, z));
        }
        List<NavPathNode> smoothed = NavigationPathfinder.smoothPath(world, raw);
        assertTrue(smoothed.size() > 1, "long straight run must not collapse into one far waypoint");
        for (int i = 1; i < smoothed.size(); i++) {
            NavPathNode a = smoothed.get(i - 1);
            NavPathNode b = smoothed.get(i);
            int span = Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z()));
            assertTrue(span <= NavigationPathfinder.SMOOTH_MAX_STEPS, "segment span=" + span);
        }
    }

    @Test
    void smoothingCollapsesRedundantLevelWaypoints() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        List<NavPathNode> raw = List.of(
                node(0, G, 0),
                node(0, G, 1),
                node(1, G, 1),
                node(2, G, 1),
                node(2, G, 2));
        List<NavPathNode> smoothed = NavigationPathfinder.smoothPath(world, raw);
        assertEquals(List.of(node(0, G, 0), node(2, G, 2)), smoothed);
    }

    @Test
    void smoothingDoesNotCutThroughWalls() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, G, 1, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();
        List<NavPathNode> raw = List.of(
                node(0, G, 0),
                node(0, G, 1),
                node(0, G, 2),
                node(1, G, 2),
                node(2, G, 2));
        assertFalse(NavigationPathfinder.canWalkDirect(world, raw, 0, 4));
        List<NavPathNode> smoothed = NavigationPathfinder.smoothPath(world, raw);
        assertEquals(List.of(node(0, G, 0), node(0, G, 2), node(2, G, 2)), smoothed);
        for (int i = 1; i < smoothed.size(); i++) {
            assertTrue(NavigationPathfinder.canWalkDirect(world, smoothed, i - 1, i));
        }
    }

    @Test
    void smoothingDoesNotCrossHazardsUnloadedOrGaps() {
        List<NavPathNode> direct = List.of(node(0, G, 0), node(2, G, 2));
        NavWorldSnapshot.Builder water = NavTestWorld.flatBuilder(6);
        water.set(1, G, 1, NavBlockKind.WATER, null);
        assertFalse(NavigationPathfinder.canWalkDirect(water.build(), direct, 0, 1));

        NavWorldSnapshot.Builder unloaded = NavTestWorld.flatBuilder(6);
        unloaded.set(1, G, 1, NavBlockKind.UNLOADED, null);
        assertFalse(NavigationPathfinder.canWalkDirect(unloaded.build(), direct, 0, 1));

        NavWorldSnapshot.Builder wall = NavTestWorld.flatBuilder(6);
        wall.set(1, G, 1, NavBlockKind.SOLID, "minecraft:stone");
        assertFalse(NavigationPathfinder.canWalkDirect(wall.build(), direct, 0, 1));

        NavWorldSnapshot.Builder gap = NavTestWorld.flatBuilder(6);
        gap.set(1, G - 1, 1, NavBlockKind.AIR, null);
        assertFalse(NavigationPathfinder.canWalkDirect(gap.build(), direct, 0, 1));
    }

    @Test
    void smoothingNeverSkipsJumpFlags() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        List<NavPathNode> raw = List.of(
                node(0, G, 0),
                jumpNode(1, G, 0),
                node(2, G, 0));
        assertEquals(raw, NavigationPathfinder.smoothPath(world, raw));
    }

    @Test
    void smoothingNeverMergesAcrossLevelChanges() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        List<NavPathNode> raw = List.of(
                node(0, G, 0),
                node(0, G - 1, 0),
                node(0, G - 2, 0));
        assertEquals(raw, NavigationPathfinder.smoothPath(world, raw));
    }

    @Test
    void heuristicIsA3dOctileDistance() {
        assertEquals(3.0, NavigationPathfinder.heuristic(0, G, 0, 3, G, 0), 1.0e-9);
        assertEquals(
                3.0 * Math.sqrt(2.0),
                NavigationPathfinder.heuristic(0, G, 0, 3, G, 3),
                1.0e-9);
        assertEquals(0.9, NavigationPathfinder.heuristic(0, G, 0, 0, G - 3, 0), 1.0e-9);
        assertEquals(
                NavigationPathfinder.heuristic(0, G, 0, 3, G, 3),
                NavigationPathfinder.heuristic(3, G, 3, 0, G, 0),
                0.0);
    }

    @Test
    void startEqualsGoalReturnsSingleNode() {
        NavWorldSnapshot world = NavTestWorld.flat(4);
        NavPathResult result = path(world, 0, G, 0, 0, G, 0);
        assertTrue(result.success());
        assertEquals(1, result.path().size());
        assertEquals(node(0, G, 0), result.path().get(0));
        assertFalse(result.path().get(0).jump());
    }

    @Test
    void outOfBoundsStartAndGoalFailClosed() {
        NavWorldSnapshot world = NavTestWorld.flat(4);
        NavPathResult startOutside = path(world, 99, G, 0, 0, G, 0);
        assertFalse(startOutside.success());
        assertEquals("no_path", startOutside.state());
        assertEquals("start_unloaded", startOutside.error());

        NavPathResult goalOutside = path(world, 0, G, 0, 99, G, 0);
        assertFalse(goalOutside.success());
        assertEquals("target_unreachable", goalOutside.state());
        assertEquals("goal_unloaded", goalOutside.error());
    }

    @Test
    void pathIsDeterministicAcrossRunsAndRebuiltSnapshots() {
        NavWorldSnapshot world = mazeWorld();
        NavPathResult first = path(world, 0, G, 0, 4, G, 0);
        NavPathResult second = path(world, 0, G, 0, 4, G, 0);
        assertTrue(first.success());
        assertEquals(first.path(), second.path());

        NavWorldSnapshot rebuilt = mazeWorld();
        NavPathResult third = path(rebuilt, 0, G, 0, 4, G, 0);
        assertEquals(first.path(), third.path());
    }

    @Test
    void boundedSearchOnLargeOpenWorldFinishes() {
        NavWorldSnapshot world = NavTestWorld.flat(80);
        NavSnapshot snapshot = NavTestWorld.snapshot(world, NavTestWorld.player(0, G, 0));
        assertTimeout(Duration.ofSeconds(10), () -> {
            NavPathResult result = NavigationPathfinder.findPath(snapshot, 70, G, 70);
            assertTrue(result.success());
            assertEquals(70, result.path().get(result.path().size() - 1).x());
            assertEquals(70, result.path().get(result.path().size() - 1).z());
        });
    }

    private static NavPathResult path(
            NavWorldSnapshot world, int startX, int startY, int startZ, int goalX, int goalY, int goalZ) {
        return NavigationPathfinder.findPath(
                NavTestWorld.snapshot(world, NavTestWorld.player(startX, startY, startZ)),
                goalX,
                goalY,
                goalZ);
    }

    /** Opt-in gap edges for the follower-not-ready gate regression coverage. */
    private static NavPathResult pathWithGapJumps(
            NavWorldSnapshot world, int startX, int startY, int startZ, int goalX, int goalY, int goalZ) {
        return NavigationPathfinder.findPath(
                NavTestWorld.snapshot(world, NavTestWorld.player(startX, startY, startZ)),
                goalX,
                goalY,
                goalZ,
                true);
    }

    private static NavPathNode node(int x, int y, int z) {
        return new NavPathNode(x, y, z, false);
    }

    private static NavPathNode jumpNode(int x, int y, int z) {
        return new NavPathNode(x, y, z, true);
    }

    private static NavWorldSnapshot gapWorld(int radius, int gapLength) {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(radius);
        carveGap(builder, radius, 1, gapLength);
        return builder.build();
    }

    private static void carveGap(
            NavWorldSnapshot.Builder builder, int radius, int fromX, int toX) {
        for (int x = fromX; x <= toX; x++) {
            for (int z = -radius; z <= radius; z++) {
                for (int y = G - 3; y < G; y++) {
                    builder.set(x, y, z, NavBlockKind.AIR, null);
                }
            }
        }
    }

    private static NavWorldSnapshot mazeWorld() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        for (int z = -8; z <= 8; z++) {
            if (z == 3) {
                continue;
            }
            builder.set(2, G, z, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(2, G + 1, z, NavBlockKind.SOLID, "minecraft:stone");
        }
        return builder.build();
    }
}
