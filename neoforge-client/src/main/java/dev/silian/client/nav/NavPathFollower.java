package dev.silian.client.nav;

import java.util.List;
import java.util.Objects;

/**
 * Pure per-tick executor for a reconstructed {@link NavPath}.
 *
 * <p>The follower converts one waypoint into horizontal movement intent. It is
 * read-only with respect to the {@link NavPlayer} snapshot, never loads or
 * mutates a world, never replans, and performs no Minecraft input or camera
 * work. {@link #trySplice(NavPath)} only accepts a caller-supplied continuation
 * whose start is already on the remaining route. The live adapter is expected to rotate {@link NavInput#dx()} /
 * {@link NavInput#dz()} into local forward/left input and apply the jump/sprint
 * keys. It is also expected to revalidate the live collision shape before
 * trusting a waypoint or landing, because the core only models full blocks.
 *
 * <h2>Waypoint progression</h2>
 * <p>The path produced by A* includes its start waypoint at index 0. A multi-node
 * follower starts with {@link #nodeIndex()} {@code 1}; a single-node path starts
 * at index 0. Non-final waypoints use
 * {@link NavFollowerSettings#waypointTolerance()}; the final waypoint uses
 * {@link NavFollowerSettings#finalTolerance()}. Horizontal distances are to the
 * waypoint cell centre and the default tolerances are smaller than the minimum
 * A* node spacing, so a turn is not started from the previous cell's boundary.
 * Vertical moves (jump-up, fall, parkour, swim-up, swim-down) additionally
 * require the player to have actually reached the target level and to be on the
 * ground or in water before the waypoint is consumed, so standing at a launch
 * cell is never mistaken for landing on the next node. Arrival consumes the
 * final waypoint only while the player is on the ground or in water; until then
 * the follower returns {@link NavInput#STOP} and waits for the physics tick to
 * land.
 *
 * <p>The follower assumes the dense node-by-node route produced by
 * {@link AStarPathfinder}: consecutive waypoints are one generated move apart.
 * {@link NavFollowerSettings#offPathDistance()} is measured to the current
 * waypoint, so a sparse or string-pulled route would report false off-path
 * results. M2b2 must pass only the dense core path.
 *
 * <h2>Movement families</h2>
 * <ul>
 *   <li>{@link NavMove#WALK}: walk toward the waypoint.</li>
 *   <li>{@link NavMove#SPRINT}: walk toward the waypoint and hold sprint when
 *       {@link NavFollowerSettings#sprintEnabled()} allows it.</li>
 *   <li>{@link NavMove#JUMP_UP}: walk toward the landing and press jump only
 *       while on the ground near the launch waypoint; the cooldown and jump
 *       budget are shared with every other jump press.</li>
 *   <li>drops ({@link NavMove#FALL_1}..{@link NavMove#FALL_4}): walk toward the
 *       lower landing without jumping, so the player leaves the ledge.</li>
 *   <li>{@link NavMove#SWIM}: swim horizontally without jumping.</li>
 *   <li>{@link NavMove#SWIM_UP}: keep the direction; while in water and still
 *       below the target, press jump to rise. At the target level/surface the
 *       direction is maintained without another jump.</li>
 *   <li>{@link NavMove#SWIM_DOWN}: keep the direction and never jump.</li>
 *   <li>parkour ({@link NavMove#PARKOUR_1}/{@link NavMove#PARKOUR_2}/
 *       {@link NavMove#PARKOUR_3}, {@link NavMove#PARKOUR_UP_1}/
 *       {@link NavMove#PARKOUR_UP_2} and {@link NavMove#PARKOUR_PLACE}): always
 *       sprint toward the landing (parkour requires sprint in Minecraft, so this
 *       is not suppressed by {@link NavFollowerSettings#sprintEnabled()}) and
 *       jump only after moving away from the launch centre, so the press happens
 *       near the gap edge rather than at the start of the run.</li>
 *   <li>{@link NavMove#LADDER_UP}: press jump while the player is on a
 *       ladder/vine (or on the ground at the base). {@link NavMove#LADDER_DOWN}:
 *       descend without jumping. Same-level ladder mount/dismount is an ordinary
 *       {@code WALK}.</li>
 *   <li>{@link NavMove#PILLAR}: after the executor's placement is DONE, jump in
 *       place to the top of the new support. {@link NavMove#MINE_TWO} behaves
 *       like {@link NavMove#MINE} once both breaks are DONE.</li>
 * </ul>
 *
 * <p>M4a/B2a/B2b can <em>plan</em> {@link NavMove#MINE},
 * {@link NavMove#MINE_TWO}, {@link NavMove#PLACE}, {@link NavMove#PILLAR},
 * {@link NavMove#BACKPLACE}, {@link NavMove#PARKOUR_PLACE} and
 * {@link NavMove#DOOR}; {@link NavBlockExecutor} executes them. The live M4b1b2 engine calls
 * {@link #completeBlockOperation(int)} after the executor reports {@code DONE},
 * and only then does this follower treat the waypoint as a movement edge: a
 * completed {@code MINE}/{@code MINE_TWO} behaves like {@code WALK} into the
 * newly cleared cell, a completed {@code PLACE} walks on a level bridge or
 * jumps onto the placed step-up block, a completed {@code BACKPLACE} walks over
 * the new support, a completed {@code DOOR} walks through the opened cell, and
 * a completed {@code PILLAR} jumps to the top of the self-scaffolded block. A
 * {@code BACKPLACE} operation itself waits for the player to move behind the
 * edge; the B4a v2 engine presses back and sneak while
 * {@link NavBlockExecutor#backingOff()} is true (and holds sneak until the
 * placement is confirmed), before this follower is allowed to move. While a block operation is still
 * pending, the follower pauses instead of consuming the waypoint. If no engine
 * has completed the operation, the first tick on that waypoint still reports
 * {@link #REASON_UNSUPPORTED_MOVE}; a mid-tick advance onto an unexecuted block
 * operation pauses safely so the engine can run the executor on the next tick.
 * The follower itself never mines, places or re-plans.
 *
 * <h2>Reports, not recovery</h2>
 * <p>The follower does not replan. It reports one of these reasons:
 * {@code stuck}, {@code off_path}, {@code jump_budget}, or
 * {@code unsupported_move}. A dead player or an open screen sets
 * {@code cancelled} with reason {@code cancelled}. The adapter must stop
 * movement on every terminal report and decide whether to request a new path.
 * Explicit cancellation also uses the {@code cancelled} reason and clears any
 * pending replan report, so the terminal states are mutually exclusive.
 *
 * <h2>PathExecutor guards and splicing</h2>
 * <p>The v2 engine constructs the follower with an optional {@link NavPathGuard}.
 * It then checks Baritone's distance-from-path, per-action timeout, cost
 * verification and (for MINE/PLACE routes) block-rescan guards before emitting
 * movement; a guard reason becomes the ordinary {@code needsReplan} reason.
 * {@link #ticksRemainingInSegment()} exposes the planned remaining ticks for a
 * future 150-tick pre-plan hook, and {@link #trySplice(NavPath)} replaces the
 * tail when a newly planned continuation starts on the current remaining route.
 *
 * <p>Stuck counting starts after the first position sample: the first tick only
 * establishes the baseline, and {@code stuckTicks} stationary samples after it
 * are required before reporting. A jump press or any observed position change
 * resets the counter. A long staircase may exceed the jump budget; M2b2 must
 * evaluate jump-edge count and replan policy before starting such a route.
 *
 * <p>Instances are mutable state machines and are not thread-safe; use one
 * follower per executing route and tick it from one thread.
 */
