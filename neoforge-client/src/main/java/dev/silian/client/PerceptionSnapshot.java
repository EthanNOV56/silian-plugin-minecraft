package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Base64;
import java.util.List;

/**
 * Read-only raw perception cube. The JSON deliberately contains only block
 * registry ids, coarse kinds and player pose/status; it never contains player
 * names/UUIDs, chat, block entity/container contents or NBT.
 */
public record PerceptionSnapshot(
        int version,
        String format,
        int size,
        Min min,
        Dims dims,
        Player player,
        String dimension,
        String biome,
        long timeOfDay,
        String weather,
        double health,
        int food,
        List<String> palette,
        List<String> kinds,
        String cells) {
    public static final int VERSION = 1;
    public static final String FORMAT = "mcps-v1-zlib-base64";

    public PerceptionSnapshot {
        format = format == null || format.isBlank() ? FORMAT : format;
        min = min == null ? new Min(0, 0, 0) : min;
        dims = dims == null ? new Dims(0, 0, 0) : dims;
        player = player == null ? new Player(0.0, 0.0, 0.0, 0.0, 0.0, false, new Foot(0, 0, 0)) : player;
        dimension = dimension == null ? "" : dimension;
        biome = biome == null ? "" : biome;
        weather = weather == null ? "clear" : weather;
        palette = palette == null ? List.of() : List.copyOf(palette);
        kinds = kinds == null ? List.of() : List.copyOf(kinds);
        cells = cells == null ? "" : cells;
    }

    /** Build one immutable snapshot from a cube captured on the client thread. */
    static PerceptionSnapshot from(
            NavSnapshot snapshot,
            int size,
            String dimension,
            String biome,
            long timeOfDay,
            String weather,
            double health,
            int food) throws PerceptionSnapshotCodec.SnapshotTooLargeException {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            throw new IllegalArgumentException("snapshot must contain a world and player");
        }
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        PerceptionSnapshotCodec.Encoded encoded = PerceptionSnapshotCodec.encode(world);
        return new PerceptionSnapshot(
                VERSION,
                FORMAT,
                SceneProbe.normalizePerceptionSize(size),
                new Min(world.minX(), world.minY(), world.minZ()),
                new Dims(world.sizeX(), world.sizeY(), world.sizeZ()),
                new Player(
                        player.x(),
                        player.y(),
                        player.z(),
                        player.yaw(),
                        player.pitch(),
                        player.onGround(),
                        new Foot(player.footX(), player.footY(), player.footZ())),
                dimension,
                biome,
                timeOfDay,
                weather,
                health,
                food,
                encoded.palette(),
                PerceptionSnapshotCodec.kinds(),
                Base64.getEncoder().encodeToString(encoded.compressed()));
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("version", version);
        json.addProperty("format", format);
        json.addProperty("size", size);
        json.add("min", min.toJson());
        json.add("dims", dims.toJson());
        json.add("player", player.toJson());
        json.addProperty("dimension", dimension);
        json.addProperty("biome", biome);
        json.addProperty("time_of_day", timeOfDay);
        json.addProperty("weather", weather);
        json.addProperty("health", health);
        json.addProperty("food", food);
        JsonArray paletteJson = new JsonArray();
        for (String id : palette) {
            paletteJson.add(id);
        }
        json.add("palette", paletteJson);
        JsonArray kindsJson = new JsonArray();
        for (String kind : kinds) {
            kindsJson.add(kind);
        }
        json.add("kinds", kindsJson);
        json.addProperty("cells", cells);
        return json;
    }

    public record Min(int x, int y, int z) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }

    public record Dims(int x, int y, int z) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }

    public record Player(
            double x,
            double y,
            double z,
            double yaw,
            double pitch,
            boolean onGround,
            Foot foot) {
        public Player {
            foot = foot == null ? new Foot(0, 0, 0) : foot;
        }

        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("yaw", yaw);
            json.addProperty("pitch", pitch);
            json.addProperty("on_ground", onGround);
            json.add("foot", foot.toJson());
            return json;
        }
    }

    public record Foot(int x, int y, int z) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }
}
