package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Additive online/truncated observation facts and their no-coordinate shape. */
final class ObservationTest {

    @Test
    void legacyShapeKeepsAnEmptyOnlineListAndNoTruncation() {
        Observation observation = new Observation(
                List.of(new Observation.NearbyPlayer(
                        "killer", UUID.fromString("11111111-1111-1111-1111-111111111111"),
                        12.0, 1.0, 2.0, 3.0)),
                "minecraft:iron_sword",
                1,
                6000L,
                "minecraft:overworld");
        JsonObject json = observation.toJson();

        assertTrue(json.get("online_players").isJsonArray());
        assertEquals(0, json.getAsJsonArray("online_players").size());
        assertFalse(json.get("truncated").getAsBoolean());
        assertEquals(1, json.getAsJsonArray("nearby_players").size());
    }

    @Test
    void onlineIdentityHasNoCoordinatesAndTruncationIsExplicit() {
        Observation observation = new Observation(
                List.of(),
                "minecraft:air",
                0,
                6000L,
                "minecraft:overworld",
                List.of(new Observation.OnlinePlayer(
                        "killer",
                        UUID.fromString("11111111-1111-1111-1111-111111111111"))),
                true);
        JsonObject json = observation.toJson();
        JsonArray online = json.getAsJsonArray("online_players");
        assertEquals(1, online.size());
        JsonObject first = online.get(0).getAsJsonObject();
        assertEquals(
                java.util.Set.of("name", "uuid"),
                first.keySet());
        assertTrue(json.get("truncated").getAsBoolean());
        assertNull(json.get("x"));
    }
}
