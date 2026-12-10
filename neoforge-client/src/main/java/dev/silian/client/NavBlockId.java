package dev.silian.client;

import java.util.Locale;

/**
 * Registry-id fallback for tree blocks that a mod did not add to the vanilla
 * logs/leaves tags. Kept deliberately suffix-based: planks, fences and other
 * wooden blocks are not trees.
 */
final class NavBlockId {
    private NavBlockId() {}

    static boolean isLog(String id) {
        String path = path(id);
        return path.endsWith("_log")
                || path.endsWith("_wood")
                || path.endsWith("_stem")
                || path.endsWith("_hyphae");
    }

    static boolean isLeaves(String id) {
        return path(id).endsWith("_leaves");
    }

    private static String path(String id) {
        if (id == null) {
            return "";
        }
        String normalized = id.toLowerCase(Locale.ROOT);
        int colon = normalized.indexOf(':');
        return colon >= 0 ? normalized.substring(colon + 1) : normalized;
    }
}
