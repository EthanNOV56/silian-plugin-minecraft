package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Additive payload for the seventh status view, {@code views.stand}. Given one
 * world point it reports the nearest original-world standable foot cell chosen
 * by {@link StandFinder}. Coordinates and distances are for L1 planning only;
 * they must never be forwarded to L0.
 *
 * <p>A soft failure is a normal 200 payload: {@code error} is
 * {@code no_stand} when the bounded search found no stand and
 * {@code out_of_range} when the requested point is outside the loaded snapshot
 * (or the snapshot needed for a return check exceeds its axis bound).
 * {@code returnable}/{@code path_length} are {@code null} unless the caller set
 * {@code check_return}; the check is one read-only nav-v2 A* plan from the
 * returned stand back to the current player foot. {@code truncated} reports an
 * explicit node/time/path budget status from that search (unproven stands are
 * conservatively {@code returnable=false}).
 */
public record StandView(
        NavPoint stand,
        Double distance,
        Boolean returnable,
        Integer pathLength,
        boolean truncated,
        String error) {
    static final String NO_STAND = "no_stand";
    static final String OUT_OF_RANGE = "out_of_range";

    static StandView noStand() {
        return new StandView(null, null, null, null, false, NO_STAND);
    }

    static StandView outOfRange() {
        return new StandView(null, null, null, null, false, OUT_OF_RANGE);
    }

    static StandView found(
            NavPoint stand,
            double distance,
            Boolean returnable,
            Integer pathLength,
            boolean truncated) {
        return new StandView(stand, distance, returnable, pathLength, truncated, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        if (stand == null) {
            json.add("stand", JsonNull.INSTANCE);
        } else {
            JsonObject standJson = new JsonObject();
            standJson.addProperty("x", stand.x());
            standJson.addProperty("y", stand.y());
            standJson.addProperty("z", stand.z());
            json.add("stand", standJson);
        }
        addNullable(json, "distance", distance);
        addNullable(json, "returnable", returnable);
        addNullable(json, "path_length", pathLength);
        json.addProperty("truncated", truncated);
        addNullable(json, "error", error);
        return json;
    }

    private static void addNullable(JsonObject json, String name, Number value) {
        if (value == null) {
            json.add(name, JsonNull.INSTANCE);
        } else {
            json.addProperty(name, value);
        }
    }

    private static void addNullable(JsonObject json, String name, Boolean value) {
        if (value == null) {
            json.add(name, JsonNull.INSTANCE);
        } else {
            json.addProperty(name, value);
        }
    }

    private static void addNullable(JsonObject json, String name, String value) {
        if (value == null) {
            json.add(name, JsonNull.INSTANCE);
        } else {
            json.addProperty(name, value);
        }
    }
}
