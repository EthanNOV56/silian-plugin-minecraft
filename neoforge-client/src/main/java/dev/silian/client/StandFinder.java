package dev.silian.client;

import dev.silian.client.nav.NavGoalBlock;
import dev.silian.client.nav.NavPath;
import dev.silian.client.nav.NavPathNode;
import dev.silian.client.nav.NavResult;
import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavStatus;
import java.util.Comparator;
import java.util.Set;

/**
 * Pure, read-only stand finder behind the {@code views.stand} status view.
 *
 * <p>Given one world point, it enumerates the foot cells within
 * {@code max_distance} (1-16, 3D block-grid distance), keeps only cells that
 * are standable in the captured original world (no virtual block removal) and
 * returns the nearest one ordered by distance to the point, then vertical
 * offset, then x/y/z. A stand at the requested cell itself is allowed when that
 * cell is genuinely standable, so a point dropped at a known air cell can be
 * queried unchanged.
 *
 * <p>The snapshot is bounded before capture: the point search cube plus a
 * one-cell halo for support/head/danger neighbours, and - only when
 * {@code check_return} runs - the player foot cell. Each axis is capped at
 * {@link #MAX_SPAN}; a request that would need a larger snapshot is a soft
 * {@code out_of_range} result instead of an unbounded scan.
 *
 * <p><b>Return check.</b> The optional return check answers "can I walk back
 * from the candidate stand to where I am now?" with one read-only nav-v2 A*
 * search: start is the returned stand ({@code allowSupportedStart=true}), goal
 * is the current player foot as an exact {@link NavGoalBlock}, and the world is
 * a {@link ClientNavWorld} adapter over the same captured snapshot. No
 * {@code NavigationV2Engine} is started, no navigation/input state is touched
 * and no body is occupied. The search uses the supplied {@link NavSettings}
 * budgets (defaults when none are supplied), so a status query stays bounded
 * and an explicit {@code MAX_NODES}/{@code TIMEOUT}/{@code PATH_TOO_LONG}
 * result is a conservative {@code returnable=false} with
 * {@code truncated=true}. {@code path_length} is the {@link NavPath} node count
 * (start and goal included) of a path that really terminates on the player
 * foot; a best-so-far {@link NavStatus#SEGMENT} is never treated as proof.
 *
 * <p>{@link ReachReturnPath} is deliberately not used here any more: its
 * four-neighbour stand graph cannot express nav-v2 diagonal motion. It remains
 * the target-removal helper for the reach planner. The requested point is never
 * virtually removed by this class.
 *
 * <p>This class never writes the world, input or navigation. It returns a soft
 * failure instead of throwing; an unexpected planner failure is a conservative
 * {@code returnable=false}.
 */
final class StandFinder {
    static final int MIN_DISTANCE = 1;
    static final int MAX_DISTANCE = 16;
    static final int DEFAULT_DISTANCE = 6;
    /** Hard per-axis snapshot bound; keeps capture and return-plan cost predictable. */
    static final int MAX_SPAN = 65;
    /** Neighbour halo required by standability/safe-start/head/danger checks. */
    private static final int MARGIN = 1;

    private static final Comparator<StandCandidate> STABLE_ORDER =
            Comparator.comparingInt(StandCandidate::distanceSq)
                    .thenComparingInt(StandCandidate::verticalDifference)
                    .thenComparingInt(StandCandidate::x)
                    .thenComparingInt(StandCandidate::y)
                    .thenComparingInt(StandCandidate::z);

    private StandFinder() {}

    /**
     * Bounded snapshot box for one query, or {@code null} when the union of the
     * point search cube and (for {@code check_return}) the player foot would
     * exceed {@link #MAX_SPAN} on any axis. The player is only included when
     * the return plan actually needs it, so unchecked lookups stay small even
     * for far points.
     */
    static SearchBox searchBox(NavPlayerState player, StatusQuery.Stand spec) {
        if (player == null || spec == null) {
            return null;
        }
        long d = spec.maxDistance();
        long minX = (long) spec.x() - d - MARGIN;
        long maxX = (long) spec.x() + d + MARGIN;
        long minY = (long) spec.y() - d - MARGIN;
        long maxY = (long) spec.y() + d + MARGIN;
        long minZ = (long) spec.z() - d - MARGIN;
        long maxZ = (long) spec.z() + d + MARGIN;
        if (spec.checkReturn()) {
            minX = Math.min(minX, (long) player.footX() - MARGIN);
            maxX = Math.max(maxX, (long) player.footX() + MARGIN);
            minY = Math.min(minY, (long) player.footY() - MARGIN);
            maxY = Math.max(maxY, (long) player.footY() + MARGIN);
            minZ = Math.min(minZ, (long) player.footZ() - MARGIN);
            maxZ = Math.max(maxZ, (long) player.footZ() + MARGIN);
        }
        if (minX < Integer.MIN_VALUE || maxX > Integer.MAX_VALUE
                || minY < Integer.MIN_VALUE || maxY > Integer.MAX_VALUE
                || minZ < Integer.MIN_VALUE || maxZ > Integer.MAX_VALUE) {
            return null;
        }
        long sizeX = maxX - minX + 1;
        long sizeY = maxY - minY + 1;
        long sizeZ = maxZ - minZ + 1;
        if (sizeX > MAX_SPAN || sizeY > MAX_SPAN || sizeZ > MAX_SPAN) {
            return null;
        }
        return new SearchBox(
                (int) minX, (int) minY, (int) minZ, (int) sizeX, (int) sizeY, (int) sizeZ);
    }

