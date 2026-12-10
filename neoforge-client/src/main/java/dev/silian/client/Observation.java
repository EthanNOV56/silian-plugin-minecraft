package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;

public record Observation(
        List<NearbyPlayer> nearbyPlayers,
        String selectedItemId,
        int selectedItemCount,
        long timeOfDay,
        String dimension,
        /** Authoritative tab-list online identities; no coordinates. */
        List<OnlinePlayer> onlinePlayers,
        /** True when nearby_players or online_players was capped. */
        boolean truncated) {
    /** Shape before the online/truncated facts were added. */
    public Observation(
            List<NearbyPlayer> nearbyPlayers,
            String selectedItemId,
            int selectedItemCount,
            long timeOfDay,
            String dimension) {
        this(nearbyPlayers, selectedItemId, selectedItemCount, timeOfDay, dimension,
                List.of(), false);
    }

    public Observation {
        nearbyPlayers = nearbyPlayers == null ? List.of() : List.copyOf(nearbyPlayers);
        onlinePlayers = onlinePlayers == null ? List.of() : List.copyOf(onlinePlayers);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        JsonArray players = new JsonArray();
        for (NearbyPlayer player : nearbyPlayers) {
            players.add(player.toJson());
        }
        json.add("nearby_players", players);
        JsonObject selectedItem = new JsonObject();
        selectedItem.addProperty("id", selectedItemId);
        selectedItem.addProperty("count", selectedItemCount);
        json.add("selected_item", selectedItem);
        json.addProperty("time_of_day", timeOfDay);
        json.addProperty("dimension", dimension);
        JsonArray online = new JsonArray();
        for (OnlinePlayer player : onlinePlayers) {
            online.add(player.toJson());
        }
        json.add("online_players", online);
        json.addProperty("truncated", truncated);
        return json;
    }

    /** Identity from the client tab list; deliberately no position. */
    public record OnlinePlayer(String name, UUID uuid) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("name", name);
            json.addProperty("uuid", uuid == null ? null : uuid.toString());
            return json;
        }
    }

    public record NearbyPlayer(String name, UUID uuid, double distance, double x, double y, double z) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("name", name);
            json.addProperty("uuid", uuid.toString());
            json.addProperty("distance", distance);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }
}
