package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class ReachCandidatesPlannerTest {
    private static final String STONE = "minecraft:stone";
    private static final String ORE = "minecraft:gold_ore";
    private static final double REACH = 4.25;
    private static final NavPlayerState PLAYER = NavTestWorld.player(0, 64, 0);

    @Test
    void oneLevelLowerNearPointScoresBelowSameLevelFarPoint() {
        BlockReachResult farSameLevel = BlockReachResult.reachable(
                STONE, new GatherBlock(0, 64, 0), new NavPoint(2, 64, 0), Direction.UP, 4.0, true, 4);
        BlockReachResult nearLower = BlockReachResult.reachable(
                STONE, new GatherBlock(1, 63, 0), new NavPoint(1, 63, 0), Direction.UP, 1.0, true, 2);

        // Score now includes the actual player-to-stand distance: farSameLevel
        // is 2.0 blocks from the player, nearLower is sqrt(2) away.
        assertEquals(6.0, ReachCandidatesPlanner.score(PLAYER, farSameLevel), 1.0E-9);
        assertEquals(4.91, ReachCandidatesPlanner.score(PLAYER, nearLower), 1.0E-9);
        assertEquals(
                2.0,
                ReachCandidatesPlanner.playerDistance(PLAYER, farSameLevel.stand()),
                1.0E-9);

        ReachCandidatesResult ranked = ReachCandidatesPlanner.rank(
                PLAYER, List.of(farSameLevel, nearLower), 4, true);
        assertEquals(2, ranked.candidates().size());
        ReachCandidatesResult.Candidate first = ranked.candidates().get(0);
        assertEquals(1, first.x());
        assertEquals(63, first.y());
        assertTrue(first.score() < ranked.candidates().get(1).score());
        assertEquals(Boolean.TRUE, first.returnable());
        assertEquals(1.41, first.playerDistance(), 1.0E-9);
        assertEquals(1.0, first.standDistance(), 1.0E-9);

        ReachCandidatesResult limited = ReachCandidatesPlanner.rank(
                PLAYER, List.of(farSameLevel, nearLower), 1, true);
        assertTrue(limited.truncated());
        assertEquals(1, limited.candidates().size());
        assertEquals(1, limited.candidates().get(0).x());
    }

    @Test
    void checkReturnFiltersNonReturnableCandidatesWhileUncheckedKeepsThem() {
        BlockReachResult safe = BlockReachResult.reachable(
                STONE, new GatherBlock(1, 64, 0), new NavPoint(2, 64, 0), Direction.UP, 1.5, true, 1);
        BlockReachResult notReturnable = BlockReachResult.reachable(
                STONE, new GatherBlock(2, 64, 0), new NavPoint(3, 64, 0), Direction.UP, 1.5, false, null);

        ReachCandidatesResult checked = ReachCandidatesPlanner.rank(
                PLAYER, List.of(safe, notReturnable), 4, true);
        assertEquals(1, checked.candidates().size());
        assertEquals(1, checked.candidates().get(0).x());
        assertEquals(1, checked.filteredCount());
        assertEquals(
                ReachCandidatesPlanner.REASON_NOT_RETURNABLE,
                checked.filtered().get(0).reason());

        ReachCandidatesResult unchecked = ReachCandidatesPlanner.rank(
                PLAYER, List.of(safe, notReturnable), 4, false);
        assertEquals(2, unchecked.candidates().size());
        assertEquals(0, unchecked.filteredCount());
    }

    @Test
    void candidatesBeyondMaxWalkOrReachAreFilteredWithDiagnostics() {
        BlockReachResult tooFar = BlockReachResult.reachable(
                STONE, new GatherBlock(27, 64, 0), new NavPoint(26, 64, 0), Direction.UP, 2.0);
        BlockReachResult outOfReach = BlockReachResult.reachable(
                STONE, new GatherBlock(1, 64, 0), new NavPoint(1, 64, 0), Direction.UP, 4.5);

        ReachCandidatesResult result = ReachCandidatesPlanner.rank(
                PLAYER,
                List.of(tooFar, outOfReach),
                4,
                false,
                null,
                ReachCandidatesPlanner.DEFAULT_MAX_WALK,
                REACH);

        assertEquals(0, result.candidates().size());
        assertEquals(2, result.filteredCount());
        assertEquals(2, result.filteredReasons().size());
        assertEquals(1, result.filteredReasons().get(ReachCandidatesPlanner.REASON_PLAYER_TOO_FAR));
        assertEquals(1, result.filteredReasons().get(ReachCandidatesPlanner.REASON_OUT_OF_REACH));
        ReachCandidatesResult.Rejected far = result.filtered().get(0);
        assertEquals(ReachCandidatesPlanner.REASON_PLAYER_TOO_FAR, far.reason());
        assertTrue(far.playerDistance() > ReachCandidatesPlanner.DEFAULT_MAX_WALK);
        assertEquals(2.0, far.standDistance(), 1.0E-9);
        assertNotNull(far.score());
        assertEquals(ReachCandidatesPlanner.REASON_OUT_OF_REACH, result.filtered().get(1).reason());
    }

    @Test
    void deepStandStillHitsTheLegacyLocalScoreCeiling() {
        // stand 4 below the player: local part = 20 + 1.0 + 2.0 > 20, so the
        // old safety rule still drops it (player distance is only 4.0).
        BlockReachResult tooLow = BlockReachResult.reachable(
                STONE, new GatherBlock(0, 60, 0), new NavPoint(0, 60, 0), Direction.UP, 1.0);

        ReachCandidatesResult result = ReachCandidatesPlanner.rank(
                PLAYER, List.of(tooLow), 4, false);
        assertEquals(0, result.candidates().size());
        assertEquals(
                ReachCandidatesPlanner.REASON_SCORE_TOO_HIGH, result.filtered().get(0).reason());
        assertEquals(27.0, ReachCandidatesPlanner.score(PLAYER, tooLow), 1.0E-9);
    }

    @Test
    void maxWalkIsTunablePerRequest() {
        BlockReachResult atThree = BlockReachResult.reachable(
                STONE, new GatherBlock(2, 64, 0), new NavPoint(3, 64, 0), Direction.UP, 1.5);
        // Player-to-stand is 3.0: rejected at max_walk 2, accepted at 4.
        ReachCandidatesResult tight = ReachCandidatesPlanner.rank(
                PLAYER, List.of(atThree), 4, false, null, 2.0, REACH);
        assertEquals(0, tight.candidates().size());
        assertEquals(ReachCandidatesPlanner.REASON_PLAYER_TOO_FAR, tight.filtered().get(0).reason());
        assertEquals(2.0, tight.maxWalk(), 1.0E-9);

        ReachCandidatesResult loose = ReachCandidatesPlanner.rank(
                PLAYER, List.of(atThree), 4, false, null, 4.0, REACH);
        assertEquals(1, loose.candidates().size());
        assertEquals(4.0, loose.maxWalk(), 1.0E-9);
    }

    @Test
    void equalScorePrefersNearestPlayerNotLowestX() {
        // Both score 5.0. The legacy x tie-break would put the x=0 target first;
        // the nearer player stand (x=1) must win instead.
        BlockReachResult farther = BlockReachResult.reachable(
                STONE, new GatherBlock(0, 64, 0), new NavPoint(3, 64, 0), Direction.UP, 2.0);
        BlockReachResult nearer = BlockReachResult.reachable(
                STONE, new GatherBlock(2, 64, 0), new NavPoint(1, 64, 0), Direction.UP, 4.0);
        assertEquals(
                ReachCandidatesPlanner.score(PLAYER, farther),
                ReachCandidatesPlanner.score(PLAYER, nearer),
                1.0E-9);

        ReachCandidatesResult result = ReachCandidatesPlanner.rank(
                PLAYER, List.of(farther, nearer), 4, false);
        assertEquals(2, result.candidates().size());
        assertEquals(2, result.candidates().get(0).x());
        assertEquals(1.0, result.candidates().get(0).playerDistance(), 1.0E-9);
        assertEquals(3.0, result.candidates().get(1).playerDistance(), 1.0E-9);
    }

    @Test
    void reachDiagnosticsJsonIsAdditive() {
        BlockReachResult kept = BlockReachResult.reachable(
                STONE, new GatherBlock(2, 64, 0), new NavPoint(1, 64, 0), Direction.UP, 1.5, true, 1);
        BlockReachResult far = BlockReachResult.reachable(
                STONE, new GatherBlock(27, 64, 0), new NavPoint(26, 64, 0), Direction.UP, 2.0, true, null);

        ReachCandidatesResult result = ReachCandidatesPlanner.rank(
                PLAYER, List.of(kept, far), 4, true);
        JsonObject json = result.toJson();

        assertEquals(
                ReachCandidatesPlanner.DEFAULT_MAX_WALK, json.get("max_walk").getAsDouble(), 1.0E-9);
        assertEquals(ReachCandidatesPlanner.DEFAULT_REACH, json.get("reach").getAsDouble(), 1.0E-9);
        assertEquals(1, json.getAsJsonArray("candidates").size());
        JsonObject candidate = json.getAsJsonArray("candidates").get(0).getAsJsonObject();
        // Existing fields stay intact; diagnostic fields are additive.
        assertEquals(1.5, candidate.get("distance").getAsDouble(), 1.0E-9);
        assertEquals(1.5, candidate.get("stand_distance").getAsDouble(), 1.0E-9);
        assertEquals(1.0, candidate.get("player_distance").getAsDouble(), 1.0E-9);
        assertTrue(candidate.get("score").getAsDouble() >= 2.5);
        assertTrue(candidate.get("reason").isJsonNull());
        assertEquals(1, json.get("filtered_count").getAsInt());
        JsonObject rejected = json.getAsJsonArray("filtered").get(0).getAsJsonObject();
        assertEquals(ReachCandidatesPlanner.REASON_PLAYER_TOO_FAR, rejected.get("reason").getAsString());
        assertTrue(rejected.get("player_distance").getAsDouble() > 24.0);
        assertEquals(2.0, rejected.get("stand_distance").getAsDouble(), 1.0E-9);
        assertEquals(
                1,
                json.getAsJsonObject("filtered_reasons")
                        .get(ReachCandidatesPlanner.REASON_PLAYER_TOO_FAR)
                        .getAsInt());
    }

    @Test
    void directionFiltersByCapturedYawAndKeepsScoreOrder() {
        // PLAYER yaw 0 looks toward +Z: +Z front, +X left, -X right, -Z back.
        BlockReachResult front = BlockReachResult.reachable(
                STONE, new GatherBlock(0, 64, 3), new NavPoint(1, 64, 3), Direction.UP, 3.0);
        BlockReachResult left = BlockReachResult.reachable(
                STONE, new GatherBlock(3, 64, 0), new NavPoint(2, 64, 0), Direction.UP, 1.0);
        BlockReachResult right = BlockReachResult.reachable(
                STONE, new GatherBlock(-3, 64, 0), new NavPoint(-2, 64, 0), Direction.UP, 2.0);
        BlockReachResult back = BlockReachResult.reachable(
                STONE, new GatherBlock(0, 64, -3), new NavPoint(1, 64, -3), Direction.UP, 2.5);

        List<BlockReachResult> all = List.of(front, left, right, back);
        ReachCandidatesResult unfiltered = ReachCandidatesPlanner.rank(PLAYER, all, 4, false);
        assertEquals(
                List.of(3, -3, 0, 0),
                unfiltered.candidates().stream().map(ReachCandidatesResult.Candidate::x).toList());
        assertEquals(
                List.of(0, 0, -3, 3),
                unfiltered.candidates().stream().map(ReachCandidatesResult.Candidate::z).toList());

        assertDirectionKeepsOnly(
                ReachCandidatesPlanner.rank(PLAYER, all, 4, false, "front"), 0, 3);
        assertDirectionKeepsOnly(
                ReachCandidatesPlanner.rank(PLAYER, all, 4, false, "left"), 3, 0);
        assertDirectionKeepsOnly(
                ReachCandidatesPlanner.rank(PLAYER, all, 4, false, "right"), -3, 0);
        assertDirectionKeepsOnly(
                ReachCandidatesPlanner.rank(PLAYER, all, 4, false, "back"), 0, -3);

        ReachCandidatesResult empty = ReachCandidatesPlanner.rank(
                PLAYER, List.of(front), 4, false, "back");
        assertEquals(0, empty.candidates().size());
        assertFalse(empty.truncated());
        assertEquals(ReachCandidatesPlanner.REASON_DIRECTION, empty.filtered().get(0).reason());

        // Truncation counts only the filtered list, and surviving order still
        // follows score (front is the sole result after left is filtered).
        ReachCandidatesResult filteredThenLimited = ReachCandidatesPlanner.rank(
                PLAYER, List.of(left, front), 1, false, "front");
        assertEquals(1, filteredThenLimited.candidates().size());
        assertEquals(0, filteredThenLimited.candidates().get(0).x());
        assertEquals(3, filteredThenLimited.candidates().get(0).z());
        assertFalse(filteredThenLimited.truncated());
    }

    @Test
    void directionUsesTheCurrentYawAndTreatsVerticalTargetsAsFront() {
        NavPlayerState west = NavTestWorld.player(0, 64, 0, 90.0F, 0.0F);

        assertEquals("front", ReachCandidatesPlanner.relativeDirection(west, -3, 0));
        assertEquals("left", ReachCandidatesPlanner.relativeDirection(west, 0, 3));
        assertEquals("right", ReachCandidatesPlanner.relativeDirection(west, 0, -3));
        assertEquals("back", ReachCandidatesPlanner.relativeDirection(west, 3, 0));
        // A target in the player's own column has no usable bearing.
        assertEquals("front", ReachCandidatesPlanner.relativeDirection(west, 0, 0));
    }

    private static void assertDirectionKeepsOnly(
            ReachCandidatesResult result, int expectedX, int expectedZ) {
        assertEquals(1, result.candidates().size());
        assertEquals(expectedX, result.candidates().get(0).x());
        assertEquals(expectedZ, result.candidates().get(0).z());
        assertFalse(result.truncated());
    }

    @Test
    void visibilityFilterDropsInvisibleCandidatesBeforeTruncation() {
        // Scores are 2.0, 4.0 and 6.0 respectively, so the two invisible
        // candidates would fill max_candidates=1 if truncation ran first.
        BlockReachResult invisibleNear = BlockReachResult.reachable(
                STONE, new GatherBlock(2, 64, 0), new NavPoint(1, 64, 0), Direction.UP, 1.0);
        BlockReachResult invisibleMiddle = BlockReachResult.reachable(
                STONE, new GatherBlock(3, 64, 0), new NavPoint(2, 64, 0), Direction.UP, 2.0);
        BlockReachResult visibleFar = BlockReachResult.reachable(
                STONE, new GatherBlock(4, 64, 0), new NavPoint(3, 64, 0), Direction.UP, 3.0);
        List<Direction> checked = new java.util.ArrayList<>();

        ReachCandidatesResult result = ReachCandidatesPlanner.rank(
                PLAYER,
                List.of(invisibleNear, invisibleMiddle, visibleFar),
                1,
                false,
                null,
                ReachCandidatesPlanner.DEFAULT_MAX_WALK,
                REACH,
                candidate -> {
                    checked.add(candidate.face());
                    return candidate.x() == 4;
                });

        assertEquals(1, result.candidates().size());
        assertEquals(4, result.candidates().get(0).x());
        assertFalse(result.truncated());
        assertEquals(2, result.filteredCount());
        assertEquals(
                2, result.filteredReasons().get(ReachCandidatesPlanner.REASON_NOT_VISIBLE));
        assertTrue(result.filtered().stream()
                .allMatch(rejected -> ReachCandidatesPlanner.REASON_NOT_VISIBLE.equals(
                        rejected.reason())));
        // The predicate saw the lower-score candidates too: filtering runs
        // before the top-list truncation, not after it.
        assertEquals(List.of(Direction.UP, Direction.UP, Direction.UP), checked);

        JsonObject json = result.toJson();
        assertEquals(
                2,
                json.getAsJsonObject("filtered_reasons")
                        .get(ReachCandidatesPlanner.REASON_NOT_VISIBLE)
                        .getAsInt());
        assertEquals(
                ReachCandidatesPlanner.REASON_NOT_VISIBLE,
                json.getAsJsonArray("filtered").get(0).getAsJsonObject().get("reason").getAsString());
    }

    @Test
    void visibilityPredicateFailureIsFailClosed() {
        BlockReachResult target = BlockReachResult.reachable(
                STONE, new GatherBlock(2, 64, 0), new NavPoint(1, 64, 0), Direction.UP, 1.0);

        ReachCandidatesResult result = ReachCandidatesPlanner.rank(
                PLAYER,
                List.of(target),
                4,
                false,
                null,
                ReachCandidatesPlanner.DEFAULT_MAX_WALK,
                REACH,
                candidate -> {
                    throw new IllegalStateException("level went away");
                });

        assertEquals(0, result.candidates().size());
        assertEquals(
                ReachCandidatesPlanner.REASON_NOT_VISIBLE, result.filtered().get(0).reason());
    }

    @Test
    void planForwardsTheVisibilityPredicate() throws Exception {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(2, 64, 0, NavBlockKind.SOLID, ORE);
        NavSnapshot snapshot = new NavSnapshot(builder.build(), PLAYER);

        ReachCandidatesResult result = ReachCandidatesPlanner.plan(
                snapshot,
                List.of(ORE),
                4,
                false,
                REACH,
                null,
                null,
                ReachCandidatesPlanner.DEFAULT_MAX_WALK,
                candidate -> false);

        assertEquals(0, result.candidates().size());
        assertEquals(
                ReachCandidatesPlanner.REASON_NOT_VISIBLE, result.filtered().get(0).reason());
    }

    @Test
    void requestedEnumerationKeepsAtMostFourNearestPoints() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        for (int x = 1; x <= 6; x++) {
            builder.set(x, 64, 0, NavBlockKind.SOLID, ORE);
        }
        NavSnapshot snapshot = new NavSnapshot(builder.build(), PLAYER);

        Map<String, List<SceneSummary.Point>> points = SceneProbe.requestedBlockPoints(
                snapshot, SceneProbe.DEFAULT_PERCEPTION_SIZE, List.of(ORE));

        assertEquals(4, points.get(ORE).size());
        assertEquals(1, points.get(ORE).get(0).x());
    }

    @Test
    void planEnumeratesARequestedPointAndBuildsAnUncheckedCandidate() throws Exception {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(2, 64, 0, NavBlockKind.SOLID, ORE);
        NavSnapshot snapshot = new NavSnapshot(builder.build(), PLAYER);

        ReachCandidatesResult result = ReachCandidatesPlanner.plan(
                snapshot, List.of(ORE), 4, false, REACH, null);

        assertFalse(result.truncated());
        assertEquals(1, result.candidates().size());
        ReachCandidatesResult.Candidate candidate = result.candidates().get(0);
        assertEquals(ORE, candidate.block());
        assertEquals(2, candidate.x());
        assertEquals(64, candidate.y());
        assertEquals(0, candidate.z());
        assertNull(candidate.returnable());
        assertTrue(candidate.distance() > 0.0);
        assertTrue(candidate.score() >= candidate.distance());
        assertTrue(candidate.playerDistance() >= 1.0);
    }

    @Test
    void planDropsATargetTwentySixBlocksAway() throws Exception {
        // Mirrors the live "mc_goto 树 -> mc_break oak" failure: the perception
        // cube can report a target ~26 blocks away whose local stand distance is
        // still short. It must not be selected.
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(30);
        builder.set(27, 64, 0, NavBlockKind.SOLID, ORE);
        NavSnapshot snapshot = new NavSnapshot(builder.build(), PLAYER);

        ReachCandidatesResult result = ReachCandidatesPlanner.plan(
                snapshot, List.of(ORE), 4, false, REACH, null);

        assertEquals(0, result.candidates().size());
        assertTrue(result.filteredCount() >= 1);
        ReachCandidatesResult.Rejected rejected = result.filtered().stream()
                .filter(candidate -> ORE.equals(candidate.block()))
                .findFirst()
                .orElseThrow();
        assertEquals(ReachCandidatesPlanner.REASON_PLAYER_TOO_FAR, rejected.reason());
        assertTrue(rejected.playerDistance() > 24.0);
        assertEquals(ReachCandidatesPlanner.DEFAULT_MAX_WALK, result.maxWalk(), 1.0E-9);
    }

    @Test
    void planCheckReturnMarksTheBoundedBfsCandidateReturnable() throws Exception {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(2, 64, 0, NavBlockKind.SOLID, ORE);
        NavSnapshot snapshot = new NavSnapshot(builder.build(), PLAYER);

        ReachCandidatesResult result = ReachCandidatesPlanner.plan(
                snapshot, List.of(ORE), 4, true, REACH, null);

        assertEquals(1, result.candidates().size());
        ReachCandidatesResult.Candidate candidate = result.candidates().get(0);
        assertEquals(Boolean.TRUE, candidate.returnable());
        // The target itself is solid before the break: the ranked candidate
        // must use the adjacent original-world surface stand, not (2,64,0).
        assertNotEquals(new NavPoint(candidate.x(), candidate.y(), candidate.z()), candidate.stand());
        assertEquals(new NavPoint(1, 64, 0), candidate.stand());
        assertTrue(NavGeometry.isStandable(
                snapshot.world(), candidate.stand().x(), candidate.stand().y(), candidate.stand().z()));
    }

    @Test
    void planTruncatesAtMaxCandidates() throws Exception {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, 64, 0, NavBlockKind.SOLID, ORE);
        builder.set(2, 64, 0, NavBlockKind.SOLID, ORE);
        NavSnapshot snapshot = new NavSnapshot(builder.build(), PLAYER);

        ReachCandidatesResult result = ReachCandidatesPlanner.plan(
                snapshot, List.of(ORE), 1, false, REACH, null);

        assertTrue(result.truncated());
        assertEquals(1, result.candidates().size());
    }

    @Test
    void planReturnsAnEmptyListWhenTheRequestedIdIsNotPresent() throws Exception {
        NavSnapshot snapshot = new NavSnapshot(NavTestWorld.flat(8), PLAYER);

        ReachCandidatesResult result = ReachCandidatesPlanner.plan(
                snapshot, List.of("minecraft:diamond_ore"), 4, false, REACH, null);

        assertEquals(0, result.candidates().size());
        assertFalse(result.truncated());
    }
}
