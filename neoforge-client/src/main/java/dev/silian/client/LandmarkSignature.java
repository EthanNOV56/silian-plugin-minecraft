package dev.silian.client;

import java.util.Set;

/**
 * Block/entity signature vocabulary for {@code views.landmark}. Only ids are
 * matched here, so the pure scanner and its tests never need a Minecraft
 * registry. Live capture maps its palette predicate to the same ids.
 *
 * <p>Signatures are evidence, not structure ids: a mineshaft-like set of rails
 * and planks is reported as a low/medium-confidence landmark and never gets a
 * {@code structure_id}. The trial/ruined-portal/village rules deliberately
 * require a distinctive marker so a player-built bed, a single rail or a tuff
 * wall does not produce a landmark.
 */
final class LandmarkSignature {
    static final Set<String> VILLAGE_WORKSTATIONS = Set.of(
            "minecraft:barrel",
            "minecraft:blast_furnace",
            "minecraft:brewing_stand",
            "minecraft:cartography_table",
            "minecraft:cauldron",
            "minecraft:composter",
            "minecraft:fletching_table",
            "minecraft:grindstone",
            "minecraft:lectern",
            "minecraft:loom",
            "minecraft:smithing_table",
            "minecraft:smoker",
            "minecraft:stonecutter");

    private static final Set<String> MINESHAFT_RAILS = Set.of(
            "minecraft:rail",
            "minecraft:powered_rail",
            "minecraft:detector_rail",
            "minecraft:activator_rail");

    private LandmarkSignature() {}

    /** Evidence category for one kind, or null when the block is not evidence. */
    static String category(String kind, String blockId) {
        if (kind == null || blockId == null) {
            return null;
        }
        return switch (kind) {
            case "village" -> villageCategory(blockId);
            case "mineshaft" -> mineshaftCategory(blockId);
            case "ancient_city" -> ancientCityCategory(blockId);
            case "trial" -> trialCategory(blockId);
            case "ruined_portal" -> ruinedPortalCategory(blockId);
            case "stronghold" -> strongholdCategory(blockId);
            case "cave" -> "minecraft:cave_air".equals(blockId) ? "cave_air" : null;
            default -> null;
        };
    }

    /** Whether a live palette entry is worth a bounded cell scan for these kinds. */
    static boolean isInteresting(String blockId, Set<String> kinds) {
        if (blockId == null || kinds == null || kinds.isEmpty()) {
            return false;
        }
        for (String kind : kinds) {
            if (category(kind, blockId) != null) {
                return true;
            }
        }
        return false;
    }

    static boolean isVillager(String entityType) {
        return "minecraft:villager".equals(entityType);
    }

    private static String villageCategory(String blockId) {
        if ("minecraft:bell".equals(blockId)) {
            return "bell";
        }
        if (blockId.endsWith("_bed")) {
            return "bed";
        }
        if (VILLAGE_WORKSTATIONS.contains(blockId)) {
            return "workstation";
        }
        return null;
    }

    private static String mineshaftCategory(String blockId) {
        if (MINESHAFT_RAILS.contains(blockId)) {
            return "rail";
        }
        if ("minecraft:cobweb".equals(blockId)) {
            return "cobweb";
        }
        if (blockId.endsWith("_planks")) {
            return "plank";
        }
        return null;
    }

    private static String ancientCityCategory(String blockId) {
        if ("minecraft:reinforced_deepslate".equals(blockId)) {
            return "reinforced_deepslate";
        }
        if ("minecraft:sculk_shrieker".equals(blockId)) {
            return "sculk_shrieker";
        }
        if ("minecraft:sculk_catalyst".equals(blockId)) {
            return "sculk_catalyst";
        }
        if (blockId.startsWith("minecraft:sculk")) {
            return "sculk";
        }
        return null;
    }

    private static String trialCategory(String blockId) {
        if ("minecraft:trial_spawner".equals(blockId)) {
            return "trial_spawner";
        }
        if ("minecraft:vault".equals(blockId)) {
            return "vault";
        }
        if (blockId.equals("minecraft:tuff") || blockId.startsWith("minecraft:tuff_")) {
            return "tuff";
        }
        return null;
    }

    private static String ruinedPortalCategory(String blockId) {
        return switch (blockId) {
            case "minecraft:obsidian" -> "obsidian";
            case "minecraft:crying_obsidian" -> "crying_obsidian";
            case "minecraft:netherrack" -> "netherrack";
            default -> null;
        };
    }

    private static String strongholdCategory(String blockId) {
        return "minecraft:end_portal_frame".equals(blockId) ? "end_portal_frame" : null;
    }
}