public final class NavPathFollower {

    /** Replan reason: the player did not move for the configured interval. */
    public static final String REASON_STUCK = "stuck";
    /** Replan reason: the player is farther than the configured distance. */
    public static final String REASON_OFF_PATH = "off_path";
    /** Replan reason: another jump would exceed the configured budget. */
    public static final String REASON_JUMP_BUDGET = "jump_budget";
    /** Replan reason: a planned MINE/PLACE edge has no executor in this stage. */
    public static final String REASON_UNSUPPORTED_MOVE = "unsupported_move";
    /** Terminal reason used by both implicit and explicit cancellation. */
    public static final String REASON_CANCELLED = "cancelled";

    private static final double EPSILON = 1.0e-9;
    private static final double STUCK_DISTANCE_SQUARED = 1.0e-4;
    private static final double JUMP_UP_TAKEOFF_DISTANCE = 0.75;
    private static final double PARKOUR_TAKEOFF_DISTANCE = 0.2;
    private static final double VERTICAL_ARRIVAL_MARGIN = 0.5;
    private static final double SWIM_UP_TRIGGER_DISTANCE = 0.5;
    private static final int NO_JUMP = Integer.MIN_VALUE;

    private NavPath path;
    private List<NavPathNode> nodes;
    private final NavFollowerSettings settings;
    private final NavPathGuard guard;

