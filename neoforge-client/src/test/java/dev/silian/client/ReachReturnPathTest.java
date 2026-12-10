package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class ReachReturnPathTest {
    private static final String LOG = "minecraft:acacia_log";
    private static final String STONE = "minecraft:stone";
    private static final NavPlayerState LEFT_PLAYER = NavTestWorld.player(-2, 64, 0);

    @Test
    void virtualRemovalOpensTheWallPlugForTheReturnSearch() {
        NavWorldSnapshot original = wallWorld(true, true);
        NavBlockView virtual = ReachReturnPath.withoutTarget(original, new GatherBlock(0, 64, 0));

        // The captured world stays untouched; only the copy loses the target.
        assertEquals(NavBlockKind.LOG, original.kindAt(0, 64, 0));
        assertEquals(NavBlockKind.AIR, virtual.kindAt(0, 64, 0));
        assertTrue(NavGeometry.isStandable(virtual, 0, 64, 0));

        ReachReturnPath.Result result = ReachReturnPath.search(virtual, LEFT_PLAYER);
        assertFalse(result.truncated());
        assertTrue(result.reachable(new NavPoint(0, 64, 0)));
        assertEquals(2, result.pathLength(new NavPoint(0, 64, 0)));
        assertTrue(result.reachable(new NavPoint(2, 64, 0)));
        assertEquals(4, result.pathLength(new NavPoint(2, 64, 0)));
    }

    @Test
    void wallWithoutAPlugSeparatesPlayerFromTheFarSide() {
        NavWorldSnapshot original = wallWorld(false, false);
        NavBlockView virtual = ReachReturnPath.withoutTarget(original, new GatherBlock(3, 64, 0));

        ReachReturnPath.Result result = ReachReturnPath.search(virtual, LEFT_PLAYER);
        assertFalse(result.truncated());
        assertTrue(result.reachable(new NavPoint(-1, 64, 0)));
        assertFalse(result.reachable(new NavPoint(1, 64, 0)));
        assertFalse(result.reachable(new NavPoint(2, 64, 0)));
        assertFalse(result.reachable(new NavPoint(3, 64, 0)));
    }

    @Test
    void openedGroundHoleCanBeLeftWithTheOneBlockJump() {
        // Flat ground with a ground-layer target at (0,63,0). Virtual removal
        // opens a one-cell hole below the surface; the surface can descend
        // into it, and a player in the hole can jump back up one block. This
        // exercises the ascending edge that reach's return check relies on.
        NavWorldSnapshot original = NavTestWorld.flatBuilder(4)
                .set(0, 63, 0, NavBlockKind.LOG, LOG)
                .build();
        NavBlockView virtual = ReachReturnPath.withoutTarget(original, new GatherBlock(0, 63, 0));

        ReachReturnPath.Result fromSurface =
                ReachReturnPath.search(virtual, NavTestWorld.player(2, 64, 0));
        assertFalse(fromSurface.truncated());
        assertTrue(fromSurface.reachable(new NavPoint(0, 63, 0)));
        assertEquals(2, fromSurface.pathLength(new NavPoint(0, 63, 0)));

        ReachReturnPath.Result fromHole =
                ReachReturnPath.search(virtual, NavTestWorld.player(0, 63, 0));
        assertFalse(fromHole.truncated());
        assertTrue(fromHole.reachable(new NavPoint(1, 64, 0)));
        assertEquals(1, fromHole.pathLength(new NavPoint(1, 64, 0)));
    }

    @Test
    void lavaTrenchIsNeverCrossed() {
        NavWorldSnapshot world = lavaTrenchWorld();
        NavBlockView virtual = ReachReturnPath.withoutTarget(world, new GatherBlock(3, 64, 0));

        ReachReturnPath.Result result = ReachReturnPath.search(virtual, LEFT_PLAYER);
        assertFalse(result.truncated());
        assertFalse(result.reachable(new NavPoint(-1, 64, 0)));
        assertFalse(result.reachable(new NavPoint(1, 64, 0)));
        assertFalse(result.reachable(new NavPoint(3, 64, 0)));
    }

    @Test
    void nodeCapStopsTheSearchAndMarksItTruncated() {
        NavWorldSnapshot world = corridorWorld(7);
        NavPlayerState player = NavTestWorld.player(0, 61, 2);

        ReachReturnPath.Result complete = ReachReturnPath.search(world, player, 15);
        assertEquals(15, complete.distances().size());
        assertFalse(complete.truncated());

        ReachReturnPath.Result capped = ReachReturnPath.search(world, player, 5);
        assertEquals(5, capped.distances().size());
        assertTrue(capped.truncated());
        assertFalse(capped.reachable(new NavPoint(0, 61, 5)));
    }

    @Test
    void unsafeStartYieldsNoReachableStands() {
        NavWorldSnapshot air = NavWorldSnapshot.builder(-1, 64, -1, 3, 3, 3).build();

        ReachReturnPath.Result result = ReachReturnPath.search(air, NavTestWorld.player(0, 64, 0));
        assertTrue(result.distances().isEmpty());
        assertFalse(result.truncated());
        assertFalse(result.reachable(new NavPoint(0, 64, 0)));
    }

    /**
     * Solid ground at y=63, a solid wall at x=0 from y=64..68, and air on
     * both sides. When {@code plug} is true the wall has a target block at
     * (0,64,0); when {@code targetAtWall} is false a target sits on the far
     * side instead. The input world is never mutated by the search.
     */
    private static NavWorldSnapshot wallWorld(boolean targetAtWall, boolean plug) {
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
        if (plug) {
            builder.set(0, 64, 0, NavBlockKind.LOG, LOG);
            // A removed foot-level target only opens a usable passage when the
            // head cell above it is already air.
            builder.set(0, 65, 0, NavBlockKind.AIR, null);
        }
        if (!targetAtWall) {
            builder.set(3, 64, 0, NavBlockKind.LOG, LOG);
        }
        return builder.build();
    }

    private static NavWorldSnapshot lavaTrenchWorld() {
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
                    builder.set(x, y, z, NavBlockKind.AIR, null);
                }
            }
        }
        for (int z = -3; z <= 3; z++) {
            builder.set(0, 64, z, NavBlockKind.LAVA, "minecraft:lava");
        }
        builder.set(3, 64, 0, NavBlockKind.LOG, LOG);
        return builder.build();
    }

    private static NavWorldSnapshot corridorWorld(int length) {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-2, 60, 0, 5, 3, length);
        for (int z = 0; z < length; z++) {
            for (int x = -2; x <= 2; x++) {
                builder.set(x, 60, z, NavBlockKind.SOLID, STONE);
                builder.set(x, 61, z, NavBlockKind.AIR, null);
                builder.set(x, 62, z, NavBlockKind.AIR, null);
            }
        }
        return builder.build();
    }
}
