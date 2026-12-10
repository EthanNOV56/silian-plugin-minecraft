package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class PlaceControllerTest {
    private static final String STONE = "minecraft:stone";
    private static final GatherBlock TARGET = new GatherBlock(1, 64, 0);

    @Test
    void startTickAndConfirmPlacement() throws Exception {
        FakeBody body = new FakeBody();
        PlaceController controller = new PlaceController(body);

        PlaceStatus started = controller.start(spec(TARGET));
        assertEquals(PlaceStatus.PLACING, started.state());
        assertEquals(STONE, started.block());
        assertEquals(0, started.progress());
        assertEquals("up", started.face());
        assertNull(started.error());
        assertNull(started.stopReason());
        assertTrue(controller.isActive());
        assertEquals(0, body.placeCalls);

        controller.onClientTick();
        assertEquals(PlaceStatus.PLACING, controller.status().state());
        assertEquals(50, controller.status().progress());
        assertEquals(1, body.placeCalls);
        assertEquals(TARGET, body.placedSupport.target());
        assertTrue(controller.isActive());

        controller.onClientTick();
        PlaceStatus done = controller.status();
        assertEquals(PlaceStatus.DONE, done.state());
        assertEquals(100, done.progress());
        assertEquals(STONE, done.block());
        assertEquals("up", done.face());
        assertNull(done.error());
        assertNull(done.stopReason());
        assertFalse(controller.isActive());
        assertEquals(1, body.placeCalls);
    }

    @Test
    void aimCompletesBeforeTheClick() throws Exception {
        FakeBody body = new FakeBody();
        body.aimDelay = 2;
        PlaceController controller = new PlaceController(body);
        controller.start(spec(TARGET));

        controller.onClientTick();
        controller.onClientTick();
        assertEquals(PlaceStatus.PLACING, controller.status().state());
        assertEquals(0, controller.status().progress());
        assertEquals(0, body.placeCalls);
        assertEquals(2, body.aimCalls);
        assertTrue(controller.isActive());

        controller.onClientTick();
        assertEquals(1, body.placeCalls);
        assertEquals(50, controller.status().progress());

        controller.onClientTick();
        assertEquals(PlaceStatus.DONE, controller.status().state());
    }

    @Test
    void cancelBeforeClickAbortsThePrimitive() throws Exception {
        FakeBody body = new FakeBody();
        body.aimDelay = 5;
        PlaceController controller = new PlaceController(body);
        controller.start(spec(TARGET));
        controller.onClientTick();

        controller.cancel("stop_requested");

        PlaceStatus cancelled = controller.status();
        assertEquals(PlaceStatus.CANCELLED, cancelled.state());
        assertNull(cancelled.error());
        assertEquals("stop_requested", cancelled.stopReason());
        assertEquals("up", cancelled.face());
        assertFalse(controller.isActive());
        assertEquals(0, body.placeCalls);

        controller.onClientTick();
        assertEquals(PlaceStatus.CANCELLED, controller.status().state());
        assertEquals(0, body.placeCalls);
    }

    @Test
    void targetOccupiedIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.replaceable = false;
        assertRejected(body, spec(TARGET), "target_occupied");
    }

    @Test
    void missingTargetIsInvalid() throws Exception {
        FakeBody body = new FakeBody();
        body.loaded = false;
        assertRejected(body, spec(TARGET), "invalid_target");
    }

    @Test
    void noSupportIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.supports = List.of();
        assertRejected(body, spec(TARGET), "no_support");
    }

    @Test
    void supportForAnotherTargetIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.supports = List.of(PlaceSupport.of(2, 63, 0, Direction.UP));
        assertRejected(body, spec(TARGET), "no_support");
    }

    @Test
    void invisibleSupportIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.lineOfSight = false;
        assertRejected(body, spec(TARGET), "not_visible");
    }

    @Test
    void placementOutsideTheWorldBorderIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.withinWorldBorder = false;
        assertRejected(body, spec(TARGET), "world_border");
    }

    @Test
    void outOfRangeSupportIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.distance = 10.0;
        assertRejected(body, spec(TARGET), "out_of_range");
    }

    @Test
    void entityCollisionIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.entityCollision = true;
        assertRejected(body, spec(TARGET), "entity_collision");
    }

    @Test
    void playerFootAndHeadCellsAreRejected() throws Exception {
        FakeBody foot = new FakeBody();
        foot.supports = List.of(PlaceSupport.of(0, 63, 0, Direction.UP));
        assertRejected(foot, spec(new GatherBlock(0, 64, 0)), "entity_collision");

        FakeBody head = new FakeBody();
        head.supports = List.of(PlaceSupport.of(0, 64, 0, Direction.UP));
        assertRejected(head, spec(new GatherBlock(0, 65, 0)), "entity_collision");
    }

    @Test
    void unsafeHazardIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.hazard = true;
        assertRejected(body, spec(TARGET), "unsafe_hazard");
    }

    @Test
    void missingItemIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.itemAvailable = false;
        assertRejected(body, spec(TARGET), "item_unavailable");
    }

    @Test
    void unplaceableWhenConfirmationNeverArrives() throws Exception {
        FakeBody body = new FakeBody();
        body.placeSucceeds = false;
        PlaceController controller = new PlaceController(body);
        controller.start(spec(TARGET));

        controller.onClientTick();
        assertEquals(PlaceStatus.PLACING, controller.status().state());
        assertEquals(50, controller.status().progress());
        assertEquals(1, body.placeCalls);

        for (int tick = 0; tick < PlaceController.CONFIRM_TIMEOUT_TICKS; tick++) {
            controller.onClientTick();
        }
        PlaceStatus failed = controller.status();
        assertEquals(PlaceStatus.FAILED, failed.state());
        assertEquals("unplaceable", failed.error());
        assertEquals("unplaceable", failed.stopReason());
        assertFalse(controller.isActive());
        assertEquals(1, body.placeCalls);
    }

    @Test
    void busyAndSyntacticallyInvalidBlockId() throws Exception {
        FakeBody body = new FakeBody();
        PlaceController controller = new PlaceController(body);
        controller.start(spec(TARGET));

        ClientException busy = assertThrows(ClientException.class, () -> controller.start(spec(TARGET)));
        assertEquals(409, busy.httpStatus());
        assertEquals("place_busy", busy.code());
        assertEquals(PlaceStatus.PLACING, controller.status().state());

        FakeBody idleBody = new FakeBody();
        PlaceController idle = new PlaceController(idleBody);
        ClientException badBlock = assertThrows(
                ClientException.class,
                () -> idle.start(new PlaceSpec("stone", 1, 64, 0)));
        assertEquals(400, badBlock.httpStatus());
        assertEquals("invalid_block", badBlock.code());
        ClientException blank = assertThrows(
                ClientException.class,
                () -> idle.start(new PlaceSpec(" ", 1, 64, 0)));
        assertEquals("invalid_block", blank.code());
        assertFalse(idle.isActive());
        assertEquals(PlaceStatus.IDLE, idle.status().state());

        FakeBody unknown = new FakeBody();
        unknown.placeable = false;
        assertRejected(unknown, spec(TARGET), "invalid_block");

        assertEquals(4.25, PlaceController.reachFor(4.5), 1.0E-9);
        assertEquals(0.5, PlaceController.reachFor(0.1), 1.0E-9);
    }

    @Test
    void safetyGatesRunInOrder() throws Exception {
        FakeBody occupied = new FakeBody();
        occupied.replaceable = false;
        occupied.supports = List.of();
        occupied.hazard = true;
        assertRejected(occupied, spec(TARGET), "target_occupied");

        FakeBody badBlock = new FakeBody();
        badBlock.placeable = false;
        badBlock.itemAvailable = false;
        assertRejected(badBlock, spec(TARGET), "invalid_block");

        FakeBody unsupported = new FakeBody();
        unsupported.supports = List.of();
        unsupported.entityCollision = true;
        assertRejected(unsupported, spec(TARGET), "no_support");

        FakeBody colliding = new FakeBody();
        colliding.entityCollision = true;
        colliding.hazard = true;
        colliding.distance = 10.0;
        assertRejected(colliding, spec(TARGET), "entity_collision");

        FakeBody hazardous = new FakeBody();
        hazardous.hazard = true;
        hazardous.distance = 10.0;
        assertRejected(hazardous, spec(TARGET), "unsafe_hazard");

        FakeBody farAway = new FakeBody();
        farAway.distance = 10.0;
        farAway.lineOfSight = false;
        assertRejected(farAway, spec(TARGET), "out_of_range");

        FakeBody hidden = new FakeBody();
        hidden.lineOfSight = false;
        assertRejected(hidden, spec(TARGET), "not_visible");
    }

    @Test
    void tickCancellationAndHazardAreTerminal() throws Exception {
        FakeBody cancellationBody = new FakeBody();
        cancellationBody.aimDelay = 5;
        PlaceController cancelController = new PlaceController(cancellationBody);
        cancelController.start(spec(TARGET));
        cancellationBody.cancellation = "owner_input";
        cancelController.onClientTick();
        assertEquals(PlaceStatus.CANCELLED, cancelController.status().state());
        assertEquals("owner_input", cancelController.status().stopReason());
        assertFalse(cancelController.isActive());
        assertEquals(0, cancellationBody.placeCalls);

        FakeBody hazardBody = new FakeBody();
        hazardBody.aimDelay = 5;
        PlaceController hazardController = new PlaceController(hazardBody);
        hazardController.start(spec(TARGET));
        hazardBody.hazardReason = "damaged";
        hazardController.onClientTick();
        assertEquals(PlaceStatus.FAILED, hazardController.status().state());
        assertEquals("damaged", hazardController.status().error());
        assertEquals("damaged", hazardController.status().stopReason());
        assertFalse(hazardController.isActive());
        assertEquals(0, hazardBody.placeCalls);
    }

    @Test
    void clickFailureLandsInStatus() throws Exception {
        FakeBody body = new FakeBody();
        body.placeFailure = new ClientException(400, "item_unavailable", "The item disappeared");
        PlaceController controller = new PlaceController(body);
        controller.start(spec(TARGET));

        controller.onClientTick();

        PlaceStatus failed = controller.status();
        assertEquals(PlaceStatus.FAILED, failed.state());
        assertEquals("item_unavailable", failed.error());
        assertEquals("place_rejected", failed.stopReason());
        assertFalse(controller.isActive());
    }

    @Test
    void notReadyAndOwnerBlockedStatesAreRejectedBeforeStarting() {
        FakeBody disconnected = new FakeBody();
        disconnected.playerReady = false;
        PlaceController noPlayer = new PlaceController(disconnected);
        ClientException notReady = assertThrows(
                ClientException.class, () -> noPlayer.start(spec(TARGET)));
        assertEquals(409, notReady.httpStatus());
        assertEquals("player_not_ready", notReady.code());
        assertEquals(PlaceStatus.FAILED, noPlayer.status().state());
        assertEquals("player_not_ready", noPlayer.status().error());

        FakeBody screenOpen = new FakeBody();
        screenOpen.cancellation = "screen_open";
        PlaceController blocked = new PlaceController(screenOpen);
        ClientException screen = assertThrows(
                ClientException.class, () -> blocked.start(spec(TARGET)));
        assertEquals(409, screen.httpStatus());
        assertEquals("player_not_ready", screen.code());
        assertEquals(PlaceStatus.FAILED, blocked.status().state());
        assertEquals("player_not_ready", blocked.status().error());
        assertEquals(0, screenOpen.placeCalls);
    }

    @Test
    void idleStatusStartsWithNoTarget() {
        PlaceController controller = new PlaceController(new FakeBody());
        PlaceStatus idle = controller.status();
        assertEquals(PlaceStatus.IDLE, idle.state());
        assertNull(idle.block());
        assertNull(idle.face());
        assertEquals(0, idle.progress());
        assertFalse(controller.isActive());
    }

    private static void assertRejected(FakeBody body, PlaceSpec spec, String code) {
        PlaceController controller = new PlaceController(body);
        ClientException exception = assertThrows(ClientException.class, () -> controller.start(spec));
        assertEquals(400, exception.httpStatus());
        assertEquals(code, exception.code());
        PlaceStatus status = controller.status();
        assertEquals(PlaceStatus.FAILED, status.state());
        assertEquals(code, status.error());
        assertEquals(code, status.stopReason());
        assertEquals(spec.block(), status.block());
        assertNull(status.face());
        assertFalse(controller.isActive());
        assertEquals(0, body.placeCalls);
    }

    private static PlaceSpec spec(GatherBlock block) {
        return new PlaceSpec(STONE, block.x(), block.y(), block.z());
    }

    private static final class FakeBody implements PlaceBody {
        private NavPlayerState player = new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        private boolean playerReady = true;
        private boolean loaded = true;
        private boolean replaceable = true;
        private boolean placeable = true;
        private boolean itemAvailable = true;
        private List<PlaceSupport> supports = List.of(PlaceSupport.of(1, 63, 0, Direction.UP));
        private boolean entityCollision;
        private boolean withinWorldBorder = true;
        private boolean hazard;
        private double distance = 2.0;
        private boolean lineOfSight = true;
        private int aimDelay;
        private boolean placeSucceeds = true;
        private String placedBlockId = "minecraft:air";
        private String cancellation;
        private String hazardReason;
        private ClientException placeFailure;
        private int aimCalls;
        private int placeCalls;
        private PlaceSupport placedSupport;

        @Override
        public NavPlayerState playerState() throws ClientException {
            if (!playerReady) {
                throw new ClientException(409, "player_not_ready", "Connect first");
            }
            return player;
        }

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public String hazardReason() {
            return hazardReason;
        }

        @Override
        public boolean isLoaded(GatherBlock block) {
            return loaded;
        }

        @Override
        public String blockIdAt(GatherBlock block) {
            return loaded ? placedBlockId : null;
        }

        @Override
        public boolean isReplaceable(GatherBlock block) {
            return replaceable;
        }

        @Override
        public boolean isPlaceableBlock(String blockId) {
            return placeable;
        }

        @Override
        public boolean itemAvailable(String blockId) {
            return itemAvailable;
        }

        @Override
        public List<PlaceSupport> supports(GatherBlock target, String blockId) {
            return supports;
        }

        @Override
        public boolean entityCollision(GatherBlock block) {
            return entityCollision;
        }

        @Override
        public boolean withinWorldBorder(GatherBlock block) {
            return withinWorldBorder;
        }

        @Override
        public boolean hazardNear(GatherBlock target, PlaceSupport support) {
            return hazard;
        }

        @Override
        public double distanceFromEye(PlaceSupport support) {
            return distance;
        }

        @Override
        public boolean hasLineOfSight(PlaceSupport support) {
            return lineOfSight;
        }

        @Override
        public double blockInteractionRange() {
            return 4.5;
        }

        @Override
        public boolean aim(PlaceSupport support) {
            aimCalls++;
            return aimCalls > aimDelay;
        }

        @Override
        public void place(String blockId, PlaceSupport support) throws ClientException {
            placeCalls++;
            placedSupport = support;
            if (placeFailure != null) {
                throw placeFailure;
            }
            if (placeSucceeds) {
                placedBlockId = blockId;
            }
        }
    }
}
