package dev.silian.client;

/**
 * Per-cell M4b1a facts captured alongside the coarse {@link NavBlockKind}.
 *
 * <p>The snapshot is the only world view the A* worker may read, so every fact
 * the {@link ClientNavWorld} adapter needs for its five block-operation hooks is
 * sampled once on the client thread. The flags are deliberately small and
 * independent of Minecraft types: the worker and the pure tests only see these
 * bits, never a live {@code BlockState}.
 */
final class NavCellFlags {

    /** A water or lava source block (also true for a waterlogged source). */
    static final int FLUID_SOURCE = 1;
    /** A flowing water or lava cell (never a source). */
    static final int FLUID_FLOWING = 1 << 1;
    /** The block state can be replaced by a placement (air, grass, snow layer, ...). */
    static final int REPLACEABLE = 1 << 2;
    /** The block owns a block entity (chest, furnace, crafting table, sign, bed, ...). */
    static final int BLOCK_ENTITY = 1 << 3;
    /** The block has a full-cube collision shape (stone, glass, log, leaves, ...). */
    static final int FULL_BLOCK = 1 << 4;
    /** A door block. */
    static final int DOOR = 1 << 5;
    /** A bed block. */
    static final int BED = 1 << 6;
    /** A standing/wall/hanging sign block. */
    static final int SIGN = 1 << 7;
    /** A gravity-affected block (sand, gravel, anvil, concrete powder, dragon egg). */
    static final int FALLING_BLOCK = 1 << 8;
    /** Vanilla destroy speed below zero: never breakable. */
    static final int UNBREAKABLE = 1 << 9;
    /** Baritone-style {@code avoidBreaking}: ice and infested stone variants. */
    static final int AVOID_BREAKING = 1 << 10;
    /** The door block is open (the lower and upper cells carry the same state). */
    static final int DOOR_OPEN = 1 << 11;
    /** A wooden door that the live adapter may open. */
    static final int DOOR_WOODEN = 1 << 12;
    /** An iron door: never openable by navigation. */
    static final int DOOR_IRON = 1 << 13;
    /** A ladder/vine/scaffolding-style climbable block. */
    static final int CLIMBABLE = 1 << 14;
    /**
     * A leaves block with the vanilla {@code persistent} state set (player
     * placed or sheared). The tree canopy rule can either count these leaves
     * or ignore them, mirroring FallingTree's
     * {@code includePersistentLeavesInRequiredCount}.
     */
    static final int PERSISTENT_LEAVES = 1 << 15;
    /**
     * A log that a capture can positively attribute to a player placement. The
     * live client currently has no placement history, so this bit stays clear
     * there; the landmark finder skips such logs only when this fact is
     * present ("when determinable") instead of guessing.
     */
    static final int PLAYER_PLACED_LOG = 1 << 16;

    /**
     * B4b: the cell is a Baritone 1.21.4 place-against face. This is exactly
     * {@code isBlockNormalCube(state) || glass || stained glass} minus the
     * reference's fixed shape exclusions. It is written explicitly by the live
     * capture; {@link #FULL_BLOCK} remains the coarse full-cube fact used by
     * mining.
     */
    static final int PLACE_AGAINST = 1 << 17;

    /**
     * B4b: the cell is shape-full but Baritone excludes it from place-against
     * faces (bamboo, moving piston, scaffolding, shulker box, pointed dripstone,
     * amethyst cluster). This bit wins over both {@link #PLACE_AGAINST} and
     * {@link #FULL_BLOCK} inside {@link PlacementRules#supportRejection}.
     */
    static final int NOT_PLACE_AGAINST = 1 << 18;

    /** B4b: half of a two-block plant (tall grass, large fern, sunflower, ...). */
    static final int DOUBLE_PLANT = 1 << 19;

    /** B4b: a snow layer state. {@link #REPLACEABLE} is only set for layer 1. */
    static final int SNOW_LAYER = 1 << 20;

    /** B4b: the state has {@code waterlogged=true}. */
    static final int WATERLOGGED = 1 << 21;

    /** B4b: the cell is outside the current world border. */
    static final int OUTSIDE_BORDER = 1 << 22;

    /**
     * B4b: the cell is inside the border but not strictly inside by one block.
     * Baritone's support check uses {@code x > minX && x + 1 < maxX}, because a
     * block at the very edge cannot be right-clicked against the outside world.
     * Targets only use {@link #OUTSIDE_BORDER}.
     */
    static final int BORDER_MARGIN = 1 << 23;

    /** Any fluid fact. */
    static final int FLUID = FLUID_SOURCE | FLUID_FLOWING;

    /** Blocks a home guard never breaks even outside its radius. */
    static final int CRITICAL = BLOCK_ENTITY | DOOR | BED | SIGN | FLUID_SOURCE;

    /** Blocks that must not lose the cell directly below them. */
    static final int SUPPORTED = CRITICAL | FALLING_BLOCK;

    private NavCellFlags() {}