    private int nodeIndex;
    private int tickCounter;
    private int jumpCount;
    private int lastJumpTick = NO_JUMP;
    private int stationaryTicks;
    private double lastX;
    private double lastY;
    private double lastZ;
    private boolean hasLastPosition;
    private boolean arrived;
    private boolean cancelled;
    private boolean needsReplan;
    private String replanReason;
    /**
     * Waypoint whose MINE/PLACE operation the live executor has completed. It
     * is intentionally a single index: the follower only ever moves forward.
     */
    private int completedBlockOperationIndex = -1;

    /**
     * Creates a follower for one immutable route.
     *
     * <p>An empty path is already arrived and every tick returns
     * {@link NavInput#STOP}. A one-node path targets that node as the final
     * waypoint and must carry no move, because there is no launch waypoint from
     * which a move could originate. A multi-node path starts at the second
     * waypoint; the leading start node is the route's origin, not a destination.
     *
     * @throws NullPointerException if either argument is null
     * @throws IllegalArgumentException if the path has exactly one node whose
     *     move is non-null
     */
    public NavPathFollower(NavPath path, NavFollowerSettings settings) {
        this(path, settings, null);
    }

    /**
     * Creates a follower with Baritone {@code PathExecutor} style guards.
     *
     * <p>The engine passes a non-null {@link NavPathGuard} for v2 routes; the
     * two-argument constructor keeps the historical pure-follower behavior
     * (still used by v1 and by the movement-library tests). The guard is
     * ticked before movement and a non-null reason sets the ordinary
     * {@code needsReplan} state.
     *
     * @param guard optional guard; {@code null} disables the extra checks
     */
    public NavPathFollower(
            NavPath path, NavFollowerSettings settings, NavPathGuard guard) {
        this.path = Objects.requireNonNull(path, "path");
        this.nodes = path.nodes();
        this.settings = Objects.requireNonNull(settings, "settings");
        this.guard = guard;
        if (nodes.isEmpty()) {
            this.arrived = true;
            this.nodeIndex = 0;
        } else if (nodes.size() == 1) {
            if (nodes.get(0).move() != null) {
                throw new IllegalArgumentException(
                        "a single-node path must not carry a move: " + nodes.get(0));
            }
            this.nodeIndex = 0;
        } else {
            this.nodeIndex = 1;
        }
    }

    /**
     * Marks the current target waypoint's MINE/PLACE operation as completed.
     *
     * <p>The live engine calls this only after {@link NavBlockExecutor} returned
     * {@code DONE}, i.e. after the block change was observed through the live
     * world and the remaining route passed revalidation. Calling it for any
     * other index is a no-op; the follower never fabricates completion itself.
     * Idempotent, so the engine may call it on every {@code DONE} tick until the
     * follower consumes the waypoint.
     */
    public void completeBlockOperation(int index) {
        if (index == nodeIndex) {
            completedBlockOperationIndex = index;
        }
    }

