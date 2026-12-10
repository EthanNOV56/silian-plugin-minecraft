package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AStarCombatPlannerTest {

    private final AStarCombatPlanner planner = new AStarCombatPlanner();

    @Test
    void chaseFindsALegalRouteIntoTheTargetRegion() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults();

        NavPath path = planner.plan(world, 0, 1, 0, target, CombatNavMode.CHASE, settings);

        assertNotNull(path);
        assertTrue(path.size() > 1);
        NavTestSupport.assertLegalPath(
                world, settings.toNavSettings(), new NavGoalNear(8, 1, 0, 2), path);
        NavPathNode end = path.end();
        double distance = target.horizontalDistanceTo(end.x() + 0.5, end.z() + 0.5);
        assertTrue(distance <= 2.0 + 1.0e-9, "chase end must satisfy the radius-2 region");
    }

    @Test
    void chaseHandlesNegativeCoordinates() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(-8.5, -3.5);
        CombatNavSettings settings = CombatNavSettings.defaults();

        NavPath path = planner.plan(world, -1, 1, -2, target, CombatNavMode.CHASE, settings);

        assertNotNull(path);
        NavTestSupport.assertLegalPath(
                world, settings.toNavSettings(), new NavGoalNear(-8, 1, -3, 2), path);
    }

    @Test
    void chaseReturnsNullForAnUnloadedStart() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        CombatNavTarget target = CombatNavTestSupport.target(4.5, 0.5);

        assertNull(planner.plan(
                world, 50, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults()));
    }

    @Test
    void chaseReturnsNullForAnUnloadedTargetCenter() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        CombatNavTarget target = CombatNavTestSupport.target(100.5, 0.5);

        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults()));
    }

    @Test
    void chaseReturnsNullWhenTheTargetIsWalledOff() {
        ArrayNavWorld world = walledOffWorld(8, 4);
        CombatNavTarget target = CombatNavTestSupport.target(6.5, 0.5);

        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults()));
    }

    @Test
    void chaseReturnsNullForADeadTarget() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        CombatNavTarget target = CombatNavTestSupport.target(4.5, 0.5, false);

        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults()));
    }

    @Test
    void holdNeverPlans() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        CombatNavTarget target = CombatNavTestSupport.target(4.5, 0.5);

        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.HOLD, CombatNavSettings.defaults()));
    }

    @Test
    void kiteTargetsTheConfiguredStandoffDistance() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults();

        NavPath path = planner.plan(world, 3, 1, 0, target, CombatNavMode.KITE, settings);

        assertNotNull(path);
        NavTestSupport.assertLegalPath(
                world, settings.toNavSettings(), new NavGoalNear(10, 1, 0, 1), path);
        NavPathNode end = path.end();
        double distance = target.horizontalDistanceTo(end.x() + 0.5, end.z() + 0.5);
        assertTrue(distance >= 8.0, "kite must retreat out of the too-close band");
        assertTrue(distance <= 12.0, "kite must not overshoot the standoff band");
    }

    @Test
    void kiteClosesInWhenThePlayerIsBeyondTheStandoff() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);

        NavPath path = planner.plan(
                world, 15, 1, 0, target, CombatNavMode.KITE, CombatNavSettings.defaults());

        assertNotNull(path);
        NavPathNode end = path.end();
        double distance = target.horizontalDistanceTo(end.x() + 0.5, end.z() + 0.5);
        assertTrue(distance < 15.0, "kite from beyond the band must move closer");
        assertTrue(distance >= 8.0, "kite must stop inside the standoff band");
        assertTrue(distance <= 12.0, "kite must stop inside the standoff band");
    }

    @Test
    void kiteAtTheStandoffProducesAOneNodeRoute() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);

        NavPath path = planner.plan(
                world, 10, 1, 0, target, CombatNavMode.KITE, CombatNavSettings.defaults());

        assertNotNull(path);
        assertEquals(1, path.size());
        assertEquals(10, path.end().x());
        assertEquals(1, path.end().y());
        assertEquals(0, path.end().z());
    }

    @Test
    void kiteUsesADeterministicFallbackBearingWhenPlayerAndTargetOverlap() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.KITE, CombatNavSettings.defaults());

        assertNotNull(path);
        NavPathNode end = path.end();
        assertTrue(end.x() >= 9, "fallback bearing is +X");
        assertEquals(1, end.y());
    }

    @Test
    void kiteReturnsNullWhenTheStandoffCentreIsUnloaded() {
        ArrayNavWorld world = CombatNavTestSupport.flat(5);
        CombatNavTarget target = CombatNavTestSupport.target(4.5, 0.5);

        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.KITE, CombatNavSettings.defaults()));
    }

    @Test
    void retreatMovesAwayToAtLeastTheConfiguredDistance() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults();

        NavPath path = planner.plan(world, 2, 1, 0, target, CombatNavMode.RETREAT, settings);

        assertNotNull(path);
        NavTestSupport.assertLegalPath(
                world, settings.toNavSettings(), new NavGoalNear(10, 1, 0, 1), path);
        NavPathNode end = path.end();
        double distance = target.horizontalDistanceTo(end.x() + 0.5, end.z() + 0.5);
        assertTrue(distance >= 9.0,
                "the conservative retreat goal must clear the configured minimum");
        assertTrue(distance <= 11.0, "retreat goal is the configured radius plus region slack");
    }

    @Test
    void retreatDoesNotWalkTowardATargetThatIsAlreadyFarEnough() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);

        NavPath path = planner.plan(
                world, 12, 1, 0, target, CombatNavMode.RETREAT, CombatNavSettings.defaults());

        assertNotNull(path);
        assertEquals(1, path.size(), "already-retreated player should not receive a new route");
        NavPathNode end = path.end();
        double distance = target.horizontalDistanceTo(end.x() + 0.5, end.z() + 0.5);
        assertEquals(12.0, distance, 1.0e-9);
    }

    @Test
    void retreatUsesADeterministicFallbackBearingWhenPlayerAndTargetOverlap() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(0.5, 0.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.RETREAT, CombatNavSettings.defaults());

        assertNotNull(path);
        NavPathNode end = path.end();
        assertTrue(end.x() >= 7, "fallback bearing is +X");
    }

    @Test
    void standoffGoalsKeepThePlayersFootLevel() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = new CombatNavTarget(0.5, 5.0, 0.5, 20.0, true);

        NavPath kite = planner.plan(
                world, 3, 1, 0, target, CombatNavMode.KITE, CombatNavSettings.defaults());
        NavPath retreat = planner.plan(
                world, 3, 1, 0, target, CombatNavMode.RETREAT, CombatNavSettings.defaults());

        assertNotNull(kite);
        assertNotNull(retreat);
        assertEquals(1, kite.end().y());
        assertEquals(1, retreat.end().y());
    }

    @Test
    void nodeBudgetFailureReturnsNull() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(20.5, 0.5);
        CombatNavSettings settings = CombatNavSettings.defaults().withMaxNodes(1);

        assertNull(planner.plan(world, 0, 1, 0, target, CombatNavMode.CHASE, settings));
    }

    @Test
    void nullArgumentsAreRejected() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        CombatNavTarget target = CombatNavTestSupport.target(4.5, 0.5);

        assertThrows(NullPointerException.class,
                () -> planner.plan(null, 0, 1, 0, target, CombatNavMode.CHASE,
                        CombatNavSettings.defaults()));
        assertThrows(NullPointerException.class,
                () -> planner.plan(world, 0, 1, 0, null, CombatNavMode.CHASE,
                        CombatNavSettings.defaults()));
        assertThrows(NullPointerException.class,
                () -> planner.plan(world, 0, 1, 0, target, null,
                        CombatNavSettings.defaults()));
        assertThrows(NullPointerException.class,
                () -> planner.plan(world, 0, 1, 0, target, CombatNavMode.CHASE, null));
    }

    @Test
    void extremeTargetCoordinatesReturnNullWithoutThrowing() {
        ArrayNavWorld world = CombatNavTestSupport.flat(8);
        CombatNavTarget target =
                new CombatNavTarget(40_000_000.5, 3000.0, 0.5, 20.0, true);

        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults()));
        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.RETREAT, CombatNavSettings.defaults()));
    }

    @Test
    void supportedStartIsOptIn() {
        ArrayNavWorld world = slabStartWorld();
        CombatNavTarget target = CombatNavTestSupport.target(4.5, 0.5);

        assertNull(planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults()));

        NavPath path = planner.plan(
                world,
                0,
                1,
                0,
                target,
                CombatNavMode.CHASE,
                CombatNavSettings.defaults().withAllowSupportedStart(true));
        assertNotNull(path);
        assertTrue(path.size() > 1);
    }

    @Test
    void chaseUsesSprintOnClearFlatGround() {
        ArrayNavWorld world = CombatNavTestSupport.flat(24);
        CombatNavTarget target = CombatNavTestSupport.target(12.5, 0.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults());

        assertNotNull(path);
        assertTrue(hasMove(path, NavMove.SPRINT));
    }

    @Test
    void parkourIsOptInForChase() {
        ArrayNavWorld world = parkourGapWorld();
        CombatNavTarget target = CombatNavTestSupport.target(6.5, 0.5);

        assertNull(planner.plan(
                world, 2, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults()));

        NavPath path = planner.plan(
                world,
                2,
                1,
                0,
                target,
                CombatNavMode.CHASE,
                CombatNavSettings.defaults().withAllowParkour(true));
        assertNotNull(path);
        assertTrue(hasMove(path, NavMove.PARKOUR_1));
    }

    @Test
    void chaseDetoursAroundDanger() {
        ArrayNavWorld world = dangerWorld();
        CombatNavTarget target = CombatNavTestSupport.target(8.5, 0.5);

        NavPath path = planner.plan(
                world, 0, 1, 0, target, CombatNavMode.CHASE, CombatNavSettings.defaults());

        assertNotNull(path);
        boolean detoured = false;
        for (NavPathNode node : path.nodes()) {
            if (Math.abs(node.z()) >= 4) {
                detoured = true;
                break;
            }
        }
        assertTrue(detoured, "danger-adjacent cells must force a detour");
    }

    private static boolean hasMove(NavPath path, NavMove move) {
        for (NavPathNode node : path.nodes()) {
            if (node.move() == move) {
                return true;
            }
        }
        return false;
    }

    private static ArrayNavWorld slabStartWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-8, 0, -8, 8, 0, 8, NavBlockKind.SOLID);
        builder.fill(-8, 1, -8, 8, 4, 8, NavBlockKind.PASSABLE);
        builder.set(0, 1, 0, NavBlockKind.SOLID);
        return builder.build();
    }

    private static ArrayNavWorld parkourGapWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-8, 1, -8, 8, 4, 8, NavBlockKind.PASSABLE);
        builder.fill(-8, 0, -8, 3, 0, 8, NavBlockKind.SOLID);
        builder.fill(5, 0, -8, 8, 0, 8, NavBlockKind.SOLID);
        return builder.build();
    }

    private static ArrayNavWorld dangerWorld() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-16, 0, -16, 16, 0, 16, NavBlockKind.SOLID);
        builder.fill(-16, 1, -16, 16, 4, 16, NavBlockKind.PASSABLE);
        builder.fill(4, 1, -2, 4, 1, 2, NavBlockKind.DANGER);
        return builder.build();
    }

    private static ArrayNavWorld walledOffWorld(int radius, int wallX) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-radius, 0, -radius, radius, 0, radius, NavBlockKind.SOLID);
        builder.fill(-radius, 1, -radius, radius, 4, radius, NavBlockKind.PASSABLE);
        builder.fill(wallX, 1, -radius, wallX, 3, radius, NavBlockKind.SOLID);
        return builder.build();
    }
}
