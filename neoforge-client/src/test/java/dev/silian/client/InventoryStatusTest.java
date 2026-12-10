package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

final class InventoryStatusTest {
    @Test
    void aggregatesMainAndOffhandIdsAndKeepsHotbarSlots() {
        List<InventorySlot> inventory = emptyInventory();
        inventory.set(0, new InventorySlot(0, "minecraft:stone_pickaxe", 1));
        inventory.set(1, new InventorySlot(1, "minecraft:coal", 3));
        inventory.set(9, new InventorySlot(9, "minecraft:cobblestone", 4));
        inventory.set(10, new InventorySlot(10, "minecraft:coal", 2));
        InventorySnapshot snapshot = new InventorySnapshot(
                1,
                inventory,
                List.of(new InventorySlot(40, "minecraft:torch", 5)),
                List.of(new InventorySlot(36, "minecraft:iron_helmet", 1)));

        InventoryStatus status = InventoryStatus.from(snapshot);
        assertEquals(1, status.selectedSlot());
        assertEquals(32, status.freeSlots());
        assertEquals(
                List.of(
                        new InventoryStatus.Item("minecraft:coal", 5),
                        new InventoryStatus.Item("minecraft:cobblestone", 4),
                        new InventoryStatus.Item("minecraft:stone_pickaxe", 1),
                        new InventoryStatus.Item("minecraft:torch", 5)),
                status.items());
        assertEquals(
                List.of(
                        new InventoryStatus.HotbarSlot(0, "minecraft:stone_pickaxe", 1),
                        new InventoryStatus.HotbarSlot(1, "minecraft:coal", 3)),
                status.hotbar());
        assertEquals(
                List.of(
                        new InventoryStatus.SlotItem(0, "minecraft:stone_pickaxe", 1),
                        new InventoryStatus.SlotItem(1, "minecraft:coal", 3),
                        new InventoryStatus.SlotItem(9, "minecraft:cobblestone", 4),
                        new InventoryStatus.SlotItem(10, "minecraft:coal", 2)),
                status.slots());

        JsonObject json = status.toJson();
        assertEquals(1, json.get("selected_slot").getAsInt());
        assertEquals(32, json.get("free_slots").getAsInt());
        assertEquals(4, json.getAsJsonArray("items").size());
        assertEquals(2, json.getAsJsonArray("hotbar").size());
        assertEquals(4, json.getAsJsonArray("slots").size());
        assertEquals(9, json.getAsJsonArray("slots")
                .get(2)
                .getAsJsonObject()
                .get("slot")
                .getAsInt());
        assertEquals("minecraft:coal", json.getAsJsonArray("items")
                .get(0)
                .getAsJsonObject()
                .get("id")
                .getAsString());
    }

    @Test
    void emptyInventoryReportsNineFreeHotbarSlotsAndNoItems() {
        InventoryStatus status = InventoryStatus.from(
                new InventorySnapshot(0, emptyInventory(), List.of(), List.of()));
        assertTrue(status.items().isEmpty());
        assertTrue(status.hotbar().isEmpty());
        assertTrue(status.slots().isEmpty());
        assertEquals(36, status.freeSlots());
        assertEquals(0, status.selectedSlot());
    }

    @Test
    void exposesDurabilityFoodOffhandArmorAndCapacity() {
        List<InventorySlot> inventory = emptyInventory();
        inventory.set(0, new InventorySlot(
                0, "minecraft:iron_pickaxe", 1, false, false, 0, 0.0F, false, 0.0, 1, 250, 10));
        inventory.set(1, new InventorySlot(
                1, "minecraft:bread", 3, false, true, 5, 6.0F, false, 0.0, 64, 0, 0));
        inventory.set(9, new InventorySlot(9, "minecraft:cobblestone", 4));
        InventorySnapshot snapshot = new InventorySnapshot(
                1,
                inventory,
                List.of(new InventorySlot(40, "minecraft:torch", 5)),
                List.of(new InventorySlot(36, "minecraft:iron_helmet", 1)));

        InventoryStatus status = InventoryStatus.from(snapshot);

        assertEquals(41, status.details().size());
        assertEquals(1, status.offhand().size());
        assertEquals(40, status.offhand().get(0).slot());
        assertEquals("minecraft:torch", status.offhand().get(0).item().id());
        assertEquals(1, status.armor().size());
        assertEquals(36, status.armor().get(0).slot());
        assertEquals("armor", status.armor().get(0).section());

        assertEquals(1, status.held().slot());
        assertEquals("minecraft:bread", status.held().item().id());
        assertEquals(5, status.held().item().food().nutrition());
        assertEquals(6.0F, status.held().item().food().saturation(), 0.0F);
        assertNull(status.held().item().durability());

        InventoryStatus.SlotDetail pickaxe = status.details().get(0);
        assertEquals("hotbar", pickaxe.section());
        assertEquals(250, pickaxe.item().durability().max());
        assertEquals(10, pickaxe.item().durability().used());
        assertEquals(240, pickaxe.item().durability().remaining());
        assertEquals(0.96, pickaxe.item().durability().ratio(), 1.0E-9);
        assertEquals(1, pickaxe.item().maxStackSize());
        assertNull(status.details().get(3).item().food());
        assertTrue(status.details().get(3).empty());

        InventoryStatus.Capacity capacity = status.capacity();
        assertEquals(36, capacity.mainSlots());
        assertEquals(33, capacity.freeMainSlots());
        assertEquals(9, capacity.hotbarSlots());
        assertEquals(7, capacity.freeHotbarSlots());
        assertEquals(4, capacity.armorSlots());
        assertEquals(3, capacity.freeArmorSlots());
        assertEquals(1, capacity.offhandSlots());
        assertEquals(0, capacity.freeOffhandSlots());
        assertEquals(3, capacity.usedMainSlots());

        JsonObject json = status.toJson();
        assertEquals(41, json.getAsJsonArray("details").size());
        assertEquals(1, json.getAsJsonArray("offhand").size());
        assertEquals(1, json.getAsJsonArray("armor").size());
        assertEquals(40, json.getAsJsonArray("offhand")
                .get(0)
                .getAsJsonObject()
                .get("slot")
                .getAsInt());
        assertEquals("minecraft:bread", json.getAsJsonObject("held").get("id").getAsString());
        assertEquals(5, json.getAsJsonObject("held")
                .getAsJsonObject("food")
                .get("nutrition")
                .getAsInt());
        assertEquals(33, json.getAsJsonObject("capacity").get("free_main_slots").getAsInt());
        assertEquals(10, json.getAsJsonArray("details")
                .get(0)
                .getAsJsonObject()
                .getAsJsonObject("durability")
                .get("used")
                .getAsInt());
        assertTrue(json.getAsJsonArray("details").get(3).getAsJsonObject().get("empty").getAsBoolean());
        assertTrue(json.getAsJsonArray("details").get(3).getAsJsonObject().get("id").isJsonNull());
    }

    @Test
    void emptySlotIsNullId() {
        InventorySlot slot = InventorySlot.empty(3);
        assertTrue(slot.isEmpty());
        assertNull(slot.id());
        assertEquals(3, slot.slot());
    }

    static List<InventorySlot> emptyInventory() {
        List<InventorySlot> inventory = new ArrayList<>(36);
        for (int index = 0; index < 36; index++) {
            inventory.add(InventorySlot.empty(index));
        }
        return inventory;
    }
}
