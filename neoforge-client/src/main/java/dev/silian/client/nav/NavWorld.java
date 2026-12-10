package dev.silian.client.nav;

/**
 * Read-only view of the world cells the navigation core may inspect.
 *
 * <p>The interface does not load chunks and does not mutate the world. An
 * implementation should answer from an immutable snapshot or from a world read
 * that is safe on the caller's thread; {@link #isLoaded(int, int, int)} is the
 * authority for whether a cell may be used at all. Unloaded cells are never
 * walkable, standable, or valid intermediate cells.
 *
 * <p>{@link #kindAt(int, int, int)} is only meaningful when
 * {@link #isLoaded(int, int, int)} returned {@code true}. Implementations should
 * return a conservative value (for example {@link NavBlockKind#SOLID}) for
 * unloaded coordinates, but callers must not rely on that.
 *
 * <h2>M4a/B2a block-operation facts</h2>
 * <p>The six default methods below are read-only <em>facts</em> used only by
 * the opt-in block-operation edge generator. They default to the safe answer
 * ({@code false}/{@code 0.0}), so every pre-M4a implementation keeps compiling
 * and keeps producing the land/water/parkour graph unchanged. The core never
 * mutates the world: a MINE/MINE_TWO/PLACE/PILLAR path node merely records that
 * the executor would have to break or place one or two blocks.
 *
 * <p>The adapter is expected to map the Baritone-equivalent checks onto these
 * hooks: {@code MovementHelper.avoidBreaking}/{@code getMiningDurationTicks0}
 * and {@code CalculationContext.breakCostMultiplierAt} for
 * {@link #canBreak}/{@link #breakCost}; the throwaway/inventory,
 * {@code costOfPlacingAt} and {@code canPlaceAgainst} policy for
 * {@link #canPlace}; and only a genuine extra cell cost for
 * {@link #placeCost} (the fixed 20-tick placement penalty belongs to
 * {@link NavSettings#placeCost()}). The core still enforces its own geometry and
 * safety blacklist: mining is limited to one adjacent obstacle or the adjacent
 * destination foot+head pair, lava/water/danger are never mined or replaced,
 * the support below a destination is never mined, and placement needs a loaded
 * replaceable cell with a solid face to place against and a destination that is
 * standable after the block appears. The self-placement exception is isolated in
 * {@link #canPlacePillar}: only the vertical {@link NavMove#PILLAR} move may
 * place into the player's own foot cell, while ordinary
 * {@link NavMove#PLACE} keeps using {@link #canPlace} and must stay outside the
 * player's own column.
 *
 * <h2>B2b movement facts</h2>
 * <p>Three default methods cover the ladder/door/parkour launch facts. They
 * default to the safe answer ({@code false}), so the pre-B2b graph and every
 * existing implementation are unchanged:
 *
 * <ul>
 *   <li>{@link #isSlowParkourLaunch}: the support below the launch is soul
 *       sand or magma, limiting the jump to landing distance 2;</li>
 *   <li>{@link #isClosedDoor}/{@link #canOpenDoor}: a closed wooden door cell
 *       (both foot and head) and whether the adapter may open it. The core only
 *       plans an {@link NavMove#DOOR} open operation; it never breaks a door.
 *       A live adapter must also enforce protection, line of sight, reach,
 *       wooden-door type, iron doors and the actual door state. B4a wires those
 *       facts from the immutable snapshot: the lower/upper cells carry the door
 *       open/wooden/iron bits, and {@link #canOpenDoor} is the live opt-in.</li>
 * </ul>
 *
 * <p><b>Snapshot limitation.</b> A* reads this world once; the hooks are not
 * asked about hypothetical earlier block-operation deltas. A later edge or the
 * final goal can therefore be legal only in the planning snapshot. The executor
 * must revalidate after each operation and replan on failure; see
 * {@link NavPath#requiresExecutorRevalidation()}.
 */
public interface NavWorld {

    /** Returns the coarse classification of a cell. */
    NavBlockKind kindAt(int x, int y, int z);

    /** Returns whether the cell is inside loaded world data. */
    boolean isLoaded(int x, int y, int z);

