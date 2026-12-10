package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Pure M4b1b2 live-adapter helpers: throwaway id and placement face policy. */
final class NavBlockOpsPolicyTest {

    @Test
    void genericThrowawayAcceptsOrdinaryFullBlocks() {
        assertTrue(NavBlockOpsPolicy.isGenericThrowaway("minecraft:dirt"));
        assertTrue(NavBlockOpsPolicy.isGenericThrowaway("minecraft:stone"));
        assertTrue(NavBlockOpsPolicy.isGenericThrowaway("minecraft:cobblestone"));
        assertTrue(NavBlockOpsPolicy.isGenericThrowaway("mod:plain_block"));
    }

    @Test
    void genericThrowawayRejectsBedsDoorsSignsContainersAndInvalidIds() {
        for (String id : List.of(
                "minecraft:red_bed",
                "minecraft:oak_door",
                "minecraft:oak_trapdoor",
                "minecraft:oak_sign",
                "minecraft:oak_wall_sign",
                "minecraft:white_banner",
                "minecraft:chest",
                "minecraft:trapped_chest",
                "minecraft:shulker_box",
                "minecraft:furnace",
                "minecraft:tnt",
                "minecraft:beacon",
                "minecraft:decorated_pot",
                "minecraft:respawn_anchor",
                "dirt",
                "",
                " ")) {
            assertFalse(
                    NavBlockOpsPolicy.isGenericThrowaway(id),
                    "expected non-throwaway for " + id);
        }
        assertFalse(NavBlockOpsPolicy.isGenericThrowaway(null));
    }

    @Test
    void chooseThrowawayKeepsTheOrderedCandidatePreference() {
        assertEquals(
                "minecraft:dirt",
                NavBlockOpsPolicy.chooseThrowaway(List.of(
                        "minecraft:red_bed",
                        "minecraft:oak_door",
                        "minecraft:dirt",
                        "minecraft:stone")));
        assertNull(NavBlockOpsPolicy.chooseThrowaway(List.of(
                "minecraft:red_bed", "minecraft:chest")));
        assertNull(NavBlockOpsPolicy.chooseThrowaway(List.of()));
        assertNull(NavBlockOpsPolicy.chooseThrowaway(null));
    }

    @Test
    void supportFaceForTheFiveLegalOffsetsIsFixed() {
        assertEquals(Direction.WEST, NavBlockOpsPolicy.supportFaceForOffset(1, 0, 0));
        assertEquals(Direction.EAST, NavBlockOpsPolicy.supportFaceForOffset(-1, 0, 0));
        assertEquals(Direction.NORTH, NavBlockOpsPolicy.supportFaceForOffset(0, 0, 1));
        assertEquals(Direction.SOUTH, NavBlockOpsPolicy.supportFaceForOffset(0, 0, -1));
        assertEquals(Direction.UP, NavBlockOpsPolicy.supportFaceForOffset(0, -1, 0));
        assertNull(NavBlockOpsPolicy.supportFaceForOffset(0, 1, 0));
        assertNull(NavBlockOpsPolicy.supportFaceForOffset(1, 1, 0));
        assertNull(NavBlockOpsPolicy.supportFaceForOffset(0, 0, 0));
    }

    @Test
    void fiveFaceSupportAcceptsSideAndBelowSupportsOnly() {
        GatherBlock target = new GatherBlock(2, 63, 0);
        assertTrue(NavBlockOpsPolicy.isFiveFaceSupport(
                target, PlaceSupport.of(2, 62, 0, Direction.UP)));
        assertTrue(NavBlockOpsPolicy.isFiveFaceSupport(
                target, PlaceSupport.of(3, 63, 0, Direction.WEST)));
        assertTrue(NavBlockOpsPolicy.isFiveFaceSupport(
                target, PlaceSupport.of(1, 63, 0, Direction.EAST)));
        assertTrue(NavBlockOpsPolicy.isFiveFaceSupport(
                target, PlaceSupport.of(2, 63, 1, Direction.NORTH)));
        assertTrue(NavBlockOpsPolicy.isFiveFaceSupport(
                target, PlaceSupport.of(2, 63, -1, Direction.SOUTH)));
        assertFalse(NavBlockOpsPolicy.isFiveFaceSupport(
                target, PlaceSupport.of(2, 64, 0, Direction.DOWN)));
        assertFalse(NavBlockOpsPolicy.isFiveFaceSupport(
                target, PlaceSupport.of(2, 62, 0, Direction.DOWN)));
        assertFalse(NavBlockOpsPolicy.isFiveFaceSupport(
                target, PlaceSupport.of(3, 63, 0, Direction.EAST)));
        assertFalse(NavBlockOpsPolicy.isFiveFaceSupport(target, null));
    }

    @Test
    void hasFiveFaceSupportIgnoresTheAboveCell() {
        GatherBlock target = new GatherBlock(2, 63, 0);
        assertTrue(NavBlockOpsPolicy.hasFiveFaceSupport(
                target,
                List.of(
                        PlaceSupport.of(2, 64, 0, Direction.DOWN),
                        PlaceSupport.of(2, 62, 0, Direction.UP))));
        assertFalse(NavBlockOpsPolicy.hasFiveFaceSupport(
                target, List.of(PlaceSupport.of(2, 64, 0, Direction.DOWN))));
        assertFalse(NavBlockOpsPolicy.hasFiveFaceSupport(target, List.of()));
        assertFalse(NavBlockOpsPolicy.hasFiveFaceSupport(target, null));
    }
}
