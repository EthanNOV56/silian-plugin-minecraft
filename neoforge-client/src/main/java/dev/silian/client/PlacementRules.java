package dev.silian.client;

import java.util.List;
import java.util.Set;

/**
 * Clean-room B4b placement truth table.
 *
 * <p>The support-face rule reproduces Baritone 1.21.4
 * {@code MovementHelper.canPlaceAgainst}: a block may be placed against when the
 * support cell is strictly inside the world border and its state is either
 *
 * <ul>
 *   <li>a shape-full collision cube ({@code Block.isShapeFullBlock(state
 *       .getCollisionShape(...))}), which covers stone/dirt/log/leaves, glass,
 *       stained glass, glazed terracotta, ice and full-cube block entities such
 *       as furnaces; or</li>
 *   <li>{@code Blocks.GLASS} or a {@code StainedGlassBlock} (already shape-full,
 *       but kept explicit for parity with the reference).</li>
 * </ul>
 *
 * <p>Baritone deliberately excludes a small set of shape-full blocks that are
 * awkward or dangerous to click: bamboo, moving piston, scaffolding, shulker
 * box, pointed dripstone and amethyst cluster. Stairs, slabs, fences, walls,
 * fence gates, trapdoors, carpets, snow layers, chests and doors are not
 * shape-full, so they are not place-against faces. The reference also checks the
 * support cell with a one-block border margin ({@code x > minX && x + 1 <
 * maxX}); {@link #SUPPORT_OUTSIDE_WORLD_BORDER} reproduces that.
 *
 * <p>The target rule is the local safe subset of vanilla
 * {@code BlockState.canBeReplaced}: air/plants are replaceable, a one-layer snow
 * bed is replaceable, but fluids, waterlogged cells, block entities, falling
 * blocks, double plants and thicker snow are rejected before a click. This is
 * intentionally stricter than Baritone, which can place into water and does not
 * inspect the target's fluid state. Every rejection is a stable reason token so
 * the plan and the live adapter report the same cause.
 */
final class PlacementRules {

    /** The support cell is not loaded. */
    static final String SUPPORT_UNLOADED = "support_unloaded";
    /** The support cell is outside the world border (Baritone one-block margin). */
    static final String SUPPORT_OUTSIDE_WORLD_BORDER = "support_outside_world_border";
    /** A shape-full block Baritone excludes from place-against faces. */
    static final String SUPPORT_EXCLUDED_SHAPE = "support_excluded_shape";
    /** The support is not a shape-full block (stairs, slabs, fences, walls, ...). */
    static final String SUPPORT_NOT_FULL_BLOCK = "support_not_full_block";

    /** The target cell is not loaded. */
    static final String TARGET_UNLOADED = "target_unloaded";
    /** The target cell is outside the world border. */
    static final String TARGET_OUTSIDE_WORLD_BORDER = "target_outside_world_border";
    /** The target is a source fluid (water/lava); local safety always refuses. */
    static final String TARGET_FLUID_SOURCE = "target_fluid_source";
    /** The target is a flowing fluid. */
    static final String TARGET_FLUID_FLOWING = "target_fluid_flowing";
    /** The target owns a block entity (chest, furnace, sign, bed, ...). */
    static final String TARGET_BLOCK_ENTITY = "target_block_entity";
    /** The target is a falling block (sand, gravel, concrete powder, anvil, ...). */
    static final String TARGET_FALLING_BLOCK = "target_falling_block";
    /** The target is half of a two-block plant. */
    static final String TARGET_DOUBLE_PLANT = "target_double_plant";
    /** A snow layer with two or more layers cannot be replaced in place. */
    static final String TARGET_SNOW_LAYER = "target_snow_layer_thick";
    /** The target state is waterlogged; the water would remain/wash out. */
    static final String TARGET_WATERLOGGED = "target_waterlogged";
    /** The target state is not replaceable (torch, flower pot, ...). */
    static final String TARGET_NOT_REPLACEABLE = "target_not_replaceable";

    /** A source fluid on one of the five placement faces. */
    static final String FACE_FLUID_SOURCE = "support_fluid_source";
    /** A flowing fluid on one of the five placement faces. */
    static final String FACE_FLUID_FLOWING = "support_fluid_flowing";

    /** No generic throwaway block is available in the hotbar/offhand. */
    static final String INVENTORY_UNAVAILABLE = "item_unavailable";

