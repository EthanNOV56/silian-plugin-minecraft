package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import dev.silian.client.nav.NavBlockExecutor.TickResult;

import org.junit.jupiter.api.Test;

/**
 * B2a 1x1 pillar self-scaffold: generation truth table, Baritone cost,
 * goal/executor order and the own-column placement boundary.
 */
class NavPillarTest {

    private static final double EPSILON = 1.0e-9;
    private static final int SOURCE_Y = 1;

    @Test
    void legalSelfPillarUsesJumpPlacePenaltyAndNoHeadBreak() {
        DigTestWorld world = pillarWorld();
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, NavTestSupport.placeOnly(), 1, SOURCE_Y, 0,
                1, SOURCE_Y + 1, 0, NavMove.PILLAR);
        assertEquals(NavCosts.JUMP_UP + NavCosts.JUMP_PENALTY + 20.0,
                step.cost(), EPSILON);
        assertEquals(NavCosts.JUMP_UP, NavCosts.moveCost(NavMove.PILLAR, false),
                EPSILON);
    }

    @Test
    void placeSurchargeAndFixedPenaltyAreEachAppliedOnce() {
        DigTestWorld world = pillarWorld().withPlaceable(1, SOURCE_Y, 0, 3.5);
        NavSettings settings = NavTestSupport.placeOnly().withPlaceCost(2.0);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, settings, 1, SOURCE_Y, 0, 1, SOURCE_Y + 1, 0, NavMove.PILLAR);
        assertEquals(NavCosts.JUMP_UP + NavCosts.JUMP_PENALTY + 2.0 + 3.5,
                step.cost(), EPSILON);
    }

    @Test
    void headBlockIsMinedAndCosted() {
        DigTestWorld world = DigTestWorld.wrap(
                pillarBase().set(1, SOURCE_Y + 2, 0, NavBlockKind.SOLID).build())
                .withPillarPlaceable(1, SOURCE_Y, 0)
                .withBreakable(1, SOURCE_Y + 2, 0, 6.0);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, NavTestSupport.digOnly(), 1, SOURCE_Y, 0,
                1, SOURCE_Y + 1, 0, NavMove.PILLAR);
        assertEquals(NavCosts.JUMP_UP + NavCosts.JUMP_PENALTY + 20.0 + 6.0,
                step.cost(), EPSILON);
    }

    @Test
    void headBlockWithoutAllowBreakIsRejected() {
        DigTestWorld world = DigTestWorld.wrap(
                pillarBase().set(1, SOURCE_Y + 2, 0, NavBlockKind.SOLID).build())
                .withPillarPlaceable(1, SOURCE_Y, 0)
                .withBreakable(1, SOURCE_Y + 2, 0, 6.0);
        assertNoPillar(world, NavTestSupport.placeOnly());
    }

    @Test
    void unbreakableHeadIsRejected() {
        DigTestWorld world = DigTestWorld.wrap(
                pillarBase().set(1, SOURCE_Y + 2, 0, NavBlockKind.SOLID).build())
                .withPillarPlaceable(1, SOURCE_Y, 0);
        assertNoPillar(world, NavTestSupport.digOnly());
    }

    @Test
    void protectedPlacementCellIsRejected() {
        DigTestWorld world = pillarWorld().withProtected(1, SOURCE_Y, 0);
        assertNoPillar(world, NavTestSupport.placeOnly());
    }

    @Test
    void protectedHeadIsRejected() {
        DigTestWorld world = DigTestWorld.wrap(
                pillarBase().set(1, SOURCE_Y + 2, 0, NavBlockKind.SOLID).build())
                .withPillarPlaceable(1, SOURCE_Y, 0)
                .withBreakable(1, SOURCE_Y + 2, 0, 1.0)
                .withProtected(1, SOURCE_Y + 2, 0);
        assertNoPillar(world, NavTestSupport.placeOnly().withAllowBreak(true));
    }

    @Test
    void canPlacePillarIsRequiredEvenWhenCanPlaceIsTrue() {
        // The ordinary placement hook may be true, but only PILLAR consults the
        // pillar hook; a support in the player's own column must not appear.
        DigTestWorld world = DigTestWorld.wrap(pillarBase().build())
                .withPlaceable(1, SOURCE_Y, 0, 0.0);
        assertNoPillar(world, NavTestSupport.placeOnly());
    }

    @Test
    void missingSupportBelowThePlayerIsRejected() {
        DigTestWorld world = DigTestWorld.wrap(
                pillarBase().set(1, 0, 0, NavBlockKind.PASSABLE).build())
                .withPillarPlaceable(1, SOURCE_Y, 0);
        assertNoPillar(world, NavTestSupport.placeOnly());
    }

    @Test
    void blockedDestinationFootIsRejected() {
        DigTestWorld world = DigTestWorld.wrap(
                pillarBase().set(1, SOURCE_Y + 1, 0, NavBlockKind.SOLID).build())
                .withPillarPlaceable(1, SOURCE_Y, 0);
        assertNoPillar(world, NavTestSupport.placeOnly());
    }

    @Test
    void liquidOrDangerHeadIsRejected() {
        for (NavBlockKind kind : new NavBlockKind[] {
                NavBlockKind.WATER, NavBlockKind.LAVA, NavBlockKind.DANGER}) {
            DigTestWorld world = DigTestWorld.wrap(
                    pillarBase().set(1, SOURCE_Y + 2, 0, kind).build())
                    .withPillarPlaceable(1, SOURCE_Y, 0);
            assertNoPillar(world, NavTestSupport.digOnly());
        }
    }

    @Test
    void pillarIsNeverGeneratedForOwnCurrentCellAsAPlaceMove() {
        DigTestWorld world = pillarWorld().withPlaceable(1, SOURCE_Y, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly(), 1, SOURCE_Y, 0);
        for (NavTestSupport.Step step : steps) {
            if (step.move() == NavMove.PLACE) {
                assertFalse(step.x() == 1 && step.z() == 0,
                        "ordinary PLACE must not target the player's own column: " + step);
            }
        }
        assertFalse(NavStanding.isPlacementDestination(
                world, NavTestSupport.placeOnly(), 1, SOURCE_Y, 0));
    }

    @Test
    void pillarTopIsAValidExactGoal() {
        DigTestWorld world = pillarWorld();
        NavSettings settings = NavTestSupport.placeOnly();
        NavGoal goal = new NavGoalBlock(1, SOURCE_Y + 1, 0);
        NavResult result = new AStarPathfinder().find(
                world, 1, SOURCE_Y, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertEquals(NavMove.PILLAR, result.path().end().move());
        assertEquals(NavCosts.JUMP_UP + NavCosts.JUMP_PENALTY + 20.0,
                result.path().end().cost(), EPSILON);
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
    }

    @Test
    void revalidatorResolvesHeadThenPlacementAndStagesThePlacement() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                pillarBase().set(1, SOURCE_Y + 2, 0, NavBlockKind.SOLID).build());
        world.pillarPlaceable(1, SOURCE_Y, 0);
        NavSettings settings = NavTestSupport.digOnly();
        NavPathNode origin = new NavPathNode(1, SOURCE_Y, 0, null, 0.0);
        NavPathNode target = new NavPathNode(1, SOURCE_Y + 1, 0, NavMove.PILLAR, 25.163);

        NavPathRevalidator.Check plan =
                NavPathRevalidator.checkBlockOp(world, settings, origin, target);
        assertTrue(plan.ok, plan.detail);
        assertEquals(2, plan.targets.size());
        assertEquals(new NavBlockCell(1, SOURCE_Y + 2, 0), plan.targets.get(0),
                "the head is mined before the support is placed");
        assertEquals(new NavBlockCell(1, SOURCE_Y, 0), plan.targets.get(1));

        NavPathRevalidator.Check premature = NavPathRevalidator.checkBlockOpAt(
                world, settings, origin, target, plan.targets, 1);
        assertFalse(premature.ok);
        assertEquals(NavPathRevalidator.REASON_TARGET_CHANGED, premature.reason);

        world.set(1, SOURCE_Y + 2, 0, NavBlockKind.PASSABLE);
        NavPathRevalidator.Check staged = NavPathRevalidator.checkBlockOpAt(
                world, settings, origin, target, plan.targets, 1);
        assertTrue(staged.ok, staged.detail);
        assertEquals(List.of(new NavBlockCell(1, SOURCE_Y, 0)), staged.targets);

        world.set(1, SOURCE_Y, 0, NavBlockKind.SOLID);
        NavPathRevalidator.Result done = NavPathRevalidator.revalidate(
                world, settings, NavPath.of(origin, target), 2);
        assertTrue(done.valid(), done.reason() + "@" + done.failedIndex() + ":" + done.detail());
    }

    @Test
    void executorPlacesSupportAndFollowerThenJumps() {
        ExecutorTestWorld world = ExecutorTestWorld.of(pillarBase().build());
        world.pillarPlaceable(1, SOURCE_Y, 0);
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), NavTestSupport.placeOnly());
        NavPath path = NavPath.of(
                new NavPathNode(1, SOURCE_Y, 0, null, 0.0),
                new NavPathNode(1, SOURCE_Y + 1, 0, NavMove.PILLAR, 25.163));
        FakeNavPlayer player = new FakeNavPlayer(1.5, SOURCE_Y, 0.5);

        assertEquals(TickResult.DONE, executor.tick(player, path, 1));
        assertEquals(1, ops.calls.size());
        assertTrue(ops.calls.get(0).place());
        assertEquals(1, ops.calls.get(0).x());
        assertEquals(SOURCE_Y, ops.calls.get(0).y());
        assertEquals(0, ops.calls.get(0).z());
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, SOURCE_Y, 0));
        assertEquals(0, ops.breakCalls, "a clear head needs no break");

        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        follower.completeBlockOperation(1);
        NavInput input = follower.tick(player);
        assertTrue(input.jump(), "the follower must jump after the placement DONE");
        assertEquals(0.0, input.dx(), EPSILON);
        assertEquals(0.0, input.dz(), EPSILON);
    }

    @Test
    void executorMinesHeadThenPlacesTheSupport() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                pillarBase().set(1, SOURCE_Y + 2, 0, NavBlockKind.SOLID).build());
        world.pillarPlaceable(1, SOURCE_Y, 0);
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), NavTestSupport.digOnly());
        NavPath path = NavPath.of(
                new NavPathNode(1, SOURCE_Y, 0, null, 0.0),
                new NavPathNode(1, SOURCE_Y + 1, 0, NavMove.PILLAR, 25.163));
        FakeNavPlayer player = new FakeNavPlayer(1.5, SOURCE_Y, 0.5);

        assertEquals(TickResult.DONE, executor.tick(player, path, 1),
                executor.reason() + ":" + executor.detail());
        assertEquals(2, ops.calls.size());
        assertTrue(ops.calls.get(0).isBreak());
        assertEquals(SOURCE_Y + 2, ops.calls.get(0).y());
        assertTrue(ops.calls.get(1).place());
        assertEquals(SOURCE_Y, ops.calls.get(1).y());
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, SOURCE_Y + 2, 0));
        assertEquals(NavBlockKind.SOLID, world.kindAt(1, SOURCE_Y, 0));

        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        follower.completeBlockOperation(1);
        assertTrue(follower.tick(player).jump());
    }

    @Test
    void rejectedPlacementRequiresReplan() {
        ExecutorTestWorld world = ExecutorTestWorld.of(pillarBase().build());
        world.pillarPlaceable(1, SOURCE_Y, 0);
        FakeNavBlockOps ops = FakeNavBlockOps.rejecting(world, "no_block");
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), NavTestSupport.placeOnly());
        NavPath path = NavPath.of(
                new NavPathNode(1, SOURCE_Y, 0, null, 0.0),
                new NavPathNode(1, SOURCE_Y + 1, 0, NavMove.PILLAR, 25.163));

        assertEquals(TickResult.NEEDS_REPLAN,
                executor.tick(new FakeNavPlayer(1.5, SOURCE_Y, 0.5), path, 1));
        assertTrue(executor.needsReplan());
        assertEquals(NavBlockExecutor.REASON_BLOCK_OP_REJECTED, executor.reason());
        assertEquals("no_block", executor.detail());
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, SOURCE_Y, 0));
    }

    @Test
    void failedHeadBreakNeverPlacesTheSupport() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                pillarBase().set(1, SOURCE_Y + 2, 0, NavBlockKind.SOLID).build());
        world.pillarPlaceable(1, SOURCE_Y, 0);
        FakeNavBlockOps ops = FakeNavBlockOps.failing(world, "unbreakable_live");
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), NavTestSupport.digOnly());
        NavPath path = NavPath.of(
                new NavPathNode(1, SOURCE_Y, 0, null, 0.0),
                new NavPathNode(1, SOURCE_Y + 1, 0, NavMove.PILLAR, 25.163));

        assertEquals(TickResult.NEEDS_REPLAN,
                executor.tick(new FakeNavPlayer(1.5, SOURCE_Y, 0.5), path, 1));
        assertEquals(NavBlockExecutor.REASON_BLOCK_OP_FAILED, executor.reason());
        assertEquals(1, ops.calls.size());
        assertTrue(ops.calls.get(0).isBreak());
        assertEquals(0, ops.placeCalls);
    }

    @Test
    void unobservedHeadBreakStopsBeforePlacement() {
        ExecutorTestWorld world = ExecutorTestWorld.of(
                pillarBase().set(1, SOURCE_Y + 2, 0, NavBlockKind.SOLID).build());
        world.pillarPlaceable(1, SOURCE_Y, 0);
        FakeNavBlockOps ops = FakeNavBlockOps.immediate(world);
        ops.mutateWorld = false;
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), NavTestSupport.digOnly());
        NavPath path = NavPath.of(
                new NavPathNode(1, SOURCE_Y, 0, null, 0.0),
                new NavPathNode(1, SOURCE_Y + 1, 0, NavMove.PILLAR, 25.163));

        assertEquals(TickResult.NEEDS_REPLAN,
                executor.tick(new FakeNavPlayer(1.5, SOURCE_Y, 0.5), path, 1));
        assertEquals(NavBlockExecutor.REASON_TARGET_CHANGED, executor.reason());
        assertTrue(executor.detail().contains("pillar_head_still_solid"));
        assertEquals(1, ops.calls.size());
        assertEquals(0, ops.placeCalls,
                "a premature break DONE must not be followed by placement");
    }

    @Test
    void followerPausesAtAnUnexecutedPillar() {
        NavPath path = NavPath.of(
                new NavPathNode(1, SOURCE_Y, 0, null, 0.0),
                new NavPathNode(1, SOURCE_Y + 1, 0, NavMove.PILLAR, 25.163));
        NavPathFollower follower = new NavPathFollower(path, NavFollowerSettings.defaults());
        NavInput input = follower.tick(new FakeNavPlayer(1.5, SOURCE_Y, 0.5));
        assertTrue(input.stop());
        assertTrue(follower.needsReplan());
        assertEquals(NavPathFollower.REASON_UNSUPPORTED_MOVE, follower.replanReason());
    }

    @Test
    void pillarIsNotGeneratedAsADiagonalOrBridgeShape() {
        DigTestWorld world = pillarWorld().withPlaceable(1, SOURCE_Y, 0, 0.0);
        List<NavTestSupport.Step> steps = NavTestSupport.generate(
                world, NavTestSupport.placeOnly().withAllowDiagonal(true), 1, SOURCE_Y, 0);
        long pillars = steps.stream()
                .filter(step -> step.move() == NavMove.PILLAR)
                .count();
        assertEquals(1, pillars);
        NavTestSupport.Step pillar = steps.stream()
                .filter(step -> step.move() == NavMove.PILLAR)
                .findFirst()
                .orElseThrow();
        assertEquals(1, pillar.x());
        assertEquals(SOURCE_Y + 1, pillar.y());
        assertEquals(0, pillar.z());
    }

    private static void assertNoPillar(DigTestWorld world, NavSettings settings) {
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, settings, 1, SOURCE_Y, 0),
                1, SOURCE_Y + 1, 0, NavMove.PILLAR));
    }

    private static DigTestWorld pillarWorld() {
        return DigTestWorld.wrap(pillarBase().build())
                .withPillarPlaceable(1, SOURCE_Y, 0);
    }

    private static NavWorldBuilder pillarBase() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -2, 6, 0, 2, NavBlockKind.SOLID);
        builder.fill(0, 1, -2, 6, 5, 2, NavBlockKind.PASSABLE);
        return builder;
    }
}
