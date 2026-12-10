package dev.silian.client;

import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavTunnelRules;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Pure 1x2 tunnel geometry planner.
 *
 * <p>It translates one caller-supplied direction/length into a bounded list of
 * primitive steps, starting at the current player foot. It never decides a
 * direction, length, site or branch; those remain L1/L0 policy. It also never
 * executes a break or place, starts navigation, touches input or mutates the
 * snapshot.
 *
 * <p>The plan reuses the existing v2 block-operation authority:
 * {@link ClientNavWorld#canBreak} for break eligibility/cost facts,
 * {@link NavTunnelRules} (which delegates to the same {@code NavStanding} rules
 * as MINE/MINE_TWO) for post-removal standability and danger adjacency, the
 * existing exposed-face and pure LOS helpers, and {@link ReachReturnPath} for
 * the bounded return proof. A corridor cell is exactly foot+head at the
 * starting Y; the support under it is only inspected, never broken. A missing
 * support, fluid, falling block, unloaded cell, unbreakable/critical block,
 * out-of-reach face or non-standable result stops the plan before an illegal
 * step is emitted.
 *
 * <p>Reference behaviour (clean-room): Baritone {@code MineProcess} scans only
 * loaded chunks, prunes lava/unbreakable positions, optionally requires exposed
 * ores and reuses {@code MovementTraverse}'s two-cell MINE shape; mineflayer
 * collectblock only digs blocks with a safe break and a reachable path. This
 * planner keeps the same safety shape without copying or depending on either
 * project. Baritone's MineProcess itself has only a TODO for shaft/branch
 * mining, so this is a bounded L2 primitive rather than a reimplementation of
 * its high-level process.
 */
final class MineTunnelPlanner {
    static final String REASON_UNLOADED = "unloaded";
    static final String REASON_OUT_OF_REACH = "out_of_reach";
    static final String REASON_NO_STAND = "no_stand";
    static final String REASON_HAZARD = "hazard";
    static final String REASON_INVENTORY_FULL = "inventory_full";
    static final String REASON_UNBREAKABLE = "unbreakable";
    static final String REASON_PROTECTED = "protected";
    static final String REASON_NOT_EXPOSED = "not_exposed";
    static final String REASON_UNSUPPORTED_BLOCK = "unsupported_block";
    static final String REASON_NO_RETURN = "no_return";

    private static final NavSettings SETTINGS = NavSettings.builder()
            .allowBreak(true)
            .allowPlace(true)
            .allowDiagonal(false)
            .build();

    private MineTunnelPlanner() {}

    static MineTunnelPlan plan(
            NavSnapshot snapshot, TunnelSpec spec, double reach, boolean inventoryFull) {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null || spec == null) {
            return new MineTunnelPlan(
                    false,
                    spec == null ? null : spec.direction(),
                    spec == null ? 0 : spec.length(),
                    spec == null ? TunnelSpec.PROFILE_1X2 : spec.profile(),
                    new NavPoint(0, 0, 0),
                    List.of(),
                    0,
                    REASON_NO_STAND,
                    null,
                    null,
                    null,
                    List.of(),
                    inventoryFull);
        }
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        NavPoint origin = new NavPoint(player.footX(), player.footY(), player.footZ());
        int dx = spec.dx();
        int dz = spec.dz();
        // Give an immediate corridor failure (unloaded/fluid/falling at the
        // first cell) a specific reason before the start-adjacency check, which
        // would otherwise collapse it into a start_unsafe hazard.
        int firstX = origin.x() + dx;
        int firstZ = origin.z() + dz;
        if (!loaded(world, firstX, origin.y(), firstZ)
                || !loaded(world, firstX, origin.y() + 1, firstZ)) {
            return failed(spec, origin, List.of(), 1, REASON_UNLOADED, null, inventoryFull);
        }
        String firstHazard = classifyHazard(world, firstX, origin.y(), firstZ, dx, dz);
        if (firstHazard != null) {
            return failed(spec, origin, List.of(), 1, REASON_HAZARD, firstHazard, inventoryFull);
        }
        String startFailure =
                NavGeometry.startFailureReason(world, player, origin.x(), origin.y(), origin.z());
        if (startFailure != null) {
            String reason = "start_unsafe".equals(startFailure) ? REASON_HAZARD : REASON_NO_STAND;
            String hazard = "start_unsafe".equals(startFailure) ? "danger" : null;
            return failed(spec, origin, List.of(), 0, reason, hazard, inventoryFull);
        }
        ClientNavWorld navWorld =
                ClientNavWorld.of(new NavSnapshot(world, player), SETTINGS, HomeGuard.disabled());
        List<MineTunnelPlan.Step> steps = new ArrayList<>(spec.length());
        Set<NavPoint> removed = new LinkedHashSet<>();
        for (int i = 1; i <= spec.length(); i++) {
            int x = origin.x() + dx * i;
            int y = origin.y();
            int z = origin.z() + dz * i;
            NavPoint enter = new NavPoint(x, y, z);
            NavPoint stand = new NavPoint(origin.x() + dx * (i - 1), y, origin.z() + dz * (i - 1));
            if (!loaded(world, x, y, z)
                    || !loaded(world, x, y + 1, z)
                    || !loaded(world, x, y - 1, z)) {
                return failed(spec, origin, steps, i, REASON_UNLOADED, null, inventoryFull);
            }
            NavBlockKind supportKind = world.kindAt(x, y - 1, z);
            if (supportKind != NavBlockKind.SOLID) {
                return failed(spec, origin, steps, i, REASON_HAZARD, "deep_hole", inventoryFull);
            }
            NavBlockKind footKind = world.kindAt(x, y, z);
            NavBlockKind headKind = world.kindAt(x, y + 1, z);
            String hazard = classifyHazard(world, x, y, z, dx, dz);
            if (hazard != null) {
                return failed(spec, origin, steps, i, REASON_HAZARD, hazard, inventoryFull);
            }
            if (!openOrSolid(footKind) || !openOrSolid(headKind)) {
                return failed(spec, origin, steps, i, REASON_UNSUPPORTED_BLOCK, null, inventoryFull);
            }
            RemovedCellsView exposureWorld = new RemovedCellsView(world, removed);
            NavPlayerState standState = new NavPlayerState(
                    stand.x() + 0.5,
                    stand.y(),
                    stand.z() + 0.5,
                    0.0F,
                    0.0F,
                    true,
                    stand.x(),
                    stand.y(),
                    stand.z());
            List<MineTunnelPlan.Break> breaks = new ArrayList<>(2);
            StepResult head = breakFact(
                    "head", x, y + 1, z, exposureWorld, standState, navWorld, reach, world);
            if (head.failure() != null) {
                return failed(spec, origin, steps, i, head.failure(), head.hazard(), inventoryFull);
            }
            if (head.breakStep() != null) {
                breaks.add(head.breakStep());
            }
            StepResult foot = breakFact(
                    "foot", x, y, z, exposureWorld, standState, navWorld, reach, world);
            if (foot.failure() != null) {
                return failed(spec, origin, steps, i, foot.failure(), foot.hazard(), inventoryFull);
            }
            if (foot.breakStep() != null) {
                breaks.add(foot.breakStep());
            }
            if (!NavTunnelRules.isStandableAfterTunnelStep(navWorld, SETTINGS, x, y, z, dx, dz)) {
                return failed(spec, origin, steps, i, REASON_NO_STAND, null, inventoryFull);
            }
            MineTunnelPlan.Support support =
                    new MineTunnelPlan.Support(x, y - 1, z, world.idAt(x, y - 1, z), true);
            steps.add(new MineTunnelPlan.Step(i, enter, stand, breaks, support, null));
            removed.add(new NavPoint(x, y, z));
            removed.add(new NavPoint(x, y + 1, z));
        }
        NavPoint finalStand = steps.get(steps.size() - 1).enter();
        ReachReturnPath.Result returnPath =
                ReachReturnPath.search(new RemovedCellsView(world, removed), player);
        if (returnPath.truncated() || !returnPath.reachable(finalStand)) {
            return new MineTunnelPlan(
                    false,
                    spec.direction(),
                    spec.length(),
                    spec.profile(),
                    origin,
                    steps,
                    null,
                    REASON_NO_RETURN,
                    null,
                    false,
                    null,
                    List.of(),
                    inventoryFull);
        }
        List<NavPoint> path = new ArrayList<>(returnPath.pathTo(finalStand));
        Collections.reverse(path);
        return new MineTunnelPlan(
                true,
                spec.direction(),
                spec.length(),
                spec.profile(),
                origin,
                steps,
                null,
                null,
                null,
                true,
                returnPath.pathLength(finalStand),
                path,
                inventoryFull);
    }

    private static StepResult breakFact(
            String part,
            int x,
            int y,
            int z,
            NavBlockView exposureWorld,
            NavPlayerState standState,
            ClientNavWorld navWorld,
            double reach,
            NavWorldSnapshot world) {
        NavBlockKind kind = world.kindAt(x, y, z);
        if (kind.isPassable()) {
            return new StepResult(null, null, null);
        }
        if (kind != NavBlockKind.SOLID) {
            return new StepResult(null, REASON_UNSUPPORTED_BLOCK, null);
        }
        if (!navWorld.canBreak(x, y, z)) {
            int flags = world.flagsAt(x, y, z);
            if (NavCellFlags.has(flags, NavCellFlags.UNBREAKABLE)) {
                return new StepResult(null, REASON_UNBREAKABLE, null);
            }
            if (NavCellFlags.any(flags, NavCellFlags.CRITICAL)) {
                return new StepResult(null, REASON_PROTECTED, null);
            }
            return new StepResult(null, REASON_HAZARD, "danger");
        }
        GatherBlock target = new GatherBlock(x, y, z);
        List<Direction> faces = BlockReachPlanner.exposedFaces(exposureWorld, target);
        if (faces.isEmpty()) {
            return new StepResult(null, REASON_NOT_EXPOSED, null);
        }
        Direction face = BlockReachPlanner.nearestExposedFace(exposureWorld, standState, target);
        if (face == null) {
            return new StepResult(null, REASON_NOT_EXPOSED, null);
        }
        double eyeDistance = eyeDistance(standState, target);
        if (eyeDistance > reach + 1.0E-9) {
            return new StepResult(null, REASON_OUT_OF_REACH, null);
        }
        boolean los = BlockSight.hasLineOfSight(exposureWorld, standState, target, face);
        MineTunnelPlan.Break value = new MineTunnelPlan.Break(
                part,
                x,
                y,
                z,
                world.idAt(x, y, z),
                face.name().toLowerCase(Locale.ROOT),
                true,
                round(eyeDistance),
                los);
        return new StepResult(value, null, null);
    }

    /**
     * Danger check for one corridor cell. The cell directly ahead is excluded:
     * it is the next step's target and is validated by that step (a fluid or
     * unloaded cell must not retroactively fail the previous, still-valid
     * step). Sides, the ceiling and a falling block above the head are checked
     * with the same {@link NavBlockKind#isDangerous()} vocabulary as v2.
     */
    private static String classifyHazard(
            NavWorldSnapshot world, int x, int y, int z, int forwardDx, int forwardDz) {
        String own = hazardOfKind(world.kindAt(x, y, z));
        if (own != null) {
            return own;
        }
        String head = hazardOfKind(world.kindAt(x, y + 1, z));
        if (head != null) {
            return head;
        }
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                if ((ox == 0 && oz == 0) || (ox == forwardDx && oz == forwardDz)) {
                    continue;
                }
                int nx = x + ox;
                int nz = z + oz;
                String footHazard = hazardOfKind(world.kindAt(nx, y, nz));
                if (footHazard != null) {
                    return footHazard;
                }
                String headHazard = hazardOfKind(world.kindAt(nx, y + 1, nz));
                if (headHazard != null) {
                    return headHazard;
                }
            }
        }
        if (NavCellFlags.has(world.flagsAt(x, y + 2, z), NavCellFlags.FALLING_BLOCK)) {
            return "falling";
        }
        return null;
    }

    private static String hazardOfKind(NavBlockKind kind) {
        if (kind == NavBlockKind.WATER || kind == NavBlockKind.WATER_SOLID) {
            return "water";
        }
        if (kind == NavBlockKind.LAVA) {
            return "lava";
        }
        if (kind == NavBlockKind.FIRE) {
            return "fire";
        }
        if (kind == NavBlockKind.CACTUS || kind == NavBlockKind.POWDER_SNOW) {
            return "danger";
        }
        return null;
    }

    private static boolean openOrSolid(NavBlockKind kind) {
        return kind == NavBlockKind.AIR
                || kind == NavBlockKind.PASSABLE
                || kind == NavBlockKind.SOLID;
    }

    private static boolean loaded(NavWorldSnapshot world, int x, int y, int z) {
        return world.isWithin(x, y, z) && world.kindAt(x, y, z) != NavBlockKind.UNLOADED;
    }

    private static double eyeDistance(NavPlayerState stand, GatherBlock target) {
        double dx = stand.x() - (target.x() + 0.5);
        double dy = stand.eyeY() - (target.y() + 0.5);
        double dz = stand.z() - (target.z() + 0.5);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static MineTunnelPlan failed(
            TunnelSpec spec,
            NavPoint origin,
            List<MineTunnelPlan.Step> steps,
            int blockedAt,
            String reason,
            String hazard,
            boolean inventoryFull) {
        return new MineTunnelPlan(
                false,
                spec.direction(),
                spec.length(),
                spec.profile(),
                origin,
                steps,
                blockedAt,
                reason,
                hazard,
                null,
                null,
                List.of(),
                inventoryFull);
    }

    private record StepResult(MineTunnelPlan.Break breakStep, String failure, String hazard) {}

    /** Read-only virtual view with every planned corridor target already air. */
    private static final class RemovedCellsView extends NavBlockView {
        private final NavWorldSnapshot world;
        private final Set<Long> keys;

        private RemovedCellsView(NavWorldSnapshot world, Set<NavPoint> removed) {
            this.world = world;
            this.keys = new java.util.HashSet<>();
            for (NavPoint point : removed) {
                keys.add(key(point.x(), point.y(), point.z()));
            }
        }

        @Override
        boolean isWithin(int x, int y, int z) {
            return world.isWithin(x, y, z);
        }

        @Override
        NavBlockKind kindAt(int x, int y, int z) {
            return keys.contains(key(x, y, z)) ? NavBlockKind.AIR : world.kindAt(x, y, z);
        }

        @Override
        String idAt(int x, int y, int z) {
            return keys.contains(key(x, y, z)) ? "minecraft:air" : world.idAt(x, y, z);
        }

        private static long key(int x, int y, int z) {
            return ((long) (x & 0x3FFFFFF) << 38)
                    | ((long) (z & 0x3FFFFFF) << 12)
                    | (y & 0xFFF);
        }
    }
}
