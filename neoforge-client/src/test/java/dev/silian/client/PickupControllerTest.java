package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

final class PickupControllerTest {
    private static final UUID DROP_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID DROP_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @Test
    void noDropsFinishesDoneWithoutTicking() throws Exception {
        FakeBody body = new FakeBody();
        PickupController controller = new PickupController(body, fixedClock(1_000L));

        PickupStatus started = controller.start(new PickupSpec("minecraft:oak_log", 2.0));

        assertEquals(PickupStatus.DONE, started.state());
        assertEquals("minecraft:oak_log", started.filter());
        assertEquals(2.0, started.radius(), 1.0E-9);
        assertEquals(0, started.remaining());
        assertEquals(0, started.collected());
        assertNull(started.error());
        assertNull(started.stopReason());
        assertFalse(controller.isActive());
        assertEquals(1, body.scanCalls);
        assertEquals("minecraft:oak_log", body.scannedFilter);
        assertEquals(2.0, body.scannedRadius, 1.0E-9);
    }

    @Test
    void diagnosticsCarryRequestCorrelation() throws Exception {
        List<String> correlations = new ArrayList<>();
        PickupController controller = new PickupController(
                new FakeBody(), fixedClock(1_000L), (correlationId, status) -> correlations.add(correlationId));
        controller.start(new PickupSpec(null, 2.0), "corr-pickup-start");
        controller.cancel("stop_requested", "corr-pickup-stop");
        assertEquals(List.of("corr-pickup-start", "corr-pickup-stop"), correlations);
    }

    @Test
    void autoPickupDisappearanceFinishesDone() throws Exception {
        long[] now = {5_000L};
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.drops.add(DROP_B);
        PickupController controller = new PickupController(body, () -> now[0]);

        PickupStatus started = controller.start(new PickupSpec(null, 1.5));
        assertEquals(PickupStatus.PICKING, started.state());
        assertNull(started.filter());
        assertEquals(1.5, started.radius(), 1.0E-9);
        assertEquals(2, started.remaining());
        assertEquals(0, started.collected());
        assertTrue(controller.isActive());

        controller.onClientTick();
        assertEquals(PickupStatus.PICKING, controller.status().state());
        assertEquals(2, controller.status().remaining());
        assertEquals(0, controller.status().collected());

        // The first item was auto-picked up: it no longer exists.
        body.drops.remove(DROP_A);
        controller.onClientTick();
        assertEquals(PickupStatus.PICKING, controller.status().state());
        assertEquals(1, controller.status().remaining());
        assertEquals(1, controller.status().collected());

        body.drops.remove(DROP_B);
        controller.onClientTick();
        PickupStatus done = controller.status();
        assertEquals(PickupStatus.DONE, done.state());
        assertEquals(0, done.remaining());
        assertEquals(2, done.collected());
        assertNull(done.error());
        assertNull(done.stopReason());
        assertFalse(controller.isActive());

        controller.onClientTick();
        assertEquals(PickupStatus.DONE, controller.status().state());
        assertEquals(2, controller.status().collected());
    }

    @Test
    void timeoutEndsAsPartialDone() throws Exception {
        long[] now = {10_000L};
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        PickupController controller = new PickupController(body, () -> now[0]);
        controller.start(new PickupSpec(null, 1.5));

        now[0] += PickupController.TIMEOUT_MS - 1;
        controller.onClientTick();
        assertEquals(PickupStatus.PICKING, controller.status().state());
        assertEquals(1, controller.status().remaining());

        now[0] += 1;
        controller.onClientTick();
        PickupStatus partial = controller.status();
        assertEquals(PickupStatus.DONE, partial.state());
        assertEquals("pickup_timeout", partial.stopReason());
        assertNull(partial.error());
        assertEquals(1, partial.remaining());
        assertEquals(0, partial.collected());
        assertFalse(controller.isActive());
    }

    @Test
    void outOfRangeDropEndsAsPartialDoneWithoutChasing() throws Exception {
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.outOfRange.add(DROP_A);
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        controller.start(new PickupSpec("minecraft:oak_log", 6.0));

        controller.onClientTick();

        PickupStatus partial = controller.status();
        assertEquals(PickupStatus.DONE, partial.state());
        assertEquals("out_of_range", partial.stopReason());
        assertNull(partial.error());
        assertEquals(1, partial.remaining());
        assertEquals(0, partial.collected());
        assertFalse(controller.isActive());
        // A drop that is still out of range is never waited on or chased.
        assertTrue(body.pickupRangeCalls > 0);
    }