    /**
     * Advances the follower by one tick and returns the next input.
     *
     * <p>The player snapshot is only read. After arrival, cancellation, or a
     * replan report, every call returns {@link NavInput#STOP}. A dead player or
     * an open screen is cancelled before any movement or stuck accounting.
     */
    public NavInput tick(NavPlayer player) {
        Objects.requireNonNull(player, "player");
        if (arrived || cancelled || needsReplan) {
            return NavInput.STOP;
        }
        if (player.dead() || player.screenOpen()) {
            cancelled = true;
            replanReason = REASON_CANCELLED;
            return NavInput.STOP;
        }

        tickCounter++;
        if (nodes.isEmpty()) {
            arrived = true;
            return NavInput.STOP;
        }

        NavPathNode target = nodes.get(nodeIndex);
        if (guard != null) {
            String guardReason = guard.tick(
                    player, nodeIndex, nodeIndex == completedBlockOperationIndex);
            if (guardReason != null) {
                needsReplan = true;
                replanReason = guardReason;
                recordPosition(player);
                return NavInput.STOP;
            }
        }
        if (target.move() != null
                && target.move().isBlockOperation()
                && nodeIndex != completedBlockOperationIndex) {
            needsReplan = true;
            replanReason = REASON_UNSUPPORTED_MOVE;
            recordPosition(player);
            return NavInput.STOP;
        }
        double targetX = center(target.x());
        double targetZ = center(target.z());
        double dx = targetX - player.x();
        double dz = targetZ - player.z();
        double horizontal = Math.hypot(dx, dz);
        double dy = target.y() - player.y();

        if (horizontal > settings.offPathDistance()) {
            needsReplan = true;
            replanReason = REASON_OFF_PATH;
            recordPosition(player);
            return NavInput.STOP;
        }

        accountForStuck(player);
        if (needsReplan) {
            return NavInput.STOP;
        }

        while (isReached(player, target, horizontal, dy)) {
            if (nodeIndex == nodes.size() - 1) {
                if (player.onGround() || player.inWater()) {
                    arrived = true;
                    nodeIndex = nodes.size();
                }
                recordPosition(player);
                return NavInput.STOP;
            }
            nodeIndex++;
            target = nodes.get(nodeIndex);
            if (target.move() != null
                    && target.move().isBlockOperation()
                    && nodeIndex != completedBlockOperationIndex) {
                // Pause at the block-operation waypoint instead of consuming it.
                // The engine's NavBlockExecutor starts the operation on the next
                // tick and calls completeBlockOperation() only after a live DONE.
                recordPosition(player);
                return NavInput.STOP;
            }
            targetX = center(target.x());
            targetZ = center(target.z());
            dx = targetX - player.x();
            dz = targetZ - player.z();
            horizontal = Math.hypot(dx, dz);
            dy = target.y() - player.y();
            stationaryTicks = 0;
        }

        if (horizontal > EPSILON) {
            dx /= horizontal;
            dz /= horizontal;
        } else {
            dx = 0.0;
            dz = 0.0;
        }

        NavMove move = target.move();
        boolean jump = false;
        boolean sprint = false;
        if (move != null) {
            switch (move) {
                case WALK -> {
                    // Plain horizontal movement.
                }
                case SPRINT -> sprint = settings.sprintEnabled();
                case JUMP_UP -> {
                    double launchDistance = distanceToNode(player, nodes.get(nodeIndex - 1));
                    if (launchDistance <= JUMP_UP_TAKEOFF_DISTANCE) {
                        jump = requestJump(player, true);
                    }
                }
                case FALL_1, FALL_2, FALL_3, FALL_4 -> {
                    // Walk off the ledge; never jump.
                }
                case SWIM -> {
                    // Horizontal swim, no jump.
                }
                case SWIM_UP -> {
                    boolean needsRise = inWater(player)
                            && target.y() - player.y() > SWIM_UP_TRIGGER_DISTANCE;
                    if (needsRise) {
                        jump = requestJump(player, false);
                    }
                }
                case SWIM_DOWN -> {
                    // Sink/steer down; never jump.
                }
                case PARKOUR_1, PARKOUR_2, PARKOUR_3,
                        PARKOUR_UP_1, PARKOUR_UP_2, PARKOUR_PLACE -> {
                    // A parkour jump in Minecraft requires sprint. Keep this
                    // independent of sprintEnabled, which only suppresses
                    // ordinary SPRINT edges.
                    sprint = true;
                    double launchDistance = distanceToNode(player, nodes.get(nodeIndex - 1));
                    if (launchDistance >= PARKOUR_TAKEOFF_DISTANCE) {
                        jump = requestJump(player, true);
                    }
                }
                case MINE, MINE_TWO -> {
                    // Completed by the block executor before this tick; the
                    // cleared cell (single obstacle or foot+head pair) is now
                    // an ordinary walk destination.
                }
                case PLACE -> {
                    // A completed PLACE is a level bridge or a one-block step-up.
                    // The step-up needs the same launch jump as JUMP_UP; a level
                    // bridge is plain horizontal movement.
                    if (nodeIndex == completedBlockOperationIndex
                            && target.y() - nodes.get(nodeIndex - 1).y() > 0) {
                        double launchDistance = distanceToNode(player, nodes.get(nodeIndex - 1));
                        if (launchDistance <= JUMP_UP_TAKEOFF_DISTANCE) {
                            jump = requestJump(player, true);
                        }
                    }
                }
                case PILLAR -> {
                    // The executor has placed the throwaway block at the source
                    // foot cell; the follower's job is the one-block jump after
                    // the operation and revalidation are DONE.
                    if (nodeIndex == completedBlockOperationIndex) {
                        double launchDistance = distanceToNode(player, nodes.get(nodeIndex - 1));
                        if (launchDistance <= JUMP_UP_TAKEOFF_DISTANCE) {
                            jump = requestJump(player, true);
                        }
                    }
                }
                case BACKPLACE, DOOR -> {
                    // The output of the operation is an ordinary level step:
                    // backplace walks forward over the new support; door walks
                    // through the opened cell. The executor has already
                    // revalidated the live world.
                }
                case LADDER_UP -> {
                    // Press jump while inside the ladder/vine; at the base an
                    // ordinary ground jump starts the climb.
                    jump = requestJump(player, true, true);
                }
                case LADDER_DOWN -> {
                    // Descend the ladder without jumping.
                }
            }
        }

        if (needsReplan) {
            recordPosition(player);
            return NavInput.STOP;
        }
        if (jump) {
            jumpCount++;
            lastJumpTick = tickCounter;
            stationaryTicks = 0;
        }
        recordPosition(player);
        return new NavInput(dx, dz, jump, sprint, false);
    }

