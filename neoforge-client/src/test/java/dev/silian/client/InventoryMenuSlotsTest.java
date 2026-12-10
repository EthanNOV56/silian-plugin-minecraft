package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class InventoryMenuSlotsTest {
    @Test
    void hotbarMainArmorAndOffhandMapToVanillaMenuSlots() {
        assertEquals(36, InventoryMenuSlots.menuSlot(0));
        assertEquals(44, InventoryMenuSlots.menuSlot(8));
        assertEquals(9, InventoryMenuSlots.menuSlot(9));
        assertEquals(35, InventoryMenuSlots.menuSlot(35));
        // Vanilla InventoryMenu armour order is head, chest, legs, feet at 5..8
        // while the player inventory is feet..head at 36..39.
        assertEquals(8, InventoryMenuSlots.menuSlot(36));
        assertEquals(7, InventoryMenuSlots.menuSlot(37));
        assertEquals(6, InventoryMenuSlots.menuSlot(38));
        assertEquals(5, InventoryMenuSlots.menuSlot(39));
        assertEquals(45, InventoryMenuSlots.menuSlot(40));
    }

    @Test
    void hotbarOrMainRejectsArmorAndOffhand() {
        assertEquals(36, InventoryMenuSlots.hotbarOrMainMenuSlot(0));
        assertEquals(20, InventoryMenuSlots.hotbarOrMainMenuSlot(20));
        assertThrows(
                IllegalArgumentException.class,
                () -> InventoryMenuSlots.hotbarOrMainMenuSlot(36));
        assertThrows(
                IllegalArgumentException.class,
                () -> InventoryMenuSlots.hotbarOrMainMenuSlot(40));
    }

    @Test
    void invalidSlotsAreRejectedInsteadOfGuessed() {
        assertThrows(IllegalArgumentException.class, () -> InventoryMenuSlots.menuSlot(-1));
        assertThrows(IllegalArgumentException.class, () -> InventoryMenuSlots.menuSlot(41));
    }

    @Test
    void slotClassifiersMatchTheDocumentedRanges() {
        assertTrue(InventoryMenuSlots.isHotbarSlot(0));
        assertTrue(InventoryMenuSlots.isHotbarSlot(8));
        assertFalse(InventoryMenuSlots.isHotbarSlot(9));
        assertTrue(InventoryMenuSlots.isArmorSlot(36));
        assertTrue(InventoryMenuSlots.isArmorSlot(39));
        assertFalse(InventoryMenuSlots.isArmorSlot(40));
    }
}
