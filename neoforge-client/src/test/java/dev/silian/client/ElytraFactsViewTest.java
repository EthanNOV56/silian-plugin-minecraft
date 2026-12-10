package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

final class ElytraFactsViewTest {
    @Test
    void chestFactCarriesDurabilityAndVanillaFlyGate() {
        JsonObject json = ElytraItemFact.of(ElytraFixtures.elytraSlot(38, 100)).toJson();
        assertEquals(8, json.keySet().size());
        assertEquals(38, json.get("slot").getAsInt());
        assertEquals("minecraft:elytra", json.get("item").getAsString());
        assertEquals(1, json.get("count").getAsInt());
        assertFalse(json.get("empty").getAsBoolean());
        assertTrue(json.get("elytra").getAsBoolean());
        JsonObject durability = json.getAsJsonObject("durability");
        assertEquals(432, durability.get("max").getAsInt());
        assertEquals(332, durability.get("used").getAsInt());
        assertEquals(100, durability.get("remaining").getAsInt());
        assertTrue(json.get("fly_enabled").getAsBoolean());
        assertFalse(json.get("low_durability").getAsBoolean());
    }

    @Test
    void oneDurabilityPointIsNotFlyableAndSafetyFloorIsReported() {
        JsonObject one = ElytraItemFact.of(ElytraFixtures.elytraSlot(38, 1)).toJson();
        assertFalse(one.get("fly_enabled").getAsBoolean());
        assertTrue(one.get("low_durability").getAsBoolean());
        JsonObject two = ElytraItemFact.of(ElytraFixtures.elytraSlot(38, 2)).toJson();
        assertTrue(two.get("fly_enabled").getAsBoolean());
        assertTrue(two.get("low_durability").getAsBoolean());
        JsonObject ten = ElytraItemFact.of(ElytraFixtures.elytraSlot(38, 10)).toJson();
        assertTrue(ten.get("fly_enabled").getAsBoolean());
        assertFalse(ten.get("low_durability").getAsBoolean());
    }

    @Test
    void emptyChestAndNonElytraItemAreNotFlyable() {
        JsonObject empty = ElytraItemFact.empty(38).toJson();
        assertTrue(empty.get("empty").getAsBoolean());
        assertTrue(empty.get("item").isJsonNull());
        assertTrue(empty.get("durability").isJsonNull());
        assertFalse(empty.get("fly_enabled").getAsBoolean());

        InventorySlot chestplate =
                ElytraFixtures.inventorySlot(38, "minecraft:diamond_chestplate", 1, 528, 10);
        JsonObject plate = ElytraItemFact.of(chestplate).toJson();
        assertFalse(plate.get("elytra").getAsBoolean());
        assertFalse(plate.get("fly_enabled").getAsBoolean());
        assertFalse(plate.get("low_durability").getAsBoolean());
    }

    @Test
    void fireworkFactsExposeHotbarOffhandAndRocketState() {
        ElytraFireworks fireworks = new ElytraFireworks(
                5,
                3,
                List.of(new ElytraFireworks.Slot(2, 3)),
                2,
                0,
                2,
                true,
                true);
        JsonObject json = fireworks.toJson();
        assertEquals(9, json.keySet().size());
        assertEquals(5, json.get("total_count").getAsInt());
        assertEquals(3, json.get("hotbar_count").getAsInt());
        assertEquals(1, json.getAsJsonArray("hotbar_slots").size());
        assertEquals(2, json.getAsJsonArray("hotbar_slots").get(0).getAsJsonObject().get("slot").getAsInt());
        assertEquals(2, json.get("offhand_count").getAsInt());
        assertEquals(2, json.get("usable_slot").getAsInt());
        assertTrue(json.get("offhand").getAsBoolean());
        assertTrue(json.get("usable").getAsBoolean());
        assertTrue(json.get("rocket_active").getAsBoolean());
    }

