package dev.silian.client.nav;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Default {@link CombatNavPlanner}: bounded A* over the shared navigation graph
 * with combat-local terrain and secondary-threat scoring.
 *
 * <p>The ordinary v2 movement graph and its global cost table are not modified.
 * M5 L2 only chooses better combat goal cells and routes:
 *
 * <ul>
 *   <li><b>CHASE</b>: the existing radius-2 {@link NavGoalNear} around the
 *       primary target is kept, but goal cells inside a secondary hostile's body
 *       are rejected. If the direct route crosses a secondary body/attack
 *       envelope, a bounded set of flank goal centres is tried and the route
 *       with the lowest exposure is returned. If no alternative exists the
 *       least-exposed route is still returned; the planner never freezes simply
 *       because two mobs stand together.</li>
 *   <li><b>KITE</b>: the standoff ring (target + away bearing * kite range) is
 *       scored for choke/exit, dead end, deep water, lava/danger and cliff risk.
 *       Dead ends, deep water, hazards, cliff edges and secondary envelopes are
 *       hard-rejected; open cells in the away hemisphere are preferred.
 *       Swimming does not add a new combat mode: a player already in water gets
 *       nearby dry-shore candidates preferred over deep water, and only
 *       existing water edges are used.</li>
 *   <li><b>RETREAT</b>: the same scoring over the conservative retreat ring,
 *       with dead ends and cliff bases rejected. When the player is already far
 *       enough, the existing one-cell own-cell goal is kept; the planner never
 *       walks back toward the target just to reach a nicer cell.</li>
 *   <li><b>HOLD</b>: no goal and no movement, as before. A HOLD inside a choke
 *       is a deliberate melee choice; terrain scoring does not force movement
 *       out of the choke.</li>
 * </ul>
 *
 * <p>Failures are still ordinary no-route answers: if every surviving candidate
 * is unreachable, the planner returns {@code null} and the navigator falls back
 * to local combat movement. A route that merely touches a secondary attack
 * envelope (not its body) is prefer-avoided, not forbidden: this is a bounded
 * heuristic over one immutable snapshot, not a global avoidance field.
 *
 * <p><b>Reference/port.</b> The secondary-body cell rasterisation and
 * per-cell body cost are ported from mineflayer-pathfinder's public
 * {@code Movements.updateCollisionIndex}/{@code getNumEntitiesAt}
 * ({@code entityCost} 1 for ordinary entities and 100 for
 * {@code entitiesToAvoid}); combat keeps only hostile secondaries, so body
 * cells become a hard combat-only obstacle and the attack envelope remains a
 * soft {@link CombatTerrain#pathRisk} score. The bounded choke/dead-end and
 * dry-shore preference are local extensions: none of Baritone,
 * mineflayer-pathfinder, Meteor or LiquidBounce publishes a combat
 * choke/dead-end classifier. The closest reference behaviours are Baritone
 * movement legality/water landing/void safety, Meteor {@code KillAura}'s
 * entity filter/range ordering, and LiquidBounce {@code KillAura}'s
 * scan-range-vs-interaction-range split. Deliberately not ported: Baritone
 * global movement-cost injection (the ordinary v2 graph/cost stays unchanged),
 * mineflayer's cost-based A* (combat uses bounded candidate scoring instead),
 * and Meteor/LiquidBounce speed/velocity/strafe bypass modules (they modify
 * client movement or knockback and are out of scope).
 *
 * <p>The goal uses the player's current foot Y, matching M3a. The bearing is
 * horizontal (X/Z); when the player and target share a horizontal position, the
 * bearing is undefined and this planner deterministically uses {@code +X}.
 * Non-finite or out-of-range coordinates, a dead target, an unloaded goal
 * centre, an invalid start, or any failed search return {@code null}.
 *
 * <p>{@link CombatNavSettings#allowSupportedStart()} is passed to the start-only
 * tolerant {@link AStarPathfinder#find(NavWorld, int, int, int, NavGoal,
 * NavSettings, boolean)} overload. The planner does not inspect live block
 * shapes: M3b must set that flag only when the raw foot block is known to be a
 * partial support, never for a full solid block the player is embedded in.
 *
 * <p>Instances are not thread-safe because {@link AStarPathfinder} stores
 * diagnostic state; use one planner per concurrent route. The default
 * constructor creates a fresh pathfinder.
 */
public final class AStarCombatPlanner implements CombatNavPlanner {

    /** CHASE goal region radius around the target foot cell. */
    public static final int CHASE_GOAL_RADIUS = 2;
    /** KITE and RETREAT goal region radius around the standoff cell. */
    public static final int STANDOFF_GOAL_RADIUS = 1;

    /**
     * Goal searches per plan: the preferred candidate plus at most one
     * alternative. Bounded so a combat plan stays inside the async watchdog.
     */
    static final int MAX_GOAL_SEARCHES = 2;

    /** CHASE flank candidates tried after a risky direct route. */
    static final int MAX_CHASE_FLANK_SEARCHES = 2;

    private static final double BEARING_EPSILON = 1.0e-9;
    private static final double[] ANGLE_OFFSETS = {0.0, 45.0, -45.0, 90.0, -90.0};
    private static final int[][] FLANK_DIRECTIONS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private final AStarPathfinder pathfinder;

    /** Creates a planner with a fresh {@link AStarPathfinder}. */
    public AStarCombatPlanner() {
        this(new AStarPathfinder());
    }

    /** Creates a planner over a caller-supplied pathfinder (tests/diagnostics). */
    public AStarCombatPlanner(AStarPathfinder pathfinder) {
        this.pathfinder = Objects.requireNonNull(pathfinder, "pathfinder");
    }

    @Override
    public NavPath plan(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings) {
        return plan(world, sx, sy, sz, target, mode, settings, List.of());
    }

    @Override
    public NavPath plan(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings,
            List<CombatNavThreat> threats) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(threats, "threats");
        if (mode == CombatNavMode.HOLD || target.dead()) {
            return null;
        }
        if (!NavNode.isRepresentable(sx, sy, sz) || !targetRepresentable(target)) {
            return null;
        }
        List<CombatNavThreat> active =
                relevantThreats(sx, sy, sz, target, settings, threats);
        CombatTerrain terrain = new CombatTerrain(world, settings.toNavSettings());
        return switch (mode) {
            case CHASE -> chase(world, sx, sy, sz, target, settings, active);
            case KITE -> standoff(
                    world, sx, sy, sz, target, settings, active, terrain, CombatNavMode.KITE);
            case RETREAT -> standoff(
                    world, sx, sy, sz, target, settings, active, terrain, CombatNavMode.RETREAT);
            case HOLD -> null;
        };
    }

    /**
     * Keeps only threats near the player or the primary target. The controller
     * already bounds its scan; this additional filter makes
     * {@link CombatNavSettings#secondaryThreatRadius()} authoritative for the
     * planner and lets tests prove a far threat cannot change a route.
     */
    private static List<CombatNavThreat> relevantThreats(
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavSettings settings,
            List<CombatNavThreat> threats) {
        if (threats.isEmpty()) {
            return List.of();
        }
        double radius = settings.secondaryThreatRadius();
        double playerX = sx + 0.5;
        double playerY = sy + 0.5;
        double playerZ = sz + 0.5;
        List<CombatNavThreat> active = new ArrayList<>(threats.size());
        for (CombatNavThreat threat : threats) {
            if (threat == null) {
                continue;
            }
            double playerDistance = threat.distanceTo(playerX, playerY, playerZ);
            double targetDistance = threat.distanceTo(target.x(), target.y(), target.z());
            if (playerDistance <= radius || targetDistance <= radius) {
                active.add(threat);
            }
        }
        return List.copyOf(active);
    }

    private NavPath chase(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavSettings settings,
            List<CombatNavThreat> threats) {
        NavGoal base = chaseGoal(target);
        if (base == null) {
            return null;
        }
        NavWorld planningWorld = planningWorld(world, sx, sy, sz, threats);
        NavGoal directGoal = sightGoal(
                threats.isEmpty() ? base : new ThreatBodyGoal(base, threats),
                // Visibility uses the raw world: a secondary mob body is a
                // planning obstacle, not an opaque wall for sight.
                world,
                target);
        NavPath best = search(planningWorld, sx, sy, sz, directGoal, settings);
        int bestRisk = CombatTerrain.pathRisk(best, threats);
        if (threats.isEmpty() || (best != null && bestRisk == 0)) {
            return best;
        }
        List<FlankCandidate> flanks = chaseFlanks(world, target, threats);
        int attempts = 0;
        for (FlankCandidate flank : flanks) {
            if (attempts >= MAX_CHASE_FLANK_SEARCHES) {
                break;
            }
            NavGoal goal = sightGoal(
                    new ThreatBodyGoal(
                            new NavGoalNear(flank.x, flank.y, flank.z, STANDOFF_GOAL_RADIUS),
                            threats),
                    world,
                    target);
            NavPath path = search(planningWorld, sx, sy, sz, goal, settings);
            attempts++;
            if (path == null) {
                continue;
            }
            int risk = CombatTerrain.pathRisk(path, threats);
            if (best == null || risk < bestRisk) {
                best = path;
                bestRisk = risk;
            }
            if (risk == 0) {
                break;
            }
        }
        return best;
    }

    /**
     * Wraps a CHASE goal so its terminal foot cell must have a real line of
     * sight to the target's eye point. Without this, the radius-2 goal can end
     * on the near side of a wall: the controller then sees {@code hasLos=false}
     * and must melee through the wall (the live 13:45 duel). The goal predicate
     * stays admissible (the heuristic is the delegate's), so A* simply continues
     * searching until it finds a visible cell inside the region, or reports no
     * path and the controller falls back to local movement.
     */
    private static NavGoal sightGoal(
            NavGoal delegate, NavWorld world, CombatNavTarget target) {
        return new SightGoal(delegate, world, target);
    }

    /**
     * Candidate flank centres around the primary target, closest to the player
     * first and ordered by secondary exposure. They are ordinary goal cells in
     * the same bounded capture; no new graph edge or global cost is added.
     */
    private static List<FlankCandidate> chaseFlanks(
            NavWorld world, CombatNavTarget target, List<CombatNavThreat> threats) {
        int targetX = cell(target.x());
        int targetY = cell(target.y());
        int targetZ = cell(target.z());
        List<FlankCandidate> candidates = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int[] direction : FLANK_DIRECTIONS) {
            int x = targetX + direction[0] * CHASE_GOAL_RADIUS;
            int z = targetZ + direction[1] * CHASE_GOAL_RADIUS;
            int y = targetY;
            if (!NavNode.isRepresentable(x, y, z)
                    || !world.isLoaded(x, y, z)
                    || !world.isLoaded(x, y + 1, z)
                    || !seen.add(NavNode.key(x, y, z))) {
                continue;
            }
            int body = CombatTerrain.bodyBlocks(x, y, z, threats);
            int envelope = CombatTerrain.envelopeCount(x, y, z, threats);
            candidates.add(new FlankCandidate(
                    x, y, z, body, envelope, distanceSquared(x, z, target)));
        }
        candidates.sort(Comparator
                .comparingInt(FlankCandidate::bodyBlocks)
                .thenComparingInt(FlankCandidate::envelope)
                .thenComparingDouble(FlankCandidate::distanceSquared)
                .thenComparingInt(FlankCandidate::x)
                .thenComparingInt(FlankCandidate::z));
        return candidates;
    }

    private NavPath standoff(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavSettings settings,
            List<CombatNavThreat> threats,
            CombatTerrain terrain,
            CombatNavMode mode) {
        CombatTerrain.CellFacts start = terrain.facts(sx, sy, sz);
        List<GoalChoice> choices =
                goalChoices(world, terrain, sx, sy, sz, target, settings, threats, mode, start);
        if (choices.isEmpty()) {
            return null;
        }
        NavWorld planningWorld = planningWorld(world, sx, sy, sz, threats);
        NavPath best = null;
        int bestRisk = Integer.MAX_VALUE;
        int searches = 0;
        for (GoalChoice choice : choices) {
            if (searches >= MAX_GOAL_SEARCHES) {
                break;
            }
            NavGoal goal = new NavGoalNear(
                    choice.x, choice.y, choice.z,
                    choice.primary ? STANDOFF_GOAL_RADIUS : 0);
            NavPath path = search(planningWorld, sx, sy, sz, goal, settings);
            searches++;
            if (path == null) {
                continue;
            }
            int risk = CombatTerrain.pathRisk(path, threats);
            if (best == null || risk < bestRisk) {
                best = path;
                bestRisk = risk;
            }
            if (risk == 0) {
                break;
            }
        }
        return best;
    }

    private static List<GoalChoice> goalChoices(
            NavWorld world,
            CombatTerrain terrain,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavSettings settings,
            List<CombatNavThreat> threats,
            CombatNavMode mode,
            CombatTerrain.CellFacts start) {
        boolean startInWater = start.water();
        boolean retreatSatisfied = mode == CombatNavMode.RETREAT
                && target.horizontalDistanceTo(sx + 0.5, sz + 0.5)
                        >= settings.retreatDistance();
        double preferredRange = mode == CombatNavMode.KITE
                ? settings.kiteRange()
                : settings.retreatDistance();
        double ringRadius = mode == CombatNavMode.KITE
                ? settings.kiteRange()
                : settings.retreatDistance() + 2.0 * STANDOFF_GOAL_RADIUS;

        List<GoalChoice> choices = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        if (retreatSatisfied) {
            addChoice(
                    world, terrain, choices, seen, sx, sy, sz, true,
                    angleTo(sx, sz, target), preferredRange,
                    target, mode, startInWater, threats);
        } else {
            double playerX = sx + 0.5;
            double playerZ = sz + 0.5;
            double dx = playerX - target.x();
            double dz = playerZ - target.z();
            double length = Math.hypot(dx, dz);
            if (length < BEARING_EPSILON) {
                dx = 1.0;
                dz = 0.0;
                length = 1.0;
            }
            double baseAngle = Math.atan2(dz / length, dx / length);
            for (double offsetDegrees : ANGLE_OFFSETS) {
                double angle = baseAngle + Math.toRadians(offsetDegrees);
                double goalX = target.x() + Math.cos(angle) * ringRadius;
                double goalZ = target.z() + Math.sin(angle) * ringRadius;
                Integer gx = cell(goalX);
                Integer gz = cell(goalZ);
                if (gx == null || gz == null) {
                    continue;
                }
                addChoice(
                        world, terrain, choices, seen, gx, sy, gz, offsetDegrees == 0.0,
                        baseAngle, preferredRange, target, mode, startInWater, threats);
            }
        }
        if (startInWater && !retreatSatisfied) {
            addShoreChoices(
                    world, terrain, choices, seen, sx, sy, sz, target, settings, threats, mode);
        }
        choices.sort(Comparator
                .comparingInt(GoalChoice::score)
                .thenComparing(GoalChoice::primary, Comparator.reverseOrder())
                .thenComparingInt(GoalChoice::x)
                .thenComparingInt(GoalChoice::y)
                .thenComparingInt(GoalChoice::z));
        return choices;
    }

    private static void addChoice(
            NavWorld world,
            CombatTerrain terrain,
            List<GoalChoice> choices,
            Set<Long> seen,
            int x,
            int y,
            int z,
            boolean primary,
            double baseAngle,
            double preferredRange,
            CombatNavTarget target,
            CombatNavMode mode,
            boolean startInWater,
            List<CombatNavThreat> threats) {
        if (!NavNode.isRepresentable(x, y, z)) {
            return;
        }
        CombatTerrain.CellFacts facts = terrain.facts(x, y, z);
        if (!CombatTerrain.acceptableStandoffGoal(facts)) {
            return;
        }
        if (CombatTerrain.threatened(x, y, z, threats)) {
            return;
        }
        if (mode == CombatNavMode.KITE
                && !CombatTerrain.hasLineOfSight(world, x, y, z, target)) {
            // A KITE stand cell that cannot see the target cannot shoot from
            // there; keep looking for a visible ring cell instead of ending
            // the route behind the same wall.
            return;
        }
        if (!seen.add(NavNode.key(x, y, z))) {
            return;
        }
        double distance = target.horizontalDistanceTo(x + 0.5, z + 0.5);
        int score = terrain.goalPenalty(facts, startInWater);
        score += anglePenalty(x, z, target, baseAngle, mode, preferredRange);
        double distancePenalty = mode == CombatNavMode.KITE
                ? Math.abs(distance - preferredRange) * 2.0
                : Math.max(0.0, preferredRange - distance) * 4.0;
        score += (int) Math.round(distancePenalty);
        choices.add(new GoalChoice(x, y, z, score, primary));
    }

    /**
     * Adds nearby dry shore cells only when the player is already swimming. This
     * is a preference inside the existing water movement: no swim combat mode is
     * introduced, and a deep-water goal is never accepted.
     */
    private static void addShoreChoices(
            NavWorld world,
            CombatTerrain terrain,
            List<GoalChoice> choices,
            Set<Long> seen,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavSettings settings,
            List<CombatNavThreat> threats,
            CombatNavMode mode) {
        for (int dx = -CombatTerrain.LOCAL_RADIUS; dx <= CombatTerrain.LOCAL_RADIUS; dx++) {
            for (int dz = -CombatTerrain.LOCAL_RADIUS; dz <= CombatTerrain.LOCAL_RADIUS; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    int x = sx + dx;
                    int y = sy + dy;
                    int z = sz + dz;
                    if (!NavNode.isRepresentable(x, y, z)
                            || CombatTerrain.threatened(x, y, z, threats)) {
                        continue;
                    }
                    CombatTerrain.CellFacts facts = terrain.facts(x, y, z);
                    if (!facts.dryStandable() || !facts.shore()
                            || !CombatTerrain.acceptableStandoffGoal(facts)) {
                        continue;
                    }
                    double distance = target.horizontalDistanceTo(x + 0.5, z + 0.5);
                    if (mode == CombatNavMode.KITE
                            && (Math.abs(distance - settings.kiteRange()) > 4.0
                                    || !CombatTerrain.hasLineOfSight(
                                            world, x, y, z, target))) {
                        continue;
                    }
                    if (mode == CombatNavMode.RETREAT
                            && distance < settings.retreatDistance() - 2.0) {
                        continue;
                    }
                    if (!seen.add(NavNode.key(x, y, z))) {
                        continue;
                    }
                    int score = terrain.goalPenalty(facts, true);
                    choices.add(new GoalChoice(x, y, z, score, false));
                }
            }
        }
    }

    private static int anglePenalty(
            int x,
            int z,
            CombatNavTarget target,
            double baseAngle,
            CombatNavMode mode,
            double preferredRange) {
        double distance = target.horizontalDistanceTo(x + 0.5, z + 0.5);
        double bearing = Math.atan2(z + 0.5 - target.z(), x + 0.5 - target.x());
        double difference = Math.abs(normalizeRadians(bearing - baseAngle));
        int steps = (int) Math.round(Math.toDegrees(difference) / 45.0);
        int penalty = steps * 4;
        if (mode == CombatNavMode.RETREAT && distance + 2.0 < preferredRange) {
            penalty += 8;
        }
        return penalty;
    }

    private static double angleTo(int x, int z, CombatNavTarget target) {
        return Math.atan2(z + 0.5 - target.z(), x + 0.5 - target.x());
    }

    /**
     * Combat-only planning view: a secondary body is treated as a solid
     * obstacle so A* routes around it. This is not a global navigation change
     * and not a cost hack: the ordinary v2 engine and its cost table never see
     * this wrapper, and the constraint exists only for the current combat plan.
     * If the player is already inside a secondary body (adjacent mob), the raw
     * world is kept so a retreat can still start instead of failing every tick.
     */
    private static NavWorld planningWorld(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            List<CombatNavThreat> threats) {
        if (threats.isEmpty()
                || CombatTerrain.bodyBlocks(sx, sy, sz, threats) > 0) {
            return world;
        }
        return new ThreatBodyWorld(world, threats);
    }

    private NavPath search(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            NavGoal goal,
            CombatNavSettings settings) {
        NavResult result = pathfinder.find(
                world,
                sx,
                sy,
                sz,
                goal,
                settings.toNavSettings(),
                settings.allowSupportedStart());
        return result.found() ? result.path() : null;
    }

    private static boolean targetRepresentable(CombatNavTarget target) {
        Integer x = cell(target.x());
        Integer y = cell(target.y());
        Integer z = cell(target.z());
        return x != null && y != null && z != null
                && NavNode.isRepresentable(x, y, z);
    }

    private static NavGoal chaseGoal(CombatNavTarget target) {
        Integer x = cell(target.x());
        Integer y = cell(target.y());
        Integer z = cell(target.z());
        if (x == null || y == null || z == null
                || !NavNode.isRepresentable(x, y, z)) {
            return null;
        }
        return new NavGoalNear(x, y, z, CHASE_GOAL_RADIUS);
    }

    /**
     * Floors a world coordinate to its cell, or returns {@code null} when the
     * value cannot be represented as an {@code int}.
     */
    private static Integer cell(double value) {
        if (!Double.isFinite(value)) {
            return null;
        }
        double floored = Math.floor(value);
        if (floored < Integer.MIN_VALUE || floored > Integer.MAX_VALUE) {
            return null;
        }
        return (int) floored;
    }

    private static double distanceSquared(int x, int z, CombatNavTarget target) {
        double dx = x + 0.5 - target.x();
        double dz = z + 0.5 - target.z();
        return dx * dx + dz * dz;
    }

    private static double normalizeRadians(double radians) {
        while (radians > Math.PI) {
            radians -= 2.0 * Math.PI;
        }
        while (radians < -Math.PI) {
            radians += 2.0 * Math.PI;
        }
        return radians;
    }

    /** Goal predicate wrapper that rejects secondary body-blocked cells. */
    private static final class ThreatBodyGoal implements NavGoal {
        private final NavGoal delegate;
        private final List<CombatNavThreat> threats;

        private ThreatBodyGoal(NavGoal delegate, List<CombatNavThreat> threats) {
            this.delegate = delegate;
            this.threats = threats;
        }

        @Override
        public boolean isGoal(NavNode node) {
            return delegate.isGoal(node)
                    && CombatTerrain.bodyBlocks(node.x, node.y, node.z, threats) == 0;
        }

        @Override
        public double heuristic(NavNode node) {
            return delegate.heuristic(node);
        }

        @Override
        public boolean isValidTarget(NavWorld world, NavSettings settings) {
            return delegate.isValidTarget(world, settings);
        }
    }

    /**
     * Goal predicate wrapper that requires the terminal cell to actually see
     * the target. The delegate still owns the region and heuristic, so this is
     * a filter over the same search, not a second planner.
     */
    private static final class SightGoal implements NavGoal {
        private final NavGoal delegate;
        private final NavWorld world;
        private final CombatNavTarget target;

        private SightGoal(NavGoal delegate, NavWorld world, CombatNavTarget target) {
            this.delegate = delegate;
            this.world = world;
            this.target = target;
        }

        @Override
        public boolean isGoal(NavNode node) {
            return delegate.isGoal(node)
                    && CombatTerrain.hasLineOfSight(
                            world, node.x, node.y, node.z, target);
        }

        @Override
        public double heuristic(NavNode node) {
            return delegate.heuristic(node);
        }

        @Override
        public boolean isValidTarget(NavWorld world, NavSettings settings) {
            return delegate.isValidTarget(world, settings);
        }
    }

    /** Read-only world view that reports a secondary body as solid. */
    private static final class ThreatBodyWorld implements NavWorld {
        private final NavWorld delegate;
        private final List<CombatNavThreat> threats;

        private ThreatBodyWorld(NavWorld delegate, List<CombatNavThreat> threats) {
            this.delegate = delegate;
            this.threats = threats;
        }

        @Override
        public NavBlockKind kindAt(int x, int y, int z) {
            if (CombatTerrain.bodyBlocks(x, y, z, threats) > 0) {
                return NavBlockKind.SOLID;
            }
            return delegate.kindAt(x, y, z);
        }

        @Override
        public boolean isLoaded(int x, int y, int z) {
            return delegate.isLoaded(x, y, z);
        }

        @Override
        public int minY() {
            return delegate.minY();
        }

        @Override
        public int maxY() {
            return delegate.maxY();
        }

        @Override
        public boolean canBreak(int x, int y, int z) {
            return CombatTerrain.bodyBlocks(x, y, z, threats) == 0
                    && delegate.canBreak(x, y, z);
        }

        @Override
        public double breakCost(int x, int y, int z) {
            return delegate.breakCost(x, y, z);
        }

        @Override
        public boolean canPlace(int x, int y, int z) {
            return delegate.canPlace(x, y, z);
        }

        @Override
        public boolean canPlacePillar(int x, int y, int z) {
            return delegate.canPlacePillar(x, y, z);
        }

        @Override
        public double placeCost(int x, int y, int z) {
            return delegate.placeCost(x, y, z);
        }

        @Override
        public boolean isProtected(int x, int y, int z) {
            return delegate.isProtected(x, y, z);
        }
    }

    private record FlankCandidate(
            int x, int y, int z, int bodyBlocks, int envelope, double distanceSquared) {}

    private record GoalChoice(int x, int y, int z, int score, boolean primary) {}
}
