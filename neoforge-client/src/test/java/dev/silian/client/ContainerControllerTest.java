package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.inventory.ClickType;
import org.junit.jupiter.api.Test;

final class ContainerControllerTest {
    private static final String COBBLE = "minecraft:cobblestone";
    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void openCapturesWindowFactsAndKeepsMenuOpen() throws Exception {
        TestContainerBody body = new TestContainerBody();
        ContainerController controller = controller(body);
        ContainerStatus opening = controller.startOpen(body.target, "corr-open");
        assertEquals(ContainerStatus.OPENING, opening.state());
        assertEquals(ContainerStatus.ACTION_OPEN, opening.action());
        assertFalse(opening.menuOpen());

        controller.onClientTick();
        assertEquals(1, body.openCalls);
        controller.onClientTick();

        ContainerStatus opened = controller.status();
        assertEquals(ContainerStatus.OPENED, opened.state());
        assertEquals(7, opened.containerId());
        assertEquals("minecraft:generic_9x3", opened.containerType());
        assertEquals("Chest", opened.title());
        assertTrue(opened.menuOpen());
        assertTrue(controller.isActive());

        ContainerController second = controller(new TestContainerBody());
        second.startOpen(body.target, null);
        ClientException busy = assertThrows(
                ClientException.class, () -> controller.startOpen(body.target, null));
        assertEquals(409, busy.httpStatus());
        assertEquals("container_busy", busy.code());
        second.stop(null);
    }

    @Test
    void openRejectsWhenPlayerOrScreenIsNotReady() {
        TestContainerBody noPlayer = new TestContainerBody();
        noPlayer.playerReady = false;
        ContainerController controller = controller(noPlayer);
        ClientException playerNotReady = assertThrows(
                ClientException.class, () -> controller.startOpen(noPlayer.target, null));
        assertEquals(409, playerNotReady.httpStatus());
        assertEquals("player_not_ready", playerNotReady.code());

        TestContainerBody screen = new TestContainerBody();
        screen.cancellation = "screen_open";
        ClientException screenOpen = assertThrows(
                ClientException.class, () -> controller(screen).startOpen(screen.target, null));
        assertEquals(409, screenOpen.httpStatus());
        assertEquals("screen_open", screenOpen.code());

        ClientException noTarget = assertThrows(
                ClientException.class, () -> controller(new TestContainerBody()).startOpen(null, null));
        assertEquals(409, noTarget.httpStatus());
        assertEquals("no_container", noTarget.code());
    }

    @Test
    void openTimeoutFailsClosed() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.openSucceedsAt = Integer.MAX_VALUE;
        ContainerController controller = controller(body);
        controller.startOpen(body.target, null);
        controller.onClientTick();

        now.addAndGet(ContainerController.MAX_OPERATION_MS + 1);
        controller.onClientTick();

