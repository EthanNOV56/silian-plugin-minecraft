package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class GatherPickupPlannerTest {
    private static final double GROUND = NavTestWorld.GROUND;

    @Test
    void choosesTheStandNearestToTheDropNotThePlayer() {
        NavWorldSnapshot world = NavTestWorld.flat(16);
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 5);
        NavPoint stand = GatherPickupPlanner.bestStand(world, player, 5.5, GROUND, 5.5, 1.2);
        assertNotNull(stand);
        assertEquals(5, stand.x());
        assertEquals(NavTestWorld.GROUND, stand.y());
        assertEquals(5, stand.z());
    }

    @Test
    void returnsOrderedStandsForNavigationFallback() {
        NavWorldSnapshot world = NavTestWorld.flat(16);
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 5);
        var stands = GatherPickupPlanner.bestStands(
                world, player, 5.5, GROUND, 5.5, PickupSpec.DEFAULT_RADIUS, 4);
        assertTrue(stands.size() >= 2);
        assertEquals(5, stands.get(0).x());
        assertEquals(NavTestWorld.GROUND, stands.get(0).y());
        assertEquals(5, stands.get(0).z());
        assertTrue(
                stands.stream().anyMatch(stand -> stand.x() != 5 || stand.z() != 5),
                "a failed own-block stand must have an adjacent fallback");
    }

    @Test
    void rejectsSurfaceStandOneBlockAboveHoleDrop() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        builder.set(5, NavTestWorld.GROUND - 1, 5, NavBlockKind.AIR, null);
        // Roof over the hole: the item is visible from above but the player
        // cannot stand inside; only the adjacent surface stand exists.
        builder.set(5, NavTestWorld.GROUND, 5, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        // A mined coal block at y=GROUND-1 leaves the item at y=GROUND-0.75;
        // the adjacent surface stand has centre distance 1.25 but vanilla's
        // inflated player box does not reach the item.
        NavPoint stand = GatherPickupPlanner.bestStand(
                world, player, 5.5, NavTestWorld.GROUND - 0.75, 5.5, 1.2);
        assertNull(stand, "a 1.2 centre radius was not the vanilla pickup rule");
        stand = GatherPickupPlanner.bestStand(
                world, player, 5.5, NavTestWorld.GROUND - 0.75, 5.5,
                PickupSpec.DEFAULT_RADIUS);
        assertNull(stand, "the rim stand one block above the drop cannot pick it up");
    }

    @Test
    void prefersHoleFloorStandSoPlayerCanJumpIn() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        builder.set(5, NavTestWorld.GROUND - 1, 5, NavBlockKind.AIR, null);
        NavWorldSnapshot world = builder.build();
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        NavPoint stand = GatherPickupPlanner.bestStand(
                world, player, 5.5, NavTestWorld.GROUND - 0.75, 5.5, PickupSpec.DEFAULT_RADIUS);
        assertNotNull(stand);
        assertEquals(NavTestWorld.GROUND - 1, stand.y(), "stand in the hole, not on the rim");
    }

    @Test
    void rejectsStandsOutsideThePickupRadius() {
        NavWorldSnapshot world = NavTestWorld.flat(16);
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 5);
        // The only floor is two blocks below the drop.
        assertNull(GatherPickupPlanner.bestStand(world, player, 5.5, GROUND + 2.0, 5.5, 1.2));
        NavPoint stand = GatherPickupPlanner.bestStand(world, player, 5.5, GROUND + 2.0, 5.5, 2.1);
        assertNotNull(stand);
        assertEquals(NavTestWorld.GROUND, stand.y());
    }

    @Test
    void returnsNullWhenNoSafeStandExists() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        // A 7x7 water pool around the drop; nearby stands are unsafe.
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                builder.set(x, NavTestWorld.GROUND, z, NavBlockKind.WATER, "minecraft:water");
            }
        }
        NavWorldSnapshot world = builder.build();
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, -5);
        assertNull(GatherPickupPlanner.bestStand(world, player, 0.5, GROUND, 0.5, 2.0));
    }
}
