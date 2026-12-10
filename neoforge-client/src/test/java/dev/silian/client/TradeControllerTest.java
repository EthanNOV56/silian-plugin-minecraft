package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.inventory.ClickType;
import org.junit.jupiter.api.Test;

final class TradeControllerTest {
    private static final String EMERALD = "minecraft:emerald";
    private static final String BREAD = "minecraft:bread";
    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void openCapturesMerchantFactsAndKeepsMenuOpen() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        TradeController controller = controller(body);
        TradeStatus opening = controller.startOpen(body.target, 4.5, "corr-open");
        assertEquals(TradeStatus.OPENING, opening.state());
        assertEquals(TradeStatus.ACTION_OPEN, opening.action());
        assertFalse(opening.menuOpen());

        controller.onClientTick();
        assertEquals(1, body.interactCalls);
        controller.onClientTick();

        TradeStatus opened = controller.status();
        assertEquals(TradeStatus.OPENED, opened.state());
        assertEquals(9, opened.containerId());
        assertEquals("minecraft:merchant", opened.type());
        assertEquals("Farmer", opened.title());
        assertEquals(1, opened.offers());
        assertEquals(3, opened.level());
        assertEquals(120, opened.xp());
        assertEquals("minecraft:villager", opened.entityType());
        assertEquals("minecraft:farmer", opened.profession());
        assertNull(opened.selected());
        assertTrue(opened.menuOpen());
        assertTrue(controller.isActive());

