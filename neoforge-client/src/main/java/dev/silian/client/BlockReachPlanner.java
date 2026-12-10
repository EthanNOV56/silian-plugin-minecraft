package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * Pure read-only reach planner. It scans the seven-by-seven-by-seven foot
 * positions around a target block, keeps genuinely standable cells, orders them
 * by eye distance/vertical offset/player distance/coordinates, and picks the
 * first stand within reach plus its nearest open, exposed face. Stand selection
 * always runs against the captured world with the target still present: before
 * the break starts the target occupies its cell, so it cannot be a pre-break
 * foot position. The optional return check adds one bounded stand-graph BFS
 * over a read-only virtual target removal; that view is used only for the
 * after-break return graph, never to invent a stand the player cannot occupy
 * yet. This pure planner does not cast a world clip itself; the live boundary
 * injects visibility from the candidate stand's eye to the chosen face centre
 * and rejects an occluded stand/face, so an exposed face is not treated as
 * visible. No world mutation, input, tool, inventory or navigation is
 * involved.
 */
final class BlockReachPlanner {
    /** Horizontal foot-position scan radius around the target block. */
    static final int HORIZONTAL_RADIUS = 3;
    /** Vertical foot-position scan offset around the target block. */
    static final int VERTICAL_MIN = -4;
    static final int VERTICAL_MAX = 2;
    /** Player eye height above the foot block while standing. */
    static final double EYE_HEIGHT = 1.62;

    private static final String AIR = "minecraft:air";

    private BlockReachPlanner() {}

    /**
     * Plans a stand and exposed face without touching the world. Missing,
     * unloaded or air targets are hard 404 errors; all other failures are
     * returned as a soft {@code reachable=false} result so the query stays
     * idempotent. A face is exposed when its neighbour is an open (passable,
     * loaded) cell; exposure alone is not visibility. The live caller
     * ({@code MinecraftGatherBody}) must clip from the selected stand's eye to
     * the face centre and treat an occluded pair as {@code not_visible}.
     */
    static BlockReachResult plan(
            NavBlockView world,
            NavPlayerState player,
            GatherBlock target,
            String expectedBlock,
            double reach,
            boolean unbreakable)
            throws ClientException {
        return plan(world, player, target, expectedBlock, reach, unbreakable, false);
    }

    /**
     * Same plan with reach's optional return check. Stand selection always uses
     * the captured world (the target is not removed), so every candidate is a
     * genuinely standable pre-break foot cell. With {@code checkReturn} one
     * bounded BFS from the player foot supplies the after-break reachable stand
     * set over a virtual target removal; candidates that are no longer
     * standable after that removal, or absent from the BFS set, are rejected so
     * the plan can only end in {@code no_return}. Without {@code checkReturn}
     * the legacy path is byte-for-byte unchanged (no BFS, no virtual removal).
     */
    static BlockReachResult plan(
            NavBlockView world,
            NavPlayerState player,
            GatherBlock target,
            String expectedBlock,
            double reach,
            boolean unbreakable,
            boolean checkReturn)
            throws ClientException {
        if (world == null || player == null) {
            throw new ClientException(503, "reach_unavailable", "The client could not inspect the target");
        }
        if (!world.isWithin(target.x(), target.y(), target.z())
                || world.kindAt(target.x(), target.y(), target.z()) == NavBlockKind.UNLOADED
                || world.idAt(target.x(), target.y(), target.z()) == null) {
            throw new ClientException(404, "invalid_target", "The target block is missing or not loaded");
        }
        String actualBlock = world.idAt(target.x(), target.y(), target.z());
        if (world.kindAt(target.x(), target.y(), target.z()) == NavBlockKind.AIR || AIR.equals(actualBlock)) {
            throw new ClientException(404, "invalid_target", "The target block is missing or not loaded");
        }
        if (!expectedBlock.equals(actualBlock)) {
            return BlockReachResult.unreachable(expectedBlock, target, "target_mismatch");
        }
        if (unbreakable) {
            return BlockReachResult.unreachable(expectedBlock, target, "unbreakable");
        }
        List<Direction> exposedFaces = exposedFaces(world, target);
        if (exposedFaces.isEmpty()) {
            return BlockReachResult.unreachable(expectedBlock, target, "not_exposed");
        }
        // Pre-break stands must come from the captured world: the target is
        // still solid until the break completes. Reusing the virtual removal
        // view here used to select the target cell itself on flat ground,
        // making L1 navigation fail with goal_not_standable. The virtual view
        // below is only for the after-break return BFS.
        List<StandCandidate> stands = standCandidates(world, player, target);
        if (stands.isEmpty()) {
            return BlockReachResult.unreachable(expectedBlock, target, "no_stand");
        }
        // Keep L1's old avoid_above policy: a stand directly on top of the
        // target makes BreakController.preflight reject with unsafe_support
        // ("breaking the block under the player"). Drop it whenever any other
        // standable foot cell exists; keep it only when it is the sole stand.
        if (stands.stream().anyMatch(candidate -> !candidate.directlyAbove())) {
            stands.removeIf(StandCandidate::directlyAbove);
        }
        stands.sort(Comparator.comparingDouble(StandCandidate::eyeDistance)
                .thenComparingInt(StandCandidate::verticalDifference)
                .thenComparingDouble(StandCandidate::playerDistanceSq)
                .thenComparingInt(candidate -> candidate.stand().x())
                .thenComparingInt(candidate -> candidate.stand().y())
                .thenComparingInt(candidate -> candidate.stand().z()));
        NavBlockView returnWorld = checkReturn ? ReachReturnPath.withoutTarget(world, target) : null;
        ReachReturnPath.Result returnPath =
                checkReturn ? ReachReturnPath.search(returnWorld, player) : null;
        boolean anyWithinReach = false;
        for (StandCandidate candidate : stands) {
            if (candidate.eyeDistance() > reach) {
                // Sorted ascending: every remaining stand is farther away.
                break;
            }
            anyWithinReach = true;
            if (returnPath != null
                    && (!NavGeometry.isStandable(
                                    returnWorld,
                                    candidate.stand().x(),
                                    candidate.stand().y(),
                                    candidate.stand().z())
                            || !returnPath.reachable(candidate.stand()))) {
                // The removal may invalidate a stand that was valid before the
                // break (for example the sole directly-above cell, whose
                // support is the target). Never fabricate a returnable stand.
                continue;
            }
            // exposedFaces is non-empty and facesForStand keeps every entry, so
            // the first candidate always has a face. Selection is a single
            // linear pass over the sorted stands; the pure planner does not clip
            // here. The live caller rejects this stand/face pair as not_visible
            // when the outline clip from the stand eye does not hit the target.
            Direction face = facesForStand(target, exposedFaces, candidate.stand()).get(0);
            if (returnPath != null) {
                return BlockReachResult.reachable(
                        expectedBlock,
                        target,
                        candidate.stand(),
                        face,
                        roundDistance(candidate.eyeDistance()),
                        true,
                        returnPath.pathLength(candidate.stand()));
            }
            return BlockReachResult.reachable(
                    expectedBlock,
                    target,
                    candidate.stand(),
                    face,
                    roundDistance(candidate.eyeDistance()));
        }
        if (checkReturn && anyWithinReach) {
            return BlockReachResult.noReturn(expectedBlock, target);
        }
        return BlockReachResult.unreachable(expectedBlock, target, "out_of_range");
    }

