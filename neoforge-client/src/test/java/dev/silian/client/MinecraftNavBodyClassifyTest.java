package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * Pure fluid-classification tests for the snapshot capture rule.
 *
 * <p>The real {@code BlockState} path cannot be bootstrapped in a pure JUnit
 * process (NeoForge's {@code FeatureFlagLoader} needs a loading mod list), so
 * the waterlogged-collision rule is extracted as
 * {@link MinecraftNavBody#fluidKind(boolean, boolean, boolean)} and tested here
 * without Minecraft startup. The snapshot-to-adapter tests separately exercise
 * the resulting {@link NavBlockKind#WATER_SOLID} value with stairs/coral IDs.
 */
class MinecraftNavBodyClassifyTest {

    @Test
    void plainWaterStaysSwimmableWater() {
        assertEquals(NavBlockKind.WATER, MinecraftNavBody.fluidKind(true, false, true));
    }

    @Test
    void waterloggedCollisionBecomesWaterSolid() {
        // stairs/slabs/mangrove roots have a non-empty collision shape.
        assertEquals(
                NavBlockKind.WATER_SOLID,
                MinecraftNavBody.fluidKind(true, false, false));
    }

    @Test
    void lavaStaysLava() {
        assertEquals(NavBlockKind.LAVA, MinecraftNavBody.fluidKind(false, true, true));
    }

    @Test
    void nonFluidBlocksHaveNoFluidKind() {
        assertNull(MinecraftNavBody.fluidKind(false, false, false));
        assertNull(MinecraftNavBody.fluidKind(false, false, true));
    }

    @Test
    void waterCancellationIsOptOutOnlyForTheV2AllowWaterRun() {
        assertNull(MinecraftNavBody.hazardReason(false, false, false));
        assertNull(MinecraftNavBody.hazardReason(false, false, true));

        assertEquals("water", MinecraftNavBody.hazardReason(true, false, false),
                "v1 and allow_water=false keep cancelling in water");
        assertNull(MinecraftNavBody.hazardReason(true, false, true),
                "v2 + allow_water permits swimming");
        assertEquals("lava", MinecraftNavBody.hazardReason(false, true, true));
        assertEquals("lava", MinecraftNavBody.hazardReason(true, true, true),
                "lava is terminal even with allow_water=true");
    }
}
