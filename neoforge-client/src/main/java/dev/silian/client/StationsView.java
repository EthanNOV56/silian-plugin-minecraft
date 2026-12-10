package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * Read-only payload for the {@code views.stations} status view. The requested
 * radius is echoed once at the root; every station is a normal nearby loaded
 * block of one of the requested types, sorted by player distance and bounded
 * by {@link StationViewPlanner#MAX_STATIONS}. Coordinates and reach facts are
 * for L1 planning only and must not be forwarded to L0.
 *
 * <p>{@code usable} is exactly {@code in_range && has_los}; {@code stand} is
 * the existing {@link StandFinder} result for the station block and
 * {@code face} is an exposed face chosen by {@link BlockReachPlanner}.
 * {@code returnable} is present only when {@code check_return} ran (otherwise
 * null). {@code blocked_reason} follows the frozen priority
 * {@code unloaded > out_of_range > no_los > no_stand}.
 */
public record StationsView(double radius, List<Station> stations, boolean truncated) {
    public StationsView {
        stations = stations == null ? List.of() : List.copyOf(stations);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("radius", radius);
        JsonArray array = new JsonArray();
        for (Station station : stations) {
            array.add(station.toJson());
        }
        json.add("stations", array);
        json.addProperty("truncated", truncated);
        return json;
    }

    /** One station block and its read-only reach/use facts. */
    public record Station(
            String type,
            int x,
            int y,
            int z,
            double distance,
            boolean inRange,
            boolean hasLos,
            boolean usable,
            NavPoint stand,
            Direction face,
            Boolean returnable,
            String blockedReason) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("type", type);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("distance", distance);
            json.addProperty("in_range", inRange);
            json.addProperty("has_los", hasLos);
            json.addProperty("usable", usable);
            if (stand == null) {
                json.add("stand", JsonNull.INSTANCE);
            } else {
                JsonObject standJson = new JsonObject();
                standJson.addProperty("x", stand.x());
                standJson.addProperty("y", stand.y());
                standJson.addProperty("z", stand.z());
                json.add("stand", standJson);
            }
            json.addProperty("face", BlockReachResult.faceName(face));
            if (returnable == null) {
                json.add("returnable", JsonNull.INSTANCE);
            } else {
                json.addProperty("returnable", returnable);
            }
            json.addProperty("blocked_reason", blockedReason);
            return json;
        }
    }
}
