package dev.silian.client.nav;

/**
 * Edge types produced by the movement generator.
 *
 * <p>Land edges are the M1 set: {@code WALK}, {@code SPRINT}, {@code JUMP_UP} and
 * drops of 1 through 4 blocks. M2a adds:
 *
 * <ul>
 *   <li><b>swimming</b> ({@link #SWIM}, {@link #SWIM_UP}, {@link #SWIM_DOWN}),
 *       generated only when {@link NavSettings#allowWater()} is enabled and only
 *       from/to a valid water column. Horizontal swimming is cardinal-only;
 *       {@code SWIM_UP} also covers climbing out onto a one-block-higher shore.
 *       Lava is never swimmable;</li>
 *   <li><b>parkour</b> ({@link #PARKOUR_1}, {@link #PARKOUR_2}) for a one-cell and
 *       a two-cell gap. The M2a baseline is cardinal-only and same-height or
 *       downward; B2b below replaces the downward branch with Baritone's sprint
 *       distance-4 jump and one-block-higher landings, so this bullet describes
 *       only the historical M2a subset.</li>
 * </ul>
 *
 * <p>M4a adds two opt-in block-operation edges, both disabled by default and
 * only planned, never executed by this package:
 *
 * <ul>
 *   <li>{@link #MINE}: one adjacent solid obstacle (at the destination foot or
 *       head) is broken, and the destination is standable once it is gone.
 *       Cardinal-only, one block thick;</li>
 *   <li>{@link #PLACE}: one support block is placed below an adjacent
 *       destination (a one-cell bridge at the same height, or a one-block
 *       step-up on a 1x1 column).</li>
 * </ul>
 *
 * <p>B2a adds the first Baritone 1.21.4 movement-set parity block:
 *
 * <ul>
 *   <li>{@link #MINE_TWO}: a cardinal step whose destination foot <em>and</em>
 *       head are both solid obstacles. Both are broken before the body enters
 *       the cell. This is the two-position {@code MovementTraverse} branch
 *       ({@code positionsToBreak = {dest.above(), dest}}); the cost adds both
 *       mining durations. The move is emitted only when both cells are
 *       breakable, unprotected and non-liquid, the support below the
 *       destination is untouched, and the destination is standable once both
 *       are removed;</li>
 *   <li>{@link #PILLAR}: a vertical one-block self-scaffold, mirroring
 *       {@code MovementPillar}. The only placement that targets the player's
 *       own foot cell: one throwaway block goes at {@code src}, then the body
 *       jumps to {@code src.above()}. The destination head may require one
 *       mining operation. The move is never used for an ordinary bridge or
 *       step-up; those remain {@link #PLACE}.</li>
 * </ul>
 *
 * <p>B2b extends the same cleaned subset:
 *
 * <ul>
 *   <li>{@link #BACKPLACE}: a level one-cell bridge whose only placement face
 *       is the support block directly behind the player. The player must first
 *       move back from the gap edge, sneak, and place the support below the
 *       destination; the cost replaces the walk component with
 *       {@link NavCosts#SNEAK} ({@code MovementTraverse}'s
 *       {@code WC * SNEAK / WALK} backplace branch);</li>
 *   <li>{@link #PARKOUR_3}: a flat sprint jump over a three-cell gap (landing
 *       four blocks away). {@link #PARKOUR_UP_1}/{@link #PARKOUR_UP_2} are the
 *       Baritone one-block-higher parkour landings at distances two and three;
 *       downward parkour is never generated. {@link #PARKOUR_PLACE} is a flat
 *       parkour landing whose support block is placed before the jump;</li>
 *   <li>{@link #LADDER_UP}/{@link #LADDER_DOWN}: vertical one-block climbs
 *       inside a ladder/vine column, with the Baritone {@code LADDER_UP_ONE_COST}
 *       and {@code LADDER_DOWN_ONE_COST};</li>
 *   <li>{@link #DOOR}: open a closed door and step into its cell. The only door
 *       operation is {@code openDoor}; a door is never broken.</li>
 * </ul>
 *
 * <p><b>Snapshot warning.</b> MINE, MINE_TWO, PLACE, PILLAR, BACKPLACE,
 * PARKOUR_PLACE and DOOR are plan markers, not applied world state. A* uses one immutable {@link NavWorld}
 * snapshot for the whole search, so later edges and a final goal can depend on
 * cells that an earlier block operation would have changed. An executor must
 * apply each operation and revalidate the remaining edge/goal against the live
 * world; a path carrying any marker is flagged by
 * {@link NavPath#requiresExecutorRevalidation()}. The planner does not model
 * cumulative deltas.
 *
 * <p>{@code FALL_1} through {@code FALL_4} carry the horizontal drift of the step
 * that left the ledge; {@code PARKOUR_*} carries the whole gap jump. The enum
 * records the move kind only; the reconstructed {@link NavPathNode} carries the
 * exact coordinates and cost.
 */
