package dev.silian.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * B4b client-thread mapping from a live {@link BlockState} to the pure
 * {@link PlacementRules.CellFacts} truth table.
 *
 * <p>{@link #isPlaceAgainst} is a clean-room reproduction of Baritone 1.21.4
 * {@code MovementHelper.isBlockNormalCube} plus the explicit
 * {@code GLASS}/{@code StainedGlassBlock} branch: a shape-full collision cube,
 * with bamboo, moving piston, scaffolding, shulker box, pointed dripstone and
 * amethyst cluster excluded. The live world border is passed in by the caller
 * because the reference applies its own one-block margin at the support cell.
 *
 * <p>This class only reads a state; it never loads a chunk, mutates the world or
 * sends a packet. The snapshot capture uses the same classification so the
 * planner and the live place adapter cannot disagree about a face or a target.
 */
final class MinecraftPlacementFacts {

    /** One immutable classification of a live block state. */
    record Facts(
            boolean fullBlock,
            boolean placeAgainst,
            boolean excludedShape,
            boolean blockEntity,
            boolean fallingBlock,
            boolean doublePlant,
            boolean snowLayer,
            int snowLayers,
            boolean waterlogged,
            boolean fluidSource,
            boolean fluidFlowing,
            boolean outsideBorder,
            boolean door) {}

    private MinecraftPlacementFacts() {}

    /** Classifies one live state. Never throws; an unstable shape fails closed. */
    static Facts of(
            BlockState state,
            BlockGetter level,
            BlockPos pos,
            boolean outsideBorder) {
        Block block = state.getBlock();
        boolean placeAgainst = isPlaceAgainst(state, level, pos);
        boolean excludedShape = isExcludedShape(block);
        boolean snowLayer = block instanceof SnowLayerBlock;
        int snowLayers = snowLayer ? state.getValue(SnowLayerBlock.LAYERS) : 0;
        var fluid = state.getFluidState();
        boolean waterlogged = state.hasProperty(BlockStateProperties.WATERLOGGED)
                && state.getValue(BlockStateProperties.WATERLOGGED);
        return new Facts(
                fullBlock(state, level, pos),
                placeAgainst,
                excludedShape,
                state.hasBlockEntity(),
                block instanceof FallingBlock,
                block instanceof DoublePlantBlock,
                snowLayer,
                snowLayers,
                waterlogged,
                !fluid.isEmpty() && fluid.isSource(),
                !fluid.isEmpty() && !fluid.isSource(),
                outsideBorder,
                block instanceof DoorBlock);
    }

    /** Builds the pure truth-table record for a target cell. */
    static PlacementRules.CellFacts cellFacts(
            BlockState state,
            BlockGetter level,
            BlockPos pos,
            boolean outsideBorder,
            boolean borderMargin,
            boolean replaceable) {
        Facts facts = of(state, level, pos, outsideBorder);
        return new PlacementRules.CellFacts(
                true,
                replaceable,
                facts.fluidSource(),
                facts.fluidFlowing(),
                facts.blockEntity(),
                facts.fullBlock(),
                facts.placeAgainst(),
                facts.excludedShape(),
                facts.fallingBlock(),
                facts.doublePlant(),
                facts.snowLayer(),
                facts.snowLayer() && !replaceable,
                facts.waterlogged(),
                facts.outsideBorder(),
                borderMargin,
                facts.door());
    }

    /** True when the live cell is a Baritone place-against face. */
    static boolean isPlaceAgainst(BlockState state, BlockGetter level, BlockPos pos) {
        if (isExcludedShape(state.getBlock())) {
            return false;
        }
        try {
            return state.isCollisionShapeFullBlock(level, pos);
        } catch (RuntimeException ignored) {
            // Baritone catches an unstable/null shape and treats it as unsafe.
            return false;
        }
    }

    /** Baritone's fixed shape exception list. */
    static boolean isExcludedShape(Block block) {
        return block instanceof BambooStalkBlock
                || block instanceof MovingPistonBlock
                || block instanceof ScaffoldingBlock
                || block instanceof ShulkerBoxBlock
                || block instanceof PointedDripstoneBlock
                || block instanceof AmethystClusterBlock;
    }

    private static boolean fullBlock(BlockState state, BlockGetter level, BlockPos pos) {
        try {
            return state.isCollisionShapeFullBlock(level, pos);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Baritone's one-block-inside support margin ({@code x > minX && x+1 < maxX}). */
    static boolean supportInsideBorder(
            double minX, double maxX, double minZ, double maxZ, int x, int z) {
        return x > minX && x + 1 < maxX && z > minZ && z + 1 < maxZ;
    }
}
