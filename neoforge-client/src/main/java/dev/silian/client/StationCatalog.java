package dev.silian.client;

import java.util.List;
import java.util.Set;

/**
 * Single source of truth for the station block ids shared by the read-only
 * {@code views.stations} query and the scene's {@code station} block category.
 *
 * <p>These are exact registry ids on purpose: suffix matching would swallow
 * unrelated tables/blocks, and the station interaction code needs a stable
 * allowlist. Scene classification uses the same list so L1 sees exactly the
 * blocks the station view can reason about.
 */
final class StationCatalog {
    static final List<String> SUPPORTED = List.of(
            "minecraft:crafting_table",
            "minecraft:furnace",
            "minecraft:chest",
            "minecraft:trapped_chest",
            "minecraft:barrel",
            "minecraft:anvil",
            "minecraft:chipped_anvil",
            "minecraft:damaged_anvil",
            "minecraft:enchanting_table",
            "minecraft:smoker",
            "minecraft:blast_furnace",
            "minecraft:cartography_table",
            "minecraft:fletching_table",
            "minecraft:smithing_table",
            "minecraft:loom",
            "minecraft:stonecutter",
            "minecraft:grindstone",
            "minecraft:brewing_stand",
            "minecraft:lectern");
    static final Set<String> SUPPORTED_SET = Set.copyOf(SUPPORTED);

    private StationCatalog() {}

    static boolean isSupported(String blockId) {
        return blockId != null && SUPPORTED_SET.contains(blockId);
    }
}
