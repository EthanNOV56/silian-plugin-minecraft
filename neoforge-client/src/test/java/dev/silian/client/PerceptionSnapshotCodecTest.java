package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;

final class PerceptionSnapshotCodecTest {
    @Test
    void encodesHeaderPaletteAndCellsInYzxOrder() throws Exception {
        NavWorldSnapshot world = NavWorldSnapshot.builder(10, 20, 30, 2, 2, 2)
                .set(10, 20, 30, NavBlockKind.AIR, "minecraft:air")
                .set(11, 20, 30, NavBlockKind.SOLID, "minecraft:stone")
                .set(10, 20, 31, NavBlockKind.WATER, "minecraft:water")
                .set(10, 21, 30, NavBlockKind.LOG, "minecraft:oak_log")
                .set(11, 21, 30, NavBlockKind.LEAVES, "minecraft:oak_leaves")
                .build();

        PerceptionSnapshotCodec.Encoded encoded = PerceptionSnapshotCodec.encode(world);
        Decoded decoded = decode(encoded.compressed());

        assertEquals(PerceptionSnapshotCodec.VERSION, decoded.version());
        assertEquals(10, decoded.minX());
        assertEquals(20, decoded.minY());
        assertEquals(30, decoded.minZ());
        assertEquals(2, decoded.sizeX());
        assertEquals(2, decoded.sizeY());
        assertEquals(2, decoded.sizeZ());
        assertEquals(List.of("minecraft:air", "minecraft:stone", "minecraft:water",
                "minecraft:oak_log", "minecraft:oak_leaves"), decoded.palette());
        assertEquals(List.of("minecraft:air", "minecraft:stone", "minecraft:water",
                "minecraft:oak_log", "minecraft:oak_leaves"), encoded.palette());

        int[] expectedKinds = {
            NavBlockKind.AIR.ordinal(), NavBlockKind.SOLID.ordinal(),
            NavBlockKind.WATER.ordinal(), NavBlockKind.UNLOADED.ordinal(),
            NavBlockKind.LOG.ordinal(), NavBlockKind.LEAVES.ordinal(),
            NavBlockKind.UNLOADED.ordinal(), NavBlockKind.UNLOADED.ordinal()
        };
        int[] expectedIds = {1, 2, 3, 0, 4, 5, 0, 0};
        assertArrayEquals(expectedKinds, decoded.kinds());
        assertArrayEquals(expectedIds, decoded.ids());
    }

    @Test
    void nullAndUnloadedCellsHaveNoPaletteEntry() throws Exception {
        NavWorldSnapshot world = NavWorldSnapshot.builder(0, 64, 0, 2, 1, 1)
                .set(0, 64, 0, NavBlockKind.AIR, "minecraft:air")
                .set(1, 64, 0, NavBlockKind.UNLOADED, null)
                .build();

        Decoded decoded = decode(PerceptionSnapshotCodec.encode(world).compressed());

        assertEquals(List.of("minecraft:air"), decoded.palette());
        assertArrayEquals(
                new int[] {NavBlockKind.AIR.ordinal(), NavBlockKind.UNLOADED.ordinal()},
                decoded.kinds());
        assertArrayEquals(new int[] {1, 0}, decoded.ids());
    }

    @Test
    void roundTripsEveryBlockKindAndId() throws Exception {
        NavBlockKind[] values = NavBlockKind.values();
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(0, 0, 0, values.length, 1, 1);
        for (int index = 0; index < values.length; index++) {
            NavBlockKind kind = values[index];
            builder.set(index, 0, 0, kind, kind == NavBlockKind.UNLOADED ? null : "minecraft:test_" + index);
        }
        Decoded decoded = decode(PerceptionSnapshotCodec.encode(builder.build()).compressed());

        assertEquals(values.length - 1, decoded.palette().size());
        int paletteId = 0;
        for (int index = 0; index < values.length; index++) {
            NavBlockKind kind = values[index];
            assertEquals(kind.ordinal(), decoded.kinds()[index]);
            int expectedId = 0;
            if (kind != NavBlockKind.UNLOADED) {
                paletteId++;
                expectedId = paletteId;
            }
            assertEquals(expectedId, decoded.ids()[index]);
            if (expectedId != 0) {
                assertEquals("minecraft:test_" + index, decoded.palette().get(expectedId - 1));
            }
        }
    }

