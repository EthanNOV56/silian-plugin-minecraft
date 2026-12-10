package dev.silian.client.nav;

import java.util.List;

/**
 * Standing, swimming, occupancy, and clearance rules shared by the generator and
 * goals.
 *
 * <p>Dry passability ({@link NavBlockKind#isPassable()}) deliberately excludes
 * {@link NavBlockKind#WATER}. Walking, jumping and dropping therefore never sweep
 * through a water cell even when swimming is enabled; water is entered only
 * through the dedicated edges validated by {@link #isWaterNode}. Lava is never
 * passable in any mode.
 */
final class NavStanding {

    private NavStanding() {}

    /** True when the cell is loaded and its kind may be occupied without swimming. */
    static boolean isPassableBlock(NavWorld world, int x, int y, int z) {
        return world.isLoaded(x, y, z) && world.kindAt(x, y, z).isPassable();
    }

    /**
     * A closed wooden door may be occupied only after a {@link NavMove#DOOR}
     * open operation. Only the lower and upper cell of the same door column are
     * accepted: both must be closed doors, openable by the adapter according to
     * {@link NavWorld#canOpenDoor}, unprotected, and the plugin setting must
     * allow doors. Iron doors and every other block must return false from
     * {@link NavWorld#isClosedDoor}.
     */
    static boolean isOpenableDoorColumn(
            NavWorld world, NavSettings settings, int x, int y, int z) {
        if (!settings.allowDoor()) {
            return false;
        }
        if (!world.isLoaded(x, y, z) || !world.isLoaded(x, y + 1, z)) {
            return false;
        }
        if (!world.isClosedDoor(x, y, z) || !world.isClosedDoor(x, y + 1, z)) {
            return false;
        }
        if (!world.canOpenDoor(x, y, z) || world.isProtected(x, y, z)) {
            return false;
        }
        return true;
    }

    /**
     * A door-aware passability fact for the standing columns. Ordinary
     * occupancy ({@link #isPassableBlock}) stays strict so drops, gaps and
     * corner cuts never sweep through a closed door; only a standable column may
     * use an openable door, because the executor opens it before the body
     * enters.
     */
    static boolean isStandingCellPassable(
            NavWorld world, NavSettings settings, int x, int y, int z) {
        if (!world.isLoaded(x, y, z)) {
            return false;
        }
        if (world.isClosedDoor(x, y, z)) {
            // The kind may be SOLID or, with an adapter that maps the open
            // state coarsely, PASSABLE; the door fact is authoritative.
            return settings.allowDoor();
        }
        return world.kindAt(x, y, z).isPassable();
    }

    /**
     * A ladder/vine column that is not supported by a solid or ladder block
     * below (a hanging ladder) but can still be occupied while climbing.
     *
     * <p>Requires {@link NavSettings#allowLadder()}, a loaded {@link
     * NavBlockKind#CLIMBABLE} foot, and a loaded dry-passable head. The
     * danger-adjacent policy is the same as for standing nodes.
     */
    static boolean isClimbableNode(
            NavWorld world, int x, int y, int z, NavSettings settings) {
        if (!settings.allowLadder()) {
            return false;
        }
        if (y <= world.minY() || y + 1 > world.maxY()) {
            return false;
        }
        if (!world.isLoaded(x, y, z) || !world.isLoaded(x, y + 1, z)) {
            return false;
        }
        if (world.kindAt(x, y, z) != NavBlockKind.CLIMBABLE) {
            return false;
        }
        if (!world.kindAt(x, y + 1, z).isPassable()) {
            return false;
        }
        return !settings.avoidDangerAdjacent() || !hasDangerAdjacent(world, x, y, z);
    }

    /** True when both the foot and head cells of a column are dry-passable and loaded. */
    static boolean isPassableColumn(NavWorld world, int x, int y, int z) {
        return isPassableBlock(world, x, y, z) && isPassableBlock(world, x, y + 1, z);
    }

    /**
     * No diagonal corner cutting: both orthogonal columns must pass at the current
     * foot level, for the foot and the head.
     */
    static boolean isCornerClear(NavWorld world, int x, int y, int z, int dx, int dz) {
        return isPassableColumn(world, x + dx, y, z)
                && isPassableColumn(world, x, y, z + dz);
    }

