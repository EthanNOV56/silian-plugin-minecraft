package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Bounded, read-only scene digest returned as {@code views.scene} by {@code POST /v1/status}. The
 * server never exposes player names, chat, UUIDs, chest contents or block
 * entities here; every list is capped by {@link SceneProbe}.
 */
public record SceneSummary(
        String dimension,
        String biome,
        long timeOfDay,
        String weather,
        Player player,
        double health,
        int food,
        Perception perception,
        List<BlockGroup> blocks,
        List<BlockGroup> hazards,
        List<Candidate> candidates,
        List<EntityInfo> entities) {
    public SceneSummary {
        dimension = dimension == null ? "" : dimension;
        biome = biome == null ? "" : biome;
        weather = weather == null ? "clear" : weather;
        player = player == null ? new Player(0.0, 0.0, 0.0, 0.0, 0.0) : player;
        perception = perception == null
                ? new Perception(SceneProbe.DEFAULT_PERCEPTION_SIZE, SceneProbe.PERCEPTION_MODE, 0)
                : perception;
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        hazards = hazards == null ? List.of() : List.copyOf(hazards);
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        entities = entities == null ? List.of() : List.copyOf(entities);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("dimension", dimension);
        // Biome is always a JSON string: unresolved biomes are "" rather than null.
        json.addProperty("biome", biome);
        json.addProperty("time_of_day", timeOfDay);
        json.addProperty("weather", weather);
        json.add("player", player.toJson());
        json.addProperty("health", health);
        json.addProperty("food", food);
        json.add("perception", perception.toJson());
        json.add("blocks", blockArray(blocks));
        json.add("hazards", blockArray(hazards));
        json.add("candidates", candidateArray(candidates));
        json.add("entities", entityArray(entities));
        return json;
    }

    private static JsonArray blockArray(List<BlockGroup> groups) {
        JsonArray array = new JsonArray();
        for (BlockGroup group : groups) {
            array.add(group.toJson());
        }
        return array;
    }

    private static JsonArray candidateArray(List<Candidate> candidates) {
        JsonArray array = new JsonArray();
        for (Candidate candidate : candidates) {
            array.add(candidate.toJson());
        }
        return array;
    }

    private static JsonArray entityArray(List<EntityInfo> entities) {
        JsonArray array = new JsonArray();
        for (EntityInfo entity : entities) {
            array.add(entity.toJson());
        }
        return array;
    }

    public record Player(double x, double y, double z, double yaw, double pitch) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("yaw", yaw);
            json.addProperty("pitch", pitch);
            return json;
        }
    }

    /**
     * How the block/hazard/candidate lists were derived: a player-centred
     * {@code size x size x size} cube, exposed faces only, reached through the
     * open component connected to the player.
     */
    public record Perception(int size, String mode, int connectedOpenCells) {
        public Perception {
            mode = mode == null || mode.isBlank() ? "exposed_connected" : mode;
            size = Math.max(0, size);
            connectedOpenCells = Math.max(0, connectedOpenCells);
        }

        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("size", size);
            json.addProperty("mode", mode);
            json.addProperty("connected_open_cells", connectedOpenCells);
            return json;
        }
    }

    /**
     * A grouped block/hazard count plus the nearest matching block position.
     *
     * <p>Block groups additionally expose at most four exposed coordinates in
     * {@code points}, nearest first (the scene probe fills them). {@code nearest}
     * keeps its legacy semantics and {@code points[0]} is the same coordinate;
     * hazard groups leave {@code points} empty and therefore also omit the key
     * from JSON, keeping their legacy shape unchanged. An empty list (for
     * example a manually built group) also omits {@code points} so the field is
     * purely additive.
     */
    public record BlockGroup(String id, String category, int count, Point nearest, List<Point> points) {
        public BlockGroup {
            points = points == null ? List.of() : List.copyOf(points);
        }

        public BlockGroup(String id, String category, int count, Point nearest) {
            this(id, category, count, nearest, List.of());
        }

        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("id", id);
            json.addProperty("category", category);
            json.addProperty("count", count);
            json.add("nearest", nearest.toJson());
            if (!points.isEmpty()) {
                JsonArray pointArray = new JsonArray();
                for (Point point : points) {
                    pointArray.add(point.toJson());
                }
                json.add("points", pointArray);
            }
            return json;
        }
    }

    public record Point(int x, int y, int z) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }

    /**
     * A standable, non-danger-adjacent foothold. {@code distance} is the 3D
     * distance from the player position to the block centre and {@code tags}
     * is a bounded subset of near_logs/near_ore/near_water/near_lava/open.
     */
    public record Candidate(int x, int y, int z, double distance, List<String> tags) {
        public Candidate {
            tags = tags == null ? List.of() : List.copyOf(tags);
        }

        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("distance", distance);
            JsonArray tagArray = new JsonArray();
            for (String tag : tags) {
                tagArray.add(tag);
            }
            json.add("tags", tagArray);
            return json;
        }
    }

    /** Nearby living entity digest; never includes names, UUIDs or chat. */
    public record EntityInfo(
            String type, String category, double distance, double x, double y, double z) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("type", type);
            json.addProperty("category", category);
            json.addProperty("distance", distance);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }
}
