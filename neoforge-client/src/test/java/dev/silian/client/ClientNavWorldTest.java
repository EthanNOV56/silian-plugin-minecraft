package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.AStarPathfinder;
import dev.silian.client.nav.NavGoalBlock;
import dev.silian.client.nav.NavMove;
import dev.silian.client.nav.NavMoveGenerator;
import dev.silian.client.nav.NavNode;
import dev.silian.client.nav.NavResult;
import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavStatus;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClientNavWorldTest {

    private static final int MIN_X = -3;
    private static final int MIN_Y = 0;
    private static final int MIN_Z = -2;
    private static final int SIZE_X = 7;
    private static final int SIZE_Y = 6;
    private static final int SIZE_Z = 5;

    @Test
    void mapsEveryClientKindConservatively() {
        ClientNavWorld world = new ClientNavWorld(snapshot());

        assertEquals(dev.silian.client.nav.NavBlockKind.PASSABLE, world.kindAt(1, 2, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.PASSABLE, world.kindAt(1, 3, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(0, 1, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(0, 1, 1));
        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(0, 1, -1));
        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(0, 2, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.WATER, world.kindAt(1, 1, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.LAVA, world.kindAt(2, 1, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.DANGER, world.kindAt(-1, 1, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.DANGER, world.kindAt(-2, 1, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.DANGER, world.kindAt(-3, 1, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(3, 1, 0),
                "waterlogged stairs are an obstacle/support, not swimmable water");
        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(3, 2, 0),
                "solid coral is an obstacle/support, not swimmable water");
    }

    @Test
    void waterloggedSolidIsNeverASwimNode() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(0, 0, 0, 4, 4, 3);
        fill(builder, 0, 0, 0, 4, 4, 3, NavBlockKind.AIR, null);
        fill(builder, 0, 0, 0, 4, 1, 3, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(1, 1, 1, NavBlockKind.WATER, "minecraft:water");
        builder.set(2, 1, 1, NavBlockKind.WATER_SOLID, "minecraft:oak_stairs");
        ClientNavWorld world = new ClientNavWorld(builder.build());
        NavSettings settings = NavSettings.builder()
                .allowWater(true)
                .allowSprint(false)
                .allowDiagonal(false)
                .build();

        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(2, 1, 1));

        List<Step> steps = new ArrayList<>();
        new NavMoveGenerator(world, settings).generate(
                new NavNode(1, 1, 1),
                (x, y, z, move, cost) -> steps.add(new Step(x, y, z, move)));
        for (Step step : steps) {
            assertFalse(step.x() == 2 && step.y() == 1 && step.z() == 1,
                    "planner must not enter a waterlogged solid: " + step);
        }
        assertTrue(steps.stream().anyMatch(step ->
                        step.x() == 2 && step.y() == 2 && step.z() == 1
                                && step.move() == NavMove.SWIM_UP),
                "the waterlogged solid may still be used as a support to climb out");
    }

    @Test
    void waterloggedSolidCanSupportAStandingCell() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(0, 0, 0, 5, 4, 3);
        fill(builder, 0, 0, 0, 5, 4, 3, NavBlockKind.AIR, null);
        fill(builder, 0, 0, 0, 5, 1, 3, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(2, 0, 1, NavBlockKind.WATER_SOLID, "minecraft:oak_stairs");
        ClientNavWorld world = new ClientNavWorld(builder.build());
        NavSettings settings = NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .build();

        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(2, 0, 1));
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 1, new NavGoalBlock(2, 1, 1), settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(NavMove.WALK, result.path().end().move());
    }

    @Test
    void obstacleMappingCanCreateAPhantomSupportThatM2bMustRevalidate() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(0, 0, 0, 4, 4, 3);
        fill(builder, 0, 0, 0, 4, 4, 3, NavBlockKind.AIR, null);
        fill(builder, 0, 0, 0, 4, 1, 3, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(1, 1, 1, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(2, 1, 1, NavBlockKind.OBSTACLE, "minecraft:white_carpet");
        ClientNavWorld world = new ClientNavWorld(builder.build());
        NavSettings settings = NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .build();

        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(2, 1, 1));
        NavResult result = new AStarPathfinder().find(
                world, 1, 2, 1, new NavGoalBlock(2, 2, 1), settings);

        // KNOWN LIMITATION: the core only sees a full SOLID block, so the cell
        // above a carpet/snow layer can look standable. M2b's executor must
        // revalidate actual collision/standability before moving or stopping.
        assertEquals(NavStatus.FOUND, result.status());
    }

    @Test
    void unloadedCellsAreNotLoadedAndFailClosedToSolid() {
        ClientNavWorld world = new ClientNavWorld(snapshot());

        assertFalse(world.isLoaded(2, 1, 1), "explicit UNLOADED snapshot cell");
        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(2, 1, 1));

        assertFalse(world.isLoaded(4, 1, 0), "outside snapshot X");
        assertFalse(world.isLoaded(0, 1, 3), "outside snapshot Z");
        assertFalse(world.isLoaded(0, MIN_Y - 1, 0), "below snapshot");
        assertFalse(world.isLoaded(0, MIN_Y + SIZE_Y, 0), "above snapshot");
        for (int[] position : new int[][] {{4, 1, 0}, {0, 1, 3}, {0, MIN_Y - 1, 0}}) {
            assertEquals(dev.silian.client.nav.NavBlockKind.SOLID,
                    world.kindAt(position[0], position[1], position[2]),
                    "unloaded cells must be a conservative solid sentinel");
        }
    }

    @Test
    void loadedCellsInsideTheSnapshotAreReportedLoaded() {
        ClientNavWorld world = new ClientNavWorld(snapshot());

        assertTrue(world.isLoaded(0, 0, 0));
        assertTrue(world.isLoaded(1, 1, 0));
        assertTrue(world.isLoaded(1, 2, 0));
        assertTrue(world.isLoaded(MIN_X, MIN_Y, MIN_Z));
        assertTrue(world.isLoaded(MIN_X + SIZE_X - 1, MIN_Y + SIZE_Y - 1, MIN_Z + SIZE_Z - 1));
    }

    @Test
    void minAndMaxYMatchTheCapturedSnapshotRange() {
        NavWorldSnapshot snapshot = snapshot();

        ClientNavWorld world = new ClientNavWorld(snapshot);

        assertEquals(MIN_Y, world.minY());
        assertEquals(MIN_Y + SIZE_Y - 1, world.maxY());
        assertEquals(snapshot.minY(), world.minY());
        assertEquals(snapshot.maxY(), world.maxY());
    }

    @Test
    void ofSnapshotUsesTheWorldHalfAndStaysReadOnly() {
        NavWorldSnapshot snapshot = snapshot();
        NavSnapshot navSnapshot = NavTestWorld.snapshot(snapshot, NavTestWorld.player(0, 1, 0));

        ClientNavWorld world = ClientNavWorld.of(navSnapshot);

        assertEquals(dev.silian.client.nav.NavBlockKind.WATER, world.kindAt(1, 1, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(0, 1, 1));
        assertEquals(MIN_Y, world.minY());
        assertEquals(MIN_Y + SIZE_Y - 1, world.maxY());

        // Reading the adapter must not alter the underlying snapshot.
        assertEquals(NavBlockKind.WATER, snapshot.kindAt(1, 1, 0));
        assertTrue(snapshot.isWithin(1, 1, 0));
    }

    private static NavWorldSnapshot snapshot() {
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(MIN_X, MIN_Y, MIN_Z, SIZE_X, SIZE_Y, SIZE_Z);
        for (int y = MIN_Y; y < MIN_Y + SIZE_Y; y++) {
            for (int x = MIN_X; x < MIN_X + SIZE_X; x++) {
                for (int z = MIN_Z; z < MIN_Z + SIZE_Z; z++) {
                    builder.set(x, y, z, NavBlockKind.AIR, null);
                }
            }
        }
        for (int x = MIN_X; x < MIN_X + SIZE_X; x++) {
            for (int z = MIN_Z; z < MIN_Z + SIZE_Z; z++) {
                builder.set(x, MIN_Y, z, NavBlockKind.SOLID, "minecraft:stone");
            }
        }
        builder.set(1, 1, 0, NavBlockKind.WATER, "minecraft:water");
        builder.set(2, 1, 0, NavBlockKind.LAVA, "minecraft:lava");
        builder.set(-1, 1, 0, NavBlockKind.FIRE, "minecraft:fire");
        builder.set(-2, 1, 0, NavBlockKind.CACTUS, "minecraft:cactus");
        builder.set(-3, 1, 0, NavBlockKind.POWDER_SNOW, "minecraft:powder_snow");
        builder.set(0, 1, 0, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(0, 1, 1, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(0, 1, -1, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        builder.set(0, 2, 0, NavBlockKind.OBSTACLE, "minecraft:oak_fence");
        builder.set(1, 2, 0, NavBlockKind.PASSABLE, "minecraft:torch");
        builder.set(2, 1, 1, NavBlockKind.UNLOADED, null);
        builder.set(3, 1, 0, NavBlockKind.WATER_SOLID, "minecraft:oak_stairs");
        builder.set(3, 2, 0, NavBlockKind.WATER_SOLID, "minecraft:tube_coral_block");
        return builder.build();
    }

    private static void fill(
            NavWorldSnapshot.Builder builder,
            int minX,
            int minY,
            int minZ,
            int sizeX,
            int sizeY,
            int sizeZ,
            NavBlockKind kind,
            String id) {
        for (int y = minY; y < minY + sizeY; y++) {
            for (int z = minZ; z < minZ + sizeZ; z++) {
                for (int x = minX; x < minX + sizeX; x++) {
                    builder.set(x, y, z, kind, id);
                }
            }
        }
    }

    private record Step(int x, int y, int z, NavMove move) {}
}
