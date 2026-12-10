package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Truth tables for the bounded landmark assembler. These tests do not
 * bootstrap Minecraft: every fact the scanner reads is a plain record.
 */
final class LandmarkScannerTest {
    private static final String DIMENSION = "minecraft:overworld";
    private static final NavPlayerState PLAYER = NavTestWorld.player(0, 64, 0);

    @Test
    void villageSignatureCombinesBellBedsWorkstationsAndProfessions() {
        List<LandmarkScanner.LandmarkCell> cells = List.of(
                cell(4, 64, 0, "minecraft:bell"),
                cell(5, 64, 0, "minecraft:red_bed"),
                cell(6, 64, 0, "minecraft:red_bed"),
                cell(7, 64, 0, "minecraft:composter"),
                cell(8, 64, 0, "minecraft:lectern"));
        List<LandmarkScanner.LandmarkEntityFact> entities = List.of(
                villager(5, 64, 0, "minecraft:farmer"),
                villager(7, 64, 2, "minecraft:librarian"));

        LandmarkScanner.Result result = scan(Set.of("village"), 8, cells, entities, List.of());

        assertEquals(1, result.landmarks().size());
        Landmark village = result.landmarks().get(0);
        assertEquals("village", village.kind());
        assertEquals(LandmarkView.SOURCE_BLOCK_SIGNATURE, village.source());
        assertEquals(4, village.anchor().x());
        assertEquals(64, village.anchor().y());
        assertEquals(DIMENSION, village.anchor().dimension());
        assertEquals(0.95, village.confidence(), 1.0E-9);
        assertEquals(7, village.evidenceCount());
        assertEquals(1, village.evidence().get("bell").getAsInt());
        assertEquals(2, village.evidence().get("bed").getAsInt());
        assertEquals(2, village.evidence().get("workstation").getAsInt());
        assertEquals(2, village.evidence().get("villagers").getAsInt());
        assertEquals(
                java.util.List.of("minecraft:farmer", "minecraft:librarian"),
                strings(village.evidence().getAsJsonArray("professions")));
        assertNull(village.structureId());
        assertFalse(village.toJson().has("structure_id"));
    }

    @Test
    void bedAndWorkstationWithoutBellOrVillagerIsNotAVillage() {
        List<LandmarkScanner.LandmarkCell> cells = List.of(
                cell(1, 64, 0, "minecraft:red_bed"),
                cell(2, 64, 0, "minecraft:composter"));
        LandmarkScanner.Result result = scan(Set.of("village"), 8, cells, List.of(), List.of());
        assertTrue(result.landmarks().isEmpty());
    }

    @Test
    void mineshaftRequiresCobwebOrEnoughRailsPlanksAndCobwebWinsTheAnchor() {
        List<LandmarkScanner.LandmarkCell> hit = List.of(
                cell(10, 30, 0, "minecraft:cobweb"),
                cell(10, 30, 1, "minecraft:rail"),
                cell(11, 30, 1, "minecraft:rail"),
                cell(10, 30, 2, "minecraft:oak_planks"));
        LandmarkScanner.Result result = scan(Set.of("mineshaft"), 8, hit, List.of(), List.of());
        assertEquals(1, result.landmarks().size());
        Landmark shaft = result.landmarks().get(0);
        assertEquals("mineshaft", shaft.kind());
        assertEquals(10, shaft.anchor().x());
        assertEquals(0, shaft.anchor().z());
        assertEquals(2, shaft.evidence().get("rail").getAsInt());
        assertEquals(1, shaft.evidence().get("cobweb").getAsInt());
        assertEquals(0.80, shaft.confidence(), 1.0E-9);

        List<LandmarkScanner.LandmarkCell> railsAndPlanks = List.of(
                cell(1, 30, 0, "minecraft:rail"),
                cell(2, 30, 0, "minecraft:rail"),
                cell(1, 30, 1, "minecraft:oak_planks"),
                cell(2, 30, 1, "minecraft:oak_planks"),
                cell(3, 30, 1, "minecraft:oak_planks"),
                cell(4, 30, 1, "minecraft:oak_planks"));
        assertTrue(scan(Set.of("mineshaft"), 8, railsAndPlanks, List.of(), List.of())
                .landmarks()
                .isEmpty());
    }

