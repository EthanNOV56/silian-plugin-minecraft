package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class EquipControllerTest {
    private static final String PICKAXE = "minecraft:stone_pickaxe";

    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void movesItemThenSelectsHotbarSlotOneStepPerTick() throws Exception {
        FakeInventoryBody body = new FakeInventoryBody(mainItemSnapshot());
        EquipController controller = controller(body);
        EquipStatus started = controller.equip(PICKAXE);
        assertEquals(EquipStatus.APPLYING, started.state());
        assertEquals(PICKAXE, started.item());
        assertEquals(0, started.slot());
        assertTrue(body.clicks.isEmpty());
        assertTrue(body.selected.isEmpty());

        controller.onClientTick();
        assertEquals(List.of(12), body.clicks);
        assertEquals(EquipStatus.APPLYING, controller.status().state());

        controller.onClientTick();
        assertEquals(List.of(12, 36), body.clicks);
        assertTrue(body.selected.isEmpty());

        controller.onClientTick();
        assertEquals(List.of(0), body.selected);
        assertEquals(EquipStatus.DONE, controller.status().state());
        assertFalse(controller.isActive());
    }

    @Test
    void hotbarItemIsSelectedWithoutContainerClicks() throws Exception {
        FakeInventoryBody body = new FakeInventoryBody(snapshot(
                0,
                new InventorySlot(2, PICKAXE, 1)));
        EquipController controller = controller(body);
        controller.equip(PICKAXE);
        controller.onClientTick();
        assertTrue(body.clicks.isEmpty());
        assertEquals(List.of(2), body.selected);
        assertEquals(EquipStatus.DONE, controller.status().state());
    }

    @Test
    void missingItemFailsWithoutStarting() {
        FakeInventoryBody body = new FakeInventoryBody(snapshot(0));
        EquipController controller = controller(body);
        ClientException failure = assertThrows(ClientException.class, () -> controller.equip(PICKAXE));
        assertEquals(409, failure.httpStatus());
        assertEquals(EquipPlanner.ITEM_NOT_FOUND, failure.code());
        assertFalse(controller.isActive());
        assertEquals(EquipStatus.IDLE, controller.status().state());
    }

    @Test
    void invalidItemIdIsRejected() {
        FakeInventoryBody body = new FakeInventoryBody(mainItemSnapshot());
        EquipController controller = controller(body);
        ClientException failure = assertThrows(ClientException.class, () -> controller.equip("Not An Item"));
        assertEquals(400, failure.httpStatus());
        assertEquals("invalid_item", failure.code());
    }

    @Test
    void singleFlightRejectsSecondEquip() throws Exception {
        FakeInventoryBody body = new FakeInventoryBody(mainItemSnapshot());
        EquipController controller = controller(body);
        controller.equip(PICKAXE);
        ClientException busy = assertThrows(ClientException.class, () -> controller.equip(PICKAXE));
        assertEquals(409, busy.httpStatus());
        assertEquals("equip_busy", busy.code());
    }

    @Test
    void clickFailureBecomesTerminalFailure() throws Exception {
        FakeInventoryBody body = new FakeInventoryBody(mainItemSnapshot());
        body.clickFailure = new ClientException(409, "screen_open", "Screen is open");
        EquipController controller = controller(body);
        controller.equip(PICKAXE);
        controller.onClientTick();
        assertEquals(EquipStatus.FAILED, controller.status().state());
        assertEquals("screen_open", controller.status().error());
    }

    @Test
    void timeoutAndResetAreTerminal() throws Exception {
        FakeInventoryBody body = new FakeInventoryBody(mainItemSnapshot());
        EquipController controller = controller(body);
        controller.equip(PICKAXE);
        now.addAndGet(EquipController.MAX_DURATION_MS + 1);
        controller.onClientTick();
        assertEquals(EquipStatus.FAILED, controller.status().state());
        assertEquals("equip_timeout", controller.status().error());

        controller.reset();
        assertEquals(EquipStatus.IDLE, controller.status().state());
        assertFalse(controller.isActive());
    }

    private EquipController controller(FakeInventoryBody body) {
        return new EquipController(body, now::get);
    }

    private static InventorySnapshot mainItemSnapshot() {
        return snapshot(0, new InventorySlot(12, PICKAXE, 1));
    }

    private static InventorySnapshot snapshot(int selected, InventorySlot... extra) {
        List<InventorySlot> inventory = InventoryStatusTest.emptyInventory();
        for (InventorySlot slot : extra) {
            inventory.set(slot.slot(), slot);
        }
        return new InventorySnapshot(selected, inventory, List.of(), List.of());
    }

    private static final class FakeInventoryBody implements InventoryBody {
        private final InventorySnapshot snapshot;
        private final List<Integer> clicks = new ArrayList<>();
        private final List<Integer> selected = new ArrayList<>();
        private ClientException clickFailure;

        private FakeInventoryBody(InventorySnapshot snapshot) {
            this.snapshot = snapshot;
        }

        @Override
        public InventorySnapshot snapshot() {
            return snapshot;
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
    }
}
