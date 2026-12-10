package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class GatherToolSelectorTest {
    private static final GatherTool HAND = GatherTool.empty(8);

    @Test
    void choosesFastestUsableAxeThenDurability() {
        GatherToolSelector.Selection selection = GatherToolSelector.select(
                List.of(
                        new GatherTool(0, "minecraft:stone_axe", 4.0F, 40, false),
                        new GatherTool(1, "minecraft:iron_axe", 6.0F, 30, false),
                        new GatherTool(2, "minecraft:diamond_axe", 8.0F, 10, false)),
                HAND,
                false);
        assertTrue(selection.success());
        assertEquals(2, selection.tool().slot());
        assertEquals("minecraft:diamond_axe", selection.tool().id());
    }

    @Test
    void woodFallsBackToEmptyHandButAnExhaustedAxeStillFails() {
        GatherToolSelector.Selection selection = GatherToolSelector.select(
                List.of(new GatherTool(0, "minecraft:iron_axe", 6.0F, 4, false)), HAND, false);
        assertEquals("tool_exhausted", selection.error());

        GatherToolSelector.Selection empty = GatherToolSelector.select(List.of(), HAND, false);
        assertTrue(empty.success());
        assertTrue(empty.tool().empty());
        assertEquals(8, empty.tool().slot());
    }

    @Test
    void noEmptyHandSlotFailsWithoutToolFallback() {
        GatherToolSelector.Selection none = GatherToolSelector.select(List.of(), null, false);
        assertFalse(none.success());
        assertEquals("no_empty_slot", none.error());
        assertNull(none.tool());
    }

    @Test
    void stoneRequiresAPickaxeSoWoodenHandSelectionIsNotEnough() {
        // The fake list models what the body passes for stone: a wooden pickaxe
        // is not a correct tool, so the tool list is empty and the hand fallback
        // is suppressed because the block requires a tool.
        GatherToolSelector.Selection missing = GatherToolSelector.select(List.of(), null, true);
        assertFalse(missing.success());
        assertEquals("tool_required", missing.error());

        GatherToolSelector.Selection wooden = GatherToolSelector.select(
                List.of(new GatherTool(1, "minecraft:wooden_pickaxe", 2.0F, 59, false)), null, true);
        assertTrue(wooden.success());
        assertEquals("minecraft:wooden_pickaxe", wooden.tool().id());
    }

    @Test
    void ironRequiresStoneTierOrBetterPickaxe() {
        // For iron the body filters out a wooden pickaxe, leaving only
        // tool_required; a stone pickaxe is accepted.
        GatherToolSelector.Selection missing = GatherToolSelector.select(List.of(), null, true);
        assertEquals("tool_required", missing.error());

        GatherToolSelector.Selection stone = GatherToolSelector.select(
                List.of(new GatherTool(3, "minecraft:stone_pickaxe", 4.0F, 131, false)), null, true);
        assertTrue(stone.success());
        assertEquals(3, stone.tool().slot());
        assertEquals("minecraft:stone_pickaxe", stone.tool().id());
    }

    @Test
    void lowDurabilityPickaxeIsReportedEvenWithoutEmptyHandFallback() {
        GatherToolSelector.Selection selection = GatherToolSelector.select(
                List.of(new GatherTool(0, "minecraft:stone_pickaxe", 4.0F, 5, false)), null, true);
        assertFalse(selection.success());
        assertEquals("tool_exhausted", selection.error());
    }
}
