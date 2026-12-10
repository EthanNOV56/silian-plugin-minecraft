package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class CombatOffhandPlannerTest {
    @Test
    void emptyOffhandWithShieldInHotbarPlansTwoPickupClicks() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:shield"));
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertFalse(plan.shieldReady());
        assertNull(plan.error());
        assertEquals(List.of(40, CombatOffhandPlanner.OFFHAND_MENU_SLOT), plan.clicks());
    }

    @Test
    void shieldInMainInventoryMapsToItsOwnMenuSlot() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(20, "minecraft:shield"));
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertNull(plan.error());
        assertEquals(List.of(20, 45), plan.clicks());
    }

    @Test
    void shieldAlreadyInOffhandNeedsNoClicks() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(), "minecraft:shield");
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertTrue(plan.shieldReady());
        assertNull(plan.error());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void occupiedOffhandWithASpareShieldPlansASafeThreeClickSwap() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(4, "minecraft:shield"), "minecraft:torch");
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertFalse(plan.shieldReady());
        assertNull(plan.error());
        assertEquals(List.of(40, CombatOffhandPlanner.OFFHAND_MENU_SLOT, 40), plan.clicks());
    }

    @Test
    void occupiedOffhandShieldFromMainInventoryUsesItsOwnMenuSlot() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(20, "minecraft:shield"), "minecraft:torch");
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertNull(plan.error());
        assertEquals(List.of(20, 45, 20), plan.clicks());
    }

    @Test
    void occupiedOffhandWithoutASpareShieldIsShieldMissing() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:torch");
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertFalse(plan.shieldReady());
        assertEquals(CombatOffhandPlanner.SHIELD_MISSING, plan.error());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void missingShieldIsAFailure() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"));
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertFalse(plan.shieldReady());
        assertEquals(CombatOffhandPlanner.SHIELD_MISSING, plan.error());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void nullSnapshotIsShieldMissing() {
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(null);
        assertEquals(CombatOffhandPlanner.SHIELD_MISSING, plan.error());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void armorAndNonInventorySlotsAreNeverSearched() {
        InventorySlot shieldInArmor = new InventorySlot(38, "minecraft:shield", 1);
        InventorySlot emptyOffhand = InventorySlot.empty(40);
        InventorySnapshot snapshot = new InventorySnapshot(
                0, java.util.List.of(), java.util.List.of(emptyOffhand), java.util.List.of(shieldInArmor));
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertEquals(CombatOffhandPlanner.SHIELD_MISSING, plan.error());
        assertTrue(plan.clicks().isEmpty());
    }

    @Test
    void planNeverThrowsAwayOrDuplicatesTheShieldStack() {
        InventorySnapshot snapshot = CombatFixtures.inventory(
                0, Map.of(9, "minecraft:shield"));
        CombatOffhandPlanner.Plan plan = CombatOffhandPlanner.plan(snapshot);
        assertEquals(2, plan.clicks().size());
        assertEquals(9, plan.clicks().get(0));
        assertEquals(45, plan.clicks().get(1));
        assertTrue(plan.clicks().get(0) != plan.clicks().get(1));
    }
}
