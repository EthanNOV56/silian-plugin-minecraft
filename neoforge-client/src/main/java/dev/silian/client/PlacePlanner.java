package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * One safe block placement derived from a navigation snapshot. {@code face} is
 * the clicked face of the supporting block ({@code baseX/Y/Z}); the new block
 * occupies the target cell.
 */
record StationPlacement(int baseX, int baseY, int baseZ, Direction face, int x, int y, int z) {
    static StationPlacement onTop(int baseX, int baseY, int baseZ) {
        return new StationPlacement(baseX, baseY, baseZ, Direction.UP, baseX, baseY + 1, baseZ);
    }

    boolean targetMatches(int otherX, int otherY, int otherZ) {
        return x == otherX && y == otherY && z == otherZ;
    }
}

/**
 * Pure early-game station placement policy. A supporting block's top face is
 * used (full blocks, logs and non-full shapes such as slabs/stairs), the new
 * block and the cell above it must be passable, the resulting block must not
 * overlap the player, adjacent lava/fire/unloaded cells are rejected while
 * water is harmless, and the click point must be reachable from the eye.
 *
 * <p>{@link #supportGeometries(NavSnapshot)} is the single support/face
 * enumeration shared by the existing {@link #find} primitive and the
 * read-only {@code views.place} candidate planner. It keeps the old geometry
 * (three-by-three foot scan, top face first, then four side faces, never below
 * the player's foot) without applying the safety filters, so both callers use
 * the exact same candidate set.
 */
final class PlacePlanner {
    static final double MAX_PLACEMENT_DISTANCE = 3.0;
    static final double PLAYER_HALF_WIDTH = 0.3;
    static final double PLAYER_HEIGHT = 1.8;
    private static final List<Direction> SIDE_FACES = List.of(
            Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST);

    private PlacePlanner() {}

