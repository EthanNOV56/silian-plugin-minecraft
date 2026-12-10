package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/**
 * Pure geometry/constant contract for the Minecraft-backed body. No client
 * startup is needed for these helpers.
 */
final class MinecraftCombatBodyTest {
    private static final AABB BODY_BOX = new AABB(-0.3, 0.0, -0.3, 0.3, 1.8, 0.3);

    @Test
    void projectileScanRangeIsThirtyTwoBlocks() {
        assertEquals(32.0, MinecraftCombatBody.PROJECTILE_SCAN_RANGE, 1.0E-9);
    }

    @Test
    void aProjectileOnACollisionCourseReportsImpactTicks() {
        // 16.8 -> 0.3 front face = 16.5 blocks at 3 blocks/tick = 5.5 ticks.
        double ticks = MinecraftCombatBody.impactTicks(
                new Vec3(0.0, 1.0, 16.8),
                new Vec3(0.0, 0.0, -3.0),
                BODY_BOX);
        assertEquals(5.5, ticks, 1.0E-9);
    }

    @Test
    void aStationaryProjectileIsIgnored() {
        assertEquals(
                -1.0,
                MinecraftCombatBody.impactTicks(
                        new Vec3(0.0, 1.0, 10.0), new Vec3(0.0, 0.0, 0.0), BODY_BOX),
                1.0E-9);
    }

    @Test
    void aProjectileThatMissesTheBoxIsIgnored() {
        assertEquals(
                -1.0,
                MinecraftCombatBody.impactTicks(
                        new Vec3(5.0, 1.0, 10.0), new Vec3(0.0, 0.0, -3.0), BODY_BOX),
                1.0E-9);
        assertEquals(
                -1.0,
                MinecraftCombatBody.impactTicks(
                        new Vec3(0.0, 1.0, 10.0), new Vec3(0.0, 0.0, 3.0), BODY_BOX),
                1.0E-9);
    }

    @Test
    void aProjectileAlreadyInsideTheBoxReportsZeroTicks() {
        assertEquals(
                0.0,
                MinecraftCombatBody.impactTicks(
                        new Vec3(0.0, 1.0, 0.0), new Vec3(0.0, 0.0, -3.0), BODY_BOX),
                1.0E-9);
    }

    @Test
    void theHitboxIsInflatedSlightly() {
        assertEquals(0.3, MinecraftCombatBody.PROJECTILE_HITBOX_INFLATE, 1.0E-9);
    }

    @Test
    void creeperFuseTicksUseTheVanillaSwellScale() {
        assertEquals(16, MinecraftCombatBody.creeperFuseTicks(true, 0.5F));
        assertEquals(5, MinecraftCombatBody.creeperFuseTicks(true, 0.89F));
        assertEquals(30, MinecraftCombatBody.creeperFuseTicks(true, 0.0F));
        assertEquals(-1, MinecraftCombatBody.creeperFuseTicks(false, 0.5F));
        assertEquals(-1, MinecraftCombatBody.creeperFuseTicks(true, Float.NaN));
        assertEquals(0, MinecraftCombatBody.creeperFuseTicks(true, 2.0F));
    }
}
