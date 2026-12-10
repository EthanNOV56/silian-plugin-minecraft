package dev.silian.client;

import java.util.List;
import java.util.Set;

/**
 * Stable landmark kinds accepted by {@code views.landmark} and the only
 * mapping from a vanilla exploration-map decoration type to a structure id.
 *
 * <p>{@code mansion}/{@code monument} are exploration-map-only kinds: no
 * block signature is scanned for them, so they can only be reported with
 * {@code source=map_component}. {@code trial} has both a map decoration and a
 * trial-chamber signature, but only the map component is allowed to carry a
 * {@code structure_id}.
 */
enum LandmarkKind {
    VILLAGE("village"),
    MINESHAFT("mineshaft"),
    ANCIENT_CITY("ancient_city"),
    TRIAL("trial"),
    RUINED_PORTAL("ruined_portal"),
    STRONGHOLD("stronghold"),
    CAVE("cave"),
    ORE("ore"),
    TREE("tree"),
    MANSION("mansion"),
    MONUMENT("monument");

    /** Request order for defaults and diagnostics; never sorted by enum ordinal. */
    static final List<String> IDS = List.of(
            "village",
            "mineshaft",
            "ancient_city",
            "trial",
            "ruined_portal",
            "stronghold",
            "cave",
            "ore",
            "tree",
            "mansion",
            "monument");

    static final List<String> DEFAULT_KINDS = IDS;
    static final Set<String> ID_SET = Set.copyOf(IDS);

    private final String id;

    LandmarkKind(String id) {
        this.id = id;
    }

    String id() {
        return id;
    }

    static boolean isValid(String id) {
        return id != null && ID_SET.contains(id);
    }

    static LandmarkKind byId(String id) {
        for (LandmarkKind kind : values()) {
            if (kind.id.equals(id)) {
                return kind;
            }
        }
        return null;
    }

    /**
     * Maps a {@code minecraft:map_decorations} entry type to the structure
     * targets vanilla exploration maps use. Every other decoration
     * (player/banner/frame/village/temple/...) returns null and is ignored, so
     * the view never invents a structure id from an unrelated map icon.
     */
    static LandmarkKind mapDecorationKind(String decorationTypeId) {
        if (decorationTypeId == null) {
            return null;
        }
        return switch (decorationTypeId) {
            case "minecraft:mansion" -> MANSION;
            case "minecraft:monument" -> MONUMENT;
            case "minecraft:trial_chambers" -> TRIAL;
            default -> null;
        };
    }

    /**
     * Vanilla structure id for an exploration-map decoration. The 1.21.1 map
     * decoration registry id is exactly the generated structure id for these
     * three maps ({@code mansion}/{@code monument}/{@code trial_chambers}); no
     * other kind may ever receive a structure id.
     */
    static String structureId(LandmarkKind kind) {
        if (kind == null) {
            return null;
        }
        return switch (kind) {
            case MANSION -> "minecraft:mansion";
            case MONUMENT -> "minecraft:monument";
            case TRIAL -> "minecraft:trial_chambers";
            default -> null;
        };
    }
}