    @Test
    void responseJsonMatchesContractAndDerivesMetadataFromOneSnapshot() throws Exception {
        NavWorldSnapshot world = NavWorldSnapshot.builder(-332, 56, 219, 1, 1, 1)
                .set(-332, 56, 219, NavBlockKind.AIR, "minecraft:air")
                .build();
        NavPlayerState player = new NavPlayerState(
                -331.5, 57.0, 219.5, 90.0F, -12.5F, true, -332, 56, 219);

        PerceptionSnapshot snapshot = PerceptionSnapshot.from(
                new NavSnapshot(world, player),
                SceneProbe.DEFAULT_PERCEPTION_SIZE,
                "minecraft:overworld",
                "minecraft:forest",
                6000L,
                "clear",
                20.0,
                20);

        assertEquals(SceneProbe.DEFAULT_PERCEPTION_SIZE, snapshot.size());
        JsonObject json = snapshot.toJson();
        assertEquals(1, json.get("version").getAsInt());
        assertEquals("mcps-v1-zlib-base64", json.get("format").getAsString());
        assertEquals(57, json.get("size").getAsInt());
        assertEquals(-332, json.getAsJsonObject("min").get("x").getAsInt());
        assertEquals(56, json.getAsJsonObject("min").get("y").getAsInt());
        assertEquals(219, json.getAsJsonObject("min").get("z").getAsInt());
        assertEquals(1, json.getAsJsonObject("dims").get("x").getAsInt());
        assertEquals(1, json.getAsJsonObject("dims").get("y").getAsInt());
        assertEquals(1, json.getAsJsonObject("dims").get("z").getAsInt());
        JsonObject playerJson = json.getAsJsonObject("player");
        assertEquals(-331.5, playerJson.get("x").getAsDouble());
        assertEquals(57.0, playerJson.get("y").getAsDouble());
        assertEquals(219.5, playerJson.get("z").getAsDouble());
        assertEquals(90.0, playerJson.get("yaw").getAsDouble());
        assertEquals(-12.5, playerJson.get("pitch").getAsDouble());
        assertTrue(playerJson.get("on_ground").getAsBoolean());
        assertEquals(-332, playerJson.getAsJsonObject("foot").get("x").getAsInt());
        assertEquals(56, playerJson.getAsJsonObject("foot").get("y").getAsInt());
        assertEquals(219, playerJson.getAsJsonObject("foot").get("z").getAsInt());
        assertFalse(playerJson.has("name"));
        assertFalse(playerJson.has("uuid"));
        assertEquals("minecraft:overworld", json.get("dimension").getAsString());
        assertEquals("minecraft:forest", json.get("biome").getAsString());
        assertEquals(6000L, json.get("time_of_day").getAsLong());
        assertEquals("clear", json.get("weather").getAsString());
        assertEquals(20.0, json.get("health").getAsDouble());
        assertEquals(20, json.get("food").getAsInt());

        JsonArray kinds = json.getAsJsonArray("kinds");
        assertEquals(13, kinds.size());
        assertEquals("air", kinds.get(0).getAsString());
        assertEquals("passable", kinds.get(1).getAsString());
        assertEquals("solid", kinds.get(2).getAsString());
        assertEquals("unloaded", kinds.get(11).getAsString());
        assertEquals("water_solid", kinds.get(12).getAsString(),
                "WATER_SOLID is appended last for ordinal stability");

        Decoded decoded = decode(Base64.getDecoder().decode(json.get("cells").getAsString()));
        assertEquals(1, decoded.palette().size());
        assertArrayEquals(new int[] {NavBlockKind.AIR.ordinal()}, decoded.kinds());
        assertArrayEquals(new int[] {1}, decoded.ids());

        String raw = json.toString();
        assertFalse(raw.contains("player_name"));
        assertFalse(raw.contains("uuid"));
        assertFalse(raw.contains("block_entity"));
        assertFalse(raw.contains("nbt"));
        assertFalse(raw.contains("container"));
        assertFalse(raw.contains("chat"));
    }

