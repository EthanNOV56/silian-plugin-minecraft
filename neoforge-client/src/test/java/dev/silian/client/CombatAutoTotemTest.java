package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

final class CombatAutoTotemTest {
    private static final String TOTEM = CombatAutoTotem.TOTEM_ITEM;

    @Test
    void disabledNeverSwapsEvenAtOneHealth() {
        CombatAutoTotem.Decision decision = decide(false, 1.0F, 10, inventory(20, TOTEM, null), true);
        assertFalse(decision.swap());
        assertEquals("disabled", decision.reason());
    }

    @Test
    void alreadyHoldingATotemNeedsNoAction() {
        CombatAutoTotem.Decision decision =
                decide(true, 1.0F, 10, inventory(20, TOTEM, TOTEM), true);
        assertFalse(decision.swap());
        assertEquals("already_offhand", decision.reason());
    }

    @Test
    void noTotemIsANormalNoOp() {
        CombatAutoTotem.Decision decision =
                decide(true, 1.0F, 10, CombatFixtures.inventory(0, Map.of()), true);
        assertFalse(decision.swap());
        assertEquals("no_totem", decision.reason());
    }

    @Test
    void highHealthWithoutAnIncomingThreatKeepsTheOffhand() {
        CombatAutoTotem.Decision decision =
                decide(true, 18.0F, 10, inventory(20, TOTEM, "minecraft:shield"), true);
        assertFalse(decision.swap());
        assertEquals("not_threatened", decision.reason());
    }

    @Test
    void lowHealthSwapsTheInventoryTotemIntoTheOffhand() {
        CombatAutoTotem.Decision decision =
                decide(true, 6.0F, 10, inventory(20, TOTEM, "minecraft:shield"), true);
        assertTrue(decision.swap());
        assertEquals("low_health", decision.reason());
        assertEquals(20, decision.sourceSlot());
    }

    @Test
    void lethalIncomingDamageSwapsBeforeTheThreshold() {
        CombatAutoTotem.Decision decision = CombatAutoTotem.decide(
                true,
                12.0F,
                10,
                inventory(20, TOTEM, null),
                true,
                14.0,
                -1);
        assertTrue(decision.swap());
        assertEquals("lethal", decision.reason());
    }

    @Test
    void nonLethalIncomingDamageDoesNotSwapAtHighHealth() {
        CombatAutoTotem.Decision decision = CombatAutoTotem.decide(
                true,
                18.0F,
                10,
                inventory(20, TOTEM, null),
                true,
                4.0,
                -1);
        assertFalse(decision.swap());
        assertEquals("not_threatened", decision.reason());
    }

    @Test
    void activeUseOrNonEmptyCursorDefersTheSwap() {
        CombatAutoTotem.Decision decision = CombatAutoTotem.decide(
                true, 4.0F, 10, inventory(20, TOTEM, null), false, 0.0, -1);
        assertFalse(decision.swap());
        assertEquals("busy", decision.reason());
    }

    @Test
    void boundedCooldownPreventsClickSpam() {
        CombatAutoTotem.Decision decision = CombatAutoTotem.decide(
                true, 4.0F, 10, inventory(20, TOTEM, null), true, 0.0, 3);
        assertFalse(decision.swap());
        assertEquals("cooldown", decision.reason());
        assertTrue(CombatAutoTotem.decide(
                        true, 4.0F, 10, inventory(20, TOTEM, null), true, 0.0,
                        CombatAutoTotem.MIN_SWAP_INTERVAL_TICKS)
                .swap());
    }

    @Test
    void armorAndOffhandSlotsAreNeverTotemSources() {
        InventorySnapshot snapshot = new InventorySnapshot(
                0,
                CombatFixtures.inventory(0, Map.of()).inventory(),
                java.util.List.of(InventorySlot.empty(40)),
                java.util.List.of(new InventorySlot(38, TOTEM, 1)));
        CombatAutoTotem.Decision decision = CombatAutoTotem.decide(
                true, 2.0F, 10, snapshot, true, 0.0, -1);
        assertFalse(decision.swap());
        assertEquals("no_totem", decision.reason());
    }

    private static CombatAutoTotem.Decision decide(
            boolean enabled,
            float health,
            int threshold,
            InventorySnapshot inventory,
            boolean canSwap) {
        return CombatAutoTotem.decide(enabled, health, threshold, inventory, canSwap, 0.0, -1);
    }

    private static InventorySnapshot inventory(int sourceSlot, String item, String offhandItem) {
        return CombatFixtures.inventory(0, Map.of(sourceSlot, item), offhandItem);
    }
}
