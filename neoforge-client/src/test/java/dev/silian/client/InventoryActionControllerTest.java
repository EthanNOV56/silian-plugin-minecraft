package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.inventory.ClickType;
import org.junit.jupiter.api.Test;

final class InventoryActionControllerTest {
    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void movesOneClickPerTickAndVerifiesFinalSnapshot() throws Exception {
        FakeBody body = new FakeBody(
                snapshot(inv(0, "minecraft:cobblestone", 10)),
                snapshot(inv(9, "minecraft:cobblestone", 10)));
        InventoryActionController controller = controller(body);
        InventoryActionStatus started = controller.startMove(0, 9, null);
        assertEquals(InventoryActionStatus.APPLYING, started.state());
        assertEquals(InventoryActionStatus.ACTION_MOVE, started.action());
        assertEquals(10, started.requested());

        controller.onClientTick();
        assertEquals(1, body.clicks.size());
        assertEquals(InventoryActionStatus.APPLYING, controller.status().state());
        controller.onClientTick();
        assertEquals(2, body.clicks.size());
        controller.onClientTick();
        assertEquals(InventoryActionStatus.DONE, controller.status().state());
        assertEquals(10, controller.status().moved());
        assertFalse(controller.isActive());
        assertEquals(
                List.of(
                        new InventoryActionPlanner.Click(0, 0, ClickType.PICKUP),
                        new InventoryActionPlanner.Click(9, 0, ClickType.PICKUP)),
                body.clicks);
    }

    @Test
    void dropsOneItemAndCompletes() throws Exception {
        FakeBody body = new FakeBody(
                snapshot(inv(0, "minecraft:cobblestone", 5)),
                snapshot(inv(0, "minecraft:cobblestone", 4)));
        InventoryActionController controller = controller(body);
        controller.startDrop(0, null);
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(InventoryActionStatus.DONE, controller.status().state());
        assertEquals(1, controller.status().dropped());
        assertEquals(
                List.of(new InventoryActionPlanner.Click(0, 0, ClickType.THROW)),
                body.clicks);
    }

    @Test
    void clickFailureRecoversCursorBeforeFailing() throws Exception {
        FakeBody body = new FakeBody(snapshot(inv(0, "minecraft:cobblestone", 10)), snapshot());
        body.failAtClick = 2;
        body.clickFailure = new ClientException(409, "screen_open", "A screen opened");
        InventoryActionController controller = controller(body);
        controller.startMove(0, 9, null);
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(InventoryActionStatus.FAILED, controller.status().state());
        assertEquals("screen_open", controller.status().error());
        assertFalse(controller.isActive());
        assertEquals(3, body.clicks.size());
        assertEquals(
                new InventoryActionPlanner.Click(0, 0, ClickType.PICKUP),
                body.clicks.get(body.clicks.size() - 1));
        assertTrue(body.cursorEmpty);
    }

    @Test
    void dirtyCursorRejectsStart() {
        FakeBody body = new FakeBody(snapshot(inv(0, "minecraft:cobblestone", 10)), snapshot());
        body.cursorEmpty = false;
        InventoryActionController controller = controller(body);
        ClientException failure = assertThrows(
                ClientException.class, () -> controller.startMove(0, 9, null));
        assertEquals(409, failure.httpStatus());
        assertEquals("inventory_busy", failure.code());
        assertFalse(controller.isActive());
    }

    @Test
    void timeoutFailsWithoutLeavingCursor() throws Exception {
        FakeBody body = new FakeBody(snapshot(inv(0, "minecraft:cobblestone", 10)), snapshot());
        InventoryActionController controller = controller(body);
        controller.startMove(0, 9, null);
        controller.onClientTick();
        now.addAndGet(InventoryActionController.MAX_DURATION_MS + 1);
        controller.onClientTick();
        assertEquals(InventoryActionStatus.FAILED, controller.status().state());
        assertEquals("timeout", controller.status().error());
        assertTrue(body.cursorEmpty);
    }

    @Test
    void stopRecoversCursorAndCancels() throws Exception {
        FakeBody body = new FakeBody(snapshot(inv(0, "minecraft:cobblestone", 10)), snapshot());
        InventoryActionController controller = controller(body);
        controller.startMove(0, 9, null);
        controller.onClientTick();
        controller.stop();
        assertEquals(InventoryActionStatus.CANCELLED, controller.status().state());
        assertEquals("stop_requested", controller.status().stopReason());
        assertTrue(body.cursorEmpty);
        assertFalse(controller.isActive());
    }

    @Test
    void verificationMismatchFailsExplicitly() throws Exception {
        FakeBody body = new FakeBody(
                snapshot(inv(0, "minecraft:cobblestone", 10)),
                snapshot(inv(9, "minecraft:cobblestone", 9)));
        InventoryActionController controller = controller(body);
        controller.startMove(0, 9, null);
        controller.onClientTick();
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(InventoryActionStatus.FAILED, controller.status().state());
        assertEquals("move_incomplete", controller.status().error());
    }

    @Test
    void secondStartWhileActiveIsBusy() throws Exception {
        FakeBody body = new FakeBody(snapshot(inv(0, "minecraft:cobblestone", 10)), snapshot());
        InventoryActionController controller = controller(body);
        controller.startMove(0, 9, null);
        ClientException failure = assertThrows(
                ClientException.class, () -> controller.startDrop(1, 1));
        assertEquals(409, failure.httpStatus());
        assertEquals("inventory_busy", failure.code());
    }

    private InventoryActionController controller(FakeBody body) {
        return new InventoryActionController(body, now::get);
    }

    private static InventorySnapshot snapshot(InventorySlot... slots) {
        List<InventorySlot> inventory = new ArrayList<>(36);
        for (int index = 0; index < 36; index++) {
            inventory.add(InventorySlot.empty(index));
        }
        for (InventorySlot slot : slots) {
            inventory.set(slot.slot(), slot);
        }
        return InventorySnapshot.of(0, inventory);
    }

    private static InventorySlot inv(int slot, String id, int count) {
        return new InventorySlot(slot, id, count);
    }

    private static final class FakeBody implements InventoryActionBody {
        private final InventorySnapshot first;
        private final InventorySnapshot after;
        private int snapshotCalls;
        private final List<InventoryActionPlanner.Click> clicks = new ArrayList<>();
        private boolean cursorEmpty = true;
        private int failAtClick = -1;
        private ClientException clickFailure;

        private FakeBody(InventorySnapshot first, InventorySnapshot after) {
            this.first = first;
            this.after = after;
        }

        @Override
        public InventorySnapshot snapshot() {
            snapshotCalls++;
            return snapshotCalls == 1 ? first : after;
        }

        @Override
        public void clickInventorySlot(int inventorySlot, int button, ClickType type) throws ClientException {
            clicks.add(new InventoryActionPlanner.Click(inventorySlot, button, type));
            if (clicks.size() == failAtClick) {
                cursorEmpty = false;
                throw clickFailure;
            }
            if (type == ClickType.PICKUP) {
                cursorEmpty = !cursorEmpty;
            }
        }

        @Override
        public int maxStackSize(int inventorySlot) {
            return 64;
        }

        @Override
        public boolean cursorEmpty() {
            return cursorEmpty;
        }
    }
}
