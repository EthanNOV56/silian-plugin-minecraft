package dev.silian.client;

/**
 * Coarse block classification captured once on the client thread.
 *
 * <p>{@link #WATER_SOLID} is appended last on purpose: the perception fixture and
 * snapshot codec use {@link #ordinal()}, so appending keeps every pre-existing
 * ordinal stable. It identifies a waterlogged block that also has a collision
 * shape (stairs, slabs, mangrove roots, ...). For v1 semantics it behaves
 * exactly like {@link #WATER} (impassable, dangerous, opaque, not ground); only
 * the M2 snapshot adapter uses the distinction to avoid treating it as
 * swimmable water.
 */
enum NavBlockKind {
    AIR,
    PASSABLE,
    SOLID,
    OBSTACLE,
    LOG,
    LEAVES,
    WATER,
    LAVA,
    FIRE,
    CACTUS,
    POWDER_SNOW,
    UNLOADED,
    /** Waterlogged block with a non-empty collision shape. Appended for ordinal stability. */
    WATER_SOLID;

    boolean isPassable() {
        return this == AIR || this == PASSABLE;
    }

    boolean isGround() {
        return this == SOLID;
    }

    boolean isDangerous() {
        return this == WATER
                || this == WATER_SOLID
                || this == LAVA
                || this == FIRE
                || this == CACTUS
                || this == POWDER_SNOW;
    }

    boolean isLog() {
        return this == LOG;
    }

    boolean isLeaves() {
        return this == LEAVES;
    }

    /** True if a DDA ray should stop; leaves are intentionally transparent. */
    boolean isOpaque() {
        return this == SOLID
                || this == OBSTACLE
                || this == LOG
                || this == WATER
                || this == WATER_SOLID
                || this == LAVA
                || this == FIRE
                || this == CACTUS
                || this == POWDER_SNOW
                || this == UNLOADED;
    }
}