    /**
     * Combines the raw capture booleans into the flag word.
     *
     * <p>Package-private and pure so the live capture mapping can be tested
     * without bootstrapping Minecraft. This pre-B4a overload leaves the door
     * state and climbable bits off, so every legacy capture/test keeps the old
     * fail-closed word.
     */
    static int bits(
            boolean fluidSource,
            boolean fluidFlowing,
            boolean replaceable,
            boolean blockEntity,
            boolean fullBlock,
            boolean door,
            boolean bed,
            boolean sign,
            boolean fallingBlock,
            boolean unbreakable,
            boolean avoidBreaking) {
        return bits(
                fluidSource,
                fluidFlowing,
                replaceable,
                blockEntity,
                fullBlock,
                door,
                false,
                false,
                false,
                false,
                bed,
                sign,
                fallingBlock,
                unbreakable,
                avoidBreaking);
    }

    /**
     * Full B4a capture mapping: the pre-B4a facts plus the door open/wooden/iron
     * state and the climbable fact.
     */
    static int bits(
            boolean fluidSource,
            boolean fluidFlowing,
            boolean replaceable,
            boolean blockEntity,
            boolean fullBlock,
            boolean door,
            boolean doorOpen,
            boolean doorWooden,
            boolean doorIron,
            boolean climbable,
            boolean bed,
            boolean sign,
            boolean fallingBlock,
            boolean unbreakable,
            boolean avoidBreaking) {
        int flags = 0;
        if (fluidSource) {
            flags |= FLUID_SOURCE;
        }
        if (fluidFlowing) {
            flags |= FLUID_FLOWING;
        }
        if (replaceable) {
            flags |= REPLACEABLE;
        }
        if (blockEntity) {
            flags |= BLOCK_ENTITY;
        }
        if (fullBlock) {
            flags |= FULL_BLOCK;
        }
        if (door) {
            flags |= DOOR;
        }
        if (bed) {
            flags |= BED;
        }
        if (sign) {
            flags |= SIGN;
        }
        if (fallingBlock) {
            flags |= FALLING_BLOCK;
        }
        if (unbreakable) {
            flags |= UNBREAKABLE;
        }
        if (avoidBreaking) {
            flags |= AVOID_BREAKING;
        }
        if (doorOpen) {
            flags |= DOOR_OPEN;
        }
        if (doorWooden) {
            flags |= DOOR_WOODEN;
        }
        if (doorIron) {
            flags |= DOOR_IRON;
        }
        if (climbable) {
            flags |= CLIMBABLE;
        }
        return flags;
    }

    /**
     * M4b1a replaceability rule.
     *
     * <p>Vanilla {@code BlockState.canBeReplaced()} is block-level; for
     * {@code SnowLayerBlock} it is true for every layer, but placement is only
     * legal at {@code LAYERS == 1}. Layers 2..8 are therefore not replaceable
     * targets for the PLACE fact.
     */
    static boolean replaceableForPlacement(
            boolean stateCanBeReplaced, boolean snowLayer, int snowLayers) {
        return stateCanBeReplaced && (!snowLayer || snowLayers == 1);
    }

    /**
     * B4b additive placement facts. Kept as a separate OR so the pre-B4b
     * positional {@link #bits} overloads stay source-compatible for tests and
     * fake captures.
     *
     * @param placeAgainst Baritone place-against face (full cube or glass)
     * @param notPlaceAgainst a shape-full block Baritone excludes
     * @param doublePlant half of a two-block plant
     * @param snowLayer a snow layer state
     * @param waterlogged the state has {@code waterlogged=true}
     * @param outsideBorder the cell is outside the world border
     * @param borderMargin the cell is inside but lacks Baritone's one-block
     *     support margin
     */
    static int withPlacementFacts(
            int flags,
            boolean placeAgainst,
            boolean notPlaceAgainst,
            boolean doublePlant,
            boolean snowLayer,
            boolean waterlogged,
            boolean outsideBorder,
            boolean borderMargin) {
        if (placeAgainst) {
            flags |= PLACE_AGAINST;
        }
        if (notPlaceAgainst) {
            flags |= NOT_PLACE_AGAINST;
        }
        if (doublePlant) {
            flags |= DOUBLE_PLANT;
        }
        if (snowLayer) {
            flags |= SNOW_LAYER;
        }
        if (waterlogged) {
            flags |= WATERLOGGED;
        }
        if (outsideBorder) {
            flags |= OUTSIDE_BORDER;
        }
        if (borderMargin) {
            flags |= BORDER_MARGIN;
        }
        return flags;
    }

    /**
     * Baritone place-against bit with a legacy fallback: a pre-B4b capture/test
     * only carries {@link #FULL_BLOCK}, so that remains a valid face unless the
     * explicit exclusion bit is present. Live captures always write
     * {@link #PLACE_AGAINST} or {@link #NOT_PLACE_AGAINST}.
     */
    static boolean placeAgainst(int flags) {
        if (any(flags, NOT_PLACE_AGAINST)) {
            return false;
        }
        return has(flags, PLACE_AGAINST) || has(flags, FULL_BLOCK);
    }

    /** Returns whether all bits of {@code mask} are present. */
    static boolean has(int flags, int mask) {
        return (flags & mask) == mask;
    }

    /** Returns whether any bit of {@code mask} is present. */
    static boolean any(int flags, int mask) {
        return (flags & mask) != 0;
    }
}
