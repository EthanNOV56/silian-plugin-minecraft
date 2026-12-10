package dev.silian.client;

import java.util.Locale;
import java.util.Set;

/** Supported early-game mine targets and their expected vanilla drops. */
enum MineTargetKind {
    STONE("stone", Set.of("minecraft:cobblestone")),
    COAL("coal", Set.of("minecraft:coal")),
    IRON("iron", Set.of("minecraft:raw_iron"));

    private final String id;
    private final Set<String> dropItemIds;

    MineTargetKind(String id, Set<String> dropItemIds) {
        this.id = id;
        this.dropItemIds = Set.copyOf(dropItemIds);
    }

    String id() {
        return id;
    }

    Set<String> dropItemIds() {
        return dropItemIds;
    }

    boolean matchesBlockId(String blockId) {
        if (blockId == null || blockId.isEmpty()) {
            return false;
        }
        String path = path(blockId);
        return switch (this) {
            case STONE -> "minecraft:stone".equals(blockId.toLowerCase(Locale.ROOT));
            case COAL -> path.equals("coal_ore") || path.endsWith("_coal_ore");
            case IRON -> path.equals("iron_ore") || path.endsWith("_iron_ore");
        };
    }

    static MineTargetKind parse(String value) {
        if (value == null) {
            return null;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "stone" -> STONE;
            case "coal" -> COAL;
            case "iron" -> IRON;
            default -> null;
        };
    }

    private static String path(String id) {
        String normalized = id.toLowerCase(Locale.ROOT);
        int colon = normalized.indexOf(':');
        return colon >= 0 ? normalized.substring(colon + 1) : normalized;
    }
}