    @Test
    void ancientCityRequiresReinforcedDeepslate() {
        List<LandmarkScanner.LandmarkCell> sculkOnly = List.of(
                cell(1, -40, 0, "minecraft:sculk"),
                cell(2, -40, 0, "minecraft:sculk_shrieker"));
        assertTrue(scan(Set.of("ancient_city"), 8, sculkOnly, List.of(), List.of())
                .landmarks()
                .isEmpty());

        List<LandmarkScanner.LandmarkCell> city = List.of(
                cell(5, -40, 0, "minecraft:reinforced_deepslate"),
                cell(6, -40, 0, "minecraft:sculk"),
                cell(7, -40, 0, "minecraft:sculk_shrieker"));
        LandmarkScanner.Result result = scan(Set.of("ancient_city"), 8, city, List.of(), List.of());
        assertEquals(1, result.landmarks().size());
        Landmark landmark = result.landmarks().get(0);
        assertEquals("ancient_city", landmark.kind());
        assertEquals(5, landmark.anchor().x());
        assertEquals(1, landmark.evidence().get("reinforced_deepslate").getAsInt());
        assertEquals(1, landmark.evidence().get("sculk").getAsInt());
        assertEquals(1, landmark.evidence().get("sculk_shrieker").getAsInt());
    }

    @Test
    void trialRejectsTuffOnlyAndCarriesSpawnerStateEvidence() {
        List<LandmarkScanner.LandmarkCell> tuffOnly = List.of(
                cell(1, -20, 0, "minecraft:tuff"),
                cell(2, -20, 0, "minecraft:chiseled_tuff"));
        assertTrue(scan(Set.of("trial"), 8, tuffOnly, List.of(), List.of())
                .landmarks()
                .isEmpty());

        List<LandmarkScanner.LandmarkCell> trial = List.of(
                cell(3, -20, 0, "minecraft:trial_spawner", "active"),
                cell(4, -20, 0, "minecraft:vault", "inactive"),
                cell(5, -20, 0, "minecraft:tuff"));
        LandmarkScanner.Result result = scan(Set.of("trial"), 8, trial, List.of(), List.of());
        Landmark landmark = result.landmarks().get(0);
        assertEquals("trial", landmark.kind());
        assertEquals(3, landmark.anchor().x());
        assertEquals(1, landmark.evidence().get("trial_spawner").getAsInt());
        assertEquals(1, landmark.evidence().get("vault").getAsInt());
        assertEquals(1, landmark.evidence().get("tuff").getAsInt());
        assertEquals(
                java.util.List.of("active", "inactive"),
                strings(landmark.evidence().getAsJsonArray("states")));
        assertEquals(0.80, landmark.confidence(), 1.0E-9);
    }

    @Test
    void ruinedPortalRejectsObsidianOnlyAndAcceptsCryingObsidian() {
        List<LandmarkScanner.LandmarkCell> obsidianOnly = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            obsidianOnly.add(cell(i, 64, 0, "minecraft:obsidian"));
        }
        assertTrue(scan(Set.of("ruined_portal"), 8, obsidianOnly, List.of(), List.of())
                .landmarks()
                .isEmpty());

