package dev.silian.client.nav;

import java.util.Objects;

/**
 * Tick-scale movement costs and the matching A* heuristic.
 *
 * <p><b>B1 Baritone parity scope.</b> The constants below are the public
 * Baritone 1.21.4 {@code ActionCosts} values, and the edge shapes follow the
 * corresponding Baritone movement classes:
 *
 * <ul>
 *   <li>level walk: {@code WALK_ONE_BLOCK_COST} = {@code 20 / 4.317}; level
 *       sprint: {@code SPRINT_ONE_BLOCK_COST} = {@code 20 / 5.612};</li>
 *   <li>ascend / jump: {@code max(JUMP_ONE_BLOCK_COST, WALK_ONE_BLOCK_COST)}
 *       plus the public {@code jumpPenalty} (2), matching
 *       {@code MovementAscend.cost} and the {@code Moves.ASCEND_*}
 *       directions. Diagonal ascend uses the local diagonal walk floor plus
 *       one jump penalty because Baritone has no diagonal ascend;</li>
 *   <li>drop: {@code WALK_OFF_BLOCK_COST + max(FALL_N_BLOCKS_COST,
 *       CENTER_AFTER_FALL_COST)}, matching the one-block
 *       {@code MovementDescend} shape and the dynamic-fall branch; the local
 *       diagonal drop multiplies the whole edge by {@code sqrt(2)} (Baritone's
 *       descend is cardinal-only);</li>
 *   <li>water: {@code SWIM_ONE_BLOCK_COST} (the sprint-swimming branch of
 *       Baritone's {@code waterWalkSpeed}); {@code WALK_IN_WATER_COST} remains
 *       the non-sprinting wading reference. The local swim-up/down variants are
 *       clean-room extensions because Baritone 1.21.4 expresses water traversal
 *       through {@code MovementTraverse}/{@code MovementDescend}; swim-up is an
 *       ascend edge and therefore adds {@code jumpPenalty};</li>
 *   <li>parkour: Baritone {@code MovementParkour.costFromJumpDistance} plus
 *       {@code jumpPenalty}: two walk steps for a one-cell gap, three walk
 *       steps for a two-cell gap and four sprint steps for a three-cell gap.
 *       The one-block-higher parkour branch uses
 *       {@code distance * SPRINT_ONE_BLOCK_COST + jumpPenalty}. A
 *       {@code PARKOUR_PLACE} landing adds the fixed placement penalty and the
 *       per-cell surcharge. Diagonal and downward parkour are not generated;</li>
 *   <li>mining: the mining duration (already {@code 1/strVsBlock +
 *       blockBreakAdditionalPenalty} in {@link NavWorld#breakCost}) plus the
 *       walk step, matching Baritone's {@code MovementTraverse} mining branch.
 *       B2a adds the two-cell foot+head shape:
 *       {@code WALK + mine(foot) + mine(head)} where both mine terms follow the
 *       single-cell contract and therefore already contain the public
 *       {@code blockBreakAdditionalPenalty} (2) exactly once per block. This is
 *       Baritone's {@code WC + hardness1 + hardness2}; no third
 *       break-additional term is added;</li>
 *   <li>placement: the travel component plus the fixed public
 *       {@code blockPlacementPenalty} (20) and any per-cell
 *       {@link NavWorld#placeCost}, matching Baritone's traverse bridge and
 *       ascend placement branches. B2a adds the vertical
 *       {@link NavMove#PILLAR} self-scaffold:
 *       {@code JUMP_ONE_BLOCK_COST + jumpPenalty + place 20 + mine(head)},
 *       matching {@code MovementPillar.cost}'s non-ladder branch. Unlike a
 *       {@code PLACE} step-up, the pillar travel uses the raw
 *       {@code ActionCosts.JUMP_ONE_BLOCK_COST} (3.163), not
 *       {@code max(JUMP, WALK)}.</li>
 * </ul>
 *
 * <p><b>B2b ladder, door and backplace shapes.</b> Ladder traversal uses
 * {@link #LADDER_UP} / {@link #LADDER_DOWN} with no extra jump penalty,
 * matching {@code MovementPillar}'s ladder branch and
 * {@code MovementDownward}'s ladder branch. The sneak backplace bridge uses
 * {@link #SNEAK} as its whole travel component plus the fixed placement
 * penalty, matching {@code MovementTraverse}'s
 * {@code WC * (SNEAK_ONE_BLOCK_COST / WALK_ONE_BLOCK_COST)} branch. A door
 * open has no Baritone {@code ActionCosts} constant; it uses the ordinary walk
 * cost because the door is opened while traversing. The local
 * {@code maxFallHeightNoWater} default stays {@link #MAX_FALL_HEIGHT_NO_WATER}
 * (3); {@link #MAX_FALL_HEIGHT_BUCKET} (20) is reference-only because the core
 * does not model water-bucket MLG. {@link #WATER_WALK_PENALTY} is Baritone's
 * public {@code walkOnWaterOnePenalty} (water-surface walking) and is not added
 * to ordinary swimming.
 *
 * <p>The heuristic is 3D octile distance with the horizontal coefficient
 * {@link #MIN_STEP_COST} (Baritone {@code costHeuristic} 3.563) and a vertical
 * penalty of {@link #VERTICAL_HEURISTIC_WEIGHT} per block. It remains
 * admissible and consistent for every edge below; the tightest margin is the
 * one-cell parkour edge ({@code 2 * WALK + 2 = 11.266}) against the heuristic
 * drop {@code 2 * 3.563 + 4.0 = 11.126}.
 *
 * <p><b>M4a/B2a cost contract (single application).</b>
 * {@link NavWorld#breakCost} returns the Baritone base
 * {@code 1 / strVsBlock + blockBreakAdditionalPenalty} before any multiplier;
 * {@link NavSettings#breakCostScale()} is applied exactly once by
 * {@link #mineCost}, {@link #mineTwoCost} and {@link #pillarCost}.
 * {@link NavWorld#placeCost} is a pure extra cell surcharge; the fixed 20-tick
 * penalty is {@link NavSettings#placeCost()} and is applied exactly once by
 * {@link #placeCost} and {@link #pillarCost}. No edge adds {@code jumpPenalty}
 * twice.
 */