    @Test
    void cancelStopsAndKeepsObservedCounts() throws Exception {
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        body.drops.add(DROP_B);
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        controller.start(new PickupSpec(null, 1.5));
        body.drops.remove(DROP_A);
        controller.onClientTick();
        assertEquals(1, controller.status().remaining());
        assertEquals(1, controller.status().collected());

        controller.cancel("stop_requested");

        PickupStatus cancelled = controller.status();
        assertEquals(PickupStatus.CANCELLED, cancelled.state());
        assertNull(cancelled.error());
        assertEquals("stop_requested", cancelled.stopReason());
        assertEquals(1, cancelled.remaining());
        assertEquals(1, cancelled.collected());
        assertFalse(controller.isActive());

        controller.onClientTick();
        assertEquals(PickupStatus.CANCELLED, controller.status().state());
    }

    @Test
    void stopIsTerminalEvenWhenNothingWasActive() {
        FakeBody body = new FakeBody();
        PickupController controller = new PickupController(body, fixedClock(0L));

        controller.cancel("stop_requested");

        PickupStatus stopped = controller.status();
        assertEquals(PickupStatus.CANCELLED, stopped.state());
        assertNull(stopped.filter());
        assertEquals(PickupSpec.DEFAULT_RADIUS, stopped.radius(), 1.0E-9);
        assertEquals(0, stopped.remaining());
        assertEquals(0, stopped.collected());
        assertNull(stopped.error());
        assertEquals("stop_requested", stopped.stopReason());
        assertFalse(controller.isActive());
    }

    @Test
    void busyRejectsSecondStart() throws Exception {
        FakeBody body = new FakeBody();
        body.drops.add(DROP_A);
        PickupController controller = new PickupController(body, fixedClock(1_000L));
        controller.start(new PickupSpec(null, 1.5));

        ClientException busy = assertThrows(
                ClientException.class, () -> controller.start(new PickupSpec("minecraft:oak_log", 2.0)));

        assertEquals(409, busy.httpStatus());
        assertEquals("pickup_busy", busy.code());
        assertEquals(PickupStatus.PICKING, controller.status().state());
        assertTrue(controller.isActive());
        assertEquals(1, body.scanCalls);
    }

    @Test
    void playerNotReadyAndCancellationAreRejectedBeforePickup() {
        FakeBody notReady = new FakeBody();
        notReady.playerFailure = new ClientException(409, "player_not_ready", "Connect first");
        PickupController noPlayer = new PickupController(notReady, fixedClock(0L));
        ClientException notReadyError = assertThrows(
                ClientException.class, () -> noPlayer.start(new PickupSpec(null, 1.5)));
        assertEquals(409, notReadyError.httpStatus());
        assertEquals("player_not_ready", notReadyError.code());
        assertEquals(PickupStatus.FAILED, noPlayer.status().state());
        assertEquals("player_not_ready", noPlayer.status().error());
        assertEquals("player_not_ready", noPlayer.status().stopReason());
        assertFalse(noPlayer.isActive());
        assertEquals(0, notReady.scanCalls);

        FakeBody nullPlayer = new FakeBody();
        nullPlayer.player = null;
        PickupController missing = new PickupController(nullPlayer, fixedClock(0L));
        ClientException missingError = assertThrows(
                ClientException.class, () -> missing.start(new PickupSpec(null, 1.5)));
        assertEquals(409, missingError.httpStatus());
        assertEquals("player_not_ready", missingError.code());
        assertEquals(0, nullPlayer.scanCalls);

        FakeBody screenOpen = new FakeBody();
        screenOpen.cancellation = "screen_open";
        PickupController blocked = new PickupController(screenOpen, fixedClock(0L));
        ClientException screenError = assertThrows(
                ClientException.class, () -> blocked.start(new PickupSpec(null, 1.5)));
        assertEquals(409, screenError.httpStatus());
        assertEquals("player_not_ready", screenError.code());
        assertEquals(PickupStatus.FAILED, blocked.status().state());
        assertEquals(0, screenOpen.scanCalls);
    }

    @Test
    void scanFailureLandsInStatusAndKeepsTypedCode() {
        FakeBody body = new FakeBody();
        body.scanFailure = new ClientException(409, "chunk_unloaded", "No level");
        PickupController controller = new PickupController(body, fixedClock(0L));

        ClientException failure = assertThrows(
                ClientException.class, () -> controller.start(new PickupSpec(null, 1.5)));

        assertEquals(409, failure.httpStatus());
        assertEquals("chunk_unloaded", failure.code());
        assertEquals(PickupStatus.FAILED, controller.status().state());
        assertEquals("chunk_unloaded", controller.status().error());
        assertFalse(controller.isActive());
    }

