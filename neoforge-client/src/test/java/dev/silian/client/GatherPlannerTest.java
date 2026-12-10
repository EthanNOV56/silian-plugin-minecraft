package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class GatherPlannerTest {
    @Test
    void fiveReachableLogsAndSixthHighLogStaysRemaining() {
        List<GatherBlock> logs = List.of(
                new GatherBlock(0, 64, 2),
                new GatherBlock(0, 65, 2),
                new GatherBlock(0, 66, 2),
                new GatherBlock(0, 67, 2),
                new GatherBlock(0, 68, 2),
                new GatherBlock(0, 71, 2));
        GatherTree tree = new GatherTree(
                "minecraft:oak_log", logs, List.of(), 0, 64, 2, 1, 64, 2, 2.0);
        NavPlayerState player = NavTestWorld.player(0, 64, 0);
        List<GatherBlock> reachable = GatherPlanner.reachable(tree, Set.of(), player, 4.25);
        assertEquals(5, reachable.size());
        assertEquals(64, reachable.get(0).y());
        assertEquals(68, reachable.get(4).y());
        assertFalse(GatherPlanner.canReach(player, new GatherBlock(0, 71, 2), 4.25));
    }

    @Test
    void remainingAndSafeStandCandidatesAreBounded() {
        List<GatherBlock> logs = List.of(
                new GatherBlock(0, 64, 5),
                new GatherBlock(0, 65, 5),
                new GatherBlock(0, 66, 5));
        GatherTree tree = new GatherTree(
                "minecraft:oak_log", logs, List.of(), 0, 64, 5, 1, 64, 5, 5.0);
        Set<GatherBlock> chopped = new HashSet<>();
        chopped.add(logs.get(0));
        List<GatherBlock> remaining = GatherPlanner.remaining(tree, chopped);
        assertEquals(2, remaining.size());
        NavWorldSnapshot world = NavTestWorld.flat(12);
        List<NavPoint> stands = GatherPlanner.standCandidates(
                world, remaining, NavTestWorld.player(0, NavTestWorld.GROUND, 0), 8);
        assertFalse(stands.isEmpty());
        assertTrue(stands.size() <= 8);
        for (NavPoint stand : stands) {
            assertTrue(NavGeometry.isStandable(world, stand.x(), stand.y(), stand.z()));
        }
    }
}