    static List<StationPlacement> find(NavSnapshot snapshot, double reach) {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            return List.of();
        }
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        double maxDistance = maxDistance(reach);
        List<Candidate> candidates = new ArrayList<>();
        for (CandidateGeometry geometry : supportGeometries(snapshot)) {
            StationPlacement placement = geometry.placement();
            if (!isPassableTarget(world, placement, true)
                    || intersectsPlayer(player, placement)
                    || hasDangerousNeighbour(world, placement.x(), placement.y(), placement.z())
                    || !(geometry.distance() <= maxDistance)) {
                continue;
            }
            candidates.add(new Candidate(placement, geometry.distance(), geometry.levelWithPlayer()));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::distance)
                .thenComparing(candidate -> candidate.placement().face() != Direction.UP)
                .thenComparing(candidate -> !candidate.levelWithPlayer()));
        List<StationPlacement> result = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            result.add(candidate.placement());
        }
        return List.copyOf(result);
    }

    /**
     * Every support/face combination in the place domain, with its click-point
     * distance and whether the support is level with the player's foot. Safety
     * filters are deliberately not applied here; callers classify or filter.
     */
    static List<CandidateGeometry> supportGeometries(NavSnapshot snapshot) {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            return List.of();
        }
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        List<CandidateGeometry> geometry = new ArrayList<>();
        for (int dy = -2; dy <= 2; dy++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dx = -3; dx <= 3; dx++) {
                    int baseX = player.footX() + dx;
                    int baseY = player.footY() + dy;
                    int baseZ = player.footZ() + dz;
                    if (!isStationSupport(world, baseX, baseY, baseZ)) {
                        continue;
                    }
                    addGeometry(
                            geometry,
                            player,
                            baseX,
                            baseY,
                            baseZ,
                            Direction.UP,
                            dy == 0);
                    // Under a tree canopy or inside a one-block hole the top
                    // faces can all be blocked; a side face of the same support
                    // may still have two passable cells and line of sight.
                    for (Direction face : SIDE_FACES) {
                        addGeometry(
                                geometry,
                                player,
                                baseX,
                                baseY,
                                baseZ,
                                face,
                                dy == 0);
                    }
                }
            }
        }
        return List.copyOf(geometry);
    }

    private static void addGeometry(
            List<CandidateGeometry> geometry,
            NavPlayerState player,
            int baseX,
            int baseY,
            int baseZ,
            Direction face,
            boolean levelWithPlayer) {
        int targetX = baseX + face.getStepX();
        int targetY = baseY + face.getStepY();
        int targetZ = baseZ + face.getStepZ();
        if (face != Direction.UP && targetY < player.footY()) {
            return;
        }
        StationPlacement placement =
                new StationPlacement(baseX, baseY, baseZ, face, targetX, targetY, targetZ);
        geometry.add(new CandidateGeometry(
                placement, clickDistance(player, placement), levelWithPlayer));
    }

    static double maxDistance(double reach) {
        return Math.max(0.5, Math.min(MAX_PLACEMENT_DISTANCE, reach));
    }

    /** True when the target cell is passable and, optionally, its head cell too. */
    static boolean isPassableTarget(
            NavWorldSnapshot world, StationPlacement placement, boolean requireHeadroom) {
        if (!world.kindAt(placement.x(), placement.y(), placement.z()).isPassable()) {
            return false;
        }
        return !requireHeadroom
                || world.kindAt(placement.x(), placement.y() + 1, placement.z()).isPassable();
    }

    static boolean intersectsPlayer(NavPlayerState player, StationPlacement placement) {
        return intersectsPlayer(player, placement.x(), placement.y(), placement.z());
    }

    static boolean isStationSupport(NavWorldSnapshot world, int x, int y, int z) {
        NavBlockKind kind = world.kindAt(x, y, z);
        return kind == NavBlockKind.SOLID
                || kind == NavBlockKind.LOG
                || kind == NavBlockKind.OBSTACLE;
    }

    static boolean hasDangerousNeighbour(NavWorldSnapshot world, int x, int y, int z) {
        for (Direction direction : Direction.values()) {
            NavBlockKind kind = world.kindAt(
                    x + direction.getStepX(), y + direction.getStepY(), z + direction.getStepZ());
            // Water next to a solid placed block is harmless; lava/fire and
            // unknown chunks remain hard rejections. Cactus/powder snow are
            // still avoided to keep the old safety margin.
            if (kind == NavBlockKind.UNLOADED
                    || kind == NavBlockKind.LAVA
                    || kind == NavBlockKind.FIRE
                    || kind == NavBlockKind.CACTUS
                    || kind == NavBlockKind.POWDER_SNOW) {
                return true;
            }
        }
        return false;
    }

    static boolean intersectsPlayer(NavPlayerState player, int x, int y, int z) {
        double minX = player.x() - PLAYER_HALF_WIDTH;
        double maxX = player.x() + PLAYER_HALF_WIDTH;
        double minY = player.y();
        double maxY = player.y() + PLAYER_HEIGHT;
        double minZ = player.z() - PLAYER_HALF_WIDTH;
        double maxZ = player.z() + PLAYER_HALF_WIDTH;
        return x + 1.0 > minX
                && x < maxX
                && y + 1.0 > minY
                && y < maxY
                && z + 1.0 > minZ
                && z < maxZ;
    }

    /** Click point on the supporting block's full-block face. */
    static FacePoint facePoint(StationPlacement placement) {
        return new FacePoint(
                facePointX(placement.baseX(), placement.face()),
                facePointY(placement.baseY(), placement.face()),
                facePointZ(placement.baseZ(), placement.face()));
    }

    static double clickDistance(NavPlayerState player, StationPlacement placement) {
        FacePoint point = facePoint(placement);
        return eyeDistance(player, point.x(), point.y(), point.z());
    }

    private static double facePointX(int baseX, Direction face) {
        if (face == Direction.WEST) {
            return baseX;
        }
        if (face == Direction.EAST) {
            return baseX + 1.0;
        }
        return baseX + 0.5;
    }

    private static double facePointY(int baseY, Direction face) {
        return face == Direction.UP ? baseY + 1.0 : baseY + 0.5;
    }

    private static double facePointZ(int baseZ, Direction face) {
        if (face == Direction.NORTH) {
            return baseZ;
        }
        if (face == Direction.SOUTH) {
            return baseZ + 1.0;
        }
        return baseZ + 0.5;
    }

    private static double eyeDistance(NavPlayerState player, double x, double y, double z) {
        double dx = x - player.x();
        double dy = y - player.eyeY();
        double dz = z - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    record FacePoint(double x, double y, double z) {}

    record CandidateGeometry(StationPlacement placement, double distance, boolean levelWithPlayer) {}

    private record Candidate(StationPlacement placement, double distance, boolean levelWithPlayer) {}
}
