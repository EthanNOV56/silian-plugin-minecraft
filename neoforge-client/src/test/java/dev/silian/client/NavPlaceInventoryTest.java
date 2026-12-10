package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * B4b read-only hotbar/offhand inventory facts. The input is the E1
 * {@link InventorySnapshot}; the test proves that only slots 0..8 and the
 * offhand are read and that no menu-slot geometry is duplicated.
 */
final class NavPlaceInventoryTest {

    private static final Set<String> BLOCKS = Set.of(
            "minecraft:dirt",
            "minecraft:cobblestone",
            "minecraft:oak_planks",
            "minecraft:red_bed",
            "minecraft:oak_door",
            "minecraft:chest");

    @Test
    void readsSelectedHotbarCountsAndOffhand() {
        InventorySnapshot snapshot = snapshot(
                2,
                slot(0, "minecraft:dirt", 10),
                slot(2, "minecraft:cobblestone", 3),
                slot(35, "minecraft:oak_planks", 64),
                offhand("minecraft:dirt", 5));

        NavPlaceInventory inventory = NavPlaceInventory.from(snapshot, BLOCKS::contains);

        assertEquals(2, inventory.selectedSlot());
        assertEquals(new NavPlaceInventory.Item("minecraft:dirt", 10, true),
                inventory.hotbarItem(0));
        assertEquals(new NavPlaceInventory.Item("minecraft:cobblestone", 3, true),
                inventory.hotbarItem(2));
        assertEquals(new NavPlaceInventory.Item("minecraft:dirt", 5, true), inventory.offhand());
        assertEquals(15, inventory.countOf("minecraft:dirt"));
        assertEquals(3, inventory.countOf("minecraft:cobblestone"));
        assertEquals(0, inventory.countOf("minecraft:oak_planks"),
                "main-inventory stacks are not copied into the nav facts");
        assertTrue(inventory.hasThrowawayBlock());
        assertTrue(inventory.hasAnyBlockItem());
    }

    @Test
    void throwawayCandidatesPutTheSelectedSlotFirstThenHotbarThenOffhand() {
        InventorySnapshot snapshot = snapshot(
                4,
                slot(0, "minecraft:cobblestone", 1),
                slot(4, "minecraft:dirt", 1),
                offhand("minecraft:oak_planks", 1));

        NavPlaceInventory inventory = NavPlaceInventory.from(snapshot, BLOCKS::contains);

        assertEquals(
                List.of("minecraft:dirt", "minecraft:cobblestone", "minecraft:oak_planks"),
                inventory.throwawayCandidates());
    }

    @Test
    void toolsAndFoodAreNotPlaceableBlocks() {
        InventorySnapshot snapshot = snapshot(
                0,
                slot(0, "minecraft:iron_pickaxe", 1),
                slot(1, "minecraft:bread", 4));

        NavPlaceInventory inventory = NavPlaceInventory.from(
                snapshot, id -> id != null && id.contains("dirt"));

        assertFalse(inventory.hasAnyBlockItem());
        assertFalse(inventory.hasThrowawayBlock());
        assertFalse(inventory.isEffectivelyEmpty(), "tools still occupy a slot");
    }

    @Test
    void specialBlockItemsAreNotThrowawayCandidates() {
        InventorySnapshot snapshot = snapshot(
                0,
                slot(0, "minecraft:red_bed", 1),
                slot(1, "minecraft:oak_door", 1),
                slot(2, "minecraft:chest", 1));

        NavPlaceInventory inventory = NavPlaceInventory.from(snapshot, BLOCKS::contains);

        assertTrue(inventory.hasAnyBlockItem());
        assertFalse(inventory.hasThrowawayBlock());
        assertTrue(inventory.throwawayCandidates().isEmpty());
    }

    @Test
    void emptySnapshotFailsClosed() {
        NavPlaceInventory inventory = NavPlaceInventory.from(
                snapshot(0), BLOCKS::contains);

        assertTrue(inventory.isEffectivelyEmpty());
        assertFalse(inventory.hasAnyBlockItem());
        assertFalse(inventory.hasThrowawayBlock());
        assertEquals(0, inventory.selectedSlot() == -1 ? 0 : inventory.selectedSlot());
        assertNull(inventory.offhand().id());
    }

    @Test
    void emptyFactoryHasNineHotbarSlots() {
        NavPlaceInventory empty = NavPlaceInventory.empty();
        assertEquals(9, empty.hotbar().size());
        assertEquals(-1, empty.selectedSlot());
        assertTrue(empty.isEffectivelyEmpty());
        for (int slot = 0; slot < 9; slot++) {
            assertTrue(empty.hotbarItem(slot).isEmpty());
        }
    }

    private static InventorySnapshot snapshot(int selected, InventorySlot... slots) {
        List<InventorySlot> main = new ArrayList<>(36);
        for (int index = 0; index < 36; index++) {
            main.add(InventorySlot.empty(index));
        }
        List<InventorySlot> offhand = List.of();
        for (InventorySlot slot : slots) {
            if (slot.slot() == 40) {
                offhand = List.of(slot);
            } else {
                main.set(slot.slot(), slot);
            }
        }
        return new InventorySnapshot(selected, main, offhand, List.of());
    }

    private static InventorySlot slot(int slot, String id, int count) {
        return new InventorySlot(slot, id, count);
    }

    private static InventorySlot offhand(String id, int count) {
        return new InventorySlot(40, id, count);
    }
}
