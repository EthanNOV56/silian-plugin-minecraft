package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import net.minecraft.world.inventory.ClickType;
import org.junit.jupiter.api.Test;

final class ContainerPlannerTest {
    private static final String COBBLE = "minecraft:cobblestone";
    private static final String DIAMOND = "minecraft:diamond";

    @Test
    void depositWholeStackUsesTwoPickupClicksAndLeavesCursorEmpty() throws Exception {
        TestContainerBody body = openChest();
        body.setPlayer(9, COBBLE, 10);

        ContainerPlanner.Plan plan = plan(body, COBBLE, 0, "inventory", "container");

        assertTrue(plan.success());
        assertEquals(10, plan.requested());
        assertEquals(10, plan.moved());
        assertEquals(
                List.of(
                        new ContainerPlanner.Click(TestContainerBody.PLAYER_START, 0, ClickType.PICKUP),
                        new ContainerPlanner.Click(0, 0, ClickType.PICKUP)),
                plan.clicks());
        assertTrue(plan.expected().get(TestContainerBody.PLAYER_START).isEmpty());
        assertEquals(COBBLE, plan.expected().get(0).id());
        assertEquals(10, plan.expected().get(0).count());
    }

    @Test
    void partialCountRightClicksAndReturnsTheRest() throws Exception {
        TestContainerBody body = openChest();
        body.setPlayer(9, COBBLE, 20);

        ContainerPlanner.Plan plan = plan(body, COBBLE, 5, "inventory", "container");

        assertTrue(plan.success());
        assertEquals(5, plan.requested());
        assertEquals(5, plan.moved());
        assertEquals(7, plan.clicks().size());
        assertEquals(ClickType.PICKUP, plan.clicks().get(0).type());
        assertEquals(0, plan.clicks().get(0).button());
        for (int index = 1; index <= 5; index++) {
            assertEquals(ClickType.PICKUP, plan.clicks().get(index).type());
            assertEquals(1, plan.clicks().get(index).button());
            assertEquals(0, plan.clicks().get(index).slot());
        }
        assertEquals(15, plan.expected().get(TestContainerBody.PLAYER_START).count());
        assertEquals(5, plan.expected().get(0).count());
    }

    @Test
    void withdrawToHotbarMovesIntoTheHotbarOnly() throws Exception {
        TestContainerBody body = openChest();
        body.setContainer(0, DIAMOND, 32);

        ContainerPlanner.Plan plan = plan(body, DIAMOND, 32, "container", "hotbar");

        assertTrue(plan.success());
        assertEquals(32, plan.moved());
        int hotbarMenuSlot = TestContainerBody.PLAYER_START + 27;
        assertEquals(
                List.of(
                        new ContainerPlanner.Click(0, 0, ClickType.PICKUP),
                        new ContainerPlanner.Click(hotbarMenuSlot, 0, ClickType.PICKUP)),
                plan.clicks());
        assertEquals(32, plan.expected().get(hotbarMenuSlot).count());
    }

