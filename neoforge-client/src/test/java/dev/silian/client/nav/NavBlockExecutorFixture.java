package dev.silian.client.nav;

/**
 * Deterministic worlds, paths and players shared by the M4b1b1 executor and
 * revalidator tests.
 *
 * <p>All scenarios use a loaded 10x7x6 box with a solid floor at {@code y=0}
 * and air above, so a foot node is at {@code y=1} and the head at {@code y=2}.
 * Extra cells create one MINE wall, one PLACE gap, or both.
 */
final class NavBlockExecutorFixture {

    static final int FOOT_Y = 1;

    private NavBlockExecutorFixture() {}

    /** Flat floor and open air; the base for every scenario. */
    static NavWorldBuilder flat() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-3, 0, -3, 6, 0, 3, NavBlockKind.SOLID);
        builder.fill(-3, 1, -3, 6, 5, 3, NavBlockKind.PASSABLE);
        return builder;
    }

    /** Flat world with no block-operation cells. */
    static ExecutorTestWorld walkWorld() {
        return ExecutorTestWorld.of(flat().build());
    }

    /** Foot-height wall at {@code (1,1,0)}. */
    static ExecutorTestWorld mineWorld() {
        return ExecutorTestWorld.of(
                flat().set(1, 1, 0, NavBlockKind.SOLID).build());
    }

    /** Head-height wall at {@code (1,2,0)}. */
    static ExecutorTestWorld headWallWorld() {
        return ExecutorTestWorld.of(
                flat().set(1, 2, 0, NavBlockKind.SOLID).build());
    }

    /** Mine wall at {@code (1,1,0)} plus a solid walk landing at {@code (2,1,0)}. */
    static ExecutorTestWorld mineThenWalkWorld() {
        return mineWorld();
    }

    /** Missing floor at {@code (1,0,0)} for a level bridge. */
    static ExecutorTestWorld placeBridgeWorld() {
        return ExecutorTestWorld.of(
                flat().set(1, 0, 0, NavBlockKind.PASSABLE).build());
    }

    /** Flat floor, step-up placement destination at {@code (1,2,0)}. */
    static ExecutorTestWorld placeStepUpWorld() {
        return walkWorld();
    }

    /** A foot wall to mine, then a gap to bridge to {@code (2,1,0)}. */
    static ExecutorTestWorld mineThenPlaceWorld() {
        return ExecutorTestWorld.of(flat()
                .set(1, 1, 0, NavBlockKind.SOLID)
                .set(2, 0, 0, NavBlockKind.PASSABLE)
                .build());
    }

    /**
     * A closed three-high corridor from {@code (0,1,0)} to the goal
     * {@code (2,1,0)}: the only route mines the foot wall at {@code (1,1,0)}
     * and bridges the missing floor at {@code (2,0,0)}. Used for the real-A*
     * end-to-end executor test.
     */
    static ExecutorTestWorld corridorMinePlaceWorld() {
        NavWorldBuilder builder = flat();
        builder.fill(-1, 1, -1, 4, 3, -1, NavBlockKind.SOLID);
        builder.fill(-1, 1, 1, 4, 3, 1, NavBlockKind.SOLID);
        builder.fill(-1, 4, -1, 4, 4, 1, NavBlockKind.SOLID);
        builder.fill(-1, 1, -1, -1, 3, 1, NavBlockKind.SOLID);
        builder.fill(3, 1, -1, 3, 3, 1, NavBlockKind.SOLID);
        builder.set(1, 1, 0, NavBlockKind.SOLID);
        builder.set(2, 0, 0, NavBlockKind.PASSABLE);
        return ExecutorTestWorld.of(builder.build());
    }

    /** Two independent foot walls at {@code (1,1,0)} and {@code (2,1,0)}. */
    static ExecutorTestWorld twoMineWorld() {
        return ExecutorTestWorld.of(flat()
                .set(1, 1, 0, NavBlockKind.SOLID)
                .set(2, 1, 0, NavBlockKind.SOLID)
                .build());
    }

    /** A walk path {@code (0,1,0) -> (1,1,0) -> ...}. */
    static NavPath walkPath(int nodes) {
        NavPathNode[] path = new NavPathNode[nodes + 1];
        path[0] = new NavPathNode(0, FOOT_Y, 0, null, 0.0);
        for (int index = 1; index <= nodes; index++) {
            path[index] = new NavPathNode(index, FOOT_Y, 0, NavMove.WALK, 4.633);
        }
        return NavPath.of(path);
    }

    /** One MINE waypoint at {@code (1,1,0)}. */
    static NavPath minePath() {
        return new NavPath(java.util.List.of(
                new NavPathNode(0, FOOT_Y, 0, null, 0.0),
                new NavPathNode(1, FOOT_Y, 0, NavMove.MINE, 14.633)));
    }

    /** One head-height MINE waypoint at {@code (1,1,0)} (block at {@code (1,2,0)}). */
    static NavPath headMinePath() {
        return minePath();
    }

    /** MINE at {@code (1,1,0)} then WALK to {@code (2,1,0)}. */
    static NavPath mineThenWalkPath() {
        return new NavPath(java.util.List.of(
                new NavPathNode(0, FOOT_Y, 0, null, 0.0),
                new NavPathNode(1, FOOT_Y, 0, NavMove.MINE, 14.633),
                new NavPathNode(2, FOOT_Y, 0, NavMove.WALK, 4.633)));
    }

    /** One level-bridge PLACE waypoint at {@code (1,1,0)}. */
    static NavPath bridgePath() {
        return new NavPath(java.util.List.of(
                new NavPathNode(0, FOOT_Y, 0, null, 0.0),
                new NavPathNode(1, FOOT_Y, 0, NavMove.PLACE, 24.633)));
    }

    /** One step-up PLACE waypoint at {@code (1,2,0)}. */
    static NavPath stepUpPath() {
        return new NavPath(java.util.List.of(
                new NavPathNode(0, FOOT_Y, 0, null, 0.0),
                new NavPathNode(1, FOOT_Y + 1, 0, NavMove.PLACE, 24.633)));
    }

    /** PLACE bridge at {@code (1,1,0)} then WALK to {@code (2,1,0)}. */
    static NavPath bridgeThenWalkPath() {
        return new NavPath(java.util.List.of(
                new NavPathNode(0, FOOT_Y, 0, null, 0.0),
                new NavPathNode(1, FOOT_Y, 0, NavMove.PLACE, 24.633),
                new NavPathNode(2, FOOT_Y, 0, NavMove.WALK, 4.633)));
    }

    /** MINE at {@code (1,1,0)} then PLACE bridge at {@code (2,1,0)}. */
    static NavPath mineThenPlacePath() {
        return new NavPath(java.util.List.of(
                new NavPathNode(0, FOOT_Y, 0, null, 0.0),
                new NavPathNode(1, FOOT_Y, 0, NavMove.MINE, 14.633),
                new NavPathNode(2, FOOT_Y, 0, NavMove.PLACE, 24.633)));
    }

    /** Two consecutive MINE waypoints at {@code (1,1,0)} and {@code (2,1,0)}. */
    static NavPath twoMinePath() {
        return new NavPath(java.util.List.of(
                new NavPathNode(0, FOOT_Y, 0, null, 0.0),
                new NavPathNode(1, FOOT_Y, 0, NavMove.MINE, 14.633),
                new NavPathNode(2, FOOT_Y, 0, NavMove.MINE, 14.633)));
    }

    /** Player standing on the route start. */
    static FakeNavPlayer player() {
        return new FakeNavPlayer(0.5, FOOT_Y, 0.5);
    }
}