public final class NavCosts {

    /** Baritone {@code WALK_ONE_BLOCK_COST}: one level block, ticks. */
    public static final double WALK = 4.633;
    /** Baritone {@code SPRINT_ONE_BLOCK_COST}: one level sprint block, ticks. */
    public static final double SPRINT = 3.564;
    /**
     * Baritone {@code JUMP_ONE_BLOCK_COST}: the jump-arc component only.
     *
     * <p>Every ascend edge also adds {@link #JUMP_PENALTY} and is floored by
     * the horizontal step it replaces; use {@link #moveCost} for the edge.
     */
    public static final double JUMP_UP = 3.163;
    /** Baritone {@code WALK_OFF_BLOCK_COST}: walk half a block and off the ledge. */
    public static final double WALK_OFF = WALK * 0.8;
    /** Baritone {@code CENTER_AFTER_FALL_COST}: centre on the landing block. */
    public static final double CENTER_AFTER_FALL = WALK - WALK_OFF;
    /** Baritone {@code FALL_N_BLOCKS_COST[1]}: pure fall time, one block. */
    public static final double FALL_1 = 5.615;
    /** Baritone {@code FALL_N_BLOCKS_COST[2]}: pure fall time, two blocks. */
    public static final double FALL_2 = 7.788;
    /** Baritone {@code FALL_N_BLOCKS_COST[3]}: pure fall time, three blocks. */
    public static final double FALL_3 = 9.469;
    /** Baritone {@code FALL_N_BLOCKS_COST[4]}: pure fall time, four blocks. */
    public static final double FALL_4 = 10.912;
    /** Baritone {@code WALK_ONE_IN_WATER_COST}: one wading block. */
    public static final double WALK_IN_WATER = 20.0 / 2.2;
    /** Baritone {@code SWIM_ONE_BLOCK_COST}: one sprint-swimming block. */
    public static final double SWIM_ONE_BLOCK_COST = 20.0 / 2.86;
    /** Local swim cost: the sprint-swimming branch of Baritone's water speed. */
    public static final double SWIM = SWIM_ONE_BLOCK_COST;
    /** Local clean-room one-block swim ascent (ascend penalty added on the edge). */
    public static final double SWIM_UP = SWIM + 1.0;
    /** Local clean-room vertical swim descent (same X/Z). */
    public static final double SWIM_DOWN = SWIM;
    /** Baritone {@code LADDER_UP_ONE_COST}: one vertical ladder block up. */
    public static final double LADDER_UP = 20.0 / 2.35;
    /** Baritone {@code LADDER_DOWN_ONE_COST}: one vertical ladder block down. */
    public static final double LADDER_DOWN = 20.0 / 3.0;
    /** Baritone {@code SNEAK_ONE_BLOCK_COST}: one sneaking block. */
    public static final double SNEAK = 20.0 / 1.3;
    /** Baritone public {@code blockPlacementPenalty} default, ticks. */
    public static final double PLACE = 20.0;
    /** Baritone public {@code blockBreakAdditionalPenalty} default, ticks. */
    public static final double BREAK_ADDITIONAL = 2.0;
    /** Baritone public {@code jumpPenalty} default, ticks. */
    public static final double JUMP_PENALTY = 2.0;
    /** Baritone public {@code walkOnWaterOnePenalty} default; not applied to swimming. */
    public static final double WATER_WALK_PENALTY = 3.0;
    /** Baritone public {@code costHeuristic} default. */
    public static final double COST_HEURISTIC = 3.563;
    /** Baritone public {@code maxFallHeightNoWater} default. */
    public static final int MAX_FALL_HEIGHT_NO_WATER = 3;
    /** Baritone public {@code maxFallHeightBucket} default; reference only. */
    public static final int MAX_FALL_HEIGHT_BUCKET = 20;
    /** Baritone {@code COST_INF}; finite so additions cannot overflow. */
    public static final double COST_INF = 1_000_000.0;
    /**
     * One-cell parkour edge: two walk steps plus one jump penalty
     * ({@code MovementParkour.costFromJumpDistance(2) + jumpPenalty}).
     */
    public static final double PARKOUR_1 = 2.0 * WALK + JUMP_PENALTY;
    /**
     * Two-cell parkour edge: three walk steps plus one jump penalty
     * ({@code MovementParkour.costFromJumpDistance(3) + jumpPenalty}).
     */
    public static final double PARKOUR_2 = 3.0 * WALK + JUMP_PENALTY;
    /**
     * Three-cell parkour edge: four sprint steps plus one jump penalty
     * ({@code MovementParkour.costFromJumpDistance(4) + jumpPenalty}).
     */
    public static final double PARKOUR_3 = 4.0 * SPRINT + JUMP_PENALTY;
    /**
     * One-cell-gap upward parkour: Baritone uses
     * {@code distance * SPRINT_ONE_BLOCK_COST + jumpPenalty} for the ascend
     * landing ({@code distance} is 2 here).
     */
    public static final double PARKOUR_UP_1 = 2.0 * SPRINT + JUMP_PENALTY;
    /**
     * Two-cell-gap upward parkour ({@code distance} is 3).
     */
    public static final double PARKOUR_UP_2 = 3.0 * SPRINT + JUMP_PENALTY;
    /** Sneak backplace travel component; the full edge adds the placement penalty. */
    public static final double BACKPLACE = SNEAK;