    /** Inclusive lowest loaded Y coordinate. */
    int minY();

    /** Inclusive highest loaded Y coordinate. */
    int maxY();

    /**
     * Returns whether the block at this cell may be broken for a MINE edge.
     *
     * <p>Defaults to {@code false}; the caller must also enable
     * {@link NavSettings#allowBreak()}. Only loaded, adjacent solid obstacles
     * are ever passed here. Return {@code false} for bedrock, unbreakable
     * blocks, block entities, protected blocks, waterlogged/fluid-bearing
     * cells, partial blocks that cannot be safely mined, and anything the
     * adapter's Baritone-style {@code avoidBreaking} rule rejects. A waterlogged
     * solid may reach the core as {@link NavBlockKind#SOLID}; this method is the
     * authority that keeps it un-mined.
     */
    default boolean canBreak(int x, int y, int z) {
        return false;
    }

    /**
     * Base mining hardness of this cell in ticks, before any multiplier.
     *
     * <p>Only consulted when {@link #canBreak} returned {@code true}. The
     * contract is the Baritone base value
     * {@code 1 / strVsBlock + blockBreakAdditionalPenalty} (the public
     * {@code blockBreakAdditionalPenalty} default is {@code 2}); do
     * <strong>not</strong> apply {@link NavSettings#breakCostScale()} or any
     * tool/inventory multiplier here, and do not return
     * {@code COST_INF}-style sentinels (eligibility belongs to
     * {@link #canBreak}). The core computes
     * {@code WALK + breakCost * breakCostScale} exactly once.
     * Non-finite or negative values make the edge ineligible.
     */
    default double breakCost(int x, int y, int z) {
        return 0.0;
    }

    /**
     * Returns whether a block may be placed against this support cell.
     *
     * <p>This is the core's seam for the B4b place-against truth table. The
     * default is the pre-B4b coarse rule (loaded solid, not a closed door) so
     * every existing implementation and test keeps its old graph. A live
     * adapter reproduces Baritone 1.21.4 {@code MovementHelper.canPlaceAgainst}:
     * a strictly-inside-world-border shape-full collision cube or
     * glass/stained glass, excluding bamboo, moving piston, scaffolding, shulker
     * box, pointed dripstone and amethyst cluster. Stairs, slabs, fences, walls
     * and other non-full shapes are not valid faces; block entities are allowed
     * only when their collision shape is full (for example a furnace), matching
     * the reference.
     *
     * <p>The core asks only about the four horizontal neighbours and the cell
     * below a prospective placement cell. It does not define the block-specific
     * rule; {@link dev.silian.client.nav.NavStanding} and
     * {@link dev.silian.client.nav.NavPillar} merely consume this fact.
     */
    default boolean canPlaceAgainst(int x, int y, int z) {
        return isLoaded(x, y, z)
                && kindAt(x, y, z) == NavBlockKind.SOLID
                && !isClosedDoor(x, y, z);
    }

    /**
     * Returns whether one block may be placed for a PLACE edge.
     *
     * <p>Defaults to {@code false}; the caller must also enable
     * {@link NavSettings#allowPlace()}. This is the adapter hook for the
     * Baritone-equivalent placement policy (throwaway block available,
     * inventory, world border, protection, and the fluid-source/flow policy).
     * It must also enforce live replaceability: a torch, flower, grass, snow
     * layer or other non-replaceable block that the coarse adapter maps to
     * {@link NavBlockKind#PASSABLE} must return {@code false} here. The core
     * additionally requires a loaded replaceable target cell with a solid
     * neighbour face, and refuses any water/lava/danger cell.
     */
    default boolean canPlace(int x, int y, int z) {
        return false;
    }

