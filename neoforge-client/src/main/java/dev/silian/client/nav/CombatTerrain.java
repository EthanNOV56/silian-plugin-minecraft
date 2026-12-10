package dev.silian.client.nav;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure local terrain facts for combat goal and retreat selection (M5 L2).
 *
 * <p>The class reads one immutable {@link NavWorld} snapshot through the shared
 * {@link NavStanding} rules. It never mutates the world, never loads a chunk and
 * never changes the ordinary v2 A* graph: it only answers questions about a
 * candidate goal cell or a planned route. The v2 engine and the global movement
 * cost table stay untouched.
 *
 * <p>Facts:
 *
 * <ul>
 *   <li><b>choke</b>: a standable cell with at most two cardinal standable
 *       neighbours. A one-wide corridor, a doorway and a corner are chokes.
 *       CHASE and HOLD may use a choke; the melee policy can exploit it.</li>
 *   <li><b>dead end</b>: a choke with at most one exit, or a locally enclosed
 *       standable pocket (bounded flood fill that exhausts before the search
 *       rim). RETREAT and KITE do not choose a dead end as their goal.</li>
 *   <li><b>deep water</b>: a valid water node whose cell below is also water.
 *       Shallow surface water and dry shore are distinct; RETREAT/KITE never
 *       choose deep water, and water combat prefers a dry shore over shallow
 *       water.</li>
 *   <li><b>lava/danger</b>: lava, fire, cactus, powder snow or an unloaded
 *       neighbour on the foot/head level. Goal selection rejects these.</li>
 *   <li><b>cliff risk</b>: a standable cell adjacent to a drop deeper than the
 *       configured {@link NavSettings#maxFallBlocks()}, or at the base of a
 *       three-block-high wall (a cliff/overhang face). RETREAT/KITE avoid it;
 *       CHASE is allowed to approach a target there.</li>
 *   <li><b>shore</b>: a dry standable cell horizontally adjacent to water, used
 *       only to prefer land when the player is already swimming.</li>
 * </ul>
 *
 * <p><b>Reference/port.</b> The hazard set follows Baritone's public
 * {@code MovementHelper.avoidWalkingInto} list (liquid, magma, cactus, fire,
 * web, end portal) mapped onto the coarse {@link NavBlockKind} taxonomy; the
 * adapter maps fire/cactus/powder snow to {@link NavBlockKind#DANGER}, while
 * magma/web have no dedicated coarse kind. The deep-vs-shallow water split
 * follows Baritone {@code MovementDescend}'s water-landing rule (there must be
 * a walkable block below the water and flowing water is rejected) and
 * {@code MovementParkour}'s "can't jump out of water" rule; the local M2 swim
 * model still owns actual water edges. The cliff/drop check follows the
 * 4-block {@code maxDropDown}/{@code maxFallHeight} reference (the local budget
 * is {@link NavSettings#maxFallBlocks()}, 0..4) and LiquidBounce
 * {@code TargetStrafe}'s void/fall safety idea. The bounded choke/dead-end
 * flood has no direct equivalent in Baritone, mineflayer-pathfinder or
 * LiquidBounce; it is a local heuristic built only on Baritone-style movement
 * legality, not a port. See the class-level AStarCombatPlanner reference note
 * for the entity-cost port.
 *
 * <p>The bounded checks are deliberately local and conservative. They are not a
 * global cave/terrain map: a corridor longer than
 * {@value #LOCAL_RADIUS} blocks is treated as open because the bounded flood
 * reaches its rim, and a "dead end" is a local fact, not a proof of global
 * enclosure. This matches the M3a/M3c bounded planner contract and keeps every
 * decision deterministic and cheap.
 *
 * <p>Instances cache facts per foot cell and are not thread-safe. The default
 * planner creates one per plan call on the worker thread.
 */
final class CombatTerrain {

    /** Bounded flood radius used for the local dead-end/open test. */
    static final int LOCAL_RADIUS = 6;

    private static final int[][] CARDINALS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}
    };

    private static final int[][] NEIGHBOURS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private final NavWorld world;
    private final NavSettings settings;
    private final Map<Long, CellFacts> cache = new HashMap<>();

    /** Creates a terrain view over one immutable world snapshot. */
    CombatTerrain(NavWorld world, NavSettings settings) {
        this.world = world;
        this.settings = settings;
    }

    /**
     * Immutable terrain facts for one foot cell.
     *
     * @param x foot X
     * @param y foot Y
     * @param z foot Z
     * @param loaded whether the foot and head cells are loaded
     * @param standable whether the dry standing rule accepts the cell
     * @param water whether the swimming rule accepts the cell
     * @param deepWater water node with water directly below
     * @param hazard lava/fire/cactus/powder-snow/unloaded neighbour
     * @param deadEnd local dead end (at most one exit or enclosed pocket)
     * @param choke one-wide passage with more than one exit but at most two
     *     cardinal neighbours
     * @param cliff adjacent over-max drop or base of a three-block wall
     * @param shore dry standable cell horizontally adjacent to water
     * @param degree cardinal standable neighbours (0 when not standable)
     */
    record CellFacts(
            int x,
            int y,
            int z,
            boolean loaded,
            boolean standable,
            boolean water,
            boolean deepWater,
            boolean hazard,
            boolean deadEnd,
            boolean choke,
            boolean cliff,
            boolean shore,
            int degree) {

        /** True when a dry standable or swimming cell may terminate a route. */
        boolean navigable() {
            return standable || water;
        }

        /** True for a dry cell that can be the preferred land goal. */
        boolean dryStandable() {
            return standable && !water;
        }
    }

    /** Returns cached facts for one cell. */
    CellFacts facts(int x, int y, int z) {
        if (!NavNode.isRepresentable(x, y, z)) {
            return new CellFacts(
                    x, y, z, false, false, false, false, true,
                    false, false, false, false, 0);
        }
        long key = NavNode.key(x, y, z);
        CellFacts cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        CellFacts computed = computeFacts(x, y, z);
        cache.put(key, computed);
        return computed;
    }

    private CellFacts computeFacts(int x, int y, int z) {
        boolean loaded = world.isLoaded(x, y, z) && world.isLoaded(x, y + 1, z);
        if (!loaded) {
            return new CellFacts(
                    x, y, z, false, false, false, false, true,
                    false, false, false, false, 0);
        }
        boolean standable = NavStanding.isStandable(world, x, y, z, settings);
        boolean water = NavStanding.isWaterNode(world, x, y, z, settings);
        NavBlockKind below = world.kindAt(x, y - 1, z);
        boolean deepWater = water && below == NavBlockKind.WATER;
        boolean hazard = hardHazard(world.kindAt(x, y, z))
                || hardHazard(world.kindAt(x, y + 1, z))
                || hardHazard(below)
                || hazardAdjacent(x, y, z);
        int degree = standable ? cardinalDegrees(x, y, z) : 0;
        boolean deadEnd = standable && (degree <= 1 || !openContinuation(x, y, z));
        boolean choke = standable && degree <= 2 && !deadEnd;
        boolean cliff = standable && cliffRisk(x, y, z);
        boolean shore = standable && waterAdjacent(x, y, z);
        return new CellFacts(
                x, y, z, true, standable, water, deepWater, hazard,
                deadEnd, choke, cliff, shore, degree);
    }

    /**
     * Returns a score addition for using this cell as a KITE/RETREAT goal.
     * Lower is better. Callers still hard-reject the conditions that must never
     * become a goal (deep water, hazard, dead end, cliff, threat envelope).
     */
    int goalPenalty(CellFacts facts, boolean startInWater) {
        if (!facts.navigable()) {
            return 10_000;
        }
        int penalty = 0;
        if (facts.deepWater()) {
            penalty += 1_000;
        }
        if (facts.hazard()) {
            penalty += 1_000;
        }
        if (facts.deadEnd()) {
            penalty += 100;
        }
        if (facts.cliff()) {
            penalty += 100;
        }
        if (facts.choke()) {
            penalty += 6;
        }
        if (!startInWater) {
            return penalty + (facts.water() ? 12 : 0);
        }
        if (facts.dryStandable() && facts.shore()) {
            penalty -= 20;
        } else if (facts.dryStandable()) {
            penalty -= 10;
        } else if (facts.water() && !facts.deepWater()) {
            penalty += 4;
        }
        return penalty;
    }

    /**
     * True when a KITE/RETREAT goal may use this cell: navigable, no hard
     * hazard, not deep water, not a dead end and not below/next to a cliff.
     */
    static boolean acceptableStandoffGoal(CellFacts facts) {
        return facts.navigable()
                && !facts.hazard()
                && !facts.deepWater()
                && !facts.deadEnd()
                && !facts.cliff();
    }

    /**
     * True when the route cell lies inside a threat body or attack envelope.
     */
    static boolean threatened(int x, int y, int z, List<CombatNavThreat> threats) {
        if (threats == null) {
            return false;
        }
        for (CombatNavThreat threat : threats) {
            if (threat != null && threat.covers(x, y, z, 0.0)) {
                return true;
            }
        }
        return false;
    }

    /** Counts threats whose body blocks the cell. */
    static int bodyBlocks(int x, int y, int z, List<CombatNavThreat> threats) {
        if (threats == null) {
            return 0;
        }
        int count = 0;
        for (CombatNavThreat threat : threats) {
            if (threat != null && threat.bodyBlocks(x, y, z)) {
                count++;
            }
        }
        return count;
    }

    /** Counts threats whose body or attack envelope covers the cell. */
    static int envelopeCount(int x, int y, int z, List<CombatNavThreat> threats) {
        if (threats == null) {
            return 0;
        }
        int count = 0;
        for (CombatNavThreat threat : threats) {
            if (threat != null && threat.covers(x, y, z, 0.0)) {
                count++;
            }
        }
        return count;
    }

    /** Conservative eye height used for a goal-cell visibility ray. */
    static final double EYE_HEIGHT = 1.62;
    /** Hard bound for the visibility DDA; the combat capture is at most 24. */
    static final int MAX_SIGHT_STEPS = 96;

    /**
     * Pure line-of-sight fact between a foot cell and the target's eye point.
     *
     * <p>Used by the combat goal wrappers so CHASE/KITE do not end on a cell
     * that cannot actually see the target. The ray is the same bounded
     * voxel traversal rule as the navigation DDA: every entered cell except
     * the target's own cell must be dry/environment-passable. Water is treated
     * as transparent (an arrow can cross it), leaves are already mapped to
     * {@link NavBlockKind#PASSABLE} by the client adapter. This is a planning
     * fact only; it never changes the global v2 graph or cost table.
     */
    static boolean hasLineOfSight(
            NavWorld world, int fromX, int fromY, int fromZ, CombatNavTarget target) {
        if (world == null || target == null) {
            return false;
        }
        double startX = fromX + 0.5;
        double startY = fromY + EYE_HEIGHT;
        double startZ = fromZ + 0.5;
        double endX = target.x();
        double endY = target.y() + EYE_HEIGHT;
        double endZ = target.z();
        double dx = endX - startX;
        double dy = endY - startY;
        double dz = endZ - startZ;
        if (dx * dx + dy * dy + dz * dz < 1.0E-9) {
            return true;
        }
        int targetCellX = floor(target.x());
        int targetCellY = floor(target.y() + EYE_HEIGHT);
        int targetCellZ = floor(target.z());
        if (!world.isLoaded(targetCellX, targetCellY, targetCellZ)) {
            // The bounded capture may not contain the target's eye cell (for
            // example a synthetic floating target in a unit test). Visibility
            // is unknowable rather than blocked; let the goal stay admissible
            // and let the live target's hasLos fact gate the actual style.
            return true;
        }
        int x = floor(startX);
        int y = floor(startY);
        int z = floor(startZ);
        if (x == targetCellX && y == targetCellY && z == targetCellZ) {
            return true;
        }
        int stepX = Integer.compare(targetCellX, x);
        int stepY = Integer.compare(targetCellY, y);
        int stepZ = Integer.compare(targetCellZ, z);
        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);
        double tMaxX = stepX == 0
                ? Double.POSITIVE_INFINITY
                : Math.abs((stepX > 0 ? x + 1.0 - startX : startX - x) / dx);
        double tMaxY = stepY == 0
                ? Double.POSITIVE_INFINITY
                : Math.abs((stepY > 0 ? y + 1.0 - startY : startY - y) / dy);
        double tMaxZ = stepZ == 0
                ? Double.POSITIVE_INFINITY
                : Math.abs((stepZ > 0 ? z + 1.0 - startZ : startZ - z) / dz);
        for (int step = 0; step < MAX_SIGHT_STEPS; step++) {
            double t = Math.min(Math.min(tMaxX, tMaxY), tMaxZ);
            if (!Double.isFinite(t) || t > 1.0 + 1.0E-9) {
                return false;
            }
            if (tMaxX <= t + 1.0E-12) {
                x += stepX;
                tMaxX += tDeltaX;
            }
            if (tMaxY <= t + 1.0E-12) {
                y += stepY;
                tMaxY += tDeltaY;
            }
            if (tMaxZ <= t + 1.0E-12) {
                z += stepZ;
                tMaxZ += tDeltaZ;
            }
            if (x == targetCellX && y == targetCellY && z == targetCellZ) {
                return true;
            }
            if (!world.isLoaded(x, y, z)) {
                return false;
            }
            NavBlockKind kind = world.kindAt(x, y, z);
            if (!kind.isPassable() && !kind.isWater()) {
                return false;
            }
        }
        return false;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    /**
     * Cumulative route peril: a body-blocked node costs
     * {@value #BODY_BLOCK_WEIGHT} and an attack-envelope node costs one. The
     * start node is ignored because the player is already there; every other
     * waypoint is scored.
     */
    static int pathRisk(NavPath path, List<CombatNavThreat> threats) {
        if (path == null || threats == null || threats.isEmpty()) {
            return 0;
        }
        int risk = 0;
        List<NavPathNode> nodes = path.nodes();
        for (int index = 1; index < nodes.size(); index++) {
            NavPathNode node = nodes.get(index);
            if (bodyBlocks(node.x(), node.y(), node.z(), threats) > 0) {
                risk += BODY_BLOCK_WEIGHT;
            } else {
                risk += envelopeCount(node.x(), node.y(), node.z(), threats);
            }
        }
        return risk;
    }

    /**
     * Weight of one body-blocked route node in {@link #pathRisk}, ported from
     * mineflayer-pathfinder's public {@code entityCost} 100 for an avoided
     * entity ({@link CombatNavThreat#ENTITY_BODY_COST}).
     */
    static final int BODY_BLOCK_WEIGHT = CombatNavThreat.ENTITY_BODY_COST;

    /** Number of route nodes inside a threat body. */
    static int bodyBlockedNodes(NavPath path, List<CombatNavThreat> threats) {
        if (path == null || threats == null || threats.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (NavPathNode node : path.nodes()) {
            if (bodyBlocks(node.x(), node.y(), node.z(), threats) > 0) {
                count++;
            }
        }
        return count;
    }

    private int cardinalDegrees(int x, int y, int z) {
        int degree = 0;
        for (int[] direction : CARDINALS) {
            if (NavStanding.isStandable(
                    world, x + direction[0], y, z + direction[1], settings)) {
                degree++;
            }
        }
        return degree;
    }

    /**
     * Bounded flood fill over same-level standable cells. Reaching the local
     * search rim means there is continuation beyond the sampled pocket; an
     * exhausted fill means the player is locally enclosed.
     */
    private boolean openContinuation(int x, int y, int z) {
        int size = LOCAL_RADIUS * 2 + 1;
        boolean[][] visited = new boolean[size][size];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        visited[LOCAL_RADIUS][LOCAL_RADIUS] = true;
        queue.add(new int[] {0, 0});
        while (!queue.isEmpty()) {
            int[] offset = queue.removeFirst();
            int dx = offset[0];
            int dz = offset[1];
            if (Math.max(Math.abs(dx), Math.abs(dz)) >= LOCAL_RADIUS) {
                return true;
            }
            for (int[] direction : CARDINALS) {
                int nx = dx + direction[0];
                int nz = dz + direction[1];
                if (Math.abs(nx) > LOCAL_RADIUS
                        || Math.abs(nz) > LOCAL_RADIUS
                        || visited[nx + LOCAL_RADIUS][nz + LOCAL_RADIUS]) {
                    continue;
                }
                if (!NavStanding.isStandable(
                        world, x + nx, y, z + nz, settings)) {
                    continue;
                }
                visited[nx + LOCAL_RADIUS][nz + LOCAL_RADIUS] = true;
                queue.addLast(new int[] {nx, nz});
            }
        }
        return false;
    }

    private boolean cliffRisk(int x, int y, int z) {
        int maxFall = Math.min(settings.maxFallBlocks(), 4);
        for (int[] direction : NEIGHBOURS) {
            int nx = x + direction[0];
            int nz = z + direction[1];
            if (!world.isLoaded(nx, y, nz) || !world.isLoaded(nx, y + 1, nz)) {
                continue;
            }
            if (!world.kindAt(nx, y, nz).isPassable()
                    || !world.kindAt(nx, y + 1, nz).isPassable()) {
                continue;
            }
            boolean supported = false;
            for (int drop = 1; drop <= maxFall + 1; drop++) {
                int level = y - drop;
                if (level < world.minY() || !world.isLoaded(nx, level, nz)) {
                    break;
                }
                NavBlockKind kind = world.kindAt(nx, level, nz);
                if (kind == NavBlockKind.SOLID
                        || kind == NavBlockKind.WATER
                        || kind.isDangerous()) {
                    supported = true;
                    break;
                }
            }
            if (!supported) {
                return true;
            }
        }
        // Base of a three-block-high wall: a cliff/overhang face. This is a
        // local proxy for "do not retreat under the cliff"; CHASE ignores it.
        for (int[] direction : CARDINALS) {
            int nx = x + direction[0];
            int nz = z + direction[1];
            if (!world.isLoaded(nx, y + 3, nz)) {
                continue;
            }
            if (world.kindAt(nx, y + 1, nz) == NavBlockKind.SOLID
                    && world.kindAt(nx, y + 2, nz) == NavBlockKind.SOLID
                    && world.kindAt(nx, y + 3, nz) == NavBlockKind.SOLID) {
                return true;
            }
        }
        return false;
    }

    private boolean waterAdjacent(int x, int y, int z) {
        for (int[] direction : NEIGHBOURS) {
            int nx = x + direction[0];
            int nz = z + direction[1];
            if (world.isLoaded(nx, y, nz)
                    && world.kindAt(nx, y, nz) == NavBlockKind.WATER) {
                return true;
            }
        }
        return false;
    }

    private boolean hazardAdjacent(int x, int y, int z) {
        for (int[] direction : NEIGHBOURS) {
            int nx = x + direction[0];
            int nz = z + direction[1];
            if (!world.isLoaded(nx, y, nz) || !world.isLoaded(nx, y + 1, nz)) {
                return true;
            }
            if (hardHazard(world.kindAt(nx, y, nz))
                    || hardHazard(world.kindAt(nx, y + 1, nz))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hardHazard(NavBlockKind kind) {
        return kind.isDangerous();
    }
}
