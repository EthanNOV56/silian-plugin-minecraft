package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class NavBlockIdTest {
    @Test
    void recognizesModdedWoodSuffixesButNotPlanks() {
        assertTrue(NavBlockId.isLog("terralith:stripped_custom_log"));
        assertTrue(NavBlockId.isLog("terralith:custom_wood"));
        assertTrue(NavBlockId.isLog("minecraft:crimson_stem"));
        assertTrue(NavBlockId.isLog("minecraft:warped_hyphae"));
        assertTrue(NavBlockId.isLeaves("terralith:golden_leaves"));

        assertFalse(NavBlockId.isLog("minecraft:oak_planks"));
        assertFalse(NavBlockId.isLog("minecraft:oak_fence"));
        assertFalse(NavBlockId.isLog("terralith:loggable_thing"));
        assertFalse(NavBlockId.isLeaves("minecraft:oak_sapling"));
        assertFalse(NavBlockId.isLog(null));
    }
}
