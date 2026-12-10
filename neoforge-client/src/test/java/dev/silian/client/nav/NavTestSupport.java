package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

/** Shared test helpers: world factories, generated-edge lookup, path validation. */
final class NavTestSupport {

    private static final double EPSILON = 1.0e-9;

    private NavTestSupport() {}

    /** Settings that never emit sprint edges, simplifying cost assertions. */
    static NavSettings walkOnly() {
        return NavSettings.builder().allowSprint(false).build();
    }

    /** Settings that enable swimming but keep land movement scalar and cardinal. */
    static NavSettings swimOnly() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowWater(true)
                .build();
    }

    /** Settings that enable parkour but keep land movement scalar and cardinal. */
    static NavSettings parkourOnly() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowParkour(true)
                .build();
    }

    /** Settings that enable mining but keep land movement scalar and cardinal. */
    static NavSettings mineOnly() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowBreak(true)
                .build();
    }

    /** Settings that enable placement but keep land movement scalar and cardinal. */
    static NavSettings placeOnly() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowPlace(true)
                .build();
    }

    /** Settings for the B2b sneak backplace bridge. */
    static NavSettings backplaceOnly() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowPlace(true)
                .allowBackplace(true)
                .build();
    }

    /** Settings for B2b ladder climbs. */
    static NavSettings ladderOnly() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowLadder(true)
                .build();
    }

    /** Settings for B2b door opening. */
    static NavSettings doorOnly() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowDoor(true)
                .build();
    }

    /** Settings for full-distance parkour with sprint enabled. */
    static NavSettings parkourSprint() {
        return NavSettings.builder()
                .allowSprint(true)
                .allowDiagonal(false)
                .allowParkour(true)
                .build();
    }

    /** Settings for a parkour landing whose support is placed. */
    static NavSettings parkourPlace() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowParkour(true)
                .allowPlace(true)
                .build();
    }

    /** Settings that enable both M4a block-operation families. */
    static NavSettings digOnly() {
        return NavSettings.builder()
                .allowSprint(false)
                .allowDiagonal(false)
                .allowBreak(true)
                .allowPlace(true)
                .build();
    }

    /**
     * Builds a flat loaded world with a solid floor at {@code groundY} and air up
     * to {@code airTop}.
     */
    static ArrayNavWorld flat(
            int minX, int maxX, int minZ, int maxZ, int groundY, int airTop) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(minX, groundY, minZ, maxX, groundY, maxZ, NavBlockKind.SOLID);
        builder.fill(minX, groundY + 1, minZ, maxX, airTop, maxZ, NavBlockKind.PASSABLE);
        return builder.build();
    }

    /** Builds a square flat world spanning {@code -radius..radius} in X and Z. */
    static ArrayNavWorld open(int radius, int groundY, int airTop) {
        return flat(-radius, radius, -radius, radius, groundY, airTop);
    }

    /** Returns a copy of {@code world} with one cell replaced (test helper). */
    static ArrayNavWorld withCell(
            ArrayNavWorld world, int x, int y, int z, NavBlockKind kind) {
        NavWorldBuilder builder = copyBuilder(world);
        builder.set(x, y, z, kind);
        return builder.build();
    }

    /** Returns a copy of {@code world} with one cell marked unloaded (test helper). */
    static ArrayNavWorld withUnloaded(ArrayNavWorld world, int x, int y, int z) {
        NavWorldBuilder builder = copyBuilder(world);
        builder.unload(x, y, z);
        return builder.build();
    }

    private static NavWorldBuilder copyBuilder(ArrayNavWorld world) {
        NavWorldBuilder builder = new NavWorldBuilder();
        for (int wx = world.minX(); wx <= world.maxX(); wx++) {
            for (int wy = world.minY(); wy <= world.maxY(); wy++) {
                for (int wz = world.minZ(); wz <= world.maxZ(); wz++) {
                    if (world.isLoaded(wx, wy, wz)) {
                        builder.set(wx, wy, wz, world.kindAt(wx, wy, wz));
                    } else {
                        builder.unload(wx, wy, wz);
                    }
                }
            }
        }
        return builder;
    }

    /** One generated edge. */
    record Step(int x, int y, int z, NavMove move, double cost) {}

    /** Collects all edges generated from a foot position. */
    static List<Step> generate(
            NavWorld world, NavSettings settings, int x, int y, int z) {
        NavMoveGenerator generator = new NavMoveGenerator(world, settings);
        List<Step> steps = new ArrayList<>();
        generator.generate(
                new NavNode(x, y, z),
                (sx, sy, sz, move, cost) -> steps.add(new Step(sx, sy, sz, move, cost)));
        return steps;
    }

    /** Returns the step landing at {@code (x,y,z)} with exactly {@code move}, or null. */
    static Step findStep(List<Step> steps, int x, int y, int z, NavMove move) {
        for (Step step : steps) {
            if (step.x() == x && step.y() == y && step.z() == z && step.move() == move) {
                return step;
            }
        }
        return null;
    }

    /** Asserts that an edge of the expected type and cost is generated. */
    static Step assertGenerated(
            NavWorld world,
            NavSettings settings,
            int fromX,
            int fromY,
            int fromZ,
            int toX,
            int toY,
            int toZ,
            NavMove move) {
        Step step = findStep(generate(world, settings, fromX, fromY, fromZ), toX, toY, toZ, move);
        assertNotNull(step, "missing move " + move + " to " + toX + "," + toY + "," + toZ);
        assertEquals(expectedCost(world, settings, fromX, fromY, fromZ, step),
                step.cost(), EPSILON);
        return step;
    }

    /**
     * Recomputes the expected cost of one generated step, including the
     * composite M4a edges whose block-operation component is not part of
     * {@link NavCosts#moveCost(NavMove, boolean)}.
     */
    static double expectedCost(
            NavWorld world,
            NavSettings settings,
            int fromX,
            int fromY,
            int fromZ,
            Step step) {
        return switch (step.move()) {
            case MINE -> {
                int mineY = NavStanding.isPassableBlock(
                        world, step.x(), step.y(), step.z()) ? step.y() + 1 : step.y();
                yield NavCosts.mineCost(
                        world.breakCost(step.x(), mineY, step.z()),
                        settings.breakCostScale());
            }
            case MINE_TWO -> NavCosts.mineTwoCost(
                    world.breakCost(step.x(), step.y(), step.z()),
                    world.breakCost(step.x(), step.y() + 1, step.z()),
                    settings.breakCostScale());
            case PLACE -> {
                NavMove travel = step.y() == fromY ? NavMove.WALK : NavMove.JUMP_UP;
                yield NavCosts.placeCost(
                        world.placeCost(step.x(), step.y() - 1, step.z()),
                        settings.placeCost(),
                        travel);
            }
            case PILLAR -> {
                int headY = step.y() + 1;
                double headBase = world.kindAt(step.x(), headY, step.z()).isPassable()
                        ? 0.0
                        : world.breakCost(step.x(), headY, step.z());
                yield NavCosts.pillarCost(
                        world.placeCost(step.x(), step.y() - 1, step.z()),
                        settings.placeCost(),
                        headBase,
                        settings.breakCostScale());
            }
            case BACKPLACE -> NavCosts.backplaceCost(
                    world.placeCost(step.x(), step.y() - 1, step.z()),
                    settings.placeCost());
            case PARKOUR_PLACE -> {
                int distance = Math.abs(step.x() - fromX) + Math.abs(step.z() - fromZ);
                yield NavCosts.parkourPlaceCost(
                        distance,
                        world.placeCost(step.x(), step.y() - 1, step.z()),
                        settings.placeCost());
            }
            default -> NavCosts.moveCost(
                    step.move(), fromX != step.x() && fromZ != step.z());
        };
    }

    /** Asserts that no edge of any type lands on the given cell. */
    static void assertNoLanding(
            NavWorld world,
            NavSettings settings,
            int fromX,
            int fromY,
            int fromZ,
            int toX,
            int toY,
            int toZ) {
        for (Step step : generate(world, settings, fromX, fromY, fromZ)) {
            assertFalse(
                    step.x() == toX && step.y() == toY && step.z() == toZ,
                    "unexpected landing " + step);
        }
    }

    /**
     * Validates every edge of a path against the generator, recomputes the cost,
     * checks that each waypoint is navigable (dry-standing or a water node), and
     * verifies that the final node satisfies the goal.
     */
    static void assertLegalPath(
            NavWorld world, NavSettings settings, NavGoal goal, NavPath path) {
        assertFalse(path.isEmpty(), "path must not be empty");
        NavPathNode start = path.start();
        assertNotNull(start);
        assertEquals(0.0, start.cost(), EPSILON);
        assertEquals(null, start.move());
        assertTrue(NavStanding.isNavigableCell(world, start.x(), start.y(), start.z(), settings),
                "start must be navigable");
        NavMoveGenerator generator = new NavMoveGenerator(world, settings);
        double summed = 0.0;
        for (int i = 1; i < path.size(); i++) {
            NavPathNode from = path.nodes().get(i - 1);
            NavPathNode to = path.nodes().get(i);
            List<Step> steps = new ArrayList<>();
            generator.generate(
                    new NavNode(from.x(), from.y(), from.z()),
                    (sx, sy, sz, move, cost) -> steps.add(new Step(sx, sy, sz, move, cost)));
            boolean matched = false;
            for (Step step : steps) {
                if (step.x() == to.x() && step.y() == to.y() && step.z() == to.z()
                        && step.move() == to.move()) {
                    assertEquals(step.cost(), to.cost(), EPSILON,
                            "edge cost mismatch at " + i);
                    matched = true;
                    break;
                }
            }
            assertTrue(matched, "illegal reconstructed edge at index " + i + ": " + to);
            assertTrue(isNavigableAfterMove(world, settings, to),
                    "waypoint must be navigable or become navigable: " + to);
            summed += to.cost();
        }
        assertTrue(goal.isGoal(new NavNode(
                        path.end().x(), path.end().y(), path.end().z())),
                "path end must satisfy the goal");
        assertEquals(summed, path.totalCost(), EPSILON);
    }

    /**
     * A mining waypoint lives inside the still-solid snapshot, a PLACE
     * waypoint floats above an unfilled gap, and a PILLAR waypoint floats above
     * the source cell; simulate the planned block operation(s) before applying
     * the ordinary navigable-cell rule.
     */
    static boolean isNavigableAfterMove(
            NavWorld world, NavSettings settings, NavPathNode node) {
        if (node.move() == NavMove.MINE) {
            int mineY = NavStanding.isPassableBlock(
                    world, node.x(), node.y(), node.z()) ? node.y() + 1 : node.y();
            return NavStanding.isStandableAfterRemoval(
                    world, settings, node.x(), node.y(), node.z(),
                    node.x(), mineY, node.z());
        }
        if (node.move() == NavMove.MINE_TWO) {
            return NavStanding.isStandableAfterRemovals(
                    world, settings, node.x(), node.y(), node.z(),
                    java.util.List.of(
                            new NavBlockCell(node.x(), node.y(), node.z()),
                            new NavBlockCell(node.x(), node.y() + 1, node.z())));
        }
        if (node.move() == NavMove.PLACE
                || node.move() == NavMove.BACKPLACE
                || node.move() == NavMove.PARKOUR_PLACE) {
            return NavStanding.isStandableAfterPlacement(
                    world, settings, node.x(), node.y(), node.z(),
                    node.x(), node.y() - 1, node.z());
        }
        if (node.move() == NavMove.PILLAR) {
            return NavPillar.isDestination(
                    world, settings, node.x(), node.y(), node.z());
        }
        return NavStanding.isNavigableCell(
                world, node.x(), node.y(), node.z(), settings);
    }
}
