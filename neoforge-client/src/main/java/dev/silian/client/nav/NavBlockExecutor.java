package dev.silian.client.nav;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Pure per-tick state machine for executing the block operations of a route.
 *
 * <p>M4a can <em>plan</em> {@link NavMove#MINE}/{@link NavMove#PLACE} edges but
 * {@link NavPathFollower} deliberately refuses them while they are pending.
 * This class owns the missing half without touching Minecraft: it pauses route
 * movement at a block-operation waypoint, asks a {@link NavBlockOps} adapter to
 * break/place block(s), waits for the result, revalidates the rest of the route
 * against the latest {@link NavWorld}, and reports either {@code DONE}
 * (movement may resume) or {@code NEEDS_REPLAN}.
 *
 * <p><b>B2b backplace, door and parkour-place edges.</b> A
 * {@link NavMove#BACKPLACE} waypoint first requires the player to be behind the
 * source/destination edge (see {@link #backingOff()}); the B4a v2 engine presses
 * back and sneak (through {@link NavInput}) while the executor reports
 * {@code PAUSED}, and keeps sneak held through the placement
 * ({@link #holdingSneak()}). Only then is the support below the destination
 * placed. A {@link NavMove#DOOR} waypoint sends
 * {@link NavBlockOps#openDoor} for the lower door cell and, after {@code DONE},
 * requires the live world to report the door no longer closed before the route
 * revalidation is accepted. A {@link NavMove#PARKOUR_PLACE} waypoint places the
 * landing support before the follower jumps. None of these operations breaks a
 * block except the existing MINE/MINE_TWO/PILLAR head cases.
 *
 * <p><b>B2a multi-operation edges.</b> A {@link NavMove#MINE_TWO} waypoint
 * plans two ordered break operations (destination head, then foot). The
 * executor sends them one at a time; after the first {@code DONE} it re-reads
 * the live world, requires the completed cell to be observably air and the
 * remaining cell to still be breakable, then sends the second operation. Only
 * after the second operation does it run the ordinary remaining-route
 * revalidation and report {@code DONE}. A {@link NavMove#PILLAR} waypoint has
 * one or two operations in Baritone order: the destination head break when that
 * cell is solid, then the support placement in the source foot cell (the
 * player's own column). The follower performs the jump only after every
 * operation is {@code DONE} and the route revalidated; a failed intermediate
 * check reports {@link #REASON_TARGET_CHANGED},
 * {@link #REASON_BLOCK_OP_REJECTED} or {@link #REASON_REVALIDATE_FAILED}, and
 * the caller replans. A placed block is not rolled back by this pure layer.
 *
 * <p><b>It does not move the player, apply input, mine, place, open a door,
 * select a tool, open a screen, load chunks or re-plan.</b> The live adapter
 * (`MinecraftNavBlockOps`/`LiveNavWorldProvider`, M4b1b2) supplies
 * the operations, the live world provider and the follower; this class only
 * decides when to call them and whether the route can still be followed.
 *
 * <h2>Tick contract</h2>
 * <p>The adapter calls
 * {@link #tick(NavPlayer, NavPath, int)} every tick with the follower's current
 * target waypoint index:
 *
 * <ul>
 *   <li>{@link TickResult#IDLE}: this waypoint is not a block operation; the
 *       follower may move normally.</li>
 *   <li>{@link TickResult#PAUSED}: an operation (or the step between the two
 *       MINE_TWO operations) is starting or in flight. The adapter must not
 *       move the player or let the follower consume this waypoint while the
 *       result is {@code PAUSED}.</li>
 *   <li>{@link TickResult#DONE}: all operations of the waypoint completed and
 *       the remaining route passed live revalidation. Movement may resume for
 *       the same waypoint index; ticking the same index again returns
 *       {@code DONE} without running another operation.</li>
 *   <li>{@link TickResult#NEEDS_REPLAN}: an operation was rejected/failed,
 *       timed out, the target or current anchor changed, an intermediate
 *       operation revalidation or the final route revalidation failed, an
 *       adapter/world exception occurred. Movement must stop and a new path
 *       must be requested.</li>
 *   <li>{@link TickResult#CANCELLED}: explicit {@link #cancel()}, a dead
 *       player/open screen, a stale route (a different path or node index
 *       arrived while an operation was in flight), or a cold-start skip of an
 *       earlier unexecuted block operation.</li>
 * </ul>
 *
 * <h2>Safety rules</h2>
 * <ul>
 *   <li>Every operation is preceded by a live preflight of the current
 *       anchor/origin (index {@code 0} keeps the start-only supported-start
 *       tolerance; later anchors are strict) and of the exact M4a target rules
 *       ({@link NavPathRevalidator}), plus a pure reach check from the player
 *       snapshot. The anchor is checked again after a busy wait, so a floor
 *       that vanished while the adapter was occupied is detected before the
 *       operation is sent.</li>
 *   <li>No second operation is started at the same waypoint. After
 *       {@code DONE}, the node index must advance (the follower actually moved
 *       through the waypoint) before another operation can start; skipping an
 *       unexecuted block-operation waypoint is treated as stale and cancelled.
 *       A cold start at a later index also detects any earlier block operation
 *       this executor never executed.</li>
 *   <li>Every completed operation is followed by
 *       {@link NavPathRevalidator#revalidate(NavWorld, NavSettings, NavPath,
 *       int)} against a fresh {@link NavWorld}. There is no batch execution
 *       without revalidation.</li>
 *   <li>An asynchronous operation is polled through {@link NavBlockOps#poll()}
 *       and is bounded by {@link #timeoutTicks()} (default 200 ticks). See the
 *       timeout section below for the exact tick accounting. On timeout the
 *       executor calls {@link NavBlockOps#cancel()}.</li>
 *   <li>Exceptions at every adapter/world seam are contained:
 *       {@link NavBlockOps#isBusy()}, the start call, {@link
 *       NavBlockOps#poll()}, {@link NavWorldProvider#world()}, and every
 *       {@link NavPathRevalidator} call are guarded. A throw or a null result
 *       becomes {@link #REASON_ADAPTER_EXCEPTION} or
 *       {@link #REASON_WORLD_UNAVAILABLE} and never escapes {@link
 *       #tick(NavPlayer, NavPath, int)}.</li>
 * </ul>
 *
 * <h2>Timeout and terminal states</h2>
 * <p>{@code timeoutTicks} counts ticks <em>after</em> the start tick. An
 * operation that never completes is polled {@code timeoutTicks} times and
 * reports {@link #REASON_BLOCK_OP_TIMEOUT} on the {@code timeoutTicks + 1}-th
 * tick call overall (the start call plus the timed-out poll). Waiting for a
 * busy adapter uses the same accounting. The default 200 is a pure-stage safety
 * ceiling; the live engine configures a shorter 120-tick executor budget and the
 * live adapter keeps its own, shorter 80-tick server-confirmation timeout
 * underneath it.
 *
 * <p>{@link State#NEEDS_REPLAN} and {@link State#CANCELLED} are terminal. This
 * executor never recovers, resets or re-plans; the caller must stop movement,
 * discard it, and create a new {@code NavBlockExecutor} for the replacement
 * route. Executed-index/skip tracking is per instance, so reusing a terminal
 * executor would be incorrect.
 *
 * <h2>Live-adapter contract</h2>
 * <p>The pure layer cannot enforce these; they are the hand-off contract:
 *
 * <ul>
 *   <li>a live BlockOps {@code DONE} must mean the requested block change is
 *       observable through the live {@link NavWorldProvider} (for example after
 *       the server/client block update), not merely that a click/packet was
 *       accepted;</li>
 *   <li>the live preflight must re-check real reach, line of sight, camera/aim,
 *       placement face, registry block id, tool/hotbar/inventory, entity
 *       collision and server position correction; the pure eye-to-AABB distance
 *       and coarse {@link NavBlockKind} checks are not permission to click;</li>
 *   <li>the executor's {@link NavSettings} must be the same policy used to plan
 *       the path; a different sprint/water/parkour/fall setting makes live edge
 *       revalidation conservatively fail;</li>
 *   <li>the {@link NavPath} instance must be stable across ticks; the executor
 *       uses identity for stale and executed-index tracking, and a fresh equal
 *       path is treated as a new route;</li>
 *   <li>on {@code NEEDS_REPLAN}/{@code CANCELLED}, create a new executor for
 *       the replanned path instead of reusing the terminal one;</li>
 *   <li>keep the live adapter's own timeout shorter than the executor budget,
 *       and leave room above it for server lag;</li>
 *   <li>flip {@code BLOCK_OPS_EXECUTOR_AVAILABLE} to true only in the same
 *       commit that wires live operations, capture, the world factory and the
 *       follower's MINE/PLACE movement.</li>
 * </ul>
 *
 * <p><b>Reach is deliberately approximate.</b> The pure executor checks the
 * Euclidean distance from the player's eye to the closest point of the target
 * block's cube. It does not model line of sight, camera rotation, server-side
 * interaction range, or the actual block id (the coarse {@link NavWorld} only
 * exposes kind/facts). The live operation adapter performs the real
 * pick/face/registry-id checks before using the block; a pure reach pass is not
 * a permission to click.
 *
 * <p>Instances are mutable state machines and are not thread-safe; use one
 * executor per executing route and tick it from one thread.
 */
public final class NavBlockExecutor {

    /** Default tick budget for one asynchronous operation. */
    public static final int DEFAULT_TIMEOUT_TICKS = 200;

    /** Default pure reach limit in blocks (vanilla block interaction range). */
    public static final double DEFAULT_MAX_REACH = 4.5;

    /** Approximate eye height above the player's foot used for the reach check. */
    public static final double EYE_HEIGHT = 1.62;

    /**
     * Minimum signed distance behind the source/destination edge before a
     * BACKPLACE operation may start, measured from the destination cell centre
     * toward the source cell centre. The source centre is {@code 1.0}; the edge
     * is {@code 0.5}. A player who has already stepped onto the gap has a
     * projection below this value and must back up first.
     */
    public static final double BACKPLACE_MIN_EDGE_CLEARANCE = 0.55;

    /** The operation was refused before it started (preflight or adapter). */
    public static final String REASON_BLOCK_OP_REJECTED = "block_op_rejected";
    /** The operation started and then failed. */
    public static final String REASON_BLOCK_OP_FAILED = "block_op_failed";
    /** The operation did not finish inside the executor's tick budget. */
    public static final String REASON_BLOCK_OP_TIMEOUT = "block_op_timeout";
    /** An intermediate operation check or the post-operation route revalidation failed. */
    public static final String REASON_REVALIDATE_FAILED = "revalidate_failed";
    /** A MINE/PLACE target no longer matches its planned geometry/facts. */
    public static final String REASON_TARGET_CHANGED = "target_changed";
    /** The operation cell is outside the pure reach limit. */
    public static final String REASON_OUT_OF_REACH = "out_of_reach";
    /** The path is structurally unusable for the executor (op at index 0, ...). */
    public static final String REASON_UNSUPPORTED_MOVE = "unsupported_move";
    /** Explicit cancellation or a dead player/open screen. */
    public static final String REASON_CANCELLED = "cancelled";
    /** A different path/node index arrived while an operation was in flight. */
    public static final String REASON_STALE = "stale";
    /** The current anchor/origin is no longer a navigable cell. */
    public static final String REASON_ANCHOR_INVALID = "anchor_invalid";
    /** The block-operation adapter threw or returned null. */
    public static final String REASON_ADAPTER_EXCEPTION = "adapter_exception";
    /** The live-world provider returned null. */
    public static final String REASON_WORLD_UNAVAILABLE = "world_unavailable";
    /** A BACKPLACE waypoint was not approached from behind within the tick budget. */
    public static final String REASON_BACKPLACE_NOT_BACKED_OFF = "backplace_not_backed_off";

    /** Lifecycle state exposed by {@link #state()}. */
    public enum State {
        /** No operation has been started for the current route position. */
        IDLE,
        /** Waiting for an operation adapter or an in-flight operation. */
        WAITING,
        /** The last operation completed and passed revalidation. */
        DONE,
        /** The route can no longer be followed and a replan is required. */
        NEEDS_REPLAN,
        /** Explicit, player-unavailable or stale cancellation. */
        CANCELLED
    }

    /** Return value of one {@link #tick(NavPlayer, NavPath, int)} call. */
    public enum TickResult {
        /** No block operation is pending at this waypoint. */
        IDLE,
        /** Movement is paused while an operation starts or is in flight. */
        PAUSED,
        /** The operation completed and the remaining route is still valid. */
        DONE,
        /** The route must be re-planned; movement must stop. */
        NEEDS_REPLAN,
        /** Execution was cancelled; movement must stop. */
        CANCELLED
    }

    private final NavBlockOps ops;
    private final NavWorldProvider worldProvider;
    private final NavSettings settings;
    private final int timeoutTicks;
    private final double maxReach;

    private State state = State.IDLE;
    private String reason;
    private String detail;
    private NavPath waitingPath;
    private int waitingIndex = -1;
    private NavMove waitingMove;
    private NavPathNode waitingOrigin;
    private NavPathNode waitingTarget;
    private int backoffTicks;
    private boolean backingOff;
    private List<NavBlockCell> plannedTargets = List.of();
    private int nextTargetIndex;
    private boolean opSent;
    private int waitTicks;
    private NavPath completedPath;
    private int completedIndex = -1;
    private NavPath trackedPath;
    private final Set<Integer> executedOperationIndices = new HashSet<>();
    private int operationX;
    private int operationY;
    private int operationZ;
    private boolean hasOperationTarget;

    /**
     * Creates an executor with production-ish defaults: block operations
     * enabled, {@code DEFAULT_TIMEOUT_TICKS} and {@code DEFAULT_MAX_REACH}.
     *
     * <p>This convenience constructor uses {@link NavSettings#defaults()} for
     * movement policy (sprint and diagonal enabled). A route planned with a
     * different movement settings object must use the settings-aware
     * constructor so live edge revalidation matches the original plan.
     *
     * @param ops block-operation adapter
     * @param worldProvider latest-world supplier
     */
    public NavBlockExecutor(NavBlockOps ops, NavWorldProvider worldProvider) {
        this(
                ops,
                worldProvider,
                NavSettings.builder().allowBreak(true).allowPlace(true).build(),
                DEFAULT_TIMEOUT_TICKS,
                DEFAULT_MAX_REACH);
    }

    /**
     * Creates an executor with block operations enabled and the given movement
     * policy.
     *
     * @param ops block-operation adapter
     * @param worldProvider latest-world supplier
     * @param settings policy used by live revalidation; must match the plan
     */
    public NavBlockExecutor(
            NavBlockOps ops, NavWorldProvider worldProvider, NavSettings settings) {
        this(ops, worldProvider, settings, DEFAULT_TIMEOUT_TICKS, DEFAULT_MAX_REACH);
    }

    /**
     * Full constructor.
     *
     * @param ops block-operation adapter
     * @param worldProvider latest-world supplier
     * @param settings policy used by live revalidation
     * @param timeoutTicks ticks allowed after the start tick for one
     *     asynchronous operation; {@code 1..10000}; timeout is reported on the
     *     {@code timeoutTicks + 1}-th tick call overall
     * @param maxReachBlocks pure reach limit in blocks; finite and {@code > 0}
     */
    public NavBlockExecutor(
            NavBlockOps ops,
            NavWorldProvider worldProvider,
            NavSettings settings,
            int timeoutTicks,
            double maxReachBlocks) {
        this.ops = Objects.requireNonNull(ops, "ops");
        this.worldProvider = Objects.requireNonNull(worldProvider, "worldProvider");
        this.settings = Objects.requireNonNull(settings, "settings");
        if (timeoutTicks < 1 || timeoutTicks > 10_000) {
            throw new IllegalArgumentException("timeoutTicks must be 1..10000: " + timeoutTicks);
        }
        if (!Double.isFinite(maxReachBlocks) || maxReachBlocks <= 0.0) {
            throw new IllegalArgumentException(
                    "maxReachBlocks must be finite and > 0: " + maxReachBlocks);
        }
        this.timeoutTicks = timeoutTicks;
        this.maxReach = maxReachBlocks;
    }

    /**
     * Advances the executor by one tick.
     *
     * @param player current read-only player snapshot (reach/cancel facts)
     * @param path immutable route being followed
     * @param nodeIndex follower's current target waypoint index
     * @return the movement/execution outcome for this tick
     * @throws NullPointerException if {@code player} or {@code path} is null
     * @throws IllegalArgumentException if {@code nodeIndex} is outside
     *     {@code 0..path.size()}
     */
    public TickResult tick(NavPlayer player, NavPath path, int nodeIndex) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(path, "path");
        if (nodeIndex < 0 || nodeIndex > path.size()) {
            throw new IllegalArgumentException(
                    "nodeIndex must be 0.." + path.size() + ": " + nodeIndex);
        }
        if (state == State.NEEDS_REPLAN) {
            return TickResult.NEEDS_REPLAN;
        }
        if (state == State.CANCELLED) {
            return TickResult.CANCELLED;
        }
        if (player.dead() || player.screenOpen()) {
            markCancelled(REASON_CANCELLED, "player_unavailable");
            return TickResult.CANCELLED;
        }
        if (path != trackedPath) {
            trackedPath = path;
            executedOperationIndices.clear();
        }

        if (state == State.WAITING) {
            return tickWaiting(player, path, nodeIndex);
        }
        if (state == State.DONE) {
            if (path != completedPath) {
                resetToIdle();
            } else if (nodeIndex < completedIndex) {
                markCancelled(
                        REASON_STALE,
                        "node index moved backwards from " + completedIndex + " to " + nodeIndex);
                return TickResult.CANCELLED;
            } else if (nodeIndex == completedIndex) {
                // The follower has not consumed the operated waypoint yet:
                // never run a second operation at the same node.
                return TickResult.DONE;
            } else {
                for (int index = completedIndex + 1; index < nodeIndex; index++) {
                    NavMove skipped = path.nodes().get(index).move();
                    if (skipped != null && skipped.isBlockOperation()) {
                        markCancelled(
                                REASON_STALE,
                                "skipped block operation at index " + index);
                        return TickResult.CANCELLED;
                    }
                }
                resetToIdle();
            }
        }
        if (state == State.IDLE && nodeIndex > 0) {
            int skipped = firstUnexecutedBlockOperation(path, nodeIndex);
            if (skipped >= 0) {
                markCancelled(
                        REASON_STALE,
                        "cold start skipped block operation at index " + skipped);
                return TickResult.CANCELLED;
            }
        }

        NavPathNode node = nodeIndex < path.size() ? path.nodes().get(nodeIndex) : null;
        NavMove move = node == null ? null : node.move();
        if (move == null || !move.isBlockOperation()) {
            return TickResult.IDLE;
        }
        if (nodeIndex == 0) {
            return needsReplan(REASON_UNSUPPORTED_MOVE, "block_operation_at_path_start");
        }
        return startOperation(player, path, nodeIndex, move);
    }

    private TickResult tickWaiting(NavPlayer player, NavPath path, int nodeIndex) {
        if (path != waitingPath || nodeIndex != waitingIndex) {
            markCancelled(
                    REASON_STALE,
                    "waiting on index " + waitingIndex + ", got " + nodeIndex
                            + " (path " + (path == waitingPath ? "same" : "changed") + ")");
            return TickResult.CANCELLED;
        }
        if (!opSent) {
            boolean busy;
            try {
                busy = ops.isBusy();
            } catch (RuntimeException exception) {
                return failWaiting(
                        REASON_ADAPTER_EXCEPTION,
                        "is_busy_exception:" + message(exception));
            }
            if (busy) {
                waitTicks++;
                if (waitTicks >= timeoutTicks) {
                    cancelOpsQuietly();
                    return needsReplan(
                            REASON_BLOCK_OP_TIMEOUT,
                            "operations adapter busy for " + waitTicks + " ticks");
                }
                return TickResult.PAUSED;
            }
            // The adapter is free now; run the live preflight again because
            // the world may have changed while we waited. Before the first
            // operation of the waypoint this re-resolves the whole plan; after
            // a completed operation it validates the remaining plan in place.
            if (nextTargetIndex == 0) {
                return startOperation(player, path, nodeIndex, waitingMove);
            }
            NavWorld world;
            try {
                world = worldProvider.world();
            } catch (RuntimeException exception) {
                return failWaiting(
                        REASON_ADAPTER_EXCEPTION,
                        "world_exception:" + message(exception));
            }
            if (world == null) {
                return failWaiting(REASON_WORLD_UNAVAILABLE, "world_unavailable");
            }
            return sendCurrentOperation(player, world);
        }

        OpResult result;
        try {
            result = ops.poll();
        } catch (RuntimeException exception) {
            return failWaiting(
                    REASON_ADAPTER_EXCEPTION, "poll_exception:" + message(exception));
        }
        if (result == null) {
            return failWaiting(REASON_ADAPTER_EXCEPTION, "poll_null_result");
        }
        if (result.state() == OpState.ACCEPTED) {
            waitTicks++;
            if (waitTicks >= timeoutTicks) {
                cancelOpsQuietly();
                return failWaiting(
                        REASON_BLOCK_OP_TIMEOUT,
                        "operation did not finish in " + waitTicks + " ticks");
            }
            return TickResult.PAUSED;
        }
        return finishOperation(
                result, player, waitingPath, waitingIndex, waitingMove);
    }

    private TickResult startOperation(
            NavPlayer player, NavPath path, int nodeIndex, NavMove move) {
        hasOperationTarget = false;
        NavWorld world;
        try {
            world = worldProvider.world();
        } catch (RuntimeException exception) {
            return needsReplan(
                    REASON_ADAPTER_EXCEPTION,
                    "world_exception:" + message(exception));
        }
        if (world == null) {
            return needsReplan(REASON_WORLD_UNAVAILABLE, "world_unavailable");
        }
        NavPathNode origin = path.nodes().get(nodeIndex - 1);
        NavPathNode target = path.nodes().get(nodeIndex);
        NavPathRevalidator.Check check;
        try {
            NavPathRevalidator.Check anchor = NavPathRevalidator.checkAnchor(
                    world, settings, origin, nodeIndex - 1);
            if (!anchor.ok) {
                return needsReplan(REASON_ANCHOR_INVALID, anchor.detail);
            }
            check = NavPathRevalidator.checkBlockOp(world, settings, origin, target);
        } catch (RuntimeException exception) {
            return needsReplan(
                    REASON_ADAPTER_EXCEPTION,
                    "preflight_exception:" + message(exception));
        }
        if (!check.ok) {
            if (NavPathRevalidator.REASON_TARGET_CHANGED.equals(check.reason)) {
                return needsReplan(REASON_TARGET_CHANGED, check.detail);
            }
            return needsReplan(REASON_BLOCK_OP_REJECTED, check.detail);
        }
        if (check.targets.isEmpty()) {
            return needsReplan(REASON_UNSUPPORTED_MOVE, "empty_block_operation_plan");
        }
        waitingPath = path;
        waitingIndex = nodeIndex;
        waitingMove = move;
        waitingOrigin = origin;
        waitingTarget = target;
        plannedTargets = check.targets;
        nextTargetIndex = 0;
        opSent = false;
        waitTicks = 0;
        state = State.WAITING;
        if (move.isBackplace()
                && !isBackedOff(player, origin, target)) {
            backoffTicks++;
            if (backoffTicks > timeoutTicks) {
                return failWaiting(
                        REASON_BACKPLACE_NOT_BACKED_OFF,
                        "backplace player not behind the edge after "
                                + backoffTicks + " ticks");
            }
            backingOff = true;
            return TickResult.PAUSED;
        }
        backoffTicks = 0;
        backingOff = false;
        return sendCurrentOperation(player, world);
    }

    /**
     * B2b backplace ordering guard: the player must be behind the source/
     * destination edge (projection at least
     * {@link #BACKPLACE_MIN_EDGE_CLEARANCE} from the destination centre toward
     * the source centre) before the executor sends the placement. The live
     * adapter is expected to press back and sneak while {@link #backingOff()}
     * is true; the executor itself never moves the player.
     */
    private static boolean isBackedOff(
            NavPlayer player, NavPathNode origin, NavPathNode target) {
        double sourceCenterX = origin.x() + 0.5;
        double sourceCenterZ = origin.z() + 0.5;
        double targetCenterX = target.x() + 0.5;
        double targetCenterZ = target.z() + 0.5;
        double dx = sourceCenterX - targetCenterX;
        double dz = sourceCenterZ - targetCenterZ;
        double length = Math.hypot(dx, dz);
        if (length < 1.0e-9) {
            return false;
        }
        dx /= length;
        dz /= length;
        double projection = (player.x() - targetCenterX) * dx
                + (player.z() - targetCenterZ) * dz;
        return projection >= BACKPLACE_MIN_EDGE_CLEARANCE;
    }

    /**
     * Runs the live revalidation of the next operation of the pending plan and
     * sends it to the adapter.
     *
     * <p>For a {@link NavMove#MINE_TWO} edge this is called again after the
     * first break: the completed cell must be observable air and the remaining
     * cell must still be breakable before the second operation is sent.
     */
    private TickResult sendCurrentOperation(NavPlayer player, NavWorld world) {
        if (nextTargetIndex < 0 || nextTargetIndex >= plannedTargets.size()) {
            return failWaiting(REASON_UNSUPPORTED_MOVE, "block_operation_plan_exhausted");
        }
        NavPathRevalidator.Check step;
        try {
            step = NavPathRevalidator.checkBlockOpAt(
                    world, settings, waitingOrigin, waitingTarget,
                    plannedTargets, nextTargetIndex);
        } catch (RuntimeException exception) {
            return failWaiting(
                    REASON_ADAPTER_EXCEPTION,
                    "preflight_exception:" + message(exception));
        }
        if (!step.ok) {
            String detail = nextTargetIndex == 0
                    ? step.detail
                    : "step@" + nextTargetIndex + ":" + step.detail;
            return failWaiting(stepFailureReason(step), detail);
        }
        NavBlockCell cell = plannedTargets.get(nextTargetIndex);
        operationX = cell.x();
        operationY = cell.y();
        operationZ = cell.z();
        hasOperationTarget = true;
        double reach = distanceToBlock(player, cell.x(), cell.y(), cell.z());
        if (reach > maxReach) {
            return failWaiting(
                    REASON_OUT_OF_REACH,
                    "distance=" + format(reach) + " max=" + format(maxReach));
        }
        boolean busy;
        try {
            busy = ops.isBusy();
        } catch (RuntimeException exception) {
            return failWaiting(
                    REASON_ADAPTER_EXCEPTION,
                    "is_busy_exception:" + message(exception));
        }
        if (busy) {
            opSent = false;
            state = State.WAITING;
            return TickResult.PAUSED;
        }

        OpResult result;
        try {
            if (waitingMove.isDoor()) {
                result = ops.openDoor(cell.x(), cell.y(), cell.z());
            } else if (isBreakOperation(cell)) {
                result = ops.breakBlock(cell.x(), cell.y(), cell.z());
            } else {
                result = ops.placeBlock(cell.x(), cell.y(), cell.z());
            }
        } catch (RuntimeException exception) {
            return failWaiting(
                    REASON_ADAPTER_EXCEPTION,
                    "operation_exception:" + message(exception));
        }
        if (result == null) {
            return failWaiting(REASON_ADAPTER_EXCEPTION, "null_operation_result");
        }
        if (result.state() == OpState.ACCEPTED) {
            opSent = true;
            waitTicks = 0;
            state = State.WAITING;
            return TickResult.PAUSED;
        }
        return finishOperation(
                result, player, waitingPath, waitingIndex, waitingMove);
    }

    /**
     * True when this planned cell must be broken rather than placed. Mining
     * edges only break; a PLACE/BACKPLACE/PARKOUR_PLACE waypoint only places.
     * A PILLAR waypoint breaks the destination head first and then places the
     * support in the source foot cell, so its placement cell is exactly
     * {@code waitingOrigin}. A DOOR waypoint is neither: it is dispatched to
     * {@link NavBlockOps#openDoor} before this method is consulted.
     */
    private boolean isBreakOperation(NavBlockCell cell) {
        if (waitingMove.isMine()) {
            return true;
        }
        if (waitingMove.isPillar() && waitingOrigin != null) {
            return !(cell.x() == waitingOrigin.x()
                    && cell.y() == waitingOrigin.y()
                    && cell.z() == waitingOrigin.z());
        }
        return false;
    }

    private static String stepFailureReason(NavPathRevalidator.Check check) {
        if (NavPathRevalidator.REASON_TARGET_CHANGED.equals(check.reason)) {
            return REASON_TARGET_CHANGED;
        }
        if (NavPathRevalidator.REASON_BLOCK_OP_REJECTED.equals(check.reason)) {
            return REASON_BLOCK_OP_REJECTED;
        }
        if (NavPathRevalidator.REASON_MALFORMED_PATH.equals(check.reason)) {
            return REASON_UNSUPPORTED_MOVE;
        }
        return REASON_REVALIDATE_FAILED;
    }

    private TickResult finishOperation(
            OpResult result, NavPlayer player, NavPath path, int nodeIndex, NavMove move) {
        return switch (result.state()) {
            case DONE -> {
                if (nextTargetIndex + 1 < plannedTargets.size()) {
                    // MINE_TWO: the first break is observable now. Revalidate
                    // the remaining plan against a fresh live world before
                    // sending the second break.
                    nextTargetIndex++;
                    waitTicks = 0;
                    NavWorld world;
                    try {
                        world = worldProvider.world();
                    } catch (RuntimeException exception) {
                        yield failWaiting(
                                REASON_ADAPTER_EXCEPTION,
                                "world_exception:" + message(exception));
                    }
                    if (world == null) {
                        yield failWaiting(REASON_WORLD_UNAVAILABLE, "world_unavailable");
                    }
                    yield sendCurrentOperation(player, world);
                }
                yield completeOperation(path, nodeIndex);
            }
            case ACCEPTED -> {
                // Defensive: callers only pass terminal results.
                waitingPath = path;
                waitingIndex = nodeIndex;
                waitingMove = move;
                opSent = true;
                state = State.WAITING;
                yield TickResult.PAUSED;
            }
            case FAILED -> failWaiting(REASON_BLOCK_OP_FAILED, adaptReason(result.reason()));
            case REJECTED -> failWaiting(REASON_BLOCK_OP_REJECTED, adaptReason(result.reason()));
            case TIMEOUT -> failWaiting(REASON_BLOCK_OP_TIMEOUT, adaptReason(result.reason()));
        };
    }

    private TickResult completeOperation(NavPath path, int nodeIndex) {
        NavWorld world;
        try {
            world = worldProvider.world();
        } catch (RuntimeException exception) {
            return failWaiting(
                    REASON_ADAPTER_EXCEPTION,
                    "world_exception:" + message(exception));
        }
        if (world == null) {
            return failWaiting(REASON_WORLD_UNAVAILABLE, "world_unavailable");
        }
        NavMove completedMove = path.nodes().get(nodeIndex).move();
        if (completedMove != null && completedMove.isDoor()) {
            NavPathNode door = path.nodes().get(nodeIndex);
            boolean stillClosed;
            try {
                stillClosed = world.isClosedDoor(door.x(), door.y(), door.z());
            } catch (RuntimeException exception) {
                return failWaiting(
                        REASON_ADAPTER_EXCEPTION,
                        "door_state_exception:" + message(exception));
            }
            if (stillClosed) {
                return failWaiting(
                        REASON_REVALIDATE_FAILED,
                        "door_still_closed@" + door.x() + "," + door.y() + "," + door.z());
            }
        }
        NavPathRevalidator.Result validation;
        try {
            validation = NavPathRevalidator.revalidate(world, settings, path, nodeIndex + 1);
        } catch (RuntimeException exception) {
            return failWaiting(
                    REASON_ADAPTER_EXCEPTION,
                    "revalidate_exception:" + message(exception));
        }
        if (!validation.valid()) {
            return failWaiting(
                    REASON_REVALIDATE_FAILED,
                    validation.reason() + "@" + validation.failedIndex()
                            + ":" + validation.detail());
        }
        clearWaiting();
        if (trackedPath != path) {
            trackedPath = path;
            executedOperationIndices.clear();
        }
        executedOperationIndices.add(nodeIndex);
        completedPath = path;
        completedIndex = nodeIndex;
        state = State.DONE;
        reason = null;
        detail = null;
        return TickResult.DONE;
    }

    private TickResult failWaiting(String failureReason, String failureDetail) {
        clearWaiting();
        state = State.NEEDS_REPLAN;
        reason = failureReason;
        detail = failureDetail == null || failureDetail.isEmpty() ? null : failureDetail;
        return TickResult.NEEDS_REPLAN;
    }

    private TickResult needsReplan(String failureReason, String failureDetail) {
        if (state == State.WAITING) {
            clearWaiting();
        }
        state = State.NEEDS_REPLAN;
        reason = failureReason;
        detail = failureDetail == null || failureDetail.isEmpty() ? null : failureDetail;
        return TickResult.NEEDS_REPLAN;
    }

    private void markCancelled(String cancelReason, String cancelDetail) {
        if (state == State.WAITING) {
            cancelOpsQuietly();
        }
        hasOperationTarget = false;
        clearWaiting();
        completedPath = null;
        completedIndex = -1;
        state = State.CANCELLED;
        reason = cancelReason;
        detail = cancelDetail;
    }

    private void resetToIdle() {
        clearWaiting();
        hasOperationTarget = false;
        completedPath = null;
        completedIndex = -1;
        state = State.IDLE;
        reason = null;
        detail = null;
    }

    private void clearWaiting() {
        backingOff = false;
        backoffTicks = 0;
        waitingPath = null;
        waitingIndex = -1;
        waitingMove = null;
        waitingOrigin = null;
        waitingTarget = null;
        plannedTargets = List.of();
        nextTargetIndex = 0;
        opSent = false;
        waitTicks = 0;
    }

    private void cancelOpsQuietly() {
        try {
            ops.cancel();
        } catch (RuntimeException ignored) {
            // Cancellation is best-effort; a broken adapter must not break tick.
        }
    }

    /**
     * Cancels execution and stops any in-flight adapter operation.
     *
     * <p>Terminal once called: later ticks return {@link TickResult#CANCELLED}.
     * Idempotent. A pending replan report is replaced by {@code cancelled}, so
     * the terminal reasons stay mutually exclusive (matching the follower).
     * A replacement route needs a new executor; this one is not reusable.
     */
    public void cancel() {
        if (state == State.CANCELLED) {
            return;
        }
        boolean hadOperation = state == State.WAITING;
        markCancelled(REASON_CANCELLED, hadOperation ? "operation_cancelled" : null);
    }

    /** Current lifecycle state. */
    public State state() {
        return state;
    }

    /** True when the route must be re-planned. */
    public boolean needsReplan() {
        return state == State.NEEDS_REPLAN;
    }

    /** True while the executor is waiting for the operation adapter. */
    public boolean isWaiting() {
        return state == State.WAITING;
    }

    /** Terminal/failure reason, or {@code null} while no failure is recorded. */
    public String reason() {
        return reason;
    }

    /** Extra diagnostic detail for {@link #reason()}, or {@code null}. */
    public String detail() {
        return detail;
    }

    /** Number of ticks spent in the current wait (reset on a new operation). */
    public int waitingTicks() {
        return waitTicks;
    }

    /** Configured per-operation tick budget. */
    public int timeoutTicks() {
        return timeoutTicks;
    }

    /** Configured pure reach limit in blocks. */
    public double maxReachBlocks() {
        return maxReach;
    }

    /** Movement/block-operation policy used by live revalidation. */
    public NavSettings settings() {
        return settings;
    }

    /** The operation adapter supplied at construction. */
    public NavBlockOps ops() {
        return ops;
    }

    /** The latest-world supplier supplied at construction. */
    public NavWorldProvider worldProvider() {
        return worldProvider;
    }

    /**
     * True when the current/last operation resolved an actual target cell.
     *
     * <p>For MINE this is the mined foot or head cell; for PLACE it is the
     * placement cell below the route destination. It is false before a preflight
     * succeeds and after {@link #cancel()}.
     */
    public boolean hasOperationTarget() {
        return hasOperationTarget;
    }

    /**
     * True while a {@link NavMove#BACKPLACE} waypoint is waiting for the player
     * to move behind the gap edge. The live adapter should press back and sneak
     * (and not let the follower advance) until this becomes false; the executor
     * does not move the player itself.
     */
    public boolean backingOff() {
        return backingOff;
    }

    /**
     * True while the executor is waiting to place a {@link NavMove#BACKPLACE}
     * support (including the back-off phase). The live engine uses this to hold
     * the sneak key through the placement so the edge protection matches the
     * executor ordering; it never holds sneak for any other move.
     */
    public boolean holdingSneak() {
        return state == State.WAITING
                && waitingMove != null
                && waitingMove.isSneakPlace();
    }

    /** Actual operation target X; only meaningful when {@link #hasOperationTarget()}. */
    public int operationX() {
        return operationX;
    }

    /** Actual operation target Y; only meaningful when {@link #hasOperationTarget()}. */
    public int operationY() {
        return operationY;
    }

    /** Actual operation target Z; only meaningful when {@link #hasOperationTarget()}. */
    public int operationZ() {
        return operationZ;
    }

    private int firstUnexecutedBlockOperation(NavPath path, int beforeIndex) {
        int limit = Math.min(beforeIndex, path.size());
        for (int index = 0; index < limit; index++) {
            NavMove move = path.nodes().get(index).move();
            if (move != null && move.isBlockOperation()
                    && !executedOperationIndices.contains(index)) {
                return index;
            }
        }
        return -1;
    }

    private static double distanceToBlock(
            NavPlayer player, int blockX, int blockY, int blockZ) {
        double eyeX = player.x();
        double eyeY = player.y() + EYE_HEIGHT;
        double eyeZ = player.z();
        double closestX = clamp(eyeX, blockX, blockX + 1.0);
        double closestY = clamp(eyeY, blockY, blockY + 1.0);
        double closestZ = clamp(eyeZ, blockZ, blockZ + 1.0);
        double dx = eyeX - closestX;
        double dy = eyeY - closestY;
        double dz = eyeZ - closestZ;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static String message(RuntimeException exception) {
        String text = exception.getMessage();
        return text == null ? exception.getClass().getSimpleName() : text;
    }

    private static String adaptReason(String adapterReason) {
        return adapterReason == null || adapterReason.isEmpty()
                ? "adapter_reported_failure"
                : adapterReason;
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}