        List<LandmarkScanner.LandmarkCell> portal = List.of(
                cell(6, 64, 0, "minecraft:crying_obsidian"),
                cell(7, 64, 0, "minecraft:obsidian"),
                cell(8, 64, 0, "minecraft:netherrack"));
        LandmarkScanner.Result result = scan(Set.of("ruined_portal"), 8, portal, List.of(), List.of());
        Landmark landmark = result.landmarks().get(0);
        assertEquals("ruined_portal", landmark.kind());
        assertEquals(6, landmark.anchor().x());
        assertEquals(1, landmark.evidence().get("crying_obsidian").getAsInt());
        assertEquals(0.75, landmark.confidence(), 1.0E-9);
    }

    @Test
    void strongholdRequiresEndPortalFrameAndCountsEyes() {
        List<LandmarkScanner.LandmarkCell> endStone = List.of(
                cell(1, 20, 0, "minecraft:end_stone"));
        assertTrue(scan(Set.of("stronghold"), 8, endStone, List.of(), List.of())
                .landmarks()
                .isEmpty());

        List<LandmarkScanner.LandmarkCell> frames = List.of(
                cell(0, 20, 0, "minecraft:end_portal_frame", "eye"),
                cell(1, 20, 0, "minecraft:end_portal_frame", "empty"),
                cell(2, 20, 0, "minecraft:end_portal_frame", "empty"));
        LandmarkScanner.Result result = scan(Set.of("stronghold"), 8, frames, List.of(), List.of());
        Landmark landmark = result.landmarks().get(0);
        assertEquals("stronghold", landmark.kind());
        assertEquals(3, landmark.evidence().get("end_portal_frame").getAsInt());
        assertEquals(1, landmark.evidence().get("end_portal_frame_eye").getAsInt());
        assertEquals(0.80, landmark.confidence(), 1.0E-9);
    }

    @Test
    void caveUsesTheLargestSixConnectedCaveAirRegionAndBoundedFlood() {
        List<LandmarkScanner.LandmarkCell> cells = new ArrayList<>();
        for (int x = 0; x < 20; x++) {
            cells.add(cell(x, 50, 0, "minecraft:cave_air"));
        }
        for (int x = 0; x < 5; x++) {
            cells.add(cell(x, 55, 5, "minecraft:cave_air"));
        }
        LandmarkScanner.Result result = scan(Set.of("cave"), 8, cells, List.of(), List.of());
        assertEquals(1, result.landmarks().size());
        Landmark cave = result.landmarks().get(0);
        assertEquals("cave", cave.kind());
        assertEquals(20, cave.evidence().get("largest_region").getAsInt());
        assertEquals(2, cave.evidence().get("regions").getAsInt());
        assertEquals(25, cave.evidence().get("cave_air").getAsInt());
        assertEquals(50, cave.anchor().y());

        List<LandmarkScanner.LandmarkCell> tooSmall = new ArrayList<>();
        for (int x = 0; x < 10; x++) {
            tooSmall.add(cell(x, 50, 0, "minecraft:cave_air"));
        }
        assertTrue(scan(Set.of("cave"), 8, tooSmall, List.of(), List.of())
                .landmarks()
                .isEmpty());
    }

    @Test
    void caveDoesNotBridgeDiagonalRegions() {
        List<LandmarkScanner.LandmarkCell> cells = new ArrayList<>();
        for (int x = 0; x < 8; x++) {
            cells.add(cell(x, 10, 0, "minecraft:cave_air"));
            cells.add(cell(x, 10, 2, "minecraft:cave_air"));
        }
        LandmarkScanner.Result result = scan(Set.of("cave"), 8, cells, List.of(), List.of());
        assertTrue(result.landmarks().isEmpty());
    }

    @Test
    void caveRegionFloodIsBoundedAtThePureCap() {
        List<LandmarkScanner.LandmarkCell> cells = new ArrayList<>();
        for (int x = 0; x < 5000; x++) {
            cells.add(cell(x, 10, 0, "minecraft:cave_air"));
        }
        LandmarkScanner.Result result = scan(Set.of("cave"), 8, cells, List.of(), List.of());
        assertEquals(1, result.landmarks().size());
        Landmark cave = result.landmarks().get(0);
        assertTrue(cave.evidence().get("largest_region").getAsInt() <= 4096);
        assertEquals(5000, cave.evidence().get("cave_air").getAsInt());
    }

    @Test
    void mapComponentMansionCarriesStructureIdAndUnknownIconsAreIgnored() {
        LandmarkScanner.MapDecorationFact mansion = new LandmarkScanner.MapDecorationFact(
                "minecraft:mansion", "minecraft:filled_map", 1000, -2000, 180.0F);
        LandmarkScanner.MapDecorationFact banner = new LandmarkScanner.MapDecorationFact(
                "minecraft:banner_red", "minecraft:filled_map", 1, 2, 0.0F);
        LandmarkScanner.Result result = scan(
                Set.of("mansion", "monument", "trial"),
                8,
                List.of(),
                List.of(),
                List.of(mansion, banner));
        assertEquals(1, result.landmarks().size());
        Landmark landmark = result.landmarks().get(0);
        assertEquals("mansion", landmark.kind());
        assertEquals(LandmarkView.SOURCE_MAP_COMPONENT, landmark.source());
        assertEquals("minecraft:mansion", landmark.structureId());
        assertEquals(1000, landmark.anchor().x());
        assertNull(landmark.anchor().y());
        assertNull(landmark.anchor().dimension());
        assertEquals(-2000, landmark.anchor().z());
        assertEquals(Landmark.DISTANCE_HORIZONTAL, landmark.distanceBasis());
        assertFalse(landmark.withinRadius());
        assertEquals(0.95, landmark.confidence(), 1.0E-9);
        assertTrue(landmark.toJson().has("structure_id"));
        assertEquals(
                "minecraft:mansion",
                landmark.toJson().get("structure_id").getAsString());
    }

    @Test
    void mapComponentDuplicatesMergeAndTrialMapsUseTrialKind() {
        LandmarkScanner.MapDecorationFact first = new LandmarkScanner.MapDecorationFact(
                "minecraft:trial_chambers", "minecraft:filled_map", 12, 34, 90.0F);
        LandmarkScanner.MapDecorationFact second = new LandmarkScanner.MapDecorationFact(
                "minecraft:trial_chambers", "minecraft:filled_map", 12, 34, 90.0F);
        LandmarkScanner.Result result = scan(
                Set.of("trial"), 8, List.of(), List.of(), List.of(first, second));
        assertEquals(1, result.landmarks().size());
        Landmark landmark = result.landmarks().get(0);
        assertEquals("trial", landmark.kind());
        assertEquals("minecraft:trial_chambers", landmark.structureId());
        assertEquals(2, landmark.evidence().get("map_items").getAsInt());
        assertEquals(2, landmark.evidenceCount());
    }

    @Test
    void mapFactsAreBoundedBeforeMax() {
        List<LandmarkScanner.MapDecorationFact> facts = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            facts.add(new LandmarkScanner.MapDecorationFact(
                    "minecraft:monument", "minecraft:filled_map", i * 100, 0, 0.0F));
        }
        LandmarkScanner.Result result = scan(Set.of("monument"), 128, List.of(), List.of(), facts);
        assertEquals(LandmarkScanner.MAX_MAP_FACTS, result.matched());
        assertFalse(result.truncated());
    }

    @Test
    void maxSortsByConfidenceAndTruncates() {
        LandmarkScanner.MapDecorationFact mansion = new LandmarkScanner.MapDecorationFact(
                "minecraft:mansion", "minecraft:filled_map", 1000, 0, 0.0F);
        List<LandmarkScanner.LandmarkCell> cells = List.of(
                cell(1, 64, 0, "minecraft:bell"),
                cell(2, -40, 0, "minecraft:reinforced_deepslate"));
        LandmarkScanner.Result result = scan(
                Set.of("village", "mansion", "ancient_city"),
                2,
                cells,
                List.of(),
                List.of(mansion));
        assertEquals(3, result.matched());
        assertTrue(result.truncated());
        assertEquals(2, result.landmarks().size());
        assertEquals("mansion", result.landmarks().get(0).kind());
        assertEquals("village", result.landmarks().get(1).kind());
    }

    @Test
    void requestedKindsFilterEverySource() {
        List<LandmarkScanner.LandmarkCell> cells = List.of(
                cell(1, 64, 0, "minecraft:bell"),
                cell(2, 64, 0, "minecraft:sculk"));
        LandmarkScanner.MapDecorationFact mansion = new LandmarkScanner.MapDecorationFact(
                "minecraft:mansion", "minecraft:filled_map", 1000, 0, 0.0F);
        LandmarkScanner.Result result = scan(
                Set.of("cave"), 8, cells, List.of(), List.of(mansion));
        assertTrue(result.landmarks().isEmpty());
    }

    @Test
    void emptyScanReportsNotFoundWithoutGuessing() {
        LandmarkScanner.Result result = scan(Set.of("village"), 8, List.of(), List.of(), List.of());
        assertTrue(result.landmarks().isEmpty());
        assertEquals(0, result.matched());
        assertFalse(result.truncated());
        StatusQuery.Landmark spec = new StatusQuery.Landmark();
        LandmarkView view = LandmarkView.from(spec, result, 0, 0, 0, 0, 0, 0, false);
        assertEquals("not_found", view.reason());
        assertEquals(0, view.landmarks().size());
        assertEquals(
                "not_found", view.toJson().get("reason").getAsString());
    }

    @Test
    void p0TreeTargetConvertsToBlockSignatureTreeLandmark() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 4);
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), PLAYER);
        LandmarkFinder.TreeSearchResult found = LandmarkFinder.findTree(snapshot, 16);
        assertNotNull(found.target());

        Landmark tree = LandmarkScanner.tree(found.target(), DIMENSION, 32.0);
        assertEquals("tree", tree.kind());
        assertEquals(LandmarkView.SOURCE_BLOCK_SIGNATURE, tree.source());
        assertEquals(found.target().trunkX(), tree.anchor().x());
        assertEquals("minecraft:oak_log", tree.evidence().get("block_id").getAsString());
        assertFalse(tree.toJson().has("structure_id"));
    }

    @Test
    void e2OreFactsConvertWithExposureBasedConfidenceAndNoStructureId() {
        OreFact exposed = new OreFact(
                "minecraft:coal_ore",
                2,
                64,
                0,
                2.5,
                true,
                "up",
                new NavPoint(2, 64, 1),
                2.1,
                true,
                null,
                "reachable",
                true,
                false,
                null);
        OreFact sealed = new OreFact(
                "minecraft:iron_ore",
                -2,
                60,
                0,
                5.0,
                false,
                null,
                null,
                null,
                false,
                "water",
                "not_exposed",
                false,
                false,
                null);
        List<Landmark> ores = LandmarkScanner.ores(List.of(exposed, sealed), DIMENSION, 32.0);
        assertEquals(2, ores.size());
        assertEquals(0.80, ores.get(0).confidence(), 1.0E-9);
        assertEquals(0.35, ores.get(1).confidence(), 1.0E-9);
        assertEquals("minecraft:coal_ore", ores.get(0).evidence().get("ore").getAsString());
        assertFalse(ores.get(0).toJson().has("structure_id"));
    }

    @Test
    void extrasAreFilteredByRequestedKinds() {
        Landmark tree = new Landmark(
                "tree",
                LandmarkView.SOURCE_BLOCK_SIGNATURE,
                new LandmarkAnchor(0, 64, 3, DIMENSION),
                4.0,
                Landmark.DISTANCE_3D,
                true,
                0.75,
                1,
                new JsonObject(),
                null);
        LandmarkScanner.Input input = new LandmarkScanner.Input(
                PLAYER,
                32.0,
                Set.of("village"),
                8,
                DIMENSION,
                List.of(),
                List.of(),
                List.of(),
                List.of(tree));
        LandmarkScanner.Result result = LandmarkScanner.scan(input);
        assertTrue(result.landmarks().isEmpty());
    }

    private static LandmarkScanner.Result scan(
            Set<String> kinds,
            int max,
            List<LandmarkScanner.LandmarkCell> cells,
            List<LandmarkScanner.LandmarkEntityFact> entities,
            List<LandmarkScanner.MapDecorationFact> maps) {
        return LandmarkScanner.scan(new LandmarkScanner.Input(
                PLAYER, 32.0, kinds, max, DIMENSION, maps, cells, entities, List.of()));
    }

    private static LandmarkScanner.LandmarkCell cell(int x, int y, int z, String id) {
        return new LandmarkScanner.LandmarkCell(x, y, z, id, null);
    }

    private static LandmarkScanner.LandmarkCell cell(
            int x, int y, int z, String id, String state) {
        return new LandmarkScanner.LandmarkCell(x, y, z, id, state);
    }

    private static LandmarkScanner.LandmarkEntityFact villager(
            int x, int y, int z, String profession) {
        return new LandmarkScanner.LandmarkEntityFact("minecraft:villager", profession, x, y, z);
    }

    private static List<String> strings(com.google.gson.JsonArray array) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            result.add(array.get(i).getAsString());
        }
        return result;
    }
}