    @Test
    void destinationFullWhenEveryContainerSlotHoldsAnotherItem() throws Exception {
        TestContainerBody body = openChest();
        for (int index = 0; index < TestContainerBody.CONTAINER_SIZE; index++) {
            body.setContainer(index, DIAMOND, 64);
        }
        body.setPlayer(9, COBBLE, 10);

        ContainerPlanner.Plan plan = plan(body, COBBLE, 10, "inventory", "container");

        assertEquals(ContainerPlanner.DESTINATION_FULL, plan.error());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void hotbarDestinationRejectsWhenHotbarIsFullButMainHasRoom() throws Exception {
        TestContainerBody body = openChest();
        body.setContainer(0, COBBLE, 5);
        for (int index = 0; index < 9; index++) {
            body.setPlayer(index, DIAMOND, 64);
        }

        ContainerPlanner.Plan hotbar = plan(body, COBBLE, 5, "container", "hotbar");
        assertEquals(ContainerPlanner.DESTINATION_FULL, hotbar.error());

        ContainerPlanner.Plan inventory = plan(body, COBBLE, 5, "container", "inventory");
        assertTrue(inventory.success());
        assertEquals(5, inventory.moved());
    }

    @Test
    void destinationCapacityCanLimitTheMove() throws Exception {
        TestContainerBody body = openChest();
        body.setPlayer(9, COBBLE, 20);
        body.states.get(0).maxStack = 10;
        for (int index = 1; index < TestContainerBody.CONTAINER_SIZE; index++) {
            body.setContainer(index, "minecraft:diamond", 64);
        }

        ContainerPlanner.Plan plan = plan(body, COBBLE, 0, "inventory", "container");

        assertTrue(plan.success());
        assertEquals(20, plan.requested());
        assertEquals(10, plan.moved());
        assertEquals(10, plan.expected().get(0).count());
        assertEquals(10, plan.expected().get(TestContainerBody.PLAYER_START).count());
    }

    @Test
    void sourceNotFoundAndInvalidRequestsFailWithStableCodes() throws Exception {
        TestContainerBody body = openChest();
        assertEquals(
                ContainerPlanner.ITEM_NOT_FOUND,
                plan(body, COBBLE, 1, "inventory", "container").error());
        assertEquals(
                ContainerPlanner.SAME_RANGE,
                plan(body, COBBLE, 1, "container", "container").error());
        assertEquals(
                ContainerPlanner.INVALID_ITEM,
                plan(body, "Cobblestone", 1, "inventory", "container").error());
        assertEquals(
                ContainerPlanner.INVALID_COUNT,
                plan(body, COBBLE, -1, "inventory", "container").error());
        assertEquals(
                ContainerPlanner.INVALID_COUNT,
                plan(body, COBBLE, ContainerPlanner.MAX_COUNT + 1, "inventory", "container").error());
        assertEquals(
                ContainerPlanner.CURSOR_OCCUPIED,
                planWithCursor(body).error());
    }

    @Test
    void emptySlotsUseVanillaDefaultCapacity() throws Exception {
        TestContainerBody body = openChest();
        body.states.get(0).maxStack = 0;
        body.setPlayer(9, COBBLE, 3);

        ContainerPlanner.Plan plan = plan(body, COBBLE, 0, "inventory", "container");

        assertTrue(plan.success());
        assertEquals(3, plan.moved());
        assertEquals(3, plan.expected().get(0).count());
    }

    @Test
    void resultSlotsAreNeverTransferDestinations() throws Exception {
        TestContainerBody body = openChest();
        body.withCraftingResultSlot(TestContainerBody.CONTAINER_SIZE);
        body.setPlayer(9, COBBLE, 4);
        // Only the crafting result slot is empty; all normal container slots are full.
        for (int index = 0; index < TestContainerBody.CONTAINER_SIZE; index++) {
            body.setContainer(index, DIAMOND, 64);
        }

        ContainerPlanner.Plan plan = plan(body, COBBLE, 4, "inventory", "container");

        assertEquals(ContainerPlanner.DESTINATION_FULL, plan.error());
        assertTrue(plan.clicks().isEmpty());
    }

    private ContainerPlanner.Plan plan(
            TestContainerBody body, String item, int count, String src, String dst) throws Exception {
        ContainerPlanner.Range source = ContainerPlanner.Range.parse(src);
        ContainerPlanner.Range destination = ContainerPlanner.Range.parse(dst);
        Set<Integer> placeable = destination == ContainerPlanner.Range.CONTAINER
                ? body.placeableSlots(item)
                : Set.of();
        return ContainerPlanner.planTransfer(
                body.snapshot(), item, count, source, destination, placeable);
    }

    private ContainerPlanner.Plan planWithCursor(TestContainerBody body) throws Exception {
        body.setCursor("minecraft:dirt", 1);
        ContainerPlanner.Plan plan = plan(body, COBBLE, 1, "inventory", "container");
        body.setCursor(null, 0);
        return plan;
    }

    private TestContainerBody openChest() {
        TestContainerBody body = new TestContainerBody();
        body.menuOpen = true;
        return body;
    }

    @Test
    void emptyPlanKeepsStableFields() throws Exception {
        ContainerPlanner.Plan plan = plan(openChest(), COBBLE, 1, "inventory", "container");
        assertEquals(ContainerPlanner.ITEM_NOT_FOUND, plan.error());
        assertEquals(COBBLE, plan.item());
        assertEquals("inventory", plan.src());
        assertEquals("container", plan.dst());
        assertEquals(0, plan.moved());
    }
}