    /** {@code sqrt(2)}, the diagonal/horizontal ratio. */
    public static final double SQRT_2 = Math.sqrt(2.0);

    /** Horizontal heuristic coefficient (Baritone {@code costHeuristic}). */
    public static final double MIN_STEP_COST = COST_HEURISTIC;

    /**
     * Heuristic penalty per vertical block. The straight ascend edge costs at
     * least {@code WALK + JUMP_PENALTY = 6.633} and the heuristic drops
     * {@code 3.563 + 1.0 = 4.563}, leaving a comfortable margin.
     */
    public static final double VERTICAL_HEURISTIC_WEIGHT = 1.0;

    private NavCosts() {}

    /** Returns the octile horizontal distance {@code max + (sqrt(2)-1)*min}. */
    public static double octile(int dx, int dz) {
        int ax = Math.abs(dx);
        int az = Math.abs(dz);
        int diagonal = Math.min(ax, az);
        int straight = Math.max(ax, az);
        return straight + (SQRT_2 - 1.0) * diagonal;
    }

    /** Returns the Baritone pure fall time for a drop of 1 through 4 blocks. */
    public static double fallCost(int blocks) {
        return switch (blocks) {
            case 1 -> FALL_1;
            case 2 -> FALL_2;
            case 3 -> FALL_3;
            case 4 -> FALL_4;
            default -> throw new IllegalArgumentException("fall blocks must be 1..4: " + blocks);
        };
    }

