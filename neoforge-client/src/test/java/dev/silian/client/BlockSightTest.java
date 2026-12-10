package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/**
 * Pure tests for the LOS clip endpoint inset. Point and block math are plain
 * Minecraft value types, so no client bootstrap or level is needed.
 */
final class BlockSightTest {
    private static final BlockPos POS = new BlockPos(10, 64, -3);

    @Test
    void topFaceCenterIsPulledJustInsideTheBlock() {
        // Same point as faceCenter(POS, Direction.UP); the exact y=65 boundary
        // is the case where level.clip can miss the expected block.
        Vec3 topCenter = new Vec3(10.5, 65.0, -2.5);

        Vec3 inset = BlockSight.insetTowardCenter(topCenter, POS);

        assertEquals(10.5, inset.x, 1e-9);
        assertEquals(64.99, inset.y, 1e-9);
        assertEquals(-2.5, inset.z, 1e-9);
        assertInsideBlock(inset);
        assertEquals(BlockSight.CLIP_INSET, inset.distanceTo(topCenter), 1e-9);
    }

    @Test
    void sideFaceCenterIsPulledJustInsideTheBlock() {
        Vec3 eastCenter = new Vec3(11.0, 64.5, -2.5);

        Vec3 inset = BlockSight.insetTowardCenter(eastCenter, POS);

        assertEquals(10.99, inset.x, 1e-9);
        assertEquals(64.5, inset.y, 1e-9);
        assertEquals(-2.5, inset.z, 1e-9);
        assertInsideBlock(inset);
    }

    @Test
    void blockCenterIsReturnedUnchanged() {
        Vec3 center = Vec3.atCenterOf(POS);

        assertSame(center, BlockSight.insetTowardCenter(center, POS));
    }

    @Test
    void nearZeroDeltaIsReturnedUnchanged() {
        Vec3 almostCenter = Vec3.atCenterOf(POS).add(1e-7, -1e-7, 1e-7);

        assertSame(almostCenter, BlockSight.insetTowardCenter(almostCenter, POS));
    }

    @Test
    void targetOutsideTheBlockIsNotSnappedIntoIt() {
        Vec3 outside = new Vec3(14.0, 64.5, -2.5);

        Vec3 inset = BlockSight.insetTowardCenter(outside, POS);

        assertEquals(13.99, inset.x, 1e-9);
        assertTrue(inset.x > POS.getX() + 1.0, "outside target must stay outside the block");
        assertEquals(BlockSight.CLIP_INSET, inset.distanceTo(outside), 1e-9);
    }

    @Test
    void snapshotLineOfSightSeesAnOpenFaceThroughAir() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(4);
        builder.set(2, 64, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        NavWorldSnapshot world = builder.build();

        assertTrue(BlockSight.hasLineOfSight(
                world,
                NavTestWorld.player(0, 64, 0),
                new GatherBlock(2, 64, 0),
                Direction.WEST));
    }

    @Test
    void snapshotLineOfSightStopsAtAnOpaqueCellBeforeTheTarget() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(4);
        builder.set(2, 64, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        builder.set(1, 65, 0, NavBlockKind.SOLID, "minecraft:stone");
        NavWorldSnapshot world = builder.build();

        assertFalse(BlockSight.hasLineOfSight(
                world,
                NavTestWorld.player(0, 64, 0),
                new GatherBlock(2, 64, 0),
                Direction.WEST));
    }

    private static void assertInsideBlock(Vec3 point) {
        assertTrue(point.x > POS.getX() && point.x < POS.getX() + 1.0, "x must be inside");
        assertTrue(point.y > POS.getY() && point.y < POS.getY() + 1.0, "y must be inside");
        assertTrue(point.z > POS.getZ() && point.z < POS.getZ() + 1.0, "z must be inside");
    }
}
