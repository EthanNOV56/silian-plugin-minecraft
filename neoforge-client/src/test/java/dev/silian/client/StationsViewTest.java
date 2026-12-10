package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class StationsViewTest {
    private static final String CRAFTING_TABLE = "minecraft:crafting_table";
    private static final NavPoint STAND = new NavPoint(3, 64, 1);

    @Test
    void visibleButOutOfRangeStationIsNotUsable() {
        StationViewPlanner.Fact fact = fact(CRAFTING_TABLE, 0, 64, 0, 5.82, true, true, STAND);
        StationsView.Station station = StationViewPlanner.classify(fact);

        assertFalse(station.inRange());
        assertTrue(station.hasLos());
        assertFalse(station.usable());
        assertEquals("out_of_range", station.blockedReason());
        assertEquals(5.82, station.distance(), 1.0e-9);
    }

    @Test
    void inRangeWithoutLineOfSightIsNotUsable() {
        StationsView.Station station = StationViewPlanner.classify(
                fact(CRAFTING_TABLE, 0, 64, 0, 4.4, true, false, STAND));

        assertTrue(station.inRange());
        assertFalse(station.hasLos());
        assertFalse(station.usable());
        assertEquals("no_los", station.blockedReason());
    }

    @Test
    void inRangeWithLineOfSightIsUsable() {
        StationsView.Station station = StationViewPlanner.classify(
                fact(CRAFTING_TABLE, 0, 64, 0, 4.4, true, true, STAND));

        assertTrue(station.inRange());
        assertTrue(station.usable());
        assertNull(station.blockedReason());
        assertEquals(STAND, station.stand());
        assertEquals(Direction.UP, station.face());
    }

    @Test
    void radiusBoundaryIsInclusiveAtFourAndAHalf() {
        assertTrue(StationViewPlanner.classify(
                        fact(CRAFTING_TABLE, 0, 64, 0, 4.5, true, true, STAND))
                .inRange());
        assertFalse(StationViewPlanner.classify(
                        fact(CRAFTING_TABLE, 0, 64, 0, 4.51, true, true, STAND))
                .inRange());
        StationsView.Station rounded =
                StationViewPlanner.classify(fact(CRAFTING_TABLE, 0, 64, 0, 4.504, true, true, STAND));
        assertEquals(4.5, rounded.distance(), 0.0, "display rounds to two decimals");
        assertFalse(rounded.inRange(), "in_range uses the unrounded distance");
        assertEquals(4.5, MinecraftStationBody.NEARBY_RADIUS, 0.0);
    }

    @Test
    void blockedReasonPriorityIsFrozen() {
        StationsView.Station unloaded = StationViewPlanner.classify(
                fact(CRAFTING_TABLE, 0, 64, 0, 1.0, false, false, null));
        assertEquals("unloaded", unloaded.blockedReason());

        StationsView.Station outOfRange = StationViewPlanner.classify(
                fact(CRAFTING_TABLE, 0, 64, 0, 9.0, true, false, null));
        assertEquals("out_of_range", outOfRange.blockedReason());

        StationsView.Station noLos = StationViewPlanner.classify(
                fact(CRAFTING_TABLE, 0, 64, 0, 2.0, true, false, null));
        assertEquals("no_los", noLos.blockedReason());

        StationsView.Station noStand = StationViewPlanner.classify(
                fact(CRAFTING_TABLE, 0, 64, 0, 2.0, true, true, null));
        assertEquals("no_stand", noStand.blockedReason());
        // The frozen formula is exactly in_range && has_los.
        assertTrue(noStand.usable());
    }

    @Test
    void selectionSortsByDistanceThenTypeAndTruncatesAtSixteen() {
        List<StationViewPlanner.Fact> facts = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            facts.add(fact(
                    i == 16 ? "minecraft:furnace" : CRAFTING_TABLE,
                    i,
                    64,
                    0,
                    i + 1.0,
                    true,
                    true,
                    STAND));
        }
        StationViewPlanner.Selection selection = StationViewPlanner.select(facts);
        assertTrue(selection.truncated());
        assertEquals(16, selection.facts().size());
        assertEquals(1.0, selection.facts().get(0).distance(), 1.0e-9);
        assertEquals(16.0, selection.facts().get(15).distance(), 1.0e-9);

        StationsView view = StationViewPlanner.build(8.0, facts);
        assertTrue(view.truncated());
        assertEquals(16, view.stations().size());
        assertEquals(8.0, view.radius(), 0.0);
    }

    @Test
    void usableTrueWithNoStandSerializesNoStandReason() {
        StationsView view = StationViewPlanner.build(
                8.0,
                List.of(fact(CRAFTING_TABLE, 0, 64, 0, 2.0, true, true, null)));
        StationsView.Station station = view.stations().get(0);
        assertTrue(station.usable());
        assertEquals("no_stand", station.blockedReason());
        assertNull(station.stand());

        JsonObject json = view.toJson()
                .getAsJsonArray("stations")
                .get(0)
                .getAsJsonObject();
        assertTrue(json.get("usable").getAsBoolean());
        assertTrue(json.get("stand").isJsonNull());
        assertEquals("no_stand", json.get("blocked_reason").getAsString());
    }

    @Test
    void returnableIsPropagatedOnlyWhenCheckReturnRuns() {
        StationViewPlanner.Fact checked = fact(
                CRAFTING_TABLE, 0, 64, 0, 2.0, true, true, STAND, Boolean.TRUE);
        StationsView.Station station = StationViewPlanner.classify(checked);
        assertEquals(Boolean.TRUE, station.returnable());

        StationsView.Station unchecked = StationViewPlanner.classify(
                fact(CRAFTING_TABLE, 0, 64, 0, 2.0, true, true, STAND));
        assertNull(unchecked.returnable());
    }

    @Test
    void jsonCarriesTheDocumentedKeysAndNoExtraIdentity() {
        StationsView view = StationViewPlanner.build(
                8.0,
                List.of(fact(
                        CRAFTING_TABLE, -372, 99, 110, 5.82, true, true, STAND, Boolean.TRUE)));
        JsonObject json = view.toJson();

        assertEquals(8.0, json.get("radius").getAsDouble(), 0.0);
        assertFalse(json.get("truncated").getAsBoolean());
        JsonArray stations = json.getAsJsonArray("stations");
        assertEquals(1, stations.size());
        JsonObject station = stations.get(0).getAsJsonObject();
        assertEquals(
                java.util.Set.of(
                        "type",
                        "x",
                        "y",
                        "z",
                        "distance",
                        "in_range",
                        "has_los",
                        "usable",
                        "stand",
                        "face",
                        "returnable",
                        "blocked_reason"),
                station.keySet());
        assertEquals("minecraft:crafting_table", station.get("type").getAsString());
        assertEquals(-372, station.get("x").getAsInt());
        assertEquals(5.82, station.get("distance").getAsDouble(), 0.0);
        assertFalse(station.get("in_range").getAsBoolean());
        assertTrue(station.get("has_los").getAsBoolean());
        assertFalse(station.get("usable").getAsBoolean());
        assertEquals("up", station.get("face").getAsString());
        assertTrue(station.get("returnable").getAsBoolean());
        assertEquals("out_of_range", station.get("blocked_reason").getAsString());
        assertFalse(station.has("uuid"));
        assertFalse(station.has("entity_id"));
    }

    @Test
    void supportedCatalogCoversTheM0CoreStations() {
        assertTrue(StationCatalog.isSupported("minecraft:crafting_table"));
        assertTrue(StationCatalog.isSupported("minecraft:furnace"));
        assertTrue(StationCatalog.isSupported("minecraft:chest"));
        assertTrue(StationCatalog.isSupported("minecraft:anvil"));
        assertTrue(StationCatalog.isSupported("minecraft:enchanting_table"));
        assertTrue(StationCatalog.isSupported("minecraft:smoker"));
        assertTrue(StationCatalog.isSupported("minecraft:blast_furnace"));
        assertTrue(StationCatalog.isSupported("minecraft:barrel"));
        assertFalse(StationCatalog.isSupported("minecraft:stone"));
        assertTrue(StationCatalog.SUPPORTED.size() >= 19);
        assertTrue(StationCatalog.SUPPORTED.stream().allMatch(id -> id.startsWith("minecraft:")));
    }

    private static StationViewPlanner.Fact fact(
            String type,
            int x,
            int y,
            int z,
            double distance,
            boolean loaded,
            boolean hasLos,
            NavPoint stand) {
        return fact(type, x, y, z, distance, loaded, hasLos, stand, null);
    }

    private static StationViewPlanner.Fact fact(
            String type,
            int x,
            int y,
            int z,
            double distance,
            boolean loaded,
            boolean hasLos,
            NavPoint stand,
            Boolean returnable) {
        return new StationViewPlanner.Fact(
                type,
                x,
                y,
                z,
                distance,
                loaded,
                hasLos,
                stand,
                Direction.UP,
                returnable);
    }
}
