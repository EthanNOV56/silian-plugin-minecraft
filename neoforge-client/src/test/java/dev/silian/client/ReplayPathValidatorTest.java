package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class ReplayPathValidatorTest {
    @Test
    void acceptsWalkJumpUpAndDropEdges() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        // A one-block step gives the +1 jump a real landing.
        builder.set(1, 64, 1, NavBlockKind.SOLID, "minecraft:dirt");
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(1, 64, 0, false),
                new NavPathNode(1, 65, 1, true),
                new NavPathNode(2, 64, 1, false)));

        ReplayPathValidator.Report report =
                ReplayPathValidator.validate(snapshot, 2, 64, 1, result);

        assertEquals(4, report.nodes());
        assertEquals(1, report.walkEdges());
        assertEquals(1, report.jumpEdges());
        assertEquals(1, report.dropEdges());
        assertEquals(Set.of(1), report.dropSizes());
        assertEquals(1, report.maxDrop());
        assertEquals(0, report.gapJumps());
    }

    @Test
    void acceptsSmoothedMultiStepWalk() {
        NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(8), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(3, 64, 0, false)));

        ReplayPathValidator.Report report =
                ReplayPathValidator.validate(snapshot, 3, 64, 0, result);

        assertEquals(1, report.walkEdges());
        assertEquals(3, report.maxWalkSteps());
        assertEquals(0, report.dropEdges());
    }

    @Test
    void productionSupportsOnlyOneCellGaps() {
        assertTrue(NavigationPathfinder.ENABLE_GAP_JUMPS);
        assertEquals(1, NavigationPathfinder.PRODUCTION_MAX_GAP_BLOCKS);
    }

    @Test
    void acceptsProductionOneCellGapJump() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, 63, 0, NavBlockKind.AIR, null);
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(2, 64, 0, true)));

        ReplayPathValidator.Report report =
                ReplayPathValidator.validate(snapshot, 2, 64, 0, result);
        assertEquals(1, report.gapJumps());
    }

    @Test
    void rejectsUnflaggedGapJump() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, 63, 0, NavBlockKind.AIR, null);
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(2, 64, 0, false)));

        ReplayPathValidator.ValidationException failure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(snapshot, 2, 64, 0, result));
        assertTrue(failure.getMessage().startsWith("gap_jump_edge:"), failure.getMessage());
    }

    @Test
    void rejectsJumpFlaggedLevelEdge() {
        NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(8), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(2, 64, 0, true)));

        ReplayPathValidator.ValidationException failure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(snapshot, 2, 64, 0, result));
        assertTrue(failure.getMessage().startsWith("gap_jump_edge:jump_flag_without_gap:"),
                failure.getMessage());
    }

    @Test
    void rejectsDiagonalCornerCut() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, 64, 0, NavBlockKind.SOLID, "minecraft:dirt");
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(1, 64, 1, false)));

        ReplayPathValidator.ValidationException failure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(snapshot, 1, 64, 1, result));
        assertTrue(failure.getMessage().startsWith("invalid_level_edge:"), failure.getMessage());
    }

    @Test
    void rejectsDiagonalDropCornerCut() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, 64, 0, NavBlockKind.SOLID, "minecraft:dirt");
        builder.set(1, 63, 1, NavBlockKind.AIR, null);
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(1, 63, 1, false)));

        ReplayPathValidator.ValidationException failure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(snapshot, 1, 63, 1, result));
        assertTrue(failure.getMessage().startsWith("corner_cut_drop:"), failure.getMessage());
    }

    @Test
    void rejectsDiagonalJumpCornerCut() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, 64, 0, NavBlockKind.SOLID, "minecraft:dirt");
        builder.set(1, 64, 1, NavBlockKind.SOLID, "minecraft:dirt");
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(1, 65, 1, true)));

        ReplayPathValidator.ValidationException failure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(snapshot, 1, 65, 1, result));
        assertTrue(failure.getMessage().startsWith("corner_cut_jump:"), failure.getMessage());
    }

    @Test
    void rejectsDropDeeperThanThree() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8, 56, 16);
        builder.set(1, 60, 0, NavBlockKind.AIR, null);
        builder.set(1, 61, 0, NavBlockKind.AIR, null);
        builder.set(1, 62, 0, NavBlockKind.AIR, null);
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(1, 60, 0, false)));

        ReplayPathValidator.ValidationException failure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(snapshot, 1, 60, 0, result));
        assertTrue(failure.getMessage().startsWith("drop_too_deep:"), failure.getMessage());
    }

    @Test
    void rejectsHazardAndUnloadedLanding() {
        NavWorldSnapshot.Builder hazardous = NavTestWorld.flatBuilder(8);
        hazardous.set(2, 64, 0, NavBlockKind.WATER, "minecraft:water");
        NavSnapshot hazardSnapshot = NavTestWorld.snapshot(
                hazardous.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult hazardPath = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(1, 64, 0, false),
                new NavPathNode(2, 64, 0, false),
                new NavPathNode(3, 64, 0, false),
                new NavPathNode(4, 64, 0, false)));
        ReplayPathValidator.ValidationException hazardFailure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(hazardSnapshot, 4, 64, 0, hazardPath));
        assertTrue(hazardFailure.getMessage().startsWith("unsafe_landing:"), hazardFailure.getMessage());

        NavWorldSnapshot.Builder unloaded = NavTestWorld.flatBuilder(8);
        unloaded.set(2, 64, 0, NavBlockKind.UNLOADED, null);
        NavSnapshot unloadedSnapshot = NavTestWorld.snapshot(
                unloaded.build(), NavTestWorld.player(0, 64, 0));
        ReplayPathValidator.ValidationException unloadedFailure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(unloadedSnapshot, 4, 64, 0, hazardPath));
        assertTrue(unloadedFailure.getMessage().startsWith("unsafe_landing:"), unloadedFailure.getMessage());
    }

    @Test
    void rejectsGoalThatIsNotStandableOrSafe() {
        NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(8), NavTestWorld.player(0, 64, 0));

        ReplayPathValidator.ValidationException notStandable = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validateGoal(snapshot, 0, 65, 0));
        assertTrue(notStandable.getMessage().startsWith("goal_not_standable"), notStandable.getMessage());

        NavWorldSnapshot.Builder hazard = NavTestWorld.flatBuilder(8);
        hazard.set(1, 64, 0, NavBlockKind.LAVA, "minecraft:lava");
        NavSnapshot hazardSnapshot = NavTestWorld.snapshot(
                hazard.build(), NavTestWorld.player(0, 64, 0));
        ReplayPathValidator.ValidationException dangerous = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validateGoal(hazardSnapshot, 1, 64, 0));
        assertTrue(dangerous.getMessage().startsWith("goal_not_standable"), dangerous.getMessage());

        ReplayPathValidator.ValidationException outside = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validateGoal(snapshot, 1000, 64, 0));
        assertTrue(outside.getMessage().startsWith("goal_out_of_bounds"), outside.getMessage());
    }

    @Test
    void rejectsJumpUpThatProductionWouldNotFlag() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, 64, 1, NavBlockKind.SOLID, "minecraft:dirt");
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
        NavPathResult result = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(1, 65, 1, false)));

        ReplayPathValidator.ValidationException failure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(snapshot, 1, 65, 1, result));
        assertTrue(failure.getMessage().startsWith("jump_up_not_flagged:"), failure.getMessage());
    }

    @Test
    void rejectsPathThatMissesTheGoalOrStartsElsewhere() {
        NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(8), NavTestWorld.player(0, 64, 0));
        NavPathResult wrongEnd = NavPathResult.success(List.of(
                new NavPathNode(0, 64, 0, false),
                new NavPathNode(1, 64, 0, false)));
        ReplayPathValidator.ValidationException missed = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(snapshot, 2, 64, 0, wrongEnd));
        assertTrue(missed.getMessage().startsWith("path_does_not_end_at_goal"), missed.getMessage());

        NavPlayerState airborne = new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, false, 0, 64, 0);
        NavWorldSnapshot.Builder raised = NavTestWorld.flatBuilder(8);
        raised.set(1, 64, 0, NavBlockKind.SOLID, "minecraft:dirt");
        NavSnapshot airborneSnapshot = NavTestWorld.snapshot(raised.build(), airborne);
        NavPathResult wrongStart = NavPathResult.success(List.of(
                new NavPathNode(0, 65, 0, false),
                new NavPathNode(1, 65, 0, false)));
        // The goal is checked first, then start identity; make the goal valid so
        // the start rule is exercised.
        ReplayPathValidator.ValidationException startFailure = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(airborneSnapshot, 1, 65, 0, wrongStart));
        assertTrue(
                startFailure.getMessage().startsWith("path_does_not_start_at_player_foot"),
                startFailure.getMessage());
    }

    @Test
    void rejectsFailedOrEmptyResults() {
        NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(8), NavTestWorld.player(0, 64, 0));
        ReplayPathValidator.ValidationException failed = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(
                        snapshot, 1, 64, 0, NavPathResult.failure("no_path", "unreachable")));
        assertTrue(failed.getMessage().startsWith("path_failed:"), failed.getMessage());

        ReplayPathValidator.ValidationException empty = assertThrows(
                ReplayPathValidator.ValidationException.class,
                () -> ReplayPathValidator.validate(
                        snapshot, 1, 64, 0, NavPathResult.success(List.of())));
        assertTrue(empty.getMessage().startsWith("empty_path"), empty.getMessage());
    }
}
