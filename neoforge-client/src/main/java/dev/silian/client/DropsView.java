package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Bounded, read-only view of nearby dropped items. No item UUID, owner or NBT
 * is exposed; the optional {@code stand} is a foot position from which the
 * drop can be picked up, produced by the existing pickup stand planner.
 *
 * <p>Each item additionally reports the L2-computed {@code distance} from the
 * player and, only when the caller set {@code check_return}, a
 * {@code returnable} flag from the bounded return-path BFS (no virtual block
 * removal). Items are ordered by distance ascending by L2; L1 must keep that
 * order. An item without a safe stand keeps its measured drop coordinates,
 * {@code stand=null} and (when checked) {@code returnable=false}; no stand
 * coordinate is fabricated.
 */
public record DropsView(double radius, List<String> filter, List<Item> items, boolean truncated) {
    public DropsView {
        filter = filter == null ? null : List.copyOf(filter);
        items = List.copyOf(items);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("radius", radius);
        if (filter == null) {
            json.add("filter", JsonNull.INSTANCE);
        } else {
            JsonArray filterArray = new JsonArray();
            for (String id : filter) {
                filterArray.add(id);
            }
            json.add("filter", filterArray);
        }
        JsonArray itemArray = new JsonArray();
        for (Item item : items) {
            itemArray.add(item.toJson());
        }
        json.add("items", itemArray);
        json.addProperty("truncated", truncated);
        return json;
    }

    public record Item(
            String id,
            int count,
            double x,
            double y,
            double z,
            NavPoint stand,
            double distance,
            Boolean returnable) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("id", id);
            json.addProperty("count", count);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            if (stand == null) {
                json.add("stand", JsonNull.INSTANCE);
            } else {
                JsonObject standJson = new JsonObject();
                standJson.addProperty("x", stand.x());
                standJson.addProperty("y", stand.y());
                standJson.addProperty("z", stand.z());
                json.add("stand", standJson);
            }
            json.addProperty("distance", distance);
            if (returnable != null) {
                json.addProperty("returnable", returnable);
            }
            return json;
        }
    }
}