    /**
     * Finds the nearest stand on an already-captured snapshot. Never throws and
     * never mutates the snapshot. A point outside the snapshot or in an
     * unloaded cell is {@code out_of_range}; otherwise no stand is
     * {@code no_stand}.
     */
    static StandView plan(NavWorldSnapshot world, NavPlayerState player, StatusQuery.Stand spec) {
        return plan(world, player, spec, Set.of());
    }

    /**
     * Same plan with cells excluded from the stand search. The place-candidate
     * view uses this to keep the requested target cell (and the headroom cell
     * the placed block will occupy) out of the stand list. Return checks use
     * {@link NavSettings#defaults()} budgets.
     */
    static StandView plan(
            NavWorldSnapshot world,
            NavPlayerState player,
            StatusQuery.Stand spec,
            Set<NavPoint> excluded) {
        return plan(world, player, spec, excluded, NavSettings.defaults());
    }

    /**
     * Same plan with explicit nav-v2 search budgets. A {@code null} settings
     * value falls back to {@link NavSettings#defaults()}. The settings only
     * bound the optional return A*; stand enumeration itself is bounded by the
     * snapshot box.
     */
    static StandView plan(
            NavWorldSnapshot world,
            NavPlayerState player,
            StatusQuery.Stand spec,
            NavSettings settings) {
        return plan(world, player, spec, Set.of(), settings);
    }

    /**
     * Same plan with explicit excluded cells and nav-v2 search budgets. A
     * {@code null} settings value falls back to {@link NavSettings#defaults()}.
     */
    static StandView plan(
            NavWorldSnapshot world,
            NavPlayerState player,
            StatusQuery.Stand spec,
            Set<NavPoint> excluded,
            NavSettings settings) {
        if (world == null || player == null || spec == null) {
            return StandView.outOfRange();
        }
        Set<NavPoint> skip = excluded == null ? Set.of() : excluded;
        int px = spec.x();
        int py = spec.y();
        int pz = spec.z();
        if (!world.isWithin(px, py, pz) || world.kindAt(px, py, pz) == NavBlockKind.UNLOADED) {
            return StandView.outOfRange();
        }
        int d = spec.maxDistance();
        int maxDistanceSq = d * d;
        StandCandidate best = null;
        for (int dy = -d; dy <= d; dy++) {
            for (int dx = -d; dx <= d; dx++) {
                for (int dz = -d; dz <= d; dz++) {
                    int distanceSq = dx * dx + dy * dy + dz * dz;
                    if (distanceSq > maxDistanceSq) {
                        continue;
                    }
                    int x = px + dx;
                    int y = py + dy;
                    int z = pz + dz;
                    if (!NavGeometry.isStandable(world, x, y, z)) {
                        continue;
                    }
                    if (skip.contains(new NavPoint(x, y, z))) {
                        continue;
                    }
                    StandCandidate candidate = new StandCandidate(x, y, z, distanceSq, Math.abs(dy));
                    if (best == null || STABLE_ORDER.compare(candidate, best) < 0) {
                        best = candidate;
                    }
                }
            }
        }
        if (best == null) {
            return StandView.noStand();
        }
        NavPoint stand = new NavPoint(best.x(), best.y(), best.z());
        Boolean returnable = null;
        Integer pathLength = null;
        boolean truncated = false;
        if (spec.checkReturn()) {
            // Reverse, read-only nav-v2 plan: from the candidate stand back to
            // the player's current foot. No virtual target removal, no engine,
            // no body and no navigation state. hasPath() also accepts a
            // best-so-far SEGMENT whose end is not the goal, so the edge must
            // actually terminate on the player foot before it proves a return.
            NavResult result = planReturn(
                    world, player, stand, settings == null ? NavSettings.defaults() : settings);
            boolean reachesFoot = result.hasPath()
                    && endsAtPlayerFoot(result.path(), player);
            returnable = reachesFoot;
            pathLength = reachesFoot ? result.path().size() : null;
            truncated = result.status() == NavStatus.MAX_NODES
                    || result.status() == NavStatus.TIMEOUT
                    || result.status() == NavStatus.PATH_TOO_LONG;
        }
        return StandView.found(
                stand, round(Math.sqrt(best.distanceSq())), returnable, pathLength, truncated);
    }

    /**
     * One pure A* call. The goal is the player's current foot cell; the start
     * is the candidate stand and keeps the navigation start-only slab/stairs
     * tolerance. Exceptions from the planner are a conservative failure rather
     * than a thrown status query.
     */
    private static NavResult planReturn(
            NavWorldSnapshot world, NavPlayerState player, NavPoint stand, NavSettings settings) {
        try {
            return NavV2PathPlanner.aStar().plan(
                    new ClientNavWorld(world),
                    stand.x(),
                    stand.y(),
                    stand.z(),
                    new NavGoalBlock(player.footX(), player.footY(), player.footZ()),
                    settings,
                    true);
        } catch (RuntimeException failure) {
            return NavResult.failure(NavStatus.NO_PATH, 0, 0L);
        }
    }

    /** True only when the reconstructed path really ends on the player foot. */
    private static boolean endsAtPlayerFoot(NavPath path, NavPlayerState player) {
        NavPathNode end = path.end();
        return end != null
                && end.x() == player.footX()
                && end.y() == player.footY()
                && end.z() == player.footZ();
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /** Inclusive snapshot box; validated by {@link #searchBox}. */
    record SearchBox(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ) {}

    private record StandCandidate(int x, int y, int z, int distanceSq, int verticalDifference) {}
}
