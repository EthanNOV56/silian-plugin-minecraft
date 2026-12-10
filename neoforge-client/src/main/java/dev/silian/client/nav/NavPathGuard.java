package dev.silian.client.nav;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Baritone {@code PathExecutor} style per-tick guards for a dense
 * {@link NavPath}.
 *
 * <p>This is the pure part of Baritone's path executor that does not need
 * Minecraft input or camera access. {@link NavPathFollower} calls
 * {@link #tick(NavPlayer, int)} once per tick before it emits movement; a
 * non-null result puts the follower into the ordinary {@code needsReplan} state
 * with that reason. The class never moves the player, mutates the world or
 * replans.
 *
 * <h2>Guards</h2>
 * <ul>
 *   <li><b>distance from path</b>: the minimum 3D distance from the player to
 *       any path node centre. More than {@link #MAX_MAX_DIST} (3) cancels
 *       immediately; more than {@link #MAX_DIST_FROM_PATH} (2) for more than
 *       {@link #MAX_TICKS_AWAY} (200) consecutive ticks also cancels. This
 *       mirrors Baritone's {@code possiblyOffPath}/closest-path-position
 *       checks. It is stricter than the follower's legacy 6.0 waypoint
 *       tolerance and is only installed by the v2 engine;
 *   <li><b>movement timeout</b>: one action may take its original planned cost
 *       plus {@link #MOVEMENT_TIMEOUT_TICKS} (100) ticks. The original cost is
 *       snapshotted when the waypoint becomes current, so mining time that
 *       decreases during the action does not shorten the budget;</li>
 *   <li><b>cost verification</b>: when a new waypoint becomes current, the
 *       edge is recalculated against the available {@link NavWorld}. A result
 *       at or above {@link NavCosts#COST_INF} cancels immediately. A live cost
 *       more than {@link #MAX_COST_INCREASE} (10) above the originally planned
 *       edge cost also cancels. The next
 *       {@link #COST_VERIFICATION_LOOKAHEAD} (5) edges are checked for
 *       {@code COST_INF} only, matching Baritone's
 *       {@code costVerificationLookahead}/{@code maxCostIncrease};</li>
 *   <li><b>block-operation rescan</b>: every tick the guard recomputes the
 *       {@code toBreak}/{@code toPlace}/{@code toOpen} cells of the movements
 *       in {@code pathPosition +/- 10}. If any set changed, it flags
 *       {@link #blockScanChanged()} and recomputes the remaining route sets,
 *       matching Baritone's {@code recalcBP} path. Local movement types expose
 *       only block-operation cells (MINE/MINE_TWO break cells,
 *       PLACE/PILLAR/BACKPLACE/PARKOUR_PLACE placement cells and DOOR lower
 *       cells), which are exactly the block operations the executor applies.
 *       A placement already present or a door already open is no longer
 *       pending.</li>
 * </ul>
 *
 * <h2>World source</h2>
 * <p>The guard accepts an optional {@link NavWorldProvider}. With no provider
 * (or a provider returning {@code null}) only the distance and timeout guards
 * run; cost verification and block rescanning are skipped rather than
 * fabricated. The v2 engine supplies the planning snapshot for ordinary routes
 * and a fresh live provider for routes containing block operations. A live
 * {@code PathExecutor} that reads block state lazily would be preferable to a
 * per-tick snapshot; that adapter seam does not exist in this core yet and is
 * documented as a performance risk, not as verified real-machine behavior.
 *
 * <p>Instances are mutable and not thread-safe; use one per follower and tick
 * both from the same client thread.
 */
public final class NavPathGuard {

    /** Baritone {@code MAX_DIST_FROM_PATH}: tolerated distance from the route. */
    public static final double MAX_DIST_FROM_PATH = 2.0;
    /** Baritone {@code MAX_MAX_DIST_FROM_PATH}: immediate-cancel distance. */
    public static final double MAX_MAX_DIST = 3.0;
    /** Baritone {@code MAX_TICKS_AWAY}: tolerated ticks beyond the near limit. */
    public static final int MAX_TICKS_AWAY = 200;
    /** Baritone {@code movementTimeoutTicks}: extra ticks above one action cost. */
    public static final int MOVEMENT_TIMEOUT_TICKS = 100;
    /** Baritone {@code costVerificationLookahead}: future edges checked for INF. */
    public static final int COST_VERIFICATION_LOOKAHEAD = 5;
    /** Baritone {@code maxCostIncrease}: tolerated live cost increase, ticks. */
    public static final double MAX_COST_INCREASE = 10.0;
    /** Baritone {@code recalcBP} window: {@code pathPosition +/- 10}. */
    public static final int BLOCK_RESCAN_RADIUS = 10;
    /** Baritone {@code planningTickLookahead}: documented, not yet wired. */
    public static final int PLANNING_TICK_LOOKAHEAD = 150;

    /** Replan reason: the player left the route corridor. */
    public static final String REASON_OFF_PATH = NavPathFollower.REASON_OFF_PATH;
    /** Replan reason: one action exceeded its cost plus the timeout margin. */
    public static final String REASON_MOVEMENT_TIMEOUT = "movement_timeout";
    /** Replan reason: a current or future edge became impossible. */
    public static final String REASON_COST_INF = "cost_inf";
    /** Replan reason: the live current edge cost rose above the allowed delta. */
    public static final String REASON_COST_INCREASE = "cost_increase";

    private static final double EPSILON = 1.0e-9;

    private final NavPath path;
    private final NavSettings settings;
    private final NavWorldProvider worldProvider;

    private final Set<Long> toBreak = new LinkedHashSet<>();
    private final Set<Long> toPlace = new LinkedHashSet<>();
    private final Set<Long> toOpen = new LinkedHashSet<>();
    private final Map<Integer, Set<Long>> breakByIndex = new HashMap<>();
    private final Map<Integer, Set<Long>> placeByIndex = new HashMap<>();
    private final Map<Integer, Set<Long>> openByIndex = new HashMap<>();
    private int lastIndex = -1;
    private int ticksOnCurrent;
    private int ticksAway;
    private double originalCost;
    private String failureReason;
    private boolean blockScanChanged;
    private boolean blockScanInitialized;
    private int blockScanChanges;

    /** Creates a guard with only the distance and timeout checks. */
    public NavPathGuard(NavPath path, NavSettings settings) {
        this(path, settings, null);
    }

    /**
     * Creates a guard with optional world-backed cost/block verification.
     *
     * @param worldProvider live or planning world source; {@code null} disables
     *     cost verification and block rescanning
     */
    public NavPathGuard(NavPath path, NavSettings settings, NavWorldProvider worldProvider) {
        this.path = Objects.requireNonNull(path, "path");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.worldProvider = worldProvider;
    }

    /**
     * Advances one tick and returns a replan reason, or {@code null} when the
     * route is still acceptable. Repeated calls after a failure return the same
     * reason.
     *
     * @param player read-only player snapshot
     * @param nodeIndex current target waypoint index
     */
    public String tick(NavPlayer player, int nodeIndex) {
        return tick(player, nodeIndex, false);
    }

    /**
     * Advances one tick with knowledge that the current waypoint's block
     * operation(s) have already been applied.
     *
     * <p>After a successful MINE/MINE_TWO the target cell(s) are air, so
     * recalculating the just-completed mining edge would report
     * {@code COST_INF}. Baritone advances
     * the movement before checking the next one; the follower passes
     * {@code completedCurrent=true} for exactly that case. Future lookahead
     * still runs against the post-operation world.
     */
    public String tick(NavPlayer player, int nodeIndex, boolean completedCurrent) {
        Objects.requireNonNull(player, "player");
        if (failureReason != null) {
            return failureReason;
        }
        if (path.isEmpty() || nodeIndex < 0 || nodeIndex >= path.size()) {
            return null;
        }
        NavPathNode target = path.nodes().get(nodeIndex);
        if (nodeIndex != lastIndex) {
            lastIndex = nodeIndex;
            ticksOnCurrent = 0;
            originalCost = Math.max(0.0, target.cost());
            if (checkCosts(nodeIndex, completedCurrent)) {
                return failureReason;
            }
        } else {
            ticksOnCurrent++;
        }

        if (checkDistance(player)) {
            return failureReason;
        }
        if (ticksOnCurrent > originalCost + MOVEMENT_TIMEOUT_TICKS) {
            failureReason = REASON_MOVEMENT_TIMEOUT;
            return failureReason;
        }
        if (worldProvider != null) {
            scanBlockOperations(nodeIndex);
        }
        return failureReason;
    }

    /** True after a guard rejected the route. */
    public boolean failed() {
        return failureReason != null;
    }

    /** Replan reason, or {@code null} while the route is still acceptable. */
    public String reason() {
        return failureReason;
    }

    /** True when any block-operation rescan detected a change. */
    public boolean blockScanChanged() {
        return blockScanChanged;
    }

    /** Number of rescans that detected a toBreak/toPlace change. */
    public int blockScanChanges() {
        return blockScanChanges;
    }

    /** Current {@code toBreak} set as packed {@link NavNode#key} values. */
    public Set<Long> toBreak() {
        return Collections.unmodifiableSet(new HashSet<>(toBreak));
    }

    /** Current {@code toPlace} set as packed {@link NavNode#key} values. */
    public Set<Long> toPlace() {
        return Collections.unmodifiableSet(new HashSet<>(toPlace));
    }

    /** Current closed-door {@code toOpen} set as packed {@link NavNode#key} values. */
    public Set<Long> toOpen() {
        return Collections.unmodifiableSet(new HashSet<>(toOpen));
    }

    private boolean checkDistance(NavPlayer player) {
        double closest = closestDistance(player);
        if (closest > MAX_MAX_DIST + EPSILON) {
            failureReason = REASON_OFF_PATH;
            return true;
        }
        if (closest > MAX_DIST_FROM_PATH + EPSILON) {
            ticksAway++;
            if (ticksAway > MAX_TICKS_AWAY) {
                failureReason = REASON_OFF_PATH;
                return true;
            }
        } else {
            ticksAway = 0;
        }
        return false;
    }

    /**
     * Baritone {@code closestPathPos}: minimum distance from the player to any
     * path node centre. Measuring against all nodes (not only the current
     * waypoint) avoids false off-path reports on a dense route.
     */
    private double closestDistance(NavPlayer player) {
        double best = Double.POSITIVE_INFINITY;
        for (NavPathNode node : path.nodes()) {
            double dx = node.x() + 0.5 - player.x();
            double dy = node.y() + 0.5 - player.y();
            double dz = node.z() + 0.5 - player.z();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance < best) {
                best = distance;
            }
        }
        return best;
    }

    private boolean checkCosts(int nodeIndex, boolean completedCurrent) {
        if (worldProvider == null) {
            return false;
        }
        NavWorld world;
        try {
            world = worldProvider.world();
        } catch (RuntimeException exception) {
            return false;
        }
        if (world == null) {
            return false;
        }
        NavPathNode target = path.nodes().get(nodeIndex);
        NavPathNode origin = nodeIndex == 0 ? null : path.nodes().get(nodeIndex - 1);
        if (origin != null && target.move() != null && !completedCurrent) {
            double current = recalculateCost(world, origin, target);
            if (current >= NavCosts.COST_INF) {
                failureReason = REASON_COST_INF;
                return true;
            }
            if (current - originalCost > MAX_COST_INCREASE + EPSILON) {
                failureReason = REASON_COST_INCREASE;
                return true;
            }
        }
        for (int offset = 1;
                offset < COST_VERIFICATION_LOOKAHEAD && nodeIndex + offset < path.size() - 1;
                offset++) {
            NavPathNode futureOrigin = path.nodes().get(nodeIndex + offset - 1);
            NavPathNode futureTarget = path.nodes().get(nodeIndex + offset);
            if (futureOrigin.move() != null && futureOrigin.move().isBlockOperation()) {
                // The single A* snapshot still has the mined cell(s) solid or
                // the placement cell empty; an edge leaving an unexecuted block
                // operation cannot be validated against it. The block executor
                // revalidates the remainder after the operation instead.
                break;
            }
            if (futureTarget.move() == null) {
                continue;
            }
            if (recalculateCost(world, futureOrigin, futureTarget) >= NavCosts.COST_INF) {
                failureReason = REASON_COST_INF;
                return true;
            }
        }
        return false;
    }

    /**
     * Recomputes the exact edge cost from the current world and movement
     * policy. Returns {@link NavCosts#COST_INF} when the edge is no longer
     * generated or a block operation's preflight fails.
     */
    private double recalculateCost(NavWorld world, NavPathNode origin, NavPathNode target) {
        NavMove move = target.move();
        if (move == null) {
            return NavCosts.COST_INF;
        }
        try {
            if (move.isBlockOperation()) {
                NavPathRevalidator.Check check =
                        NavPathRevalidator.checkBlockOp(world, settings, origin, target);
                if (!check.ok) {
                    return NavCosts.COST_INF;
                }
                return blockOperationCost(world, move, origin, target, check);
            }
            boolean[] found = {false};
            double[] cost = {NavCosts.COST_INF};
            NavMoveGenerator generator = new NavMoveGenerator(world, settings);
            generator.generate(
                    new NavNode(origin.x(), origin.y(), origin.z()),
                    (x, y, z, generatedMove, generatedCost) -> {
                        if (!found[0]
                                && x == target.x() && y == target.y() && z == target.z()
                                && movementMatches(move, generatedMove)) {
                            found[0] = true;
                            cost[0] = generatedCost;
                        }
                    });
            return found[0] ? cost[0] : NavCosts.COST_INF;
        } catch (RuntimeException exception) {
            return NavCosts.COST_INF;
        }
    }

    private double blockOperationCost(
            NavWorld world,
            NavMove move,
            NavPathNode origin,
            NavPathNode target,
            NavPathRevalidator.Check check) {
        NavBlockCell first = check.targets.get(0);
        if (move.isMineTwo()) {
            double foot = 0.0;
            double head = 0.0;
            for (NavBlockCell cell : check.targets) {
                double base = world.breakCost(cell.x(), cell.y(), cell.z());
                if (cell.y() == target.y()) {
                    foot = base;
                } else {
                    head = base;
                }
            }
            return NavCosts.mineTwoCost(foot, head, settings.breakCostScale());
        }
        if (move.isMine()) {
            return NavCosts.mineCost(
                    world.breakCost(first.x(), first.y(), first.z()),
                    settings.breakCostScale());
        }
        if (move.isDoor()) {
            return NavCosts.WALK;
        }
        if (move.isBackplace()) {
            return NavCosts.backplaceCost(
                    world.placeCost(first.x(), first.y(), first.z()),
                    settings.placeCost());
        }
        if (move.isParkourPlace()) {
            int distance = Math.abs(target.x() - origin.x())
                    + Math.abs(target.z() - origin.z());
            return NavCosts.parkourPlaceCost(
                    distance,
                    world.placeCost(first.x(), first.y(), first.z()),
                    settings.placeCost());
        }
        if (move.isPillar()) {
            NavBlockCell placement = check.targets.get(check.targets.size() - 1);
            double headBase = 0.0;
            for (int index = 0; index < check.targets.size() - 1; index++) {
                NavBlockCell head = check.targets.get(index);
                headBase += world.breakCost(head.x(), head.y(), head.z());
            }
            return NavCosts.pillarCost(
                    world.placeCost(placement.x(), placement.y(), placement.z()),
                    settings.placeCost(),
                    headBase,
                    settings.breakCostScale());
        }
        NavMove travel = target.y() > origin.y() ? NavMove.JUMP_UP : NavMove.WALK;
        return NavCosts.placeCost(
                world.placeCost(first.x(), first.y(), first.z()),
                settings.placeCost(),
                travel);
    }

    private static boolean movementMatches(NavMove expected, NavMove actual) {
        if (expected == actual) {
            return true;
        }
        return (expected == NavMove.WALK || expected == NavMove.SPRINT)
                && (actual == NavMove.WALK || actual == NavMove.SPRINT);
    }

    /**
     * Baritone {@code recalcBP}: recompute the movement block sets in the
     * current +/-10 window and, if they changed, recompute the remaining route.
     */
    private void scanBlockOperations(int nodeIndex) {
        NavWorld world;
        try {
            world = worldProvider.world();
        } catch (RuntimeException exception) {
            return;
        }
        if (world == null) {
            return;
        }
        int from = Math.max(0, nodeIndex - BLOCK_RESCAN_RADIUS);
        int to = Math.min(path.size(), nodeIndex + BLOCK_RESCAN_RADIUS);
        boolean changed = !blockScanInitialized;
        for (int index = from; index < to; index++) {
            Set<Long> newBreak = new HashSet<>();
            Set<Long> newPlace = new HashSet<>();
            Set<Long> newOpen = new HashSet<>();
            collectBlockCells(world, index, newBreak, newPlace, newOpen);
            if (!newBreak.equals(breakByIndex.get(index))
                    || !newPlace.equals(placeByIndex.get(index))
                    || !newOpen.equals(openByIndex.get(index))) {
                changed = true;
                breakByIndex.put(index, newBreak);
                placeByIndex.put(index, newPlace);
                openByIndex.put(index, newOpen);
            }
        }
        if (!changed) {
            return;
        }
        blockScanInitialized = true;
        blockScanChanged = true;
        blockScanChanges++;
        toBreak.clear();
        toPlace.clear();
        toOpen.clear();
        for (int index = nodeIndex; index < path.size(); index++) {
            collectBlockCells(world, index, toBreak, toPlace, toOpen);
        }
    }

    private void collectBlockCells(
            NavWorld world, int index, Set<Long> breaks, Set<Long> places, Set<Long> opens) {
        NavPathNode node = path.nodes().get(index);
        NavMove move = node.move();
        if (move == null) {
            return;
        }
        try {
            if (move.isMine()) {
                int x = node.x();
                int y = node.y();
                int z = node.z();
                if (move.isMineTwo()) {
                    if (world.isLoaded(x, y, z)
                            && !world.kindAt(x, y, z).isPassable()) {
                        breaks.add(NavNode.key(x, y, z));
                    }
                    if (world.isLoaded(x, y + 1, z)
                            && !world.kindAt(x, y + 1, z).isPassable()) {
                        breaks.add(NavNode.key(x, y + 1, z));
                    }
                } else {
                    int mineY = !world.kindAt(x, y, z).isPassable() ? y : y + 1;
                    breaks.add(NavNode.key(x, mineY, z));
                }
            } else if (move.isDoor()) {
                if (world.isLoaded(node.x(), node.y(), node.z())
                        && world.isClosedDoor(node.x(), node.y(), node.z())) {
                    opens.add(NavNode.key(node.x(), node.y(), node.z()));
                }
            } else if (move.isPlace()) {
                int placeY = node.y() - 1;
                if (world.isLoaded(node.x(), placeY, node.z())
                        && world.kindAt(node.x(), placeY, node.z()) == NavBlockKind.PASSABLE) {
                    places.add(NavNode.key(node.x(), placeY, node.z()));
                }
                if (move.isPillar()
                        && world.isLoaded(node.x(), node.y() + 1, node.z())
                        && !world.kindAt(node.x(), node.y() + 1, node.z()).isPassable()) {
                    breaks.add(NavNode.key(node.x(), node.y() + 1, node.z()));
                }
            }
        } catch (RuntimeException ignored) {
            // A malformed world view must not escape the per-tick guard.
        }
    }
}
