package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.inventory.ClickType;
import org.junit.jupiter.api.Test;

final class InventoryActionPlannerTest {
    @Test
    void fullMoveToEmptyUsesTwoPickupClicks() {
        InventoryActionPlanner.MovePlan plan = InventoryActionPlanner.planMove(
                snapshot(inv(0, "minecraft:cobblestone", 10)), 0, 9, null, 64);
        assertNull(plan.error());
        assertEquals(10, plan.requested());
        assertEquals(10, plan.moved());
        assertEquals(
                List.of(
                        InventoryActionPlanner.Click.pickup(0),
                        InventoryActionPlanner.Click.pickup(9)),
                plan.clicks());
    }

    @Test
    void partialMoveUsesRightClicksAndReturnsRemainder() {
        InventoryActionPlanner.MovePlan plan = InventoryActionPlanner.planMove(
                snapshot(inv(0, "minecraft:cobblestone", 10)), 0, 9, 3, 64);
        assertNull(plan.error());
        assertEquals(3, plan.moved());
        assertEquals(
                List.of(
                        InventoryActionPlanner.Click.pickup(0),
                        InventoryActionPlanner.Click.rightClick(9),
                        InventoryActionPlanner.Click.rightClick(9),
                        InventoryActionPlanner.Click.rightClick(9),
                        InventoryActionPlanner.Click.pickup(0)),
                plan.clicks());
    }

    @Test
    void mergeIntoSameItemRespectsStackLimit() {
        InventoryActionPlanner.MovePlan full = InventoryActionPlanner.planMove(
                snapshot(
                        inv(0, "minecraft:cobblestone", 10),
                        inv(9, "minecraft:cobblestone", 5)),
                0,
                9,
                null,
                64);
        assertNull(full.error());
        assertEquals(10, full.moved());
        assertEquals(
                List.of(
                        InventoryActionPlanner.Click.pickup(0),
                        InventoryActionPlanner.Click.pickup(9)),
                full.clicks());

        InventoryActionPlanner.MovePlan capacity = InventoryActionPlanner.planMove(
                snapshot(
                        inv(0, "minecraft:ender_pearl", 10),
                        inv(9, "minecraft:ender_pearl", 14)),
                0,
                9,
                10,
                16);
        assertNull(capacity.error());
        assertEquals(10, capacity.requested());
        assertEquals(2, capacity.moved());
        assertEquals(
                List.of(
                        InventoryActionPlanner.Click.pickup(0),
                        InventoryActionPlanner.Click.rightClick(9),
                        InventoryActionPlanner.Click.rightClick(9),
                        InventoryActionPlanner.Click.pickup(0)),
                capacity.clicks());
    }

    @Test
    void fullMoveOntoDifferentItemSwapsBothStacks() {
        InventoryActionPlanner.MovePlan plan = InventoryActionPlanner.planMove(
                snapshot(
                        inv(0, "minecraft:cobblestone", 10),
                        inv(9, "minecraft:dirt", 3)),
                0,
                9,
                null,
                64);
        assertNull(plan.error());
        assertEquals(10, plan.moved());
        assertEquals(
                List.of(
                        InventoryActionPlanner.Click.pickup(0),
                        InventoryActionPlanner.Click.pickup(9),
                        InventoryActionPlanner.Click.pickup(0)),
                plan.clicks());
    }

    @Test
    void invalidMoveInputsAreReported() {
        InventorySnapshot snapshot = snapshot(inv(0, "minecraft:cobblestone", 10));
        assertEquals(
                InventoryActionPlanner.SAME_SLOT,
                InventoryActionPlanner.planMove(snapshot, 0, 0, null, 64).error());
        assertEquals(
                InventoryActionPlanner.INVALID_SLOT,
                InventoryActionPlanner.planMove(snapshot, 0, 36, null, 64).error());
        assertEquals(
                InventoryActionPlanner.SOURCE_EMPTY,
                InventoryActionPlanner.planMove(snapshot, 1, 9, null, 64).error());
        assertEquals(
                InventoryActionPlanner.INVALID_COUNT,
                InventoryActionPlanner.planMove(snapshot, 0, 9, 0, 64).error());
        assertEquals(
                InventoryActionPlanner.INVALID_COUNT,
                InventoryActionPlanner.planMove(snapshot, 0, 9, 11, 64).error());
        assertEquals(
                InventoryActionPlanner.TARGET_OCCUPIED,
                InventoryActionPlanner.planMove(
                                snapshot(
                                        inv(0, "minecraft:cobblestone", 10),
                                        inv(9, "minecraft:dirt", 3)),
                                0,
                                9,
                                3,
                                64)
                        .error());
        assertEquals(
                InventoryActionPlanner.TARGET_OCCUPIED,
                InventoryActionPlanner.planMove(
                                snapshot(
                                        inv(0, "minecraft:ender_pearl", 10),
                                        inv(9, "minecraft:ender_pearl", 16)),
                                0,
                                9,
                                1,
                                16)
                        .error());
    }

    @Test
    void dropDefaultsToOneAndZeroMeansWholeStack() {
        InventorySnapshot snapshot = snapshot(inv(0, "minecraft:cobblestone", 5));
        InventoryActionPlanner.DropPlan one = InventoryActionPlanner.planDrop(snapshot, 0, null);
        assertNull(one.error());
        assertEquals(1, one.dropped());
        assertEquals(List.of(InventoryActionPlanner.Click.throwOne(0)), one.clicks());

        InventoryActionPlanner.DropPlan part = InventoryActionPlanner.planDrop(snapshot, 0, 3);
        assertNull(part.error());
        assertEquals(3, part.dropped());
        assertEquals(
                List.of(
                        InventoryActionPlanner.Click.throwOne(0),
                        InventoryActionPlanner.Click.throwOne(0),
                        InventoryActionPlanner.Click.throwOne(0)),
                part.clicks());

        InventoryActionPlanner.DropPlan all = InventoryActionPlanner.planDrop(snapshot, 0, 0);
        assertNull(all.error());
        assertEquals(5, all.dropped());
        assertEquals(List.of(InventoryActionPlanner.Click.throwAll(0)), all.clicks());
    }

    @Test
    void invalidDropInputsAreReported() {
        InventorySnapshot snapshot = snapshot(inv(0, "minecraft:cobblestone", 5));
        assertEquals(
                InventoryActionPlanner.INVALID_SLOT,
                InventoryActionPlanner.planDrop(snapshot, 36, 1).error());
        assertEquals(
                InventoryActionPlanner.SOURCE_EMPTY,
                InventoryActionPlanner.planDrop(snapshot, 1, 1).error());
        assertEquals(
                InventoryActionPlanner.INVALID_COUNT,
                InventoryActionPlanner.planDrop(snapshot, 0, 6).error());
        assertEquals(
                InventoryActionPlanner.INVALID_COUNT,
                InventoryActionPlanner.planDrop(snapshot, 0, -1).error());
    }

    @Test
    void clickConstructorsUseVanillaClickTypes() {
        assertEquals(ClickType.PICKUP, InventoryActionPlanner.Click.pickup(0).type());
        assertEquals(1, InventoryActionPlanner.Click.rightClick(0).button());
        assertEquals(ClickType.THROW, InventoryActionPlanner.Click.throwOne(0).type());
        assertEquals(1, InventoryActionPlanner.Click.throwAll(0).button());
        assertTrue(InventoryActionPlanner.isMovableSlot(0));
        assertTrue(InventoryActionPlanner.isMovableSlot(35));
        assertFalse(InventoryActionPlanner.isMovableSlot(36));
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
}
