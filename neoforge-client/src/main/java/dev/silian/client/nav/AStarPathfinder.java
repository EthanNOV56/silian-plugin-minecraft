package dev.silian.client.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Bounded A* over the foot-node graph, ported from Baritone 1.21.4
 * {@code AStarPathFinder}/{@code AbstractNodeCostSearch}.
 *
 * <p>The graph is the M1 land graph by default; swimming and parkour edges are
 * added only when {@link NavSettings#allowWater()} /
 * {@link NavSettings#allowParkour()} are enabled, and block-operation edges only
 * when {@link NavSettings#allowBreak()} / {@link NavSettings#allowPlace()} are
 * enabled. A start or exact goal may be a dry standing cell or, when swimming is
 * enabled, a valid water node. The seven-argument overload additionally accepts
 * a {@link NavStanding#isSupportedStartCell} start (slab/stairs/carpet/3x3 edge
 * support); that tolerance is start-only and never applies to a goal or an
 * intermediate node. A MINE/MINE_TWO waypoint is standable only after its one
 * or two obstacles are removed and is therefore not a valid exact goal in the
 * live snapshot; it is also never accepted as a terminal by a region/inverted
 * goal. A PLACE or PILLAR destination is accepted as an exact goal when
 * {@link NavSettings#allowPlace()} is enabled and the shared placement rule
 * holds; a region goal may still end on such a node, so the executor must
 * execute and revalidate it. The executor is expected to target the cell beyond
 * a mining edge.
 *
 * <p><b>Single-snapshot contract.</b> The search reads one immutable
 * {@link NavWorld} for every expansion. A route with block operations is
 * only a plan: later edges and the final goal may rely on a wall that an earlier
 * MINE would have removed or on a face that a PLACE/removal changes. A* does not
 * model cumulative world deltas. The executor must revalidate the next edge and
 * the goal after each block operation and replan on failure; see
 * {@link NavPath#requiresExecutorRevalidation()}.
 *
 * <h2>Baritone best-so-far</h2>
 * <p>The search keeps seven best candidates, one per Baritone cost coefficient
 * {@code {1.5, 2, 2.5, 3, 4, 5, 10}}. For coefficient {@code c}, the tracked
 * metric is {@code heuristic + cost / c}; a candidate is replaced only when the
 * improvement exceeds {@link #MIN_IMPROVEMENT} (0.01), so floating-point noise
 * does not cause needless updates. When the primary/failure budget expires or
 * the open set is exhausted without reaching the goal, the best candidate whose
 * straight-line distance from the start exceeds {@link #MIN_DIST_PATH} (5
 * blocks) is returned as a {@link NavStatus#SEGMENT}. This is Baritone's
 * {@code SUCCESS_SEGMENT} semantics: the path is legal and useful, but its end
 * is not a goal. A candidate closer than five blocks is not returned because a
 * short non-goal path is not worth following.
 *
 * <h2>Budgets</h2>
 * <p>{@link NavSettings#timeoutMs()} is the primary budget (Baritone
 * {@code primaryTimeoutMS}, default 500 ms). {@link
 * NavSettings#failureTimeoutMs()} is the failure budget (Baritone
 * {@code failureTimeoutMS}, default 2000 ms). While no best candidate more than
 * five blocks from the start exists ({@code failing}), the search may run to the
 * failure deadline; once such a candidate exists it stops at the primary
 * deadline. Both are checked every 64 expansions, together with the thread
 * interrupt flag. {@link NavSettings#maxNodes()} remains a local safety cap in
 * addition to the Baritone-style time budgets: exhausting it returns
 * {@link NavStatus#MAX_NODES}, not a segment, so a caller that needs a hard
 * memory bound is never handed an unexpectedly long safety-limited route.
 *
 * <h2>Search structure</h2>
 * <ul>
 *   <li>an open {@link BinaryHeapOpenSet} with decrease-key;</li>
 *   <li>a {@code HashMap<Long, NavNode>} keyed by packed foot coordinates, so
 *       every coordinate has exactly one node that can be improved in place;</li>
 *   <li>no permanent closed set. A node that was already popped can be improved
 *       and re-inserted when a cheaper route appears (reopening), which keeps the
 *       search correct if a caller supplies an inconsistent heuristic. A reopen
 *       requires an improvement above {@link #MIN_IMPROVEMENT}, matching
 *       Baritone's repropagation threshold.</li>
 * </ul>
 *
 * <p>Every generated edge must have a finite, positive cost below
 * {@link NavCosts#COST_INF}. A cost at or above {@code COST_INF} is treated as
 * "not traversable"; zero, negative, NaN or infinite costs indicate a broken
 * generator and throw {@link IllegalStateException}, matching Baritone's
 * {@code calculate0} guard.
 *
 * <p>The path is reconstructed and checked against {@link NavSettings#maxPath()}
 * only after a goal or segment is selected, so an over-long optimal route reports
 * {@link NavStatus#PATH_TOO_LONG}.
 *
 * <p>Instances are not thread-safe; use one instance per concurrent search (or
 * create a fresh instance) because the reopen/best diagnostics are stored on the
 * instance for tests and diagnostics.
 */
public final class AStarPathfinder {

    /** Baritone timeout checkpoint interval: every 64 expanded nodes. */
    static final int TIMEOUT_CHECK_INTERVAL = 64;
    /** Baritone's seven cost coefficients for best-so-far candidates. */
    static final double[] COEFFICIENTS = {1.5, 2, 2.5, 3, 4, 5, 10};
    /** Baritone's minimum float-noise improvement for best/reopen updates. */
    static final double MIN_IMPROVEMENT = 0.01;
    /** Baritone's minimum useful distance from the start for a segment. */
    static final double MIN_DIST_PATH = 5.0;

    private static final double EPSILON = 1.0e-9;
    private static final double[] INVERSE_COEFFICIENTS = new double[COEFFICIENTS.length];

    static {
        for (int i = 0; i < COEFFICIENTS.length; i++) {
            INVERSE_COEFFICIENTS[i] = 1.0 / COEFFICIENTS[i];
        }
    }

    private final LongSupplier clock;
    private int lastReopenCount;
    private int lastBestSoFarUpdates;
    private int lastBestSoFarCandidates;
    private double lastBestSoFarDistance;

    /** Creates a pathfinder using the system millisecond clock. */
    public AStarPathfinder() {
        this(System::currentTimeMillis);
    }

    /** Creates a pathfinder with an injectable millisecond clock for tests. */
    AStarPathfinder(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Searches with {@link NavSettings#defaults()}. */
    public NavResult find(NavWorld world, int startX, int startY, int startZ, NavGoal goal) {
        return find(world, startX, startY, startZ, goal, NavSettings.defaults(), false);
    }

    /** Runs one bounded search with the strict navigable-start rule. */
    public NavResult find(
            NavWorld world,
            int startX,
            int startY,
            int startZ,
            NavGoal goal,
            NavSettings settings) {
        return find(world, startX, startY, startZ, goal, settings, false);
    }

    /**
     * Runs one bounded search.
     *
     * @param allowSupportedStart when true, the start may also be a
     *     {@link NavStanding#isSupportedStartCell} cell (slab/stairs/carpet or
     *     3x3 edge support). Only the initial node is relaxed; every subsequent
     *     waypoint still requires the ordinary standable/water rule. The live
     *     adapter must gate this on the real partial-block classification, since
     *     the coarse world maps an embedded full block to the same {@code SOLID}.
     */
    public NavResult find(
            NavWorld world,
            int startX,
            int startY,
            int startZ,
            NavGoal goal,
            NavSettings settings,
            boolean allowSupportedStart) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(goal, "goal");
        Objects.requireNonNull(settings, "settings");
        lastReopenCount = 0;
        lastBestSoFarUpdates = 0;
        lastBestSoFarCandidates = 0;
        lastBestSoFarDistance = 0.0;

        boolean supportedStart = allowSupportedStart
                && NavStanding.isSupportedStartCell(world, startX, startY, startZ, settings);
        if (!NavNode.isRepresentable(startX, startY, startZ)
                || (!NavStanding.isNavigableCell(world, startX, startY, startZ, settings)
                    && !supportedStart)) {
            return NavResult.failure(NavStatus.INVALID_START, 0, elapsedSince(clock.getAsLong()));
        }
        if (!goal.isValidTarget(world, settings)) {
            return NavResult.failure(NavStatus.INVALID_GOAL, 0, elapsedSince(clock.getAsLong()));
        }

        long startedAt = clock.getAsLong();
        NavNode start = new NavNode(startX, startY, startZ);
        start.g = 0.0;
        double startHeuristic = goal.heuristic(start);
        start.f = startHeuristic;
        Map<Long, NavNode> nodes = new HashMap<>();
        nodes.put(start.key(), start);
        BinaryHeapOpenSet open = new BinaryHeapOpenSet();
        open.addOrDecrease(start);
        NavMoveGenerator generator = new NavMoveGenerator(world, settings);

        NavNode[] bestSoFar = new NavNode[COEFFICIENTS.length];
        double[] bestHeuristicSoFar = new double[COEFFICIENTS.length];
        for (int i = 0; i < bestSoFar.length; i++) {
            bestSoFar[i] = start;
            bestHeuristicSoFar[i] = startHeuristic;
        }
        boolean failing = true;

        int expanded = 0;
        boolean budgetExhausted = false;
        boolean interrupted = false;
        while (!open.isEmpty()) {
            if (expanded >= settings.maxNodes()) {
                return NavResult.failure(NavStatus.MAX_NODES, expanded, elapsedSince(startedAt));
            }
            NavNode current = open.poll();
            expanded++;
            if ((expanded & (TIMEOUT_CHECK_INTERVAL - 1)) == 0) {
                interrupted = Thread.interrupted();
                long now = clock.getAsLong();
                if (interrupted
                        || budgetExpired(now, startedAt, settings.timeoutMs(),
                                settings.failureTimeoutMs(), failing)) {
                    budgetExhausted = true;
                    break;
                }
            }
            if (isTerminalGoal(goal, current)) {
                NavPath path = reconstruct(current, settings);
                if (path.size() > settings.maxPath()) {
                    return NavResult.failure(
                            NavStatus.PATH_TOO_LONG, expanded, elapsedSince(startedAt));
                }
                return NavResult.found(path, expanded, elapsedSince(startedAt));
            }
            generator.generate(current, (x, y, z, move, cost) -> {
                if (!acceptableActionCost(cost)) {
                    return;
                }
                relax(nodes, open, goal, current, x, y, z, move, cost, bestSoFar,
                        bestHeuristicSoFar);
            });
            lastBestSoFarCandidates = Math.max(
                    lastBestSoFarCandidates, populatedBestCandidates(bestSoFar));
            if (failing) {
                for (NavNode candidate : bestSoFar) {
                    if (distanceSquared(candidate, startX, startY, startZ)
                            > MIN_DIST_PATH * MIN_DIST_PATH) {
                        failing = false;
                        break;
                    }
                }
            }
        }

        if (interrupted) {
            return bestSegmentOrFailure(
                    bestSoFar, startX, startY, startZ, goal, settings, expanded, startedAt,
                    NavStatus.TIMEOUT);
        }
        if (budgetExhausted) {
            return bestSegmentOrFailure(
                    bestSoFar, startX, startY, startZ, goal, settings, expanded, startedAt,
                    NavStatus.TIMEOUT);
        }
        return bestSegmentOrFailure(
                bestSoFar, startX, startY, startZ, goal, settings, expanded, startedAt,
                NavStatus.NO_PATH);
    }

    /**
     * Number of times the current/most recent search improved a node that had
     * already been popped. Package-visible so tests can verify re-opening
     * without exposing search internals in the public API.
     */
    int lastReopenCount() {
        return lastReopenCount;
    }

    /** Number of best-so-far candidate improvements in the last search. */
    int lastBestSoFarUpdates() {
        return lastBestSoFarUpdates;
    }

    /** Number of the seven best-so-far slots that reached a non-start node. */
    int lastBestSoFarCandidates() {
        return lastBestSoFarCandidates;
    }

    /**
     * Validates one generated action cost. Baritone rejects non-finite and
     * non-positive costs as broken movements, while a cost at or above
     * {@link NavCosts#COST_INF} simply means "not traversable" and is skipped.
     *
     * @return true when the edge is traversable
     * @throws IllegalStateException for zero, negative, NaN or infinite costs
     */
    static boolean acceptableActionCost(double cost) {
        if (!Double.isFinite(cost) || cost <= 0.0) {
            throw new IllegalStateException("implausible action cost: " + cost);
        }
        return cost < NavCosts.COST_INF;
    }

    /** Distance of the selected/current best candidate from the start. */
    double lastBestSoFarDistance() {
        return lastBestSoFarDistance;
    }

    private void relax(
            Map<Long, NavNode> nodes,
            BinaryHeapOpenSet open,
            NavGoal goal,
            NavNode current,
            int x,
            int y,
            int z,
            NavMove move,
            double cost,
            NavNode[] bestSoFar,
            double[] bestHeuristicSoFar) {
        if (!NavNode.isRepresentable(x, y, z)) {
            return;
        }
        long key = NavNode.key(x, y, z);
        NavNode next = nodes.get(key);
        double tentativeG = current.g + cost;
        if (next == null) {
            next = new NavNode(x, y, z);
            next.g = tentativeG;
            next.prev = current;
            next.move = move;
            next.f = tentativeG + goal.heuristic(next);
            nodes.put(key, next);
            open.addOrDecrease(next);
            updateBestSoFar(next, goal, bestSoFar, bestHeuristicSoFar);
            return;
        }
        if (next.g - tentativeG <= MIN_IMPROVEMENT) {
            return;
        }
        boolean wasPopped = next.heapIndex < 0;
        next.g = tentativeG;
        next.prev = current;
        next.move = move;
        next.f = tentativeG + goal.heuristic(next);
        if (wasPopped) {
            lastReopenCount++;
        }
        open.addOrDecrease(next);
        updateBestSoFar(next, goal, bestSoFar, bestHeuristicSoFar);
    }

    /**
     * Baritone best-so-far maintenance. The metric is
     * {@code heuristic + cost / coefficient}; an update must beat the current
     * metric by more than {@link #MIN_IMPROVEMENT}.
     */
    private void updateBestSoFar(
            NavNode node,
            NavGoal goal,
            NavNode[] bestSoFar,
            double[] bestHeuristicSoFar) {
        double heuristicToGoal = goal.heuristic(node);
        for (int i = 0; i < COEFFICIENTS.length; i++) {
            double metric = heuristicToGoal + node.g * INVERSE_COEFFICIENTS[i];
            if (bestHeuristicSoFar[i] - metric > MIN_IMPROVEMENT) {
                bestHeuristicSoFar[i] = metric;
                bestSoFar[i] = node;
                lastBestSoFarUpdates++;
            }
        }
    }

    /**
     * Returns the first best-so-far candidate farther than five blocks from the
     * start as a {@link NavStatus#SEGMENT}, otherwise the given failure.
     * Baritone deliberately does not return a candidate closer than five blocks:
     * such a route would not be worth following.
     */
    private NavResult bestSegmentOrFailure(
            NavNode[] bestSoFar,
            int startX,
            int startY,
            int startZ,
            NavGoal goal,
            NavSettings settings,
            int expanded,
            long startedAt,
            NavStatus failureStatus) {
        for (int i = 0; i < COEFFICIENTS.length; i++) {
            NavNode candidate = bestSoFar[i];
            if (candidate == null || candidate.prev == null) {
                continue;
            }
            double distanceSquared = distanceSquared(candidate, startX, startY, startZ);
            if (distanceSquared <= MIN_DIST_PATH * MIN_DIST_PATH) {
                continue;
            }
            lastBestSoFarDistance = Math.sqrt(distanceSquared);
            NavPath path = reconstruct(candidate, settings);
            if (path.size() > settings.maxPath()) {
                return NavResult.failure(
                        NavStatus.PATH_TOO_LONG, expanded, elapsedSince(startedAt));
            }
            // The candidate may already satisfy the goal even though the search
            // did not stop there (for example a goal with a zero heuristic).
            if (goal.isGoal(candidate)) {
                return NavResult.found(path, expanded, elapsedSince(startedAt));
            }
            return NavResult.segment(path, expanded, elapsedSince(startedAt));
        }
        return NavResult.failure(failureStatus, expanded, elapsedSince(startedAt));
    }

    /**
     * A MINE/MINE_TWO node is inside the still-solid planning snapshot and must
     * not terminate a route, even when a broad region or inverted predicate
     * would otherwise accept it. PLACE and PILLAR destinations are standable
     * after the planned placement and remain eligible; the executor must execute
     * and revalidate them.
     */
    private static boolean isTerminalGoal(NavGoal goal, NavNode node) {
        if (node.move != null && node.move.isMine()) {
            return false;
        }
        return goal.isGoal(node);
    }

    private static NavPath reconstruct(NavNode goal, NavSettings settings) {
        ArrayList<NavPathNode> reversed = new ArrayList<>();
        NavNode node = goal;
        long guard = 0L;
        while (node != null) {
            double edgeCost = node.prev == null ? 0.0 : node.g - node.prev.g;
            reversed.add(new NavPathNode(
                    node.x, node.y, node.z, node.move, Math.max(0.0, edgeCost)));
            if (node.prev == null) {
                break;
            }
            node = node.prev;
            guard++;
            if (guard > (long) settings.maxNodes() + 1L) {
                throw new IllegalStateException("predecessor chain does not terminate");
            }
        }
        Collections.reverse(reversed);
        return new NavPath(reversed);
    }

    /**
     * Baritone budget decision: while no best candidate farther than five
     * blocks exists ({@code failing}), the search may run to the failure
     * deadline; once one exists it stops at the primary deadline. A primary
     * timeout of zero disables both budgets.
     */
    static boolean budgetExpired(
            long now, long startedAt, long primaryTimeoutMs, long failureTimeoutMs,
            boolean failing) {
        if (primaryTimeoutMs <= 0) {
            return false;
        }
        long primaryDeadline = startedAt + primaryTimeoutMs;
        long failureDeadline = startedAt + Math.max(primaryTimeoutMs, failureTimeoutMs);
        return now - failureDeadline >= 0 || (!failing && now - primaryDeadline >= 0);
    }

    private static int populatedBestCandidates(NavNode[] bestSoFar) {
        int populated = 0;
        for (NavNode candidate : bestSoFar) {
            if (candidate != null && candidate.prev != null) {
                populated++;
            }
        }
        return populated;
    }

    private static double distanceSquared(NavNode node, int startX, int startY, int startZ) {
        double dx = node.x - startX;
        double dy = node.y - startY;
        double dz = node.z - startZ;
        return dx * dx + dy * dy + dz * dz;
    }

    private long elapsedSince(long startedAt) {
        return Math.max(0L, clock.getAsLong() - startedAt);
    }
}
