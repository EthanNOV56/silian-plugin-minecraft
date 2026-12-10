package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

/** Shared worlds, generated paths, and settings for follower tests. */
final class NavFollowerFixtures {

    static final double WALK_SPEED = 0.2;
    static final double SPRINT_SPEED = 0.28;

    static final NavSettings WALK = NavSettings.builder()
            .allowSprint(false)
            .allowDiagonal(false)
            .build();
    static final NavSettings SPRINT = NavSettings.builder()
            .allowSprint(true)
            .allowDiagonal(false)
            .build();
    static final NavSettings SWIM = NavSettings.builder()
            .allowSprint(false)
            .allowDiagonal(false)
            .allowWater(true)
            .build();
    static final NavSettings PARKOUR = NavSettings.builder()
            .allowSprint(false)
            .allowDiagonal(false)
            .allowParkour(true)
            .build();

    private NavFollowerFixtures() {}

    static NavPath find(
            ArrayNavWorld world,
            int startX,
            int startY,
            int startZ,
            int goalX,
            int goalY,
            int goalZ,
            NavSettings settings) {
        NavResult result = new AStarPathfinder().find(
                world, startX, startY, startZ,
                new NavGoalBlock(goalX, goalY, goalZ), settings);
        assertEquals(NavStatus.FOUND, result.status(), "fixture path must exist");
        return result.path();
    }

    static NavFollowerSettings defaults() {
        return NavFollowerSettings.defaults();
    }

    /**
     * Flat solid floor at y=0 with air above, large enough for danger-adjacent
     * checks around a short route.
     */
    static ArrayNavWorld flat(int minX, int maxX, int minZ, int maxZ) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(minX, 0, minZ, maxX, 0, maxZ, NavBlockKind.SOLID);
        builder.fill(minX, 1, minZ, maxX, 4, maxZ, NavBlockKind.PASSABLE);
        return builder.build();
    }

    /** A one-block step-up at x=1: floor y=1 is solid, top at foot y=2. */
    static ArrayNavWorld stepUp() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 3, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 3, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(1, 1, -1, 1, 1, 1, NavBlockKind.SOLID);
        return builder.build();
    }

    /** High plateau at x<=0 (foot y=2) and low floor at x>=1 (foot y=1). */
    static ArrayNavWorld dropOne() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 3, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, -1, 4, 1, NavBlockKind.SOLID);
        builder.fill(-1, 2, -1, 3, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(1, 1, -1, 3, 1, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 1, -1, 0, 1, 1, NavBlockKind.SOLID);
        // x<=0 is the high plateau (foot y=2); x>=1 is the low floor (foot y=1).
        return builder.build();
    }

    /**
     * One-cell-wide L corridor: open floor cells (0,0), (1,0), (1,1) at foot
     * y=1, with solid walls on every other column. A follower that rounds the
     * corner too early cuts the solid (0,1) column.
     */
    static ArrayNavWorld lCorridor() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 3, 0, 3, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 3, 3, 3, NavBlockKind.SOLID);
        builder.fill(0, 1, 0, 0, 2, 0, NavBlockKind.PASSABLE);
        builder.fill(1, 1, 0, 1, 2, 0, NavBlockKind.PASSABLE);
        builder.fill(1, 1, 1, 1, 2, 1, NavBlockKind.PASSABLE);
        return builder.build();
    }

    /** One-block step up at x=1 followed by a flat high corridor to x=3. */
    static ArrayNavWorld stepUpThenWalk() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 4, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 4, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(1, 1, -1, 4, 1, 1, NavBlockKind.SOLID);
        return builder.build();
    }

    /** Water at x=0 foot y=1..2, then a higher water shelf at x>=1 foot y=2. */
    static ArrayNavWorld waterStepThenSwim() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 4, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 4, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(1, 1, -1, 4, 1, 1, NavBlockKind.SOLID);
        builder.fill(1, 2, -1, 4, 2, 1, NavBlockKind.WATER);
        builder.fill(0, 1, -1, 0, 2, 1, NavBlockKind.WATER);
        return builder.build();
    }

    /** Water at foot y=1 with air above, solid floor below. */
    static ArrayNavWorld waterSurface(int minX, int maxX, int minZ, int maxZ) {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(minX, 0, minZ, maxX, 0, maxZ, NavBlockKind.SOLID);
        builder.fill(minX, 1, minZ, maxX, 1, maxZ, NavBlockKind.WATER);
        builder.fill(minX, 2, minZ, maxX, 4, maxZ, NavBlockKind.PASSABLE);
        return builder.build();
    }

    /** Two water cells stacked above a floor; foot y=1 and y=2 are water. */
    static ArrayNavWorld waterColumn() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 1, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 1, 2, 1, NavBlockKind.WATER);
        builder.fill(-1, 3, -1, 1, 5, 1, NavBlockKind.PASSABLE);
        return builder.build();
    }

    /** Pool at x=0 foot y=1 with a one-block-high shore at x=1, foot y=2. */
    static ArrayNavWorld waterShoreUp() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 2, 0, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, 2, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 1, -1, 0, 1, 1, NavBlockKind.WATER);
        builder.fill(1, 1, -1, 1, 1, 1, NavBlockKind.SOLID);
        return builder.build();
    }

    /** One-cell parkour gap: solid launch x=0 and landing x=2, empty x=1. */
    static ArrayNavWorld parkourOne() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 4, 0, 1, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -1, 4, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 0, -1, 0, 0, 1, NavBlockKind.SOLID);
        builder.fill(2, 0, -1, 2, 0, 1, NavBlockKind.SOLID);
        return builder.build();
    }

    /** Two-cell parkour gap: launch x=0, empty x=1..2, landing x=3. */
    static ArrayNavWorld parkourTwo() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-1, 0, -1, 5, 0, 1, NavBlockKind.PASSABLE);
        builder.fill(-1, 1, -1, 5, 4, 1, NavBlockKind.PASSABLE);
        builder.fill(0, 0, -1, 0, 0, 1, NavBlockKind.SOLID);
        builder.fill(3, 0, -1, 3, 0, 1, NavBlockKind.SOLID);
        return builder.build();
    }

    /** Returns every move in the path after the start. */
    static List<NavMove> moves(NavPath path) {
        return path.nodes().stream().skip(1).map(NavPathNode::move).toList();
    }

    static int countJumps(List<NavInput> inputs) {
        return (int) inputs.stream().filter(NavInput::jump).count();
    }

    static int countStops(List<NavInput> inputs) {
        return (int) inputs.stream().filter(NavInput::stop).count();
    }
}
