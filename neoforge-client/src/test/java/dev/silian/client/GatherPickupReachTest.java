package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class GatherPickupReachTest {
    @Test
    void holeFloorStandCanPickUpItemInTheHole() {
        // Mined block at y=63 leaves the item at y=63.25; the hole floor is the
        // foot block y=63.
        assertTrue(GatherPickupReach.standCanPickup(5, 63, 5, 5.5, 63.25, 5.5));
    }

    @Test
    void rimOneBlockAboveCannotPickUpTheItem() {
        // Same horizontal distance, one block higher: the inflated player box
        // starts at 63.5 while the item box ends at 63.5, so vanilla does not
        // collect it from the rim.
        assertFalse(GatherPickupReach.standCanPickup(5, 64, 5, 5.5, 63.25, 5.5));
    }

    @Test
    void sameLevelAdjacentStandPicksUp() {
        assertTrue(GatherPickupReach.standCanPickup(5, 64, 5, 6.5, 64.0, 5.5));
    }

    @Test
    void distantStandOrItemFarBelowIsRejected() {
        assertFalse(GatherPickupReach.standCanPickup(0, 64, 0, 5.5, 64.0, 0.5));
        assertFalse(GatherPickupReach.standCanPickup(5, 64, 5, 5.5, 60.0, 5.5));
    }
}