    @Test
    void invalidFilterAndRadiusAreRejected() {
        FakeBody body = new FakeBody();
        PickupController controller = new PickupController(body, fixedClock(0L));

        for (String filter : List.of("stone", "Minecraft:Oak_Log", "", " ", "minecraft:", "a".repeat(129) + ":b")) {
            ClientException invalid = assertThrows(
                    ClientException.class, () -> controller.start(new PickupSpec(filter, 1.5)));
            assertEquals(400, invalid.httpStatus(), filter);
            assertEquals("invalid_filter", invalid.code(), filter);
            assertEquals(PickupStatus.IDLE, controller.status().state());
        }
        for (double radius : new double[] {0.99, 6.01, Double.NaN, Double.POSITIVE_INFINITY}) {
            ClientException invalid = assertThrows(
                    ClientException.class, () -> controller.start(new PickupSpec(null, radius)));
            assertEquals(400, invalid.httpStatus());
            assertEquals("invalid_radius", invalid.code());
        }
        ClientException missing = assertThrows(ClientException.class, () -> controller.start(null));
        assertEquals(400, missing.httpStatus());
        assertEquals("invalid_fields", missing.code());
        assertFalse(controller.isActive());
        assertEquals(0, body.scanCalls);
    }

    @Test
    void validFilterAndRadiusBoundariesAreAccepted() throws Exception {
        FakeBody body = new FakeBody();
        PickupController controller = new PickupController(body, fixedClock(0L));

        PickupStatus min = controller.start(new PickupSpec(null, PickupSpec.MIN_RADIUS));
        assertEquals(PickupStatus.DONE, min.state());
        assertEquals(PickupSpec.MIN_RADIUS, body.scannedRadius, 1.0E-9);

        PickupStatus max = controller.start(new PickupSpec("minecraft:oak_log", PickupSpec.MAX_RADIUS));
        assertEquals(PickupStatus.DONE, max.state());
        assertEquals("minecraft:oak_log", body.scannedFilter);
        assertEquals(PickupSpec.MAX_RADIUS, body.scannedRadius, 1.0E-9);
    }

    @Test
    void tickCancellationAndHazardAreTerminal() throws Exception {
        FakeBody cancellationBody = new FakeBody();
        cancellationBody.drops.add(DROP_A);
        PickupController cancellationController =
                new PickupController(cancellationBody, fixedClock(1_000L));
        cancellationController.start(new PickupSpec(null, 1.5));
        cancellationBody.cancellation = "owner_input";
        cancellationController.onClientTick();
        assertEquals(PickupStatus.CANCELLED, cancellationController.status().state());
        assertEquals("owner_input", cancellationController.status().stopReason());
        assertNull(cancellationController.status().error());
        assertFalse(cancellationController.isActive());

        FakeBody hazardBody = new FakeBody();
        hazardBody.drops.add(DROP_A);
        PickupController hazardController = new PickupController(hazardBody, fixedClock(1_000L));
        hazardController.start(new PickupSpec(null, 1.5));
        hazardBody.hazard = "damaged";
        hazardController.onClientTick();
        assertEquals(PickupStatus.FAILED, hazardController.status().state());
        assertEquals("damaged", hazardController.status().error());
        assertEquals("damaged", hazardController.status().stopReason());
        assertFalse(hazardController.isActive());
    }

    @Test
    void idleStatusHasContractDefaults() {
        PickupController controller = new PickupController(new FakeBody(), fixedClock(0L));

        PickupStatus idle = controller.status();

        assertEquals(PickupStatus.IDLE, idle.state());
        assertNull(idle.filter());
        assertEquals(PickupSpec.DEFAULT_RADIUS, idle.radius(), 1.0E-9);
        assertEquals(0, idle.remaining());
        assertEquals(0, idle.collected());
        assertNull(idle.error());
        assertNull(idle.stopReason());
    }

    private static LongSupplier fixedClock(long now) {
        return () -> now;
    }

    private static final class FakeBody implements PickupBody {
        private NavPlayerState player = new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        private ClientException playerFailure;
        private String cancellation;
        private String hazard;
        private final Set<UUID> drops = new LinkedHashSet<>();
        private final Set<UUID> outOfRange = new HashSet<>();
        private ClientException scanFailure;
        private String scannedFilter;
        private double scannedRadius;
        private int scanCalls;
        private int pickupRangeCalls;

        @Override
        public NavPlayerState playerState() throws ClientException {
            if (playerFailure != null) {
                throw playerFailure;
            }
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
        public List<UUID> scanDropsNear(String filter, double radius) throws ClientException {
            scanCalls++;
            scannedFilter = filter;
            scannedRadius = radius;
            if (scanFailure != null) {
                throw scanFailure;
            }
            return new ArrayList<>(drops);
        }

        @Override
        public boolean dropExists(UUID uuid) {
            return drops.contains(uuid);
        }

        @Override
        public boolean dropInPickupRange(UUID uuid) {
            pickupRangeCalls++;
            return !outOfRange.contains(uuid);
        }
    }
}