public enum NavMove {
    /** Level step at walking speed. */
    WALK,
    /** Level straight step at sprint speed; only emitted when sprint is enabled. */
    SPRINT,
    /** One-block ascent, including its horizontal step. */
    JUMP_UP,
    /** One-block drop, including its horizontal drift. */
    FALL_1,
    /** Two-block drop, including its horizontal drift. */
    FALL_2,
    /** Three-block drop, including its horizontal drift. */
    FALL_3,
    /** Four-block drop, including its horizontal drift. */
    FALL_4,
    /** Level horizontal swim to an adjacent water column. */
    SWIM,
    /** Vertical swim up one block, or a one-block climb out onto a shore. */
    SWIM_UP,
    /** Vertical swim down one block inside a water column. */
    SWIM_DOWN,
    /** Cardinal jump across one empty cell (landing two blocks away). */
    PARKOUR_1,
    /** Cardinal jump across two empty cells (landing three blocks away). */
    PARKOUR_2,
    /** Cardinal sprint jump across three empty cells (landing four blocks away). */
    PARKOUR_3,
    /** One-cell-gap parkour landing one block higher (B2b, sprint only). */
    PARKOUR_UP_1,
    /** Two-cell-gap parkour landing one block higher (B2b, sprint only). */
    PARKOUR_UP_2,
    /**
     * Flat parkour jump whose landing support is placed before the jump. The
     * gap is inferred from the origin/destination distance (1..3).
     */
    PARKOUR_PLACE,
    /** Cardinal step through one adjacent solid cell after breaking it (M4a plan only). */
    MINE,
    /** Cardinal step through a solid destination foot and head after breaking both (B2a plan only). */
    MINE_TWO,
    /** Cardinal step onto a cell supported by one newly placed block (M4a plan only). */
    PLACE,
    /** Vertical one-block self-scaffold: place below the feet, then jump (B2a plan only). */
    PILLAR,
    /**
     * Level cardinal bridge placed against the support block behind the player
     * after backing away from the edge and sneaking (B2b plan only).
     */
    BACKPLACE,
    /** Vertical one-block climb up a ladder/vine column (B2b). */
    LADDER_UP,
    /** Vertical one-block climb down a ladder/vine column (B2b). */
    LADDER_DOWN,
    /** Open a closed door and pass through its cell (B2b, block operation). */
    DOOR;

    private static final NavMove[] FALLS = {FALL_1, FALL_2, FALL_3, FALL_4};

    /** Returns true for {@code FALL_1}..{@code FALL_4}. */
    public boolean isFall() {
        return this == FALL_1 || this == FALL_2 || this == FALL_3 || this == FALL_4;
    }

    /** Returns true for the mining moves {@link #MINE} and {@link #MINE_TWO}. */
    public boolean isMine() {
        return this == MINE || this == MINE_TWO;
    }

    /** Returns true only for the two-cell foot+head mining move {@link #MINE_TWO}. */
    public boolean isMineTwo() {
        return this == MINE_TWO;
    }

    /**
     * Number of solid destination cells broken by a mining move: {@code 1} for
     * {@link #MINE}, {@code 2} for {@link #MINE_TWO}, {@code 0} otherwise.
     */
    public int mineBlocks() {
        return switch (this) {
            case MINE -> 1;
            case MINE_TWO -> 2;
            default -> 0;
        };
    }