    /** True when the empty path or the final waypoint has been completed. */
    public boolean arrived() {
        return arrived;
    }

    /** True after an explicit {@link #cancel()} or a dead/open-screen player. */
    public boolean cancelled() {
        return cancelled;
    }

    /** True when the follower has reported a condition that needs a new path. */
    public boolean needsReplan() {
        return needsReplan;
    }

    /** Replan or cancellation reason, or {@code null} while still on route. */
    public String replanReason() {
        return replanReason;
    }

    /**
     * Index of the current target waypoint, or {@code path.size()} after arrival.
     */
    public int nodeIndex() {
        return nodeIndex;
    }

    /** Number of waypoints from the current target through the end, 0 when done. */
    public int remainingNodes() {
        if (arrived || nodes.isEmpty()) {
            return 0;
        }
        return nodes.size() - nodeIndex;
    }

    /**
     * Cancels the route. Arrival is terminal, so cancelling an already-arrived
     * follower is a no-op. The reason is always {@link #REASON_CANCELLED}.
     */
    public void cancel() {
        if (arrived) {
            return;
        }
        cancelled = true;
        needsReplan = false;
        replanReason = REASON_CANCELLED;
    }

    /**
     * Splices a newly planned continuation onto this route when its first
     * waypoint matches a waypoint at or ahead of the current target.
     *
     * <p>This is the pure half of Baritone's
     * {@code PathingBehavior.splicePath}/{@code PathExecutor.trySplice}: it
     * never plans, it only accepts a continuation whose start is on the current
     * remaining route. The current target keeps its index; the tail is replaced.
     * A follower that has arrived, been cancelled or reported a replan refuses
     * the splice.
     *
     * @return true when the route was replaced
     */
    public boolean trySplice(NavPath next) {
        if (next == null || next.isEmpty() || arrived || cancelled || needsReplan) {
            return false;
        }
        NavPathNode nextStart = next.start();
        for (int index = nodeIndex; index < nodes.size(); index++) {
            NavPathNode here = nodes.get(index);
            if (here.x() == nextStart.x()
                    && here.y() == nextStart.y()
                    && here.z() == nextStart.z()) {
                NavPath combined = path.splice(index, next);
                this.path = combined;
                this.nodes = combined.nodes();
                return true;
            }
        }
        return false;
    }

    /**
     * Estimated ticks left in this segment from the current target to the end,
     * using the planned edge costs. Baritone's {@code planningTickLookahead}
     * is 150 ticks; the v2 engine exposes this value but does not yet start a
     * background pre-plan from it (documented B1 follow-up).
     */
    public double ticksRemainingInSegment() {
        if (arrived || nodes.isEmpty() || nodeIndex >= nodes.size()) {
            return 0.0;
        }
        double total = 0.0;
        for (int index = nodeIndex; index < nodes.size(); index++) {
            total += Math.max(0.0, nodes.get(index).cost());
        }
        return total;
    }

