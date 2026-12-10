package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/** Walk-to-drop behavior of the additive pickup primitive. */
final class PickupWalkTest {
    private static final UUID DROP_A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID DROP_B = UUID.fromString("00000000-0000-0000-0000-0000000000b1");

    @Test
    void walkNavigatesToStandThenLetsVanillaCollect() throws Exception {
        long[] now = {1_000L};
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.itemIds.put(DROP_A, "minecraft:oak_log");
        body.stands.put(DROP_A, List.of(new NavPoint(2, 64, 0)));
        PickupController controller = new PickupController(body, () -> now[0]);

        PickupStatus started = controller.start(new PickupSpec(null, 2.0, true));
        assertEquals(PickupStatus.PICKING, started.state());
        assertTrue(controller.isActive());

        controller.onClientTick();
        assertEquals(List.of(new NavPoint(2, 64, 0)), body.navigations);
        assertEquals(1, body.navigationStarts);
        assertTrue(body.navigationActive);

        body.navigationState = NavigationStatus.ARRIVED;
        controller.onClientTick();

        // The stand planner said this stand can pick the item up.
        body.inRange.add(DROP_A);
        controller.onClientTick();
        assertEquals(PickupStatus.PICKING, controller.status().state());

        body.drops.remove(DROP_A);
        controller.onClientTick();
        PickupStatus done = controller.status();
        assertEquals(PickupStatus.DONE, done.state());
        assertEquals(0, done.remaining());
        assertEquals(1, done.collected());
        assertNull(done.stopReason());
        assertFalse(controller.isActive());
    }

    @Test
    void walkWithNoDropsFinishesImmediately() throws Exception {
        FakeBody body = new FakeBody();
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        PickupStatus started = controller.start(new PickupSpec(null, 2.0, true));
        assertEquals(PickupStatus.DONE, started.state());
        assertNull(started.stopReason());
        assertEquals(0, body.navigationStarts);
    }

    @Test
    void walkTimeoutStopsNavigationAndReportsPickupTimeout() throws Exception {
        long[] now = {1_000L};
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.itemIds.put(DROP_A, "minecraft:oak_log");
        body.stands.put(DROP_A, List.of(new NavPoint(2, 64, 0)));
        PickupController controller = new PickupController(body, () -> now[0]);
        controller.start(new PickupSpec(null, 2.0, true));
        controller.onClientTick();
        assertTrue(body.navigationActive);

        now[0] += PickupController.WALK_TIMEOUT_MS;
        controller.onClientTick();

        PickupStatus timedOut = controller.status();
        assertEquals(PickupStatus.DONE, timedOut.state());
        assertEquals("pickup_timeout", timedOut.stopReason());
        assertEquals(1, timedOut.remaining());
        assertEquals(0, timedOut.collected());
        assertFalse(controller.isActive());
        assertEquals(1, body.navigationStops);
    }

    @Test
    void fullInventoryFailsBeforeWalking() throws Exception {
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.itemIds.put(DROP_A, "minecraft:oak_log");
        body.stands.put(DROP_A, List.of(new NavPoint(2, 64, 0)));
        body.accepting = false;
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        controller.start(new PickupSpec(null, 2.0, true));

        controller.onClientTick();

        PickupStatus failed = controller.status();
        assertEquals(PickupStatus.FAILED, failed.state());
        assertEquals("inventory_full", failed.error());
        assertEquals("inventory_full", failed.stopReason());
        assertEquals(0, body.navigationStarts);
        assertFalse(controller.isActive());
    }

    @Test
    void noSafeStandEndsAsUnreachablePartial() throws Exception {
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.itemIds.put(DROP_A, "minecraft:oak_log");
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        controller.start(new PickupSpec(null, 2.0, true));

        controller.onClientTick();

        PickupStatus partial = controller.status();
        assertEquals(PickupStatus.DONE, partial.state());
        assertEquals("unreachable", partial.stopReason());
        assertEquals(1, partial.remaining());
        assertNull(partial.error());
        assertEquals(0, body.navigationStarts);
        assertFalse(controller.isActive());
    }

