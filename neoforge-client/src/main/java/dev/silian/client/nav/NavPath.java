package dev.silian.client.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable reconstructed route.
 *
 * <p>The path includes the start waypoint (move {@code null}, cost {@code 0})
 * followed by one waypoint per edge. {@link #totalCost()} is the sum of the edge
 * costs. A failed search carries {@link #empty()}.
 *
 * <p>A path containing a MINE/MINE_TWO/PLACE/PILLAR/BACKPLACE/
 * PARKOUR_PLACE/DOOR edge is only consistent with the single immutable
 * {@link NavWorld} snapshot used during A*. The planner does not model the cumulative effect of earlier block
 * operations on later edges or on the final goal. An executor must apply each
 * operation, revalidate the next edge and the remaining goal against the live
 * world, and replan if either is no longer legal. A MINE_TWO edge needs up to
 * two observed breaks, a PILLAR edge places in the source column, and a DOOR
 * edge must observe the open state before the anchor is accepted. This class
 * is a plan, not an executed or partially applied world state. Use
 * {@link #requiresExecutorRevalidation()} to route such paths through that
 * hard gate.
 */
public final class NavPath {

    private static final NavPath EMPTY = new NavPath(List.of());

    private final List<NavPathNode> nodes;
    private final double totalCost;

    /** Copies {@code nodes} and precomputes the total cost. */
    public NavPath(List<NavPathNode> nodes) {
        Objects.requireNonNull(nodes, "nodes");
        this.nodes = List.copyOf(nodes);
        double sum = 0.0;
        for (NavPathNode node : this.nodes) {
            sum += node.cost();
        }
        this.totalCost = sum;
    }

    /** Returns the shared empty path. */
    public static NavPath empty() {
        return EMPTY;
    }

    /** Creates a path from waypoints. */
    public static NavPath of(NavPathNode... nodes) {
        Objects.requireNonNull(nodes, "nodes");
        List<NavPathNode> copy = new ArrayList<>(nodes.length);
        Collections.addAll(copy, nodes);
        return new NavPath(copy);
    }

    /** Immutable waypoint list. */
    public List<NavPathNode> nodes() {
        return nodes;
    }

    /** Number of waypoints, including the start. */
    public int size() {
        return nodes.size();
    }

    /** True when the path has no waypoints. */
    public boolean isEmpty() {
        return nodes.isEmpty();
    }

    /** Sum of edge costs. */
    public double totalCost() {
        return totalCost;
    }

    /** First waypoint, or {@code null} when empty. */
    public NavPathNode start() {
        return nodes.isEmpty() ? null : nodes.get(0);
    }

    /** Last waypoint, or {@code null} when empty. */
    public NavPathNode end() {
        return nodes.isEmpty() ? null : nodes.get(nodes.size() - 1);
    }

    /**
     * Splices a newly planned continuation onto this route.
     *
     * <p>Baritone's {@code PathingBehavior.trySplice}/{@code PathExecutor.trySplice}
     * replaces the tail of the current path with the next planned path once the
     * next path starts on a position that is still ahead of the executor. The
     * pure equivalent requires:
     *
     * <ul>
     *   <li>{@code atIndex} is a valid waypoint index of this path;</li>
     *   <li>{@code next} is non-empty and its first waypoint has exactly the
     *       same coordinates as this path's waypoint at {@code atIndex};</li>
     *   <li>the prefix through {@code atIndex} is kept and the first waypoint
     *       of {@code next} is not duplicated.</li>
     * </ul>
     *
     * <p>The returned path is a new immutable route; this instance is unchanged.
     *
     * @throws IllegalArgumentException if the index is invalid, {@code next} is
     *     empty, or the splice points do not match
     */
    public NavPath splice(int atIndex, NavPath next) {
        Objects.requireNonNull(next, "next");
        if (atIndex < 0 || atIndex >= nodes.size()) {
            throw new IllegalArgumentException(
                    "splice index must be 0.." + (nodes.size() - 1) + ": " + atIndex);
        }
        if (next.isEmpty()) {
            throw new IllegalArgumentException("cannot splice an empty path");
        }
        NavPathNode here = nodes.get(atIndex);
        NavPathNode there = next.nodes().get(0);
        if (here.x() != there.x() || here.y() != there.y() || here.z() != there.z()) {
            throw new IllegalArgumentException(
                    "splice points differ: " + here + " vs " + there);
        }
        List<NavPathNode> combined = new ArrayList<>(nodes.subList(0, atIndex + 1));
        combined.addAll(next.nodes().subList(1, next.nodes().size()));
        return new NavPath(combined);
    }

    /**
     * True when any waypoint carries a MINE or PLACE edge.
     *
     * <p>This is the M4a hard gate for M4b: the executor must not follow such a
     * route as if the snapshot already reflected the operations. After each
     * block operation it must revalidate the next edge and the final goal
     * against the live world; a mismatch means replan (or a distinct
     * unsupported/revalidation failure). M4b1b1 provides the pure
     * {@link NavBlockExecutor} and {@link NavPathRevalidator}; M4b1b2 wires them
     * live. A {@code false} result still relies on the ordinary adapter
     * revalidation of the live collision shape.
     */
    public boolean requiresExecutorRevalidation() {
        for (NavPathNode node : nodes) {
            NavMove move = node.move();
            if (move != null && move.isBlockOperation()) {
                return true;
            }
        }
        return false;
    }
}
