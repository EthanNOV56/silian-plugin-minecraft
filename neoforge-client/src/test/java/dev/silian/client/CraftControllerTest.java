package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class CraftControllerTest {
    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void craftsWithInventoryRecipeBookAndReportsActualCount() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 5, true));
        body.craftsAvailable = 2;
        CraftController controller = controller(body);
        CraftStatus started = controller.start("minecraft:stick", 5, "auto");
        assertEquals(CraftStatus.PREPARING, started.state());
        runTicks(controller, 20);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.ARRIVED, status.state());
        assertEquals(8, status.crafted());
        assertEquals(5, status.requested());
        assertEquals(CraftStatus.STATION_INVENTORY, status.station());
        assertEquals(CraftStatus.METHOD_RECIPE_BOOK, status.method());
        assertTrue(status.recipeKnown());
        assertFalse(status.placed());
        assertFalse(status.equipped());
        assertNull(status.error());
        assertEquals(0, body.openCalls);
        assertFalse(controller.isActive());
        assertFalse(body.placeAllCalls.isEmpty());
        assertTrue(body.placeAllCalls.stream().noneMatch(Boolean::booleanValue));
        assertEquals(2, body.placeRecipeCalls);
    }

    @Test
    void planksRequestedFourteenWithNineLogsDoesNotCraftWholeStack() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:planks", "minecraft:oak_planks", 4, 14, true));
        body.craftsAvailable = 9;
        CraftController controller = controller(body);
        controller.start("minecraft:planks", 14, "auto");
        runTicks(controller, 120);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.ARRIVED, status.state());
        assertTrue(status.crafted() >= 14, "crafted=" + status.crafted());
        assertTrue(status.crafted() <= 16, "crafted=" + status.crafted());
        assertTrue(status.crafted() != 36, "created from all 9 logs");
        assertEquals(5, body.craftsAvailable);
        assertEquals(4, body.placeRecipeCalls);
        assertTrue(body.placeAllCalls.stream().noneMatch(Boolean::booleanValue));
    }

    @Test
    void sticksRequestedEightStopAtEight() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 8, true));
        body.craftsAvailable = 9;
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 8, "auto");
        runTicks(controller, 80);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.ARRIVED, status.state());
        assertEquals(8, status.crafted());
        assertTrue(status.crafted() <= 12);
        assertEquals(2, body.placeRecipeCalls);
        assertTrue(body.placeAllCalls.stream().noneMatch(Boolean::booleanValue));
    }

    @Test
    void manualFallbackAlsoStopsWithinRequestedCount() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:planks", "minecraft:oak_planks", 4, 14, true));
        body.recipeBookWorks = false;
        body.manualSteps = List.of(CraftClick.pickup(9), CraftClick.rightClick(1));
        CraftController controller = controller(body);
        controller.start("minecraft:planks", 14, "auto");
        runTicks(controller, 240);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.ARRIVED, status.state());
        assertEquals(CraftStatus.METHOD_MANUAL, status.method());
        assertEquals(16, status.crafted());
        assertEquals(8, body.manualClicks);
        assertTrue(body.placeAllCalls.stream().noneMatch(Boolean::booleanValue));
    }

    @Test
    void planksSticksAndTableSequenceKeepsMaterialsWithoutMissing() throws Exception {
        SequencedBody body = new SequencedBody();
        body.inventory.put("minecraft:oak_log", 9);
        CraftController controller = controller(body);

        controller.start("minecraft:planks", 14, "auto");
        runTicks(controller, 120);
        CraftStatus planks = controller.status();
        assertEquals(CraftStatus.ARRIVED, planks.state());
        assertEquals(16, planks.crafted());
        assertEquals(5, body.count("minecraft:oak_log"));
        assertEquals(16, body.count("minecraft:oak_planks"));

        controller.start("minecraft:stick", 8, "auto");
        runTicks(controller, 120);
        CraftStatus sticks = controller.status();
        assertEquals(CraftStatus.ARRIVED, sticks.state());
        assertEquals(8, sticks.crafted());
        assertEquals(12, body.count("minecraft:oak_planks"));
        assertEquals(8, body.count("minecraft:stick"));

        controller.start("minecraft:crafting_table", 1, "auto");
        runTicks(controller, 120);
        CraftStatus table = controller.status();
        assertEquals(CraftStatus.ARRIVED, table.state());
        assertEquals(1, table.crafted());
        assertEquals(8, body.count("minecraft:oak_planks"));
        assertEquals(1, body.count("minecraft:crafting_table"));
        assertTrue(body.placeAllCalls.stream().noneMatch(Boolean::booleanValue));
        assertEquals(7, body.placeRecipeCalls);
    }

    @Test
    void fallsBackToManualRecipeWhenRecipeBookPlacementDoesNotFill() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 4, true));
        body.recipeBookWorks = false;
        body.manualSteps = List.of(CraftClick.pickup(9), CraftClick.rightClick(1), CraftClick.rightClick(2));
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 4, "auto");
        runTicks(controller, 60);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.ARRIVED, status.state());
        assertEquals(CraftStatus.METHOD_MANUAL, status.method());
        assertEquals(4, status.crafted());
        assertTrue(body.manualClicks > 0);
    }

    @Test
    void requiresExistingCraftingTableAndDoesNotPlaceOrEquip() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:wooden_pickaxe",
                "minecraft:wooden_pickaxe",
                1,
                1,
                true,
                CraftStatus.STATION_TABLE));
        body.craftsAvailable = 1;
        CraftController controller = controller(body);
        controller.start("minecraft:wooden_pickaxe", 1, "auto");
        runTicks(controller, 20);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.FAILED, status.state());
        assertEquals(CraftPlanner.CRAFTING_TABLE_REQUIRED, status.error());
        assertEquals(CraftPlanner.CRAFTING_TABLE_REQUIRED, status.stopReason());
        assertEquals(CraftController.STATION_ITEM, status.missing());
        assertFalse(status.placed());
        assertFalse(status.equipped());
        assertEquals(0, status.crafted());
        assertEquals(0, body.openCalls);
        assertEquals(1, body.findExistingCalls, "only the read-only station scan may run");
        assertEquals(0, body.clickedSlots.size(), "no inventory/world mutation without a station");
        assertFalse(body.craftingMenuOpen);
        assertFalse(controller.isActive());
    }

    @Test
    void explicitTableStationAlsoRequiresAnExistingTable() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:stick", "minecraft:stick", 4, 4, true, CraftStatus.STATION_TABLE));
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 4, "table");
        runTicks(controller, 5);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.FAILED, status.state());
        assertEquals(CraftPlanner.CRAFTING_TABLE_REQUIRED, status.error());
        assertEquals(0, body.openCalls);
        assertEquals(1, body.findExistingCalls);
        assertFalse(status.placed());
        assertFalse(status.equipped());
    }

    @Test
    void reusesNearbyCraftingTable() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:wooden_axe",
                "minecraft:wooden_axe",
                1,
                1,
                true,
                CraftStatus.STATION_TABLE));
        body.existing = new StationPlacement(2, 64, 0, Direction.UP, 2, 64, 0);
        body.craftsAvailable = 1;
        CraftController controller = controller(body);
        controller.start("minecraft:wooden_axe", 1, "auto");
        runTicks(controller, 60);
        assertEquals(CraftStatus.ARRIVED, controller.status().state());
        assertFalse(controller.status().placed());
        assertFalse(controller.status().equipped());
        assertTrue(body.openCalls >= 1);
    }

    @Test
    void opensExistingTableButLeavesCraftedToolInTheInventory() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:stone_axe",
                "minecraft:stone_axe",
                1,
                1,
                true,
                CraftStatus.STATION_TABLE));
        body.existing = new StationPlacement(2, 64, 0, Direction.UP, 2, 64, 0);
        body.craftsAvailable = 1;
        CraftController controller = controller(body);
        controller.start("minecraft:stone_axe", 1, "auto");
        runTicks(controller, 60);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.ARRIVED, status.state());
        assertFalse(status.placed());
        assertFalse(status.equipped());
        assertEquals(1, status.crafted());
        assertTrue(body.openCalls >= 1);
        assertTrue(body.clickedSlots.isEmpty(), "crafting must not move the result into a hand slot");
    }

    @Test
    void failedTableOpenReportsStationUnavailableWithoutPlacing() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:wooden_axe",
                "minecraft:wooden_axe",
                1,
                1,
                true,
                CraftStatus.STATION_TABLE));
        body.existing = new StationPlacement(2, 64, 0, Direction.UP, 2, 64, 0);
        body.openWorks = false;
        CraftController controller = controller(body);
        controller.start("minecraft:wooden_axe", 1, "auto");
        runTicks(controller, CraftController.OPEN_WAIT_TICKS + 5);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.FAILED, status.state());
        assertEquals("station_unavailable", status.error());
        assertFalse(status.placed());
        assertTrue(body.openCalls >= 1);
        assertEquals(0, status.crafted());
    }

    @Test
    void reusesTheSameExistingTableForConsecutiveThreeByThreeCrafts() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:stone_pickaxe",
                "minecraft:stone_pickaxe",
                1,
                1,
                true,
                CraftStatus.STATION_TABLE));
        body.existing = new StationPlacement(2, 64, 0, Direction.UP, 2, 64, 0);
        body.craftsAvailable = 1;
        CraftController controller = controller(body);
        controller.start("minecraft:stone_pickaxe", 1, "auto");
        runTicks(controller, 80);
        assertEquals(CraftStatus.ARRIVED, controller.status().state());
        assertFalse(controller.status().placed());

        body.selection = selection(
                "minecraft:furnace", "minecraft:furnace", 1, 1, true, CraftStatus.STATION_TABLE);
        body.craftsAvailable = 1;
        controller.start("minecraft:furnace", 1, "auto");
        runTicks(controller, 80);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.ARRIVED, status.state());
        assertFalse(status.placed());
        assertEquals(1, status.crafted());
        assertNull(status.error());
        assertTrue(body.findExistingCalls >= 2);
    }

    @Test
    void missingMaterialsAndUnavailableRecipesFailImmediately() throws Exception {
        FakeBody missing = new FakeBody(errorSelection(
                "minecraft:stone_pickaxe", CraftPlanner.MISSING_MATERIALS, "minecraft:stick"));
        CraftController missingController = controller(missing);
        CraftStatus failed = missingController.start("minecraft:stone_pickaxe", 1, "auto");
        assertEquals(CraftStatus.FAILED, failed.state());
        assertEquals(CraftPlanner.MISSING_MATERIALS, failed.error());
        assertEquals("minecraft:stick", failed.missing());
        assertFalse(missingController.isActive());

        FakeBody unavailable = new FakeBody(errorSelection(
                "minecraft:iron_pickaxe", CraftPlanner.RECIPE_UNAVAILABLE, null));
        CraftController unavailableController = controller(unavailable);
        CraftStatus unavailableStatus = unavailableController.start("minecraft:iron_pickaxe", 1, "auto");
        assertEquals(CraftStatus.FAILED, unavailableStatus.state());
        assertEquals(CraftPlanner.RECIPE_UNAVAILABLE, unavailableStatus.error());
        assertFalse(unavailableController.isActive());
    }

    @Test
    void terminalCraftStatusIsReportedToDiagnostics() throws Exception {
        List<CraftStatus> events = new ArrayList<>();
        List<String> correlations = new ArrayList<>();
        FakeBody body = new FakeBody(errorSelection(
                "minecraft:iron_pickaxe", CraftPlanner.RECIPE_UNAVAILABLE, null));
        CraftController controller = new CraftController(
                body, now::get, (correlationId, status) -> {
                    correlations.add(correlationId);
                    events.add(status);
                });
        controller.start("minecraft:iron_pickaxe", 1, "auto", "corr-craft-1");
        assertEquals(1, events.size());
        assertEquals(List.of("corr-craft-1"), correlations);
        assertEquals(CraftStatus.FAILED, events.get(0).state());
        assertEquals(CraftPlanner.RECIPE_UNAVAILABLE, events.get(0).error());
        assertEquals(CraftPlanner.RECIPE_UNAVAILABLE, events.get(0).stopReason());
    }

    @Test
    void timeoutFailsTheOperation() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:stick",
                "minecraft:stick",
                4,
                4,
                true,
                CraftStatus.STATION_TABLE));
        body.existing = new StationPlacement(1, 63, 0, Direction.UP, 1, 64, 0);
        body.aimStationSucceeds = false;
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 4, "auto");
        controller.onClientTick();
        now.addAndGet(CraftController.MAX_DURATION_MS + 1);
        controller.onClientTick();
        assertEquals(CraftStatus.FAILED, controller.status().state());
        assertEquals("timeout", controller.status().error());
        assertFalse(controller.status().placed());
    }

    @Test
    void ownerScreenCloseAndStopCancelWithoutHanging() throws Exception {
        FakeBody screenClosed = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 4, true));
        screenClosed.craftsAvailable = 10;
        CraftController screenController = controller(screenClosed);
        screenController.start("minecraft:stick", 4, "auto");
        runTicks(screenController, 2);
        screenClosed.cancellation = "screen_closed";
        screenController.onClientTick();
        assertEquals(CraftStatus.CANCELLED, screenController.status().state());
        assertEquals("screen_closed", screenController.status().error());

        FakeBody stopped = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 4, true));
        CraftController stopController = controller(stopped);
        stopController.start("minecraft:stick", 4, "auto");
        stopController.stop();
        assertEquals(CraftStatus.CANCELLED, stopController.status().state());
        assertEquals("stop_requested", stopController.status().stopReason());

        FakeBody disconnected = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 4, true));
        CraftController disconnectController = controller(disconnected);
        disconnectController.start("minecraft:stick", 4, "auto");
        disconnectController.disconnect();
        assertEquals(CraftStatus.DISCONNECTED, disconnectController.status().state());
        assertEquals("connection_lost", disconnectController.status().error());
    }

    @Test
    void stalledResultMovesReportInventoryFull() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 1, true));
        body.resultAlwaysPresent = true;
        body.inventoryFull = true;
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 1, "auto");
        runTicks(controller, 40);
        assertEquals(CraftStatus.FAILED, controller.status().state());
        assertEquals("inventory_full", controller.status().error());
    }

    @Test
    void clearsTheTwoByTwoGridBeforeFinishing() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 1, true));
        body.craftsAvailable = 1;
        body.leaveGridFilled = true;
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 1, "auto");
        runTicks(controller, 40);
        assertEquals(CraftStatus.ARRIVED, controller.status().state());
        assertTrue(body.quickMoveClicks > 0);
        assertTrue(body.gridEmpty);
    }

    @Test
    void missingExistingTableReportsCraftingTableRequiredAndMissing() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:wooden_pickaxe",
                "minecraft:wooden_pickaxe",
                1,
                1,
                true,
                CraftStatus.STATION_TABLE));
        CraftController controller = controller(body);
        controller.start("minecraft:wooden_pickaxe", 1, "auto");
        runTicks(controller, 10);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.FAILED, status.state());
        assertEquals(CraftPlanner.CRAFTING_TABLE_REQUIRED, status.error());
        assertEquals(CraftPlanner.CRAFTING_TABLE_REQUIRED, status.stopReason());
        assertEquals(CraftController.STATION_ITEM, status.missing());
        assertEquals(0, body.openCalls);
        assertTrue(body.clickedSlots.isEmpty());
        assertFalse(status.placed());
        assertFalse(status.equipped());
    }

    @Test
    void foreignScreenCancelsWithExplicitTerminalFields() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 4, true));
        body.cancellation = "screen_open";
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 4, "auto");
        controller.onClientTick();
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.CANCELLED, status.state());
        assertEquals("screen_open", status.error());
        assertEquals("screen_open", status.stopReason());
        assertFalse(controller.isActive());
    }

    @Test
    void validationAndSingleFlight() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 1, true));
        CraftController controller = controller(body);
        ClientException badItem = org.junit.jupiter.api.Assertions.assertThrows(
                ClientException.class, () -> controller.start("Stick", 1, "auto"));
        assertEquals(400, badItem.httpStatus());
        assertEquals("invalid_item", badItem.code());
        ClientException badCount = org.junit.jupiter.api.Assertions.assertThrows(
                ClientException.class, () -> controller.start("minecraft:stick", 0, "auto"));
        assertEquals("invalid_count", badCount.code());
        ClientException badStation = org.junit.jupiter.api.Assertions.assertThrows(
                ClientException.class, () -> controller.start("minecraft:stick", 1, "furnace"));
        assertEquals("invalid_station", badStation.code());

        controller.start("minecraft:stick", 1, "auto");
        ClientException busy = org.junit.jupiter.api.Assertions.assertThrows(
                ClientException.class, () -> controller.start("minecraft:stick", 1, "auto"));
        assertEquals(409, busy.httpStatus());
        assertEquals("craft_busy", busy.code());
    }

    @Test
    void dirtyCursorIsParkedBeforeTheCraftStarts() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 4, true));
        body.craftsAvailable = 1;
        body.cursorItem = "minecraft:oak_planks";
        CraftController controller = controller(body);
        CraftStatus started = controller.start("minecraft:stick", 4, "auto");
        assertEquals(CraftStatus.PREPARING, started.state());
        assertTrue(body.cursorEmpty(), "start must park a carried stack");
        assertEquals(1, body.parkedCursorClicks);
        runTicks(controller, 40);
        assertEquals(CraftStatus.ARRIVED, controller.status().state());
        assertEquals(0, body.craftsStartedWithDirtyCursor);
    }

    @Test
    void cursorThatCannotBeParkedFailsBeforeCrafting() throws Exception {
        FakeBody body = new FakeBody(selection("minecraft:stick", "minecraft:stick", 4, 4, true));
        body.cursorItem = "minecraft:oak_planks";
        body.inventoryHasEmptySlot = false;
        body.closeClearsCursor = false;
        CraftController controller = controller(body);
        CraftStatus status = controller.start("minecraft:stick", 4, "auto");
        assertEquals(CraftStatus.FAILED, status.state());
        assertEquals("cursor_occupied", status.error());
        assertEquals("cursor_occupied", status.stopReason());
        assertFalse(controller.isActive());
        assertEquals(0, body.placeRecipeCalls);
    }

    @Test
    void failedManualCraftClearsCursorAndGrid() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:stick", "minecraft:stick", 4, 4, false));
        body.recipeBookWorks = false;
        body.manualSteps = List.of(CraftClick.pickup(9), CraftClick.rightClick(1));
        body.dirtyCursorOnManual = true;
        body.manualNeverProducesResult = true;
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 4, "auto");
        runTicks(controller, 80);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.FAILED, status.state());
        assertEquals("craft_rejected", status.error());
        assertEquals("craft_rejected", status.stopReason());
        assertTrue(body.cursorEmpty(), "terminal failure must park the carried stack");
        assertTrue(body.gridEmpty, "terminal failure must clear the crafting grid");
        assertTrue(body.quickMoveClicks > 0);
        assertTrue(body.parkedCursorClicks > 0);
    }

    @Test
    void firstFailedCraftDoesNotPoisonTheSecondCraft() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:stick", "minecraft:stick", 4, 4, false));
        body.recipeBookWorks = false;
        body.manualSteps = List.of(CraftClick.pickup(9), CraftClick.rightClick(1));
        body.dirtyCursorOnManual = true;
        body.manualNeverProducesResult = true;
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 4, "auto");
        runTicks(controller, 80);
        assertEquals(CraftStatus.FAILED, controller.status().state());

        body.selection = selection("minecraft:stick", "minecraft:stick", 4, 4, true);
        body.recipeBookWorks = true;
        body.manualNeverProducesResult = false;
        body.dirtyCursorOnManual = false;
        body.craftsAvailable = 1;
        controller.start("minecraft:stick", 4, "auto");
        runTicks(controller, 40);
        CraftStatus second = controller.status();
        assertEquals(CraftStatus.ARRIVED, second.state());
        assertEquals(4, second.crafted());
        assertNull(second.error());
        assertEquals(0, body.craftsStartedWithDirtyCursor, "second craft must start on a clean cursor");
    }

    @Test
    void runtimeMissingMaterialsKeepTheRealMissingDetail() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:stick", "minecraft:stick", 4, 4, false));
        body.recipeBookWorks = false;
        body.missingManualIngredients = true;
        CraftController controller = controller(body);
        controller.start("minecraft:stick", 4, "auto");
        runTicks(controller, 20);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.FAILED, status.state());
        assertEquals(CraftPlanner.MISSING_MATERIALS, status.error());
        assertEquals(CraftPlanner.MISSING_MATERIALS, status.stopReason());
        assertEquals("minecraft:oak_planks", status.missing());
        assertFalse(controller.isActive());
    }

    @Test
    void failedCraftKeepsExistingTableUsableForRetry() throws Exception {
        FakeBody body = new FakeBody(selection(
                "minecraft:stone_pickaxe",
                "minecraft:stone_pickaxe",
                1,
                1,
                true,
                CraftStatus.STATION_TABLE));
        body.existing = new StationPlacement(1, 64, 0, Direction.UP, 1, 64, 0);
        body.craftsAvailable = 1;
        body.resultAlwaysPresent = true;
        body.inventoryFull = true;
        CraftController controller = controller(body);
        controller.start("minecraft:stone_pickaxe", 1, "auto");
        runTicks(controller, 80);
        assertEquals(CraftStatus.FAILED, controller.status().state());
        assertEquals("inventory_full", controller.status().error());

        // The existing table is still in the world and must be reused; the
        // controller must not place or consume a table item for the retry.
        body.selection = selection(
                "minecraft:furnace", "minecraft:furnace", 1, 1, true, CraftStatus.STATION_TABLE);
        body.craftsAvailable = 1;
        body.resultAlwaysPresent = false;
        body.inventoryFull = false;
        controller.start("minecraft:furnace", 1, "auto");
        runTicks(controller, 80);
        CraftStatus status = controller.status();
        assertEquals(CraftStatus.ARRIVED, status.state());
        assertFalse(status.placed());
        assertEquals(1, status.crafted());
    }

    @Test
    void continuousBootstrapSequenceUsesExplicitlyPlacedTable() throws Exception {
        WorkbenchSequenceBody body = new WorkbenchSequenceBody();
        body.inventory.put("minecraft:oak_log", 9);
        CraftController controller = controller(body);

        controller.start("minecraft:planks", 16, "auto");
        runTicks(controller, 120);
        CraftStatus planks = controller.status();
        assertEquals(CraftStatus.ARRIVED, planks.state(), planks.toString());
        assertEquals(16, planks.crafted());
        assertEquals(5, body.count("minecraft:oak_log"));
        assertEquals(16, body.count("minecraft:oak_planks"));

        controller.start("minecraft:crafting_table", 1, "auto");
        runTicks(controller, 120);
        CraftStatus table = controller.status();
        assertEquals(CraftStatus.ARRIVED, table.state(), table.toString());
        assertEquals(1, table.crafted());
        assertEquals(12, body.count("minecraft:oak_planks"));
        assertEquals(1, body.count("minecraft:crafting_table"));

        controller.start("minecraft:stick", 4, "auto");
        runTicks(controller, 120);
        CraftStatus sticks = controller.status();
        assertEquals(CraftStatus.ARRIVED, sticks.state(), sticks.toString());
        assertEquals(4, sticks.crafted());
        assertEquals(10, body.count("minecraft:oak_planks"));
        assertEquals(4, body.count("minecraft:stick"));

        // The owner explicitly places the crafted table (or uses the generic
        // /v1/block/place primitive); the craft controller itself never does.
        body.tablePlaced = true;
        body.inventory.merge("minecraft:crafting_table", -1, Integer::sum);

        controller.start("minecraft:wooden_pickaxe", 1, "auto");
        runTicks(controller, 120);
        CraftStatus pickaxe = controller.status();
        assertEquals(CraftStatus.ARRIVED, pickaxe.state(), pickaxe.toString());
        assertEquals(1, pickaxe.crafted());
        assertEquals(CraftStatus.STATION_TABLE, pickaxe.station());
        assertFalse(pickaxe.placed());
        assertFalse(pickaxe.equipped());
        assertEquals(7, body.count("minecraft:oak_planks"));
        assertEquals(2, body.count("minecraft:stick"));
        assertEquals(0, body.count("minecraft:crafting_table"));
        assertEquals(1, body.count("minecraft:wooden_pickaxe"));
        assertEquals(0, body.dirtyCursorStarts);
        assertTrue(body.menuClosed);
        assertTrue(body.gridEmpty());
    }

    private CraftController controller(CraftBody body) {
        return new CraftController(body, now::get);
    }

    private void runTicks(CraftController controller, int ticks) {
        for (int i = 0; i < ticks; i++) {
            controller.onClientTick();
        }
    }

    private static CraftPlanner.Selection selection(
            String item, String resultId, int resultCount, int requested, boolean known) {
        return selection(item, resultId, resultCount, requested, known, CraftStatus.STATION_INVENTORY);
    }

    private static CraftPlanner.Selection selection(
            String item,
            String resultId,
            int resultCount,
            int requested,
            boolean known,
            String station) {
        return new CraftPlanner.Selection(
                "handle-" + resultId,
                item,
                "recipe-" + resultId,
                resultId,
                resultCount,
                requested,
                (requested + resultCount - 1) / resultCount,
                known,
                known ? CraftStatus.METHOD_RECIPE_BOOK : CraftStatus.METHOD_MANUAL,
                station,
                false,
                null,
                null);
    }

    private static CraftPlanner.Selection errorSelection(String item, String error, String missing) {
        return new CraftPlanner.Selection(
                null,
                item,
                null,
                null,
                0,
                0,
                0,
                false,
                CraftStatus.METHOD_NONE,
                CraftStatus.STATION_NONE,
                false,
                missing,
                error);
    }

    private static final class FakeBody implements CraftBody {
        private CraftPlanner.Selection selection;
        private String station = CraftStatus.STATION_INVENTORY;
        private String cancellation;
        private boolean recipeBookWorks = true;
        private int craftsAvailable;
        private int pendingCrafts;
        private int craftedCount;
        private boolean resultPresent;
        private boolean gridEmpty = true;
        private boolean resultAlwaysPresent;
        private boolean leaveGridFilled;
        private boolean inventoryFull;
        private int manualClicks;
        private int quickMoveClicks;
        private String cursorItem;
        private boolean inventoryHasEmptySlot = true;
        private boolean closeClearsCursor = true;
        private boolean missingManualIngredients;
        private String missingDetail;
        private boolean dirtyCursorOnManual;
        private boolean manualNeverProducesResult;
        private int parkedCursorClicks;
        private int craftsStartedWithDirtyCursor;
        private final List<Boolean> placeAllCalls = new ArrayList<>();
        private int placeRecipeCalls;
        private List<CraftClick> manualSteps = List.of();
        private StationPlacement existing;
        private int findExistingCalls;
        private int openCalls;
        private boolean aimStationSucceeds = true;
        private boolean openWorks = true;
        private boolean craftingMenuOpen;
        private boolean inventoryMenuOpen = true;
        private final List<Integer> clickedSlots = new ArrayList<>();
        private int manualStepIndex;

        private FakeBody(CraftPlanner.Selection selection) {
            this.selection = selection;
            this.station = selection.station();
        }

        @Override
        public String cancellationReason(boolean expectScreen) {
            return cancellation;
        }

        @Override
        public boolean craftingMenuOpen() {
            return craftingMenuOpen;
        }

        @Override
        public boolean inventoryMenuOpen() {
            return inventoryMenuOpen;
        }

        @Override
        public void closeCraftingMenu() {
            craftingMenuOpen = false;
            inventoryMenuOpen = true;
            if (closeClearsCursor) {
                cursorItem = null;
            }
        }

        @Override
        public CraftPlanner.Selection resolve(String item, int count, String requestedStation) {
            return selection;
        }

        @Override
        public StationPlacement findExistingStation(String blockItemId) {
            findExistingCalls++;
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
                craftingMenuOpen = true;
                inventoryMenuOpen = false;
            }
        }

        @Override
        public int menuWidth() {
            return CraftStatus.STATION_TABLE.equals(station) ? 3 : 2;
        }

        @Override
        public int menuHeight() {
            return menuWidth();
        }

        @Override
        public List<Integer> gridSlots() {
            int size = menuWidth() * menuHeight();
            List<Integer> slots = new ArrayList<>(size);
            for (int index = 0; index < size; index++) {
                slots.add(index + 1);
            }
            return slots;
        }

        @Override
        public int resultSlot() {
            return 0;
        }

        @Override
        public boolean gridEmpty() {
            return gridEmpty;
        }

        @Override
        public int firstFilledGridSlot() {
            return gridEmpty || leaveGridFilled && !CraftStatus.STATION_INVENTORY.equals(station)
                    ? -1
                    : (gridEmpty ? -1 : gridSlots().get(0));
        }

        @Override
        public boolean resultPresent() {
            return resultPresent || resultAlwaysPresent;
        }

        @Override
        public boolean cursorEmpty() {
            return cursorItem == null;
        }

        @Override
        public int emptyInventorySlot() {
            return cursorItem != null && inventoryHasEmptySlot ? 9 : (inventoryHasEmptySlot ? 9 : -1);
        }

        @Override
        public String missingIngredients(String resultId) {
            return missingDetail;
        }

        @Override
        public int countItem(String itemId) {
            if (selection.resultId() != null && selection.resultId().equals(itemId)) {
                return craftedCount;
            }
            return 0;
        }

        @Override
        public boolean inventoryFull() {
            return inventoryFull;
        }

        @Override
        public void placeRecipe(Object handle, boolean placeAll) {
            placeRecipeCalls++;
            placeAllCalls.add(placeAll);
            if (cursorItem != null) {
                craftsStartedWithDirtyCursor++;
            }
            if (!recipeBookWorks || craftsAvailable <= 0) {
                return;
            }
            // A real server fills the grid with either one recipe set
            // (placeAll=false) or as many sets as the materials allow.
            int batch = placeAll ? craftsAvailable : 1;
            craftsAvailable -= batch;
            pendingCrafts = batch;
            gridEmpty = false;
            resultPresent = true;
        }

        @Override
        public void moveResult() {
            if (resultAlwaysPresent || !resultPresent) {
                return;
            }
            craftedCount += selection.resultCount();
            pendingCrafts--;
            if (pendingCrafts > 0) {
                resultPresent = true;
            } else {
                resultPresent = false;
                gridEmpty = !leaveGridFilled;
                if (leaveGridFilled) {
                    gridEmpty = false;
                }
            }
        }

        @Override
        public List<CraftClick> planManualPlacement(
                String resultId, Object handle, int width, int height, List<Integer> gridSlots)
                throws ClientException {
            manualStepIndex = 0;
            if (missingManualIngredients) {
                missingDetail = "minecraft:oak_planks";
                throw new ClientException(409, CraftPlanner.MISSING_MATERIALS, "Missing manual crafting ingredient");
            }
            return manualSteps;
        }

        @Override
        public void clickMenuSlot(int slot, int button, boolean quickMove) {
            clickedSlots.add(slot);
            if (quickMove) {
                quickMoveClicks++;
                gridEmpty = true;
                return;
            }
            if (cursorItem != null && slot == emptyInventorySlot()) {
                cursorItem = null;
                parkedCursorClicks++;
                return;
            }
            manualClicks++;
            manualStepIndex++;
            if (dirtyCursorOnManual) {
                cursorItem = "minecraft:oak_planks";
            }
            if (manualStepIndex >= manualSteps.size()) {
                if (!manualNeverProducesResult) {
                    resultPresent = true;
                    pendingCrafts = 1;
                }
                gridEmpty = false;
            }
        }
    }

    /**
     * Material-aware fake used to verify the planks → sticks → crafting table
     * sequence does not over-consume or report spurious missing materials.
     */
    private static final class SequencedBody implements CraftBody {
        private final Map<String, Integer> inventory = new LinkedHashMap<>();
        private final List<Boolean> placeAllCalls = new ArrayList<>();
        private int placeRecipeCalls;
        private CraftPlanner.Selection current;
        private boolean resultPresent;
        private boolean gridEmpty = true;
        private int pendingCrafts;

        @Override
        public String cancellationReason(boolean expectScreen) {
            return null;
        }

        @Override
        public boolean craftingMenuOpen() {
            return false;
        }

        @Override
        public boolean inventoryMenuOpen() {
            return true;
        }

        @Override
        public void closeCraftingMenu() {
            // no-op
        }

        @Override
        public CraftPlanner.Selection resolve(String item, int count, String station) {
            Recipe recipe = recipeFor(item);
            if (recipe == null) {
                return errorSelection(item, CraftPlanner.RECIPE_UNAVAILABLE, null);
            }
            int craftable = count(recipe.input()) / recipe.inputCount();
            if (craftable <= 0) {
                return errorSelection(item, CraftPlanner.MISSING_MATERIALS, recipe.input());
            }
            current = selection(item, recipe.output(), recipe.outputCount(), count, true);
            return current;
        }

        @Override
        public StationPlacement findExistingStation(String blockItemId) {
            return null;
        }

        @Override
        public boolean aimStation(StationPlacement placement) {
            return false;
        }

        @Override
        public void openStation(StationPlacement placement) {
            // no-op
        }

        @Override
        public int menuWidth() {
            return 2;
        }

        @Override
        public int menuHeight() {
            return 2;
        }

        @Override
        public List<Integer> gridSlots() {
            return List.of(1, 2, 3, 4);
        }

        @Override
        public int resultSlot() {
            return 0;
        }

        @Override
        public boolean gridEmpty() {
            return gridEmpty;
        }

        @Override
        public int firstFilledGridSlot() {
            return gridEmpty ? -1 : 1;
        }

        @Override
        public boolean resultPresent() {
            return resultPresent;
        }

        @Override
        public boolean cursorEmpty() {
            return true;
        }

        @Override
        public int emptyInventorySlot() {
            return -1;
        }

        @Override
        public String missingIngredients(String resultId) {
            return null;
        }

        @Override
        public int countItem(String itemId) {
            return count(itemId);
        }

        @Override
        public boolean inventoryFull() {
            return false;
        }

        @Override
        public void placeRecipe(Object handle, boolean placeAll) {
            placeRecipeCalls++;
            placeAllCalls.add(placeAll);
            Recipe recipe = recipeFor(current.item());
            if (recipe == null) {
                return;
            }
            int craftable = count(recipe.input()) / recipe.inputCount();
            int batch = placeAll ? craftable : Math.min(1, craftable);
            if (batch <= 0) {
                return;
            }
            int consumed = batch * recipe.inputCount();
            inventory.put(recipe.input(), count(recipe.input()) - consumed);
            pendingCrafts = batch;
            gridEmpty = false;
            resultPresent = true;
        }

        @Override
        public void moveResult() {
            if (!resultPresent) {
                return;
            }
            Recipe recipe = recipeFor(current.item());
            if (recipe == null) {
                return;
            }
            inventory.merge(recipe.output(), recipe.outputCount(), Integer::sum);
            pendingCrafts--;
            if (pendingCrafts > 0) {
                resultPresent = true;
            } else {
                resultPresent = false;
                gridEmpty = true;
            }
        }

        @Override
        public List<CraftClick> planManualPlacement(
                String resultId, Object handle, int width, int height, List<Integer> gridSlots) {
            return List.of();
        }

        @Override
        public void clickMenuSlot(int slot, int button, boolean quickMove) {
            // no-op
        }

        private int count(String itemId) {
            return inventory.getOrDefault(itemId, 0);
        }

        private static Recipe recipeFor(String item) {
            return switch (item) {
                case "minecraft:planks", "minecraft:oak_planks" ->
                        new Recipe("minecraft:oak_log", 1, "minecraft:oak_planks", 4);
                case "minecraft:stick" ->
                        new Recipe("minecraft:oak_planks", 2, "minecraft:stick", 4);
                case "minecraft:crafting_table" ->
                        new Recipe("minecraft:oak_planks", 4, "minecraft:crafting_table", 1);
                default -> null;
            };
        }

        private record Recipe(String input, int inputCount, String output, int outputCount) {}
    }

    /**
     * Material- and station-aware fake for the full early-game bootstrap:
     * planks -> crafting_table -> sticks -> wooden_pickaxe (table station).
     * It deliberately keeps the 2x2 inventory menu and the 3x3 table menu
     * separate so cross-craft grid/cursor contamination is observable.
     */
    private static final class WorkbenchSequenceBody implements CraftBody {
        private final Map<String, Integer> inventory = new LinkedHashMap<>();
        private CraftPlanner.Selection current;
        private boolean resultPresent;
        private boolean gridEmpty = true;
        private boolean craftingMenuOpen;
        private boolean inventoryMenuOpen = true;
        private boolean tablePlaced;
        private int dirtyCursorStarts;
        private boolean menuClosed = true;

        @Override
        public String cancellationReason(boolean expectScreen) {
            return null;
        }

        @Override
        public boolean craftingMenuOpen() {
            return craftingMenuOpen;
        }

        @Override
        public boolean inventoryMenuOpen() {
            return inventoryMenuOpen;
        }

        @Override
        public void closeCraftingMenu() {
            craftingMenuOpen = false;
            inventoryMenuOpen = true;
            menuClosed = true;
        }

        @Override
        public CraftPlanner.Selection resolve(String item, int count, String station) {
            Recipe recipe = recipeFor(item);
            if (recipe == null) {
                return errorSelection(item, CraftPlanner.RECIPE_UNAVAILABLE, null);
            }
            if (!craftable(recipe)) {
                return errorSelection(item, CraftPlanner.MISSING_MATERIALS, recipe.inputs().keySet().iterator().next());
            }
            String chosenStation = recipe.tableRequired()
                    ? CraftStatus.STATION_TABLE
                    : CraftStatus.STATION_INVENTORY;
            current = new CraftPlanner.Selection(
                    "handle-" + item,
                    item,
                    "recipe-" + item,
                    recipe.output(),
                    recipe.outputCount(),
                    count,
                    (count + recipe.outputCount() - 1) / recipe.outputCount(),
                    true,
                    CraftStatus.METHOD_RECIPE_BOOK,
                    chosenStation,
                    false,
                    null,
                    null);
            return current;
        }

        @Override
        public StationPlacement findExistingStation(String blockItemId) {
            return tablePlaced ? StationPlacement.onTop(2, 63, 0) : null;
        }

        @Override
        public boolean aimStation(StationPlacement placement) {
            return true;
        }

        @Override
        public void openStation(StationPlacement placement) {
            craftingMenuOpen = true;
            inventoryMenuOpen = false;
            menuClosed = false;
        }

        @Override
        public int menuWidth() {
            return craftingMenuOpen ? 3 : 2;
        }

        @Override
        public int menuHeight() {
            return menuWidth();
        }

        @Override
        public List<Integer> gridSlots() {
            int size = menuWidth() * menuHeight();
            List<Integer> slots = new ArrayList<>(size);
            for (int index = 0; index < size; index++) {
                slots.add(index + 1);
            }
            return slots;
        }

        @Override
        public int resultSlot() {
            return 0;
        }

        @Override
        public boolean gridEmpty() {
            return gridEmpty;
        }

        @Override
        public int firstFilledGridSlot() {
            return gridEmpty ? -1 : 1;
        }

        @Override
        public boolean resultPresent() {
            return resultPresent;
        }

        @Override
        public boolean cursorEmpty() {
            return true;
        }

        @Override
        public int emptyInventorySlot() {
            return -1;
        }

        @Override
        public String missingIngredients(String resultId) {
            return null;
        }

        @Override
        public int countItem(String itemId) {
            return count(itemId);
        }

        @Override
        public boolean inventoryFull() {
            return false;
        }

        @Override
        public void placeRecipe(Object handle, boolean placeAll) {
            if (current == null) {
                return;
            }
            Recipe recipe = recipeFor(current.item());
            if (recipe == null || !craftable(recipe)) {
                return;
            }
            if (recipe.tableRequired() && !craftingMenuOpen) {
                return;
            }
            for (Map.Entry<String, Integer> entry : recipe.inputs().entrySet()) {
                inventory.merge(entry.getKey(), -entry.getValue(), Integer::sum);
            }
            resultPresent = true;
            gridEmpty = false;
        }

        @Override
        public void moveResult() {
            if (!resultPresent) {
                return;
            }
            Recipe recipe = recipeFor(current.item());
            if (recipe == null) {
                return;
            }
            inventory.merge(recipe.output(), recipe.outputCount(), Integer::sum);
            resultPresent = false;
            gridEmpty = true;
        }

        @Override
        public List<CraftClick> planManualPlacement(
                String resultId, Object handle, int width, int height, List<Integer> gridSlots) {
            return List.of();
        }

        @Override
        public void clickMenuSlot(int slot, int button, boolean quickMove) {
            if (quickMove) {
                gridEmpty = true;
            }
        }

        private boolean craftable(Recipe recipe) {
            for (Map.Entry<String, Integer> entry : recipe.inputs().entrySet()) {
                if (count(entry.getKey()) < entry.getValue()) {
                    return false;
                }
            }
            return true;
        }

        private int count(String itemId) {
            return inventory.getOrDefault(itemId, 0);
        }

        private static Recipe recipeFor(String item) {
            return switch (item) {
                case "minecraft:planks", "minecraft:oak_planks" ->
                        new Recipe("minecraft:oak_planks", 4, Map.of("minecraft:oak_log", 1), false);
                case "minecraft:stick" ->
                        new Recipe("minecraft:stick", 4, Map.of("minecraft:oak_planks", 2), false);
                case "minecraft:crafting_table" ->
                        new Recipe("minecraft:crafting_table", 1, Map.of("minecraft:oak_planks", 4), false);
                case "minecraft:wooden_pickaxe" ->
                        new Recipe(
                                "minecraft:wooden_pickaxe",
                                1,
                                Map.of("minecraft:oak_planks", 3, "minecraft:stick", 2),
                                true);
                default -> null;
            };
        }

        private record Recipe(
                String output, int outputCount, Map<String, Integer> inputs, boolean tableRequired) {}
    }
}
