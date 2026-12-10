package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PerceptionFixtureTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void loadsSyntheticGzipAndRebuildsTheWorldAndPlayer() throws Exception {
        NavWorldSnapshot world = smallWorld();
        NavPlayerState player = player();
        Path path = SyntheticFixture.writeGzip(
                temporaryDirectory, "synthetic-fixture.json.gz", SyntheticFixture.json(world, player));

        PerceptionFixture fixture = PerceptionFixture.load(path);
        PerceptionFixture.Metadata metadata = fixture.metadata();
        NavSnapshot snapshot = fixture.snapshot();

        assertEquals(PerceptionFixture.VERSION, metadata.version());
        assertEquals(PerceptionFixture.FORMAT, metadata.format());
        assertEquals(SyntheticFixture.DEFAULT_SIZE, metadata.size());
        assertEquals(10, metadata.minX());
        assertEquals(20, metadata.minY());
        assertEquals(30, metadata.minZ());
        assertEquals(3, metadata.sizeX());
        assertEquals(3, metadata.sizeY());
        assertEquals(3, metadata.sizeZ());
        assertEquals(27, metadata.cellCount());
        assertEquals("minecraft:test", metadata.dimension());
        assertEquals("minecraft:test_biome", metadata.biome());
        assertEquals(6000L, metadata.timeOfDay());
        assertEquals("clear", metadata.weather());
        assertEquals(20.0, metadata.health());
        assertEquals(20, metadata.food());
        assertFalse(metadata.palette().isEmpty());
        assertEquals(SyntheticFixture.kindNames(), metadata.kinds());

        assertEquals(11.5, snapshot.player().x());
        assertEquals(21.0, snapshot.player().y());
        assertEquals(31.5, snapshot.player().z());
        assertEquals(90.0F, snapshot.player().yaw());
        assertEquals(-12.5F, snapshot.player().pitch());
        assertTrue(snapshot.player().onGround());
        assertEquals(11, snapshot.player().footX());
        assertEquals(21, snapshot.player().footY());
        assertEquals(31, snapshot.player().footZ());
        assertEquals(3, snapshot.world().sizeX());
        assertEquals(3, snapshot.world().sizeY());
        assertEquals(3, snapshot.world().sizeZ());

        assertEquals(NavBlockKind.AIR, snapshot.world().kindAt(11, 20, 30));
        assertEquals("minecraft:air", snapshot.world().idAt(11, 20, 30));
        assertEquals(NavBlockKind.SOLID, snapshot.world().kindAt(11, 20, 31));
        assertEquals("minecraft:stone", snapshot.world().idAt(11, 20, 31));
        assertEquals(NavBlockKind.UNLOADED, snapshot.world().kindAt(10, 20, 30));
        assertNull(snapshot.world().idAt(10, 20, 30));
        assertEquals(NavBlockKind.PASSABLE, snapshot.world().kindAt(12, 22, 32));
        assertEquals("minecraft:test_flower", snapshot.world().idAt(12, 22, 32));
        assertEquals(NavBlockKind.LOG, snapshot.world().kindAt(10, 22, 30));
        assertEquals("minecraft:test_log", snapshot.world().idAt(10, 22, 30));
        assertEquals(NavBlockKind.WATER, snapshot.world().kindAt(12, 20, 30));
        assertEquals("minecraft:water", snapshot.world().idAt(12, 20, 30));
    }

    @Test
    void paletteIndexZeroIsNullAndOneIsTheFirstPaletteEntry() throws Exception {
        NavWorldSnapshot world = NavWorldSnapshot.builder(0, 0, 0, 2, 3, 1)
                .set(0, 0, 0, NavBlockKind.AIR, "minecraft:air")
                .set(1, 0, 0, NavBlockKind.UNLOADED, null)
                .build();
        NavPlayerState player = new NavPlayerState(0.5, 1.0, 0.5, 0.0F, 0.0F, true, 0, 1, 0);
        PerceptionFixture fixture = PerceptionFixture.parse(
                SyntheticFixture.json(world, player), "synthetic");

        assertEquals(java.util.List.of("minecraft:air"), fixture.metadata().palette());
        assertEquals("minecraft:air", fixture.snapshot().world().idAt(0, 0, 0));
        assertNull(fixture.snapshot().world().idAt(1, 0, 0));
    }
    @Test
    void cellOrderIsYThenZThenX() throws Exception {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(0, 0, 0, 2, 2, 2);
        for (int y = 0; y < 2; y++) {
            for (int z = 0; z < 2; z++) {
                for (int x = 0; x < 2; x++) {
                    builder.set(x, y, z, NavBlockKind.AIR, "minecraft:air");
                }
            }
        }
        builder.set(0, 0, 0, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(1, 0, 0, NavBlockKind.WATER, "minecraft:water");
        builder.set(0, 0, 1, NavBlockKind.LAVA, "minecraft:lava");
        builder.set(0, 1, 0, NavBlockKind.LOG, "minecraft:oak_log");
        NavPlayerState player = new NavPlayerState(0.5, 0.0, 0.5, 0.0F, 0.0F, true, 0, 0, 0);
        PerceptionFixture fixture = PerceptionFixture.parse(
                SyntheticFixture.json(builder.build(), player), "synthetic");
        NavWorldSnapshot world = fixture.snapshot().world();

        assertEquals("minecraft:stone", world.idAt(0, 0, 0));
        assertEquals("minecraft:water", world.idAt(1, 0, 0));
        assertEquals("minecraft:lava", world.idAt(0, 0, 1));
        assertEquals("minecraft:oak_log", world.idAt(0, 1, 0));
    }

    @Test
    void rejectsMalformedHeaderFields() {
        assertRejected(modified(object -> object.addProperty("version", 2)));
        assertRejected(modified(object -> object.addProperty("format", "other")));
        assertRejected(modified(object -> object.addProperty("size", 32)));
        assertRejected(modified(object -> object.addProperty("size", 66)));
        assertRejected(modified(object -> object.addProperty("cell_order", "x,y,z")));
        assertRejected(modified(object -> object.addProperty("cell_count", 26)));
        assertRejected(modified(object -> object.addProperty("dimension", 1)));
        assertRejected(modified(object -> object.addProperty("time_of_day", 1.5)));
        assertRejected(modified(object -> object.addProperty("health", "20")));
    }

    @Test
    void rejectsMalformedDimsAndPlayer() {
        assertRejected(modified(object -> object.getAsJsonObject("dims").addProperty("x", 0)));
        assertRejected(modified(object -> object.getAsJsonObject("dims").addProperty("x", 66)));
        assertRejected(modified(object -> object.getAsJsonObject("dims").addProperty("x", 2)));
        assertRejected(modified(object -> object.getAsJsonObject("min").addProperty("x", "ten")));
        assertRejected(modified(object -> object.getAsJsonObject("player").addProperty("name", "someone")));
        assertRejected(modified(object -> object.getAsJsonObject("player").addProperty("uuid", "x")));
        assertRejected(modified(object -> object.getAsJsonObject("player").addProperty("on_ground", "yes")));
        assertRejected(modified(object -> object.getAsJsonObject("player").getAsJsonObject("foot")
                .addProperty("x", 0)));
        assertRejected(modified(object -> {
            object.getAsJsonObject("player").addProperty("x", 100.5);
            object.getAsJsonObject("player").addProperty("y", 100.0);
            object.getAsJsonObject("player").addProperty("z", 100.5);
            JsonObject foot = object.getAsJsonObject("player").getAsJsonObject("foot");
            foot.addProperty("x", 100);
            foot.addProperty("y", 100);
            foot.addProperty("z", 100);
        }));
    }

    @Test
    void rejectsMalformedPaletteKindsAndCells() {
        assertRejected(modified(object -> {
            JsonArray palette = object.getAsJsonArray("palette");
            palette.add(palette.get(0).getAsString());
        }));
        assertRejected(modified(object -> object.getAsJsonArray("palette").add("")));
        assertRejected(modified(object -> object.getAsJsonArray("kinds").set(
                4, new JsonPrimitive("stone"))));
        assertRejected(modified(object -> object.getAsJsonArray("kinds").remove(0)));
        assertRejected(modified(object -> {
            JsonArray cell = new JsonArray();
            cell.add(99);
            cell.add(0);
            object.getAsJsonArray("cells").set(0, cell);
        }));
        assertRejected(modified(object -> {
            JsonArray cell = new JsonArray();
            cell.add(0);
            cell.add(99);
            object.getAsJsonArray("cells").set(0, cell);
        }));
        assertRejected(modified(object -> {
            JsonArray cell = new JsonArray();
            cell.add(0);
            object.getAsJsonArray("cells").set(0, cell);
        }));
        assertRejected(modified(object -> object.getAsJsonArray("cells").remove(0)));
    }

    @Test
    void rejectsNonJsonAndNonGzipInput() throws Exception {
        assertThrows(
                PerceptionFixture.FixtureFormatException.class,
                () -> PerceptionFixture.parse("[]", "synthetic"));
        assertThrows(
                PerceptionFixture.FixtureFormatException.class,
                () -> PerceptionFixture.parse("{", "synthetic"));
        assertThrows(
                PerceptionFixture.FixtureFormatException.class,
                () -> PerceptionFixture.parse("", "synthetic"));

        Path plain = temporaryDirectory.resolve("plain.json");
        Files.writeString(plain, "not gzip", StandardCharsets.UTF_8);
        assertThrows(PerceptionFixture.FixtureFormatException.class, () -> PerceptionFixture.load(plain));
        assertThrows(
                IOException.class,
                () -> PerceptionFixture.load(temporaryDirectory.resolve("missing.json.gz")));
    }

    private static String modified(Consumer<JsonObject> change) {
        JsonObject object = SyntheticFixture.object(smallWorld(), player());
        change.accept(object);
        return object.toString();
    }

    private static void assertRejected(String json) {
        assertThrows(
                PerceptionFixture.FixtureFormatException.class,
                () -> PerceptionFixture.parse(json, "synthetic"));
    }

    private static NavPlayerState player() {
        return new NavPlayerState(11.5, 21.0, 31.5, 90.0F, -12.5F, true, 11, 21, 31);
    }

    private static NavWorldSnapshot smallWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(10, 20, 30, 3, 3, 3);
        for (int y = 20; y <= 22; y++) {
            for (int z = 30; z <= 32; z++) {
                for (int x = 10; x <= 12; x++) {
                    builder.set(x, y, z, NavBlockKind.AIR, "minecraft:air");
                }
            }
        }
        builder.set(11, 20, 31, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(10, 20, 30, NavBlockKind.UNLOADED, null);
        builder.set(12, 22, 32, NavBlockKind.PASSABLE, "minecraft:test_flower");
        builder.set(10, 22, 30, NavBlockKind.LOG, "minecraft:test_log");
        builder.set(12, 20, 30, NavBlockKind.WATER, "minecraft:water");
        return builder.build();
    }
}
