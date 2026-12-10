package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class VehicleCatalogTest {
    @Test
    void catalogCoversTheE6VehicleFamiliesOnly() {
        assertEquals(
                Set.of(
                        "minecraft:boat",
                        "minecraft:chest_boat",
                        "minecraft:minecart",
                        "minecraft:chest_minecart",
                        "minecraft:hopper_minecart",
                        "minecraft:furnace_minecart",
                        "minecraft:tnt_minecart",
                        "minecraft:spawner_minecart",
                        "minecraft:command_block_minecart",
                        "minecraft:horse",
                        "minecraft:donkey",
                        "minecraft:mule",
                        "minecraft:pig",
                        "minecraft:strider"),
                Set.copyOf(VehicleCatalog.SUPPORTED));
        assertTrue(VehicleCatalog.isSupported("minecraft:boat"));
        assertFalse(VehicleCatalog.isSupported("minecraft:oak_boat"), "1.21.1 uses one boat entity type");
        assertFalse(VehicleCatalog.isSupported("minecraft:cow"));
        assertFalse(VehicleCatalog.isSupported(null));
        assertNull(VehicleCatalog.of("minecraft:cow"));
    }

    @Test
    void boatFactsHaveTwoSeatsAndChestBoatsOne() {
        VehicleCatalog.Entry boat = VehicleCatalog.of("minecraft:boat");
        assertEquals(VehicleCatalog.KIND_BOAT, boat.kind());
        assertEquals(2, boat.seats());
        assertTrue(boat.rideable());
        assertTrue(boat.steerable());

        VehicleCatalog.Entry chest = VehicleCatalog.of("minecraft:chest_boat");
        assertEquals(VehicleCatalog.KIND_BOAT, chest.kind());
        assertEquals(1, chest.seats());
        assertTrue(chest.rideable());
    }

    @Test
    void onlyThePlainMinecartIsMountableAndNoMinecartIsSteerable() {
        for (String type : List.of(
                "minecraft:minecart",
                "minecraft:chest_minecart",
                "minecraft:hopper_minecart",
                "minecraft:furnace_minecart",
                "minecraft:tnt_minecart",
                "minecraft:spawner_minecart",
                "minecraft:command_block_minecart")) {
            VehicleCatalog.Entry entry = VehicleCatalog.of(type);
            assertEquals(VehicleCatalog.KIND_MINECART, entry.kind());
            assertEquals(1, entry.seats());
            assertFalse(entry.steerable(), type);
            assertEquals("minecraft:minecart".equals(type), entry.rideable(), type);
        }
    }

    @Test
    void rideableAnimalsAreFourRideableOneSeatFamilies() {
        for (String type : List.of(
                "minecraft:horse",
                "minecraft:donkey",
                "minecraft:mule",
                "minecraft:pig",
                "minecraft:strider")) {
            VehicleCatalog.Entry entry = VehicleCatalog.of(type);
            assertEquals(1, entry.seats(), type);
            assertTrue(entry.rideable(), type);
            assertTrue(entry.steerable(), type);
        }
        assertEquals(VehicleCatalog.KIND_HORSE, VehicleCatalog.of("minecraft:donkey").kind());
        assertEquals(VehicleCatalog.KIND_PIG, VehicleCatalog.of("minecraft:pig").kind());
        assertEquals(VehicleCatalog.KIND_STRIDER, VehicleCatalog.of("minecraft:strider").kind());
    }

    @Test
    void nearbyScanBoundIsStable() {
        assertEquals(8, VehicleCatalog.MAX_NEARBY);
        assertEquals(VehicleCatalog.MAX_NEARBY, StatusQuery.Vehicle.DEFAULT_MAX_CANDIDATES);
        assertEquals(VehicleCatalog.MAX_NEARBY, StatusQuery.Vehicle.MAX_CANDIDATES);
        assertEquals(8.0, StatusQuery.Vehicle.DEFAULT_RADIUS);
        assertEquals(1.0, StatusQuery.Vehicle.MIN_RADIUS);
        assertEquals(16.0, StatusQuery.Vehicle.MAX_RADIUS);
    }
}