    @Test
    void compressedPayloadIsBoundedInsteadOfTruncated() throws Exception {
        NavWorldSnapshot world = NavWorldSnapshot.builder(0, 0, 0, 4, 4, 4)
                .set(0, 0, 0, NavBlockKind.SOLID, "minecraft:stone")
                .build();

        PerceptionSnapshotCodec.Encoded encoded = PerceptionSnapshotCodec.encode(world);
        assertTrue(encoded.compressed().length > 0);
        assertTrue(encoded.compressed().length <= PerceptionSnapshotCodec.MAX_COMPRESSED_BYTES);

        PerceptionSnapshotCodec.SnapshotTooLargeException failure = assertThrows(
                PerceptionSnapshotCodec.SnapshotTooLargeException.class,
                () -> PerceptionSnapshotCodec.encode(world, 8));
        assertEquals(8, failure.limit());
        assertTrue(failure.bytes() > failure.limit());
    }

    @Test
    void fullSizeCubeFitsDefaultCompressedBound() throws Exception {
        int size = SceneProbe.DEFAULT_PERCEPTION_SIZE;
        int minX = -size / 2;
        int minZ = -size / 2;
        NavBlockKind[] kinds = NavBlockKind.values();
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(minX, 0, minZ, size, size, size);
        for (int y = 0; y < size; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    NavBlockKind kind = kinds[(x + y + z) % kinds.length];
                    builder.set(
                            minX + x,
                            y,
                            minZ + z,
                            kind,
                            kind == NavBlockKind.UNLOADED ? null : "minecraft:block_" + kind.ordinal());
                }
            }
        }

        PerceptionSnapshotCodec.Encoded encoded = PerceptionSnapshotCodec.encode(builder.build());

        assertTrue(encoded.compressed().length > 0);
        assertTrue(encoded.compressed().length <= PerceptionSnapshotCodec.MAX_COMPRESSED_BYTES);
        assertEquals(NavBlockKind.values().length - 1, encoded.palette().size());
    }

    private static Decoded decode(byte[] compressed) throws IOException {
        byte[] binary;
        try (InflaterInputStream inflater = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
            binary = inflater.readAllBytes();
        }
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(binary))) {
            assertArrayEquals("MCPS1".getBytes(StandardCharsets.US_ASCII), input.readNBytes(5));
            int version = input.readInt();
            int minX = input.readInt();
            int minY = input.readInt();
            int minZ = input.readInt();
            int sizeX = input.readInt();
            int sizeY = input.readInt();
            int sizeZ = input.readInt();
            int paletteCount = input.readInt();
            List<String> palette = new ArrayList<>(paletteCount);
            for (int index = 0; index < paletteCount; index++) {
                palette.add(input.readUTF());
            }
            int cellCount = sizeX * sizeY * sizeZ;
            int[] kinds = new int[cellCount];
            int[] ids = new int[cellCount];
            for (int index = 0; index < cellCount; index++) {
                kinds[index] = input.readUnsignedByte();
                ids[index] = input.readUnsignedShort();
            }
            assertEquals(-1, input.read());
            return new Decoded(version, minX, minY, minZ, sizeX, sizeY, sizeZ, palette, kinds, ids);
        }
    }

    private record Decoded(
            int version,
            int minX,
            int minY,
            int minZ,
            int sizeX,
            int sizeY,
            int sizeZ,
            List<String> palette,
            int[] kinds,
            int[] ids) {}
}