    /** Denylisted block ids whose placement is not a disposable navigation block. */
    private static final Set<String> SPECIAL_BLOCK_IDS = Set.of(
            "minecraft:chest",
            "minecraft:trapped_chest",
            "minecraft:ender_chest",
            "minecraft:barrel",
            "minecraft:shulker_box",
            "minecraft:crafting_table",
            "minecraft:furnace",
            "minecraft:smoker",
            "minecraft:blast_furnace",
            "minecraft:hopper",
            "minecraft:dispenser",
            "minecraft:dropper",
            "minecraft:piston",
            "minecraft:sticky_piston",
            "minecraft:tnt",
            "minecraft:beacon",
            "minecraft:enchanting_table",
            "minecraft:brewing_stand",
            "minecraft:lectern",
            "minecraft:jukebox",
            "minecraft:note_block",
            "minecraft:decorated_pot",
            "minecraft:respawn_anchor",
            "minecraft:spawner",
            "minecraft:end_portal_frame",
            "minecraft:conduit",
            "minecraft:daylight_detector");

    /** Id suffixes whose placement is never a generic disposable block. */
    private static final List<String> SPECIAL_BLOCK_SUFFIXES = List.of(
            "_bed",
            "_door",
            "_trapdoor",
            "_fence_gate",
            "_sign",
            "_banner",
            "_shulker_box",
            "_chest",
            "_furnace",
            "_skull",
            "_head",
            "_candle",
            "_campfire",
            "_cauldron");

    private PlacementRules() {}

    /**
     * Pure per-cell facts used by the truth table. The conversation from the
     * immutable navigation snapshot and from a live {@code BlockState} both
     * produce this record, so planning and execution cannot drift.
     */
    record CellFacts(
            boolean loaded,
            boolean replaceable,
            boolean fluidSource,
            boolean fluidFlowing,
            boolean blockEntity,
            boolean fullBlock,
            boolean placeAgainst,
            boolean excludedShape,
            boolean fallingBlock,
            boolean doublePlant,
            boolean snowLayer,
            boolean thickSnow,
            boolean waterlogged,
            boolean outsideBorder,
            boolean borderMargin,
            boolean door) {

        static CellFacts unloaded() {
            return new CellFacts(
                    false, false, false, false, false, false, false, false,
                    false, false, false, false, false, false, false, false);
        }

        /** Maps one immutable navigation snapshot cell to the truth table. */
        static CellFacts of(NavWorldSnapshot snapshot, int x, int y, int z) {
            if (!snapshot.isWithin(x, y, z)
                    || snapshot.kindAt(x, y, z) == NavBlockKind.UNLOADED) {
                return unloaded();
            }
            int flags = snapshot.flagsAt(x, y, z);
            boolean snow = NavCellFlags.has(flags, NavCellFlags.SNOW_LAYER);
            boolean replaceable = NavCellFlags.has(flags, NavCellFlags.REPLACEABLE);
            return new CellFacts(
                    true,
                    replaceable,
                    NavCellFlags.has(flags, NavCellFlags.FLUID_SOURCE),
                    NavCellFlags.has(flags, NavCellFlags.FLUID_FLOWING),
                    NavCellFlags.has(flags, NavCellFlags.BLOCK_ENTITY),
                    NavCellFlags.has(flags, NavCellFlags.FULL_BLOCK),
                    NavCellFlags.has(flags, NavCellFlags.PLACE_AGAINST),
                    NavCellFlags.has(flags, NavCellFlags.NOT_PLACE_AGAINST),
                    NavCellFlags.has(flags, NavCellFlags.FALLING_BLOCK),
                    NavCellFlags.has(flags, NavCellFlags.DOUBLE_PLANT),
                    snow,
                    snow && !replaceable,
                    NavCellFlags.has(flags, NavCellFlags.WATERLOGGED),
                    NavCellFlags.has(flags, NavCellFlags.OUTSIDE_BORDER),
                    NavCellFlags.has(flags, NavCellFlags.BORDER_MARGIN),
                    NavCellFlags.has(flags, NavCellFlags.DOOR));
        }
    }

    /** True when the cell may be used as a placement support face. */
    static boolean canPlaceAgainst(CellFacts facts) {
        return supportRejection(facts) == null;
    }

