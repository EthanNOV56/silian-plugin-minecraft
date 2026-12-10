package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class PlaceCandidatesPlannerTest {
    private static final String BLOCK = "minecraft:crafting_table";

    @Test
    void directionFiltersFourYawRelativeSectors() {
        NavSnapshot snapshot = snapshot(NavTestWorld.flat(10));
        for (String direction : List.of("front", "back", "left", "right")) {
            PlaceView view = PlaceCandidatesPlanner.plan(
                    snapshot, BLOCK, direction, 8, 3.0, placement -> true);
            assertFalse(view.candidates().isEmpty(), direction);
            for (PlaceView.Candidate candidate : view.candidates()) {
                assertEquals(
                        direction,
                        ReachCandidatesPlanner.relativeDirection(
                                snapshot.player(), candidate.x(), candidate.z()),
                        candidate.toString());
            }
        }
    }

    @Test
    void usableCandidatesSortByDistanceAndCarrySupportAndReachFacts() {
        PlaceView view = PlaceCandidatesPlanner.plan(
                snapshot(NavTestWorld.flat(10)), BLOCK, "front", 8, 3.0, placement -> true);

        List<PlaceView.Candidate> usable = view.candidates().stream()
                .filter(candidate -> candidate.reason() == null)
                .toList();
        assertFalse(usable.isEmpty());
        double previous = -1.0;
        for (PlaceView.Candidate candidate : usable) {
            assertTrue(candidate.hasLos());
            assertNotNull(candidate.face());
            assertNotNull(candidate.support());
            assertNotNull(candidate.distance());
            assertTrue(candidate.distance() <= 3.0 + 1.0e-9);
            assertTrue(candidate.distance() >= previous);
            previous = candidate.distance();
            assertEquals(
                    candidate.x(),
                    candidate.support().x() + candidate.face().getStepX());
            assertEquals(
                    candidate.y(),
                    candidate.support().y() + candidate.face().getStepY());
            assertEquals(
                    candidate.z(),
                    candidate.support().z() + candidate.face().getStepZ());
        }
        // Non-usable candidates are still reported with their typed reason.
        assertTrue(view.candidates().stream().anyMatch(candidate -> "out_of_range".equals(candidate.reason())));
    }

    @Test
    void noSupportAnchorIsReportedWithNoFabricatedSupport() {
        NavWorldSnapshot.Builder builder = airWorld();
        builder.set(0, 63, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavSnapshot snapshot = snapshot(builder.build());

        PlaceView view = PlaceCandidatesPlanner.plan(snapshot, BLOCK, "front", 8, 3.0, p -> true);
        PlaceView.Candidate anchor = view.candidates().stream()
                .filter(candidate -> candidate.x() == 0
                        && candidate.y() == 64
                        && candidate.z() == 2)
                .findFirst()
                .orElseThrow();
        assertEquals("no_support", anchor.reason());
        assertNull(anchor.support());
        assertNull(anchor.face());
        assertNull(anchor.distance());
        assertFalse(anchor.hasLos());
    }

    @Test
    void occupiedTargetIsReportedAsTargetOccupied() {
        NavWorldSnapshot.Builder builder = airWorld();
        builder.set(0, 63, 2, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(0, 64, 2, NavBlockKind.SOLID, "minecraft:stone");
        PlaceView view = PlaceCandidatesPlanner.plan(
                snapshot(builder.build()), BLOCK, "front", 8, 3.0, p -> true);

        PlaceView.Candidate occupied = view.candidates().stream()
                .filter(candidate -> candidate.x() == 0
                        && candidate.y() == 64
                        && candidate.z() == 2)
                .findFirst()
                .orElseThrow();
        assertEquals("target_occupied", occupied.reason());
    }

    @Test
    void dangerousNeighbourIsReportedAsUnsafeHazard() {
        NavWorldSnapshot.Builder builder = airWorld();
        builder.set(0, 63, 2, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(1, 64, 2, NavBlockKind.LAVA, "minecraft:lava");
        PlaceView view = PlaceCandidatesPlanner.plan(
                snapshot(builder.build()), BLOCK, "front", 8, 3.0, p -> true);

        PlaceView.Candidate hazard = view.candidates().stream()
                .filter(candidate -> candidate.x() == 0
                        && candidate.y() == 64
                        && candidate.z() == 2)
                .findFirst()
                .orElseThrow();
        assertEquals("unsafe_hazard", hazard.reason());
    }

    @Test
    void lineOfSightFailureIsReportedAfterGeometryGates() {
        PlaceView view = PlaceCandidatesPlanner.plan(
                snapshot(NavTestWorld.flat(10)), BLOCK, "front", 3, 3.0, placement -> false);

        assertEquals(3, view.candidates().size());
        for (PlaceView.Candidate candidate : view.candidates()) {
            assertEquals("no_los", candidate.reason());
            assertFalse(candidate.hasLos());
            assertNotNull(candidate.support());
        }
    }

    @Test
    void truncationCountsOnlyDirectionFilteredCandidates() {
        PlaceView view = PlaceCandidatesPlanner.plan(
                snapshot(NavTestWorld.flat(10)), BLOCK, "front", 2, 3.0, p -> true);
        assertTrue(view.truncated());
        assertEquals(2, view.candidates().size());

        PlaceView full = PlaceCandidatesPlanner.plan(
                snapshot(NavTestWorld.flat(10)), BLOCK, "front", 8, 3.0, p -> true);
        assertFalse(full.candidates().size() > 8);
    }

    @Test
    void jsonCarriesTheDocumentedCandidateKeys() {
        PlaceView view = PlaceCandidatesPlanner.plan(
                snapshot(NavTestWorld.flat(10)), BLOCK, "front", 1, 3.0, p -> true);
        var json = view.toJson();
        assertEquals("minecraft:crafting_table", json.get("block").getAsString());
        assertEquals("front", json.get("direction").getAsString());
        assertEquals(3.0, json.get("reach").getAsDouble(), 0.0);
        assertEquals(1, json.getAsJsonArray("candidates").size());
        var candidate = json.getAsJsonArray("candidates").get(0).getAsJsonObject();
        assertEquals(
                java.util.Set.of(
                        "x",
                        "y",
                        "z",
                        "target",
                        "face",
                        "support",
                        "stand",
                        "distance",
                        "has_los",
                        "yaw",
                        "pitch",
                        "reason"),
                candidate.keySet());
        assertTrue(candidate.get("reason").isJsonNull());
        assertEquals(
                candidate.get("x").getAsInt(),
                candidate.getAsJsonObject("target").get("x").getAsInt());
        // The pure planner has no player eye/inventory facts; the Minecraft
        // body enriches both. Their absence must not fabricate values.
        assertTrue(json.get("hotbar").isJsonNull());
        assertTrue(candidate.get("yaw").isJsonNull());
        assertTrue(candidate.get("pitch").isJsonNull());
    }

    @Test
    void reachIsTheEffectivePlacementBound() {
        PlaceView limited = PlaceCandidatesPlanner.plan(
                snapshot(NavTestWorld.flat(10)), BLOCK, "front", 1, 2.25, p -> true);
        assertEquals(2.25, limited.reach(), 0.0);
        PlaceView capped = PlaceCandidatesPlanner.plan(
                snapshot(NavTestWorld.flat(10)), BLOCK, "front", 1, 4.25, p -> true);
        assertEquals(3.0, capped.reach(), 0.0);
    }

    @Test
    void invalidDirectionIsRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> PlaceCandidatesPlanner.plan(
                        snapshot(NavTestWorld.flat(10)), BLOCK, "up", 1, 3.0, p -> true));
    }

    private static NavSnapshot snapshot(NavWorldSnapshot world) {
        return NavTestWorld.snapshot(world, NavTestWorld.player(0, 64, 0));
    }

    private static NavWorldSnapshot.Builder airWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-10, 55, -10, 21, 12, 21);
        for (int y = 55; y <= 66; y++) {
            for (int z = -10; z <= 10; z++) {
                for (int x = -10; x <= 10; x++) {
                    builder.set(x, y, z, NavBlockKind.AIR, "minecraft:air");
                }
            }
        }
        return builder;
    }
}