    @Test
    void equipmentFactSerializesChestCountAndFireworks() {
        ElytraEquipment equipment = ElytraFixtures.equippedWithFireworks(200, 4, 3);
        JsonObject json = equipment.toJson();
        assertEquals(4, json.keySet().size());
        assertTrue(json.get("equipped").getAsBoolean());
        assertEquals(200, json.getAsJsonObject("chest")
                .getAsJsonObject("durability")
                .get("remaining")
                .getAsInt());
        assertEquals(1, json.get("elytra_count").getAsInt());
        assertEquals(3, json.getAsJsonObject("fireworks").get("total_count").getAsInt());
    }

    @Test
    void motionFactSerializesVelocityAltitudeAndBothFlightNames() {
        JsonObject json = ElytraFixtures.gliding().toJson();
        assertEquals(17, json.keySet().size());
        assertEquals(100.0, json.get("y").getAsDouble());
        assertTrue(json.get("on_ground").isJsonNull() == false);
        assertFalse(json.get("on_ground").getAsBoolean());
        assertTrue(json.get("gliding").getAsBoolean());
        assertTrue(json.get("fall_flying").getAsBoolean());
        assertEquals("fall_flying", json.get("pose").getAsString());
        assertEquals(20, json.get("fall_flying_ticks").getAsInt());
        assertEquals(36.0, json.get("altitude").getAsDouble());
        assertTrue(json.get("ground_distance").getAsDouble() > 0.0);
        JsonObject velocity = json.getAsJsonObject("velocity");
        assertEquals(-0.1, velocity.get("vertical").getAsDouble());
        assertEquals(5, velocity.keySet().size());
    }

    @Test
    void hazardsFactListsOnlyActionableCodesAndClearFlag() {
        JsonObject clear = ElytraFixtures.clear().toJson();
        assertEquals(14, clear.keySet().size());
        assertTrue(clear.get("clear").getAsBoolean());
        assertEquals(0, clear.getAsJsonArray("hazards").size());

        JsonObject wet = ElytraFixtures.hazards("water", "wall", "border").toJson();
        assertFalse(wet.get("clear").getAsBoolean());
        assertTrue(wet.get("in_water").getAsBoolean());
        assertTrue(wet.get("touching_wall").getAsBoolean());
        assertTrue(wet.get("near_border").getAsBoolean());
        assertEquals(3, wet.getAsJsonArray("hazards").size());
    }

    @Test
    void landingAndScanSerializeStableBoundedFields() {
        ElytraLanding landing = new ElytraLanding(3, 64, -2, "minecraft:grass_block", 4.123, 36.0, true, 5.25);
        JsonObject json = landing.toJson();
        assertEquals(8, json.keySet().size());
        assertEquals(3, json.get("x").getAsInt());
        assertEquals(64, json.get("y").getAsInt());
        assertEquals(-2, json.get("z").getAsInt());
        assertEquals("minecraft:grass_block", json.get("block").getAsString());
        assertTrue(json.get("flat").getAsBoolean());

        JsonObject scan = ElytraFixtures.landing(2).toJson();
        assertEquals(4, scan.keySet().size());
        assertEquals(2, scan.getAsJsonArray("candidates").size());
        assertEquals(2, scan.get("scanned").getAsInt());
        assertTrue(scan.get("reason").isJsonNull());
    }

    @Test
    void nonFiniteBorderDistanceIsSerializedAsFiniteJson() {
        JsonObject json = ElytraFixtures.clear().toJson();
        assertTrue(Double.isFinite(json.get("border_distance").getAsDouble()));
        assertTrue(json.get("border_distance").getAsDouble() > 0.0);
    }

    @Test
    void canContinueFlyingMirrorsTheVanillaDurabilityGate() {
        assertTrue(ElytraPolicy.canContinueFlying(ElytraItemFact.of(ElytraFixtures.elytraSlot(38, 2))));
        assertFalse(ElytraPolicy.canContinueFlying(ElytraItemFact.of(ElytraFixtures.elytraSlot(38, 1))));
        assertFalse(ElytraPolicy.canContinueFlying(ElytraItemFact.empty(38)));
    }

