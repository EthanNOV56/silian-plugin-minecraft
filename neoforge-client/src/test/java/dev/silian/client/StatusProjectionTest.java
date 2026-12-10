package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class StatusProjectionTest {
    @Test
    void singleplayerServerIsAlwaysNullEvenWithStaleLastServer() {
        assertNull(StatusProjection.serverFor("singleplayer", "127.0.0.1:25565", "127.0.0.1:25565"));
        assertEquals("current", StatusProjection.serverFor("multiplayer", "current", "last"));
        assertEquals("last", StatusProjection.serverFor("multiplayer", null, "last"));
        assertEquals("last", StatusProjection.serverFor("title", null, "last"));
    }

    @Test
    void modeAndScreenClassAreNarrow() {
        assertEquals("singleplayer", StatusProjection.mode(true, true));
        assertEquals("multiplayer", StatusProjection.mode(false, true));
        assertEquals("title", StatusProjection.mode(false, false));
        assertNull(StatusProjection.screenName(null));
        assertEquals("FakeScreen", StatusProjection.screenName(new FakeScreen()));
    }

    @Test
    void clientStatusCarriesSingleplayerWorldFieldsAndNullServer() {
        WorldStatus world = new WorldStatus(
                WorldStatus.LOADED,
                "singleplayer",
                "world-1",
                "World One",
                true,
                true,
                null,
                4321L,
                false,
                true);
        ClientStatus status = new ClientStatus(
                "in_world",
                true,
                "SilianDev",
                UUID.fromString("12345678-1234-4321-8765-123456789abc"),
                StatusProjection.serverFor(world.mode(), "last", "last"),
                "minecraft:overworld",
                1.0,
                64.0,
                2.0,
                0.0F,
                0.0F,
                20.0F,
                20,
                null,
                "idle",
                null,
                null,
                world.mode(),
                world,
                true,
                "PauseScreen",
                new MovementStatus(MovementStatus.MOVING, "left", 750L));
        JsonObject json = status.toJson();
        assertTrue(json.get("server").isJsonNull());
        assertEquals("singleplayer", json.get("mode").getAsString());
        assertEquals("loaded", json.getAsJsonObject("world").get("state").getAsString());
        assertEquals("world-1", json.getAsJsonObject("world").get("id").getAsString());
        assertTrue(json.getAsJsonObject("world").get("published").getAsBoolean());
        assertTrue(json.get("paused").getAsBoolean());
        assertEquals("PauseScreen", json.get("screen").getAsString());
        JsonObject movement = json.getAsJsonObject("movement");
        assertEquals("moving", movement.get("state").getAsString());
        assertEquals("left", movement.get("direction").getAsString());
        assertEquals(750L, movement.get("remaining_ms").getAsLong());
        assertTrue(json.get("alive").isJsonNull(),
                "the legacy constructor must not invent a respawn fact");
        assertTrue(json.get("since_respawn_ticks").isJsonNull());

        JsonObject full = world.toJson();
        assertEquals("loaded", full.get("state").getAsString());
        assertFalse(full.has("published"));
        assertTrue(world.toSummaryJson().get("published").getAsBoolean());
    }

    private static final class FakeScreen {}
}