    @Test
    void failedStandTriesTheNextStandThenTheNextDrop() throws Exception {
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.drops.add(DROP_B);
        body.itemIds.put(DROP_A, "minecraft:oak_log");
        body.itemIds.put(DROP_B, "minecraft:birch_log");
        NavPoint first = new NavPoint(2, 64, 0);
        NavPoint second = new NavPoint(3, 64, 0);
        body.stands.put(DROP_A, List.of(first, second));
        body.stands.put(DROP_B, List.of(new NavPoint(5, 64, 0)));
        body.failNavigationAt = 1;
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        controller.start(new PickupSpec(null, 2.0, true));

        controller.onClientTick();
        // The first stand's start returned STUCK, so the second stand starts.
        assertEquals(List.of(first, second), body.navigations);
        assertTrue(body.navigationActive);

        body.navigationState = NavigationStatus.STUCK;
        controller.onClientTick();
        assertFalse(body.navigationActive);
        controller.onClientTick();
        assertEquals(List.of(first, second, new NavPoint(5, 64, 0)), body.navigations);
    }

    @Test
    void stopCancelsOwnedNavigation() throws Exception {
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.itemIds.put(DROP_A, "minecraft:oak_log");
        body.stands.put(DROP_A, List.of(new NavPoint(2, 64, 0)));
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        controller.start(new PickupSpec(null, 2.0, true));
        controller.onClientTick();
        assertTrue(body.navigationActive);

        controller.cancel("stop_requested");

        assertEquals(PickupStatus.CANCELLED, controller.status().state());
        assertEquals(1, body.navigationStops);
        assertFalse(body.navigationActive);
        assertFalse(controller.isActive());
    }

    @Test
    void scanModeNeverNavigates() throws Exception {
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.itemIds.put(DROP_A, "minecraft:oak_log");
        body.stands.put(DROP_A, List.of(new NavPoint(2, 64, 0)));
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        controller.start(new PickupSpec(null, 2.0));

        controller.onClientTick();

        assertEquals(PickupStatus.DONE, controller.status().state());
        assertEquals("out_of_range", controller.status().stopReason());
        assertEquals(0, body.navigationStarts);
    }

    private static LongSupplier fixedClock(long now) {
        return () -> now;
    }

    private static final class FakeBody implements PickupBody {
        private NavPlayerState player = new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        private String cancellation;
        private String hazard;
        private final Set<UUID> drops = new LinkedHashSet<>();
        private final Set<UUID> inRange = new LinkedHashSet<>();
        private final Map<UUID, String> itemIds = new HashMap<>();
        private final Map<UUID, List<NavPoint>> stands = new HashMap<>();
        private boolean accepting = true;
        private final List<NavPoint> navigations = new ArrayList<>();
        private int navigationStarts;
        private int navigationStops;
        private boolean navigationActive;
        private String navigationState = NavigationStatus.PLANNING;
        private int failNavigationAt = -1;

        @Override
        public NavPlayerState playerState() {
            return player;
        }

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public String hazardReason() {
            return hazard;
        }

        @Override
        public List<UUID> scanDropsNear(String filter, double radius) {
            return new ArrayList<>(drops);
        }

        @Override
        public boolean dropExists(UUID uuid) {
            return drops.contains(uuid);
        }

        @Override
        public boolean dropInPickupRange(UUID uuid) {
            return inRange.contains(uuid);
        }

        @Override
        public String dropItemId(UUID uuid) {
            return itemIds.get(uuid);
        }

        @Override
        public boolean canAcceptItem(String itemId) {
            return accepting;
        }

        @Override
        public List<NavPoint> safeStandsNearDrop(UUID uuid, double pickupRadius, int limit) {
            return stands.getOrDefault(uuid, List.of());
        }

        @Override
        public NavigationStatus navigatePointExact(NavPoint point) {
            navigationStarts++;
            navigations.add(point);
            if (navigationStarts == failNavigationAt) {
                return new NavigationStatus(
                        NavigationStatus.STUCK, null, 0.0, null, 0L, "stuck");
            }
            navigationActive = true;
            return new NavigationStatus(
                    NavigationStatus.PLANNING, null, 0.0, null, 0L, null);
        }

        @Override
        public NavigationStatus navigationStatus() {
            return new NavigationStatus(navigationState, null, 0.0, null, 0L, null);
        }

        @Override
        public void stopNavigation() {
            navigationStops++;
            navigationActive = false;
        }
    }
}