    @Test
    void viewCaptureDefaultsToTheBoundedScanWhenOptionsAreNull() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        ElytraView view = ElytraView.capture(body, null, ElytraStatus.idle());
        assertTrue(view.available());
        assertEquals(6.0, view.radius());
        assertEquals(32, view.depth());
        assertEquals(4, view.maxCandidates());
        assertEquals(6.0, body.lastOptions.radius());
    }

    @Test
    void takeoffPolicyReasonsAreDeterministic() {
        assertNull(ElytraPolicy.takeoffReason(
                ElytraFixtures.equipped(300), ElytraFixtures.grounded(), ElytraFixtures.clear(), false));
        assertEquals(
                ElytraPolicy.NO_ELYTRA,
                ElytraPolicy.takeoffReason(
                        ElytraFixtures.noElytra(), ElytraFixtures.grounded(), ElytraFixtures.clear(), false));
        assertEquals(
                ElytraPolicy.NOT_EQUIPPED,
                ElytraPolicy.takeoffReason(
                        ElytraFixtures.unequipped(1), ElytraFixtures.grounded(), ElytraFixtures.clear(), false));
        assertEquals(
                ElytraPolicy.LOW_DURABILITY,
                ElytraPolicy.takeoffReason(
                        ElytraFixtures.equipped(1), ElytraFixtures.grounded(), ElytraFixtures.clear(), false));
        assertEquals(
                ElytraPolicy.LOW_DURABILITY,
                ElytraPolicy.takeoffReason(
                        ElytraFixtures.equipped(9), ElytraFixtures.grounded(), ElytraFixtures.clear(), false));
        assertEquals(
                ElytraPolicy.HAZARD,
                ElytraPolicy.takeoffReason(
                        ElytraFixtures.equipped(300),
                        ElytraFixtures.grounded(),
                        ElytraFixtures.hazards("water"),
                        false));
        assertEquals(
                ElytraPolicy.HAZARD,
                ElytraPolicy.takeoffReason(
                        ElytraFixtures.equipped(300),
                        ElytraFixtures.grounded(),
                        ElytraFixtures.hazards("border"),
                        false));
        assertEquals(
                ElytraPolicy.HAZARD,
                ElytraPolicy.takeoffReason(
                        ElytraFixtures.equipped(300),
                        ElytraFixtures.grounded(),
                        ElytraFixtures.hazards("ceiling"),
                        false));
        assertEquals(
                ElytraPolicy.NO_FIREWORK,
                ElytraPolicy.takeoffReason(
                        ElytraFixtures.equipped(300), ElytraFixtures.grounded(), ElytraFixtures.clear(), true));
        assertNull(ElytraPolicy.takeoffReason(
                ElytraFixtures.equippedWithFireworks(300, 0, 1),
                ElytraFixtures.grounded(),
                ElytraFixtures.clear(),
                true));
    }

    @Test
    void takeoffPolicyIsIdempotentWhenAlreadyFlying() {
        assertNull(ElytraPolicy.takeoffReason(
                ElytraFixtures.noElytra(), ElytraFixtures.gliding(), ElytraFixtures.hazards("water"), false));
    }

    @Test
    void flightPolicySeparatesGroundAndAirNegativeStates() {
        assertEquals(
                ElytraPolicy.ON_GROUND,
                ElytraPolicy.flightReason(ElytraFixtures.equipped(300), ElytraFixtures.grounded()));
        assertEquals(
                ElytraPolicy.NOT_GLIDING,
                ElytraPolicy.flightReason(ElytraFixtures.equipped(300), ElytraFixtures.falling()));
        assertNull(ElytraPolicy.flightReason(ElytraFixtures.equipped(300), ElytraFixtures.gliding()));
        assertEquals(
                ElytraPolicy.NOT_EQUIPPED,
                ElytraPolicy.flightReason(ElytraFixtures.unequipped(1), ElytraFixtures.gliding()));
    }

    @Test
    void viewCaptureSerializesBoundedFactsAndTakeoffGate() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.grounded();
        ElytraView view = ElytraView.capture(body, new ElytraScanOptions(5.0, 24, 3), ElytraStatus.idle());
        assertTrue(view.available());
        assertNull(view.reason());
        assertTrue(view.canTakeoff());
        assertNull(view.takeoffReason());
        assertEquals(1, body.landingScans);
        assertEquals(5.0, body.lastOptions.radius());
        JsonObject json = view.toJson();
        assertEquals(17, json.keySet().size());
        assertTrue(json.get("available").getAsBoolean());
        assertTrue(json.get("equipped").getAsBoolean());
        assertTrue(json.get("can_takeoff").getAsBoolean());
        assertTrue(json.get("takeoff_reason").isJsonNull());
        assertEquals(5.0, json.get("radius").getAsDouble());
        assertEquals(24, json.get("depth").getAsInt());
        assertEquals(3, json.get("max_candidates").getAsInt());
        assertEquals("idle", json.get("state").getAsString());
        assertNotNull(json.getAsJsonObject("chest"));
        assertNotNull(json.getAsJsonObject("fireworks"));
        assertNotNull(json.getAsJsonObject("player"));
        assertNotNull(json.getAsJsonObject("hazards"));
        assertNotNull(json.getAsJsonObject("landing"));
    }

    @Test
    void viewCaptureReportsTakeoffGateReason() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.hazards = ElytraFixtures.hazards("water");
        ElytraView wet = ElytraView.capture(body, ElytraScanOptions.defaults(), ElytraStatus.idle());
        assertFalse(wet.canTakeoff());
        assertEquals(ElytraPolicy.HAZARD, wet.takeoffReason());

        body.hazards = ElytraFixtures.clear();
        body.equipment = ElytraFixtures.unequipped(1);
        ElytraView notEquipped = ElytraView.capture(body, null, ElytraStatus.idle());
        assertFalse(notEquipped.canTakeoff());
        assertEquals(ElytraPolicy.NOT_EQUIPPED, notEquipped.takeoffReason());
    }

    @Test
    void viewUnavailableKeepsStableKeysAndNoFacts() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.cancellation = ElytraPolicy.SCREEN_OPEN;
        ElytraView view = ElytraView.capture(body, ElytraScanOptions.defaults(), ElytraStatus.idle());
        assertFalse(view.available());
        assertEquals(ElytraPolicy.SCREEN_OPEN, view.reason());
        assertEquals(0, body.landingScans);
        JsonObject json = view.toJson();
        assertEquals(17, json.keySet().size());
        assertTrue(json.get("chest").isJsonNull());
        assertTrue(json.get("fireworks").isJsonNull());
        assertTrue(json.get("player").isJsonNull());
        assertTrue(json.get("hazards").isJsonNull());
        assertTrue(json.get("landing").isJsonNull());
        assertFalse(json.get("equipped").getAsBoolean());
        assertEquals(0, json.get("elytra_count").getAsInt());
        assertEquals("screen_open", json.get("takeoff_reason").getAsString());
    }

    @Test
    void viewCaptureFailsClosedWhenTheSnapshotIsUnavailable() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.equipment = null;
        ElytraView view = ElytraView.capture(body, ElytraScanOptions.defaults(), ElytraStatus.idle());
        assertFalse(view.available());
        assertEquals(ElytraPolicy.PLAYER_NOT_READY, view.reason());
        assertNull(view.equipment());
    }

    @Test
    void idleStatusAndControlsSerializeEveryContractKey() {
        JsonObject status = ElytraStatus.idle().toJson();
        assertEquals(9, status.keySet().size());
        assertEquals("idle", status.get("state").getAsString());
        assertEquals("none", status.get("action").getAsString());
        assertFalse(status.get("equipped").getAsBoolean());
        assertFalse(status.get("fall_flying").getAsBoolean());
        assertEquals(0, status.get("boosts").getAsInt());
        assertTrue(status.get("firework_slot").isJsonNull());
        assertTrue(status.get("reason").isJsonNull());
        assertEquals(7, status.getAsJsonObject("controls").keySet().size());

        ElytraControls controls = new ElytraControls(
                true, ElytraPolicy.CONTROL_LAND, false, -10.0F, 45.0F, 3, 64, -2, 250L);
        JsonObject json = controls.toJson();
        assertTrue(json.get("active").getAsBoolean());
        assertEquals("land", json.get("kind").getAsString());
        assertEquals(3, json.getAsJsonObject("target").get("x").getAsInt());
        assertEquals(250, json.get("remaining_ms").getAsLong());
        assertThrows(
                IllegalArgumentException.class,
                () -> new ElytraStatus(null, "none", false, false, null, 0, null, null, null));
    }
}