    /**
     * Nearest exposed face to the player's eye, or null when the block has no
     * open neighbour. Reuses {@link #exposedFaces} so the station/place views
     * do not invent a second face rule.
     */
    static Direction nearestExposedFace(
            NavBlockView world, NavPlayerState player, GatherBlock target) {
        List<Direction> faces = exposedFaces(world, target);
        if (faces.isEmpty()) {
            return null;
        }
        return faces.stream()
                .min(Comparator.comparingDouble((Direction face) -> eyeDistanceToFace(player, target, face))
                        .thenComparing(Enum::name))
                .orElse(null);
    }

    /** Eye distance to the centre of one exposed face, used for stable face choice. */
    private static double eyeDistanceToFace(NavPlayerState player, GatherBlock target, Direction face) {
        double x = target.x() + 0.5 + face.getStepX() * 0.5;
        double y = target.y() + 0.5 + face.getStepY() * 0.5;
        double z = target.z() + 0.5 + face.getStepZ() * 0.5;
        double dx = x - player.x();
        double dy = y - player.eyeY();
        double dz = z - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Open, loaded neighbours of the target, in stable direction order. */
    static List<Direction> exposedFaces(NavBlockView world, GatherBlock target) {
        List<Direction> faces = new ArrayList<>(6);
        for (Direction direction : Direction.values()) {
            int x = target.x() + direction.getStepX();
            int y = target.y() + direction.getStepY();
            int z = target.z() + direction.getStepZ();
            if (world.isWithin(x, y, z) && world.kindAt(x, y, z).isPassable()) {
                faces.add(direction);
            }
        }
        return faces;
    }

    private static List<StandCandidate> standCandidates(
            NavBlockView world, NavPlayerState player, GatherBlock target) {
        List<StandCandidate> stands = new ArrayList<>();
        for (int dy = VERTICAL_MIN; dy <= VERTICAL_MAX; dy++) {
            for (int dx = -HORIZONTAL_RADIUS; dx <= HORIZONTAL_RADIUS; dx++) {
                for (int dz = -HORIZONTAL_RADIUS; dz <= HORIZONTAL_RADIUS; dz++) {
                    NavPoint stand = new NavPoint(target.x() + dx, target.y() + dy, target.z() + dz);
                    if (!NavGeometry.isStandable(world, stand.x(), stand.y(), stand.z())) {
                        continue;
                    }
                    double eyeDistance = eyeDistance(stand, target);
                    double playerDistanceSq = NavGeometry.distanceSq(player, stand);
                    boolean directlyAbove = dx == 0 && dy == 1 && dz == 0;
                    stands.add(new StandCandidate(
                            stand, eyeDistance, Math.abs(dy), playerDistanceSq, directlyAbove));
                }
            }
        }
        return stands;
    }

    private static List<Direction> facesForStand(
            GatherBlock target, List<Direction> exposedFaces, NavPoint stand) {
        List<Direction> faces = new ArrayList<>(exposedFaces);
        faces.sort(Comparator.comparingDouble((Direction face) -> faceDistance(stand, target, face))
                .thenComparing(Enum::name));
        return faces;
    }

    private static double eyeDistance(NavPoint stand, GatherBlock target) {
        double dx = stand.x() + 0.5 - (target.x() + 0.5);
        double dy = stand.y() + EYE_HEIGHT - (target.y() + 0.5);
        double dz = stand.z() + 0.5 - (target.z() + 0.5);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double faceDistance(NavPoint stand, GatherBlock target, Direction face) {
        double dx = stand.x() + 0.5 - (target.x() + 0.5 + face.getStepX() * 0.5);
        double dy = stand.y() + EYE_HEIGHT - (target.y() + 0.5 + face.getStepY() * 0.5);
        double dz = stand.z() + 0.5 - (target.z() + 0.5 + face.getStepZ() * 0.5);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double roundDistance(double distance) {
        return Math.round(distance * 100.0) / 100.0;
    }

    private record StandCandidate(
            NavPoint stand,
            double eyeDistance,
            int verticalDifference,
            double playerDistanceSq,
            boolean directlyAbove) {}
}