    /** The optional PathExecutor-style guard, or {@code null}. */
    public NavPathGuard guard() {
        return guard;
    }

    /** The immutable source route (replaced only by {@link #trySplice}). */
    public NavPath path() {
        return path;
    }

    /** The immutable settings used by this follower. */
    public NavFollowerSettings settings() {
        return settings;
    }

    private void accountForStuck(NavPlayer player) {
        double x = player.x();
        double y = player.y();
        double z = player.z();
        if (!hasLastPosition) {
            // The first tick only establishes the baseline. A threshold of 1
            // must not report stuck before any stationary interval was seen.
            hasLastPosition = true;
            stationaryTicks = 0;
        } else {
            double deltaX = x - lastX;
            double deltaY = y - lastY;
            double deltaZ = z - lastZ;
            if (deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ
                    < STUCK_DISTANCE_SQUARED) {
                stationaryTicks++;
            } else {
                stationaryTicks = 0;
            }
        }
        lastX = x;
        lastY = y;
        lastZ = z;
        if (stationaryTicks >= settings.stuckTicks()) {
            needsReplan = true;
            replanReason = REASON_STUCK;
        }
    }

    private void recordPosition(NavPlayer player) {
        hasLastPosition = true;
        lastX = player.x();
        lastY = player.y();
        lastZ = player.z();
    }

    /**
     * Requests one jump press. Ground movement requires {@code onGround}; swim-up
     * also accepts an in-water player. The cooldown applies before the budget, so
     * a cooldown wait never burns the budget or reports a replan.
     */
    private boolean requestJump(NavPlayer player, boolean requireGround) {
        return requestJump(player, requireGround, false);
    }

    private boolean requestJump(
            NavPlayer player, boolean requireGround, boolean allowClimbable) {
        if (requireGround) {
            if (!player.onGround() && !(allowClimbable && player.onClimbable())) {
                return false;
            }
        } else if (!player.onGround() && !inWater(player) && !player.onClimbable()) {
            return false;
        }
        if (lastJumpTick != NO_JUMP
                && tickCounter - lastJumpTick < settings.jumpCooldownTicks()) {
            return false;
        }
        if (jumpCount >= settings.jumpBudget()) {
            needsReplan = true;
            replanReason = REASON_JUMP_BUDGET;
            return false;
        }
        return true;
    }

    private boolean isReached(
            NavPlayer player, NavPathNode target, double horizontal, double dy) {
        boolean last = nodeIndex == nodes.size() - 1;
        double tolerance = last
                ? settings.finalTolerance()
                : settings.waypointTolerance();
        if (horizontal > tolerance + EPSILON) {
            return false;
        }
        if (Math.abs(dy) > settings.verticalTolerance() + EPSILON) {
            return false;
        }
        NavMove move = target.move();
        if (move == null) {
            return true;
        }
        if (move == NavMove.JUMP_UP || move == NavMove.PILLAR
                || move == NavMove.SWIM_UP
                || move == NavMove.LADDER_UP
                || move == NavMove.PARKOUR_UP_1
                || move == NavMove.PARKOUR_UP_2) {
            if (dy > VERTICAL_ARRIVAL_MARGIN) {
                return false;
            }
        } else if (move.isFall() || move == NavMove.SWIM_DOWN
                || move == NavMove.LADDER_DOWN) {
            if (dy < -VERTICAL_ARRIVAL_MARGIN) {
                return false;
            }
        }
        if (move == NavMove.JUMP_UP
                || move == NavMove.PILLAR
                || move == NavMove.SWIM_UP
                || move == NavMove.SWIM_DOWN
                || move == NavMove.LADDER_UP
                || move == NavMove.LADDER_DOWN
                || move.isFall()
                || move.isParkour()) {
            return player.onGround() || player.inWater() || player.onClimbable();
        }
        return true;
    }

    private static boolean inWater(NavPlayer player) {
        return player.inWater() && !player.inLava();
    }

    private static double distanceToNode(NavPlayer player, NavPathNode node) {
        double dx = center(node.x()) - player.x();
        double dz = center(node.z()) - player.z();
        return Math.hypot(dx, dz);
    }

    private static double center(int coordinate) {
        return coordinate + 0.5;
    }
}
