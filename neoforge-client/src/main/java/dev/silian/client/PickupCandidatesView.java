package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Read-only pickup-candidate facts for {@code views.pickup_candidates}. This is
 * the item-drop fact source L1/L0 can inspect before deciding whether to call
 * the pickup primitive at all; it never starts navigation, clicks or pickup.
 *
 * <p>Each item reports the L2-computed distance, whether vanilla's inflated
 * player box already reaches it ({@code in_pickup_range}), whether the existing
 * stand planner found a safe stand ({@code stand}), whether the inventory can
 * accept that item id ({@code can_accept}) and a stable {@code reason}:
 * {@code inventory_full} (cannot accept), {@code no_stand} (no safe stand),
 * {@code in_pickup_range} or {@code walkable}. {@code can_pickup} is true when
 * the drop is reachable and acceptable now. No item UUID/NBT is exposed.
 */
public record PickupCandidatesView(
        double radius,
        List<String> filter,
        List<Item> items,
        int freeSlots,
        boolean inventoryFull,
        boolean truncated) {
    public PickupCandidatesView {
        filter = filter == null ? null : List.copyOf(filter);
        items = List.copyOf(items);
    }

    static PickupCandidatesView empty(
            double radius, List<String> filter, int freeSlots, boolean inventoryFull, boolean truncated) {
        return new PickupCandidatesView(radius, filter, List.of(), freeSlots, inventoryFull, truncated);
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
        json.addProperty("free_slots", freeSlots);
        json.addProperty("inventory_full", inventoryFull);
        json.addProperty("truncated", truncated);
        return json;
    }

    public record Item(
            String id,
            int count,
            double x,
            double y,
            double z,
            double distance,
            boolean inPickupRange,
            boolean canPickup,
            NavPoint stand,
            boolean canAccept,
            String reason) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("id", id);
            json.addProperty("count", count);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("distance", distance);
            json.addProperty("in_pickup_range", inPickupRange);
            json.addProperty("can_pickup", canPickup);
            if (stand == null) {
                json.add("stand", JsonNull.INSTANCE);
            } else {
                JsonObject standJson = new JsonObject();
                standJson.addProperty("x", stand.x());
                standJson.addProperty("y", stand.y());
                standJson.addProperty("z", stand.z());
                json.add("stand", standJson);
            }
            json.addProperty("can_accept", canAccept);
            json.addProperty("reason", reason);
            return json;
        }
    }
}