    /**
     * Returns the full descend edge cost before the local diagonal factor:
     * Baritone's {@code WALK_OFF + max(FALL_N, CENTER_AFTER_FALL)}.
     */
    public static double fallEdgeCost(int blocks) {
        return WALK_OFF + Math.max(fallCost(blocks), CENTER_AFTER_FALL);
    }

    /**
     * Returns the cost of a move between two reachable foot cells.
     *
     * <p>For the composite block-operation edges this returns only the travel
     * component: {@link #WALK} for {@link NavMove#MINE},
     * {@link NavMove#MINE_TWO}, {@link NavMove#DOOR} and the level
     * {@link NavMove#PLACE} bridge, {@link #JUMP_UP} for the
     * {@link NavMove#PILLAR} self-scaffold, the ascend edge cost for a
     * one-block {@link NavMove#PLACE} step-up, and {@link #SNEAK} for
     * {@link NavMove#BACKPLACE}. Use {@link #mineCost}, {@link #mineTwoCost},
     * {@link #placeCost}, {@link #pillarCost}, {@link #backplaceCost} and
     * {@link #parkourPlaceCost} for the full edge cost.
     *
     * <p>{@link NavMove#PARKOUR_PLACE} is gap-dependent, so this method throws
     * for it; use {@link #parkourPlaceCost(int, double, double)}.
     *
     * @param move an edge type produced by the movement generator
     * @param diagonal whether the horizontal displacement is diagonal
     */
    public static double moveCost(NavMove move, boolean diagonal) {
        Objects.requireNonNull(move, "move");
        double horizontal = diagonal ? SQRT_2 : 1.0;
        return switch (move) {
            case WALK, MINE, MINE_TWO, PLACE, DOOR -> WALK * horizontal;
            case PILLAR -> JUMP_UP;
            case BACKPLACE -> SNEAK * horizontal;
            case LADDER_UP -> LADDER_UP;
            case LADDER_DOWN -> LADDER_DOWN;
            case SPRINT -> SPRINT * horizontal;
            case JUMP_UP -> Math.max(JUMP_UP, WALK * horizontal) + JUMP_PENALTY;
            case FALL_1, FALL_2, FALL_3, FALL_4 ->
                    fallEdgeCost(move.fallBlocks()) * horizontal;
            case SWIM -> SWIM * horizontal;
            case SWIM_UP -> Math.max(SWIM_UP, SWIM * horizontal) + JUMP_PENALTY;
            case SWIM_DOWN -> SWIM_DOWN * horizontal;
            case PARKOUR_1 -> PARKOUR_1 * horizontal;
            case PARKOUR_2 -> PARKOUR_2 * horizontal;
            case PARKOUR_3 -> PARKOUR_3 * horizontal;
            case PARKOUR_UP_1 -> PARKOUR_UP_1;
            case PARKOUR_UP_2 -> PARKOUR_UP_2;
            case PARKOUR_PLACE -> throw new IllegalArgumentException(
                    "PARKOUR_PLACE is gap-dependent; use parkourPlaceCost");
        };
    }

    /**
     * Baritone {@code MovementParkour.costFromJumpDistance} for landing
     * distances 2, 3 and 4, before {@link #JUMP_PENALTY}.
     *
     * @throws IllegalArgumentException for any other distance
     */
    public static double parkourDistanceCost(int distance) {
        return switch (distance) {
            case 2 -> 2.0 * WALK;
            case 3 -> 3.0 * WALK;
            case 4 -> 4.0 * SPRINT;
            default -> throw new IllegalArgumentException(
                    "parkour landing distance must be 2..4: " + distance);
        };
    }