        ContainerStatus failed = controller.status();
        assertEquals(ContainerStatus.FAILED, failed.state());
        assertEquals("timeout", failed.error());
        assertFalse(controller.isActive());
        assertEquals(1, body.closeCalls);
    }

    @Test
    void clickForwardsButtonAndRefusesCraftingResultQuickMove() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.withCraftingResultSlot(63);
        ContainerController controller = open(body);

        ContainerStatus clicked = controller.click(0, 1, "corr-click");
        assertEquals(ContainerStatus.ACTION_CLICK, clicked.action());
        assertEquals(ContainerStatus.OPENED, clicked.state());
        assertEquals(0, clicked.slot());
        assertEquals(1, clicked.button());
        assertFalse(clicked.quick());
        assertEquals(
                new ContainerPlanner.Click(0, 1, ClickType.PICKUP), body.clicks.get(0));

        ContainerStatus quickClicked = controller.click(1, 0, true, null);
        assertTrue(quickClicked.quick());
        assertEquals(ContainerStatus.ACTION_CLICK, quickClicked.action());
        assertEquals(
                new ContainerPlanner.Click(1, 0, ClickType.QUICK_MOVE), body.clicks.get(1));

        ClientException guarded = assertThrows(
                ClientException.class, () -> controller.click(63, 0, true, null));
        assertEquals(409, guarded.httpStatus());
        assertEquals("result_slot_guard", guarded.code());
        assertEquals(2, body.clicks.size());

        ClientException invalid = assertThrows(
                ClientException.class, () -> controller.click(999, 0, null));
        assertEquals(400, invalid.httpStatus());
        assertEquals("invalid_slot", invalid.code());
    }

    @Test
    void depositCompletesAndLeavesTheMenuOpen() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.setPlayer(9, COBBLE, 10);
        ContainerController controller = open(body);

        ContainerStatus applying =
                controller.startTransfer(COBBLE, 0, "inventory", "container", "corr-transfer");
        assertEquals(ContainerStatus.APPLYING, applying.state());
        assertEquals(ContainerStatus.ACTION_TRANSFER, applying.action());
        assertEquals("inventory", applying.from());
        assertEquals("container", applying.to());
        assertEquals(10, applying.requested());

        tick(controller, 3);

        ContainerStatus done = controller.status();
        assertEquals(ContainerStatus.OPENED, done.state());
        assertEquals(10, done.moved());
        assertNull(done.error());
        assertEquals(10, body.states.get(0).count);
        assertEquals(0, body.playerSlot(9).count);
        assertTrue(body.menuOpen);
        assertTrue(controller.isActive());
    }

    @Test
    void partialTransferHonorsRequestedCount() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.setPlayer(9, COBBLE, 20);
        ContainerController controller = open(body);

        controller.startTransfer(COBBLE, 5, "inventory", "container", null);
        tick(controller, 9);

        assertEquals(ContainerStatus.OPENED, controller.status().state());
        assertEquals(5, controller.status().moved());
        assertEquals(5, body.states.get(0).count);
        assertEquals(15, body.playerSlot(9).count);
    }

    @Test
    void withdrawToHotbarCompletes() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.setContainer(0, "minecraft:diamond", 32);
        ContainerController controller = open(body);

        controller.startTransfer("minecraft:diamond", 32, "container", "hotbar", null);
        tick(controller, 4);

        assertEquals(ContainerStatus.OPENED, controller.status().state());
        assertEquals(32, controller.status().moved());
        assertEquals(32, body.playerSlot(0).count);
    }

    @Test
    void serverRejectionFailsClosedAfterTheSettleWindow() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.setPlayer(9, COBBLE, 10);
        body.applyClicks = false;
        ContainerController controller = open(body);

        controller.startTransfer(COBBLE, 10, "inventory", "container", null);
        tick(controller, 2 + ContainerController.SETTLE_TICKS + 3);

        ContainerStatus failed = controller.status();
        assertEquals(ContainerStatus.FAILED, failed.state());
        assertEquals("server_rejected", failed.error());
        assertFalse(controller.isActive());
        assertFalse(body.menuOpen);
        assertEquals(1, body.closeCalls);
    }

    @Test
    void transferValidationFailsWithTypedCodes() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.setPlayer(9, COBBLE, 10);
        ContainerController controller = open(body);

        assertEquals(
                "item_not_found",
                assertThrows(
                                ClientException.class,
                                () -> controller.startTransfer("minecraft:dirt", 1, "inventory", "container", null))
                        .code());
        for (int index = 0; index < TestContainerBody.CONTAINER_SIZE; index++) {
            body.setContainer(index, "minecraft:diamond", 64);
        }
        assertEquals(
                "destination_full",
                assertThrows(
                                ClientException.class,
                                () -> controller.startTransfer(COBBLE, 1, "inventory", "container", null))
                        .code());
        assertEquals(
                "invalid_range",
                assertThrows(
                                ClientException.class,
                                () -> controller.startTransfer(COBBLE, 1, "chest", "container", null))
                        .code());

        body.setCursor("minecraft:dirt", 1);
        assertEquals(
                "cursor_occupied",
                assertThrows(
                                ClientException.class,
                                () -> controller.startTransfer(COBBLE, 1, "inventory", "container", null))
                        .code());
    }

    @Test
    void playerMovementFailsClosed() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.setPlayer(9, COBBLE, 10);
        ContainerController controller = open(body);

        body.player = new NavPlayerState(5.0, 64.0, 0.5, 0.0F, 0.0F, true, 5, 64, 0);
        controller.onClientTick();

        assertEquals(ContainerStatus.FAILED, controller.status().state());
        assertEquals("player_moved", controller.status().error());
        assertFalse(controller.isActive());
        assertFalse(body.menuOpen);
    }

    @Test
    void externalMenuCloseFailsClosed() throws Exception {
        TestContainerBody body = new TestContainerBody();
        ContainerController controller = open(body);

        body.menuOpen = false;
        controller.onClientTick();

        assertEquals(ContainerStatus.FAILED, controller.status().state());
        assertEquals("screen_closed", controller.status().error());
        assertFalse(controller.isActive());
    }

    @Test
    void stopRecoversTheCursorAndClosesTheWindow() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.setPlayer(9, COBBLE, 10);
        ContainerController controller = open(body);
        controller.startTransfer(COBBLE, 10, "inventory", "container", null);
        controller.onClientTick();

        ContainerStatus stopped = controller.stop("corr-stop");

        assertEquals(ContainerStatus.CANCELLED, stopped.state());
        assertEquals("stop_requested", stopped.stopReason());
        assertTrue(body.cursorEmpty);
        assertFalse(body.menuOpen);
        assertFalse(controller.isActive());
    }

    @Test
    void closeRecoversTheCursorAndReportsClosed() throws Exception {
        TestContainerBody body = new TestContainerBody();
        body.setPlayer(9, COBBLE, 10);
        ContainerController controller = open(body);
        controller.startTransfer(COBBLE, 10, "inventory", "container", null);
        controller.onClientTick();

        ContainerStatus closed = controller.close("corr-close");

        assertEquals(ContainerStatus.CLOSED, closed.state());
        assertEquals(ContainerStatus.ACTION_CLOSE, closed.action());
        assertFalse(body.menuOpen);
        assertTrue(body.cursorEmpty);
        assertFalse(controller.isActive());
    }

    @Test
    void disconnectIsTerminalAndDoesNotTouchTheWorld() throws Exception {
        TestContainerBody body = new TestContainerBody();
        ContainerController controller = open(body);
        controller.disconnect();
        assertEquals(ContainerStatus.DISCONNECTED, controller.status().state());
        assertEquals("connection_lost", controller.status().error());
        assertFalse(controller.isActive());
        assertEquals(0, body.closeCalls);
    }

    @Test
    void viewReflectsClosedAndOpenWindows() throws Exception {
        TestContainerBody body = new TestContainerBody();
        ContainerController controller = controller(body);
        ContainerView closed = controller.view();
        assertFalse(closed.open());
        assertEquals(0, closed.size());

        controller = open(body);
        ContainerView open = controller.view();
        assertTrue(open.open());
        assertEquals(7, open.containerId());
        assertEquals("Chest", open.title());
        assertEquals(63, open.size());
        assertEquals(27, open.containerSlots());
        assertEquals(27, open.inventoryStart());
        assertEquals(63, open.inventoryEnd());
        assertEquals(54, open.hotbarStart());
        assertNull(open.cursor());
    }

    private ContainerController controller(TestContainerBody body) {
        return new ContainerController(body, now::get);
    }

    private ContainerController open(TestContainerBody body) throws Exception {
        ContainerController controller = controller(body);
        controller.startOpen(body.target, null);
        tick(controller, 2);
        assertEquals(ContainerStatus.OPENED, controller.status().state());
        return controller;
    }

    private static void tick(ContainerController controller, int count) {
        for (int index = 0; index < count; index++) {
            controller.onClientTick();
        }
    }
}
