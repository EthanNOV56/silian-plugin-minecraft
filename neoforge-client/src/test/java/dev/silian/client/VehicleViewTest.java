package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

final class VehicleViewTest {
    @Test
    void nearbyBoatFactSerializesStableBoundedFields() {
        VehicleFact boat = VehicleFixtures.boat(41)
                .passengers(1)
                .seats(2)
                .distance(3.456)
                .build();
        JsonObject json = boat.toJson();
        assertEquals(26, json.keySet().size());
        assertEquals(41, json.get("entity_id").getAsInt());
        assertEquals("minecraft:boat", json.get("type").getAsString());
        assertEquals("oak", json.get("variant").getAsString());
        assertEquals("boat", json.get("kind").getAsString());
        assertTrue(json.get("supported").getAsBoolean());
        assertTrue(json.get("rideable").getAsBoolean());
        assertEquals(2, json.get("seats").getAsInt());
        assertTrue(json.get("occupied").getAsBoolean());
        assertEquals(1, json.get("passengers").getAsInt());
        assertTrue(json.get("seat").isJsonNull());
        assertTrue(json.get("health").isJsonNull());
        assertTrue(json.get("max_health").isJsonNull());
        assertTrue(json.get("damage").isJsonNull());
        assertEquals(0.0, json.get("speed").getAsDouble());
        assertEquals(10.0, json.get("x").getAsDouble());
        assertEquals(64.0, json.get("y").getAsDouble());
        assertEquals(10.0, json.get("z").getAsDouble());
        assertEquals(3.456, json.get("distance").getAsDouble());
        assertTrue(json.get("in_reach").getAsBoolean());
        assertTrue(json.get("on_rail").isJsonNull());
        assertFalse(json.get("in_water").isJsonNull());
        assertTrue(json.get("in_water").getAsBoolean());
        assertTrue(json.get("has_fuel").isJsonNull());
        assertTrue(json.get("tamed").isJsonNull());
        assertTrue(json.get("saddled").isJsonNull());
        assertFalse(json.get("controllable").getAsBoolean());
        assertTrue(json.get("control_reason").isJsonNull());
    }

    @Test
    void minecartFactsCarryRailAndFurnaceFuel() {
        JsonObject cart = VehicleFixtures.furnaceMinecart(9).build().toJson();
        assertEquals("minecart", cart.get("kind").getAsString());
        assertTrue(cart.get("on_rail").getAsBoolean());
        assertTrue(cart.get("has_fuel").getAsBoolean());
        assertFalse(cart.get("rideable").getAsBoolean());
        assertTrue(cart.get("variant").isJsonNull());
        assertTrue(cart.get("health").isJsonNull());
        assertEquals(0.0, cart.get("damage").getAsDouble());

        JsonObject plain = VehicleFixtures.minecart(10).build().toJson();
        assertTrue(plain.get("rideable").getAsBoolean());
        assertTrue(plain.get("has_fuel").isJsonNull());
    }

    @Test
    void horseFactsCarryHealthAndSaddleGate() {
        VehicleFact horse = VehicleFixtures.horse(12).saddled(false).build();
        JsonObject json = horse.toJson();
        assertEquals(24.0, json.get("health").getAsDouble());
        assertEquals(30.0, json.get("max_health").getAsDouble());
        assertTrue(json.get("tamed").getAsBoolean());
        assertFalse(json.get("saddled").getAsBoolean());
        assertTrue(json.get("on_rail").isJsonNull());
        assertFalse(json.get("in_water").getAsBoolean());
    }

    @Test
    void mountedFactCarriesSeatAndControlGate() {
        VehicleFact mounted = VehicleFixtures.seated(
                VehicleFixtures.pig(7).build(), 0, false, "no_steering_item");
        JsonObject json = mounted.toJson();
        assertEquals(0, json.get("seat").getAsInt());
        assertFalse(json.get("controllable").getAsBoolean());
        assertEquals("no_steering_item", json.get("control_reason").getAsString());
    }

    @Test
    void availableViewSerializesCurrentNearbyAndControls() {
        VehicleFact current = VehicleFixtures.seated(VehicleFixtures.boat(5).build(), 0, true, null);
        VehicleFact nearby = VehicleFixtures.minecart(6).build();
        VehicleView view = new VehicleView(
                true,
                null,
                true,
                current.type(),
                current.seat(),
                current,
                List.of(nearby),
                8.0,
                4,
                true,
                new VehicleControls(true, true, false, false, false, true, 250L),
                VehicleStatus.MOUNTED,
                null);
        JsonObject json = view.toJson();
        assertEquals(13, json.keySet().size());
        assertTrue(json.get("available").getAsBoolean());
        assertTrue(json.get("reason").isJsonNull());
        assertTrue(json.get("mounted").getAsBoolean());
        assertEquals("minecraft:boat", json.get("type").getAsString());
        assertEquals(0, json.get("seat").getAsInt());
        assertEquals(2, json.getAsJsonObject("current").get("seats").getAsInt());
        assertEquals(1, json.getAsJsonArray("nearby").size());
        assertEquals(8.0, json.get("radius").getAsDouble());
        assertEquals(4, json.get("max_candidates").getAsInt());
        assertTrue(json.get("truncated").getAsBoolean());
        JsonObject controls = json.getAsJsonObject("controls");
        assertTrue(controls.get("active").getAsBoolean());
        assertTrue(controls.get("forward").getAsBoolean());
        assertTrue(controls.get("jump").getAsBoolean());
        assertEquals(250, controls.get("remaining_ms").getAsLong());
        assertEquals("mounted", json.get("state").getAsString());
        assertTrue(json.get("last_reason").isJsonNull());
    }

    @Test
    void unavailableViewKeepsReasonAndNoFacts() {
        VehicleView view = VehicleView.unavailable(
                VehicleController.REASON_SCREEN_OPEN,
                8.0,
                8,
                VehicleControls.NONE,
                VehicleStatus.IDLE,
                "no_vehicle");
        JsonObject json = view.toJson();
        assertFalse(json.get("available").getAsBoolean());
        assertEquals("screen_open", json.get("reason").getAsString());
        assertFalse(json.get("mounted").getAsBoolean());
        assertTrue(json.get("type").isJsonNull());
        assertTrue(json.get("seat").isJsonNull());
        assertTrue(json.get("current").isJsonNull());
        assertEquals(0, json.getAsJsonArray("nearby").size());
        assertFalse(json.get("truncated").getAsBoolean());
        assertEquals("no_vehicle", json.get("last_reason").getAsString());
    }

    @Test
    void idleStatusSerializesEveryContractKey() {
        JsonObject json = VehicleStatus.idle().toJson();
        assertEquals(10, json.keySet().size());
        assertEquals("idle", json.get("state").getAsString());
        assertEquals("none", json.get("action").getAsString());
        assertFalse(json.get("mounted").getAsBoolean());
        assertTrue(json.get("entity_id").isJsonNull());
        assertTrue(json.get("type").isJsonNull());
        assertTrue(json.get("variant").isJsonNull());
        assertTrue(json.get("seat").isJsonNull());
        assertFalse(json.getAsJsonObject("controls").get("active").getAsBoolean());
        assertTrue(json.get("reason").isJsonNull());
        assertTrue(json.get("error").isJsonNull());
    }
}
