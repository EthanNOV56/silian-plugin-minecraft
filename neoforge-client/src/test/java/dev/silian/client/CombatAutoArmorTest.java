package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class CombatAutoArmorTest {
    @Test
    void emptyHelmetSlotEquipsTheBestKnownHelmet() {
        CombatAutoArmor.Move move = CombatAutoArmor.choose(
                snapshot(
                        Map.of(0, "minecraft:leather_helmet", 9, "minecraft:diamond_helmet"),
                        Map.of()),
                0);
        assertNotNull(move);
        assertEquals(9, move.sourceSlot());
        assertEquals(CombatAutoArmor.HELMET_SLOT, move.targetSlot());
        assertEquals(InventoryMenuSlots.MENU_ARMOR_START, move.targetMenuSlot());
        assertEquals("minecraft:diamond_helmet", move.itemId());
        assertEquals("equip_empty", move.reason());
    }

    @Test
    void aBetterMaterialReplacesTheEquippedPiece() {
        CombatAutoArmor.Move move = CombatAutoArmor.choose(
                snapshot(
                        Map.of(9, "minecraft:iron_chestplate"),
                        Map.of(38, armor(38, "minecraft:leather_chestplate", 240, 0))),
                0);
        assertNotNull(move);
        assertEquals("replace_worn", move.reason());
        assertEquals("minecraft:iron_chestplate", move.itemId());
    }

    @Test
    void aWorseMaterialNeverReplaces() {
        assertNull(CombatAutoArmor.choose(
                snapshot(
                        Map.of(9, "minecraft:leather_chestplate"),
                        Map.of(38, armor(38, "minecraft:diamond_chestplate", 528, 0))),
                0));
    }

    @Test
    void wornSameMaterialIsReplacedByAFresherPiece() {
        CombatAutoArmor.Move move = CombatAutoArmor.choose(
                snapshotSlots(
                        Map.of(9, armor(9, "minecraft:iron_helmet", 165, 0)),
                        Map.of(39, armor(39, "minecraft:iron_helmet", 165, 150))),
                0);
        assertNotNull(move);
        assertEquals("replace_worn", move.reason());
        assertEquals(9, move.sourceSlot());
    }

    @Test
    void equallyWornSameMaterialIsNotChurned() {
        assertNull(CombatAutoArmor.choose(
                snapshotSlots(
                        Map.of(9, armor(9, "minecraft:iron_helmet", 165, 150)),
                        Map.of(39, armor(39, "minecraft:iron_helmet", 165, 150))),
                0));
    }

    @Test
    void candidateDurabilityFloorFiltersNearlyBrokenPieces() {
        // 10% remaining is below the 15% default candidate floor.
        assertNull(CombatAutoArmor.choose(
                snapshotSlots(
                        Map.of(9, armor(9, "minecraft:iron_helmet", 165, 149)),
                        Map.of()),
                15));
        assertNotNull(CombatAutoArmor.choose(
                snapshotSlots(
                        Map.of(9, armor(9, "minecraft:iron_helmet", 165, 100)),
                        Map.of()),
                15));
    }

    @Test
    void unknownModdedArmorIsNeverMoved() {
        assertNull(CombatAutoArmor.choose(
                snapshot(Map.of(9, "mod:mythril_helmet"), Map.of()),
                0));
    }

    @Test
    void anUnknownStackInAnArmorSlotBlocksThatSlot() {
        assertNull(CombatAutoArmor.choose(
                snapshot(
                        Map.of(9, "minecraft:diamond_helmet"),
                        Map.of(39, armor(39, "minecraft:carved_pumpkin", 0, 0))),
                0));
    }

    @Test
    void armorIsEquippedOnlyIntoItsOwnArmorSlot() {
        CombatAutoArmor.Move move = CombatAutoArmor.choose(
                snapshot(Map.of(9, "minecraft:diamond_boots"), Map.of()),
                0);
        assertNotNull(move);
        assertEquals(CombatAutoArmor.BOOTS_SLOT, move.targetSlot());
        assertEquals(InventoryMenuSlots.menuSlot(CombatAutoArmor.BOOTS_SLOT),
                move.targetMenuSlot());
    }

    @Test
    void deterministicTieBreaksOnTheLowestSourceSlot() {
        CombatAutoArmor.Move move = CombatAutoArmor.choose(
                snapshot(
                        Map.of(12, "minecraft:diamond_helmet", 3, "minecraft:diamond_helmet"),
                        Map.of()),
                0);
        assertNotNull(move);
        assertEquals(3, move.sourceSlot());
    }

    @Test
    void nullSnapshotAndNothingToDoAreNull() {
        assertNull(CombatAutoArmor.choose(null, 0));
        assertNull(CombatAutoArmor.choose(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword")), 0));
    }

    private static InventorySnapshot snapshotSlots(
            Map<Integer, InventorySlot> items, Map<Integer, InventorySlot> armorSlots) {
        java.util.List<InventorySlot> inventory = new java.util.ArrayList<>(36);
        for (int slot = 0; slot < 36; slot++) {
            InventorySlot item = items.get(slot);
            inventory.add(item == null ? InventorySlot.empty(slot) : item);
        }
        return new InventorySnapshot(0, inventory, List.of(InventorySlot.empty(40)),
                armorOf(armorSlots));
    }

    private static InventorySnapshot snapshot(
            Map<Integer, String> items, Map<Integer, InventorySlot> armorSlots) {
        return new InventorySnapshot(
                0,
                CombatFixtures.inventory(0, items).inventory(),
                List.of(InventorySlot.empty(40)),
                armorOf(armorSlots));
    }

    private static List<InventorySlot> armorOf(Map<Integer, InventorySlot> armorSlots) {
        List<InventorySlot> armor = new ArrayList<>();
        for (int slot = CombatAutoArmor.BOOTS_SLOT;
                slot <= CombatAutoArmor.HELMET_SLOT;
                slot++) {
            InventorySlot equipped = armorSlots.get(slot);
            armor.add(equipped == null ? InventorySlot.empty(slot) : equipped);
        }
        return armor;
    }

    private static InventorySlot armor(int slot, String id, int maxDamage, int damage) {
        return new InventorySlot(
                slot,
                id,
                1,
                false,
                false,
                0,
                0.0F,
                false,
                0.0,
                1,
                maxDamage,
                damage);
    }
}