    /**
     * Returns the stable rejection token for one support face, or {@code null}
     * when Baritone's rule accepts it. The legacy {@code FULL_BLOCK} bit keeps a
     * pre-B4b snapshot/test working; the live capture always writes the explicit
     * {@code PLACE_AGAINST} bit plus the exclusion bit.
     */
    static String supportRejection(CellFacts facts) {
        if (facts == null || !facts.loaded()) {
            return SUPPORT_UNLOADED;
        }
        if (facts.outsideBorder() || facts.borderMargin()) {
            return SUPPORT_OUTSIDE_WORLD_BORDER;
        }
        if (facts.excludedShape()) {
            return SUPPORT_EXCLUDED_SHAPE;
        }
        if (facts.placeAgainst() || facts.fullBlock()) {
            return null;
        }
        return SUPPORT_NOT_FULL_BLOCK;
    }

    /**
     * Returns the stable rejection token for a prospective placement target, or
     * {@code null} when the local safe target rule accepts the cell.
     */
    static String targetRejection(CellFacts facts) {
        if (facts == null || !facts.loaded()) {
            return TARGET_UNLOADED;
        }
        if (facts.outsideBorder()) {
            return TARGET_OUTSIDE_WORLD_BORDER;
        }
        if (facts.waterlogged()) {
            return TARGET_WATERLOGGED;
        }
        if (facts.blockEntity()) {
            return TARGET_BLOCK_ENTITY;
        }
        if (facts.fallingBlock()) {
            return TARGET_FALLING_BLOCK;
        }
        if (facts.doublePlant()) {
            return TARGET_DOUBLE_PLANT;
        }
        if (facts.snowLayer() && facts.thickSnow()) {
            return TARGET_SNOW_LAYER;
        }
        if (facts.fluidSource()) {
            return TARGET_FLUID_SOURCE;
        }
        if (facts.fluidFlowing()) {
            return TARGET_FLUID_FLOWING;
        }
        if (!facts.replaceable()) {
            return TARGET_NOT_REPLACEABLE;
        }
        return null;
    }

    /**
     * Headroom above a placement cell. Unlike {@link #targetRejection} this does
     * not require replaceability: the M4a/M2 core already requires the
     * destination foot cell to be passable, while this hook only refuses
     * unloaded/border/fluid/waterlogged headroom (the old canPlace rule only
     * rejected a fluid above the target).
     */
    static String headroomRejection(CellFacts facts) {
        if (facts == null || !facts.loaded()) {
            return TARGET_UNLOADED;
        }
        if (facts.outsideBorder()) {
            return TARGET_OUTSIDE_WORLD_BORDER;
        }
        if (facts.waterlogged()) {
            return TARGET_WATERLOGGED;
        }
        if (facts.fluidSource()) {
            return TARGET_FLUID_SOURCE;
        }
        if (facts.fluidFlowing()) {
            return TARGET_FLUID_FLOWING;
        }
        return null;
    }

    /**
     * Returns the stable rejection token for a fluid on a placement face, or
     * {@code null}. Source is checked before flowing so a waterlogged full cube
     * keeps the more specific source reason.
     */
    static String fluidRejection(CellFacts facts) {
        if (facts == null || !facts.loaded()) {
            return SUPPORT_UNLOADED;
        }
        if (facts.fluidSource()) {
            return FACE_FLUID_SOURCE;
        }
        if (facts.fluidFlowing()) {
            return FACE_FLUID_FLOWING;
        }
        return null;
    }

    /**
     * True when a namespace:path block id is a plausible generic throwaway
     * block. This only applies the id denylist; the live adapter additionally
     * requires a {@code BlockItem}, a full collision cube, no block entity and a
     * successful support/placement context.
     */
    static boolean isGenericThrowaway(String blockId) {
        if (blockId == null
                || blockId.isBlank()
                || !PlaceController.isValidBlockId(blockId)) {
            return false;
        }
        if (SPECIAL_BLOCK_IDS.contains(blockId)) {
            return false;
        }
        for (String suffix : SPECIAL_BLOCK_SUFFIXES) {
            if (blockId.endsWith(suffix)) {
                return false;
            }
        }
        return true;
    }

    /** True for the vanilla air ids that count as an unobserved/rolled-back cell. */
    static boolean isAirId(String blockId) {
        return "minecraft:air".equals(blockId)
                || "minecraft:cave_air".equals(blockId)
                || "minecraft:void_air".equals(blockId);
    }
}
