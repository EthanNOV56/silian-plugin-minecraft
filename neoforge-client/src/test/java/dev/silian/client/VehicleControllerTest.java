package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class VehicleControllerTest {
    private final AtomicLong now = new AtomicLong(10_000L);
    private final List<VehicleStatus> published = new ArrayList<>();

    @Test
    void mountBoatSendsInteractionThenConfirmsOnClientTick() throws Exception {
        FakeBody body = new FakeBody();
        VehicleFact boat = VehicleFixtures.boat(5).build();
        body.targets.put(5, boat);
        body.mountedResult = VehicleFixtures.seated(boat, 0, true, null);
        VehicleController controller = controller(body);

        VehicleStatus mounting = controller.startMount(5, "minecraft:boat", 8.0, "corr");
        assertEquals(VehicleStatus.MOUNTING, mounting.state());
        assertEquals(VehicleStatus.ACTION_MOUNT, mounting.action());
        assertEquals(5, mounting.entityId());
        assertEquals("minecraft:boat", mounting.type());
        assertFalse(mounting.mounted());
        assertEquals(1, body.mountCalls);
        assertEquals(boat, body.mountedTarget);

        controller.onClientTick();
        VehicleStatus mounted = controller.status();
        assertEquals(VehicleStatus.MOUNTED, mounted.state());
        assertTrue(mounted.mounted());
        assertEquals(0, mounted.seat());
        assertNull(mounted.reason());
        assertNull(mounted.error());
        assertFalse(controller.isDismounting());
    }

    @Test
    void mountMinecartSucceedsButSteeringReportsRails() throws Exception {
        FakeBody body = new FakeBody();
        VehicleFact cart = VehicleFixtures.minecart(6).build();
        body.targets.put(6, cart);
        body.mountedResult = VehicleFixtures.seated(
                cart, 0, false, VehicleFact.CONTROL_REASON_RAILS);
        VehicleController controller = controller(body);

        controller.startMount(6, null, 8.0, null);
        controller.onClientTick();
        assertEquals(VehicleStatus.MOUNTED, controller.status().state());

        ClientException control = assertThrows(
                ClientException.class,
                () -> controller.startControl(
                        new VehicleControlSpec(true, false, false, false, false, 500), null));
        assertEquals(409, control.httpStatus());
        assertEquals(VehicleController.REASON_NOT_CONTROLLABLE, control.code());
        assertTrue(control.getMessage().contains("rails"));
    }

    @Test
    void mountSaddledHorseEnablesControl() throws Exception {
        FakeBody body = new FakeBody();
        VehicleFact horse = VehicleFixtures.horse(8).build();
        body.targets.put(8, horse);
        body.mountedResult = VehicleFixtures.seated(horse, 0, true, null);
        VehicleController controller = controller(body);

        controller.startMount(8, "minecraft:horse", 8.0, null);
        controller.onClientTick();
        VehicleStatus control =
                controller.startControl(new VehicleControlSpec(true, false, false, false, true, 300), null);
        assertEquals(VehicleStatus.MOUNTED, control.state());
        assertTrue(control.controls().active());
        assertTrue(control.controls().forward());
        assertTrue(control.controls().jump());
        VehicleInputPlan plan = controller.inputPlan();
        assertNotNull(plan);
        assertTrue(plan.forward());
        assertTrue(plan.jump());
        assertEquals(1.0F, plan.forwardImpulse());
        assertEquals(0.0F, plan.leftImpulse());
    }

    @Test
    void mountingTheCurrentVehicleIsIdempotent() throws Exception {
        FakeBody body = new FakeBody();
        body.current = VehicleFixtures.seated(VehicleFixtures.boat(5).build(), 0, true, null);
        VehicleController controller = controller(body);

        VehicleStatus status = controller.startMount(5, null, 8.0, null);
        assertEquals(VehicleStatus.MOUNTED, status.state());
        assertTrue(status.mounted());
        assertEquals(0, body.mountCalls);
    }

    @Test
    void mountingAnotherVehicleWhileRidingFailsClosed() {
        FakeBody body = new FakeBody();
        body.current = VehicleFixtures.seated(VehicleFixtures.boat(5).build(), 0, true, null);
        body.targets.put(6, VehicleFixtures.boat(6).build());
        VehicleController controller = controller(body);

        ClientException error = assertThrows(
                ClientException.class, () -> controller.startMount(6, null, 8.0, null));
        assertEquals(409, error.httpStatus());
        assertEquals(VehicleController.REASON_ALREADY_MOUNTED, error.code());
        assertEquals(0, body.mountCalls);
    }

    @Test
    void unknownTargetOutOfReachAndUnsupportedTargetFailClosed() {
        FakeBody body = new FakeBody();
        VehicleController controller = controller(body);

        ClientException missing = assertThrows(
                ClientException.class, () -> controller.startMount(77, null, 8.0, null));
        assertEquals(VehicleController.REASON_NO_VEHICLE, missing.code());

        body.targets.put(7, VehicleFixtures.boat(7).inReach(false).build());
        ClientException reach = assertThrows(
                ClientException.class, () -> controller.startMount(7, null, 8.0, null));
        assertEquals(VehicleController.REASON_OUT_OF_REACH, reach.code());

        body.targets.put(8, VehicleFixtures.chestMinecart(8).build());
        ClientException notRideable = assertThrows(
                ClientException.class, () -> controller.startMount(8, null, 8.0, null));
        assertEquals(VehicleController.REASON_NOT_RIDEABLE, notRideable.code());

        body.targets.put(9, VehicleFixtures.boat(9).type("minecraft:cow").supported(false).build());
        ClientException expectedType = assertThrows(
                ClientException.class, () -> controller.startMount(9, "minecraft:boat", 8.0, null));
        assertEquals(VehicleController.REASON_NO_VEHICLE, expectedType.code());
        assertEquals(0, body.mountCalls);
    }

    @Test
    void occupiedSeatIsRejectedButAFreeSecondBoatSeatIsAllowed() throws Exception {
        FakeBody body = new FakeBody();
        body.targets.put(6, VehicleFixtures.minecart(6).passengers(1).build());
        VehicleController controller = controller(body);
        ClientException occupied = assertThrows(
                ClientException.class, () -> controller.startMount(6, null, 8.0, null));
        assertEquals(VehicleController.REASON_OCCUPIED, occupied.code());
        assertEquals(0, body.mountCalls);

        FakeBody boatBody = new FakeBody();
        boatBody.targets.put(5, VehicleFixtures.boat(5).passengers(1).build());
        VehicleController boatController = controller(boatBody);
        // A two-seat boat with one passenger still has a free seat.
        VehicleStatus mounting = boatController.startMount(5, null, 8.0, null);
        assertEquals(VehicleStatus.MOUNTING, mounting.state());
        assertEquals(1, boatBody.mountCalls);
    }

    @Test
    void blockedClientStatesAndUnreadyPlayerFailClosed() {
        for (String reason : List.of(
                VehicleController.REASON_SCREEN_OPEN,
                VehicleController.REASON_DISCONNECTED,
                "dead",
                "spectator",
                "paused")) {
            FakeBody body = new FakeBody();
            body.cancellation = reason;
            body.targets.put(5, VehicleFixtures.boat(5).build());
            VehicleController controller = controller(body);
            ClientException error = assertThrows(
                    ClientException.class, () -> controller.startMount(5, null, 8.0, null));
            assertEquals(409, error.httpStatus());
            assertEquals(reason, error.code());
            assertEquals(0, body.mountCalls);
        }

        FakeBody unready = new FakeBody();
        unready.ready = false;
        unready.targets.put(5, VehicleFixtures.boat(5).build());
        ClientException error = assertThrows(
                ClientException.class, () -> controller(unready).startMount(5, null, 8.0, null));
        assertEquals(VehicleController.REASON_PLAYER_NOT_READY, error.code());
    }

    @Test
    void mountTimeoutAndVanishedTargetFailClosed() throws Exception {
        FakeBody body = new FakeBody();
        VehicleFact boat = VehicleFixtures.boat(5).build();
        body.targets.put(5, boat);
        VehicleController controller = controller(body);
        controller.startMount(5, null, 8.0, null);
        for (int i = 0; i < VehicleController.MOUNT_TIMEOUT_TICKS; i++) {
            controller.onClientTick();
        }
        VehicleStatus failed = controller.status();
        assertEquals(VehicleStatus.FAILED, failed.state());
        assertEquals(VehicleController.REASON_SERVER_REJECTED, failed.reason());
        assertFalse(failed.mounted());
        assertTrue(body.clearInputCalls > 0);

        FakeBody vanished = new FakeBody();
        vanished.targets.put(5, boat);
        VehicleController vanishedController = controller(vanished);
        vanishedController.startMount(5, null, 8.0, null);
        vanished.targets.clear();
        vanishedController.onClientTick();
        assertEquals(VehicleStatus.FAILED, vanishedController.status().state());
        assertEquals(VehicleController.REASON_NO_VEHICLE, vanishedController.status().reason());
    }

    @Test
    void attachToADifferentVehicleIsAServerRejection() throws Exception {
        FakeBody body = new FakeBody();
        body.targets.put(5, VehicleFixtures.boat(5).build());
        VehicleController controller = controller(body);
        controller.startMount(5, null, 8.0, null);
        body.current = VehicleFixtures.seated(VehicleFixtures.boat(6).build(), 0, true, null);
        controller.onClientTick();
        assertEquals(VehicleStatus.FAILED, controller.status().state());
        assertEquals(VehicleController.REASON_SERVER_REJECTED, controller.status().reason());
    }

    @Test
    void mountAndDismountAreSingleFlight() throws Exception {
        FakeBody body = new FakeBody();
        VehicleFact boat = VehicleFixtures.boat(5).build();
        body.targets.put(5, boat);
        body.mountedResult = VehicleFixtures.seated(boat, 0, true, null);
        VehicleController controller = controller(body);
        controller.startMount(5, null, 8.0, null);

        ClientException dismount = assertThrows(
                ClientException.class, () -> controller.startDismount(null));
        assertEquals(VehicleController.REASON_VEHICLE_BUSY, dismount.code());
        ClientException control = assertThrows(
                ClientException.class,
                () -> controller.startControl(
                        new VehicleControlSpec(true, false, false, false, false, 500), null));
        assertEquals(VehicleController.REASON_VEHICLE_BUSY, control.code());
        ClientException mount = assertThrows(
                ClientException.class, () -> controller.startMount(5, null, 8.0, null));
        assertEquals(VehicleController.REASON_VEHICLE_BUSY, mount.code());
        assertEquals(1, body.mountCalls);
    }

    @Test
    void dismountUsesTheSneakPlanAndCompletesOnThePassengerFact() throws Exception {
        FakeBody body = new FakeBody();
        body.current = VehicleFixtures.seated(VehicleFixtures.boat(5).build(), 0, true, null);
        VehicleController controller = controller(body);

        VehicleStatus dismounting = controller.startDismount(null);
        assertEquals(VehicleStatus.DISMOUNTING, dismounting.state());
        assertEquals(VehicleStatus.ACTION_DISMOUNT, dismounting.action());
        assertTrue(dismounting.mounted());
        assertTrue(controller.isDismounting());
        VehicleInputPlan plan = controller.inputPlan();
        assertNotNull(plan);
        assertTrue(plan.sneak());
        assertFalse(plan.forward());
        assertEquals(0.0F, plan.forwardImpulse());
        assertTrue(body.clearInputCalls > 0);

        body.current = null;
        controller.onClientTick();
        VehicleStatus done = controller.status();
        assertEquals(VehicleStatus.IDLE, done.state());
        assertEquals(VehicleStatus.ACTION_DISMOUNT, done.action());
        assertFalse(done.mounted());
        assertNull(done.entityId());
        assertFalse(controller.isDismounting());
        assertNull(controller.inputPlan());
    }

    @Test
    void dismountWorksForBoatMinecartAndHorse() throws Exception {
        for (VehicleFact current : List.of(
                VehicleFixtures.seated(VehicleFixtures.boat(5).build(), 0, true, null),
                VehicleFixtures.seated(
                        VehicleFixtures.minecart(6).build(), 0, false, VehicleFact.CONTROL_REASON_RAILS),
                VehicleFixtures.seated(VehicleFixtures.horse(8).build(), 0, true, null))) {
            FakeBody body = new FakeBody();
            body.current = current;
            VehicleController controller = controller(body);
            controller.startDismount(null);
            assertTrue(controller.isDismounting(), current.type());
            body.current = null;
            controller.onClientTick();
            assertEquals(VehicleStatus.IDLE, controller.status().state(), current.type());
            assertFalse(controller.status().mounted(), current.type());
        }
    }

    @Test
    void dismountWithoutAVehicleFailsClosed() {
        FakeBody body = new FakeBody();
        VehicleController controller = controller(body);
        ClientException error = assertThrows(
                ClientException.class, () -> controller.startDismount(null));
        assertEquals(409, error.httpStatus());
        assertEquals(VehicleController.REASON_NO_VEHICLE, error.code());
    }

    @Test
    void dismountTimeoutFailsClosed() throws Exception {
        FakeBody body = new FakeBody();
        body.current = VehicleFixtures.seated(VehicleFixtures.boat(5).build(), 0, true, null);
        VehicleController controller = controller(body);
        controller.startDismount(null);
        for (int i = 0; i < VehicleController.DISMOUNT_TIMEOUT_TICKS; i++) {
            controller.onClientTick();
        }
        VehicleStatus failed = controller.status();
        assertEquals(VehicleStatus.FAILED, failed.state());
        assertEquals(VehicleController.REASON_SERVER_REJECTED, failed.reason());
        assertTrue(failed.mounted(), "the server never detached the player");
    }

    @Test
    void controlHoldsInputForTheBoundedWindowThenStops() throws Exception {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        VehicleStatus started = controller.startControl(
                new VehicleControlSpec(true, false, false, true, true, 500), null);
        assertEquals(VehicleStatus.MOUNTED, started.state());
        assertEquals(VehicleStatus.ACTION_CONTROL, started.action());
        assertTrue(started.controls().active());
        assertTrue(started.controls().forward());
        assertTrue(started.controls().right());
        assertTrue(started.controls().jump());
        assertEquals(500, started.controls().remainingMs());

        now.addAndGet(100L);
        VehicleInputPlan plan = controller.inputPlan();
        assertNotNull(plan);
        assertTrue(plan.forward());
        assertTrue(plan.right());
        assertFalse(plan.left());
        assertTrue(plan.jump());
        assertEquals(1.0F, plan.forwardImpulse());
        assertEquals(-1.0F, plan.leftImpulse());
        assertEquals(400, plan.remainingMs());

        now.addAndGet(500L);
        assertNull(controller.inputPlan(), "remaining<=0 must stop writing input before the next tick");
        controller.onClientTick();
        VehicleStatus expired = controller.status();
        assertFalse(expired.controls().active());
        assertNull(controller.activeControls());
        // Expiry releases steering but must not clear input.jumping: the next
        // vanilla input tick turns the still-set jump flag into the release
        // edge that fires the horse jump.
        assertTrue(body.releaseControlsCalls >= 1);
        assertEquals(0, body.clearInputCalls);
    }

    @Test
    void jumpIsABoundedPulseAndSteeringSurvivesTheRelease() throws Exception {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        controller.startControl(
                new VehicleControlSpec(true, false, false, false, true, 2000), null);
        for (int tick = 0; tick < VehicleController.JUMP_HOLD_TICKS; tick++) {
            VehicleInputPlan plan = controller.inputPlan();
            assertNotNull(plan);
            assertTrue(plan.jump(), "jump is held during pulse tick " + tick);
            controller.onClientTick();
            now.addAndGet(50L);
        }
        VehicleInputPlan released = controller.inputPlan();
        assertNotNull(released);
        assertTrue(released.forward(), "steering continues after the jump pulse");
        assertFalse(released.jump(), "the release edge must be left to the vanilla input tick");
        assertNotNull(controller.activeControls());
        assertFalse(controller.activeControls().jump(), "reported latch matches the real input");
        assertEquals(0, body.releaseControlsCalls);
        assertEquals(0, body.clearInputCalls);
    }

    @Test
    void stopReleasesTheControlLatchWithoutDismounting() throws Exception {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        controller.startControl(new VehicleControlSpec(false, true, false, false, false, 1000), null);
        assertNotNull(controller.activeControls());

        VehicleStatus stopped = controller.stop(null);
        assertEquals(VehicleStatus.ACTION_STOP, stopped.action());
        assertFalse(stopped.controls().active());
        assertEquals(VehicleStatus.MOUNTED, stopped.state());
        assertTrue(stopped.mounted());
        assertNull(controller.inputPlan());
        assertTrue(body.clearInputCalls >= 1);
    }

    @Test
    void controlRequiresMountedAndControllableVehicle() throws Exception {
        FakeBody none = new FakeBody();
        ClientException noVehicle = assertThrows(
                ClientException.class,
                () -> controller(none).startControl(
                        new VehicleControlSpec(true, false, false, false, false, 500), null));
        assertEquals(VehicleController.REASON_NO_VEHICLE, noVehicle.code());

        FakeBody cart = new FakeBody();
        cart.current = VehicleFixtures.seated(
                VehicleFixtures.minecart(6).build(), 0, false, VehicleFact.CONTROL_REASON_RAILS);
        ClientException notControllable = assertThrows(
                ClientException.class,
                () -> controller(cart).startControl(
                        new VehicleControlSpec(true, false, false, false, false, 500), null));
        assertEquals(VehicleController.REASON_NOT_CONTROLLABLE, notControllable.code());
    }

    @Test
    void controlSpecBoundsAreEnforced() throws Exception {
        VehicleController controller = controller(mountedBoat());
        ClientException none = assertThrows(
                ClientException.class,
                () -> controller.startControl(
                        new VehicleControlSpec(false, false, false, false, false, 500), null));
        assertEquals(400, none.httpStatus());
        assertEquals("invalid_control", none.code());

        ClientException tooShort = assertThrows(
                ClientException.class,
                () -> controller.startControl(
                        new VehicleControlSpec(true, false, false, false, false, 99), null));
        assertEquals(400, tooShort.httpStatus());
        assertEquals("invalid_duration_ms", tooShort.code());

        ClientException tooLong = assertThrows(
                ClientException.class,
                () -> controller.startControl(
                        new VehicleControlSpec(true, false, false, false, false, 5001), null));
        assertEquals("invalid_duration_ms", tooLong.code());
    }

    @Test
    void controlDuringDismountingIsBusy() throws Exception {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        controller.startDismount(null);
        ClientException busy = assertThrows(
                ClientException.class,
                () -> controller.startControl(
                        new VehicleControlSpec(true, false, false, false, false, 500), null));
        assertEquals(VehicleController.REASON_VEHICLE_BUSY, busy.code());
    }

    @Test
    void losingControlFactsClearsTheLatch() throws Exception {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        controller.startControl(new VehicleControlSpec(true, false, false, false, false, 1000), null);
        body.current = VehicleFixtures.seated(
                VehicleFixtures.horse(8).build(), 0, false, VehicleFact.CONTROL_REASON_NOT_SADDLED);
        controller.onClientTick();
        VehicleStatus status = controller.status();
        assertFalse(status.controls().active());
        assertEquals(VehicleController.REASON_NOT_CONTROLLABLE, status.reason());
        assertTrue(status.error().contains("not_saddled"));
        assertTrue(body.clearInputCalls >= 1);
    }

    @Test
    void losingTheVehicleClearsTheLatchAndReturnsToIdle() throws Exception {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        controller.startControl(new VehicleControlSpec(true, false, false, false, false, 1000), null);
        body.current = null;
        controller.onClientTick();
        VehicleStatus status = controller.status();
        assertEquals(VehicleStatus.IDLE, status.state());
        assertFalse(status.mounted());
        assertFalse(status.controls().active());
    }

    @Test
    void externallyMountedVehicleCanBeControlledWithoutTheE6MountCall() throws Exception {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        VehicleStatus started = controller.startControl(
                new VehicleControlSpec(true, false, false, false, false, 500), null);
        assertEquals(VehicleStatus.MOUNTED, started.state());
        assertTrue(started.mounted());
        assertEquals(0, body.mountCalls);
    }

    @Test
    void cancelAndDisconnectCollapseToTheLiveMountedFact() throws Exception {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        controller.startControl(new VehicleControlSpec(true, false, false, false, false, 1000), null);
        VehicleStatus cancelled = controller.cancel("stop_requested");
        assertEquals(VehicleStatus.MOUNTED, cancelled.state());
        assertTrue(cancelled.mounted());
        assertFalse(cancelled.controls().active());
        assertEquals(VehicleStatus.ACTION_STOP, cancelled.action());
        assertNull(cancelled.reason());

        controller.disconnect();
        VehicleStatus disconnected = controller.status();
        assertEquals(VehicleStatus.IDLE, disconnected.state());
        assertFalse(disconnected.mounted());
        assertNull(disconnected.entityId());
        assertEquals(VehicleStatus.ACTION_NONE, disconnected.action());
        assertFalse(disconnected.controls().active());
    }

    @Test
    void idleTickAdoptsAnExternallyMountedVehicleForStatus() {
        FakeBody body = mountedBoat();
        VehicleController controller = controller(body);
        controller.onClientTick();
        VehicleStatus status = controller.status();
        assertEquals(VehicleStatus.MOUNTED, status.state());
        assertTrue(status.mounted());
        assertEquals(5, status.entityId());
        assertEquals("minecraft:boat", status.type());
    }

    @Test
    void publishedStatusesRecordFailuresAndMountTransitions() throws Exception {
        FakeBody body = new FakeBody();
        body.targets.put(5, VehicleFixtures.boat(5).build());
        body.mountedResult = VehicleFixtures.seated(
                VehicleFixtures.boat(5).build(), 0, true, null);
        VehicleController controller = controller(body);
        controller.startMount(5, null, 8.0, null);
        controller.onClientTick();
        assertEquals(
                List.of(VehicleStatus.MOUNTING, VehicleStatus.MOUNTED),
                published.stream().map(VehicleStatus::state).toList());

        FakeBody occupied = new FakeBody();
        occupied.targets.put(6, VehicleFixtures.minecart(6).passengers(1).build());
        assertThrows(
                ClientException.class,
                () -> controller(occupied).startMount(6, null, 8.0, null));
    }

    private VehicleController controller(FakeBody body) {
        return new VehicleController(body, now::get, published::add);
    }

    private FakeBody mountedBoat() {
        FakeBody body = new FakeBody();
        body.current = VehicleFixtures.seated(VehicleFixtures.boat(5).build(), 0, true, null);
        return body;
    }

    private static final class FakeBody implements VehicleBody {
        private boolean ready = true;
        private String cancellation;
        private VehicleFact current;
        private VehicleFact mountedResult;
        private final Map<Integer, VehicleFact> targets = new HashMap<>();
        private int mountCalls;
        private VehicleFact mountedTarget;
        private int clearInputCalls;
        private int releaseControlsCalls;

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public boolean playerReady() {
            return ready;
        }

        @Override
        public boolean mounted() {
            return current != null;
        }

        @Override
        public VehicleFact currentVehicle() {
            return current;
        }

        @Override
        public VehicleFact target(int entityId, double radius) {
            return targets.get(entityId);
        }

        @Override
        public VehicleScan scan(double radius, int maxCandidates) {
            return VehicleScan.empty();
        }

        @Override
        public void mount(VehicleFact target) {
            mountCalls++;
            mountedTarget = target;
            if (mountedResult != null) {
                current = mountedResult;
            }
        }

        @Override
        public void releaseControls() {
            releaseControlsCalls++;
        }

        @Override
        public void clearInput() {
            clearInputCalls++;
        }
    }
}
