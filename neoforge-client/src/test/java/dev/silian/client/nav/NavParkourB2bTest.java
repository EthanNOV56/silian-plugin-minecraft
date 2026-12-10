package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * B2b Baritone MovementParkour parity: landing distances 2/3/4, one-block-higher
 * landings, the soul-sand/magma limit, no downward parkour, no parkour from
 * water, and the place-landing branch.
 */
class NavParkourB2bTest {

    private static final double EPSILON = 1.0e-9;

    private final AStarPathfinder pathfinder = new AStarPathfinder();

    @Test
    void sprintEnablesTheThreeCellGapAndParkourThreeCost() {
        ExecutorTestWorld world = corridorWorld(1, 2, 3);
        NavSettings settings = NavTestSupport.parkourSprint();

        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 4, 1, 0, NavMove.PARKOUR_3);
        assertEquals(NavCosts.PARKOUR_3, step.cost(), EPSILON);
        assertEquals(NavCosts.parkourCost(4), step.cost(), EPSILON);
        assertEquals(4.0 * NavCosts.SPRINT + NavCosts.JUMP_PENALTY, step.cost(), EPSILON);
        assertTrue(NavMove.PARKOUR_3.isParkour());
        assertEquals(3, NavMove.PARKOUR_3.parkourGapBlocks());
        assertTrue(NavMove.PARKOUR_3.isFlatParkour());
        assertFalse(NavMove.PARKOUR_3.isParkourAscend());
    }

    @Test
    void withoutSprintTheLimitIsLandingDistanceThree() {
        NavSettings settings = NavTestSupport.parkourOnly();
        ExecutorTestWorld twoCellGap = corridorWorld(1, 2);
        NavTestSupport.Step two = NavTestSupport.assertGenerated(
                twoCellGap, settings, 0, 1, 0, 3, 1, 0, NavMove.PARKOUR_2);
        assertEquals(NavCosts.PARKOUR_2, two.cost(), EPSILON);

        ExecutorTestWorld threeCellGap = corridorWorld(1, 2, 3);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(threeCellGap, settings, 0, 1, 0),
                4, 1, 0, NavMove.PARKOUR_3));
        NavResult result = pathfinder.find(
                threeCellGap, 0, 1, 0, new NavGoalBlock(4, 1, 0), settings);
        assertEquals(NavStatus.NO_PATH, result.status());
    }

    @Test
    void soulSandOrMagmaLimitsParkourToLandingDistanceTwo() {
        ExecutorTestWorld slow = corridorWorld(1).slowParkourLaunch(0, 0, 0);
        NavSettings settings = NavTestSupport.parkourSprint();

        NavTestSupport.assertGenerated(
                slow, settings, 0, 1, 0, 2, 1, 0, NavMove.PARKOUR_1);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(slow, settings, 0, 1, 0),
                3, 1, 0, NavMove.PARKOUR_2));

        // Control: the same geometry without the slow launch emits the 2-cell
        // jump.
        NavTestSupport.assertGenerated(
                corridorWorld(1, 2), settings, 0, 1, 0, 3, 1, 0, NavMove.PARKOUR_2);
    }

    @Test
    void ascendingParkourRequiresSprintAndUsesTheSprintCost() {
        ExecutorTestWorld world = ascendWorld(1);
        NavSettings noSprint = NavTestSupport.parkourOnly();
        NavTestSupport.assertNoLanding(world, noSprint, 0, 1, 0, 2, 2, 0);

        NavSettings sprint = NavTestSupport.parkourSprint();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, sprint, 0, 1, 0, 2, 2, 0, NavMove.PARKOUR_UP_1);
        assertEquals(NavCosts.parkourAscendCost(2), step.cost(), EPSILON);
        assertEquals(2.0 * NavCosts.SPRINT + NavCosts.JUMP_PENALTY, step.cost(), EPSILON);
        assertTrue(NavMove.PARKOUR_UP_1.isParkourAscend());
        assertEquals(1, NavMove.PARKOUR_UP_1.parkourGapBlocks());
    }

    @Test
    void twoCellUpwardParkourUsesParkourUpTwo() {
        ExecutorTestWorld world = ascendWorld(2);
        NavSettings sprint = NavTestSupport.parkourSprint();

        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, sprint, 0, 1, 0, 3, 2, 0, NavMove.PARKOUR_UP_2);
        assertEquals(NavCosts.parkourAscendCost(3), step.cost(), EPSILON);
        assertEquals(3.0 * NavCosts.SPRINT + NavCosts.JUMP_PENALTY, step.cost(), EPSILON);
        assertEquals(2, NavMove.PARKOUR_UP_2.parkourGapBlocks());
    }

    @Test
    void parkourLandingMustBeStandable() {
        ExecutorTestWorld world = corridorWorld(1);
        // Remove the landing support: the gap remains crossable in the air but
        // there is nothing to land on.
        world.set(2, 0, 0, NavBlockKind.PASSABLE);
        NavSettings settings = NavTestSupport.parkourSprint();

        NavTestSupport.assertNoLanding(world, settings, 0, 1, 0, 2, 1, 0);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0),
                2, 1, 0, NavMove.PARKOUR_1));
    }

    @Test
    void noParkourEdgeIsGeneratedFromWater() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-2, 0, -2, 3, 0, 2, NavBlockKind.SOLID);
        builder.fill(-2, 1, -2, 3, 4, 2, NavBlockKind.PASSABLE);
        for (int x = 0; x <= 2; x++) {
            builder.set(x, 1, 0, NavBlockKind.WATER);
        }
        ExecutorTestWorld world = ExecutorTestWorld.of(builder.build());
        NavSettings settings = NavTestSupport.parkourSprint().withAllowWater(true);

        List<NavTestSupport.Step> steps = NavTestSupport.generate(world, settings, 0, 1, 0);
        for (NavTestSupport.Step step : steps) {
            assertFalse(step.move().isParkour(), "parkour from water must not exist: " + step);
        }
        assertNotNull(NavTestSupport.findStep(steps, 1, 1, 0, NavMove.SWIM));
    }

    @Test
    void parkourPlaceLandingIsGeneratedAndExecutable() {
        ExecutorTestWorld world = parkourPlaceWorld();
        NavSettings settings = NavTestSupport.parkourPlace();
        NavGoalBlock goal = new NavGoalBlock(2, 1, 0);

        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 0, 1, 0, 2, 1, 0, NavMove.PARKOUR_PLACE);
        assertEquals(NavCosts.parkourPlaceCost(2, 0.0, NavCosts.PLACE),
                step.cost(), EPSILON);
        assertEquals(2.0 * NavCosts.WALK + NavCosts.JUMP_PENALTY + NavCosts.PLACE,
                step.cost(), EPSILON);
        assertTrue(NavMove.PARKOUR_PLACE.isBlockOperation());
        assertTrue(NavMove.PARKOUR_PLACE.isParkour());
        assertTrue(NavMove.PARKOUR_PLACE.isParkourPlace());

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertTrue(result.path().requiresExecutorRevalidation());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());

        NavPath path = result.path();
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.placeStart = OpResult.done("placed");
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, () -> world, settings, 10, 4.5);
        assertEquals(NavBlockExecutor.TickResult.DONE,
                executor.tick(new FakeNavPlayer(0.5, 1.0, 0.5), path, 1));
        assertEquals(1, ops.placeCalls);
        assertEquals(2, ops.calls.get(0).x());
        assertEquals(0, ops.calls.get(0).y());
        assertEquals(NavBlockKind.SOLID, world.kindAt(2, 0, 0));

        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        follower.completeBlockOperation(1);
        FakeNavPlayer player = new FakeNavPlayer(1.0, 1.0, 0.5);
        NavInput input = follower.tick(player);
        assertFalse(input.stop());
        assertTrue(input.sprint());
        assertTrue(input.jump());
    }

    @Test
    void parkourPlaceFailureRequiresReplan() {
        ExecutorTestWorld world = parkourPlaceWorld();
        NavSettings settings = NavTestSupport.parkourPlace();
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 0, NavMove.PARKOUR_PLACE,
                        NavCosts.parkourPlaceCost(2, 0.0, NavCosts.PLACE)));
        FakeNavBlockOps ops = FakeNavBlockOps.rejecting(world, "no_blocks");
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, () -> world, settings, 10, 4.5);

        assertEquals(NavBlockExecutor.TickResult.NEEDS_REPLAN,
                executor.tick(new FakeNavPlayer(0.5, 1.0, 0.5), path, 1));
        assertEquals(NavBlockExecutor.REASON_BLOCK_OP_REJECTED, executor.reason());
    }

    @Test
    void followerSprintsAndJumpsForParkourThreeAndAscendingParkour() {
        NavPath flat = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(4, 1, 0, NavMove.PARKOUR_3, NavCosts.PARKOUR_3));
        NavPathFollower flatFollower = new NavPathFollower(
                flat, NavFollowerSettings.defaults());
        FakeNavPlayer player = new FakeNavPlayer(1.0, 1.0, 0.5);
        NavInput flatInput = flatFollower.tick(player);
        assertTrue(flatInput.sprint());
        assertTrue(flatInput.jump());
        assertFalse(flatInput.stop());

        NavPath up = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(2, 2, 0, NavMove.PARKOUR_UP_1, NavCosts.PARKOUR_UP_1));
        NavPathFollower upFollower = new NavPathFollower(
                up, NavFollowerSettings.defaults());
        FakeNavPlayer grounded = new FakeNavPlayer(2.5, 2.0, 0.5).onGround(true);
        NavInput arrived = upFollower.tick(grounded);
        assertTrue(arrived.stop());
        assertTrue(upFollower.arrived());
    }

    @Test
    void parkourPlaceLandingNeedsAPlaceableNonSourceFace() {
        ExecutorTestWorld world = parkourPlaceWorld();
        world.set(2, 0, 1, NavBlockKind.PASSABLE); // remove the only side face
        NavSettings settings = NavTestSupport.parkourPlace();

        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 0, 1, 0),
                2, 1, 0, NavMove.PARKOUR_PLACE));
    }

    @Test
    void astarUsesParkourThreeAcrossTheWideGap() {
        ExecutorTestWorld world = corridorWorld(1, 2, 3);
        NavSettings settings = NavTestSupport.parkourSprint();
        NavGoalBlock goal = new NavGoalBlock(4, 1, 0);

        NavResult result = pathfinder.find(world, 0, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(NavCosts.PARKOUR_3, result.path().totalCost(), EPSILON);
        assertEquals(NavMove.PARKOUR_3, result.path().nodes().get(1).move());
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    static ExecutorTestWorld corridorWorld(int... gapXs) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 6, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 6, 6, 1, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -1, 6, 6, -1, NavBlockKind.SOLID);
        builder.fill(-1, 1, 1, 6, 6, 1, NavBlockKind.SOLID);
        for (int gapX : gapXs) {
            builder.set(gapX, 0, 0, NavBlockKind.PASSABLE);
        }
        return ExecutorTestWorld.of(builder.build());
    }

    /** Start (0,1,0), a one- or two-cell gap, landing one block higher. */
    static ExecutorTestWorld ascendWorld(int gapBlocks) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 6, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 6, 6, 1, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -1, 6, 6, -1, NavBlockKind.SOLID);
        builder.fill(-1, 1, 1, 6, 6, 1, NavBlockKind.SOLID);
        for (int x = 1; x <= gapBlocks; x++) {
            builder.set(x, 0, 0, NavBlockKind.PASSABLE);
        }
        int landingX = gapBlocks + 1;
        builder.set(landingX, 0, 0, NavBlockKind.SOLID);
        builder.set(landingX, 1, 0, NavBlockKind.SOLID);
        builder.set(landingX, 2, 0, NavBlockKind.PASSABLE);
        builder.set(landingX, 3, 0, NavBlockKind.PASSABLE);
        return ExecutorTestWorld.of(builder.build());
    }

    /** One-cell gap whose landing support can be placed against a side wall. */
    static ExecutorTestWorld parkourPlaceWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-2, -1, -2, 6, 6, 2, NavBlockKind.PASSABLE);
        builder.fill(-2, 0, -1, 0, 0, 1, NavBlockKind.SOLID);
        builder.set(2, 0, 1, NavBlockKind.SOLID);
        return ExecutorTestWorld.of(builder.build());
    }
}
