package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Read-only {@code views.farm} payload. It is built from a bounded
 * {@link FarmScan} around the player: crops, farmland, nearby water and farm
 * animals, plus the light sample at the player and a ready-crop count. No
 * action, navigation, inventory write or unbounded search happens here.
 *
 * <p>The view is additive: the existing status JSON is unchanged, and callers
 * that do not request {@code views.farm} never see the key. A blocked or
 * immature crop carries {@code ready=false} with {@code reason=not_ready};
 * absent crops make the top-level reason {@code no_crops}, and a scan with
 * crops but none ready reports {@code no_ready_crops}.
 */
public record FarmView(
        double radius,
        List<Crop> crops,
        List<Soil> soil,
        List<Water> water,
        List<Animal> animals,
        Light light,
        int ready,
        String reason,
        boolean truncated) {
    public FarmView {
        crops = crops == null ? List.of() : List.copyOf(crops);
        soil = soil == null ? List.of() : List.copyOf(soil);
        water = water == null ? List.of() : List.copyOf(water);
        animals = animals == null ? List.of() : List.copyOf(animals);
    }

    /** One crop block and its local soil/water/light/visibility facts. */
    public record Crop(
            int x,
            int y,
            int z,
            String block,
            int age,
            int maxAge,
            double growth,
            boolean ready,
            String reason,
            boolean bonemeal,
            String harvestMode,
            String soil,
            int moisture,
            boolean hydrated,
            double waterDistance,
            int light,
            int skyLight,
            int blockLight,
            double distance,
            boolean inReach,
            boolean visible) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("block", block);
            json.addProperty("age", age);
            json.addProperty("max_age", maxAge);
            json.addProperty("growth", growth);
            json.addProperty("ready", ready);
            json.addProperty("reason", reason);
            json.addProperty("bonemeal", bonemeal);
            json.addProperty("harvest_mode", harvestMode);
            json.addProperty("soil", soil);
            json.addProperty("moisture", moisture);
            json.addProperty("hydrated", hydrated);
            json.addProperty("water_distance", waterDistance);
            json.addProperty("light", light);
            json.addProperty("sky_light", skyLight);
            json.addProperty("block_light", blockLight);
            json.addProperty("distance", distance);
            json.addProperty("in_reach", inReach);
            json.addProperty("visible", visible);
            return json;
        }
    }

    /** One farmland block; {@code crop} is the block id directly above, or null. */
    public record Soil(
            int x,
            int y,
            int z,
            String block,
            int moisture,
            boolean hydrated,
            double waterDistance,
            String crop,
            int light,
            double distance) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("block", block);
            json.addProperty("moisture", moisture);
            json.addProperty("hydrated", hydrated);
            json.addProperty("water_distance", waterDistance);
            json.addProperty("crop", crop);
            json.addProperty("light", light);
            json.addProperty("distance", distance);
            return json;
        }
    }

    /** One water fluid block inside the bounded farm radius. */
    public record Water(int x, int y, int z, String block, double distance) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("block", block);
            json.addProperty("distance", distance);
            return json;
        }
    }

    /**
     * One farm animal. {@code food} is the currently held main-hand item id
     * (null when empty) and {@code can_feed} only says that item is accepted
     * by this animal; it is not a breeding decision.
     */
    public record Animal(
            int entityId,
            String type,
            boolean baby,
            int age,
            boolean cooldown,
            boolean inLove,
            int inLoveTicks,
            boolean breedable,
            boolean canFeed,
            String food,
            double distance,
            boolean inReach,
            boolean visible) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("entity_id", entityId);
            json.addProperty("type", type);
            json.addProperty("baby", baby);
            json.addProperty("age", age);
            json.addProperty("cooldown", cooldown);
            json.addProperty("in_love", inLove);
            json.addProperty("in_love_ticks", inLoveTicks);
            json.addProperty("breedable", breedable);
            json.addProperty("can_feed", canFeed);
            json.addProperty("food", food);
            json.addProperty("distance", distance);
            json.addProperty("in_reach", inReach);
            json.addProperty("visible", visible);
            return json;
        }
    }

    /** Growth-relevant light sample at the player's foot block. */
    public record Light(int level, int sky, int block) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("level", level);
            json.addProperty("sky", sky);
            json.addProperty("block", block);
            return json;
        }
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("radius", radius);
        JsonArray cropArray = new JsonArray();
        for (Crop crop : crops) {
            cropArray.add(crop.toJson());
        }
        json.add("crops", cropArray);
        JsonArray soilArray = new JsonArray();
        for (Soil entry : soil) {
            soilArray.add(entry.toJson());
        }
        json.add("soil", soilArray);
        JsonArray waterArray = new JsonArray();
        for (Water entry : water) {
            waterArray.add(entry.toJson());
        }
        json.add("water", waterArray);
        JsonArray animalArray = new JsonArray();
        for (Animal animal : animals) {
            animalArray.add(animal.toJson());
        }
        json.add("animals", animalArray);
        json.add("light", light == null ? null : light.toJson());
        json.addProperty("ready", ready);
        json.addProperty("reason", reason);
        json.addProperty("truncated", truncated);
        return json;
    }
}
