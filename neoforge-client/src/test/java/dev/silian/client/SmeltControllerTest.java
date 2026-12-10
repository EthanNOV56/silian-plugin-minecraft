package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class SmeltControllerTest {
    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void smeltsWithExistingFurnaceAndReportsInsertedCollected() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(2, 64, 0);
        body.inventoryInput = 6;
        body.inventoryFuel = 8;
        body.resultCount = 3;
        SmeltController controller = controller(body);
        SmeltStatus started = controller.start("minecraft:iron_ore", 3, "minecraft:coal");
        assertEquals(SmeltStatus.OPENING, started.state());
        assertEquals("minecraft:iron_ore", started.input());
        assertEquals("minecraft:coal", started.fuel());
        runTicks(controller, 30);
        SmeltStatus status = controller.status();
        assertEquals(SmeltStatus.ARRIVED, status.state());
        assertEquals(6, status.inserted());
        assertEquals(3, status.collected());
        assertEquals(3, status.requested());
        assertFalse(status.placed());
        assertNull(status.error());
        assertTrue(body.closeCalls > 0);
        assertFalse(body.furnaceMenuOpen);
    }

    @Test
    void terminalSmeltStateCarriesRequestCorrelation() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(2, 64, 0);
        body.inventoryInput = 2;
        body.inventoryFuel = 4;
        body.resultCount = 2;
        List<String> correlations = new ArrayList<>();
        List<SmeltStatus> terminal = new ArrayList<>();
        SmeltController controller = new SmeltController(
                body, now::get, (correlationId, status) -> {
                    correlations.add(correlationId);
                    terminal.add(status);
                });
        controller.start("minecraft:iron_ore", 2, "minecraft:coal", "corr-smelt-1");
        runTicks(controller, 30);
        assertEquals(SmeltStatus.ARRIVED, controller.status().state());
        assertEquals(1, terminal.size());
        assertEquals(SmeltStatus.ARRIVED, terminal.get(0).state());
        assertEquals(List.of("corr-smelt-1"), correlations);
    }

    @Test
    void failsWhenNoFurnaceExistsWithoutPlacingOrMovingItems() throws Exception {
        FakeBody body = new FakeBody();
        body.inventoryInput = 2;
        body.inventoryFuel = 1;
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 2, "minecraft:coal");
        runTicks(controller, 10);
        SmeltStatus status = controller.status();
        assertEquals(SmeltStatus.FAILED, status.state());
        assertEquals("furnace_required", status.error());
        assertEquals("furnace_required", status.stopReason());
        assertFalse(status.placed());
        assertEquals(0, body.openCalls);
        assertFalse(body.furnaceMenuOpen);
        assertEquals(0, body.inputCount, "no input may be inserted without a furnace");
        assertEquals(0, body.fuelCount, "no fuel may be inserted without a furnace");
        assertEquals(0, status.inserted());
        assertEquals(0, status.collected());
    }

    @Test
    void failedFurnaceOpenReportsStationUnavailableWithoutPlacing() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(2, 64, 0);
        body.openWorks = false;
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 1, "minecraft:coal");
        runTicks(controller, SmeltController.OPEN_WAIT_TICKS + 5);
        SmeltStatus status = controller.status();
        assertEquals(SmeltStatus.FAILED, status.state());
        assertEquals(SmeltController.STATION_UNAVAILABLE, status.error());
        assertFalse(status.placed());
        assertTrue(body.openCalls >= 1);
        assertEquals(0, status.inserted());
        assertEquals(0, status.collected());
    }

    @Test
    void rejectsNonSmeltableItemsAndMissingFuel() throws Exception {
        FakeBody notSmeltable = new FakeBody();
        notSmeltable.existing = furnace(1, 64, 0);
        notSmeltable.inventoryInput = 2;
        notSmeltable.smeltable = false;
        SmeltController smeltController = controller(notSmeltable);
        smeltController.start("minecraft:iron_ore", 1, "minecraft:coal");
        runTicks(smeltController, 20);
        assertEquals(SmeltStatus.FAILED, smeltController.status().state());
        assertEquals("not_smeltable", smeltController.status().error());

        FakeBody missingFuel = new FakeBody();
        missingFuel.existing = furnace(1, 64, 0);
        missingFuel.inventoryInput = 2;
        missingFuel.fuelValid = false;
        SmeltController fuelController = controller(missingFuel);
        fuelController.start("minecraft:iron_ore", 1, "minecraft:coal");
        runTicks(fuelController, 20);
        assertEquals(SmeltStatus.FAILED, fuelController.status().state());
        assertEquals("missing_fuel", fuelController.status().error());
    }

    @Test
    void reportsSmeltRejectedWhenVanillaRefusesInput() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(1, 64, 0);
        body.insertInputResult = 0;
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 1, "minecraft:coal");
        runTicks(controller, 20);
        assertEquals(SmeltStatus.FAILED, controller.status().state());
        assertEquals("not_smeltable", controller.status().error());
    }

    @Test
    void reportsSmeltRejectedWhenInputIsMissing() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(1, 64, 0);
        body.inventoryInput = 0;
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 1, "minecraft:coal");
        runTicks(controller, 10);
        assertEquals(SmeltStatus.FAILED, controller.status().state());
        assertEquals("smelt_rejected", controller.status().error());
        assertEquals(0, controller.status().inserted());
    }

    @Test
    void fuelExhaustionFailsWhenInputRemains() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(1, 64, 0);
        body.inventoryInput = 4;
        body.inventoryFuel = 1;
        body.consumeInputOnInsert = false;
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 4, "minecraft:coal");
        runTicks(controller, 6);
        assertEquals(SmeltStatus.SMELTING, controller.status().state());
        body.fuelValid = true;
        body.inventoryFuel = 0;
        body.fuelCount = 0;
        runTicks(controller, 5);
        assertEquals(SmeltStatus.FAILED, controller.status().state());
        assertEquals("fuel_exhausted", controller.status().error());
    }

    @Test
    void collectsWholeResultStackAndCanExceedRequested() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(1, 64, 0);
        body.inventoryInput = 8;
        body.inventoryFuel = 2;
        body.resultCount = 5;
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 2, "minecraft:coal");
        runTicks(controller, 30);
        assertEquals(SmeltStatus.ARRIVED, controller.status().state());
        assertEquals(5, controller.status().collected());
        assertEquals(8, controller.status().inserted());
    }

    @Test
    void inventoryFullFailsInsteadOfSpinning() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(1, 64, 0);
        body.inventoryInput = 2;
        body.inventoryFuel = 2;
        body.resultCount = 2;
        body.collectWorks = false;
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 2, "minecraft:coal");
        runTicks(controller, 20);
        assertEquals(SmeltStatus.FAILED, controller.status().state());
        assertEquals("inventory_full", controller.status().error());
    }

    @Test
    void finishesAfterInputIsGoneAndIdleForFortyTicks() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(1, 64, 0);
        body.inventoryInput = 2;
        body.inventoryFuel = 1;
        body.resultCount = 1;
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 5, "minecraft:coal");
        runTicks(controller, 6);
        assertEquals(SmeltStatus.SMELTING, controller.status().state());
        assertEquals(1, controller.status().collected());
        body.inputCount = 0;
        body.inventoryInput = 0;
        body.resultCount = 0;
        runTicks(controller, 50);
        SmeltStatus status = controller.status();
        assertEquals(SmeltStatus.ARRIVED, status.state());
        assertEquals("input_empty", status.stopReason());
        assertEquals(1, status.collected());
        assertFalse(status.lit());
    }

    @Test
    void timeoutFailsTheOperation() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(1, 64, 0);
        SmeltController controller = controller(body);
        controller.start("minecraft:iron_ore", 1, "minecraft:coal");
        controller.onClientTick();
        now.addAndGet(SmeltController.MAX_DURATION_MS + 1);
        controller.onClientTick();
        assertEquals(SmeltStatus.FAILED, controller.status().state());
        assertEquals("timeout", controller.status().error());
    }

    @Test
    void cancellationHazardStopAndDisconnectAreTerminal() throws Exception {
        FakeBody screenClosed = new FakeBody();
        screenClosed.existing = furnace(1, 64, 0);
        screenClosed.inventoryInput = 2;
        screenClosed.inventoryFuel = 2;
        SmeltController screenController = controller(screenClosed);
        screenController.start("minecraft:iron_ore", 1, "minecraft:coal");
        runTicks(screenController, 3);
        screenClosed.cancellation = "screen_closed";
        screenController.onClientTick();
        assertEquals(SmeltStatus.CANCELLED, screenController.status().state());
        assertEquals("screen_closed", screenController.status().error());

        FakeBody damaged = new FakeBody();
        damaged.existing = furnace(1, 64, 0);
        SmeltController damagedController = controller(damaged);
        damagedController.start("minecraft:iron_ore", 1, "minecraft:coal");
        damaged.hazard = "damaged";
        damagedController.onClientTick();
        assertEquals(SmeltStatus.FAILED, damagedController.status().state());
        assertEquals("damaged", damagedController.status().error());

        FakeBody stopped = new FakeBody();
        stopped.existing = furnace(1, 64, 0);
        SmeltController stopController = controller(stopped);
        stopController.start("minecraft:iron_ore", 1, "minecraft:coal");
        stopController.stop();
        assertEquals(SmeltStatus.CANCELLED, stopController.status().state());
        assertEquals("stop_requested", stopController.status().stopReason());

        FakeBody disconnected = new FakeBody();
        disconnected.existing = furnace(1, 64, 0);
        SmeltController disconnectController = controller(disconnected);
        disconnectController.start("minecraft:iron_ore", 1, "minecraft:coal");
        disconnectController.disconnect();
        assertEquals(SmeltStatus.DISCONNECTED, disconnectController.status().state());
        assertEquals("connection_lost", disconnectController.status().error());
    }

    @Test
    void validationAndSingleFlight() throws Exception {
        FakeBody body = new FakeBody();
        body.existing = furnace(1, 64, 0);
        SmeltController controller = controller(body);
        ClientException badItem = org.junit.jupiter.api.Assertions.assertThrows(
                ClientException.class, () -> controller.start("Iron Ore", 1, "minecraft:coal"));
        assertEquals(400, badItem.httpStatus());
        assertEquals("invalid_item", badItem.code());
        ClientException badFuel = org.junit.jupiter.api.Assertions.assertThrows(
                ClientException.class, () -> controller.start("minecraft:iron_ore", 1, "Coal"));
        assertEquals("invalid_item", badFuel.code());
        ClientException badCount = org.junit.jupiter.api.Assertions.assertThrows(
                ClientException.class, () -> controller.start("minecraft:iron_ore", 65, "minecraft:coal"));
        assertEquals("invalid_count", badCount.code());

        controller.start("minecraft:iron_ore", 1, "minecraft:coal");
        ClientException busy = org.junit.jupiter.api.Assertions.assertThrows(
                ClientException.class, () -> controller.start("minecraft:iron_ore", 1, "minecraft:coal"));
        assertEquals(409, busy.httpStatus());
        assertEquals("smelt_busy", busy.code());
    }

    private SmeltController controller(FakeBody body) {
        return new SmeltController(body, now::get);
    }

    private void runTicks(SmeltController controller, int ticks) {
        for (int i = 0; i < ticks; i++) {
            controller.onClientTick();
        }
    }

    private static StationPlacement furnace(int x, int y, int z) {
        return new StationPlacement(x, y, z, Direction.UP, x, y, z);
    }

    private static final class FakeBody implements SmeltBody {
        private String cancellation;
        private String hazard;
        private boolean playerReady = true;
        private boolean furnaceMenuOpen;
        private StationPlacement existing;
        private int openCalls;
        private int closeCalls;
        private boolean aimStationSucceeds = true;
        private boolean openWorks = true;
        private boolean smeltable = true;
        private boolean fuelValid = true;
        private int inventoryInput;
        private int inventoryFuel;
        private int inputCount;
        private int fuelCount;
        private int resultCount;
        private boolean consumeInputOnInsert;
        private int insertInputResult = Integer.MIN_VALUE;
        private int insertFuelResult = Integer.MIN_VALUE;
        private boolean collectWorks = true;
        private boolean lit;
        private float litProgress;
        private float cookProgress;

        @Override
        public String cancellationReason(boolean expectScreen) {
            return cancellation;
        }

        @Override
        public String hazardReason() {
            return hazard;
        }

        @Override
        public boolean playerReady() {
            return playerReady;
        }

        @Override
        public void clearInput() {
            // no-op
        }

        @Override
        public boolean furnaceMenuOpen() {
            return furnaceMenuOpen;
        }

        @Override
        public void closeFurnaceMenu() {
            closeCalls++;
            furnaceMenuOpen = false;
        }

        @Override
        public StationPlacement findExistingStation(String blockItemId) {
            return existing;
        }

        @Override
        public boolean aimStation(StationPlacement placement) {
            return aimStationSucceeds;
        }

        @Override
        public void openStation(StationPlacement placement) {
            openCalls++;
            if (openWorks) {
                furnaceMenuOpen = true;
            }
        }

        @Override
        public int inputSlot() {
            return 0;
        }

        @Override
        public int fuelSlot() {
            return 1;
        }

        @Override
        public int resultSlot() {
            return 2;
        }

        @Override
        public int slotCount(int slot) {
            return switch (slot) {
                case 0 -> inputCount;
                case 1 -> fuelCount;
                case 2 -> resultCount;
                default -> 0;
            };
        }

        @Override
        public boolean resultPresent() {
            return resultCount > 0;
        }

        @Override
        public boolean slotItemMatches(int slot, String itemId) {
            return slot == 0;
        }

        @Override
        public boolean smeltable(String itemId) {
            return smeltable;
        }

        @Override
        public boolean fuel(String itemId) {
            return fuelValid;
        }

        @Override
        public int insertInput(String itemId) {
            if (insertInputResult != Integer.MIN_VALUE) {
                return insertInputResult;
            }
            if (inventoryInput <= 0) {
                return -1;
            }
            int moved = inventoryInput;
            inventoryInput = 0;
            if (!consumeInputOnInsert) {
                inputCount += moved;
            }
            return moved;
        }

        @Override
        public int insertFuel(String itemId) {
            if (insertFuelResult != Integer.MIN_VALUE) {
                return insertFuelResult;
            }
            if (inventoryFuel <= 0) {
                return -1;
            }
            int moved = inventoryFuel;
            inventoryFuel = 0;
            fuelCount += moved;
            return moved;
        }

        @Override
        public int collectResult() {
            if (!collectWorks || resultCount <= 0) {
                return 0;
            }
            int moved = resultCount;
            resultCount = 0;
            return moved;
        }

        @Override
        public float litProgress() {
            return litProgress;
        }

        @Override
        public float burnProgress() {
            return cookProgress;
        }

        @Override
        public boolean lit() {
            return lit;
        }

        @Override
        public int freeSlots() {
            return 10;
        }
    }
}
