package dev.silian.client.nav;

/**
 * Coarse block classification consumed by the clean-room navigation core.
 *
 * <p>The enum is deliberately smaller than the live client's block taxonomy: the
 * pathfinder only needs to know whether a cell can be occupied, can support a
 * body, or must be avoided.
 *
 * <p>{@link #PASSABLE} and {@link #CLIMBABLE} are dry, walk-through occupancy.
 * {@link #WATER} is passable only through the explicit swimming edges enabled by
 * {@link NavSettings#allowWater()}; the ordinary walk/jump/drop rules keep
 * treating it as obstructed so a land route can never wander into water. Lava is
 * always dangerous and impassable. {@link #CLIMBABLE} is dry-passable for body
 * occupancy (a ladder or vine cell is not a wall) but cannot support a standing
 * body, and M2a generates no climb moves.
 */
public enum NavBlockKind {
    /** Air or another fully walk-through block. */
    PASSABLE,
    /** A full support block; the only kind that can hold a standing body. */
    SOLID,
    /** A block that must not be entered or stood next to (fire, cactus, ...). */
    DANGER,
    /** Water; swimmable only when {@link NavSettings#allowWater()} is enabled. */
    WATER,
    /** Lava; impassable and dangerous in every setting. */
    LAVA,
    /** Ladder, vine, or similar; dry-passable occupancy, no support, no climb move. */
    CLIMBABLE;

    /** True when a body may occupy this cell without swimming. */
    public boolean isPassable() {
        return this == PASSABLE || this == CLIMBABLE;
    }

    /** True when this kind is water. */
    public boolean isWater() {
        return this == WATER;
    }

    /** True when this kind is immediately harmful to be in or next to. */
    public boolean isDangerous() {
        return this == DANGER || this == LAVA;
    }
}
