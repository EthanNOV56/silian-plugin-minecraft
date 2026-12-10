package dev.silian.client.nav;

/**
 * Clean-room rules for the vertical {@link NavMove#PILLAR} self-scaffold.
 *
 * <p><b>Baritone reference.</b> This is the non-ladder subset of Baritone
 * 1.21.4 {@code MovementPillar} ({@code Moves.PILLAR}: {@code src} to
 * {@code src.above()}). The reference cost is
 * {@code JUMP_ONE_BLOCK_COST + costOfPlacingAt(src) + jumpPenalty +
 * hardness(dest head)}; the reference {@code positionsToBreak} contains only
 * {@code src.above(2)}, i.e. the destination head. The source support
 * ({@code src.below}) is never mined, and the placement cell is the source foot
 * cell itself, which is the one placement shape that intentionally targets the
 * player's own column.
 *
 * <p><b>Local safety subset.</b> Ladders/vines, water columns, soul-sand and
 * slab edge cases, falling blocks above the mined head and the live
 * inventory/tool/aim checks are not modelled here:
 *
 * <ul>
 *   <li>the source must be an ordinary dry standing cell
 *       ({@link NavStanding#isStandable});</li>
 *   <li>the source foot cell must be plain {@link NavBlockKind#PASSABLE} air so
 *       a throwaway block can replace it, and the destination foot cell
 *       ({@code src.above()}) must already be dry-passable headroom;</li>
 *   <li>the destination head may be dry-passable (clear) or one
 *       {@link NavBlockKind#SOLID} block that passes
 *       {@link NavWorld#canBreak}, is unprotected, and has a finite
 *       {@link NavWorld#breakCost}; water/lava/danger and every other kind is
 *       rejected, and {@link NavSettings#allowBreak()} must be enabled when a
 *       head block has to be mined;</li>
 *   <li>the placement cell must pass {@link NavWorld#canPlacePillar} (the
 *       pillar-only self-column placement hook), must not be protected, must
 *       have a finite {@link NavWorld#placeCost}, and must have a full solid
 *       face to place against. The core never places into the player's column
 *       for any other move.</li>
 * </ul>
 *
 * <p>The plan only records the operation cells; {@code NavBlockExecutor}
 * performs the placement and one optional head break, and the follower jumps to
 * the destination after both operations are DONE and the route reverified.
 * Pure planning only: no Minecraft access and no live-machine verification.
 */
final class NavPillar {

    /**
     * One resolved pillar plan.
     *
     * @param placement the player's own foot cell, the block to place
     * @param headMine the destination head block to break, or {@code null}
     * @param placeSurcharge {@link NavWorld#placeCost} of {@code placement}
     * @param headBreakBase {@link NavWorld#breakCost} of {@code headMine}, or
     *     {@code 0.0}
     */
    record Plan(
            NavBlockCell placement,
            NavBlockCell headMine,
            double placeSurcharge,
            double headBreakBase) {

        /** True when the destination head must be mined before the jump. */
        boolean minesHead() {
            return headMine != null;
        }
    }

    private NavPillar() {}

    /**
     * Resolves a legal pillar plan from a dry standing source cell, or returns
     * {@code null} when any local rule or world fact rejects it.
     *
     * @param world immutable or live world view
     * @param settings movement/block-operation policy
     * @param x source foot X
     * @param y source foot Y
     * @param z source foot Z
     */
    static Plan plan(NavWorld world, NavSettings settings, int x, int y, int z) {
        if (!settings.allowPlace()) {
            return null;
        }
        if (y <= world.minY() || y + 2 > world.maxY()) {
            return null;
        }
        if (!world.isLoaded(x, y, z)
                || !world.isLoaded(x, y + 1, z)
                || !world.isLoaded(x, y + 2, z)
                || !world.isLoaded(x, y - 1, z)) {
            return null;
        }
        if (!NavStanding.isStandable(world, x, y, z, settings)) {
            return null;
        }
        // The throwaway block replaces the air cell the body currently occupies.
        if (world.kindAt(x, y, z) != NavBlockKind.PASSABLE) {
            return null;
        }
        // The destination foot is the current headroom cell and must stay clear.
        if (!world.kindAt(x, y + 1, z).isPassable()) {
            return null;
        }
        // The support below is never mined and is also the placement face.
        if (world.kindAt(x, y - 1, z) != NavBlockKind.SOLID) {
            return null;
        }

        NavBlockCell headMine = null;
        double headBreakBase = 0.0;
        NavBlockKind head = world.kindAt(x, y + 2, z);
        if (head == NavBlockKind.SOLID) {
            if (!settings.allowBreak()
                    || !world.canBreak(x, y + 2, z)
                    || world.isProtected(x, y + 2, z)) {
                return null;
            }
            headBreakBase = world.breakCost(x, y + 2, z);
            if (!Double.isFinite(headBreakBase) || headBreakBase < 0.0) {
                return null;
            }
            headMine = new NavBlockCell(x, y + 2, z);
        } else if (!head.isPassable()) {
            // WATER/LAVA/DANGER: never clear or stand under them.
            return null;
        }

        double placeSurcharge = world.placeCost(x, y, z);
        if (!Double.isFinite(placeSurcharge) || placeSurcharge < 0.0) {
            return null;
        }
        if (!world.canPlacePillar(x, y, z) || world.isProtected(x, y, z)) {
            return null;
        }
        if (!NavStanding.hasPlaceAgainstFace(world, x, y, z)) {
            return null;
        }

        // Destination after the placement + optional head removal: support at
        // src (newly placed), foot at src+1 and head at src+2 must all be
        // walkable. The generic after-placement helper cannot be used directly
        // because it inspects the still-air placement cell; the head-removal
        // variant cannot be used because the support does not exist yet.
        if (headMine == null && !world.kindAt(x, y + 2, z).isPassable()) {
            return null;
        }
        if (settings.avoidDangerAdjacent()
                && NavStanding.hasDangerAdjacent(world, x, y + 1, z)) {
            return null;
        }
        return new Plan(
                new NavBlockCell(x, y, z), headMine, placeSurcharge, headBreakBase);
    }

    /**
     * True when {@code (x,y,z)} can be the destination of a pillar whose source
     * is the cell directly below it. Used by exact/region goal validation so a
     * pillar top is a representable target in the same way a PLACE destination
     * is.
     */
    static boolean isDestination(NavWorld world, NavSettings settings, int x, int y, int z) {
        return plan(world, settings, x, y - 1, z) != null;
    }
}