    /**
     * A drop's swept columns are clear from the launch foot level through the
     * landing foot level. The destination column is always checked; for a
     * diagonal drop the two orthogonal destination-side columns are checked at
     * every swept level, including the landing layer, so the body cannot cut a
     * corner while falling. The landing column itself is checked separately by
     * {@link #isStandable}.
     *
     * @param dx destination X minus launch X, in {@code -1..1}
     * @param dz destination Z minus launch Z, in {@code -1..1}
     */
    static boolean isDropColumnClear(
            NavWorld world, int x, int y, int z, int dx, int dz, int fallBlocks) {
        boolean diagonal = dx != 0 && dz != 0;
        for (int level = y; level >= y - fallBlocks; level--) {
            if (!isPassableColumn(world, x + dx, level, z + dz)) {
                return false;
            }
            if (diagonal
                    && (!isPassableColumn(world, x + dx, level, z)
                        || !isPassableColumn(world, x, level, z + dz))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Conservative clearance for a diagonal +1 jump. The body crosses the two
     * orthogonal side columns while rising from the launch layer to the landing
     * layer, so both side columns must pass for the foot and the head at the
     * launch, raised, and landing levels. This is intentionally stricter than a
     * pure landing-column test; a conservative missed edge is preferable to an
     * edge that clips a solid sidewalk at head height.
     *
     * @param dx destination X minus launch X, in {@code -1..1}
     * @param dz destination Z minus launch Z, in {@code -1..1}
     */
    static boolean isDiagonalJumpClear(NavWorld world, int x, int y, int z, int dx, int dz) {
        for (int level = y; level <= y + 2; level++) {
            if (!isPassableColumn(world, x + dx, level, z)
                    || !isPassableColumn(world, x, level, z + dz)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A cell is standable when it is loaded, its foot and head are dry-passable,
     * its support is {@link NavBlockKind#SOLID}, and (when enabled) no foot/head
     * neighbour is danger, lava, or unloaded.
     *
     * <p>Water is intentionally not standable even when swimming is enabled; a
     * swimmer is handled by {@link #isWaterNode} instead.
     */
    static boolean isStandable(NavWorld world, int x, int y, int z, NavSettings settings) {
        if (y <= world.minY() || y + 1 > world.maxY()) {
            return false;
        }
        if (!world.isLoaded(x, y, z)
                || !world.isLoaded(x, y + 1, z)
                || !world.isLoaded(x, y - 1, z)) {
            return false;
        }
        if (!isStandingCellPassable(world, settings, x, y, z)
                || !isStandingCellPassable(world, settings, x, y + 1, z)) {
            return false;
        }
        if (world.isClosedDoor(x, y, z) || world.isClosedDoor(x, y + 1, z)) {
            if (!isOpenableDoorColumn(world, settings, x, y, z)) {
                return false;
            }
        }
        NavBlockKind support = world.kindAt(x, y - 1, z);
        if (support != NavBlockKind.SOLID
                && !(settings.allowLadder() && support == NavBlockKind.CLIMBABLE)) {
            return false;
        }
        return !settings.avoidDangerAdjacent() || !hasDangerAdjacent(world, x, y, z);
    }

    /**
     * A conservative water node for swimming: the foot is {@link NavBlockKind#WATER},
     * the head is water or dry-passable (surface swimming), both cells are
     * loaded, and (when enabled) no foot/head neighbour is danger, lava, or
     * unloaded. This is a one-block-headroom model; there is no drowning,
     * current, or fluid-level simulation.
     *
     * <p>A water node is not a standing node and never supports a land move.
     */
    static boolean isWaterNode(NavWorld world, int x, int y, int z, NavSettings settings) {
        if (!settings.allowWater()) {
            return false;
        }
        if (y <= world.minY() || y + 1 > world.maxY()) {
            return false;
        }
        if (!world.isLoaded(x, y, z) || !world.isLoaded(x, y + 1, z)) {
            return false;
        }
        if (world.kindAt(x, y, z) != NavBlockKind.WATER) {
            return false;
        }
        NavBlockKind head = world.kindAt(x, y + 1, z);
        if (head != NavBlockKind.WATER && !head.isPassable()) {
            return false;
        }
        return !settings.avoidDangerAdjacent() || !hasDangerAdjacent(world, x, y, z);
    }

    /**
     * A water node whose head cell is dry-passable. Only this surface state may
     * exit sideways onto an equal-height standing cell; a fully submerged node
     * would have to swim up first. This keeps the swimmer from "standing out" of
     * water that is two blocks deep.
     */
    static boolean isSurfaceWaterNode(NavWorld world, int x, int y, int z, NavSettings settings) {
        return isWaterNode(world, x, y, z, settings)
                && world.kindAt(x, y + 1, z).isPassable();
    }

    /**
     * Shallow water: the foot is water and the head is dry-passable (the same
     * shape as {@link #isSurfaceWaterNode}). A shallow node may exit sideways
     * onto an equal-height shore.
     */
    static boolean isShallowWaterNode(
            NavWorld world, int x, int y, int z, NavSettings settings) {
        return isSurfaceWaterNode(world, x, y, z, settings);
    }

    /**
     * Deep/submerged water: the foot and head are both water. A submerged node
     * must use {@link NavMove#SWIM_UP} before it can exit onto a shore; it never
     * walks out at the same level.
     */
    static boolean isDeepWaterNode(
            NavWorld world, int x, int y, int z, NavSettings settings) {
        return isWaterNode(world, x, y, z, settings)
                && world.kindAt(x, y + 1, z) == NavBlockKind.WATER;
    }

    /**
     * A cell the search may start from or end on: a dry standing cell, a valid
     * water node when swimming is enabled, or a ladder/vine climb node when
     * ladder movement is enabled.
     */
    static boolean isNavigableCell(NavWorld world, int x, int y, int z, NavSettings settings) {
        return isStandable(world, x, y, z, settings)
                || isWaterNode(world, x, y, z, settings)
                || isClimbableNode(world, x, y, z, settings);
    }

    /**
     * Start-only tolerance ported from the v1 {@code NavGeometry.startFailureReason}
     * rule: the player's AABB may rest on a slab, stairs, carpet, snow layer or
     * another non-full collision shape even though the captured foot cell is not a
     * regular navigable cell.
     *
     * <p>Two shapes are accepted, both only for the initial node:
     *
     * <ul>
     *   <li><b>supported column</b>: the foot cell is {@link NavBlockKind#SOLID}
     *       (the live adapter maps a partial block to {@code SOLID}) with a loaded
     *       non-air block directly below ({@code SOLID} or {@code WATER}, mirroring
     *       v1's "must not be floating over air" rule). The caller must
     *       additionally verify that the live foot block really is a partial
     *       shape; a core {@code SOLID} cell alone cannot distinguish a slab from
     *       a full block the player is embedded in;</li>
     *   <li><b>edge support</b>: the foot cell is dry-passable and any cell of
     *       its {@code 3x3} footprint at {@code y-1} is {@code SOLID}, covering a
     *       player whose AABB is carried by an adjacent block while the centre
     *       column below is air.</li>
     * </ul>
     *
     * <p>The head must be loaded and dry-passable, the cell must not be
     * hazardous, and danger-adjacent rejection follows the same setting as
     * ordinary standing. Intermediate waypoints are never relaxed: the search
     * still requires {@link #isStandable} or {@link #isWaterNode} for every edge
     * destination.
     */
    static boolean isSupportedStartCell(
            NavWorld world, int x, int y, int z, NavSettings settings) {
        if (y <= world.minY() || y + 1 > world.maxY()) {
            return false;
        }
        if (!world.isLoaded(x, y, z)
                || !world.isLoaded(x, y + 1, z)
                || !world.isLoaded(x, y - 1, z)) {
            return false;
        }
        NavBlockKind foot = world.kindAt(x, y, z);
        NavBlockKind head = world.kindAt(x, y + 1, z);
        NavBlockKind below = world.kindAt(x, y - 1, z);
        if (foot.isDangerous() || head.isDangerous() || below.isDangerous()) {
            return false;
        }
        if (!head.isPassable()) {
            return false;
        }
        if (settings.avoidDangerAdjacent() && hasDangerAdjacent(world, x, y, z)) {
            return false;
        }
        if (foot.isPassable()) {
            return hasStartSupport(world, x, y, z);
        }
        if (foot == NavBlockKind.SOLID) {
            // Mirror v1's "must have something non-air below it" rule: water
            // below a slab is still a placed support, while air/passable means
            // the obstacle is floating and the player is not actually carried.
            return below == NavBlockKind.SOLID || below == NavBlockKind.WATER;
        }
        return false;
    }

    /**
     * Carries a dry-passable foot cell when any cell of its {@code 3x3}
     * footprint at {@code y-1} is a full support. Partial blocks reach this
     * method as {@code SOLID} through the client adapter.
     */
    static boolean hasStartSupport(NavWorld world, int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int nx = x + dx;
                int nz = z + dz;
                if (world.isLoaded(nx, y - 1, nz)
                        && world.kindAt(nx, y - 1, nz) == NavBlockKind.SOLID) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Standability of a MINE destination <em>after</em> one blocked cell is
     * removed.
     *
     * <p>M4a kept the single-obstacle rule; B2a keeps this method for the
     * single-cell {@link NavMove#MINE} edge and delegates to
     * {@link #isStandableAfterRemovals} for the foot+head
     * {@link NavMove#MINE_TWO} edge. The removed cell must be the destination
     * foot or head, never the support below it.
     */
    static boolean isStandableAfterRemoval(
            NavWorld world,
            NavSettings settings,
            int x,
            int y,
            int z,
            int removedX,
            int removedY,
            int removedZ) {
        return isStandableAfterRemovals(
                world, settings, x, y, z, List.of(new NavBlockCell(removedX, removedY, removedZ)));
    }

    /**
     * Standability of a mining destination <em>after</em> one or two blocked
     * cells are removed.
     *
     * <p>Every removed cell must be the destination foot or head, all removed
     * and inspected cells must be loaded, and the support below the destination
     * must still be a full {@link NavBlockKind#SOLID} block. This rejects
     * "mine the block I am standing on" and, because only the foot and head may
     * be removed, mining the support below. The clean-room B2a foot+head shape
     * mirrors Baritone {@code MovementTraverse}'s two {@code positionsToBreak}
     * (the destination head and foot); the support cell is never in that list.
     *
     * @param removedCells cells the planned mining edge removes; one for MINE,
     *     two for MINE_TWO
     */
    static boolean isStandableAfterRemovals(
            NavWorld world,
            NavSettings settings,
            int x,
            int y,
            int z,
            List<NavBlockCell> removedCells) {
        if (y <= world.minY() || y + 1 > world.maxY()) {
            return false;
        }
        if (removedCells.isEmpty()) {
            return false;
        }
        for (NavBlockCell removed : removedCells) {
            if (removed == null
                    || removed.x() != x
                    || removed.z() != z
                    || removed.y() < y
                    || removed.y() > y + 1) {
                return false;
            }
            if (!world.isLoaded(removed.x(), removed.y(), removed.z())) {
                return false;
            }
        }
        if (!world.isLoaded(x, y, z)
                || !world.isLoaded(x, y + 1, z)
                || !world.isLoaded(x, y - 1, z)) {
            return false;
        }
        if (world.kindAt(x, y - 1, z) != NavBlockKind.SOLID) {
            return false;
        }
        if (!cellAfterRemovals(world, x, y, z, removedCells).isPassable()
                || !cellAfterRemovals(world, x, y + 1, z, removedCells).isPassable()) {
            return false;
        }
        return !settings.avoidDangerAdjacent() || !hasDangerAdjacent(world, x, y, z);
    }

    /**
     * Standability of a PLACE destination <em>after</em> one support block is
     * placed directly below it.
     *
     * <p>The placement cell must currently be a loaded {@link NavBlockKind#PASSABLE}
     * air/replaceable cell; water, lava, danger and existing solids are rejected.
     * This is the clean-room equivalent of Baritone's replaceability check plus
     * its "don't place into a liquid source" safety rule, which M4a always
     * enforces.
     */
    static boolean isStandableAfterPlacement(
            NavWorld world,
            NavSettings settings,
            int x,
            int y,
            int z,
            int placedX,
            int placedY,
            int placedZ) {
        if (y <= world.minY() || y + 1 > world.maxY()) {
            return false;
        }
        if (placedX != x || placedY != y - 1 || placedZ != z) {
            return false;
        }
        if (!world.isLoaded(x, y, z)
                || !world.isLoaded(x, y + 1, z)
                || !world.isLoaded(placedX, placedY, placedZ)) {
            return false;
        }
        if (world.kindAt(placedX, placedY, placedZ) != NavBlockKind.PASSABLE) {
            return false;
        }
        if (!world.kindAt(x, y, z).isPassable()
                || !world.kindAt(x, y + 1, z).isPassable()) {
            return false;
        }
        return !settings.avoidDangerAdjacent() || !hasDangerAdjacent(world, x, y, z);
    }

    /**
     * A placement cell needs a full solid face that is not the player's own
     * column. This is the ordinary PLACE shape; the backplace branch just below
     * is the deliberate fallback when the source column's support is the only
     * face. The four horizontal neighbours and the cell directly below are
     * checked, skipping any cell whose X/Z is the source column.
     */
    static boolean hasPlaceAgainstFaceExceptSource(
            NavWorld world, int x, int y, int z, int sourceX, int sourceZ) {
        int[][] offsets = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {0, 0}
        };
        for (int[] offset : offsets) {
            int nx = x + offset[0];
            int ny = offset[0] == 0 && offset[1] == 0 ? y - 1 : y;
            int nz = z + offset[1];
            if (nx == sourceX && nz == sourceZ) {
                continue;
            }
            if (world.canPlaceAgainst(nx, ny, nz)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Full legality of a B2b {@link NavMove#BACKPLACE} destination.
     *
     * <p>Baritone {@code MovementTraverse} places the bridge block below the
     * destination against the support block behind the player, after the player
     * has backed away from the gap and started sneaking. The clean-room subset:
     *
     * <ul>
     *   <li>the source is an ordinary dry standing cell whose foot is plain
     *       air; standing in water/lava is rejected;</li>
     *   <li>the destination is cardinal, same level, foot and head are
     *       dry-passable, and the destination support is replaceable air;</li>
     *   <li>no non-source placement face exists, the source support itself is
     *       the face, {@link NavWorld#canPlace} accepts the cell, the cell is
     *       not protected and has a valid placement cost;</li>
     *   <li>the destination is standable after the support appears and the
     *       usual danger-adjacent rule holds;</li>
     *   <li>the placement cell is never the player's own foot cell.</li>
     * </ul>
     */
    static boolean isBackplaceDestination(
            NavWorld world,
            NavSettings settings,
            int sourceX,
            int sourceY,
            int sourceZ,
            int x,
            int y,
            int z) {
        if (!settings.allowPlace() || !settings.allowBackplace()) {
            return false;
        }
        if (Math.abs(x - sourceX) + Math.abs(z - sourceZ) != 1 || y != sourceY) {
            return false;
        }
        if (!world.isLoaded(sourceX, sourceY, sourceZ)
                || !world.isLoaded(sourceX, sourceY + 1, sourceZ)
                || !world.isLoaded(sourceX, sourceY - 1, sourceZ)) {
            return false;
        }
        if (!isStandable(world, sourceX, sourceY, sourceZ, settings)) {
            return false;
        }
        if (world.kindAt(sourceX, sourceY, sourceZ) != NavBlockKind.PASSABLE) {
            return false;
        }
        if (world.kindAt(sourceX, sourceY - 1, sourceZ) != NavBlockKind.SOLID) {
            return false;
        }
        int placeY = y - 1;
        if (x == sourceX && z == sourceZ) {
            // Backplace never targets the player's own column.
            return false;
        }
        if (!world.isLoaded(x, y, z) || !world.isLoaded(x, y + 1, z)
                || !world.isLoaded(x, placeY, z)) {
            return false;
        }
        if (!world.kindAt(x, y, z).isPassable()
                || !world.kindAt(x, y + 1, z).isPassable()) {
            return false;
        }
        if (world.kindAt(x, placeY, z) != NavBlockKind.PASSABLE) {
            return false;
        }
        if (!world.canPlaceBackplace(x, placeY, z) || world.isProtected(x, placeY, z)) {
            return false;
        }
        double placeBase = world.placeCost(x, placeY, z);
        if (!Double.isFinite(placeBase) || placeBase < 0.0) {
            return false;
        }
        if (hasPlaceAgainstFaceExceptSource(world, x, placeY, z, sourceX, sourceZ)) {
            // A normal side face exists; this is an ordinary PLACE, not a
            // sneak backplace.
            return false;
        }
        if (world.kindAt(sourceX, sourceY - 1, sourceZ) != NavBlockKind.SOLID) {
            return false;
        }
        return isStandableAfterPlacement(world, settings, x, y, z, x, placeY, z);
    }

    /**
     * Full legality of a PLACE destination: the cell below is currently
     * replaceable air, the adapter allows and prices the placement, the cell is
     * not protected, a solid face exists to place against, and the destination is
     * standable once the support appears.
     *
     * <p>Shared by the move generator and by
     * {@link NavGoalBlock#isValidTarget} so an exact goal may be the top of a
     * planned 1x1 column or the far side of a planned one-cell bridge. Only the
     * M4a placement shape is accepted; a goal that would require mining is still
     * rejected.
     */
    static boolean isPlacementDestination(
            NavWorld world, NavSettings settings, int x, int y, int z) {
        if (!settings.allowPlace()) {
            return false;
        }
        int placedX = x;
        int placedY = y - 1;
        int placedZ = z;
        if (!world.isLoaded(placedX, placedY, placedZ)) {
            return false;
        }
        if (world.kindAt(placedX, placedY, placedZ) != NavBlockKind.PASSABLE) {
            return false;
        }
        if (!world.canPlace(placedX, placedY, placedZ)
                || world.isProtected(placedX, placedY, placedZ)) {
            return false;
        }
        double placeBase = world.placeCost(placedX, placedY, placedZ);
        if (!Double.isFinite(placeBase) || placeBase < 0.0) {
            return false;
        }
        if (!hasPlaceAgainstFace(world, placedX, placedY, placedZ)) {
            return false;
        }
        return isStandableAfterPlacement(
                world, settings, x, y, z, placedX, placedY, placedZ);
    }

    /**
     * A placement cell needs a valid place-against face. The four horizontal
     * neighbours and the cell directly below are checked through
     * {@link NavWorld#canPlaceAgainst}, the adapter seam for the Baritone 1.21.4
     * {@code MovementHelper.canPlaceAgainst} truth table. The default hook keeps
     * the old coarse full-solid/non-door rule; the live adapter is stricter
     * (shape-full cube or glass/stained glass within the world border).
     */
    static boolean hasPlaceAgainstFace(NavWorld world, int x, int y, int z) {
        if (world.canPlaceAgainst(x + 1, y, z)
                || world.canPlaceAgainst(x - 1, y, z)
                || world.canPlaceAgainst(x, y, z + 1)
                || world.canPlaceAgainst(x, y, z - 1)) {
            return true;
        }
        return world.canPlaceAgainst(x, y - 1, z);
    }

    private static NavBlockKind cellAfterRemovals(
            NavWorld world, int x, int y, int z, List<NavBlockCell> removedCells) {
        for (NavBlockCell removed : removedCells) {
            if (x == removed.x() && y == removed.y() && z == removed.z()) {
                return NavBlockKind.PASSABLE;
            }
        }
        return world.kindAt(x, y, z);
    }

    /**
     * Clearance and emptiness for the cells of a cardinal parkour gap. Every gap
     * column must be dry-passable from the launch foot through the jump apex
     * (launch {@code y..y+2}) at the foot and head layers, and must not itself be
     * standable: a parkour jump is only for a real hole, not a flat shortcut over
     * normal ground. Water, lava and danger are not dry-passable, so a parkour
     * edge never arcs over them.
     *
     * @param gapBlocks number of empty cells crossed, {@code 1} or {@code 2}
     */
    static boolean isGapClear(
            NavWorld world,
            int x,
            int y,
            int z,
            int dx,
            int dz,
            int gapBlocks,
            NavSettings settings) {
        for (int step = 1; step <= gapBlocks; step++) {
            int gapX = x + dx * step;
            int gapZ = z + dz * step;
            if (isStandable(world, gapX, y, gapZ, settings)) {
                return false;
            }
            for (int level = y; level <= y + 2; level++) {
                if (!isPassableBlock(world, gapX, level, gapZ)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Clearance above a parkour landing. The body passes over the landing column
     * while descending, so every cell from the landing head up to the launch
     * apex must be dry-passable. This is stricter than ordinary standability and
     * rejects a landing under a low ceiling.
     *
     * @param landingY parkour landing foot Y
     * @param launchY parkour launch foot Y
     */
    static boolean isParkourLandingClear(
            NavWorld world, int x, int landingY, int z, int launchY) {
        for (int level = landingY + 1; level <= launchY + 2; level++) {
            if (!isPassableBlock(world, x, level, z)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Baritone {@code MovementParkour.checkOvershootSafety}: after a landing the
     * body walks into the next cell, so its foot and head cells must not be a
     * liquid, lava, fire/cactus-style danger cell, or unloaded. A solid wall is
     * allowed; the body simply stops against it.
     *
     * @param x foot cell X of the cell just beyond the landing
     * @param y foot cell Y of the cell just beyond the landing
     * @param z foot cell Z of the cell just beyond the landing
     */
    static boolean isOvershootSafe(NavWorld world, int x, int y, int z) {
        if (!world.isLoaded(x, y, z) || !world.isLoaded(x, y + 1, z)) {
            return false;
        }
        for (int level = y; level <= y + 1; level++) {
            NavBlockKind kind = world.kindAt(x, level, z);
            if (kind.isDangerous() || kind == NavBlockKind.WATER) {
                return false;
            }
        }
        return true;
    }

    /** True when either the foot or the head cell is a closed door. */
    static boolean isClosedDoorColumnAt(NavWorld world, int x, int y, int z) {
        return world.isLoaded(x, y, z) && world.isLoaded(x, y + 1, z)
                && (world.isClosedDoor(x, y, z) || world.isClosedDoor(x, y + 1, z));
    }

    /**
     * Baritone {@code MovementParkour} ascending landing: the landing column has
     * a solid cell at the launch level, a standable foot one block above it,
     * headroom up to the launch apex and a safe overshoot cell.
     */
    static boolean isParkourAscendLanding(
            NavWorld world,
            NavSettings settings,
            int x,
            int y,
            int z,
            int dx,
            int dz,
            int landingX,
            int landingZ) {
        if (!world.isLoaded(landingX, y, landingZ)
                || world.kindAt(landingX, y, landingZ) != NavBlockKind.SOLID
                || world.isClosedDoor(landingX, y, landingZ)) {
            return false;
        }
        if (!isStandable(world, landingX, y + 1, landingZ, settings)) {
            return false;
        }
        if (!isParkourLandingClear(world, landingX, y + 1, landingZ, y)) {
            return false;
        }
        return isOvershootSafe(world, landingX + dx, y + 1, landingZ + dz);
    }

    /**
     * Baritone {@code MovementParkour}'s place-landing branch: the flat landing
     * support is replaceable, placement is allowed and priced, a non-source face
     * exists, the landing headroom/overshoot is clear, and the cell is standable
     * after the support appears. The placement cell is the landing support, not
     * the player's own column.
     */
    static boolean isParkourPlaceLanding(
            NavWorld world,
            NavSettings settings,
            int x,
            int y,
            int z,
            int dx,
            int dz,
            int landingX,
            int landingZ) {
        int placeY = y - 1;
        if (!world.isLoaded(landingX, y, landingZ)
                || !world.isLoaded(landingX, y + 1, landingZ)
                || !world.isLoaded(landingX, placeY, landingZ)) {
            return false;
        }
        if (!world.kindAt(landingX, y, landingZ).isPassable()
                || !world.kindAt(landingX, y + 1, landingZ).isPassable()) {
            return false;
        }
        if (world.kindAt(landingX, placeY, landingZ) != NavBlockKind.PASSABLE) {
            return false;
        }
        if (!world.canPlace(landingX, placeY, landingZ)
                || world.isProtected(landingX, placeY, landingZ)) {
            return false;
        }
        double placeBase = world.placeCost(landingX, placeY, landingZ);
        if (!Double.isFinite(placeBase) || placeBase < 0.0) {
            return false;
        }
        if (!hasPlaceAgainstFaceExceptSource(world, landingX, placeY, landingZ, x, z)) {
            return false;
        }
        if (!isParkourLandingClear(world, landingX, y, landingZ, y)) {
            return false;
        }
        if (!isOvershootSafe(world, landingX + dx, y, landingZ + dz)) {
            return false;
        }
        return isStandableAfterPlacement(
                world, settings, landingX, y, landingZ, landingX, placeY, landingZ);
    }

    /**
     * Checks the eight neighbouring columns at foot and head height. An unloaded
     * column counts as unsafe: the search must not stand (or swim) at the edge of
     * known data while a hazard could be hidden there.
     */
    static boolean hasDangerAdjacent(NavWorld world, int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                int nx = x + dx;
                int nz = z + dz;
                if (!world.isLoaded(nx, y, nz) || !world.isLoaded(nx, y + 1, nz)) {
                    return true;
                }
                if (world.kindAt(nx, y, nz).isDangerous()
                        || world.kindAt(nx, y + 1, nz).isDangerous()) {
                    return true;
                }
            }
        }
        return false;
    }
}
