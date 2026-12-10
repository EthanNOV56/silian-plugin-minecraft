package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pure rule-object tests: FallingTree defaults and fail-closed validation. */
final class TreeRulesTest {
    @Test
    void defaultsMatchTheDocumentedFallingTreeValues() {
        assertEquals(false, TreeRules.DEFAULTS.allowMixedLogs());
        assertEquals(500, TreeRules.DEFAULTS.maxScanSize());
        assertEquals(100, TreeRules.DEFAULTS.maxSize());
        assertEquals(15, TreeRules.DEFAULTS.maxLeafDistanceFromLog());
        assertTrue(TreeRules.DEFAULTS.includePersistentLeaves());
        assertEquals(1, TreeRules.DEFAULTS.minimumLeavesAroundTopLog());
        assertEquals(2, TreeRules.DEFAULTS.minHeight());
        assertTrue(TreeRules.DEFAULTS.bridgeTwoAbove());
    }

    @Test
    void copiesChangeOnlyTheRequestedRule() {
        TreeRules strict = TreeRules.DEFAULTS.withAllowMixedLogs(true);
        assertTrue(strict.allowMixedLogs());
        assertEquals(TreeRules.DEFAULTS.maxScanSize(), strict.maxScanSize());

        TreeRules noPersistent = TreeRules.DEFAULTS.withIncludePersistentLeaves(false);
        assertEquals(false, noPersistent.includePersistentLeaves());
        assertEquals(TreeRules.DEFAULTS.allowMixedLogs(), noPersistent.allowMixedLogs());

        TreeRules small = TreeRules.DEFAULTS.withSizeLimits(7, 3);
        assertEquals(7, small.maxScanSize());
        assertEquals(3, small.maxSize());
        assertEquals(15, small.maxLeafDistanceFromLog());

        TreeRules noBridge = TreeRules.DEFAULTS.withBridgeTwoAbove(false);
        assertEquals(false, noBridge.bridgeTwoAbove());
        assertTrue(noBridge.includePersistentLeaves());
    }

    @Test
    void invalidBudgetsFailClosed() {
        assertThrows(IllegalArgumentException.class, () -> new TreeRules(
                false, 0, 100, 15, true, 1, 2, true));
        assertThrows(IllegalArgumentException.class, () -> new TreeRules(
                false, 500, 0, 15, true, 1, 2, true));
        assertThrows(IllegalArgumentException.class, () -> new TreeRules(
                false, 500, 100, -1, true, 1, 2, true));
        assertThrows(IllegalArgumentException.class, () -> new TreeRules(
                false, 500, 100, 15, true, -1, 2, true));
        assertThrows(IllegalArgumentException.class, () -> new TreeRules(
                false, 500, 100, 15, true, 1, 0, true));
    }

    @Test
    void treeParityBitsSurviveTheSnapshotWord() {
        NavWorldSnapshot world = NavWorldSnapshot.builder(0, 0, 0, 1, 1, 1)
                .set(0, 0, 0, NavBlockKind.LOG, "minecraft:oak_log")
                .flags(0, 0, 0, NavCellFlags.PLAYER_PLACED_LOG | NavCellFlags.PERSISTENT_LEAVES)
                .build();
        assertEquals(
                NavCellFlags.PLAYER_PLACED_LOG | NavCellFlags.PERSISTENT_LEAVES,
                world.flagsAt(0, 0, 0));
    }
}
