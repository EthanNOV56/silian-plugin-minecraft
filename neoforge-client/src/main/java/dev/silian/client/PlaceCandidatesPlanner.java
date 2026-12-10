package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.Direction;

/**
 * Pure read-only planner for {@code views.place}. It reuses
 * {@link PlacePlanner}'s support/face enumeration and collision/hazard/reach
 * rules, adds a yaw-relative direction filter and reports a typed rejection
 * reason instead of silently dropping every unsafe candidate. The real
 * placement primitive ({@code PlaceController}) still owns execution and
 * revalidates the world before clicking.
 *
 * <p>Candidate reasons are ordered by the frozen priority:
 * {@code target_occupied > unsafe_hazard > no_support > out_of_range > no_los}
 * for the single reason a candidate can choose to report (a target/player
 * collision is folded into {@code target_occupied}); a fully usable candidate
 * has {@code reason == null}. Directional anchors are generated from the
 * player's yaw and foot position, so a request with no support still receives
 * a stable {@code no_support} candidate. Line of sight is injected as a
 * predicate by the Minecraft body and is never computed here.
 */
final class PlaceCandidatesPlanner {
    private static final int ANCHOR_MIN = 1;
    private static final int ANCHOR_MAX = 3;
    private static final int[] ANCHOR_HEIGHTS = {0, 1};

    private static final Comparator<PlaceView.Candidate> CANDIDATE_ORDER =
            Comparator.comparingInt((PlaceView.Candidate candidate) -> candidate.reason() == null ? 0 : 1)
                    .thenComparingDouble(candidate -> candidate.distance() == null
                            ? Double.POSITIVE_INFINITY
                            : candidate.distance())
                    .thenComparing(candidate -> candidate.reason() == null ? "" : candidate.reason())
                    .thenComparingInt(PlaceView.Candidate::x)
                    .thenComparingInt(PlaceView.Candidate::y)
                    .thenComparingInt(PlaceView.Candidate::z);

    private PlaceCandidatesPlanner() {}

    static PlaceView plan(
            NavSnapshot snapshot,
            String block,
            String direction,
            int maxCandidates,
            double reach,
            Predicate<StationPlacement> lineOfSight) {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            return new PlaceView(
                    block, direction, round(PlacePlanner.maxDistance(reach)), null, List.of(), false);
        }
        if (!ReachCandidatesPlanner.isValidDirection(direction)) {
            throw new IllegalArgumentException("direction must be front, back, left or right");
        }
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        double maxDistance = PlacePlanner.maxDistance(reach);
        Predicate<StationPlacement> los = lineOfSight == null ? placement -> true : lineOfSight;
        Map<TargetCell, Proposal> proposals = new LinkedHashMap<>();

        for (PlacePlanner.CandidateGeometry geometry : PlacePlanner.supportGeometries(snapshot)) {
            StationPlacement placement = geometry.placement();
            if (placement.y() < player.footY()
                    || PlacePlanner.intersectsPlayer(player, placement)) {
                // The player's own foot/head cells are never a useful place
                // target; entity collision inside the world is reported by the
                // place primitive, not as a planning candidate.
                continue;
            }
            String reason = preliminaryReason(world, placement, geometry.distance(), maxDistance);
            Proposal proposal = new Proposal(placement, geometry.distance(), reason);
            proposals.merge(
                    new TargetCell(placement.x(), placement.y(), placement.z()),
                    proposal,
                    PlaceCandidatesPlanner::better);
        }

        for (Offset offset : anchors(player)) {
            int x = player.footX() + offset.dx();
            int y = player.footY() + offset.height();
            int z = player.footZ() + offset.dz();
            TargetCell key = new TargetCell(x, y, z);
            if (proposals.containsKey(key)) {
                continue;
            }
            if (!world.isWithin(x, y, z) || world.kindAt(x, y, z) == NavBlockKind.UNLOADED) {
                continue;
            }
            String reason;
            StationPlacement placement = null;
            if (PlacePlanner.intersectsPlayer(player, x, y, z)) {
                continue;
            }
            if (!world.kindAt(x, y, z).isPassable()
                    || !world.kindAt(x, y + 1, z).isPassable()) {
                reason = "target_occupied";
            } else if (PlacePlanner.hasDangerousNeighbour(world, x, y, z)) {
                reason = "unsafe_hazard";
            } else {
                reason = "no_support";
            }
            proposals.put(key, new Proposal(placement, null, reason));
        }