    /** Returns true for the placement moves PLACE, PILLAR, BACKPLACE and PARKOUR_PLACE. */
    public boolean isPlace() {
        return this == PLACE
                || this == PILLAR
                || this == BACKPLACE
                || this == PARKOUR_PLACE;
    }

    /** Returns true only for the vertical self-scaffold move {@link #PILLAR}. */
    public boolean isPillar() {
        return this == PILLAR;
    }

    /** Returns true only for the sneak backplace bridge {@link #BACKPLACE}. */
    public boolean isBackplace() {
        return this == BACKPLACE;
    }

    /**
     * Returns true only for {@link #BACKPLACE}, the movement whose live
     * execution must hold sneak while backing off the gap and placing. The
     * pure layer exposes the intent as this marker; {@link NavPlayer} has no
     * sneak input fact.
     */
    public boolean isSneakPlace() {
        return this == BACKPLACE;
    }

    /** Returns true only for the parked-support landing {@link #PARKOUR_PLACE}. */
    public boolean isParkourPlace() {
        return this == PARKOUR_PLACE;
    }

    /** Returns true only for the door-open move {@link #DOOR}. */
    public boolean isDoor() {
        return this == DOOR;
    }

    /** Returns true for {@link #LADDER_UP} and {@link #LADDER_DOWN}. */
    public boolean isLadder() {
        return this == LADDER_UP || this == LADDER_DOWN;
    }

    /**
     * Returns true for every block-operation edge: MINE, MINE_TWO, PLACE,
     * PILLAR, BACKPLACE, PARKOUR_PLACE and DOOR. DOOR is an open (not break)
     * operation; the caller decides which adapter method to use.
     */
    public boolean isBlockOperation() {
        return isMine() || isPlace() || isDoor();
    }

    /** Returns true for {@code SWIM}, {@code SWIM_UP} and {@code SWIM_DOWN}. */
    public boolean isWater() {
        return this == SWIM || this == SWIM_UP || this == SWIM_DOWN;
    }

    /**
     * Returns true for all parkour edges: PARKOUR_1/2/3, PARKOUR_UP_1/2 and
     * PARKOUR_PLACE.
     */
    public boolean isParkour() {
        return this == PARKOUR_1
                || this == PARKOUR_2
                || this == PARKOUR_3
                || this == PARKOUR_UP_1
                || this == PARKOUR_UP_2
                || this == PARKOUR_PLACE;
    }

    /**
     * Number of empty cells crossed by a parkour move ({@code 1} through
     * {@code 3}), or {@code 0} for every non-parkour move. PARKOUR_PLACE
     * returns {@code 0} because its gap is inferred from the path edge.
     */
    public int parkourGapBlocks() {
        return switch (this) {
            case PARKOUR_1, PARKOUR_UP_1 -> 1;
            case PARKOUR_2, PARKOUR_UP_2 -> 2;
            case PARKOUR_3 -> 3;
            default -> 0;
        };
    }

    /** True for the flat parkour moves PARKOUR_1/2/3 and PARKOUR_PLACE. */
    public boolean isFlatParkour() {
        return this == PARKOUR_1
                || this == PARKOUR_2
                || this == PARKOUR_3
                || this == PARKOUR_PLACE;
    }

    /** True for the one-block-higher parkour moves PARKOUR_UP_1/2. */
    public boolean isParkourAscend() {
        return this == PARKOUR_UP_1 || this == PARKOUR_UP_2;
    }

    /**
     * Returns the number of blocks dropped for a fall move, or {@code 0} for a
     * non-fall move.
     */
    public int fallBlocks() {
        return switch (this) {
            case FALL_1 -> 1;
            case FALL_2 -> 2;
            case FALL_3 -> 3;
            case FALL_4 -> 4;
            default -> 0;
        };
    }

    /** Returns the fall move for the given drop height, 1 through 4. */
    public static NavMove fall(int blocks) {
        if (blocks < 1 || blocks > FALLS.length) {
            throw new IllegalArgumentException("fall blocks must be 1..4: " + blocks);
        }
        return FALLS[blocks - 1];
    }
}
