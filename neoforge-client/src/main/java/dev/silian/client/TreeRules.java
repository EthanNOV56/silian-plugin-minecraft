package dev.silian.client;

/**
 * Pure tree-cluster/canopy rules used by {@link LandmarkFinder}.
 *
 * <p>The defaults mirror the FallingTree tree-detection settings that matter
 * for a client-side target picker, with the TreeChop-style 26-neighbour log
 * search:
 *
 * <ul>
 *   <li>{@code maxScanSize = 500}: maximum tree parts (logs plus reachable
 *       leaves) discovered by one cluster scan;</li>
 *   <li>{@code maxSize = 100}: maximum logs in one cluster;</li>
 *   <li>{@code maxLeafDistanceFromLog = 15}: maximum leaf-graph distance from
 *       the nearest log;</li>
 *   <li>{@code includePersistentLeaves = true}: persistent (player placed or
 *       sheared) leaves count toward the canopy;</li>
 *   <li>{@code minimumLeavesAroundTopLog = 1}: at least one leaf in the six
 *       neighbours of a top log;</li>
 *   <li>{@code allowMixedLogs = false}: one cluster must share the exact same
 *       log block id;</li>
 *   <li>{@code bridgeTwoAbove = true}: reconnect a log two blocks above another
 *       log when the cell between them is passable.</li>
 * </ul>
 *
 * <p>This is a pure value object: no world access, no dependency on the tree
 * mods, and no mutable global configuration. An oversized cluster is rejected
 * with {@code too_large} (FallingTree's {@code ABORT} max-size action).
 */
record TreeRules(
        boolean allowMixedLogs,
        int maxScanSize,
        int maxSize,
        int maxLeafDistanceFromLog,
        boolean includePersistentLeaves,
        int minimumLeavesAroundTopLog,
        int minHeight,
        boolean bridgeTwoAbove) {

    /** Defaults aligned with FallingTree's tree settings. */
    static final TreeRules DEFAULTS =
            new TreeRules(false, 500, 100, 15, true, 1, 2, true);

    TreeRules {
        if (maxScanSize < 1) {
            throw new IllegalArgumentException("maxScanSize must be positive");
        }
        if (maxSize < 1) {
            throw new IllegalArgumentException("maxSize must be positive");
        }
        if (maxLeafDistanceFromLog < 0) {
            throw new IllegalArgumentException("maxLeafDistanceFromLog must not be negative");
        }
        if (minimumLeavesAroundTopLog < 0) {
            throw new IllegalArgumentException("minimumLeavesAroundTopLog must not be negative");
        }
        if (minHeight < 1) {
            throw new IllegalArgumentException("minHeight must be positive");
        }
    }

    /** Returns a copy with a different mixed-log policy. */
    TreeRules withAllowMixedLogs(boolean value) {
        return new TreeRules(
                value,
                maxScanSize,
                maxSize,
                maxLeafDistanceFromLog,
                includePersistentLeaves,
                minimumLeavesAroundTopLog,
                minHeight,
                bridgeTwoAbove);
    }

    /** Returns a copy with a different persistent-leaf policy. */
    TreeRules withIncludePersistentLeaves(boolean value) {
        return new TreeRules(
                allowMixedLogs,
                maxScanSize,
                maxSize,
                maxLeafDistanceFromLog,
                value,
                minimumLeavesAroundTopLog,
                minHeight,
                bridgeTwoAbove);
    }

    /** Returns a copy with different size caps. */
    TreeRules withSizeLimits(int newMaxScanSize, int newMaxSize) {
        return new TreeRules(
                allowMixedLogs,
                newMaxScanSize,
                newMaxSize,
                maxLeafDistanceFromLog,
                includePersistentLeaves,
                minimumLeavesAroundTopLog,
                minHeight,
                bridgeTwoAbove);
    }

    /** Returns a copy with the two-above bridge enabled or disabled. */
    TreeRules withBridgeTwoAbove(boolean value) {
        return new TreeRules(
                allowMixedLogs,
                maxScanSize,
                maxSize,
                maxLeafDistanceFromLog,
                includePersistentLeaves,
                minimumLeavesAroundTopLog,
                minHeight,
                value);
    }

    /** Returns a copy with a different leaf distance/height budget. */
    TreeRules withLeafDistanceAndMinHeight(int newMaxLeafDistanceFromLog, int newMinHeight) {
        return new TreeRules(
                allowMixedLogs,
                maxScanSize,
                maxSize,
                newMaxLeafDistanceFromLog,
                includePersistentLeaves,
                minimumLeavesAroundTopLog,
                newMinHeight,
                bridgeTwoAbove);
    }
}
