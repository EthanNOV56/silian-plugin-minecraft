package dev.silian.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

/**
 * Ore selector resolution for {@code views.ores}.
 *
 * <p>The request accepts exact block ids ({@code minecraft:coal_ore}) and block
 * tags ({@code #minecraft:coal_ores}, {@code #c:ores}). With no selectors the
 * view uses the vanilla ore tags plus ancient debris, nether quartz ore and the
 * NeoForge {@code c:ores} convention tag. Tag checks use the live block
 * registry, so modded ore blocks are included by tag rather than by guessing
 * from their id suffix.
 *
 * <p>This is a clean-room use of the public mineflayer/Baritone selector idea:
 * a bounded list of block/tag matchers is resolved once and then applied to the
 * already captured snapshot. No third-party code or dependency is copied.
 */
final class MinecraftOreCatalog {
    private static final TagKey<Block> COMMON_ORES =
            TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("c", "ores"));
    private static final List<TagKey<Block>> DEFAULT_TAGS = List.of(
            BlockTags.COAL_ORES,
            BlockTags.IRON_ORES,
            BlockTags.COPPER_ORES,
            BlockTags.GOLD_ORES,
            BlockTags.REDSTONE_ORES,
            BlockTags.LAPIS_ORES,
            BlockTags.DIAMOND_ORES,
            BlockTags.EMERALD_ORES,
            COMMON_ORES);
    private static final Set<String> DEFAULT_IDS =
            Set.of("minecraft:ancient_debris", "minecraft:nether_quartz_ore");

    private MinecraftOreCatalog() {}

    /** Validates one exact id or {@code #namespace:path} tag selector. */
    static boolean isValidSelector(String selector) {
        if (selector == null || selector.isBlank() || selector.length() > 128) {
            return false;
        }
        String value = selector.startsWith("#") ? selector.substring(1) : selector;
        return BreakController.isValidBlockId(value);
    }

    /**
     * Resolves the selector list into a live block-id predicate. An empty/null
     * list selects the default ore catalog; an explicit list selects exactly
     * those ids/tags (there is no implicit union with the defaults).
     */
    static Predicate<String> matcher(List<String> selectors) {
        List<TagKey<Block>> tags = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        if (selectors == null || selectors.isEmpty()) {
            tags.addAll(DEFAULT_TAGS);
            ids.addAll(DEFAULT_IDS);
        } else {
            for (String selector : selectors) {
                if (selector == null || selector.isBlank()) {
                    continue;
                }
                if (selector.startsWith("#")) {
                    ResourceLocation location = ResourceLocation.tryParse(selector.substring(1));
                    if (location != null) {
                        tags.add(TagKey.create(Registries.BLOCK, location));
                    }
                } else {
                    ResourceLocation location = ResourceLocation.tryParse(selector);
                    if (location != null) {
                        ids.add(location.toString());
                    }
                }
            }
        }
        Map<String, Boolean> cache = new HashMap<>();
        return blockId -> cache.computeIfAbsent(blockId, id -> matches(id, tags, ids));
    }

    private static boolean matches(String blockId, List<TagKey<Block>> tags, Set<String> ids) {
        ResourceLocation location = ResourceLocation.tryParse(blockId);
        if (location == null) {
            return false;
        }
        Block block = BuiltInRegistries.BLOCK.get(location);
        if (block == null) {
            return false;
        }
        if (ids.contains(location.toString())) {
            return true;
        }
        for (TagKey<Block> tag : tags) {
            if (block.defaultBlockState().is(tag)) {
                return true;
            }
        }
        return false;
    }
}
