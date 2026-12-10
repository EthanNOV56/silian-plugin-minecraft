package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavGoalBlock;
import dev.silian.client.nav.NavResult;
import dev.silian.client.nav.NavSettings;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class StandFinderTest {
    private static final int GROUND = NavTestWorld.GROUND;

    @Test
    void findsTheNearestOriginalWorldStandForANearbyPoint() {
        NavWorldSnapshot world = NavTestWorld.flat(16);
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);

        StandView atPoint = StandFinder.plan(
                world, player, new StatusQuery.Stand(2, GROUND, 2, 2, false));
        assertNull(atPoint.error());
        assertNotNull(atPoint.stand());
        assertEquals(new NavPoint(2, GROUND, 2), atPoint.stand());
        assertEquals(0.0, atPoint.distance(), 1.0E-9);
        assertNull(atPoint.returnable(), "check_return defaults off");
        assertNull(atPoint.pathLength());
        assertFalse(atPoint.truncated());

        // A solid requested cell cannot be a foot position; the nearest
        // standable neighbour (coordinate tie-break) is returned instead.
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        builder.set(5, GROUND, 5, NavBlockKind.SOLID, "minecraft:stone");
        StandView besideBlock = StandFinder.plan(
                builder.build(), player, new StatusQuery.Stand(5, GROUND, 5, 2, false));
        assertEquals(new NavPoint(4, GROUND, 5), besideBlock.stand());
        assertEquals(1.0, besideBlock.distance(), 1.0E-9);
    }

    @Test
    void returnsNoStandWithoutFabricatingCoordinates() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        // Water covers every cell within distance 1 of the point, so no safe
        // stand exists and no coordinate may be invented.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx != 0 || dz != 0) {
                    builder.set(dx, GROUND, dz, NavBlockKind.WATER, "minecraft:water");
                }
            }
        }
        builder.set(0, GROUND, 0, NavBlockKind.WATER, "minecraft:water");
        NavWorldSnapshot world = builder.build();

        StandView view = StandFinder.plan(
                world, NavTestWorld.player(0, GROUND, 6), new StatusQuery.Stand(0, GROUND, 0, 1, false));
        assertEquals(StandView.NO_STAND, view.error());
        assertNull(view.stand());
        assertNull(view.distance());
        assertNull(view.returnable());
        assertNull(view.pathLength());
        assertFalse(view.truncated());
    }

    @Test
    void unloadedPointOrOverlongSnapshotIsOutOfRange() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);

        // The point is inside the bounded box but outside the captured world.
        StandView unloaded = StandFinder.plan(
                world, player, new StatusQuery.Stand(40, GROUND, 0, 6, false));
        assertEquals(StandView.OUT_OF_RANGE, unloaded.error());
        assertNull(unloaded.stand());
        assertNull(unloaded.distance());

        // check_return unions the player foot into the snapshot; a point far
        // enough away exceeds the per-axis bound instead of scanning it.
        assertNull(StandFinder.searchBox(
                player, new StatusQuery.Stand(60, GROUND, 0, 6, true)));
        assertNotNull(StandFinder.searchBox(
                player, new StatusQuery.Stand(60, GROUND, 0, 6, false)));
    }

    @Test
    void checkReturnUsesTheUnmodifiedWorldAndReportsThePath() {
        NavWorldSnapshot world = NavTestWorld.flat(16);
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);

        StandView checked = StandFinder.plan(
                world, player, new StatusQuery.Stand(3, GROUND, 1, 2, true));
        assertEquals(new NavPoint(3, GROUND, 1), checked.stand());
        assertEquals(Boolean.TRUE, checked.returnable());
        assertEquals(4, checked.pathLength());
        assertFalse(checked.truncated());

        StandView unchecked = StandFinder.plan(
                world, player, new StatusQuery.Stand(3, GROUND, 1, 2, false));
        assertNull(unchecked.returnable());
        assertNull(unchecked.pathLength());
    }

    @Test
    void checkReturnUsesNavV2DiagonalThatTheFourNeighbourGraphCannotExpress() {
        NavWorldSnapshot.Builder builder =
                NavTestWorld.flatBuilder(8, GROUND - 6, 16);
        // Two one-wide four-deep shafts make (1,0) and (0,1) unstandable at
        // every y the old 4-neighbour graph can enter (GROUND-1..GROUND+1),
        // while keeping both corner columns passable at foot/head height.
        for (int y = GROUND - 1; y >= GROUND - 4; y--) {
            builder.set(1, y, 0, NavBlockKind.AIR, null);
            builder.set(0, y, 1, NavBlockKind.AIR, null);
        }
        // Seal the other two cardinal sides of (1,1): the only remaining
        // entrance to the stand is the nav-v2 diagonal from (0,0).
        for (int y = GROUND; y <= GROUND + 1; y++) {
            builder.set(2, y, 1, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(1, y, 2, NavBlockKind.SOLID, "minecraft:stone");
        }
        NavWorldSnapshot world = builder.build();
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);
        NavPoint stand = new NavPoint(1, GROUND, 1);

        // Document the gap between the two graphs: the old 4-neighbour BFS
        // (still used by reach's virtual target removal) cannot reach it.
        assertFalse(ReachReturnPath.search(world, player).reachable(stand));

        StandView checked = StandFinder.plan(
                world, player, new StatusQuery.Stand(1, GROUND, 1, 1, true));
        assertEquals(stand, checked.stand());
        assertEquals(Boolean.TRUE, checked.returnable());
        // NavPath includes the start and the goal, and the diagonal is one edge.
        assertEquals(2, checked.pathLength());
        assertFalse(checked.truncated());
    }

    @Test
    void aBestSoFarSegmentIsNotProofOfReturnability() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(24);
        for (int z = -24; z <= 24; z++) {
            for (int y = GROUND; y <= GROUND + 2; y++) {
                builder.set(4, y, z, NavBlockKind.SOLID, "minecraft:stone");
            }
        }
        NavWorldSnapshot world = builder.build();
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);
        NavPoint stand = new NavPoint(12, GROUND, 0);

        // The wall is seven blocks from the stand, so A* keeps a best-so-far
        // candidate farther than five blocks and reports SEGMENT: hasPath() is
        // true even though the path never reaches the player foot.
        NavResult result = NavV2PathPlanner.aStar().plan(
                new ClientNavWorld(world),
                stand.x(),
                stand.y(),
                stand.z(),
                new NavGoalBlock(player.footX(), player.footY(), player.footZ()),
                NavSettings.defaults(),
                true);
        assertTrue(result.hasPath());
        assertFalse(result.found());

        StandView view = StandFinder.plan(
                world, player, new StatusQuery.Stand(12, GROUND, 0, 1, true));
        assertEquals(stand, view.stand());
        assertEquals(Boolean.FALSE, view.returnable(), "a segment is not a return");
        assertNull(view.pathLength());
        assertFalse(view.truncated());
    }

    @Test
    void checkReturnMarksAWalledOffStandAsNotReturnable() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        for (int z = -16; z <= 16; z++) {
            for (int y = GROUND; y <= GROUND + 2; y++) {
                builder.set(4, y, z, NavBlockKind.SOLID, "minecraft:stone");
            }
        }
        NavWorldSnapshot world = builder.build();

        StandView view = StandFinder.plan(
                world,
                NavTestWorld.player(0, GROUND, 0),
                new StatusQuery.Stand(8, GROUND, 0, 1, true));
        assertEquals(new NavPoint(8, GROUND, 0), view.stand());
        assertEquals(Boolean.FALSE, view.returnable());
        assertNull(view.pathLength());
        assertFalse(view.truncated());
    }

    @Test
    void aTinyReturnBudgetIsConservativeForAnUnprovenStand() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);
        StatusQuery.Stand checkedSpec = new StatusQuery.Stand(3, GROUND, 1, 2, true);
        NavSettings tiny = NavSettings.defaults().withMaxNodes(1);

        StandView bounded = StandFinder.plan(world, player, checkedSpec, tiny);
        assertEquals(new NavPoint(3, GROUND, 1), bounded.stand());
        assertEquals(Boolean.FALSE, bounded.returnable(), "MAX_NODES is unproven");
        assertNull(bounded.pathLength());
        assertTrue(bounded.truncated());

        // The default budget proves the same short return.
        StandView defaults = StandFinder.plan(world, player, checkedSpec);
        assertEquals(Boolean.TRUE, defaults.returnable());
        assertEquals(4, defaults.pathLength());
        assertFalse(defaults.truncated());

        // check_return=false never consults the (tiny) return budget.
        StandView unchecked = StandFinder.plan(
                world,
                player,
                new StatusQuery.Stand(3, GROUND, 1, 2, false),
                Set.of(),
                tiny);
        assertEquals(new NavPoint(3, GROUND, 1), unchecked.stand());
        assertNull(unchecked.returnable());
        assertNull(unchecked.pathLength());
        assertFalse(unchecked.truncated());
    }

    @Test
    void verticalDifferenceBreaksAnEqualDistanceTie() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        // A raised block under the point makes (1,65,0) standable; it is at
        // distance 1 from the point like the ground cell below it, but has no
        // vertical offset.
        builder.set(1, GROUND, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();

        StandView view = StandFinder.plan(
                world, NavTestWorld.player(0, GROUND, 0), new StatusQuery.Stand(0, GROUND + 1, 0, 2, false));
        assertEquals(new NavPoint(1, GROUND + 1, 0), view.stand());
        assertEquals(1.0, view.distance(), 1.0E-9);
    }

    @Test
    void searchBoxOnlyAddsThePlayerForReturnChecks() {
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);

        StandFinder.SearchBox unchecked = StandFinder.searchBox(
                player, new StatusQuery.Stand(10, GROUND, 10, 1, false));
        assertEquals(8, unchecked.minX());
        assertEquals(5, unchecked.sizeX());
        assertEquals(GROUND - 2, unchecked.minY());
        assertEquals(5, unchecked.sizeY());
        assertEquals(8, unchecked.minZ());
        assertEquals(5, unchecked.sizeZ());

        StandFinder.SearchBox checked = StandFinder.searchBox(
                player, new StatusQuery.Stand(10, GROUND, 10, 1, true));
        assertEquals(-1, checked.minX());
        assertEquals(14, checked.sizeX());
        assertEquals(14, checked.sizeZ());
    }
}
