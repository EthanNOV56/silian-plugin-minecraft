package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * B2a foot+head two-block mining: truth table, Baritone cost shape, A*
 * selection and staged live revalidation.
 */
class NavMineTwoTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void footAndHeadBothBreakableGeneratesMineTwo() {
        DigTestWorld world = twoBlockWorld(5.0, 7.0);
        NavTestSupport.Step step = NavTestSupport.assertGenerated(
                world, NavTestSupport.mineOnly(), 1, 1, 0, 2, 1, 0, NavMove.MINE_TWO);
        assertEquals(NavCosts.WALK + 5.0 + 7.0, step.cost(), EPSILON);
        assertNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, NavTestSupport.mineOnly(), 1, 1, 0),
                2, 1, 0, NavMove.MINE), "MINE_TWO must not also emit a single MINE");
    }

    @Test
    void exactlyOneBlockedCellStillUsesSingleMine() {
        DigTestWorld footOnly = DigTestWorld.wrap(flat()
                        .set(2, 1, 0, NavBlockKind.SOLID).build())
                .withBreakable(2, 1, 0, 5.0);
        List<NavTestSupport.Step> footSteps = NavTestSupport.generate(
                footOnly, NavTestSupport.mineOnly(), 1, 1, 0);
        assertNotNull(NavTestSupport.findStep(footSteps, 2, 1, 0, NavMove.MINE));
        assertNull(NavTestSupport.findStep(footSteps, 2, 1, 0, NavMove.MINE_TWO));

        DigTestWorld headOnly = DigTestWorld.wrap(flat()
                        .set(2, 2, 0, NavBlockKind.SOLID).build())
                .withBreakable(2, 2, 0, 5.0);
        List<NavTestSupport.Step> headSteps = NavTestSupport.generate(
                headOnly, NavTestSupport.mineOnly(), 1, 1, 0);
        assertNotNull(NavTestSupport.findStep(headSteps, 2, 1, 0, NavMove.MINE));
        assertNull(NavTestSupport.findStep(headSteps, 2, 1, 0, NavMove.MINE_TWO));
    }

    @Test
    void oneUnbreakableCellRejectsTheWholePair() {
        DigTestWorld footBreakable = DigTestWorld.wrap(twoBlockBase().build())
                .withBreakable(2, 1, 0, 1.0);
        assertEquals(0, countMineTwo(footBreakable));

        DigTestWorld headBreakable = DigTestWorld.wrap(twoBlockBase().build())
                .withBreakable(2, 2, 0, 1.0);
        assertEquals(0, countMineTwo(headBreakable));
    }

    @Test
    void protectedFootOrHeadRejectsThePair() {
        for (int y : new int[] {1, 2}) {
            DigTestWorld world = twoBlockWorld(1.0, 1.0).withProtected(2, y, 0);
            assertEquals(0, countMineTwo(world), "protected y=" + y);
        }
    }

    @Test
    void liquidFootOrHeadIsNeverMined() {
        for (NavBlockKind kind : new NavBlockKind[] {
                NavBlockKind.WATER, NavBlockKind.LAVA, NavBlockKind.DANGER}) {
            for (int y : new int[] {1, 2}) {
                NavWorldBuilder builder = flat();
                builder.set(2, 1, 0, NavBlockKind.SOLID);
                builder.set(2, 2, 0, NavBlockKind.SOLID);
                builder.set(2, y, 0, kind);
                DigTestWorld world = DigTestWorld.wrap(builder.build())
                        .withBreakable(2, 1, 0, 1.0)
                        .withBreakable(2, 2, 0, 1.0);
                assertEquals(0, countMineTwo(world), kind + " y=" + y);
            }
        }
    }

    @Test
    void missingSupportAfterRemovalIsRejected() {
        DigTestWorld world = DigTestWorld.wrap(flat()
                        .set(2, 1, 0, NavBlockKind.SOLID)
                        .set(2, 2, 0, NavBlockKind.SOLID)
                        .set(2, 0, 0, NavBlockKind.PASSABLE)
                        .build())
                .withBreakable(2, 1, 0, 1.0)
                .withBreakable(2, 2, 0, 1.0);
        assertEquals(0, countMineTwo(world));
    }

    @Test
    void dangerAdjacentToTheClearedDestinationIsRejected() {
        DigTestWorld world = DigTestWorld.wrap(twoBlockBase()
                        .set(2, 1, 1, NavBlockKind.LAVA)
                        .build())
                .withBreakable(2, 1, 0, 1.0)
                .withBreakable(2, 2, 0, 1.0);
        assertEquals(0, countMineTwo(world));
    }

    @Test
    void threeDeepColumnStillEmitsMineTwoForTheFirstCell() {
        // A second wall behind the destination is not part of this edge; the
        // destination foot+head pair alone is the B2a two-block shape.
        DigTestWorld world = DigTestWorld.wrap(twoBlockBase()
                        .set(3, 1, 0, NavBlockKind.SOLID)
                        .set(3, 2, 0, NavBlockKind.SOLID)
                        .build())
                .withBreakable(2, 1, 0, 1.0)
                .withBreakable(2, 2, 0, 1.0);
        assertNotNull(NavTestSupport.findStep(
                NavTestSupport.generate(world, NavTestSupport.mineOnly(), 1, 1, 0),
                2, 1, 0, NavMove.MINE_TWO));
    }

    @Test
    void unloadedHeadRejectsThePair() {
        NavWorldBuilder builder = flat();
        builder.set(2, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 2, 0, NavBlockKind.SOLID);
        ArrayNavWorld world = NavTestSupport.withUnloaded(builder.build(), 2, 2, 0);
        DigTestWorld dig = DigTestWorld.wrap(world)
                .withBreakable(2, 1, 0, 1.0)
                .withBreakable(2, 2, 0, 1.0);
        assertEquals(0, countMineTwo(dig));
    }

    @Test
    void mineTwoCostAppliesBothBaseCostsAndTheScaleExactlyOnce() {
        // Real adapters return 1/strVsBlock + blockBreakAdditionalPenalty(2).
        double footBase = 1.0 / 4.0 + 2.0;
        double headBase = 1.0 / 2.0 + 2.0;
        assertEquals(NavCosts.WALK + footBase + headBase,
                NavCosts.mineTwoCost(footBase, headBase, 1.0), EPSILON);
        assertEquals(NavCosts.WALK + (footBase + headBase) * 2.5,
                NavCosts.mineTwoCost(footBase, headBase, 2.5), EPSILON);
        // Baritone adds breakAdditional once per mined block, not a third time.
        assertEquals(footBase + headBase,
                NavCosts.mineTwoCost(footBase, headBase, 1.0) - NavCosts.WALK,
                EPSILON);
        assertEquals(NavCosts.WALK,
                NavCosts.mineTwoCost(0.0, 0.0, 1.0), EPSILON);
        assertEquals(NavCosts.WALK, NavCosts.moveCost(NavMove.MINE_TWO, false),
                EPSILON);
    }

    @Test
    void pathfinderPrefersTwoBlockMiningWhenItIsCheaper() {
        DigTestWorld world = twoBlockWorld(0.1, 0.1);
        NavSettings settings = NavTestSupport.mineOnly();
        NavGoal goal = new NavGoalBlock(3, 1, 0);
        NavResult result = new AStarPathfinder().find(world, 1, 1, 0, goal, settings);
        assertEquals(NavStatus.FOUND, result.status());
        assertNotNull(first(result.path(), NavMove.MINE_TWO));
        NavTestSupport.assertLegalPath(world, settings, goal, result.path());
        assertTrue(result.path().totalCost() < 4 * NavCosts.WALK,
                "two-block mining should beat the four-step detour");
    }

    @Test
    void pathfinderDetoursWhenTwoBlockMiningIsExpensive() {
        DigTestWorld world = twoBlockWorld(100.0, 100.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(3, 1, 0), NavTestSupport.mineOnly());
        assertEquals(NavStatus.FOUND, result.status());
        assertNull(firstNullable(result.path(), NavMove.MINE_TWO));
        assertNull(firstNullable(result.path(), NavMove.MINE));
        assertTrue(result.path().totalCost() < 200.0,
                "the detour must stay cheaper than the two-block wall");
    }

    @Test
    void minedCellIsNotAnExactGoalForMineTwo() {
        DigTestWorld world = twoBlockWorld(1.0, 1.0);
        NavResult result = new AStarPathfinder().find(
                world, 1, 1, 0, new NavGoalBlock(2, 1, 0), NavTestSupport.mineOnly());
        assertEquals(NavStatus.INVALID_GOAL, result.status());
    }

    @Test
    void revalidatorResolvesHeadThenFootAndStagesTheSecondBreak() {
        ExecutorTestWorld world = ExecutorTestWorld.of(twoBlockBase().build());
        NavSettings settings = NavTestSupport.mineOnly();
        NavPathNode origin = new NavPathNode(1, 1, 0, null, 0.0);
        NavPathNode target = new NavPathNode(2, 1, 0, NavMove.MINE_TWO, 9.266);

        NavPathRevalidator.Check plan =
                NavPathRevalidator.checkBlockOp(world, settings, origin, target);
        assertTrue(plan.ok, plan.detail);
        assertEquals(2, plan.targets.size());
        assertEquals(new NavBlockCell(2, 2, 0), plan.targets.get(0),
                "Baritone mines the destination head first");
        assertEquals(new NavBlockCell(2, 1, 0), plan.targets.get(1));

        // Premature observation: the second break is not allowed before the
        // first cell is actually air.
        NavPathRevalidator.Check premature = NavPathRevalidator.checkBlockOpAt(
                world, settings, origin, target, plan.targets, 1);
        assertFalse(premature.ok);
        assertEquals(NavPathRevalidator.REASON_TARGET_CHANGED, premature.reason);

        world.set(2, 2, 0, NavBlockKind.PASSABLE);
        NavPathRevalidator.Check staged = NavPathRevalidator.checkBlockOpAt(
                world, settings, origin, target, plan.targets, 1);
        assertTrue(staged.ok, staged.detail);
        assertEquals(1, staged.targets.size());
        assertEquals(new NavBlockCell(2, 1, 0), staged.targets.get(0));

        world.set(2, 1, 0, NavBlockKind.PASSABLE);
        NavPathRevalidator.Result done = NavPathRevalidator.revalidate(
                world, settings, NavPath.of(origin, target), 2);
        assertTrue(done.valid(), done.reason() + "@" + done.failedIndex() + ":" + done.detail());
    }

    @Test
    void revalidatorRejectsAProtectionChangeBetweenTheTwoBreaks() {
        ExecutorTestWorld world = ExecutorTestWorld.of(twoBlockBase().build());
        NavSettings settings = NavTestSupport.mineOnly();
        NavPathNode origin = new NavPathNode(1, 1, 0, null, 0.0);
        NavPathNode target = new NavPathNode(2, 1, 0, NavMove.MINE_TWO, 9.266);
        NavPathRevalidator.Check plan =
                NavPathRevalidator.checkBlockOp(world, settings, origin, target);
        assertTrue(plan.ok);

        world.set(2, 2, 0, NavBlockKind.PASSABLE).protect(2, 1, 0);
        NavPathRevalidator.Check staged = NavPathRevalidator.checkBlockOpAt(
                world, settings, origin, target, plan.targets, 1);
        assertFalse(staged.ok);
        assertEquals(NavPathRevalidator.REASON_BLOCK_OP_REJECTED, staged.reason);
        assertEquals("protected", staged.detail);
    }

    private static long countMineTwo(DigTestWorld world) {
        return NavTestSupport.generate(world, NavTestSupport.mineOnly(), 1, 1, 0)
                .stream()
                .filter(step -> step.move() == NavMove.MINE_TWO)
                .count();
    }

    private static NavPathNode first(NavPath path, NavMove move) {
        NavPathNode node = firstNullable(path, move);
        assertNotNull(node, "missing " + move);
        return node;
    }

    private static NavPathNode firstNullable(NavPath path, NavMove move) {
        return path.nodes().stream()
                .filter(node -> node.move() == move)
                .findFirst()
                .orElse(null);
    }

    private static NavWorldBuilder twoBlockBase() {
        return flat()
                .set(2, 1, 0, NavBlockKind.SOLID)
                .set(2, 2, 0, NavBlockKind.SOLID);
    }

    private static DigTestWorld twoBlockWorld(double footCost, double headCost) {
        return DigTestWorld.wrap(twoBlockBase().build())
                .withBreakable(2, 1, 0, footCost)
                .withBreakable(2, 2, 0, headCost);
    }

    private static NavWorldBuilder flat() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(0, 0, -2, 6, 0, 2, NavBlockKind.SOLID);
        builder.fill(0, 1, -2, 6, 5, 2, NavBlockKind.PASSABLE);
        return builder;
    }
}
