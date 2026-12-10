package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

final class LandmarkFinderTest {
    @Test
    void findsCenterTreeWithStandAndBlockId() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(snapshot, 16);
        assertNotNull(result.target());
        assertEquals("tree", result.target().kind());
        assertEquals(0, result.target().trunkX());
        assertEquals(NavTestWorld.GROUND, result.target().trunkY());
        assertEquals(5, result.target().trunkZ());
        assertEquals(0, result.target().standX());
        assertEquals(4, result.target().standZ());
        assertEquals("minecraft:oak_log", result.target().blockId());
        assertTrue(result.target().distance() > 0.0);
    }

    @Test
    void horizontalFovIsInclusiveAtThirtyFiveDegrees() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        NavSnapshot inside = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0, 34.0F, 0.0F));
        assertNotNull(LandmarkFinder.findTree(inside, 16).target());

        NavSnapshot outside = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0, 36.0F, 0.0F));
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(outside, 16);
        assertNull(result.target());
        assertEquals("tree_out_of_fov", result.error());

        NavSnapshot verticalOutside = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0, 0.0F, 40.0F));
        LandmarkFinder.TreeSearchResult verticalResult = LandmarkFinder.findTree(verticalOutside, 16);
        assertNull(verticalResult.target());
        assertEquals("tree_out_of_fov", verticalResult.error());
    }

    @Test
    void treeBehindPlayerIsNotVisible() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0, 180.0F, 0.0F));
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(snapshot, 16);
        assertNull(result.target());
        assertEquals("tree_out_of_fov", result.error());
    }

    @Test
    void wallsOccludeButLeavesDoNotInvalidateTrunk() {
        NavWorldSnapshot.Builder wallBuilder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(wallBuilder, 0, 5, 3);
        for (int y = NavTestWorld.GROUND; y <= NavTestWorld.GROUND + 3; y++) {
            wallBuilder.set(0, y, 2, NavBlockKind.SOLID, "minecraft:stone");
        }
        LandmarkFinder.TreeSearchResult wall = LandmarkFinder.findTree(
                NavTestWorld.snapshot(
                        wallBuilder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNull(wall.target());
        assertEquals("tree_occluded", wall.error());

        NavWorldSnapshot.Builder leafBuilder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(leafBuilder, 0, 5, 3);
        leafBuilder.set(0, NavTestWorld.GROUND + 1, 2, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        LandmarkFinder.TreeSearchResult leaves = LandmarkFinder.findTree(
                NavTestWorld.snapshot(
                        leafBuilder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNotNull(leaves.target());
    }

    @Test
    void treeWithoutStandableSideIsRejected() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        for (int y = NavTestWorld.GROUND; y <= NavTestWorld.GROUND + 1; y++) {
            builder.set(1, y, 5, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(-1, y, 5, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(0, y, 4, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(0, y, 6, NavBlockKind.SOLID, "minecraft:stone");
        }
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNull(result.target());
        assertEquals("no_standable_side", result.error());
    }

    @Test
    void multipleTreesChooseTheBetterScore() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        NavTestWorld.addTree(builder, 3, 6, 3);
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNotNull(result.target());
        assertEquals(0, result.target().trunkX());
    }

    @Test
    void findsHighTreeCanopyTenBlocksAboveBase() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12, 60, 30);
        NavTestWorld.addTree(builder, 0, 5, 10);
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNotNull(result.target());
        assertEquals(NavTestWorld.GROUND, result.target().trunkY());
    }

    @Test
    void findsRealAcaciaSceneFromSaveWithHighCanopy() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-420, 95, 90, 46, 22, 41);
        for (int y = 95; y <= 116; y++) {
            for (int x = -420; x <= -375; x++) {
                for (int z = 90; z <= 130; z++) {
                    builder.set(x, y, z, NavBlockKind.AIR, null);
                }
            }
        }
        builder.set(-398, 103, 98, NavBlockKind.SOLID, "minecraft:grass_block");
        for (int y = 104; y <= 112; y++) {
            builder.set(-399, y, 98, NavBlockKind.LOG, "minecraft:acacia_log");
        }
        for (int y = 111; y <= 113; y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    builder.set(-399 + dx, y, 98 + dz, NavBlockKind.LEAVES, "minecraft:acacia_leaves");
                }
            }
        }
        NavPlayerState player = new NavPlayerState(
                -391.49435424131605,
                100.0,
                115.11582387948899,
                166.19989F,
                -30.4000015F,
                true,
                -392,
                100,
                115);
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(
                NavTestWorld.snapshot(builder.build(), player), 24);
        assertNotNull(result.target());
        assertEquals(-399, result.target().trunkX());
        assertEquals(104, result.target().trunkY());
        assertEquals(98, result.target().trunkZ());
        assertEquals(-398, result.target().standX());
        assertEquals(104, result.target().standY());
        assertEquals(98, result.target().standZ());
        assertEquals("minecraft:acacia_log", result.target().blockId());
    }

    @Test
    void acceptsLeafChainWithinTheCanopyDistanceBudget() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        for (int y = NavTestWorld.GROUND; y < NavTestWorld.GROUND + 3; y++) {
            builder.set(0, y, 5, NavBlockKind.LOG, "terralith:custom_log");
        }
        int leafY = NavTestWorld.GROUND + 3;
        for (int x = 0; x <= 4; x++) {
            builder.set(x, leafY, 5, NavBlockKind.LEAVES, "terralith:custom_leaves");
        }

        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNotNull(result.target());
        assertEquals("terralith:custom_log", result.target().blockId());
    }

    @Test
    void findsModdedTreeBlockIdsInFakeWorld() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        for (int y = NavTestWorld.GROUND; y < NavTestWorld.GROUND + 3; y++) {
            builder.set(0, y, 5, NavBlockKind.LOG, "terralith:custom_log");
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                builder.set(dx, NavTestWorld.GROUND + 3, 5 + dz, NavBlockKind.LEAVES, "terralith:custom_leaves");
            }
        }
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNotNull(result.target());
        assertEquals("terralith:custom_log", result.target().blockId());
    }

    @Test
    void usesUpperTrunkWhenBaseIsOutsideVerticalFov() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12, 55, 30);
        for (int y = 60; y <= 63; y++) {
            builder.set(0, y, 4, NavBlockKind.AIR, null);
        }
        builder.set(0, 59, 4, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(0, 59, 5, NavBlockKind.SOLID, "minecraft:stone");
        for (int y = 60; y <= 66; y++) {
            builder.set(0, y, 5, NavBlockKind.LOG, "terralith:custom_log");
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                builder.set(dx, 67, 5 + dz, NavBlockKind.LEAVES, "terralith:custom_leaves");
            }
        }
        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result = findWithDiagnostics(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                TreeRules.DEFAULTS,
                diagnostics);
        assertNotNull(result.target());
        assertEquals(60, result.target().trunkY());
        assertEquals(60, result.target().standY());
        assertTrue(diagnostics.stream().anyMatch(details -> details.has("base_pitch_delta")
                && details.get("base_pitch_delta").getAsDouble() > 25.0));
        assertTrue(diagnostics.stream().anyMatch(details -> details.has("aim_pitch_delta")
                && details.get("aim_pitch_delta").getAsDouble() <= 25.0));
    }

    @Test
    void acceptsSafeStandOneBlockAboveSlope() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        for (int y = NavTestWorld.GROUND; y <= NavTestWorld.GROUND; y++) {
            builder.set(1, y, 5, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(-1, y, 5, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(0, y, 4, NavBlockKind.SOLID, "minecraft:stone");
            builder.set(0, y, 6, NavBlockKind.SOLID, "minecraft:stone");
        }
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNotNull(result.target());
        assertEquals(NavTestWorld.GROUND + 1, result.target().standY());
    }

    @Test
    void rejectsCanopyNotAdjacentToTheTopLog() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        for (int y = NavTestWorld.GROUND; y < NavTestWorld.GROUND + 3; y++) {
            builder.set(0, y, 5, NavBlockKind.LOG, "terralith:custom_log");
        }
        // Leaves hang off the lower trunk, so they are discovered by the leaf
        // graph but are not in the six neighbours of the top log.
        builder.set(1, NavTestWorld.GROUND, 5, NavBlockKind.LEAVES, "terralith:custom_leaves");
        builder.set(-1, NavTestWorld.GROUND, 5, NavBlockKind.LEAVES, "terralith:custom_leaves");
        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result = findWithDiagnostics(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                TreeRules.DEFAULTS,
                diagnostics);
        assertNull(result.target());
        assertEquals("tree_without_canopy", result.error());
        JsonObject cluster = clusterDetails(diagnostics, 0);
        assertEquals(0, cluster.get("top_leaves").getAsInt());
        assertTrue(cluster.get("leaves").getAsInt() < 4);
        assertEquals("tree_without_canopy", cluster.get("rejection").getAsString());
        assertEquals("tree_without_canopy", summary(diagnostics).get("result").getAsString());
    }

    @Test
    void shortAndCanopyLessLogsAreExplicitFailures() {
        NavWorldSnapshot.Builder shortBuilder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(shortBuilder, 0, 5, 1);
        LandmarkFinder.TreeSearchResult shortResult = LandmarkFinder.findTree(
                NavTestWorld.snapshot(shortBuilder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNull(shortResult.target());
        assertEquals("tree_too_short", shortResult.error());

        NavWorldSnapshot.Builder bareBuilder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(bareBuilder, 0, 5, 3);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                bareBuilder.set(0 + dx, NavTestWorld.GROUND + 3, 5 + dz, NavBlockKind.AIR, null);
            }
        }
        LandmarkFinder.TreeSearchResult bareResult = LandmarkFinder.findTree(
                NavTestWorld.snapshot(bareBuilder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNull(bareResult.target());
        assertEquals("tree_without_canopy", bareResult.error());
    }

    @Test
    void connectsDiagonalLogsIn26Neighbourhood() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(0, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(0, NavTestWorld.GROUND + 1, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(1, NavTestWorld.GROUND + 2, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(1, NavTestWorld.GROUND + 3, 5, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result = findWithDiagnostics(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                TreeRules.DEFAULTS,
                diagnostics);
        assertNotNull(result.target());
        assertEquals(0, result.target().trunkX());
        assertEquals(NavTestWorld.GROUND, result.target().trunkY());
        assertEquals(3, clusterDetails(diagnostics, 0).get("log_blocks").getAsInt());
    }

    @Test
    void separatesMixedLogSpeciesAndReportsTheReason() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(0, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(1, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:birch_log");
        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result = findWithDiagnostics(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                TreeRules.DEFAULTS,
                diagnostics);
        assertNull(result.target());
        assertEquals("species_mismatch", result.error());
        assertTrue(clusterDetails(diagnostics, 0).get("species_mismatch").getAsInt() > 0);
        assertEquals(2, summary(diagnostics).get("cluster_count").getAsInt());
    }

    @Test
    void mergesMixedLogSpeciesWhenConfigured() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        for (int y = NavTestWorld.GROUND; y < NavTestWorld.GROUND + 2; y++) {
            builder.set(0, y, 5, NavBlockKind.LOG, "minecraft:oak_log");
            builder.set(1, y, 5, NavBlockKind.LOG, "minecraft:birch_log");
        }
        builder.set(0, NavTestWorld.GROUND + 2, 5, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        builder.set(1, NavTestWorld.GROUND + 2, 5, NavBlockKind.LEAVES, "minecraft:birch_leaves");
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        List<JsonObject> mixedDiagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult mixed = findWithDiagnostics(
                snapshot, 16, TreeRules.DEFAULTS.withAllowMixedLogs(true), mixedDiagnostics);
        assertNotNull(mixed.target());
        assertEquals(4, clusterDetails(mixedDiagnostics, 0).get("log_blocks").getAsInt());
        assertEquals(1, summary(mixedDiagnostics).get("cluster_count").getAsInt());
        assertEquals(0, summary(mixedDiagnostics).get("species_mismatch").getAsInt());

        List<JsonObject> strictDiagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult strict = findWithDiagnostics(
                snapshot, 16, TreeRules.DEFAULTS, strictDiagnostics);
        assertNotNull(strict.target());
        assertEquals(2, summary(strictDiagnostics).get("cluster_count").getAsInt());
        assertTrue(summary(strictDiagnostics).get("species_mismatch").getAsInt() > 0);
    }

    @Test
    void persistentLeavesCountByDefaultAndCanBeIgnored() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        for (int y = NavTestWorld.GROUND; y < NavTestWorld.GROUND + 3; y++) {
            builder.set(0, y, 5, NavBlockKind.LOG, "minecraft:oak_log");
        }
        builder.set(0, NavTestWorld.GROUND + 3, 5, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        builder.flags(0, NavTestWorld.GROUND + 3, 5, NavCellFlags.PERSISTENT_LEAVES);
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        List<JsonObject> includedDiagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult included =
                findWithDiagnostics(snapshot, 16, TreeRules.DEFAULTS, includedDiagnostics);
        assertNotNull(included.target());
        assertEquals(1, clusterDetails(includedDiagnostics, 0).get("persistent_leaves").getAsInt());
        assertEquals(1, clusterDetails(includedDiagnostics, 0).get("top_leaves").getAsInt());

        List<JsonObject> excludedDiagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult excluded = findWithDiagnostics(
                snapshot,
                16,
                TreeRules.DEFAULTS.withIncludePersistentLeaves(false),
                excludedDiagnostics);
        assertNull(excluded.target());
        assertEquals("tree_without_canopy", excluded.error());
        JsonObject cluster = clusterDetails(excludedDiagnostics, 0);
        assertEquals(1, cluster.get("persistent_leaves").getAsInt());
        assertEquals(0, cluster.get("top_leaves").getAsInt());
        assertEquals(0, cluster.get("leaves").getAsInt());
    }

    @Test
    void playerPlacedLogsAreSkippedWhenAttributable() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        builder.set(1, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.flags(1, NavTestWorld.GROUND, 5, NavCellFlags.PLAYER_PLACED_LOG);
        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result = findWithDiagnostics(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                TreeRules.DEFAULTS,
                diagnostics);
        assertNotNull(result.target());
        assertEquals(3, clusterDetails(diagnostics, 0).get("log_blocks").getAsInt());
        assertTrue(clusterDetails(diagnostics, 0).get("player_placed").getAsInt() > 0);
        assertEquals(1, summary(diagnostics).get("player_placed_skipped").getAsInt());
    }

    @Test
    void playerPlacedOnlySceneIsNotATree() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        for (int y = NavTestWorld.GROUND; y < NavTestWorld.GROUND + 3; y++) {
            builder.flags(0, y, 5, NavCellFlags.PLAYER_PLACED_LOG);
        }
        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result = findWithDiagnostics(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                TreeRules.DEFAULTS,
                diagnostics);
        assertNull(result.target());
        assertEquals("no_tree_in_range", result.error());
        assertEquals(3, summary(diagnostics).get("player_placed_skipped").getAsInt());
    }

    @Test
    void gapBridgeReconnectsTwoLogsTwoAbove() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(0, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(0, NavTestWorld.GROUND + 2, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(0, NavTestWorld.GROUND + 3, 5, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result =
                findWithDiagnostics(snapshot, 16, TreeRules.DEFAULTS, diagnostics);
        assertNotNull(result.target());
        assertEquals(2, clusterDetails(diagnostics, 0).get("log_blocks").getAsInt());
        assertEquals(1, clusterDetails(diagnostics, 0).get("bridge").getAsInt());
        assertEquals(1, summary(diagnostics).get("bridge").getAsInt());

        LandmarkFinder.TreeSearchResult withoutBridge = findWithDiagnostics(
                snapshot, 16, TreeRules.DEFAULTS.withBridgeTwoAbove(false), new ArrayList<>());
        assertNull(withoutBridge.target());
        assertEquals("tree_too_short", withoutBridge.error());
    }

    @Test
    void bridgeRequiresAPassableGap() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(0, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(0, NavTestWorld.GROUND + 1, 5, NavBlockKind.SOLID, "minecraft:stone");
        builder.set(0, NavTestWorld.GROUND + 2, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(0, NavTestWorld.GROUND + 3, 5, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        LandmarkFinder.TreeSearchResult result = LandmarkFinder.findTree(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16);
        assertNull(result.target());
        assertEquals("tree_too_short", result.error());
    }

    @Test
    void oversizedLogClusterAbortsAsTooLarge() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result = findWithDiagnostics(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                TreeRules.DEFAULTS.withSizeLimits(500, 2),
                diagnostics);
        assertNull(result.target());
        assertEquals("too_large", result.error());
        JsonObject cluster = clusterDetails(diagnostics, 0);
        assertTrue(cluster.get("tree_too_large").getAsBoolean());
        assertEquals("too_large", cluster.get("rejection").getAsString());
        assertEquals("max_size", cluster.get("too_large_reason").getAsString());
        assertEquals(1, summary(diagnostics).get("tree_too_large").getAsInt());
    }

    @Test
    void oversizedScanAbortsAsTooLarge() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        List<JsonObject> diagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult result = findWithDiagnostics(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                16,
                TreeRules.DEFAULTS.withSizeLimits(5, 100),
                diagnostics);
        assertNull(result.target());
        assertEquals("too_large", result.error());
        assertEquals("max_scan_size",
                clusterDetails(diagnostics, 0).get("too_large_reason").getAsString());
    }

    @Test
    void countsLeavesWithinMaxLeafDistanceFromLog() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(20);
        builder.set(0, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(0, NavTestWorld.GROUND + 1, 5, NavBlockKind.LOG, "minecraft:oak_log");
        for (int x = 0; x <= 16; x++) {
            builder.set(x, NavTestWorld.GROUND + 2, 5, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        }
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        List<JsonObject> defaultDiagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult full =
                findWithDiagnostics(snapshot, 16, TreeRules.DEFAULTS, defaultDiagnostics);
        assertNotNull(full.target());
        assertEquals(15, clusterDetails(defaultDiagnostics, 0).get("leaves").getAsInt());

        List<JsonObject> shortDiagnostics = new ArrayList<>();
        LandmarkFinder.TreeSearchResult truncated = findWithDiagnostics(
                snapshot,
                16,
                TreeRules.DEFAULTS.withLeafDistanceAndMinHeight(3, 2),
                shortDiagnostics);
        assertNotNull(truncated.target());
        assertEquals(3, clusterDetails(shortDiagnostics, 0).get("leaves").getAsInt());
    }

    private static LandmarkFinder.TreeSearchResult findWithDiagnostics(
            NavSnapshot snapshot,
            int maxDistance,
            TreeRules rules,
            List<JsonObject> diagnostics) {
        return LandmarkFinder.findTree(
                snapshot,
                maxDistance,
                (correlationId, event, details) -> diagnostics.add(details.deepCopy()),
                rules);
    }

    private static JsonObject clusterDetails(List<JsonObject> diagnostics, int index) {
        return diagnostics.stream()
                .filter(details -> details.has("cluster_index")
                        && details.get("cluster_index").getAsInt() == index)
                .findFirst()
                .orElseThrow();
    }

    private static JsonObject summary(List<JsonObject> diagnostics) {
        return diagnostics.stream()
                .filter(details -> details.has("summary") && details.get("summary").getAsBoolean())
                .findFirst()
                .orElseThrow();
    }
}
