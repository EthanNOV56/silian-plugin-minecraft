package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

final class PickupCandidatesPlannerTest {
    private static final NavPoint STAND = new NavPoint(3, 64, 1);

    @Test
    void ordersByDistanceAndClassifiesReason() {
        List<PickupCandidatesPlanner.Fact> facts = List.of(
                new PickupCandidatesPlanner.Fact(
                        "minecraft:coal", 2, 5.0, 64.0, 0.0, 4.5, false, true, STAND),
                new PickupCandidatesPlanner.Fact(
                        "minecraft:oak_log", 1, 2.0, 64.0, 0.0, 1.2, true, true, STAND),
                new PickupCandidatesPlanner.Fact(
                        "minecraft:stone", 3, 3.0, 64.0, 0.0, 2.0, false, true, null),
                new PickupCandidatesPlanner.Fact(
                        "minecraft:dirt", 1, 1.0, 64.0, 0.0, 1.0, false, false, STAND));

        PickupCandidatesView view =
                PickupCandidatesPlanner.build(6.0, List.of("minecraft:oak_log"), facts, 27, false, 16, false);

        assertEquals(4, view.items().size());
        assertEquals("minecraft:dirt", view.items().get(0).id());
        assertEquals(PickupCandidatesPlanner.REASON_INVENTORY_FULL, view.items().get(0).reason());
        assertFalse(view.items().get(0).canPickup());

        assertEquals("minecraft:oak_log", view.items().get(1).id());
        assertEquals(PickupCandidatesPlanner.REASON_IN_RANGE, view.items().get(1).reason());
        assertTrue(view.items().get(1).canPickup());

        assertEquals("minecraft:stone", view.items().get(2).id());
        assertEquals(PickupCandidatesPlanner.REASON_NO_STAND, view.items().get(2).reason());
        assertFalse(view.items().get(2).canPickup());

        assertEquals("minecraft:coal", view.items().get(3).id());
        assertEquals(PickupCandidatesPlanner.REASON_WALKABLE, view.items().get(3).reason());
        assertTrue(view.items().get(3).canPickup());
    }

    @Test
    void truncatesToLimitAndReportsIt() {
        List<PickupCandidatesPlanner.Fact> facts = List.of(
                new PickupCandidatesPlanner.Fact("minecraft:stone", 1, 1, 64, 0, 1.0, true, true, STAND),
                new PickupCandidatesPlanner.Fact("minecraft:stone", 1, 2, 64, 0, 2.0, true, true, STAND));

        PickupCandidatesView view =
                PickupCandidatesPlanner.build(6.0, null, facts, 0, false, 1, false);

        assertEquals(1, view.items().size());
        assertTrue(view.truncated());
        assertNull(view.filter());
    }

    @Test
    void emptyFactsKeepStableTopLevelShape() {
        PickupCandidatesView view =
                PickupCandidatesPlanner.build(1.5, List.of("minecraft:coal"), List.of(), 36, false, 16, false);
        assertTrue(view.items().isEmpty());
        assertFalse(view.truncated());
        JsonObject json = view.toJson();
        assertEquals(1.5, json.get("radius").getAsDouble());
        assertEquals(1, json.getAsJsonArray("filter").size());
        assertEquals(0, json.getAsJsonArray("items").size());
        assertEquals(36, json.get("free_slots").getAsInt());
        assertFalse(json.get("inventory_full").getAsBoolean());
    }

    @Test
    void itemJsonExposesPickupFactsWithoutUuid() {
        PickupCandidatesView view = PickupCandidatesPlanner.build(
                6.0,
                null,
                List.of(new PickupCandidatesPlanner.Fact(
                        "minecraft:oak_log", 2, 2.5, 64.0, 0.5, 2.1, false, true, STAND)),
                30,
                false,
                16,
                false);
        JsonObject item = view.toJson().getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals("minecraft:oak_log", item.get("id").getAsString());
        assertEquals(2, item.get("count").getAsInt());
        assertEquals(2.5, item.get("x").getAsDouble());
        assertEquals(2.1, item.get("distance").getAsDouble());
        assertFalse(item.get("in_pickup_range").getAsBoolean());
        assertTrue(item.get("can_pickup").getAsBoolean());
        assertTrue(item.get("can_accept").getAsBoolean());
        assertEquals("walkable", item.get("reason").getAsString());
        assertEquals(3, item.getAsJsonObject("stand").get("x").getAsInt());
        assertFalse(item.has("uuid"));
    }
}
