package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavSettings;
import org.junit.jupiter.api.Test;

/**
 * B4a cross-checks the owner config flags against the live world facts.
 *
 * <p>The safe preset must keep every new live capability off even though the
 * snapshot still carries the door/ladder/backplace facts; acceptance opts into
 * ladder/door but still keeps placement off, so it cannot place a backplace
 * support; only an explicit custom config with placement on can do that.
 */
class B4aLiveDefaultsTest {

    private static final int MIN = -2;
    private static final int SIZE = 5;

    @Test
    void safeConfigKeepsEveryLiveMovementCapabilityOff() {
        NavSnapshot snapshot = snapshot();
        NavSettings settings = NavigationConfig.safe().toNavSettings();
        ClientNavWorld world = world(snapshot, settings);

        assertEquals(dev.silian.client.nav.NavBlockKind.CLIMBABLE, world.kindAt(2, 1, 0),
                "the climbable fact is captured even when the opt-in is off");
        assertTrue(world.isClosedDoor(1, 1, 1), "the closed-door fact is captured too");
        assertFalse(settings.allowLadder());
        assertFalse(settings.allowDoor());
        assertFalse(settings.allowBackplace());
        assertFalse(world.canOpenDoor(1, 1, 1));
        assertFalse(world.canPlaceBackplace(1, 1, 0));
    }

    @Test
    void acceptanceOptsIntoDoorAndLadderButStillCannotBackplaceWithoutPlacement() {
        NavSnapshot snapshot = snapshot();
        NavSettings settings = NavigationConfig.acceptance().toNavSettings();
        ClientNavWorld world = world(snapshot, settings);

        assertTrue(settings.allowLadder());
        assertTrue(settings.allowDoor());
        assertTrue(settings.allowBackplace());
        assertFalse(settings.allowPlace(), "acceptance keeps placement off");
        assertTrue(world.canOpenDoor(1, 1, 1));
        assertFalse(world.canPlaceBackplace(1, 1, 0));
    }

    @Test
    void customPlacementIsTheOnlyWayToEnableTheBackplaceFact() {
        NavSnapshot snapshot = snapshot();
        NavSettings settings = new NavigationConfig(
                        NavigationConfig.Preset.CUSTOM,
                        NavigationConfig.Engine.V2,
                        false,
                        true,
                        false,
                        false,
                        false,
                        true,
                        true,
                        true,
                        3,
                        20_000,
                        500,
                        0,
                        false,
                        1.0,
                        20.0,
                        true,
                        16,
                        NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS)
                .toNavSettings();
        ClientNavWorld world = world(snapshot, settings);

        assertTrue(settings.allowPlace());
        assertTrue(settings.allowBackplace());
        assertTrue(world.canPlaceBackplace(1, 1, 0));
        assertFalse(world.canPlace(1, 1, 0),
                "ordinary placement still rejects the player-overlapped destination");
    }

    private static ClientNavWorld world(NavSnapshot snapshot, NavSettings settings) {
        return ClientNavWorld.of(snapshot, settings, HomeGuard.disabled());
    }

    private static NavSnapshot snapshot() {
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(MIN, 0, MIN, SIZE, SIZE, SIZE);
        for (int y = 0; y < SIZE; y++) {
            for (int x = MIN; x < MIN + SIZE; x++) {
                for (int z = MIN; z < MIN + SIZE; z++) {
                    if (y == 0) {
                        builder.set(x, y, z, NavBlockKind.SOLID, "minecraft:stone")
                                .facts(x, y, z, NavCellFlags.FULL_BLOCK, 1.0F);
                    } else {
                        builder.set(x, y, z, NavBlockKind.AIR, "minecraft:air")
                                .facts(x, y, z, NavCellFlags.REPLACEABLE, 0.0F);
                    }
                }
            }
        }
        builder.set(2, 1, 0, NavBlockKind.PASSABLE, "minecraft:ladder")
                .facts(2, 1, 0, NavCellFlags.CLIMBABLE, 0.0F);
        builder.set(1, 1, 1, NavBlockKind.SOLID, "minecraft:oak_door")
                .facts(1, 1, 1, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, 0.0F);
        builder.set(1, 2, 1, NavBlockKind.SOLID, "minecraft:oak_door")
                .facts(1, 2, 1, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, 0.0F);
        // Backplace placement cell (1,1,0) is below the destination foot cell
        // (1,2,0), which the player at (1.2, 2.0, 0.5) overlaps.
        builder.set(1, 1, 0, NavBlockKind.PASSABLE, "minecraft:air")
                .facts(1, 1, 0, NavCellFlags.REPLACEABLE, 0.0F);
        return new NavSnapshot(
                builder.build(),
                new NavPlayerState(1.2, 2.0, 0.5, 0.0F, 0.0F, true, 0, 2, 0),
                NavHomeAnchor.none(),
                NavEntityBoxes.empty(),
                true);
    }
}
