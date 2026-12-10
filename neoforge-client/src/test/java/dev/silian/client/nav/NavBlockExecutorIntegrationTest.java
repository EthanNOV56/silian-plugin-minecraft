package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Objects;

import dev.silian.client.nav.NavBlockExecutor.TickResult;

import org.junit.jupiter.api.Test;

/** End-to-end A* plan -> pure executor on a forced MINE/PLACE corridor. */
class NavBlockExecutorIntegrationTest {

    @Test
    void astarGeneratedMineThenPlaceRouteExecutesToDone() {
        ExecutorTestWorld world = NavBlockExecutorFixture.corridorMinePlaceWorld();
        NavSettings settings = NavTestSupport.digOnly();
        NavResult result = new AStarPathfinder().find(
                world, 0, 1, 0, new NavGoalBlock(2, 1, 0), settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavPath path = result.path();
        assertTrue(path.requiresExecutorRevalidation());
        assertEquals(
                List.of(NavMove.MINE, NavMove.PLACE),
                path.nodes().stream()
                        .map(NavPathNode::move)
                        .filter(Objects::nonNull)
                        .toList());

        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        FakeNavWorldProvider provider = new FakeNavWorldProvider(world);
        NavBlockExecutor executor = new NavBlockExecutor(ops, provider, settings);
        FakeNavPlayer player = NavBlockExecutorFixture.player();

        int executedOperations = 0;
        for (int index = 1; index < path.size(); index++) {
            TickResult tick = executor.tick(player, path, index);
            for (int guard = 0; tick == TickResult.PAUSED && guard < 20; guard++) {
                tick = executor.tick(player, path, index);
            }
            if (path.nodes().get(index).move().isBlockOperation()) {
                assertEquals(TickResult.DONE, tick, "operation at index " + index);
                executedOperations++;
            } else {
                assertEquals(TickResult.IDLE, tick, "land waypoint at index " + index);
            }
        }
        assertEquals(2, executedOperations);
        assertEquals(2, ops.calls.size());
        assertEquals(NavBlockExecutor.State.DONE, executor.state());
        assertEquals(NavBlockKind.PASSABLE, world.kindAt(1, 1, 0));
        assertEquals(NavBlockKind.SOLID, world.kindAt(2, 0, 0));
        assertEquals(4, provider.calls);
    }

    @Test
    void plainAStarWalkPathStaysIdleInTheExecutor() {
        ExecutorTestWorld world = NavBlockExecutorFixture.walkWorld();
        NavSettings settings = NavTestSupport.walkOnly();
        NavResult result = new AStarPathfinder().find(
                world, 0, 1, 0, new NavGoalBlock(3, 1, 0), settings);
        assertEquals(NavStatus.FOUND, result.status());
        NavPath path = result.path();
        assertTrue(!path.requiresExecutorRevalidation());

        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        NavBlockExecutor executor = new NavBlockExecutor(
                ops, new FakeNavWorldProvider(world), settings);
        FakeNavPlayer player = NavBlockExecutorFixture.player();
        for (int index = 1; index < path.size(); index++) {
            assertEquals(TickResult.IDLE, executor.tick(player, path, index));
        }
        assertEquals(0, ops.calls.size());
        assertEquals(NavBlockExecutor.State.IDLE, executor.state());
    }
}
