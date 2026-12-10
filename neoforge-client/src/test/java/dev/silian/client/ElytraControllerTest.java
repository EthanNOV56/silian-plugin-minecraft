package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class ElytraControllerTest {
    private final AtomicLong now = new AtomicLong(10_000L);
    private final List<ElytraStatus> published = new ArrayList<>();

    @Test
    void equipSendsOneClickPerTickThenConfirmsTheChestSlot() throws Exception {
        FakeInventory inventory = new FakeInventory(
                snapshot(List.of(ElytraFixtures.elytraSlot(10, 300))));
        ElytraController controller = controller(new ElytraFixtures.FakeBody(), inventory);
        ElytraStatus started = controller.equip("corr");
        assertEquals(ElytraStatus.EQUIPPING, started.state());
        assertEquals(ElytraStatus.ACTION_EQUIP, started.action());
        assertTrue(controller.isActive());
        assertTrue(controller.busy());
        assertEquals(0, inventory.clicks.size());

        controller.onClientTick();
        assertEquals(List.of(10), inventory.clicks);
        controller.onClientTick();
        assertEquals(List.of(10, 6), inventory.clicks);
        controller.onClientTick();
        assertEquals(ElytraStatus.EQUIPPING, controller.status().state());

        inventory.update(snapshot(List.of(), List.of(ElytraFixtures.elytraSlot(38, 300))));
        controller.onClientTick();
        ElytraStatus done = controller.status();
        assertEquals(ElytraStatus.IDLE, done.state());
        assertEquals(ElytraStatus.ACTION_EQUIP, done.action());
        assertTrue(done.equipped());
        assertNull(done.reason());
        assertFalse(controller.isActive());
        assertFalse(controller.busy());
        assertEquals(
                List.of(ElytraStatus.EQUIPPING, ElytraStatus.IDLE),
                published.stream().map(ElytraStatus::state).toList());
    }

    @Test
    void occupiedChestSendsThreeClicks() throws Exception {
        FakeInventory inventory = new FakeInventory(new InventorySnapshot(
                0,
                List.of(ElytraFixtures.elytraSlot(10, 300)),
                List.of(),
                List.of(ElytraFixtures.inventorySlot(
                        38, "minecraft:diamond_chestplate", 1, 528, 10))));
        ElytraController controller = controller(new ElytraFixtures.FakeBody(), inventory);
        controller.equip(null);
        controller.onClientTick();
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(List.of(10, 6, 10), inventory.clicks);
    }

    @Test
    void alreadyEquippedReturnsImmediatelyWithoutClicks() throws Exception {
        FakeInventory inventory = new FakeInventory(snapshot(
                List.of(), List.of(ElytraFixtures.elytraSlot(38, 300))));
        ElytraController controller = controller(new ElytraFixtures.FakeBody(), inventory);
        ElytraStatus status = controller.equip(null);
        assertEquals(ElytraStatus.IDLE, status.state());
        assertEquals(ElytraStatus.ACTION_EQUIP, status.action());
        assertTrue(status.equipped());
        assertTrue(inventory.clicks.isEmpty());
        assertFalse(controller.isActive());
    }

    @Test
    void missingElytraFailsClosedWithoutStateChange() {
        FakeInventory inventory = new FakeInventory(snapshot(List.of()));
        ElytraController controller = controller(new ElytraFixtures.FakeBody(), inventory);
        ClientException failure = assertThrows(ClientException.class, () -> controller.equip(null));
        assertEquals(409, failure.httpStatus());
        assertEquals(ElytraPolicy.NO_ELYTRA, failure.code());
        assertEquals(ElytraStatus.IDLE, controller.status().state());
        assertFalse(controller.isActive());
    }

    @Test
    void blockingClientStatesFailClosed() {
        for (String reason : List.of(
                ElytraPolicy.SCREEN_OPEN,
                ElytraPolicy.DISCONNECTED,
                ElytraPolicy.DEAD,
                ElytraPolicy.SPECTATOR,
                ElytraPolicy.PAUSED)) {
            ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
            body.cancellation = reason;
            ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
            ClientException failure =
                    assertThrows(ClientException.class, () -> controller.equip(null));
            assertEquals(409, failure.httpStatus());
            assertEquals(reason, failure.code());
        }
    }

    @Test
    void unreadyPlayerFailsClosed() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.ready = false;
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ClientException failure = assertThrows(ClientException.class, () -> controller.equip(null));
        assertEquals(ElytraPolicy.PLAYER_NOT_READY, failure.code());
    }

    @Test
    void equipWhileGlidingIsRejectedAsInvalidState() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        ElytraController controller = controller(body, new FakeInventory(snapshot(
                List.of(ElytraFixtures.elytraSlot(10, 300)))));
        ClientException failure = assertThrows(ClientException.class, () -> controller.equip(null));
        assertEquals(409, failure.httpStatus());
        assertEquals(ElytraPolicy.INVALID_STATE, failure.code());
    }

    @Test
    void secondEquipIsSingleFlight() throws Exception {
        ElytraController controller = controller(
                new ElytraFixtures.FakeBody(),
                new FakeInventory(snapshot(List.of(ElytraFixtures.elytraSlot(10, 300)))));
        controller.equip(null);
        ClientException failure = assertThrows(ClientException.class, () -> controller.equip(null));
        assertEquals(409, failure.httpStatus());
        assertEquals(ElytraPolicy.ELYTRA_BUSY, failure.code());
    }

    @Test
    void screenOpeningMidEquipFailsWithTheStableCode() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        FakeInventory inventory = new FakeInventory(snapshot(List.of(ElytraFixtures.elytraSlot(10, 300))));
        ElytraController controller = controller(body, inventory);
        controller.equip(null);
        body.cancellation = ElytraPolicy.SCREEN_OPEN;
        controller.onClientTick();
        ElytraStatus failed = controller.status();
        assertEquals(ElytraStatus.FAILED, failed.state());
        assertEquals(ElytraPolicy.SCREEN_OPEN, failed.reason());
        assertTrue(inventory.clicks.isEmpty());
    }

    @Test
    void clickFailureBecomesTerminalFailure() throws Exception {
        FakeInventory inventory = new FakeInventory(snapshot(List.of(ElytraFixtures.elytraSlot(10, 300))));
        inventory.clickFailure = new ClientException(409, "container_open", "Wrong menu");
        ElytraController controller = controller(new ElytraFixtures.FakeBody(), inventory);
        controller.equip(null);
        controller.onClientTick();
        assertEquals(ElytraStatus.FAILED, controller.status().state());
        assertEquals("container_open", controller.status().reason());
    }

    @Test
    void unconfirmedChestUpdateFailsClosed() throws Exception {
        FakeInventory inventory = new FakeInventory(snapshot(List.of(ElytraFixtures.elytraSlot(10, 300))));
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.equipment = ElytraFixtures.noElytra();
        ElytraController controller = controller(body, inventory);
        controller.equip(null);
        controller.onClientTick();
        controller.onClientTick();
        for (int tick = 0; tick < ElytraController.EQUIP_CONFIRM_TICKS; tick++) {
            controller.onClientTick();
        }
        ElytraStatus failed = controller.status();
        assertEquals(ElytraStatus.FAILED, failed.state());
        assertEquals(ElytraPolicy.SERVER_REJECTED, failed.reason());
        assertFalse(failed.equipped());
    }

    @Test
    void equipTimeoutAndResetAreTerminal() throws Exception {
        FakeInventory inventory = new FakeInventory(snapshot(List.of(ElytraFixtures.elytraSlot(10, 300))));
        ElytraController controller = controller(new ElytraFixtures.FakeBody(), inventory);
        controller.equip(null);
        now.addAndGet(ElytraController.MAX_EQUIP_MS + 1);
        controller.onClientTick();
        assertEquals(ElytraStatus.FAILED, controller.status().state());
        assertEquals(ElytraPolicy.EQUIP_TIMEOUT, controller.status().reason());

        controller.reset();
        assertEquals(ElytraStatus.IDLE, controller.status().state());
        assertFalse(controller.isActive());
        assertEquals(ElytraStatus.ACTION_NONE, controller.status().action());
    }

    @Test
    void cancelAndDisconnectCollapseToLiveFacts() throws Exception {
        FakeInventory inventory = new FakeInventory(snapshot(List.of(ElytraFixtures.elytraSlot(10, 300))));
        ElytraController controller = controller(new ElytraFixtures.FakeBody(), inventory);
        controller.equip(null);
        ElytraStatus cancelled = controller.cancel("stop_requested");
        assertEquals(ElytraStatus.IDLE, cancelled.state());
        assertEquals(ElytraStatus.ACTION_STOP, cancelled.action());
        assertFalse(controller.isActive());

        controller.disconnect();
        assertEquals(ElytraStatus.IDLE, controller.status().state());
        assertEquals(ElytraStatus.ACTION_NONE, controller.status().action());
        assertFalse(controller.status().equipped());
    }

    @Test
    void activeElytraBodyBlocksOtherActionsEvenWithoutAnOperation() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        assertTrue(controller.isActive());
        assertFalse(controller.busy());
    }

    @Test
    void takeoffUsesTheVanillaJumpReleasePressEdgeThenConfirms() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.equipment = ElytraFixtures.equipped(300);
        body.motion = ElytraFixtures.grounded();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus started = controller.takeoff(false, null);
        assertEquals(ElytraStatus.TAKING_OFF, started.state());
        assertEquals(ElytraStatus.ACTION_TAKEOFF, started.action());
        assertTrue(controller.isActive());
        assertTrue(controller.busy());
        assertTrue(controller.status().controls().jump());

        assertTrue(controller.inputPlan().jump(), "press jump to leave the ground");
        controller.onClientTick();
        assertFalse(controller.inputPlan().jump(), "release for one tick so the next press is an edge");
        controller.onClientTick();
        assertTrue(controller.inputPlan().jump(), "press again while airborne");

        body.motion = ElytraFixtures.falling();
        controller.onClientTick();
        assertEquals(ElytraStatus.TAKING_OFF, controller.status().state());

        body.motion = ElytraFixtures.gliding();
        for (int tick = 0; tick < ElytraController.TAKEOFF_CONFIRM_TICKS; tick++) {
            controller.onClientTick();
        }
        ElytraStatus flying = controller.status();
        assertEquals(ElytraStatus.GLIDING, flying.state());
        assertEquals(ElytraStatus.ACTION_TAKEOFF, flying.action());
        assertTrue(flying.fallFlying());
        assertTrue(flying.equipped());
        assertNull(flying.reason());
        assertFalse(controller.busy());
        assertNull(controller.inputPlan());
    }

    @Test
    void airborneTakeoffPressesJumpWithoutTheReleaseEdge() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.falling();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.takeoff(false, null);
        assertTrue(controller.inputPlan().jump());
        body.motion = ElytraFixtures.gliding();
        for (int tick = 0; tick < ElytraController.TAKEOFF_CONFIRM_TICKS; tick++) {
            controller.onClientTick();
        }
        assertEquals(ElytraStatus.GLIDING, controller.status().state());
    }

    @Test
    void takeoffOnTheGroundTimingOutReportsOnGround() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.grounded();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.takeoff(false, null);
        for (int tick = 0; tick < ElytraController.TAKEOFF_TIMEOUT_TICKS; tick++) {
            controller.onClientTick();
        }
        assertEquals(ElytraStatus.FAILED, controller.status().state());
        assertEquals(ElytraPolicy.ON_GROUND, controller.status().reason());
    }

    @Test
    void airborneTakeoffNeverConfirmedReportsServerRejected() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.falling();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.takeoff(false, null);
        for (int tick = 0; tick < ElytraController.TAKEOFF_TIMEOUT_TICKS; tick++) {
            controller.onClientTick();
        }
        assertEquals(ElytraStatus.FAILED, controller.status().state());
        assertEquals(ElytraPolicy.SERVER_REJECTED, controller.status().reason());
    }

    @Test
    void takeoffGateReasonsAreStableAndFailBeforeAnyInput() {
        assertTakeoffGate(ElytraFixtures.noElytra(), ElytraFixtures.grounded(), ElytraFixtures.clear(), ElytraPolicy.NO_ELYTRA);
        assertTakeoffGate(ElytraFixtures.unequipped(1), ElytraFixtures.grounded(), ElytraFixtures.clear(), ElytraPolicy.NOT_EQUIPPED);
        assertTakeoffGate(ElytraFixtures.equipped(1), ElytraFixtures.grounded(), ElytraFixtures.clear(), ElytraPolicy.LOW_DURABILITY);
        assertTakeoffGate(ElytraFixtures.equipped(9), ElytraFixtures.grounded(), ElytraFixtures.clear(), ElytraPolicy.LOW_DURABILITY);
        assertTakeoffGate(ElytraFixtures.equipped(300), ElytraFixtures.grounded(), ElytraFixtures.hazards("water"), ElytraPolicy.HAZARD);
        assertTakeoffGate(ElytraFixtures.equipped(300), ElytraFixtures.grounded(), ElytraFixtures.hazards("border"), ElytraPolicy.HAZARD);
        assertTakeoffGate(ElytraFixtures.equipped(300), ElytraFixtures.grounded(), ElytraFixtures.hazards("ceiling"), ElytraPolicy.HAZARD);
        assertTakeoffGate(ElytraFixtures.equipped(300), ElytraFixtures.grounded(), ElytraFixtures.hazards("levitation"), ElytraPolicy.HAZARD);
    }

    private void assertTakeoffGate(
            ElytraEquipment equipment,
            ElytraMotion motion,
            ElytraHazards hazards,
            String reason) {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.equipment = equipment;
        body.motion = motion;
        body.hazards = hazards;
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ClientException failure = assertThrows(
                ClientException.class, () -> controller.takeoff(false, null));
        assertEquals(409, failure.httpStatus());
        assertEquals(reason, failure.code());
        assertEquals(ElytraStatus.IDLE, controller.status().state());
        assertNull(controller.inputPlan());
    }

    @Test
    void takeoffWithBoostUsesOneFireworkAndConfirmsIt() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.grounded();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 4, 2);
        FakeInventory inventory = new FakeInventory(snapshot(List.of()));
        ElytraController controller = controller(body, inventory);
        controller.takeoff(true, null);
        body.motion = ElytraFixtures.gliding();
        for (int tick = 0; tick < ElytraController.TAKEOFF_CONFIRM_TICKS; tick++) {
            controller.onClientTick();
        }
        ElytraStatus boosting = controller.status();
        assertEquals(ElytraStatus.BOOSTING, boosting.state());
        assertEquals(ElytraStatus.ACTION_BOOST, boosting.action());
        assertEquals(1, body.fireworkCalls);
        assertEquals(List.of(4), inventory.selected);
        assertEquals(4, boosting.fireworkSlot());

        body.equipment = ElytraFixtures.equippedWithRocketActive(300);
        controller.onClientTick();
        ElytraStatus boosted = controller.status();
        assertEquals(ElytraStatus.GLIDING, boosted.state());
        assertEquals(1, boosted.boosts());
        assertNull(boosted.reason());
    }

    @Test
    void takeoffWithBoostWithoutAFireworkFailsBeforeJumping() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.grounded();
        body.equipment = ElytraFixtures.equipped(300);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ClientException failure = assertThrows(
                ClientException.class, () -> controller.takeoff(true, null));
        assertEquals(ElytraPolicy.NO_FIREWORK, failure.code());
        assertNull(controller.inputPlan());
    }

    @Test
    void takeoffWhileAlreadyFlyingIsIdempotent() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus status = controller.takeoff(false, null);
        assertEquals(ElytraStatus.GLIDING, status.state());
        assertEquals(ElytraStatus.ACTION_TAKEOFF, status.action());
        assertTrue(status.fallFlying());
        assertNull(controller.inputPlan());
    }

    @Test
    void glidePulseExposesTheBoundedLookTargetAndExpires() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus started = controller.glide(
                new ElytraGlideSpec(-10.0F, 30.0F, 500), null);
        assertEquals(ElytraStatus.GLIDING, started.state());
        assertEquals(ElytraStatus.ACTION_GLIDE, started.action());
        assertTrue(started.controls().active());
        assertEquals("glide", started.controls().kind());
        assertEquals(-10.0F, started.controls().pitch());
        assertEquals(30.0F, started.controls().yaw());
        assertEquals(500, started.controls().remainingMs());

        ElytraInputPlan plan = controller.inputPlan();
        assertNotNull(plan);
        assertFalse(plan.jump());
        assertEquals(30.0F, plan.yaw());
        assertEquals(-10.0F, plan.pitch());

        now.addAndGet(500L);
        assertFalse(controller.controlsActive());
        assertNull(controller.inputPlan());
        controller.onClientTick();
        assertEquals(ElytraStatus.GLIDING, controller.status().state());
        assertFalse(controller.status().controls().active());
    }

    @Test
    void glideWhileAlreadyGlidingReplacesThePulse() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.glide(new ElytraGlideSpec(20.0F, 0.0F, 500), null);
        ElytraStatus replaced = controller.glide(new ElytraGlideSpec(-20.0F, -15.0F, 400), null);
        assertTrue(replaced.controls().active());
        assertEquals(-20.0F, replaced.controls().pitch());
        assertEquals(-15.0F, replaced.controls().yaw());
    }

    @Test
    void glideRequiresFallFlyingAndEnoughDurability() {
        ElytraFixtures.FakeBody grounded = new ElytraFixtures.FakeBody();
        grounded.motion = ElytraFixtures.grounded();
        ClientException onGround = assertThrows(
                ClientException.class,
                () -> controller(grounded, new FakeInventory(snapshot(List.of())))
                        .glide(new ElytraGlideSpec(0.0F, null, 500), null));
        assertEquals(ElytraPolicy.ON_GROUND, onGround.code());

        ElytraFixtures.FakeBody falling = new ElytraFixtures.FakeBody();
        falling.motion = ElytraFixtures.falling();
        ClientException notGliding = assertThrows(
                ClientException.class,
                () -> controller(falling, new FakeInventory(snapshot(List.of())))
                        .glide(new ElytraGlideSpec(0.0F, null, 500), null));
        assertEquals(ElytraPolicy.NOT_GLIDING, notGliding.code());

        ElytraFixtures.FakeBody worn = new ElytraFixtures.FakeBody();
        worn.motion = ElytraFixtures.gliding();
        worn.equipment = ElytraFixtures.equipped(1);
        ClientException durability = assertThrows(
                ClientException.class,
                () -> controller(worn, new FakeInventory(snapshot(List.of())))
                        .glide(new ElytraGlideSpec(0.0F, null, 500), null));
        assertEquals(ElytraPolicy.LOW_DURABILITY, durability.code());
    }

    @Test
    void glideEndsWhenTheVanillaFlightFactEnds() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.glide(new ElytraGlideSpec(0.0F, 0.0F, 500), null);
        body.motion = ElytraFixtures.at(0.5, 70.0, 0.5, true, false);
        controller.onClientTick();
        assertEquals(ElytraStatus.LANDED, controller.status().state());
        assertFalse(controller.status().controls().active());
    }

    @Test
    void glideReleasesTheLatchWhenAScreenOpens() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.glide(new ElytraGlideSpec(0.0F, 0.0F, 500), null);
        body.cancellation = ElytraPolicy.SCREEN_OPEN;
        controller.onClientTick();
        assertEquals(ElytraPolicy.SCREEN_OPEN, controller.status().reason());
        assertFalse(controller.status().controls().active());
        assertTrue(controller.status().fallFlying());
        assertNull(controller.inputPlan());
    }

    @Test
    void glideDuringATakeoffIsBusy() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.grounded();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.takeoff(false, null);
        ClientException busy = assertThrows(
                ClientException.class,
                () -> controller.glide(new ElytraGlideSpec(0.0F, 0.0F, 500), null));
        assertEquals(ElytraPolicy.ELYTRA_BUSY, busy.code());
    }

    @Test
    void boostSelectsAHotbarFireworkAndConfirmsTheRocket() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 4, 2);
        FakeInventory inventory = new FakeInventory(snapshot(List.of()));
        ElytraController controller = controller(body, inventory);
        ElytraStatus boosting = controller.boost(null);
        assertEquals(ElytraStatus.BOOSTING, boosting.state());
        assertEquals(ElytraStatus.ACTION_BOOST, boosting.action());
        assertEquals(1, body.fireworkCalls);
        assertFalse(body.fireworkOffhand);
        assertEquals(List.of(4), inventory.selected);
        assertEquals(4, boosting.fireworkSlot());

        body.equipment = ElytraFixtures.equippedWithRocketActive(300);
        controller.onClientTick();
        assertEquals(ElytraStatus.GLIDING, controller.status().state());
        assertEquals(1, controller.status().boosts());
    }

    @Test
    void boostCanUseAnOffhandFirework() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.withOffhandFirework(ElytraFixtures.equipped(300), 2);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus boosting = controller.boost(null);
        assertEquals(ElytraStatus.BOOSTING, boosting.state());
        assertTrue(body.fireworkOffhand);
        assertNull(boosting.fireworkSlot());
    }

    @Test
    void boostCanConfirmFromAConsumedStackWithoutRocketSpawn() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.boost(null);
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 1);
        controller.onClientTick();
        assertEquals(ElytraStatus.GLIDING, controller.status().state());
        assertEquals(1, controller.status().boosts());
    }

    @Test
    void boostFailsClosedWithoutFireworkActiveRocketOrFlight() {
        ElytraFixtures.FakeBody noFirework = new ElytraFixtures.FakeBody();
        noFirework.motion = ElytraFixtures.gliding();
        noFirework.equipment = ElytraFixtures.equipped(300);
        assertEquals(
                ElytraPolicy.NO_FIREWORK,
                assertThrows(
                                ClientException.class,
                                () -> controller(noFirework, new FakeInventory(snapshot(List.of()))).boost(null))
                        .code());

        ElytraFixtures.FakeBody active = new ElytraFixtures.FakeBody();
        active.motion = ElytraFixtures.gliding();
        active.equipment = ElytraFixtures.equippedWithRocketActive(300);
        assertEquals(
                ElytraPolicy.BOOST_ACTIVE,
                assertThrows(
                                ClientException.class,
                                () -> controller(active, new FakeInventory(snapshot(List.of()))).boost(null))
                        .code());

        ElytraFixtures.FakeBody grounded = new ElytraFixtures.FakeBody();
        grounded.motion = ElytraFixtures.grounded();
        grounded.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
        assertEquals(
                ElytraPolicy.ON_GROUND,
                assertThrows(
                                ClientException.class,
                                () -> controller(grounded, new FakeInventory(snapshot(List.of()))).boost(null))
                        .code());

        ElytraFixtures.FakeBody falling = new ElytraFixtures.FakeBody();
        falling.motion = ElytraFixtures.falling();
        falling.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
        assertEquals(
                ElytraPolicy.NOT_GLIDING,
                assertThrows(
                                ClientException.class,
                                () -> controller(falling, new FakeInventory(snapshot(List.of()))).boost(null))
                        .code());
    }

    @Test
    void boostTimeoutReportsServerRejected() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.boost(null);
        for (int tick = 0; tick < ElytraController.BOOST_CONFIRM_TICKS; tick++) {
            controller.onClientTick();
        }
        assertEquals(ElytraStatus.FAILED, controller.status().state());
        assertEquals(ElytraPolicy.SERVER_REJECTED, controller.status().reason());
    }

    @Test
    void boostPropagatesAFireworkUseFailure() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
        body.fireworkFailure = new ClientException(409, "item_use_busy", "Using an item");
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ClientException failure = assertThrows(ClientException.class, () -> controller.boost(null));
        assertEquals("item_use_busy", failure.code());
    }

    @Test
    void landOnTheGroundIsAnIdempotentSuccess() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.grounded();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus landed = controller.land(new ElytraLandSpec(500), null);
        assertEquals(ElytraStatus.LANDED, landed.state());
        assertEquals(ElytraStatus.ACTION_LAND, landed.action());
        assertFalse(landed.fallFlying());
        assertNull(landed.reason());
    }

    @Test
    void landWithoutASafeCandidateFailsClosed() {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.landing = ElytraFixtures.landing(0);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ClientException failure = assertThrows(
                ClientException.class, () -> controller.land(new ElytraLandSpec(500), null));
        assertEquals(ElytraPolicy.NO_LANDING, failure.code());
        assertEquals(ElytraStatus.IDLE, controller.status().state());
    }

    @Test
    void landSteersTowardTheBoundedCandidateThenConfirmsTouchdown() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.landing = new ElytraLandingScan(
                List.of(new ElytraLanding(0, 64, 0, "minecraft:grass_block", 0.0, 36.0, true, 0.0)),
                1,
                false,
                null);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus landing = controller.land(new ElytraLandSpec(500), null);
        assertEquals(ElytraStatus.LANDING, landing.state());
        assertEquals(ElytraStatus.ACTION_LAND, landing.action());
        assertEquals("land", landing.controls().kind());
        assertEquals(0, landing.controls().targetX());
        assertEquals(64, landing.controls().targetY());
        assertEquals(0, landing.controls().targetZ());
        assertEquals(45.0F, landing.controls().pitch(), "straight down is clamped to 45 degrees");
        ElytraInputPlan plan = controller.inputPlan();
        assertNotNull(plan);
        assertFalse(plan.jump());
        assertEquals(45.0F, plan.pitch());

        body.motion = ElytraFixtures.at(0.5, 64.0, 0.5, true, false);
        controller.onClientTick();
        assertEquals(ElytraStatus.LANDED, controller.status().state());
        assertNull(controller.status().reason());
        assertNull(controller.inputPlan());
    }

    @Test
    void landPulseExpiryReturnsToTruthfulGlidingState() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.landing = ElytraFixtures.landing(1);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.land(new ElytraLandSpec(100), null);
        now.addAndGet(100L);
        controller.onClientTick();
        assertEquals(ElytraStatus.GLIDING, controller.status().state());
        assertEquals(ElytraStatus.ACTION_LAND, controller.status().action());
        assertFalse(controller.status().controls().active());
        assertNull(controller.status().reason());
    }

    @Test
    void landFailsWhenFlightEndsBeforeTouchdown() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.landing = ElytraFixtures.landing(1);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.land(new ElytraLandSpec(500), null);
        body.motion = ElytraFixtures.falling();
        controller.onClientTick();
        assertEquals(ElytraStatus.IDLE, controller.status().state());
        assertEquals(ElytraPolicy.NOT_GLIDING, controller.status().reason());
        assertFalse(controller.status().controls().active());
    }

    @Test
    void stopReleasesTakeoffAndGlideLatches() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.grounded();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.takeoff(false, null);
        assertNotNull(controller.inputPlan());
        ElytraStatus stopped = controller.stop(null);
        assertEquals(ElytraStatus.IDLE, stopped.state());
        assertEquals(ElytraStatus.ACTION_STOP, stopped.action());
        assertNull(controller.inputPlan());

        body.motion = ElytraFixtures.gliding();
        controller.glide(new ElytraGlideSpec(0.0F, 0.0F, 500), null);
        controller.stop(null);
        assertEquals(ElytraStatus.GLIDING, controller.status().state());
        assertFalse(controller.status().controls().active());
        assertNull(controller.inputPlan());
    }

    @Test
    void stopDoesNotFabricateAStopOfVanillaFallFlying() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus stopped = controller.stop(null);
        assertEquals(ElytraStatus.GLIDING, stopped.state());
        assertTrue(stopped.fallFlying());
    }

    @Test
    void takeoffBlockedClientStatesFailClosedBeforeJumping() {
        for (String reason : List.of(
                ElytraPolicy.SCREEN_OPEN,
                ElytraPolicy.DISCONNECTED,
                ElytraPolicy.DEAD,
                ElytraPolicy.SPECTATOR,
                ElytraPolicy.PAUSED)) {
            ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
            body.cancellation = reason;
            ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
            ClientException failure = assertThrows(
                    ClientException.class, () -> controller.takeoff(false, null));
            assertEquals(409, failure.httpStatus());
            assertEquals(reason, failure.code());
            assertNull(controller.inputPlan());
        }
    }

    @Test
    void passengerAndCreativeFlightStatesAreInvalid() {
        ElytraFixtures.FakeBody passenger = new ElytraFixtures.FakeBody();
        passenger.hazards = new ElytraHazards(
                false, false, false, false, false, false, 1_000.0, 8, false,
                true, false, false, List.of());
        assertEquals(
                ElytraPolicy.INVALID_STATE,
                assertThrows(
                                ClientException.class,
                                () -> controller(passenger, new FakeInventory(snapshot(List.of())))
                                        .takeoff(false, null))
                        .code());

        ElytraFixtures.FakeBody creative = new ElytraFixtures.FakeBody();
        creative.hazards = new ElytraHazards(
                false, false, false, false, false, false, 1_000.0, 8, false,
                false, true, false, List.of());
        assertEquals(
                ElytraPolicy.INVALID_STATE,
                assertThrows(
                                ClientException.class,
                                () -> controller(creative, new FakeInventory(snapshot(List.of())))
                                        .takeoff(false, null))
                        .code());
    }

    @Test
    void lavaAndBorderBlockTakeoffAsHazards() {
        for (String hazard : List.of("lava", "border", "ceiling")) {
            ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
            body.hazards = ElytraFixtures.hazards(hazard);
            assertEquals(
                    ElytraPolicy.HAZARD,
                    assertThrows(
                                    ClientException.class,
                                    () -> controller(body, new FakeInventory(snapshot(List.of())))
                                            .takeoff(false, null))
                            .code(),
                    hazard);
        }
    }

    @Test
    void glideBoostAndLandRejectLowDurability() {
        for (int remaining : List.of(0, 1)) {
            ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
            body.motion = ElytraFixtures.gliding();
            body.equipment = ElytraFixtures.equipped(remaining);
            ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
            assertEquals(
                    ElytraPolicy.LOW_DURABILITY,
                    assertThrows(
                                    ClientException.class,
                                    () -> controller.glide(new ElytraGlideSpec(0.0F, 0.0F, 500), null))
                            .code(),
                    "glide remaining=" + remaining);
            assertEquals(
                    ElytraPolicy.LOW_DURABILITY,
                    assertThrows(ClientException.class, () -> controller.boost(null)).code(),
                    "boost remaining=" + remaining);
            assertEquals(
                    ElytraPolicy.LOW_DURABILITY,
                    assertThrows(
                                    ClientException.class,
                                    () -> controller.land(new ElytraLandSpec(500), null))
                            .code(),
                    "land remaining=" + remaining);
        }
    }

    @Test
    void twoRemainingPointsStillPermitVanillaFlightButNotAutomaticTakeoff() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equipped(2);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus glide = controller.glide(new ElytraGlideSpec(0.0F, 0.0F, 500), null);
        assertEquals(ElytraStatus.GLIDING, glide.state());

        ElytraFixtures.FakeBody ground = new ElytraFixtures.FakeBody();
        ground.motion = ElytraFixtures.grounded();
        ground.equipment = ElytraFixtures.equipped(2);
        assertEquals(
                ElytraPolicy.LOW_DURABILITY,
                assertThrows(
                                ClientException.class,
                                () -> controller(ground, new FakeInventory(snapshot(List.of())))
                                        .takeoff(false, null))
                        .code());
    }

    @Test
    void screenOpenBlocksBoostAndLandBeforeAnyPacket() {
        for (boolean boost : List.of(true, false)) {
            ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
            body.motion = ElytraFixtures.gliding();
            body.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
            body.cancellation = ElytraPolicy.SCREEN_OPEN;
            ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
            ClientException failure = boost
                    ? assertThrows(ClientException.class, () -> controller.boost(null))
                    : assertThrows(
                            ClientException.class,
                            () -> controller.land(new ElytraLandSpec(500), null));
            assertEquals(ElytraPolicy.SCREEN_OPEN, failure.code());
            assertEquals(0, body.fireworkCalls);
        }
    }

    @Test
    void oneShotOperationsAreMutuallyBusy() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.boost(null);
        assertEquals(
                ElytraPolicy.ELYTRA_BUSY,
                assertThrows(
                                ClientException.class,
                                () -> controller.land(new ElytraLandSpec(500), null))
                        .code());
        assertEquals(
                ElytraPolicy.ELYTRA_BUSY,
                assertThrows(
                                ClientException.class,
                                () -> controller.takeoff(false, null))
                        .code());
        assertEquals(
                ElytraPolicy.ELYTRA_BUSY,
                assertThrows(
                                ClientException.class,
                                () -> controller.glide(new ElytraGlideSpec(0.0F, 0.0F, 500), null))
                        .code());
    }

    @Test
    void alreadyFlyingTakeoffWithBoostStartsTheFireworkPrimitive() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 2, 1);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        ElytraStatus boosting = controller.takeoff(true, null);
        assertEquals(ElytraStatus.BOOSTING, boosting.state());
        assertEquals(ElytraStatus.ACTION_BOOST, boosting.action());
        assertEquals(1, body.fireworkCalls);
    }

    @Test
    void stopDuringBoostLeavesTheShortConfirmationAlive() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.boost(null);
        controller.stop(null);
        assertEquals(ElytraStatus.ACTION_STOP, controller.status().action());
        assertEquals(ElytraStatus.BOOSTING, controller.status().state());
        body.equipment = ElytraFixtures.equippedWithRocketActive(300);
        controller.onClientTick();
        assertEquals(ElytraStatus.GLIDING, controller.status().state());
        assertEquals(1, controller.status().boosts());
    }

    @Test
    void disconnectResetsBoostCountersAndState() throws Exception {
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.motion = ElytraFixtures.gliding();
        body.equipment = ElytraFixtures.equippedWithFireworks(300, 0, 2);
        ElytraController controller = controller(body, new FakeInventory(snapshot(List.of())));
        controller.boost(null);
        body.equipment = ElytraFixtures.equippedWithRocketActive(300);
        controller.onClientTick();
        assertEquals(1, controller.status().boosts());
        controller.disconnect();
        assertEquals(ElytraStatus.IDLE, controller.status().state());
        assertEquals(0, controller.status().boosts());
        assertFalse(controller.status().equipped());
    }

    @Test
    void equipAllowsADamagedElytraThatTakeoffWouldRefuse() throws Exception {
        FakeInventory inventory = new FakeInventory(snapshot(List.of(ElytraFixtures.elytraSlot(10, 3))));
        ElytraFixtures.FakeBody body = new ElytraFixtures.FakeBody();
        body.equipment = ElytraFixtures.noElytra();
        ElytraController controller = controller(body, inventory);
        controller.equip(null);
        controller.onClientTick();
        controller.onClientTick();
        inventory.update(snapshot(List.of(), List.of(ElytraFixtures.elytraSlot(38, 3))));
        controller.onClientTick();
        assertEquals(ElytraStatus.IDLE, controller.status().state());
        assertTrue(controller.status().equipped());
    }

    private ElytraController controller(ElytraFixtures.FakeBody body, FakeInventory inventory) {
        return new ElytraController(body, inventory, now::get, published::add);
    }

    private static InventorySnapshot snapshot(List<InventorySlot> inventory) {
        return snapshot(inventory, List.of());
    }

    private static InventorySnapshot snapshot(
            List<InventorySlot> inventory, List<InventorySlot> armor) {
        return new InventorySnapshot(0, inventory, List.of(), armor);
    }

    private static final class FakeInventory implements InventoryBody {
        private InventorySnapshot current;
        private final List<Integer> clicks = new ArrayList<>();
        private final List<Integer> selected = new ArrayList<>();
        private ClientException clickFailure;

        private FakeInventory(InventorySnapshot current) {
            this.current = current;
        }

        private void update(InventorySnapshot next) {
            current = next;
        }

        @Override
        public InventorySnapshot snapshot() {
            return current;
        }

        @Override
        public void clickSlot(int containerSlot) throws ClientException {
            if (clickFailure != null) {
                throw clickFailure;
            }
            clicks.add(containerSlot);
        }

        @Override
        public void selectHotbar(int slot) {
            selected.add(slot);
        }

        @Override
        public boolean cursorEmpty() {
            return true;
        }
    }
}