        List<PlaceView.Candidate> candidates = new ArrayList<>();
        for (Map.Entry<TargetCell, Proposal> entry : proposals.entrySet()) {
            TargetCell target = entry.getKey();
            Proposal proposal = entry.getValue();
            String reason = proposal.reason();
            boolean hasLos = false;
            if (proposal.placement() != null) {
                try {
                    hasLos = los.test(proposal.placement());
                } catch (RuntimeException ignored) {
                    hasLos = false;
                }
                if (reason == null && !hasLos) {
                    reason = "no_los";
                }
            }
            if (!direction.equals(
                    ReachCandidatesPlanner.relativeDirection(player, target.x(), target.z()))) {
                continue;
            }
            StationPlacement placement = proposal.placement();
            NavPoint support = placement == null
                    ? null
                    : new NavPoint(placement.baseX(), placement.baseY(), placement.baseZ());
            Direction face = placement == null ? null : placement.face();
            candidates.add(new PlaceView.Candidate(
                    target.x(),
                    target.y(),
                    target.z(),
                    face,
                    support,
                    null,
                    placement == null ? null : round(proposal.distance()),
                    hasLos,
                    reason));
        }
        candidates.sort(CANDIDATE_ORDER);
        boolean truncated = candidates.size() > maxCandidates;
        List<PlaceView.Candidate> selected = truncated
                ? List.copyOf(candidates.subList(0, maxCandidates))
                : List.copyOf(candidates);
        return new PlaceView(block, direction, round(maxDistance), null, selected, truncated);
    }

    private static String preliminaryReason(
            NavWorldSnapshot world,
            StationPlacement placement,
            double distance,
            double maxDistance) {
        if (!PlacePlanner.isPassableTarget(world, placement, true)) {
            return "target_occupied";
        }
        if (PlacePlanner.hasDangerousNeighbour(world, placement.x(), placement.y(), placement.z())) {
            return "unsafe_hazard";
        }
        if (!(distance <= maxDistance)) {
            return "out_of_range";
        }
        return null;
    }

    private static Proposal better(Proposal first, Proposal second) {
        int firstRank = rank(first.reason());
        int secondRank = rank(second.reason());
        if (firstRank != secondRank) {
            return firstRank <= secondRank ? first : second;
        }
        if (first.placement() != null
                && second.placement() != null
                && first.placement().face() != second.placement().face()) {
            if (first.placement().face() == Direction.UP) {
                return first;
            }
            if (second.placement().face() == Direction.UP) {
                return second;
            }
        }
        int distanceOrder = Double.compare(first.distance(), second.distance());
        if (distanceOrder != 0) {
            return distanceOrder < 0 ? first : second;
        }
        return first;
    }

    private static int rank(String reason) {
        if (reason == null) {
            return 0;
        }
        return switch (reason) {
            case "out_of_range" -> 1;
            case "no_los" -> 2;
            case "unsafe_hazard" -> 3;
            case "target_occupied" -> 4;
            default -> 5;
        };
    }

    /** Four yaw-relative offsets (front/left/right/back) at 1-3 blocks. */
    private static List<Offset> anchors(NavPlayerState player) {
        double yaw = Math.toRadians(player.yaw());
        double frontX = -Math.sin(yaw);
        double frontZ = Math.cos(yaw);
        double leftX = Math.cos(yaw);
        double leftZ = Math.sin(yaw);
        List<Offset> offsets = new ArrayList<>();
        for (double distance = ANCHOR_MIN; distance <= ANCHOR_MAX; distance++) {
            for (int height : ANCHOR_HEIGHTS) {
                addOffset(offsets, frontX * distance, frontZ * distance, height);
                addOffset(offsets, -frontX * distance, -frontZ * distance, height);
                addOffset(offsets, leftX * distance, leftZ * distance, height);
                addOffset(offsets, -leftX * distance, -leftZ * distance, height);
            }
        }
        return offsets;
    }

    private static void addOffset(List<Offset> offsets, double dx, double dz, int height) {
        Offset offset = new Offset((int) Math.round(dx), (int) Math.round(dz), height);
        if (!offsets.contains(offset)) {
            offsets.add(offset);
        }
    }

    private record Offset(int dx, int dz, int height) {}

    private record TargetCell(int x, int y, int z) {}

    private record Proposal(StationPlacement placement, Double distance, String reason) {}

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