        TradeView view = controller.view();
        assertTrue(view.open());
        assertEquals(1, view.offers().size());
        assertEquals(EMERALD, view.offers().get(0).input().id());
        assertEquals(1, view.offers().get(0).price());
        assertEquals(BREAD, view.offers().get(0).output().id());
        assertEquals(6, view.offers().get(0).output().count());
        assertNull(view.selected());
        assertNull(view.cursor());
        assertNull(view.reason());
    }

    @Test
    void openRejectsInvalidTargetScreenAndRadius() {
        TestMerchantBody screen = new TestMerchantBody();
        screen.cancellation = "screen_open";
        ClientException screenOpen = assertThrows(
                ClientException.class,
                () -> controller(screen).startOpen(screen.target, 4.5, null));
        assertEquals(409, screenOpen.httpStatus());
        assertEquals("screen_open", screenOpen.code());

        TestMerchantBody body = new TestMerchantBody();
        assertEquals(
                "no_villager",
                assertThrows(
                                ClientException.class,
                                () -> controller(body).startOpen(null, 4.5, null))
                        .code());
        assertEquals(
                "out_of_reach",
                assertThrows(
                                ClientException.class,
                                () -> controller(body).startOpen(body.target, 1.0, null))
                        .code());
        assertEquals(
                "invalid_radius",
                assertThrows(
                                ClientException.class,
                                () -> controller(body).startOpen(body.target, 9.0, null))
                        .code());
    }

    @Test
    void selectMovesPaymentItemsAndExposesTheOffer() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 12)
                .setPlayer(9, EMERALD, 5);
        TradeController controller = open(body);

        TradeStatus selected = controller.select(0, "corr-select");
        assertEquals(TradeStatus.OPENED, selected.state());
        assertEquals(TradeStatus.ACTION_SELECT, selected.action());
        assertEquals(0, selected.selected());
        assertEquals(1, body.selectCalls);
        assertEquals(0, body.clicks.size());
        assertEquals(5, body.slot(TestMerchantBody.PAYMENT_A).count);
        assertEquals(BREAD, body.slot(TestMerchantBody.RESULT).id);
        assertEquals(6, body.slot(TestMerchantBody.RESULT).count);

        TradeView view = controller.view();
        assertEquals(0, view.selected());
        assertEquals(BREAD, view.result().id());
        assertEquals(6, view.result().count());
        assertTrue(view.offers().get(0).inputsSatisfied());
    }

    @Test
    void tradeClicksResultThenCollectsTheOutput() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 12)
                .setPlayer(9, EMERALD, 5);
        TradeController controller = open(body);
        controller.select(0, null);

        TradeStatus applying = controller.startTrade(null, "corr-trade");
        assertEquals(TradeStatus.APPLYING, applying.state());
        assertEquals(TradeStatus.ACTION_TRADE, applying.action());
        assertEquals(2, applying.slot());
        assertEquals(BREAD, applying.item());
        assertEquals(6, applying.count());
        assertEquals(0, applying.uses());
        assertEquals(12, applying.maxUses());

        tick(controller, 3);

        TradeStatus done = controller.status();
        assertEquals(TradeStatus.OPENED, done.state());
        assertEquals(TradeStatus.ACTION_TRADE, done.action());
        assertEquals(1, done.uses());
        assertNull(done.error());
        assertTrue(done.menuOpen());
        assertTrue(body.menuOpen);
        assertTrue(body.cursorEmpty);
        assertEquals(1, body.offers.get(0).uses);
        assertEquals(BREAD, body.slot(TestMerchantBody.RESULT).id);
        assertEquals(2, body.clicks.get(0).slot());
        assertEquals(ClickType.PICKUP, body.clicks.get(0).type());
        assertTrue(body.clicks.get(1).slot() >= TestMerchantBody.PLAYER_START);
        assertEquals(6, countOutput(body));
    }

    @Test
    void tradeOfferArgumentSelectsFirstAndTradesOnce() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 12)
                .addOffer("minecraft:wheat", 20, BREAD, 6, 12)
                .setPlayer(10, "minecraft:wheat", 20);
        TradeController controller = open(body);

        controller.startTrade(1, null);
        tick(controller, 3);

        assertEquals(TradeStatus.OPENED, controller.status().state());
        assertEquals(1, controller.status().selected());
        assertEquals(java.util.List.of(1), body.selectedOffers);
        assertEquals(1, body.offers.get(1).uses);
    }

    @Test
    void tradeGuardsMissingItemsAndResultSlot() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        TradeController controller = open(body);
        controller.select(0, null);
        assertEquals(
                "not_enough_items",
                assertThrows(
                                ClientException.class,
                                () -> controller.startTrade(null, null))
                        .code());

        TestMerchantBody withItems = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 12)
                .setPlayer(9, EMERALD, 5);
        TradeController second = open(withItems);
        second.select(0, null);
        withItems.setCursor("minecraft:dirt", 1);
        assertEquals(
                "result_slot_guard",
                assertThrows(
                                ClientException.class,
                                () -> second.startTrade(null, null))
                        .code());

        withItems.setCursor(null, 0);
        withItems.slot(TestMerchantBody.RESULT).id = null;
        withItems.slot(TestMerchantBody.RESULT).count = 0;
        assertEquals(
                "result_slot_guard",
                assertThrows(
                                ClientException.class,
                                () -> second.startTrade(null, null))
                        .code());
    }

    @Test
    void outOfStockIsRejectedBySelectAndTrade() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 1)
                .setPlayer(9, EMERALD, 20);
        TradeController controller = open(body);
        body.offers.get(0).uses = 1;

        assertEquals(
                "out_of_stock",
                assertThrows(ClientException.class, () -> controller.select(0, null)).code());

        body.offers.get(0).uses = 0;
        controller.select(0, null);
        body.offers.get(0).uses = 1;
        assertEquals(
                "out_of_stock",
                assertThrows(ClientException.class, () -> controller.startTrade(null, null)).code());
    }

    @Test
    void secondTradeAfterStockIsExhaustedFailsClosed() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 1)
                .setPlayer(9, EMERALD, 20);
        TradeController controller = open(body);
        controller.select(0, null);
        controller.startTrade(null, null);
        tick(controller, 3);
        assertEquals(TradeStatus.OPENED, controller.status().state());

        assertEquals(
                "out_of_stock",
                assertThrows(
                                ClientException.class,
                                () -> controller.startTrade(null, null))
                        .code());
    }

    @Test
    void noOffersAfterMenuOpenFailsClosed() throws Exception {
        TestMerchantBody body = new TestMerchantBody();
        TradeController controller = controller(body);
        controller.startOpen(body.target, 4.5, null);
        tick(controller, TradeController.OFFERS_WAIT_TICKS + 3);

        TradeStatus failed = controller.status();
        assertEquals(TradeStatus.FAILED, failed.state());
        assertEquals("no_offers", failed.error());
        assertFalse(controller.isActive());
        assertFalse(body.menuOpen);
    }

    @Test
    void openTimeoutFailsClosed() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        body.openSucceedsAt = Integer.MAX_VALUE;
        TradeController controller = controller(body);
        controller.startOpen(body.target, 4.5, null);
        tick(controller, TradeController.OPEN_WAIT_TICKS + 1);

        TradeStatus failed = controller.status();
        assertEquals(TradeStatus.FAILED, failed.state());
        assertEquals("timeout", failed.error());
        assertFalse(controller.isActive());
        assertEquals(1, body.closeCalls);
    }

    @Test
    void serverRejectedTradeFailsClosedAfterSettleWindow() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 12)
                .setPlayer(9, EMERALD, 5);
        TradeController controller = open(body);
        controller.select(0, null);
        body.applyClicks = false;
        controller.startTrade(null, null);
        tick(controller, TradeController.SETTLE_TICKS + 3);

        TradeStatus failed = controller.status();
        assertEquals(TradeStatus.FAILED, failed.state());
        assertEquals("server_rejected", failed.error());
        assertFalse(controller.isActive());
        assertFalse(body.menuOpen);
        assertEquals(1, body.closeCalls);
    }

    @Test
    void playerMovementFailsClosed() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 12)
                .setPlayer(9, EMERALD, 5);
        TradeController controller = open(body);
        body.player = new NavPlayerState(5.0, 64.0, 0.5, 0.0F, 0.0F, true, 5, 64, 0);
        controller.onClientTick();

        assertEquals(TradeStatus.FAILED, controller.status().state());
        assertEquals("player_moved", controller.status().error());
        assertFalse(controller.isActive());
        assertFalse(body.menuOpen);
    }

    @Test
    void externalMenuCloseFailsClosed() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        TradeController controller = open(body);
        body.menuOpen = false;
        controller.onClientTick();

        assertEquals(TradeStatus.FAILED, controller.status().state());
        assertEquals("screen_closed", controller.status().error());
        assertFalse(controller.isActive());
        assertEquals(1, body.closeCalls);
    }

    @Test
    void closeRecoversCursorAndReportsClosed() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        TradeController controller = open(body);
        body.setCursor("minecraft:dirt", 3);

        TradeStatus closed = controller.close("corr-close");
        assertEquals(TradeStatus.CLOSED, closed.state());
        assertEquals(TradeStatus.ACTION_CLOSE, closed.action());
        assertFalse(controller.isActive());
        assertFalse(body.menuOpen);
        assertTrue(body.cursorEmpty);
        assertEquals(1, body.closeCalls);
        assertEquals("minecraft:dirt", body.playerSlot(9).id);
        assertEquals(3, body.playerSlot(9).count);
    }

    @Test
    void closeAndStopDoNotTouchAWindowTheControllerDoesNotOwn() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        body.menuOpen = true;
        TradeController controller = controller(body);

        TradeStatus closed = controller.close(null);
        assertEquals(TradeStatus.CLOSED, closed.state());
        assertEquals(0, body.closeCalls);
        assertTrue(body.menuOpen);

        TradeStatus stopped = controller.stop(null);
        assertEquals(TradeStatus.CANCELLED, stopped.state());
        assertEquals(0, body.closeCalls);
        assertTrue(body.menuOpen);
    }

    @Test
    void stopRecoversCursorAndReportsCancelled() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        TradeController controller = open(body);
        body.setCursor("minecraft:dirt", 2);

        TradeStatus stopped = controller.stop("corr-stop");
        assertEquals(TradeStatus.CANCELLED, stopped.state());
        assertEquals("stop_requested", stopped.stopReason());
        assertFalse(controller.isActive());
        assertFalse(body.menuOpen);
        assertTrue(body.cursorEmpty);
    }

    @Test
    void disconnectIsTerminalAndDoesNotCloseThroughTheBody() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        TradeController controller = open(body);
        controller.disconnect();

        assertEquals(TradeStatus.DISCONNECTED, controller.status().state());
        assertEquals("connection_lost", controller.status().error());
        assertFalse(controller.isActive());
        assertEquals(0, body.closeCalls);
    }

    @Test
    void viewClosedAndFailedReasonsAreStable() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 12)
                .setPlayer(9, EMERALD, 5);
        TradeController controller = controller(body);
        TradeView idle = controller.view();
        assertFalse(idle.open());
        assertNull(idle.reason());

        controller = open(body);
        controller.select(0, null);
        body.applyClicks = false;
        controller.startTrade(null, null);
        tick(controller, TradeController.SETTLE_TICKS + 3);
        TradeView failed = controller.view();
        assertFalse(failed.open());
        assertEquals("server_rejected", failed.reason());
    }

    private int countOutput(TestMerchantBody body) {
        int total = 0;
        for (int index = 0; index < 36; index++) {
            TestMerchantBody.SlotState state = body.playerSlot(index);
            if (BREAD.equals(state.id)) {
                total += state.count;
            }
        }
        return total;
    }

    private TradeController controller(TestMerchantBody body) {
        return new TradeController(body, now::get);
    }

    private TradeController open(TestMerchantBody body) throws Exception {
        TradeController controller = controller(body);
        controller.startOpen(body.target, 4.5, null);
        tick(controller, 2);
        assertEquals(TradeStatus.OPENED, controller.status().state());
        return controller;
    }

    private static void tick(TradeController controller, int count) {
        for (int index = 0; index < count; index++) {
            controller.onClientTick();
        }
    }
}
