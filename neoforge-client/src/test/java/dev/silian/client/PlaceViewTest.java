package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** M4b2 additive {@code views.place} JSON contract. */
final class PlaceViewTest {
    @Test
    void serializesAdditiveTargetAimReachHotbarAndLegacyFields() {
        PlaceView.Candidate aimed = new PlaceView.Candidate(
                        1,
                        64,
                        2,
                        Direction.UP,
                        new NavPoint(1, 63, 2),
                        new NavPoint(2, 64, 2),
                        2.1,
                        true,
                        null)
                .withAim(123.456, -45.678);
        PlaceView view = new PlaceView(
                "minecraft:crafting_table",
                "front",
                3.0,
                new PlaceView.Hotbar("minecraft:crafting_table", 4, false, 2),
                List.of(aimed),
                false);

        JsonObject json = view.toJson();
        assertEquals("minecraft:crafting_table", json.get("block").getAsString());
        assertEquals("front", json.get("direction").getAsString());
        assertEquals(3.0, json.get("reach").getAsDouble(), 0.0);
        assertFalse(json.get("truncated").getAsBoolean());

        JsonObject hotbar = json.getAsJsonObject("hotbar");
        assertEquals("minecraft:crafting_table", hotbar.get("item").getAsString());
        assertTrue(hotbar.get("in_hotbar").getAsBoolean());
        assertEquals(4, hotbar.get("slot").getAsInt());
        assertFalse(hotbar.get("offhand").getAsBoolean());
        assertEquals(2, hotbar.get("selected_slot").getAsInt());

        JsonObject candidate = json.getAsJsonArray("candidates").get(0).getAsJsonObject();
        assertEquals(1, candidate.get("x").getAsInt());
        assertEquals(64, candidate.get("y").getAsInt());
        assertEquals(2, candidate.get("z").getAsInt());
        JsonObject target = candidate.getAsJsonObject("target");
        assertEquals(1, target.get("x").getAsInt());
        assertEquals(64, target.get("y").getAsInt());
        assertEquals(2, target.get("z").getAsInt());
        assertEquals("up", candidate.get("face").getAsString());
        assertEquals(1, candidate.getAsJsonObject("support").get("x").getAsInt());
        assertEquals(2, candidate.getAsJsonObject("stand").get("x").getAsInt());
        assertTrue(candidate.get("has_los").getAsBoolean());
        assertEquals(2.1, candidate.get("distance").getAsDouble(), 0.0);
        assertEquals(123.46, candidate.get("yaw").getAsDouble(), 0.0);
        assertEquals(-45.68, candidate.get("pitch").getAsDouble(), 0.0);
        assertTrue(candidate.get("reason").isJsonNull());
    }

    @Test
    void offhandAndMissingItemAreDistinctHotbarFacts() {
        PlaceView offhandOnly = new PlaceView(
                "minecraft:stone",
                "front",
                3.0,
                new PlaceView.Hotbar("minecraft:stone", null, true, 0),
                List.of(),
                false);
        JsonObject hotbar = offhandOnly.toJson().getAsJsonObject("hotbar");
        assertTrue(hotbar.get("in_hotbar").getAsBoolean());
        assertTrue(hotbar.get("slot").isJsonNull());
        assertTrue(hotbar.get("offhand").getAsBoolean());

        PlaceView absent = new PlaceView(
                "minecraft:stone",
                "front",
                3.0,
                new PlaceView.Hotbar("minecraft:stone", null, false, 0),
                List.of(),
                false);
        JsonObject absentHotbar = absent.toJson().getAsJsonObject("hotbar");
        assertFalse(absentHotbar.get("in_hotbar").getAsBoolean());
        assertTrue(absentHotbar.get("slot").isJsonNull());
        assertFalse(absentHotbar.get("offhand").getAsBoolean());
    }

    @Test
    void legacyConstructorKeepsOldShapeAndEmitsNullAdditiveFacts() {
        PlaceView legacy = new PlaceView(
                "minecraft:stone",
                "front",
                List.of(new PlaceView.Candidate(
                        0,
                        64,
                        1,
                        Direction.UP,
                        new NavPoint(0, 63, 1),
                        null,
                        2.0,
                        true,
                        null)),
                false);

        JsonObject json = legacy.toJson();
        assertEquals(0.0, json.get("reach").getAsDouble(), 0.0);
        assertTrue(json.get("hotbar").isJsonNull());
        JsonObject candidate = json.getAsJsonArray("candidates").get(0).getAsJsonObject();
        assertTrue(candidate.get("yaw").isJsonNull());
        assertTrue(candidate.get("pitch").isJsonNull());
        assertEquals(0, candidate.getAsJsonObject("target").get("x").getAsInt());
    }
}
