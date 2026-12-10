package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** PathExecutor-style guard coverage for the B2b block-operation edges. */
class NavB2bGuardTest {

    @Test
    void guardTracksABackplaceToPlaceCell() {
        ExecutorTestWorld world = NavBackplaceTest.bridgeWorld();
        NavSettings settings = NavTestSupport.backplaceOnly();
        NavPath path = NavBackplaceTest.backplacePath();
        NavPathGuard guard = new NavPathGuard(path, settings, () -> world);

        assertNull(guard.tick(new FakeNavPlayer(0.5, 1.0, 0.5), 1));
        assertTrue(guard.toPlace().contains(NavNode.key(1, 0, 0)));
        assertEquals(0, guard.toBreak().size());

        world.set(1, 0, 0, NavBlockKind.SOLID);
        assertNull(guard.tick(new FakeNavPlayer(0.5, 1.0, 0.5), 1));
        assertFalse(guard.toPlace().contains(NavNode.key(1, 0, 0)),
                "the completed backplace placement must leave the pending-place set");
        assertTrue(guard.blockScanChanged());
    }

    @Test
    void guardTracksAClosedDoorAndClearsItAfterOpening() {
        ExecutorTestWorld world = NavDoorTest.doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        NavPath path = NavDoorTest.doorPath();
        NavPathGuard guard = new NavPathGuard(path, settings, () -> world);

        assertNull(guard.tick(new FakeNavPlayer(0.5, 1.0, 0.5), 1));
        assertTrue(guard.toOpen().contains(NavNode.key(1, 1, 0)));
        assertEquals(0, guard.toBreak().size());
        assertEquals(0, guard.toPlace().size());

        world.openDoor(1, 1, 0);
        assertNull(guard.tick(new FakeNavPlayer(0.5, 1.0, 0.5), 1));
        assertFalse(guard.toOpen().contains(NavNode.key(1, 1, 0)));
        assertTrue(guard.blockScanChanged());
    }

    @Test
    void guardTracksAParkourPlaceLandingSupport() {
        ExecutorTestWorld world = NavParkourB2bTest.parkourPlaceWorld();
        NavSettings settings = NavTestSupport.parkourPlace();
        NavPath path = NavPath.of(
                new NavPathNode(0, 1, 0, null, 0.0),
                new NavPathNode(2, 1, 0, NavMove.PARKOUR_PLACE,
                        NavCosts.parkourPlaceCost(2, 0.0, NavCosts.PLACE)));
        NavPathGuard guard = new NavPathGuard(path, settings, () -> world);

        assertNull(guard.tick(new FakeNavPlayer(0.5, 1.0, 0.5), 1));
        assertTrue(guard.toPlace().contains(NavNode.key(2, 0, 0)));
        assertEquals(0, guard.toBreak().size());

        world.set(2, 0, 0, NavBlockKind.SOLID);
        assertNull(guard.tick(new FakeNavPlayer(0.5, 1.0, 0.5), 1));
        assertFalse(guard.toPlace().contains(NavNode.key(2, 0, 0)));
    }

    @Test
    void guardDoesNotFailWhenThePlannedCostMatchesTheLiveCost() {
        ExecutorTestWorld world = NavDoorTest.doorWorld();
        NavSettings settings = NavTestSupport.doorOnly();
        NavPath path = NavDoorTest.doorPath();
        NavPathGuard guard = new NavPathGuard(path, settings, () -> world);

        assertNull(guard.tick(new FakeNavPlayer(0.5, 1.0, 0.5), 1));
        assertFalse(guard.failed());
    }
}