    /**
     * Full flat parkour edge cost for landing distance 2, 3 or 4:
     * {@code parkourDistanceCost + jumpPenalty}.
     */
    public static double parkourCost(int distance) {
        return parkourDistanceCost(distance) + JUMP_PENALTY;
    }

    /**
     * Full one-block-higher parkour edge cost for landing distance 2 or 3:
     * Baritone's {@code i * SPRINT_ONE_BLOCK_COST + jumpPenalty}.
     */
    public static double parkourAscendCost(int distance) {
        if (distance != 2 && distance != 3) {
            throw new IllegalArgumentException(
                    "ascending parkour landing distance must be 2..3: " + distance);
        }
        return SPRINT * distance + JUMP_PENALTY;
    }

    /**
     * Full sneak backplace edge cost: Baritone's
     * {@code WC * (SNEAK / WALK)} travel plus the fixed placement penalty and
     * any per-cell {@link NavWorld#placeCost} surcharge, each applied once.
     *
     * @param placeSurcharge {@link NavWorld#placeCost} of the placement cell
     * @param fixedPlaceCost {@link NavSettings#placeCost()}
     * @throws IllegalArgumentException if a cost is negative or non-finite
     */
    public static double backplaceCost(double placeSurcharge, double fixedPlaceCost) {
        double surcharge = requireCost(placeSurcharge, "placeSurcharge");
        double fixed = requireCost(fixedPlaceCost, "fixedPlaceCost");
        return SNEAK + surcharge + fixed;
    }

    /**
     * Full flat parkour-place edge cost: Baritone's
     * {@code costFromJumpDistance + costOfPlacingAt + jumpPenalty}. The fixed
     * placement penalty is applied once and any per-cell
     * {@link NavWorld#placeCost} is a pure surcharge.
     *
     * @param distance landing distance, 2 through 4
     * @param placeSurcharge {@link NavWorld#placeCost} of the landing support
     * @param fixedPlaceCost {@link NavSettings#placeCost()}
     * @throws IllegalArgumentException if a cost is negative or non-finite
     */
    public static double parkourPlaceCost(
            int distance, double placeSurcharge, double fixedPlaceCost) {
        double surcharge = requireCost(placeSurcharge, "placeSurcharge");
        double fixed = requireCost(fixedPlaceCost, "fixedPlaceCost");
        return parkourCost(distance) + surcharge + fixed;
    }

    /**
     * Returns the full cost of a cardinal MINE edge.
     *
     * <p>Shape mirrors Baritone 1.21.x {@code MovementTraverse}'s mining
     * branch: the walk cost plus the mining duration of the broken block. The
     * multiplier is applied here exactly once; {@link NavWorld#breakCost} must
     * return the base {@code 1/strVsBlock + 2} value, not a pre-multiplied one.
     *
     * @param breakBase {@link NavWorld#breakCost} of the broken block, in ticks
     * @param breakCostScale {@link NavSettings#breakCostScale()}, a non-negative
     *     multiplier
     * @throws IllegalArgumentException if either value is negative or non-finite
     */
    public static double mineCost(double breakBase, double breakCostScale) {
        double base = requireCost(breakBase, "breakBase");
        double scale = requireCost(breakCostScale, "breakCostScale");
        return base * scale + WALK;
    }

    /**
     * Returns the full cost of a cardinal foot+head MINE_TWO edge.
     *
     * <p>Baritone {@code MovementTraverse} computes
     * {@code WALK_ONE_BLOCK_COST + hardness(foot) + hardness(head)}, where each
     * hardness is {@code getMiningDurationTicks} and therefore already contains
     * the public {@code blockBreakAdditionalPenalty} (2) once per block. Both
     * base values come from {@link NavWorld#breakCost}; the multiplier is
     * applied here exactly once to their sum.
     *
     * @param footBreakBase {@link NavWorld#breakCost} of the destination foot
     * @param headBreakBase {@link NavWorld#breakCost} of the destination head
     * @param breakCostScale {@link NavSettings#breakCostScale()}
     * @throws IllegalArgumentException if a value is negative or non-finite
     */
    public static double mineTwoCost(
            double footBreakBase, double headBreakBase, double breakCostScale) {
        double foot = requireCost(footBreakBase, "footBreakBase");
        double head = requireCost(headBreakBase, "headBreakBase");
        double scale = requireCost(breakCostScale, "breakCostScale");
        return WALK + (foot + head) * scale;
    }