    /**
     * Returns whether one support block may be placed in the player's own
     * current foot cell for a vertical {@link NavMove#PILLAR} self-scaffold.
     *
     * <p>Defaults to {@code false}; the caller must also enable
     * {@link NavSettings#allowPlace()}. This hook exists because
     * {@link #canPlace} is required to reject a cell overlapped by the player's
     * own AABB for an ordinary bridge/step-up {@link NavMove#PLACE}. The pillar
     * movement is the only caller of this hook: it is the Baritone
     * {@code MovementPillar} self-placement shape, in which the throwaway block
     * is placed at the cell the player is standing in before the jump. An
     * implementation must keep every other placement rule (loaded replaceable
     * cell, inventory/throwaway item, full-block face, no fluid, no protection,
     * world border, other-entity collision) and may relax only the player's own
     * overlap. Ordinary PLACE must continue to call {@link #canPlace}.
     */
    default boolean canPlacePillar(int x, int y, int z) {
        return false;
    }

    /**
     * Returns whether one support block may be placed for a
     * {@link NavMove#BACKPLACE} edge.
     *
     * <p>Defaults to {@link #canPlace}, so every existing adapter/test keeps the
     * pre-B4a backplace policy unchanged. The cell passed is the placement cell
     * directly below the route destination; the destination foot cell is
     * {@code (x, y + 1, z)}. A live adapter may relax only the player's own AABB
     * overlap at that destination foot cell: the backplace shape places the
     * support behind the player before walking onto it, so the player body may
     * still overlap the destination column at the gap edge. The placement cell
     * itself, other entities, support faces, replaceability, fluid, protection
     * and every other placement rule must stay enforced. The core still rejects
     * the player's own column as the destination and only generates BACKPLACE
     * when the source support is the sole non-source face.
     */
    default boolean canPlaceBackplace(int x, int y, int z) {
        return canPlace(x, y, z);
    }

    /**
     * Pure per-cell placement surcharge in tick units, usually {@code 0.0}.
     *
     * <p>Only consulted when {@link #canPlace} returned {@code true}. The core
     * adds this surcharge, {@link NavSettings#placeCost()} (the fixed placement
     * penalty, default 20) and the travel cost exactly once. Do <strong>not</strong>
     * include Baritone's {@code blockPlacementPenalty}/{@code costOfPlacingAt}
     * 20-tick penalty here; that value belongs to
     * {@link NavSettings#placeCost()}. A live adapter should use this hook only
     * for a genuine extra cell cost. Non-finite or negative values make the edge
     * ineligible.
     */
    default double placeCost(int x, int y, int z) {
        return 0.0;
    }

    /**
     * Returns whether this cell must not be broken or built on (for example a
     * home/protected region owned by a later adapter).
     *
     * <p>Defaults to {@code false}. The core only respects the flag; it never
     * defines or persists a protection region and never mutates the world.
     */
    default boolean isProtected(int x, int y, int z) {
        return false;
    }

    /**
     * Returns whether this support cell forces Baritone's short parkour limit:
     * soul sand or (when magma walking is allowed) a magma block. The cell
     * passed is the block directly below the launch foot.
     *
     * <p>Defaults to {@code false}. A {@code true} answer limits flat and
     * ascending parkour to landing distance 2 ({@code MovementParkour}'s
     * {@code maxJump = 2} branch) regardless of the sprint setting.
     */
    default boolean isSlowParkourLaunch(int x, int y, int z) {
        return false;
    }

    /**
     * Returns whether this cell is part of a closed wooden door. Both the lower
     * and the upper door cell must answer {@code true}; a horizontal door is
     * never represented by the core.
     *
     * <p>Defaults to {@code false}. The coarse {@link #kindAt} may be
     * {@link NavBlockKind#SOLID} for a closed door; this fact is the authority
     * that lets {@link NavMove#DOOR} treat the column as enterable after
     * opening. Iron doors, trapdoors and fence gates must return {@code false}.
     */
    default boolean isClosedDoor(int x, int y, int z) {
        return false;
    }

    /**
     * Returns whether the adapter may open the wooden door at this cell.
     *
     * <p>Defaults to {@code false}. Only the lower door cell is queried by the
     * core, and only when {@link NavSettings#allowDoor()} is enabled. The
     * adapter must enforce protection, real reach/line of sight, wooden-door
     * type, iron-door refusal and every other server-side rule. The core never
     * calls any break operation for a door.
     */
    default boolean canOpenDoor(int x, int y, int z) {
        return false;
    }
}
