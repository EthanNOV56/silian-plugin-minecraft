package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class DropScanPlannerTest {
    private static final int GROUND = NavTestWorld.GROUND;

    @Test
    void annotatesDistanceAndStandInL2DistanceOrder() {
        NavWorldSnapshot world = NavTestWorld.flat(16);
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);
        List<DropScanPlanner.Drop> input = List.of(
                new DropScanPlanner.Drop("minecraft:coal", 1, 5.5, GROUND, 0.5),
                new DropScanPlanner.Drop("minecraft:iron_ore", 2, 1.5, GROUND, 0.5));

        List<DropsView.Item> items = DropScanPlanner.annotate(
                world, player, input, PickupSpec.DEFAULT_RADIUS, false);

        assertEquals(2, items.size());
        assertEquals("minecraft:iron_ore", items.get(0).id());
        assertEquals(1.0, items.get(0).distance(), 1.0E-9);
        assertEquals(new NavPoint(1, GROUND, 0), items.get(0).stand());
        assertNull(items.get(0).returnable(), "check_return is off by default");
        assertEquals("minecraft:coal", items.get(1).id());
        assertEquals(5.0, items.get(1).distance(), 1.0E-9);
        assertEquals(new NavPoint(5, GROUND, 0), items.get(1).stand());
    }

    @Test
    void checkReturnUsesTheUnmodifiedWorldForEveryItem() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        for (int z = -16; z <= 16; z++) {
            for (int y = GROUND; y <= GROUND + 2; y++) {
                builder.set(4, y, z, NavBlockKind.SOLID, "minecraft:stone");
            }
        }
        NavWorldSnapshot world = builder.build();
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);
        List<DropScanPlanner.Drop> input = List.of(
                new DropScanPlanner.Drop("minecraft:coal", 1, 2.5, GROUND, 0.5),
                new DropScanPlanner.Drop("minecraft:iron_ore", 1, 8.5, GROUND, 0.5));

        List<DropsView.Item> items = DropScanPlanner.annotate(
                world, player, input, PickupSpec.DEFAULT_RADIUS, true);

        assertEquals(2, items.size());
        assertEquals("minecraft:coal", items.get(0).id());
        assertEquals(Boolean.TRUE, items.get(0).returnable());
        assertNotNull(items.get(0).stand());
        assertEquals("minecraft:iron_ore", items.get(1).id());
        assertEquals(Boolean.FALSE, items.get(1).returnable());
        // The unreachable stand is still the real pickup stand, not invented.
        assertNotNull(items.get(1).stand());
    }

    @Test
    void missingStandKeepsTheItemWithoutFabricatingCoordinates() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        for (int x = 7; x <= 13; x++) {
            for (int z = -3; z <= 3; z++) {
                builder.set(x, GROUND, z, NavBlockKind.WATER, "minecraft:water");
            }
        }
        NavWorldSnapshot world = builder.build();
        NavPlayerState player = NavTestWorld.player(0, GROUND, 0);
        List<DropScanPlanner.Drop> input =
                List.of(new DropScanPlanner.Drop("minecraft:coal", 1, 10.5, GROUND, 0.5));

        List<DropsView.Item> items = DropScanPlanner.annotate(
                world, player, input, PickupSpec.DEFAULT_RADIUS, true);

        assertEquals(1, items.size());
        DropsView.Item item = items.get(0);
        assertEquals("minecraft:coal", item.id());
        assertEquals(10.5, item.x(), 1.0E-9);
        assertEquals(GROUND, item.y(), 1.0E-9);
        assertEquals(0.5, item.z(), 1.0E-9);
        assertNull(item.stand(), "no foot coordinate may be invented");
        assertEquals(Boolean.FALSE, item.returnable());
        assertEquals(10.0, item.distance(), 1.0E-9);
    }

    @Test
    void truncatedBfsIsConservativeForAnUnprovenDropStand() {
        NavWorldSnapshot world = NavTestWorld.flat(40);
        NavPlayerState player = NavTestWorld.player(-39, GROUND, -39);
        List<DropScanPlanner.Drop> input =
                List.of(new DropScanPlanner.Drop("minecraft:coal", 1, 38.5, GROUND, 38.5));

        List<DropsView.Item> items = DropScanPlanner.annotate(
                world, player, input, PickupSpec.DEFAULT_RADIUS, true);

        assertEquals(1, items.size());
        assertNotNull(items.get(0).stand());
        assertEquals(Boolean.FALSE, items.get(0).returnable());
        assertFalse(items.get(0).returnable());
    }
}
