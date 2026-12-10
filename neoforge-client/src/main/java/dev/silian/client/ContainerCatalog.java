package dev.silian.client;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.world.item.DyeColor;

/**
 * Single source of truth for the block containers the L2 window primitive may
 * open. These are exact registry ids: suffix matching would swallow unrelated
 * blocks such as the crafting table (owned by the craft controller) or modded
 * blocks with a misleading name.
 *
 * <p>Scope is storage/furnace windows only: chests, barrels, shulker boxes and
 * furnace variants. Crafting tables, anvils, enchanting tables and villagers
 * stay outside E1; crafting remains a separate primitive.
 */
final class ContainerCatalog {
    static final List<String> SUPPORTED;

    static {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        ids.add("minecraft:chest");
        ids.add("minecraft:trapped_chest");
        ids.add("minecraft:barrel");
        ids.add("minecraft:ender_chest");
        ids.add("minecraft:furnace");
        ids.add("minecraft:smoker");
        ids.add("minecraft:blast_furnace");
        ids.add("minecraft:dispenser");
        ids.add("minecraft:dropper");
        ids.add("minecraft:hopper");
        ids.add("minecraft:shulker_box");
        for (DyeColor color : DyeColor.values()) {
            ids.add("minecraft:" + color.getName() + "_shulker_box");
        }
        SUPPORTED = List.copyOf(ids);
    }

    static final Set<String> SUPPORTED_SET = Set.copyOf(SUPPORTED);

    private ContainerCatalog() {}

    static boolean isSupported(String blockId) {
        return blockId != null && SUPPORTED_SET.contains(blockId);
    }
}
