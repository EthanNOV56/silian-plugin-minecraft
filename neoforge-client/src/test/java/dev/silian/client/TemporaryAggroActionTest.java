package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

final class TemporaryAggroActionTest {
    @Test
    void firstInReachUsesAnEmptyHandAttackAndNeverADuel() {
        assertEquals(
                TemporaryAggroAction.Action.EMPTY_ATTACK,
                TemporaryAggroAction.decide(
                        TemporaryAggroTracker.Decision.FIRST, true, true, true, true));
    }

    @Test
    void firstOutOfReachOrUnchargedOrWithoutAnEmptySlotPends() {
        assertEquals(
                TemporaryAggroAction.Action.PENDING,
                TemporaryAggroAction.decide(
                        TemporaryAggroTracker.Decision.FIRST, false, true, true, true));
        assertEquals(
                TemporaryAggroAction.Action.PENDING,
                TemporaryAggroAction.decide(
                        TemporaryAggroTracker.Decision.FIRST, true, true, false, true));
        assertEquals(
                TemporaryAggroAction.Action.PENDING,
                TemporaryAggroAction.decide(
                        TemporaryAggroTracker.Decision.FIRST, true, true, true, false));
    }

    @Test
    void onlyRepeatStartsADuelAndAimOnlyDoesNothing() {
        assertEquals(
                TemporaryAggroAction.Action.DUEL,
                TemporaryAggroAction.decide(
                        TemporaryAggroTracker.Decision.REPEAT, true, true, true, true));
        assertEquals(
                TemporaryAggroAction.Action.NONE,
                TemporaryAggroAction.decide(
                        TemporaryAggroTracker.Decision.AIM_ONLY, true, true, true, true));
    }

    @Test
    void emptySlotSelectionSkipsOccupiedAndFoodSlots() {
        InventorySnapshot inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:iron_sword", 1),
                        new InventorySlot(1, "minecraft:bread", 1, false, true, 5, 6.0F),
                        InventorySlot.empty(2)),
                List.of(),
                List.of());
        assertEquals(2, TemporaryAggroAction.emptyHotbarSlot(inventory));
    }
}
