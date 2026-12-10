package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Pure L2 candidate planner for multi-target {@code views.reach}. L1 requests
 * block ids, not coordinates: this class asks {@link SceneProbe} for at most
 * {@value SceneProbe#MAX_GROUP_POINTS} exposed points per requested id from the
 * scene perception cube, runs the existing {@link BlockReachPlanner} for each
 * point, ranks the surviving options and returns only the bounded top list.
 *
 * <p>Scoring (lower is better) starts from the existing eye-to-block-centre
 * distance, then adds the actual player-foot-to-stand-centre distance plus:
 * <ul>
 *   <li>stand penalty by {@code dy = max(0, player.footY - stand.y())}:
 *       0 for dy=0, +2 for dy=1, +8 for dy=2, +20 for dy&gt;=3;</li>
 *   <li>target penalty {@code min(2, max(0, player.footY - target.y) * 0.5)}.</li>
 * </ul>
 * Including the player-to-stand distance fixes the {@code mc_goto 树} failure
 * mode where the perception cube can report a target 26 blocks away: its local
 * stand-to-block reach looked short, so a far target used to outrank a nearby
 * one. Candidates whose player-to-stand distance exceeds {@code max_walk}
 * (default {@value #DEFAULT_MAX_WALK}, request-tunable) or whose stand-to-block
 * distance exceeds the supplied interaction reach are filtered out. Equal
 * scores are ordered by player-distance squared (nearest player first), not by
 * block id/x.
 *
 * <p>Every filter rejection is reported as an additive
 * {@link ReachCandidatesResult.Rejected} diagnostic with {@code score},
 * {@code player_distance}, {@code stand_distance} and a stable {@code reason};
 * surviving candidates carry the same additive fields. With {@code check_return}
 * the planner also drops every target point whose bounded BFS has no return
 * path. The optional multi-target {@code direction} filter keeps only candidates
 * whose target block has the requested bearing relative to the captured player
 * yaw (four 90-degree sectors around the look direction); it filters before
 * truncation. The optional visibility filter tests the candidate stand/face pair
 * and rejects occluded candidates with the stable {@code not_visible} reason;
 * it also runs before sorting/truncation. Like the other filters it is injected
 * by the caller, so this pure class never casts a world clip itself. The planner
 * never writes the world, input or navigation.
 */
final class ReachCandidatesPlanner {
    /** Default hard cap for the player-to-stand walk; request-tunable. */
    static final double DEFAULT_MAX_WALK = 24.0;
    static final double MIN_MAX_WALK = 1.0;
    static final double MAX_MAX_WALK = 64.0;
    /** Default interaction reach used by the package-visible ranking tests. */
    static final double DEFAULT_REACH = 4.5;
    /**
     * Legacy local safety ceiling, now applied to the stand/target part only.
     * It keeps dropping deep stands (three or more blocks below the player)
     * while the player-distance cap is enforced separately by {@code max_walk}.
     */
    static final double MAX_LOCAL_SCORE = 20.0;

    static final String FRONT = "front";
    static final String BACK = "back";
    static final String LEFT = "left";
    static final String RIGHT = "right";
    /** Candidates with a smaller horizontal offset have no usable bearing. */
    static final double BEARING_EPSILON = 0.5;

    static final String REASON_PLAYER_TOO_FAR = "player_too_far";
    static final String REASON_OUT_OF_REACH = "out_of_reach";
    static final String REASON_NOT_RETURNABLE = "not_returnable";
    static final String REASON_DIRECTION = "direction";
    static final String REASON_SCORE_TOO_HIGH = "score_too_high";
    static final String REASON_NOT_VISIBLE = "not_visible";
    static final String REASON_UNREACHABLE = "unreachable";

    private ReachCandidatesPlanner() {}

    /**
     * Plans and ranks candidates for up to eight requested block ids.
     *
     * @param unbreakable optional client-thread check; unbreakable targets are
     *     skipped rather than surfacing a per-target error
     */
    static ReachCandidatesResult plan(
            NavSnapshot snapshot,
            List<String> targetIds,
            int maxCandidates,
            boolean checkReturn,
            double reach,
            Predicate<GatherBlock> unbreakable)
            throws ClientException {
        return plan(
                snapshot,
                targetIds,
                maxCandidates,
                checkReturn,
                reach,
                unbreakable,
                null,
                DEFAULT_MAX_WALK);
    }

    /**
     * Same plan with the optional multi-target {@code direction} filter
     * ({@code front/back/left/right}); {@code null} keeps every candidate.
     */
    static ReachCandidatesResult plan(
            NavSnapshot snapshot,
            List<String> targetIds,
            int maxCandidates,
            boolean checkReturn,
            double reach,
            Predicate<GatherBlock> unbreakable,
            String direction)
            throws ClientException {
        return plan(
                snapshot,
                targetIds,
                maxCandidates,
                checkReturn,
                reach,
                unbreakable,
                direction,
                DEFAULT_MAX_WALK);
    }

    /**
     * Same plan with the request-tunable {@code maxWalk} player-to-stand cap.
     */
    static ReachCandidatesResult plan(
            NavSnapshot snapshot,
            List<String> targetIds,
            int maxCandidates,
            boolean checkReturn,
            double reach,
            Predicate<GatherBlock> unbreakable,
            String direction,
            double maxWalk)
            throws ClientException {
        return plan(
                snapshot,
                targetIds,
                maxCandidates,
                checkReturn,
                reach,
                unbreakable,
                direction,
                maxWalk,
                null);
    }

    /**
     * Full plan with an optional candidate-visibility filter. The filter is
     * applied after the existing reach/return/direction/bounds gates and before
     * sorting/truncation, so an occluded candidate can never hide a later
     * visible one. Rejections use the stable {@code not_visible} reason. A
     * {@code null} predicate keeps the legacy behaviour.
     */
    static ReachCandidatesResult plan(
            NavSnapshot snapshot,
            List<String> targetIds,
            int maxCandidates,
            boolean checkReturn,
            double reach,
            Predicate<GatherBlock> unbreakable,
            String direction,
            double maxWalk,
            Predicate<ReachCandidatesResult.Candidate> visibility)
            throws ClientException {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            throw new ClientException(503, "reach_unavailable", "The client could not inspect the target");
        }
        NavPlayerState player = snapshot.player();
        Map<String, List<SceneSummary.Point>> points = SceneProbe.requestedBlockPoints(
                snapshot, SceneProbe.DEFAULT_PERCEPTION_SIZE, targetIds);
        List<BlockReachResult> planned = new ArrayList<>();
        for (String id : targetIds) {
            for (SceneSummary.Point point : points.getOrDefault(id, List.of())) {
                GatherBlock target = new GatherBlock(point.x(), point.y(), point.z());
                if (unbreakable != null && unbreakable.test(target)) {
                    continue;
                }
                planned.add(BlockReachPlanner.plan(
                        snapshot.world(), player, target, id, reach, false, checkReturn));
            }
        }
        return rank(
                player, planned, maxCandidates, checkReturn, direction, maxWalk, reach, visibility);
    }

    /**
     * Score, filter and rank already-planned target points. Package-visible so
     * the scoring/limit contract can be tested without a Minecraft client.
     */
    static ReachCandidatesResult rank(
            NavPlayerState player,
            List<BlockReachResult> planned,
            int maxCandidates,
            boolean checkReturn) {
        return rank(
                player,
                planned,
                maxCandidates,
                checkReturn,
                null,
                DEFAULT_MAX_WALK,
                DEFAULT_REACH);
    }

    /**
     * Same ranking with the optional direction filter. The filter only removes
     * candidates whose target block is outside the requested yaw-relative
     * sector; the surviving entries keep their existing score order and the
     * truncation flag counts only the filtered list.
     */
    static ReachCandidatesResult rank(
            NavPlayerState player,
            List<BlockReachResult> planned,
            int maxCandidates,
            boolean checkReturn,
            String direction) {
        return rank(
                player,
                planned,
                maxCandidates,
                checkReturn,
                direction,
                DEFAULT_MAX_WALK,
                DEFAULT_REACH);
    }

    /**
     * Full ranking contract with the player-distance cap and interaction reach.
     * Rejections are collected as additive diagnostics instead of being
     * silently dropped.
     */
    static ReachCandidatesResult rank(
            NavPlayerState player,
            List<BlockReachResult> planned,
            int maxCandidates,
            boolean checkReturn,
            String direction,
            double maxWalk,
            double reach) {
        return rank(player, planned, maxCandidates, checkReturn, direction, maxWalk, reach, null);
    }

    /**
     * Full ranking contract plus the optional visibility filter. A candidate is
     * tested only after every existing gate accepts it, but still before sorting
     * and {@code maxCandidates} truncation; failures are reported as
     * {@code not_visible}. The predicate is fail-closed: a predicate exception
     * rejects the candidate instead of surfacing an unhandled runtime error.
     */
    static ReachCandidatesResult rank(
            NavPlayerState player,
            List<BlockReachResult> planned,
            int maxCandidates,
            boolean checkReturn,
            String direction,
            double maxWalk,
            double reach,
            Predicate<ReachCandidatesResult.Candidate> visibility) {
        if (direction != null && !isValidDirection(direction)) {
            throw new IllegalArgumentException("direction must be front, back, left or right");
        }
        List<ReachCandidatesResult.Candidate> ranked = new ArrayList<>();
        List<ReachCandidatesResult.Rejected> filtered = new ArrayList<>();
        for (BlockReachResult result : planned) {
            if (!result.reachable() || result.stand() == null || result.distance() == null) {
                filtered.add(rejected(
                        result,
                        null,
                        null,
                        null,
                        result.error() == null ? REASON_UNREACHABLE : result.error()));
                continue;
            }
            double playerDistance = playerDistance(player, result.stand());
            double score = score(player, result, playerDistance);
            if (checkReturn && !Boolean.TRUE.equals(result.returnable())) {
                filtered.add(rejected(
                        result, playerDistance, result.distance(), score, REASON_NOT_RETURNABLE));
                continue;
            }
            if (direction != null
                    && !direction.equals(relativeDirection(player, result.x(), result.z()))) {
                filtered.add(rejected(
                        result, playerDistance, result.distance(), score, REASON_DIRECTION));
                continue;
            }
            if (playerDistance > maxWalk) {
                filtered.add(rejected(
                        result, playerDistance, result.distance(), score, REASON_PLAYER_TOO_FAR));
                continue;
            }
            if (result.distance() > reach) {
                filtered.add(rejected(
                        result, playerDistance, result.distance(), score, REASON_OUT_OF_REACH));
                continue;
            }
            if (localScore(player, result) > MAX_LOCAL_SCORE) {
                filtered.add(rejected(
                        result, playerDistance, result.distance(), score, REASON_SCORE_TOO_HIGH));
                continue;
            }
            ReachCandidatesResult.Candidate candidate = new ReachCandidatesResult.Candidate(
                    result.block(),
                    result.x(),
                    result.y(),
                    result.z(),
                    result.stand(),
                    result.face(),
                    result.distance(),
                    result.returnable(),
                    score,
                    round(playerDistance),
                    result.distance());
            if (visibility != null && !isVisible(visibility, candidate)) {
                filtered.add(rejected(
                        result, playerDistance, result.distance(), score, REASON_NOT_VISIBLE));
                continue;
            }
            ranked.add(candidate);
        }
        Comparator<ReachCandidatesResult.Candidate> order = Comparator
                .comparingDouble(ReachCandidatesResult.Candidate::score)
                // Equal score: the stand nearest the player wins, not block id/x.
                .thenComparingDouble(candidate -> playerDistanceSq(player, candidate.stand()))
                .thenComparingDouble(ReachCandidatesResult.Candidate::standDistance)
                .thenComparing(ReachCandidatesResult.Candidate::block)
                .thenComparingInt(ReachCandidatesResult.Candidate::x)
                .thenComparingInt(ReachCandidatesResult.Candidate::y)
                .thenComparingInt(ReachCandidatesResult.Candidate::z)
                .thenComparingInt(candidate -> candidate.stand().x())
                .thenComparingInt(candidate -> candidate.stand().y())
                .thenComparingInt(candidate -> candidate.stand().z())
                .thenComparing(candidate -> BlockReachResult.faceName(candidate.face()));
        ranked.sort(order);
        boolean truncated = ranked.size() > maxCandidates;
        List<ReachCandidatesResult.Candidate> selected = truncated
                ? List.copyOf(ranked.subList(0, maxCandidates))
                : List.copyOf(ranked);
        return new ReachCandidatesResult(selected, truncated, filtered, maxWalk, reach);
    }

    /**
     * Fail-closed visibility application. The injected predicate is a world
     * fact (typically a live outline clip from the candidate stand eye to the
     * face centre); a failure to evaluate it must reject the candidate rather
     * than let an unverified stand/face through.
     */
    private static boolean isVisible(
            Predicate<ReachCandidatesResult.Candidate> visibility,
            ReachCandidatesResult.Candidate candidate) {
        try {
            return visibility.test(candidate);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static ReachCandidatesResult.Rejected rejected(
            BlockReachResult result,
            Double playerDistance,
            Double standDistance,
            Double score,
            String reason) {
        return new ReachCandidatesResult.Rejected(
                result.block(),
                result.x(),
                result.y(),
                result.z(),
                result.stand(),
                result.face(),
                standDistance,
                playerDistance == null ? null : round(playerDistance),
                score,
                reason);
    }

    static boolean isValidDirection(String direction) {
        return StatusQuery.Reach.DIRECTIONS.contains(direction);
    }

    /**
     * Yaw-relative bearing of a target block from the player, in four
     * 90-degree sectors. Vanilla yaw 0 looks toward +Z; positive yaw turns
     * left. The relative angle is computed from the world bearing
     * {@code atan2(dx, dz)} and the captured yaw, so the result follows the
     * player's current view instead of any L1-specific quadrant copy. A target
     * within half a block horizontally has no usable bearing and is reported as
     * {@code front}, matching the legacy "directly above/below" intent.
     */
    static String relativeDirection(NavPlayerState player, int x, int z) {
        double dx = x + 0.5 - player.x();
        double dz = z + 0.5 - player.z();
        if (Math.abs(dx) < BEARING_EPSILON && Math.abs(dz) < BEARING_EPSILON) {
            return FRONT;
        }
        double bearing = Math.toDegrees(Math.atan2(dx, dz));
        double relative = PlayerAim.wrapDegrees(bearing + player.yaw());
        if (relative >= -45.0 && relative <= 45.0) {
            return FRONT;
        }
        if (relative > 45.0 && relative <= 135.0) {
            return LEFT;
        }
        if (relative >= -135.0 && relative < -45.0) {
            return RIGHT;
        }
        return BACK;
    }

    /** Actual foot-to-stand-centre distance used by both score and filtering. */
    static double playerDistance(NavPlayerState player, NavPoint stand) {
        return Math.sqrt(playerDistanceSq(player, stand));
    }

    private static double playerDistanceSq(NavPlayerState player, NavPoint stand) {
        return NavGeometry.distanceSq(player, stand);
    }

    /**
     * Score = player→stand distance + eye/stand distance + stand penalty +
     * target penalty, rounded to two decimals. Package-visible for ranking
     * tests.
     */
    static double score(NavPlayerState player, BlockReachResult planned) {
        return score(player, planned, playerDistance(player, planned.stand()));
    }

    private static double score(
            NavPlayerState player, BlockReachResult planned, double playerDistance) {
        return round(playerDistance + localScore(player, planned));
    }

    /** Stand/target part of the score; also keeps the legacy local ceiling. */
    private static double localScore(NavPlayerState player, BlockReachResult planned) {
        NavPoint stand = planned.stand();
        int standDrop = Math.max(0, player.footY() - stand.y());
        double standPenalty = switch (standDrop) {
            case 0 -> 0.0;
            case 1 -> 2.0;
            case 2 -> 8.0;
            default -> 20.0;
        };
        double targetPenalty = Math.min(2.0, Math.max(0, player.footY() - planned.y()) * 0.5);
        return planned.distance() + standPenalty + targetPenalty;
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
