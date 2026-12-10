package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pure capture-helper mapping tests for {@link NavCellFlags}. */
class NavCellFlagsTest {

    @Test
    void everyCaptureBooleanMapsToItsOwnBit() {
        assertEquals(NavCellFlags.FLUID_SOURCE, NavCellFlags.bits(
                true, false, false, false, false, false, false, false, false, false, false));
        assertEquals(NavCellFlags.FLUID_FLOWING, NavCellFlags.bits(
                false, true, false, false, false, false, false, false, false, false, false));
        assertEquals(NavCellFlags.REPLACEABLE, NavCellFlags.bits(
                false, false, true, false, false, false, false, false, false, false, false));
        assertEquals(NavCellFlags.BLOCK_ENTITY, NavCellFlags.bits(
                false, false, false, true, false, false, false, false, false, false, false));
        assertEquals(NavCellFlags.FULL_BLOCK, NavCellFlags.bits(
                false, false, false, false, true, false, false, false, false, false, false));
        assertEquals(NavCellFlags.DOOR, NavCellFlags.bits(
                false, false, false, false, false, true, false, false, false, false, false));
        assertEquals(NavCellFlags.BED, NavCellFlags.bits(
                false, false, false, false, false, false, true, false, false, false, false));
        assertEquals(NavCellFlags.SIGN, NavCellFlags.bits(
                false, false, false, false, false, false, false, true, false, false, false));
        assertEquals(NavCellFlags.FALLING_BLOCK, NavCellFlags.bits(
                false, false, false, false, false, false, false, false, true, false, false));
        assertEquals(NavCellFlags.UNBREAKABLE, NavCellFlags.bits(
                false, false, false, false, false, false, false, false, false, true, false));
        assertEquals(NavCellFlags.AVOID_BREAKING, NavCellFlags.bits(
                false, false, false, false, false, false, false, false, false, false, true));
    }

    @Test
    void allFalseProducesTheFailClosedZeroWord() {
        assertEquals(0, NavCellFlags.bits(
                false, false, false, false, false, false, false, false, false, false, false));
    }

    @Test
    void allTrueProducesTheUnionOfEveryBit() {
        int expected = NavCellFlags.FLUID_SOURCE
                | NavCellFlags.FLUID_FLOWING
                | NavCellFlags.REPLACEABLE
                | NavCellFlags.BLOCK_ENTITY
                | NavCellFlags.FULL_BLOCK
                | NavCellFlags.DOOR
                | NavCellFlags.BED
                | NavCellFlags.SIGN
                | NavCellFlags.FALLING_BLOCK
                | NavCellFlags.UNBREAKABLE
                | NavCellFlags.AVOID_BREAKING;

        assertEquals(expected, NavCellFlags.bits(
                true, true, true, true, true, true, true, true, true, true, true));
        assertTrue(NavCellFlags.has(expected, NavCellFlags.CRITICAL));
        assertTrue(NavCellFlags.any(expected, NavCellFlags.FLUID));
    }

    @Test
    void b4aDoorStateAndClimbableFactsMapToTheirOwnBits() {
        assertEquals(NavCellFlags.DOOR | NavCellFlags.DOOR_OPEN, NavCellFlags.bits(
                false, false, false, false, false, true, true, false, false, false,
                false, false, false, false, false));
        assertEquals(NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, NavCellFlags.bits(
                false, false, false, false, false, true, false, true, false, false,
                false, false, false, false, false));
        assertEquals(NavCellFlags.DOOR | NavCellFlags.DOOR_IRON, NavCellFlags.bits(
                false, false, false, false, false, true, false, false, true, false,
                false, false, false, false, false));
        assertEquals(NavCellFlags.CLIMBABLE, NavCellFlags.bits(
                false, false, false, false, false, false, false, false, false, true,
                false, false, false, false, false));

        int full = NavCellFlags.bits(
                false, false, false, false, false, true, true, true, false, true,
                false, false, false, false, false);
        assertEquals(NavCellFlags.DOOR
                        | NavCellFlags.DOOR_OPEN
                        | NavCellFlags.DOOR_WOODEN
                        | NavCellFlags.CLIMBABLE,
                full);
        assertTrue(NavCellFlags.any(full, NavCellFlags.CRITICAL),
                "a door stays in the critical destructive-protection mask");
    }

    @Test
    void legacyBitOverloadLeavesTheB4aBitsOff() {
        int legacy = NavCellFlags.bits(
                false, false, false, false, false, true, false, false, false, false, false);
        assertEquals(NavCellFlags.DOOR, legacy);
        assertFalse(NavCellFlags.any(
                legacy,
                NavCellFlags.DOOR_OPEN
                        | NavCellFlags.DOOR_WOODEN
                        | NavCellFlags.DOOR_IRON
                        | NavCellFlags.CLIMBABLE));
    }

    @Test
    void b4bPlacementFactsMapToTheirOwnBits() {
        int flags = NavCellFlags.withPlacementFacts(
                0, true, false, true, true, true, true, true);

        assertTrue(NavCellFlags.has(flags, NavCellFlags.PLACE_AGAINST));
        assertTrue(NavCellFlags.has(flags, NavCellFlags.DOUBLE_PLANT));
        assertTrue(NavCellFlags.has(flags, NavCellFlags.SNOW_LAYER));
        assertTrue(NavCellFlags.has(flags, NavCellFlags.WATERLOGGED));
        assertTrue(NavCellFlags.has(flags, NavCellFlags.OUTSIDE_BORDER));
        assertTrue(NavCellFlags.has(flags, NavCellFlags.BORDER_MARGIN));
        assertFalse(NavCellFlags.any(flags, NavCellFlags.NOT_PLACE_AGAINST));
        assertTrue(NavCellFlags.placeAgainst(flags));
    }

    @Test
    void placeAgainstExclusionWinsOverFullBlockAndExplicitBit() {
        int shulker = NavCellFlags.withPlacementFacts(
                NavCellFlags.FULL_BLOCK,
                true,
                true,
                false,
                false,
                false,
                false,
                false);
        assertTrue(NavCellFlags.has(shulker, NavCellFlags.FULL_BLOCK));
        assertTrue(NavCellFlags.has(shulker, NavCellFlags.PLACE_AGAINST));
        assertTrue(NavCellFlags.has(shulker, NavCellFlags.NOT_PLACE_AGAINST));
        assertFalse(NavCellFlags.placeAgainst(shulker));

        int legacyStone = NavCellFlags.FULL_BLOCK;
        assertTrue(NavCellFlags.placeAgainst(legacyStone),
                "pre-B4b full-block captures keep working as faces");

        int stairs = 0;
        assertFalse(NavCellFlags.placeAgainst(stairs));
    }

    @Test
    void onlySingleLayerSnowIsReplaceableForPlacement() {
        assertTrue(NavCellFlags.replaceableForPlacement(true, true, 1));
        for (int layers = 2; layers <= 8; layers++) {
            assertFalse(NavCellFlags.replaceableForPlacement(true, true, layers),
                    "layers " + layers);
        }
        assertTrue(NavCellFlags.replaceableForPlacement(true, false, 8),
                "non-snow replaceable blocks ignore the layer field");
        assertFalse(NavCellFlags.replaceableForPlacement(false, true, 1));
        assertFalse(NavCellFlags.replaceableForPlacement(false, false, 0));
    }
}