    /**
     * Returns the full cost of a cardinal PLACE edge.
     *
     * <p>The fixed 20-tick penalty is applied here exactly once;
     * {@link NavWorld#placeCost} is a pure extra and must not repeat it. A
     * step-up travel uses the ascend edge cost, including {@link #JUMP_PENALTY}.
     *
     * @param placeSurcharge {@link NavWorld#placeCost} of the placement cell,
     *     usually {@code 0.0}
     * @param fixedPlaceCost {@link NavSettings#placeCost()}, the fixed 20-tick
     *     penalty
     * @param travel {@link NavMove#WALK} for a level bridge or
     *     {@link NavMove#JUMP_UP} for a one-block step-up
     * @throws IllegalArgumentException if a cost is negative or non-finite
     */
    public static double placeCost(
            double placeSurcharge, double fixedPlaceCost, NavMove travel) {
        Objects.requireNonNull(travel, "travel");
        double surcharge = requireCost(placeSurcharge, "placeSurcharge");
        double fixed = requireCost(fixedPlaceCost, "fixedPlaceCost");
        return surcharge + fixed + moveCost(travel, false);
    }

    /**
     * Returns the full cost of a vertical {@link NavMove#PILLAR} self-scaffold.
     *
     * <p>Mirrors the non-ladder branch of Baritone 1.21.4
     * {@code MovementPillar.cost}:
     * {@code JUMP_ONE_BLOCK_COST + placeCost + jumpPenalty + hardness(head)}.
     * {@code placeCost} is the fixed public {@code blockPlacementPenalty}
     * ({@link NavSettings#placeCost()}) plus any per-cell
     * {@link NavWorld#placeCost} surcharge, each applied once; the head mining
     * duration already contains {@code blockBreakAdditionalPenalty} and is
     * multiplied by {@link NavSettings#breakCostScale()} exactly once. The jump
     * component is the raw {@link #JUMP_UP} (3.163) plus one
     * {@link #JUMP_PENALTY}, not the ascend edge's
     * {@code max(JUMP, WALK) + jumpPenalty}.
     *
     * @param placeSurcharge {@link NavWorld#placeCost} of the player's own foot
     *     cell, usually {@code 0.0}
     * @param fixedPlaceCost {@link NavSettings#placeCost()}
     * @param headBreakBase {@link NavWorld#breakCost} of the destination head
     *     when it must be mined; {@code 0.0} when the head is already clear
     * @param breakCostScale {@link NavSettings#breakCostScale()}
     * @throws IllegalArgumentException if a value is negative or non-finite
     */
    public static double pillarCost(
            double placeSurcharge,
            double fixedPlaceCost,
            double headBreakBase,
            double breakCostScale) {
        double surcharge = requireCost(placeSurcharge, "placeSurcharge");
        double fixed = requireCost(fixedPlaceCost, "fixedPlaceCost");
        double head = requireCost(headBreakBase, "headBreakBase");
        double scale = requireCost(breakCostScale, "breakCostScale");
        return JUMP_UP + JUMP_PENALTY + surcharge + fixed + head * scale;
    }

    /** Returns the cost of a fall of the given height. */
    public static double moveCost(int fallBlocks, boolean diagonal) {
        return moveCost(NavMove.fall(fallBlocks), diagonal);
    }

    private static double requireCost(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(name + " must be finite and >= 0: " + value);
        }
        return value;
    }

    /**
     * Returns an admissible, consistent lower bound on the cost from a foot cell
     * to a target foot cell.
     *
     * @param dx target X minus node X
     * @param dy target Y minus node Y
     * @param dz target Z minus node Z
     */
    public static double heuristic(int dx, int dy, int dz) {
        double horizontal = MIN_STEP_COST * octile(dx, dz);
        double vertical = VERTICAL_HEURISTIC_WEIGHT * Math.abs(dy);
        return horizontal + vertical;
    }
}
