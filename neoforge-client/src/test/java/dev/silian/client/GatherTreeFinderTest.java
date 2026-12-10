package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class GatherTreeFinderTest {
    @Test
    void findsNearestNaturalTreeWithoutFovGate() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(14);
        NavTestWorld.addTree(builder, 0, 5, 3);
        NavTestWorld.addTree(builder, 0, 10, 3);
        NavPlayerState player = NavTestWorld.player(0, NavTestWorld.GROUND, 0, 180.0F, 0.0F);
        GatherTreeFinder.Result result = GatherTreeFinder.find(
                NavTestWorld.snapshot(builder.build(), player), 16);
        assertNotNull(result.trees());
        assertTrue(result.trees().size() >= 2);
        assertEquals(5, result.trees().get(0).trunkZ());
        assertEquals("minecraft:oak_log", result.trees().get(0).blockId());
        assertEquals(3, result.trees().get(0).totalLogs());
    }

    @Test
    void rejectsStrippedWoodLogsAndWoodBlocks() {
        NavWorldSnapshot.Builder stripped = NavTestWorld.flatBuilder(10);
        for (int y = NavTestWorld.GROUND; y < NavTestWorld.GROUND + 3; y++) {
            stripped.set(0, y, 5, NavBlockKind.LOG, "minecraft:stripped_oak_log");
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                stripped.set(dx, NavTestWorld.GROUND + 3, 5 + dz, NavBlockKind.LEAVES, "minecraft:oak_leaves");
            }
        }
        assertEquals(
                0,
                GatherTreeFinder.find(
                                NavTestWorld.snapshot(
                                        stripped.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                                16)
                        .trees()
                        .size());

        NavWorldSnapshot.Builder wood = NavTestWorld.flatBuilder(10);
        for (int y = NavTestWorld.GROUND; y < NavTestWorld.GROUND + 3; y++) {
            wood.set(0, y, 5, NavBlockKind.LOG, "terralith:custom_wood");
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                wood.set(dx, NavTestWorld.GROUND + 3, 5 + dz, NavBlockKind.LEAVES, "terralith:custom_leaves");
            }
        }
        assertEquals(
                0,
                GatherTreeFinder.find(
                                NavTestWorld.snapshot(
                                        wood.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                                16)
                        .trees()
                        .size());
    }

    @Test
    void acceptsSingleLogBushTreeAndRejectsSparseCanopy() {
        NavWorldSnapshot.Builder bush = NavTestWorld.flatBuilder(10);
        int x = 0;
        int y = NavTestWorld.GROUND + 1;
        int z = 5;
        bush.set(x, y, z, NavBlockKind.LOG, "minecraft:oak_log");
        // Six-faced leaf wrapping: this is the brushland small tree that was
        // previously rejected as an "isolated log".
        bush.set(x + 1, y, z, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        bush.set(x - 1, y, z, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        bush.set(x, y + 1, z, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        bush.set(x, y - 1, z, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        bush.set(x, y, z + 1, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        bush.set(x, y, z - 1, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        List<GatherTree> trees = GatherTreeFinder.find(
                        NavTestWorld.snapshot(
                                bush.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                        16)
                .trees();
        assertEquals(1, trees.size());
        assertEquals(1, trees.get(0).totalLogs());
        assertTrue(trees.get(0).totalLeaves() >= 4);
        assertEquals(x, trees.get(0).trunkX());
        assertEquals(y, trees.get(0).trunkY());
        assertEquals(z, trees.get(0).trunkZ());

        NavWorldSnapshot.Builder sparse = NavTestWorld.flatBuilder(10);
        for (int yy = NavTestWorld.GROUND; yy < NavTestWorld.GROUND + 3; yy++) {
            sparse.set(0, yy, 5, NavBlockKind.LOG, "minecraft:oak_log");
        }
        sparse.set(0, NavTestWorld.GROUND + 3, 5, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        sparse.set(1, NavTestWorld.GROUND + 3, 5, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        assertEquals(
                0,
                GatherTreeFinder.find(
                                NavTestWorld.snapshot(
                                        sparse.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                                16)
                        .trees()
                        .size());
    }

    @Test
    void candidateListIsDistanceSorted() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(14);
        NavTestWorld.addTree(builder, 0, 12, 3);
        NavTestWorld.addTree(builder, 0, 5, 3);
        List<GatherTree> trees = GatherTreeFinder.find(
                        NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0)),
                        16)
                .trees();
        assertEquals(2, trees.size());
        assertEquals(5, trees.get(0).trunkZ());
        assertTrue(trees.get(0).distance() <= trees.get(1).distance());
    }
}
