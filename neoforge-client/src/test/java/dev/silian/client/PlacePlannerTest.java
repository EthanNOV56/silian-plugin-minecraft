package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class PlacePlannerTest {
    @Test
    void findsSafeTopFacePlacementsAroundThePlayer() {
        NavSnapshot snapshot = NavTestWorld.snapshot(NavTestWorld.flat(6), NavTestWorld.player(0, 64, 0));
        List<StationPlacement> placements = PlacePlanner.find(snapshot, 3.0);
        assertFalse(placements.isEmpty());
        for (StationPlacement placement : placements) {
            assertEquals(Direction.UP, placement.face());
            assertEquals(placement.baseX(), placement.x());
            assertEquals(placement.baseY() + 1, placement.y());
            assertEquals(placement.baseZ(), placement.z());
            assertFalse(PlacePlanner.intersectsPlayer(
                    snapshot.player(), placement.x(), placement.y(), placement.z()));
            assertTrue(placement.y() <= snapshot.player().footY() + 1);
        }
        // The block the player is standing in cannot be used as a placement target.
        assertFalse(placements.stream()
                .anyMatch(placement -> placement.targetMatches(
                        snapshot.player().footX(), snapshot.player().footY(), snapshot.player().footZ())));
    }

    @Test
    void fallsBackToASideFaceWhenTopPlacementIsBlocked() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        builder.set(1, 64, 0, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(1, 65, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, 64, 0));
        List<StationPlacement> placements = PlacePlanner.find(snapshot, 3.0);
        assertTrue(placements.stream().anyMatch(placement -> placement.face() == Direction.EAST
                        && placement.targetMatches(2, 64, 0)),
                "a blocked top face must not remove the side placement");
        StationPlacement side = placements.stream()
                .filter(placement -> placement.face() == Direction.EAST
                        && placement.targetMatches(2, 64, 0))
                .findFirst()
                .orElseThrow();
        assertFalse(PlacePlanner.intersectsPlayer(
                snapshot.player(), side.x(), side.y(), side.z()));
    }

    @Test
    void rejectsOccupiedTargetAndHeadroom() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        builder.set(1, 64, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
        List<StationPlacement> placements = PlacePlanner.find(snapshot, 3.0);
        assertFalse(placements.stream()
                .anyMatch(placement -> placement.targetMatches(1, 64, 0)));

        NavWorldSnapshot.Builder blockedAbove = NavTestWorld.flatBuilder(6);
        blockedAbove.set(1, 65, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavSnapshot above = NavTestWorld.snapshot(blockedAbove.build(), NavTestWorld.player(0, 64, 0));
        assertFalse(PlacePlanner.find(above, 3.0).stream()
                .anyMatch(placement -> placement.targetMatches(1, 64, 0)));
    }

    @Test
    void acceptsObstacleSupportAndWaterNeighbour() {
        NavWorldSnapshot.Builder slab = NavTestWorld.flatBuilder(6);
        slab.set(1, 63, 0, NavBlockKind.OBSTACLE, "minecraft:stone_slab");
        NavSnapshot slabSnapshot = NavTestWorld.snapshot(slab.build(), NavTestWorld.player(0, 64, 0));
        assertTrue(PlacePlanner.find(slabSnapshot, 3.0).stream()
                .anyMatch(placement -> placement.baseX() == 1
                        && placement.baseZ() == 0
                        && placement.targetMatches(1, 64, 0)));

        NavWorldSnapshot.Builder water = NavTestWorld.flatBuilder(6);
        // Candidate target (1,64,0) has water on all three scan-visible sides;
        // water must not reject the otherwise safe placement.
        water.set(2, 64, 0, NavBlockKind.WATER, "minecraft:water");
        water.set(1, 64, 1, NavBlockKind.WATER, "minecraft:water");
        water.set(1, 64, -1, NavBlockKind.WATER, "minecraft:water");
        NavSnapshot wet = NavTestWorld.snapshot(water.build(), NavTestWorld.player(0, 64, 0));
        assertTrue(PlacePlanner.find(wet, 3.0).stream()
                .anyMatch(placement -> placement.targetMatches(1, 64, 0)));
    }

    @Test
    void stillRejectsLavaFireAndUnloadedNeighbours() {
        NavWorldSnapshot.Builder lava = NavTestWorld.flatBuilder(6);
        lava.set(2, 64, 0, NavBlockKind.LAVA, "minecraft:lava");
        NavSnapshot lavaSnapshot = NavTestWorld.snapshot(lava.build(), NavTestWorld.player(0, 64, 0));
        assertFalse(PlacePlanner.find(lavaSnapshot, 3.0).stream()
                .anyMatch(placement -> placement.targetMatches(1, 64, 0)));

        NavWorldSnapshot.Builder fire = NavTestWorld.flatBuilder(6);
        fire.set(2, 64, 0, NavBlockKind.FIRE, "minecraft:fire");
        NavSnapshot fireSnapshot = NavTestWorld.snapshot(fire.build(), NavTestWorld.player(0, 64, 0));
        assertFalse(PlacePlanner.find(fireSnapshot, 3.0).stream()
                .anyMatch(placement -> placement.targetMatches(1, 64, 0)));

        NavWorldSnapshot.Builder unloaded = NavTestWorld.flatBuilder(6);
        unloaded.set(2, 64, 0, NavBlockKind.UNLOADED, null);
        NavSnapshot unloadedSnapshot =
                NavTestWorld.snapshot(unloaded.build(), NavTestWorld.player(0, 64, 0));
        assertFalse(PlacePlanner.find(unloadedSnapshot, 3.0).stream()
                .anyMatch(placement -> placement.targetMatches(1, 64, 0)));
    }

    @Test
    void respectsReachAndSortsNearestFirst() {
        NavSnapshot snapshot = NavTestWorld.snapshot(NavTestWorld.flat(6), NavTestWorld.player(0, 64, 0));
        List<StationPlacement> placements = PlacePlanner.find(snapshot, 2.0);
        assertFalse(placements.isEmpty());
        for (StationPlacement placement : placements) {
            double dx = placement.baseX() + 0.5 - snapshot.player().x();
            double dy = placement.baseY() + 1.0 - snapshot.player().eyeY();
            double dz = placement.baseZ() + 0.5 - snapshot.player().z();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            assertTrue(distance <= 2.0 + 1e-9, placement + " distance=" + distance);
        }
        List<StationPlacement> all = PlacePlanner.find(snapshot, 3.0);
        assertTrue(all.size() >= placements.size());
        double first = distance(snapshot.player(), all.get(0));
        double last = distance(snapshot.player(), all.get(all.size() - 1));
        assertTrue(first <= last);
    }

    @Test
    void doesNotPlaceInsideThePlayerBoundingBox() {
        NavSnapshot snapshot = NavTestWorld.snapshot(NavTestWorld.flat(6), NavTestWorld.player(0, 64, 0));
        for (StationPlacement placement : PlacePlanner.find(snapshot, 3.0)) {
            assertFalse(PlacePlanner.intersectsPlayer(
                    snapshot.player(), placement.x(), placement.y(), placement.z()));
            assertTrue(PlacePlanner.intersectsPlayer(
                    snapshot.player(),
                    snapshot.player().footX(),
                    snapshot.player().footY(),
                    snapshot.player().footZ()));
        }
    }

    private static double distance(NavPlayerState player, StationPlacement placement) {
        double dx = placement.baseX() + 0.5 - player.x();
        double dy = placement.baseY() + 1.0 - player.eyeY();
        double dz = placement.baseZ() + 0.5 - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
