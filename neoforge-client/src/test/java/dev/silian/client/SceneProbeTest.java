package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

final class SceneProbeTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String PLAINS = "minecraft:plains";

    @Test
    void summarizesFlatWorldWithExposedStoneGround() {
        NavWorldSnapshot world = NavTestWorld.flat(16);
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, player),
                16,
                OVERWORLD,
                PLAINS,
                6000L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(OVERWORLD, summary.dimension());
        assertEquals(PLAINS, summary.biome());
        assertEquals(6000L, summary.timeOfDay());
        assertEquals("clear", summary.weather());
        assertEquals(20.0, summary.health());
        assertEquals(20, summary.food());
        assertEquals(player.x(), summary.player().x());
        assertEquals(player.y(), summary.player().y());
        assertEquals(player.z(), summary.player().z());
        assertEquals(player.yaw(), summary.player().yaw());
        assertEquals(player.pitch(), summary.player().pitch());
        assertEquals(1, summary.blocks().size(), "only the exposed stone ground is a block category");
        SceneSummary.BlockGroup stone = summary.blocks().get(0);
        assertEquals("minecraft:stone", stone.id());
        assertEquals("stone", stone.category());
        assertEquals(33 * 33, stone.count());
        assertEquals(new SceneSummary.Point(0, NavTestWorld.GROUND - 1, 0), stone.nearest());
        assertEquals(SceneProbe.MAX_GROUP_POINTS, stone.points().size());
        assertEquals(
                List.of(
                        new SceneSummary.Point(0, NavTestWorld.GROUND - 1, 0),
                        new SceneSummary.Point(-1, NavTestWorld.GROUND - 1, 0),
                        new SceneSummary.Point(0, NavTestWorld.GROUND - 1, -1),
                        new SceneSummary.Point(0, NavTestWorld.GROUND - 1, 1)),
                stone.points(),
                "points are nearest first, capped at four, with x/y/z as the stable tie-break");
        assertEquals(stone.nearest(), stone.points().get(0), "points[0] keeps the legacy nearest");
        assertTrue(summary.hazards().isEmpty());
        assertTrue(summary.entities().isEmpty());
        assertEquals(SceneProbe.MAX_CANDIDATES, summary.candidates().size());
        for (SceneSummary.Candidate candidate : summary.candidates()) {
            assertTrue(NavGeometry.isStandable(world, candidate.x(), candidate.y(), candidate.z()));
            assertFalse(NavGeometry.dangerAdjacent(world, candidate.x(), candidate.y(), candidate.z()));
            assertTrue(candidate.distance() <= 16.0);
            assertTrue(candidate.tags().contains("open"));
        }
    }

    @Test
    void blockPointsAreNearestFirstOrderedAndCappedAtFour() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        builder.set(2, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        builder.set(-3, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        builder.set(0, NavTestWorld.GROUND, 3, NavBlockKind.SOLID, "minecraft:coal_ore");
        builder.set(0, NavTestWorld.GROUND, -4, NavBlockKind.SOLID, "minecraft:coal_ore");
        builder.set(5, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        builder.set(0, NavTestWorld.GROUND, 6, NavBlockKind.SOLID, "minecraft:coal_ore");
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(
                        builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        SceneSummary.BlockGroup ore = blockGroup(summary, "minecraft:coal_ore");
        assertEquals(6, ore.count());
        assertEquals(new SceneSummary.Point(2, NavTestWorld.GROUND, 0), ore.nearest());
        assertEquals(
                List.of(
                        new SceneSummary.Point(2, NavTestWorld.GROUND, 0),
                        new SceneSummary.Point(-3, NavTestWorld.GROUND, 0),
                        new SceneSummary.Point(0, NavTestWorld.GROUND, 3),
                        new SceneSummary.Point(0, NavTestWorld.GROUND, -4)),
                ore.points(),
                "same-id exposed blocks are ordered by distance then x/y/z and capped at four");
        assertEquals(SceneProbe.MAX_GROUP_POINTS, ore.points().size());
        assertEquals(ore.nearest(), ore.points().get(0));
        assertEquals(4, ore.points().stream().distinct().count(), "points are de-duplicated");
    }

    @Test
    void singleExposedBlockYieldsOnePoint() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(3, NavTestWorld.GROUND, 0, NavBlockKind.LOG, "minecraft:oak_log");
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(
                        builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                12,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        SceneSummary.BlockGroup logs = blockGroup(summary, "minecraft:oak_log");
        assertEquals(1, logs.count());
        assertEquals(List.of(new SceneSummary.Point(3, NavTestWorld.GROUND, 0)), logs.points());
        assertEquals(logs.nearest(), logs.points().get(0));
    }

    @Test
    void pointsExcludeSealedAndUnloadedBlocks() {
        NavWorldSnapshot.Builder builder = solidBuilder(12, 56, 16);
        builder.set(0, 64, 0, NavBlockKind.AIR, null);
        builder.set(0, 65, 0, NavBlockKind.AIR, null);
        // Exposed through the air cell at (0,64,0).
        builder.set(1, 64, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        // Same id but fully sealed inside stone: counted nowhere, pointed nowhere.
        builder.set(5, 64, 5, NavBlockKind.SOLID, "minecraft:coal_ore");
        // Unloaded cells are never exposed even when adjacent to reachable air.
        builder.set(0, 64, 1, NavBlockKind.UNLOADED, null);
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(
                        builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        SceneSummary.BlockGroup ore = blockGroup(summary, "minecraft:coal_ore");
        assertEquals(1, ore.count(), "only the exposed ore is visible");
        assertEquals(List.of(new SceneSummary.Point(1, 64, 0)), ore.points());
        assertEquals(ore.nearest(), ore.points().get(0));
    }

    @Test
    void reportsGenericStoneFamilyWithRealRegistryIds() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        builder.set(1, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:deepslate");
        builder.set(-1, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:cobblestone");
        builder.set(0, NavTestWorld.GROUND, 1, NavBlockKind.SOLID, "minecraft:stone_bricks");
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(
                        builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(4, summary.blocks().size());
        for (SceneSummary.BlockGroup group : summary.blocks()) {
            assertEquals("stone", group.category());
        }
        assertEquals("minecraft:stone", summary.blocks().get(0).id());
        assertEquals(new SceneSummary.Point(0, NavTestWorld.GROUND - 1, 0), summary.blocks().get(0).nearest());
        assertEquals(
                Set.of("minecraft:deepslate", "minecraft:cobblestone", "minecraft:stone_bricks"),
                summary.blocks().stream()
                        .skip(1)
                        .map(SceneSummary.BlockGroup::id)
                        .collect(Collectors.toSet()));
        assertEquals(
                new SceneSummary.Point(1, NavTestWorld.GROUND, 0),
                blockGroup(summary, "minecraft:deepslate").nearest());
        assertEquals(
                new SceneSummary.Point(-1, NavTestWorld.GROUND, 0),
                blockGroup(summary, "minecraft:cobblestone").nearest());
        assertEquals(
                new SceneSummary.Point(0, NavTestWorld.GROUND, 1),
                blockGroup(summary, "minecraft:stone_bricks").nearest());
    }

    @Test
    void doesNotReportStoneWhenVisibleBlocksAreNotStone() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                builder.set(x, NavTestWorld.GROUND - 1, z, NavBlockKind.SOLID, "minecraft:dirt");
            }
        }
        builder.set(2, NavTestWorld.GROUND, 2, NavBlockKind.LOG, "minecraft:oak_log");
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(
                        builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                12,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertTrue(
                summary.blocks().stream().noneMatch(group -> "stone".equals(group.category())),
                "dirt and a log must not produce a stone group");
        assertEquals(
                List.of("log"),
                summary.blocks().stream().map(SceneSummary.BlockGroup::category).collect(Collectors.toList()));
    }

    @Test
    void summarizesTreeBlocksAndNearLogCandidates() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        NavTestWorld.addTree(builder, 5, 5, 4);
        NavWorldSnapshot world = builder.build();
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                "minecraft:forest",
                1000L,
                "rain",
                18.5,
                17,
                List.of());

        assertEquals(3, summary.blocks().size());
        SceneSummary.BlockGroup logs = summary.blocks().get(0);
        assertEquals("minecraft:oak_log", logs.id());
        assertEquals("log", logs.category());
        assertEquals(4, logs.count());
        assertEquals(new SceneSummary.Point(5, NavTestWorld.GROUND, 5), logs.nearest());
        assertEquals(
                List.of(
                        new SceneSummary.Point(5, NavTestWorld.GROUND, 5),
                        new SceneSummary.Point(5, NavTestWorld.GROUND + 1, 5),
                        new SceneSummary.Point(5, NavTestWorld.GROUND + 2, 5),
                        new SceneSummary.Point(5, NavTestWorld.GROUND + 3, 5)),
                logs.points());
        assertEquals(logs.nearest(), logs.points().get(0));
        SceneSummary.BlockGroup leaves = summary.blocks().get(1);
        assertEquals("minecraft:oak_leaves", leaves.id());
        assertEquals("leaves", leaves.category());
        assertEquals(9, leaves.count());
        assertEquals("minecraft:stone", summary.blocks().get(2).id());
        assertEquals("stone", summary.blocks().get(2).category());

        assertTrue(
                summary.candidates().stream()
                        .anyMatch(candidate -> candidate.tags().contains("near_logs")),
                "standable cells near the tree should be tagged near_logs");
        for (SceneSummary.Candidate candidate : summary.candidates()) {
            assertTrue(NavGeometry.isStandable(world, candidate.x(), candidate.y(), candidate.z()));
        }
    }

    @Test
    void classifiesMeaningfulBlocksAndHazards() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        builder.set(3, 64, 3, NavBlockKind.WATER, "minecraft:water");
        builder.set(-3, 64, -3, NavBlockKind.LAVA, "minecraft:lava");
        builder.set(2, 64, -3, NavBlockKind.FIRE, "minecraft:fire");
        builder.set(6, 63, 6, NavBlockKind.SOLID, "minecraft:coal_ore");
        builder.set(-6, 64, -6, NavBlockKind.PASSABLE, "minecraft:dandelion");
        builder.set(7, 64, 7, NavBlockKind.PASSABLE, "minecraft:wheat");
        builder.set(-8, 64, 8, NavBlockKind.CACTUS, "minecraft:cactus");
        builder.set(8, 64, -8, NavBlockKind.POWDER_SNOW, "minecraft:powder_snow");
        NavWorldSnapshot world = builder.build();

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                "minecraft:forest",
                12000L,
                "thunder",
                20.0,
                20,
                List.of());

        assertEquals(
                List.of("ore", "water", "lava", "flower", "crop", "stone"),
                summary.blocks().stream().map(SceneSummary.BlockGroup::category).collect(Collectors.toList()));
        assertEquals("minecraft:coal_ore", summary.blocks().get(0).id());
        assertEquals(1, summary.blocks().get(0).count());
        assertEquals(new SceneSummary.Point(6, 63, 6), summary.blocks().get(0).nearest());
        assertEquals(
                List.of(new SceneSummary.Point(6, 63, 6)),
                summary.blocks().get(0).points(),
                "a single exposed block still yields exactly one point");

        assertEquals(
                List.of("water", "lava", "fire", "powder_snow", "cactus"),
                summary.hazards().stream().map(SceneSummary.BlockGroup::category).collect(Collectors.toList()));
        assertEquals(5, summary.hazards().size());
    }

    @Test
    void waterloggedSolidKeepsTheV1WaterCategory() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(3, 64, 3, NavBlockKind.WATER_SOLID, "minecraft:oak_stairs");
        NavWorldSnapshot world = builder.build();

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                8,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        SceneSummary.BlockGroup block = blockGroup(summary, "minecraft:oak_stairs");
        assertEquals("water", block.category());
        assertEquals(1, block.count());
        SceneSummary.BlockGroup hazard = summary.hazards().stream()
                .filter(group -> "minecraft:oak_stairs".equals(group.id()))
                .findFirst()
                .orElseThrow();
        assertEquals("water", hazard.category(),
                "v1 scene output must keep treating waterlogged solids as water");
    }

    @Test
    void stationBlocksAppearInNearestWithStationCategory() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        builder.set(2, 64, 0, NavBlockKind.SOLID, "minecraft:crafting_table");
        builder.set(-2, 64, 0, NavBlockKind.OBSTACLE, "minecraft:furnace");
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        SceneSummary.BlockGroup table = blockGroup(summary, "minecraft:crafting_table");
        assertEquals("station", table.category());
        assertEquals(new SceneSummary.Point(2, 64, 0), table.nearest());
        assertEquals(table.nearest(), table.points().get(0));
        assertEquals("station", blockGroup(summary, "minecraft:furnace").category());
        assertTrue(
                summary.blocks().indexOf(table)
                        < summary.blocks().indexOf(blockGroup(summary, "minecraft:stone")),
                "station groups keep priority over common stone");
    }

    @Test
    void coreStationIdsAreAllClassifiedAsStations() {
        String[] core = {
            "minecraft:crafting_table",
            "minecraft:furnace",
            "minecraft:chest",
            "minecraft:anvil",
            "minecraft:enchanting_table",
            "minecraft:smoker",
            "minecraft:blast_furnace",
            "minecraft:barrel"
        };
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        for (int i = 0; i < core.length; i++) {
            builder.set(2 + (i % 3), 64, 2 + (i / 3), NavBlockKind.OBSTACLE, core[i]);
        }
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        for (String id : core) {
            SceneSummary.BlockGroup group = blockGroup(summary, id);
            assertEquals("station", group.category(), id);
            assertFalse(group.points().isEmpty(), id);
        }
    }

    @Test
    void manyStationGroupsDoNotCrowdOutLogsLeavesOrOre() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        NavTestWorld.addTree(builder, 4, 4, 4);
        builder.set(2, NavTestWorld.GROUND - 1, -2, NavBlockKind.SOLID, "minecraft:coal_ore");
        int placed = 0;
        for (String id : StationCatalog.SUPPORTED) {
            if (placed >= 18) {
                break;
            }
            int x = -8 + (placed % 5) * 2;
            int z = 6 + (placed / 5) * 2;
            builder.set(x, 64, z, NavBlockKind.OBSTACLE, id);
            placed++;
        }
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(SceneProbe.MAX_BLOCKS, summary.blocks().size());
        assertEquals(
                List.of("log", "leaves", "ore"),
                summary.blocks().subList(0, 3).stream()
                        .map(SceneSummary.BlockGroup::category)
                        .collect(Collectors.toList()));
        assertEquals(
                13,
                summary.blocks().stream().filter(group -> "station".equals(group.category())).count(),
                "stations fill the remaining bounded slots");
        assertTrue(summary.blocks().stream().allMatch(group -> !"stone".equals(group.category())));
    }

    @Test
    void requestedStationPointsAreReachableThroughTheExistingReachPlanner() throws Exception {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        builder.set(2, 64, 0, NavBlockKind.SOLID, "minecraft:crafting_table");
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, 64, 0));

        Map<String, List<SceneSummary.Point>> points = SceneProbe.requestedBlockPoints(
                snapshot,
                SceneProbe.DEFAULT_PERCEPTION_SIZE,
                List.of("minecraft:crafting_table"));
        assertFalse(points.getOrDefault("minecraft:crafting_table", List.of()).isEmpty());
        SceneSummary.Point point = points.get("minecraft:crafting_table").get(0);
        BlockReachResult reach = BlockReachPlanner.plan(
                snapshot.world(),
                snapshot.player(),
                new GatherBlock(point.x(), point.y(), point.z()),
                "minecraft:crafting_table",
                4.25,
                false,
                false);
        assertTrue(reach.reachable());
        assertNotNull(reach.stand());
        assertNotNull(reach.face());
    }

    @Test
    void candidateListKeepsTreeAndOreTagsTogether() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        NavTestWorld.addTree(builder, 0, 10, 6);
        builder.set(1, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        NavWorldSnapshot world = builder.build();
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                "minecraft:stony_shore",
                6000L,
                "clear",
                20.0,
                20,
                List.of());
        assertTrue(
                summary.candidates().stream()
                        .anyMatch(candidate -> candidate.tags().contains("near_logs")),
                "a tree candidate must survive a cluster of nearby ore candidates");
        assertTrue(
                summary.candidates().stream()
                        .anyMatch(candidate -> candidate.tags().contains("near_ore")),
                "ore candidate should still be present");
    }

    @Test
    void leafCanopyAloneTagsNearLogsCandidate() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        int x = 3;
        int y = NavTestWorld.GROUND + 1;
        int z = 0;
        builder.set(x, y, z, NavBlockKind.LOG, "minecraft:oak_log");
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                builder.set(x + dx, y + 1, z + dz, NavBlockKind.LEAVES, "minecraft:oak_leaves");
            }
        }
        NavWorldSnapshot world = builder.build();
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                "minecraft:brushland",
                1000L,
                "clear",
                20.0,
                20,
                List.of());
        assertTrue(
                summary.candidates().stream()
                        .anyMatch(candidate -> candidate.tags().contains("near_logs")),
                "leaf canopy should attract a candidate for the single-log bush tree");
    }

    @Test
    void filtersCandidatesToStandableSafeLoadedCells() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(3, 64, 3, NavBlockKind.WATER, "minecraft:water");
        builder.set(4, 64, 3, NavBlockKind.WATER, "minecraft:water");
        builder.set(6, 64, 6, NavBlockKind.UNLOADED, null);
        NavWorldSnapshot world = builder.build();
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                12,
                OVERWORLD,
                PLAINS,
                6000L,
                "clear",
                20.0,
                20,
                List.of());

        assertFalse(summary.candidates().isEmpty());
        for (SceneSummary.Candidate candidate : summary.candidates()) {
            assertTrue(NavGeometry.isStandable(world, candidate.x(), candidate.y(), candidate.z()));
            assertFalse(NavGeometry.dangerAdjacent(world, candidate.x(), candidate.y(), candidate.z()));
            assertTrue(candidate.distance() <= 12.0);
            assertFalse(
                    Math.max(Math.abs(candidate.x() - 3), Math.abs(candidate.z() - 3)) <= 1,
                    "cells adjacent to water must not be candidates");
            assertFalse(candidate.x() == 6 && candidate.y() == 64 && candidate.z() == 6);
        }
    }

    @Test
    void reportsVisibleBlocksAcrossCubeButCandidatesRespectRadius() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(24);
        builder.set(10, 64, 10, NavBlockKind.LOG, "minecraft:oak_log");
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        SceneSummary small = SceneProbe.summarize(snapshot, 8, OVERWORLD, PLAINS, 0L, "clear", 20.0, 20, List.of());
        assertEquals(
                1,
                logGroups(small),
                "visible cube block is reported even outside request radius 8");
        for (SceneSummary.Candidate candidate : small.candidates()) {
            assertTrue(candidate.distance() <= 8.0);
        }

        SceneSummary large = SceneProbe.summarize(snapshot, 16, OVERWORLD, PLAINS, 0L, "clear", 20.0, 20, List.of());
        assertEquals(1, logGroups(large));
        assertEquals("log", large.blocks().get(0).category());
        assertEquals(1, large.blocks().get(0).count());

        assertEquals(
                1,
                logGroups(SceneProbe.summarize(
                        snapshot, 24, OVERWORLD, PLAINS, 0L, "clear", 20.0, 20, List.of())));
        assertThrows(
                IllegalArgumentException.class,
                () -> SceneProbe.summarize(snapshot, 7, OVERWORLD, PLAINS, 0L, "clear", 20.0, 20, List.of()));
        assertThrows(
                IllegalArgumentException.class,
                () -> SceneProbe.summarize(snapshot, 25, OVERWORLD, PLAINS, 0L, "clear", 20.0, 20, List.of()));
    }

    @Test
    void capsEveryOutputList() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        for (int i = 0; i < 20; i++) {
            builder.set(2 + (i % 5), 64, 2 + (i / 5), NavBlockKind.LOG, "minecraft:mod" + i + "_log");
        }
        for (int i = 0; i < 10; i++) {
            builder.set(-2 - (i % 5), 68, -2 - (i / 5), NavBlockKind.FIRE, "minecraft:mod_fire_" + i);
        }
        NavWorldSnapshot world = builder.build();

        List<SceneProbe.EntitySample> entities = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            entities.add(new SceneProbe.EntitySample(
                    "minecraft:zombie_" + i,
                    SceneProbe.EntityCategory.HOSTILE,
                    i + 1,
                    NavTestWorld.GROUND,
                    0));
        }

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                entities);

        assertEquals(SceneProbe.MAX_BLOCKS, summary.blocks().size());
        assertTrue(
                summary.blocks().stream().allMatch(group -> "log".equals(group.category())),
                "stone must not crowd higher-priority log groups out of the bounded list");
        assertEquals(SceneProbe.MAX_HAZARDS, summary.hazards().size());
        assertEquals(SceneProbe.MAX_CANDIDATES, summary.candidates().size());
        assertEquals(SceneProbe.MAX_ENTITIES, summary.entities().size());
        assertEquals(16, SceneProbe.MAX_BLOCKS);
        assertEquals(8, SceneProbe.MAX_HAZARDS);
        assertEquals(8, SceneProbe.MAX_CANDIDATES);
        assertEquals(8, SceneProbe.MAX_ENTITIES);
        for (int i = 0; i < summary.entities().size(); i++) {
            assertEquals("minecraft:zombie_" + i, summary.entities().get(i).type());
        }
    }

    @Test
    void manyStoneGroupsDoNotCrowdOutLogsOrOre() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(16);
        NavTestWorld.addTree(builder, 4, 4, 4);
        builder.set(2, NavTestWorld.GROUND, -2, NavBlockKind.SOLID, "minecraft:coal_ore");
        String[] stoneVariants = {
            "minecraft:smooth_stone",
            "minecraft:cobblestone",
            "minecraft:mossy_cobblestone",
            "minecraft:stone_bricks",
            "minecraft:mossy_stone_bricks",
            "minecraft:cracked_stone_bricks",
            "minecraft:chiseled_stone_bricks",
            "minecraft:granite",
            "minecraft:polished_granite",
            "minecraft:diorite",
            "minecraft:polished_diorite",
            "minecraft:andesite",
            "minecraft:polished_andesite",
            "minecraft:deepslate",
            "minecraft:cobbled_deepslate",
            "minecraft:polished_deepslate",
            "minecraft:deepslate_bricks",
            "minecraft:deepslate_tiles",
            "minecraft:chiseled_deepslate",
            "minecraft:tuff"
        };
        for (int i = 0; i < stoneVariants.length; i++) {
            builder.set(
                    -8 + (i % 5),
                    NavTestWorld.GROUND,
                    3 + (i / 5),
                    NavBlockKind.SOLID,
                    stoneVariants[i]);
        }
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(
                        builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(SceneProbe.MAX_BLOCKS, summary.blocks().size());
        assertEquals(
                List.of("log", "leaves", "ore"),
                summary.blocks().subList(0, 3).stream()
                        .map(SceneSummary.BlockGroup::category)
                        .collect(Collectors.toList()),
                "logs/leaves/ore keep their priority even with many visible stone groups");
        assertEquals(
                13,
                summary.blocks().stream().filter(group -> "stone".equals(group.category())).count(),
                "stone fills only the remaining bounded slots");
        assertTrue(
                summary.blocks().stream().anyMatch(group -> "minecraft:stone".equals(group.id())),
                "the natural stone ground still appears inside the bounded list");
    }

    @Test
    void entityCategoriesDistancesAndPrivacyAreBounded() {
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0);
        List<SceneProbe.EntitySample> entities = List.of(
                new SceneProbe.EntitySample(
                        "minecraft:zombie", SceneProbe.EntityCategory.HOSTILE, 1.0, 64.0, 1.0),
                new SceneProbe.EntitySample(
                        "minecraft:cow", SceneProbe.EntityCategory.PASSIVE, 2.0, 64.0, 2.0),
                new SceneProbe.EntitySample(
                        "minecraft:player", SceneProbe.EntityCategory.PLAYER, 3.0, 64.0, 3.0),
                new SceneProbe.EntitySample(
                        "minecraft:armor_stand", SceneProbe.EntityCategory.OTHER, 4.0, 64.0, 4.0),
                new SceneProbe.EntitySample(
                        "minecraft:zombie", SceneProbe.EntityCategory.HOSTILE, 100.0, 64.0, 100.0));

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(NavTestWorld.flat(16), player),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                entities);

        assertEquals(4, summary.entities().size(), "entities outside radius are dropped");
        assertEquals(
                List.of("hostile", "passive", "player", "other"),
                summary.entities().stream().map(SceneSummary.EntityInfo::category).collect(Collectors.toList()));
        assertEquals(
                List.of("minecraft:zombie", "minecraft:cow", "minecraft:player", "minecraft:armor_stand"),
                summary.entities().stream().map(SceneSummary.EntityInfo::type).collect(Collectors.toList()));
        for (SceneSummary.EntityInfo entity : summary.entities()) {
            assertTrue(entity.distance() <= 16.0);
        }

        JsonObject json = summary.toJson();
        JsonArray entityArray = json.getAsJsonArray("entities");
        assertEquals(4, entityArray.size());
        JsonObject zombie = entityArray.get(0).getAsJsonObject();
        assertEquals("minecraft:zombie", zombie.get("type").getAsString());
        assertEquals("hostile", zombie.get("category").getAsString());
        assertFalse(zombie.has("name"));
        assertFalse(zombie.has("uuid"));
        assertFalse(zombie.has("message"));
    }

    @Test
    void toJsonKeepsEmptyBiomeStringAndAllArrays() {
        SceneSummary summary = new SceneSummary(
                OVERWORLD,
                null,
                6000L,
                "clear",
                new SceneSummary.Player(1.0, 64.0, 2.0, 90.0F, 0.0F),
                20.0,
                20,
                new SceneSummary.Perception(57, "exposed_connected", 1234),
                List.of(new SceneSummary.BlockGroup(
                        "minecraft:oak_log",
                        "log",
                        23,
                        new SceneSummary.Point(-370, 100, 120),
                        List.of(
                                new SceneSummary.Point(-370, 100, 120),
                                new SceneSummary.Point(-369, 100, 120)))),
                List.of(new SceneSummary.BlockGroup(
                        "minecraft:water", "water", 5, new SceneSummary.Point(-365, 96, 123))),
                List.of(new SceneSummary.Candidate(-369, 99, 121, 8.2, List.of("near_logs", "open"))),
                List.of(new SceneSummary.EntityInfo(
                        "minecraft:zombie", "hostile", 12.3, -360.0, 99.0, 130.0)));
        JsonObject json = summary.toJson();

        assertEquals("", json.get("biome").getAsString());
        assertFalse(json.get("biome").isJsonNull());
        assertNotNull(json.getAsJsonArray("blocks"));
        assertNotNull(json.getAsJsonArray("hazards"));
        assertNotNull(json.getAsJsonArray("candidates"));
        assertNotNull(json.getAsJsonArray("entities"));
        assertEquals("log", json.getAsJsonArray("blocks").get(0).getAsJsonObject().get("category").getAsString());
        JsonObject blockJson = json.getAsJsonArray("blocks").get(0).getAsJsonObject();
        JsonArray points = blockJson.getAsJsonArray("points");
        assertNotNull(points, "block groups additively expose points");
        assertEquals(2, points.size());
        assertEquals(-370, points.get(0).getAsJsonObject().get("x").getAsInt());
        assertEquals(100, points.get(0).getAsJsonObject().get("y").getAsInt());
        assertEquals(120, points.get(0).getAsJsonObject().get("z").getAsInt());
        assertEquals(-369, points.get(1).getAsJsonObject().get("x").getAsInt());
        // The legacy fields remain untouched next to the additive array.
        assertEquals(23, blockJson.get("count").getAsInt());
        assertEquals(-370, blockJson.getAsJsonObject("nearest").get("x").getAsInt());
        assertFalse(
                json.getAsJsonArray("hazards").get(0).getAsJsonObject().has("points"),
                "hazard groups omit points and keep their legacy JSON shape");
        assertEquals(
                "near_logs",
                json.getAsJsonArray("candidates")
                        .get(0)
                        .getAsJsonObject()
                        .getAsJsonArray("tags")
                        .get(0)
                        .getAsString());
        assertEquals(
                90.0,
                json.getAsJsonObject("player").get("yaw").getAsDouble());
    }

    @Test
    void blockIdFallbacksKeepClassificationStable() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(2, 64, 2, NavBlockKind.SOLID, "minecraft:deepslate_iron_ore");
        builder.set(-2, 64, -2, NavBlockKind.PASSABLE, "minecraft:red_tulip");
        builder.set(3, 64, -3, NavBlockKind.PASSABLE, "minecraft:carrots");
        NavWorldSnapshot world = builder.build();
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                12,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(
                Set.of("ore", "flower", "crop", "stone"),
                summary.blocks().stream().map(SceneSummary.BlockGroup::category).collect(Collectors.toSet()));
    }

    @Test
    void sealedUndergroundCaveBlockAndFootholdAreNotPerceived() {
        NavWorldSnapshot.Builder builder = solidBuilder(12, 56, 16);
        builder.set(0, 64, 0, NavBlockKind.AIR, null);
        builder.set(0, 65, 0, NavBlockKind.AIR, null);
        // A sealed 1x2 cave four blocks away: standable, but not connected to
        // the player's open component.
        builder.set(4, 64, 0, NavBlockKind.AIR, null);
        builder.set(4, 65, 0, NavBlockKind.AIR, null);
        builder.set(4, 64, 1, NavBlockKind.LOG, "minecraft:oak_log");
        NavWorldSnapshot world = builder.build();

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertTrue(NavGeometry.isStandable(world, 4, 64, 0), "sealed cave cell is physically standable");
        assertTrue(summary.candidates().isEmpty(), "sealed cave foothold is not reachable");
        assertTrue(
                summary.blocks().stream().noneMatch(group -> "log".equals(group.category())),
                "sealed cave log has no reachable exposed face");
        assertTrue(
                summary.blocks().stream().anyMatch(group -> "stone".equals(group.category())),
                "the stone wall touching the player's open cells is exposed");
        assertTrue(summary.hazards().isEmpty());
        assertEquals(2, summary.perception().connectedOpenCells(), "only the player's foot/head are reachable");
    }

    @Test
    void connectedCaveBlockAndFootholdArePerceived() {
        NavWorldSnapshot.Builder builder = solidBuilder(12, 56, 16);
        builder.set(0, 64, 0, NavBlockKind.AIR, null);
        builder.set(0, 65, 0, NavBlockKind.AIR, null);
        for (int x = 1; x <= 4; x++) {
            builder.set(x, 64, 0, NavBlockKind.AIR, null);
        }
        builder.set(4, 65, 0, NavBlockKind.AIR, null);
        builder.set(4, 64, 1, NavBlockKind.AIR, null);
        builder.set(4, 64, 2, NavBlockKind.LOG, "minecraft:oak_log");
        NavWorldSnapshot world = builder.build();

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(2, summary.blocks().size());
        SceneSummary.BlockGroup logs = summary.blocks().get(0);
        assertEquals("log", logs.category());
        assertEquals(1, logs.count());
        assertEquals(new SceneSummary.Point(4, 64, 2), logs.nearest());
        assertEquals("stone", summary.blocks().get(1).category());
        assertEquals(8, summary.perception().connectedOpenCells());

        SceneSummary.Candidate cave = summary.candidates().stream()
                .filter(candidate -> candidate.x() == 4 && candidate.y() == 64 && candidate.z() == 0)
                .findFirst()
                .orElseThrow();
        assertTrue(cave.tags().contains("near_logs"));
    }

    private static NavWorldSnapshot.Builder solidBuilder(int radius, int minY, int height) {
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(-radius, minY, -radius, radius * 2 + 1, height, radius * 2 + 1);
        for (int y = minY; y < minY + height; y++) {
            for (int z = -radius; z <= radius; z++) {
                for (int x = -radius; x <= radius; x++) {
                    builder.set(x, y, z, NavBlockKind.SOLID, "minecraft:stone");
                }
            }
        }
        return builder;
    }

    @Test
    void perceptionMetadataCountsConnectedOpenCellsAndIsInJson() {
        NavWorldSnapshot world = NavTestWorld.flat(16);
        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        SceneSummary.Perception perception = summary.perception();
        assertEquals(SceneProbe.DEFAULT_PERCEPTION_SIZE, perception.size());
        assertEquals("exposed_connected", perception.mode());
        // Flat snapshot air: 9 layers (y=64..72) x 33 x 33 inside the 57 cube.
        assertEquals(9 * 33 * 33, perception.connectedOpenCells());
        assertEquals(1, summary.blocks().size());
        assertEquals("stone", summary.blocks().get(0).category());

        JsonObject json = summary.toJson();
        JsonObject perceptionJson = json.getAsJsonObject("perception");
        assertNotNull(perceptionJson);
        assertEquals(57, perceptionJson.get("size").getAsInt());
        assertEquals("exposed_connected", perceptionJson.get("mode").getAsString());
        assertEquals(9801, perceptionJson.get("connected_open_cells").getAsInt());
        assertNotNull(json.getAsJsonArray("blocks"));
        assertNotNull(json.getAsJsonArray("hazards"));
        assertNotNull(json.getAsJsonArray("candidates"));
        assertNotNull(json.getAsJsonArray("entities"));
    }

    @Test
    void perceptionSizeIsClampedToTheSupportedRange() {
        assertEquals(33, SceneProbe.normalizePerceptionSize(1));
        assertEquals(33, SceneProbe.normalizePerceptionSize(SceneProbe.MIN_PERCEPTION_SIZE));
        assertEquals(57, SceneProbe.normalizePerceptionSize(57));
        assertEquals(65, SceneProbe.normalizePerceptionSize(SceneProbe.MAX_PERCEPTION_SIZE));
        assertEquals(65, SceneProbe.normalizePerceptionSize(1000));
    }

    @Test
    void unloadedCellsNeverExposeOrConnectBlocks() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-12, 56, -12, 25, 16, 25);
        builder.set(0, 64, 0, NavBlockKind.AIR, null);
        builder.set(0, 65, 0, NavBlockKind.AIR, null);
        builder.set(3, 64, 3, NavBlockKind.LOG, "minecraft:oak_log");
        NavWorldSnapshot world = builder.build();

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertTrue(summary.blocks().isEmpty(), "an unloaded neighbour cannot expose a log");
        assertTrue(summary.candidates().isEmpty(), "unloaded ground cannot produce candidates");
        assertEquals(2, summary.perception().connectedOpenCells());
    }

    @Test
    void perceptionCubeBoundaryLimitsBlockReporting() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(24);
        builder.set(16, 64, 0, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(17, 64, 0, NavBlockKind.LOG, "minecraft:birch_log");
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        SceneSummary small = SceneProbe.summarize(
                snapshot, 24, 33, OVERWORLD, PLAINS, 0L, "clear", 20.0, 20, List.of());
        assertEquals(33, small.perception().size());
        assertEquals(1, logGroups(small), "birch log at x=17 is outside the x<=16 cube");
        assertEquals("minecraft:oak_log", small.blocks().get(0).id());

        SceneSummary large = SceneProbe.summarize(
                snapshot, 24, 35, OVERWORLD, PLAINS, 0L, "clear", 20.0, 20, List.of());
        assertEquals(35, large.perception().size());
        assertEquals(
                Set.of("minecraft:oak_log", "minecraft:birch_log"),
                large.blocks().stream()
                        .filter(group -> "log".equals(group.category()))
                        .map(SceneSummary.BlockGroup::id)
                        .collect(Collectors.toSet()));
    }

    @Test
    void waterIsNotTraversableAndHidesBlocksBehindIt() {
        NavWorldSnapshot.Builder builder = solidBuilder(12, 56, 16);
        builder.set(0, 64, 0, NavBlockKind.AIR, null);
        builder.set(0, 65, 0, NavBlockKind.AIR, null);
        builder.set(1, 64, 0, NavBlockKind.AIR, null);
        builder.set(2, 64, 0, NavBlockKind.AIR, null);
        builder.set(3, 64, 0, NavBlockKind.WATER, "minecraft:water");
        builder.set(4, 64, 0, NavBlockKind.WATER, "minecraft:water");
        builder.set(5, 64, 0, NavBlockKind.AIR, null);
        builder.set(5, 65, 0, NavBlockKind.AIR, null);
        builder.set(5, 64, 1, NavBlockKind.LOG, "minecraft:oak_log");
        NavWorldSnapshot world = builder.build();

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(1, summary.hazards().size());
        assertEquals("water", summary.hazards().get(0).category());
        assertEquals(1, summary.hazards().get(0).count(), "only the water face touching reachable air is visible");
        assertEquals(new SceneSummary.Point(3, 64, 0), summary.hazards().get(0).nearest());
        assertTrue(
                summary.hazards().get(0).points().isEmpty(),
                "hazard groups keep the legacy nearest-only shape");
        assertEquals(2, summary.blocks().size(), "water and exposed stone are visible; the log behind is not");
        assertEquals("water", summary.blocks().get(0).category());
        assertEquals("stone", summary.blocks().get(1).category());
        assertTrue(
                summary.blocks().stream().noneMatch(group -> "log".equals(group.category())),
                "leaves/water are strict blockers for now");
        assertEquals(4, summary.perception().connectedOpenCells());
    }

    @Test
    void leavesAreStrictBlockersAndHideBlocksBehindThem() {
        NavWorldSnapshot.Builder builder = solidBuilder(12, 56, 16);
        builder.set(0, 64, 0, NavBlockKind.AIR, null);
        builder.set(0, 65, 0, NavBlockKind.AIR, null);
        builder.set(1, 64, 0, NavBlockKind.AIR, null);
        builder.set(2, 64, 0, NavBlockKind.AIR, null);
        builder.set(3, 64, 0, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        builder.set(4, 64, 0, NavBlockKind.AIR, null);
        builder.set(4, 65, 0, NavBlockKind.AIR, null);
        builder.set(4, 64, 1, NavBlockKind.LOG, "minecraft:oak_log");
        NavWorldSnapshot world = builder.build();

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(2, summary.blocks().size());
        assertEquals("leaves", summary.blocks().get(0).category());
        assertEquals(1, summary.blocks().get(0).count());
        assertEquals("stone", summary.blocks().get(1).category());
        assertTrue(
                summary.blocks().stream().noneMatch(group -> "log".equals(group.category())),
                "the oak log behind the leaves must stay hidden");
        assertEquals(4, summary.perception().connectedOpenCells());
    }

    @Test
    void sealedLogAndOreDoNotTagConnectedCandidates() {
        NavWorldSnapshot.Builder builder = solidBuilder(12, 56, 16);
        builder.set(0, 64, 0, NavBlockKind.AIR, null);
        builder.set(0, 65, 0, NavBlockKind.AIR, null);
        builder.set(1, 64, 0, NavBlockKind.AIR, null);
        builder.set(1, 65, 0, NavBlockKind.AIR, null);
        builder.set(2, 64, 1, NavBlockKind.AIR, null);
        builder.set(2, 64, 2, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(3, 64, 1, NavBlockKind.SOLID, "minecraft:coal_ore");
        NavWorldSnapshot world = builder.build();

        SceneSummary summary = SceneProbe.summarize(
                NavTestWorld.snapshot(world, NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                OVERWORLD,
                PLAINS,
                0L,
                "clear",
                20.0,
                20,
                List.of());

        assertEquals(1, summary.candidates().size());
        SceneSummary.Candidate candidate = summary.candidates().get(0);
        assertEquals(1, candidate.x());
        assertEquals(NavTestWorld.GROUND, candidate.y());
        assertTrue(candidate.tags().isEmpty(), "sealed log/ore must not add near_logs/near_ore");
        assertTrue(
                summary.blocks().stream()
                        .noneMatch(group -> "log".equals(group.category()) || "ore".equals(group.category())),
                "sealed log/ore must not be exposed");
        assertTrue(summary.blocks().stream().anyMatch(group -> "stone".equals(group.category())));
        assertEquals(4, summary.perception().connectedOpenCells());
    }

    @Test
    void fullPerceptionCubeFlatSnapshotReportsBoundedStoneOnly() {
        int size = SceneProbe.DEFAULT_PERCEPTION_SIZE;
        int half = size / 2;
        int baseY = NavTestWorld.GROUND;
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(-half, baseY - half, -half, size, size, size);
        for (int y = baseY - half; y <= baseY + half; y++) {
            for (int z = -half; z <= half; z++) {
                for (int x = -half; x <= half; x++) {
                    if (y < baseY) {
                        builder.set(x, y, z, NavBlockKind.SOLID, "minecraft:stone");
                    } else {
                        builder.set(x, y, z, NavBlockKind.AIR, null);
                    }
                }
            }
        }
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, baseY, 0));

        SceneSummary summary = SceneProbe.summarize(
                snapshot, 24, size, OVERWORLD, PLAINS, 0L, "clear", 20.0, 20, List.of());

        assertEquals(size, summary.perception().size());
        assertEquals(29 * 57 * 57, summary.perception().connectedOpenCells());
        assertEquals(1, summary.blocks().size(), "the exposed top stone layer is the only block group");
        SceneSummary.BlockGroup stone = summary.blocks().get(0);
        assertEquals("minecraft:stone", stone.id());
        assertEquals("stone", stone.category());
        assertEquals(57 * 57, stone.count());
        assertEquals(new SceneSummary.Point(0, baseY - 1, 0), stone.nearest());
        assertEquals(SceneProbe.MAX_CANDIDATES, summary.candidates().size());
        for (SceneSummary.Candidate candidate : summary.candidates()) {
            assertTrue(candidate.distance() <= 24.0);
        }
    }

    private static SceneSummary.BlockGroup blockGroup(SceneSummary summary, String id) {
        return summary.blocks().stream()
                .filter(group -> id.equals(group.id()))
                .findFirst()
                .orElseThrow();
    }

    private static long logGroups(SceneSummary summary) {
        return summary.blocks().stream()
                .filter(group -> "log".equals(group.category()))
                .count();
    }
}
