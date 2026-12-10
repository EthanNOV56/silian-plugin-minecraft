package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Test-only builder for small synthetic perception fixtures. It mirrors the
 * documented fixture layout (1-based palette, 0 = null id, y,z,x cell order)
 * without using real coordinates or the local captured fixture.
 */
final class SyntheticFixture {
    static final int DEFAULT_SIZE = SceneProbe.MIN_PERCEPTION_SIZE;

    private SyntheticFixture() {}

    static JsonObject object(NavWorldSnapshot world, NavPlayerState player) {
        return object(world, player, DEFAULT_SIZE, "minecraft:test", "minecraft:test_biome");
    }

    static JsonObject object(
            NavWorldSnapshot world,
            NavPlayerState player,
            int size,
            String dimension,
            String biome) {
        if (world == null || player == null) {
            throw new IllegalArgumentException("world and player are required");
        }
        Map<String, Integer> palette = new LinkedHashMap<>();
        for (int y = world.minY(); y <= world.maxY(); y++) {
            for (int z = world.minZ(); z <= world.maxZ(); z++) {
                for (int x = world.minX(); x <= world.maxX(); x++) {
                    String id = world.idAt(x, y, z);
                    if (id != null) {
                        palette.putIfAbsent(id, palette.size() + 1);
                    }
                }
            }
        }

        JsonObject object = new JsonObject();
        object.addProperty("version", PerceptionFixture.VERSION);
        object.addProperty("format", PerceptionFixture.FORMAT);
        object.addProperty("size", size);
        JsonObject min = new JsonObject();
        min.addProperty("x", world.minX());
        min.addProperty("y", world.minY());
        min.addProperty("z", world.minZ());
        object.add("min", min);
        JsonObject dims = new JsonObject();
        dims.addProperty("x", world.sizeX());
        dims.addProperty("y", world.sizeY());
        dims.addProperty("z", world.sizeZ());
        object.add("dims", dims);

        JsonObject playerJson = new JsonObject();
        playerJson.addProperty("x", player.x());
        playerJson.addProperty("y", player.y());
        playerJson.addProperty("z", player.z());
        playerJson.addProperty("yaw", player.yaw());
        playerJson.addProperty("pitch", player.pitch());
        playerJson.addProperty("on_ground", player.onGround());
        JsonObject foot = new JsonObject();
        foot.addProperty("x", player.footX());
        foot.addProperty("y", player.footY());
        foot.addProperty("z", player.footZ());
        playerJson.add("foot", foot);
        object.add("player", playerJson);

        object.addProperty("dimension", dimension);
        object.addProperty("biome", biome);
        object.addProperty("time_of_day", 6000L);
        object.addProperty("weather", "clear");
        object.addProperty("health", 20.0);
        object.addProperty("food", 20);

        JsonArray paletteJson = new JsonArray();
        for (String id : palette.keySet()) {
            paletteJson.add(id);
        }
        object.add("palette", paletteJson);

        JsonArray kindsJson = new JsonArray();
        for (NavBlockKind kind : NavBlockKind.values()) {
            kindsJson.add(kind.name().toLowerCase(Locale.ROOT));
        }
        object.add("kinds", kindsJson);
        object.addProperty("cell_order", PerceptionFixture.CELL_ORDER);
        object.addProperty("cell_count", world.volume());

        JsonArray cells = new JsonArray();
        for (int y = world.minY(); y <= world.maxY(); y++) {
            for (int z = world.minZ(); z <= world.maxZ(); z++) {
                for (int x = world.minX(); x <= world.maxX(); x++) {
                    String id = world.idAt(x, y, z);
                    JsonArray cell = new JsonArray();
                    cell.add(world.kindAt(x, y, z).ordinal());
                    cell.add(id == null ? 0 : palette.get(id));
                    cells.add(cell);
                }
            }
        }
        object.add("cells", cells);
        return object;
    }

    static String json(NavWorldSnapshot world, NavPlayerState player) {
        return object(world, player).toString();
    }

    static String json(NavWorldSnapshot world, NavPlayerState player, int size) {
        return object(world, player, size, "minecraft:test", "minecraft:test_biome").toString();
    }

    static Path writeGzip(Path directory, String fileName, String json) throws IOException {
        Files.createDirectories(directory);
        Path path = directory.resolve(fileName);
        try (OutputStream raw = Files.newOutputStream(path);
                GZIPOutputStream gzip = new GZIPOutputStream(raw)) {
            gzip.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return path;
    }

    static List<String> kindNames() {
        return java.util.Arrays.stream(NavBlockKind.values())
                .map(kind -> kind.name().toLowerCase(Locale.ROOT))
                .toList();
    }
}
