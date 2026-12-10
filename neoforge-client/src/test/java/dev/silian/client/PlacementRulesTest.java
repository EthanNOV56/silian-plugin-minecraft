package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * B4b truth table for the clean-room Baritone place-against rule and the local
 * safe target rule. No Minecraft client is started: every fact is a pure
 * boolean, so the table is the single source of truth shared by the snapshot
 * adapter and the live body.
 */
final class PlacementRulesTest {

    @Test
    void fullCubeAndGlassArePlaceAgainstFaces() {
        Facts stone = new Facts();
        assertNull(PlacementRules.supportRejection(stone.build()));

        Facts glass = new Facts();
        glass.fullBlock = true;
        glass.placeAgainst = true;
        assertNull(PlacementRules.supportRejection(glass.build()));

        Facts glazedTerracotta = new Facts();
        glazedTerracotta.fullBlock = true;
        glazedTerracotta.placeAgainst = true;
        assertNull(PlacementRules.supportRejection(glazedTerracotta.build()));

        Facts ice = new Facts();
        ice.fullBlock = true;
        ice.placeAgainst = true;
        assertNull(PlacementRules.supportRejection(ice.build()));
        assertTrue(PlacementRules.canPlaceAgainst(ice.build()));
    }

    @Test
    void legacyFullBlockFactStillCountsAsAFace() {
        // Pre-B4b captures/tests only carried the coarse full-block bit.
        Facts legacy = new Facts();
        legacy.placeAgainst = false;
        assertNull(PlacementRules.supportRejection(legacy.build()));
        assertTrue(PlacementRules.canPlaceAgainst(legacy.build()));
    }

    @Test
    void stairsSlabsFencesWallsAndChestsAreNotFullCubeFaces() {
        for (String name : new String[] {"stairs", "slab", "fence", "wall", "chest", "door"}) {
            Facts partial = new Facts();
            partial.fullBlock = false;
            partial.placeAgainst = false;
            assertEquals(
                    PlacementRules.SUPPORT_NOT_FULL_BLOCK,
                    PlacementRules.supportRejection(partial.build()),
                    name);
            assertFalse(PlacementRules.canPlaceAgainst(partial.build()), name);
        }
    }

    @Test
    void baritoneShapeExclusionsAreRejectedEvenWhenFullCube() {
        Facts shulker = new Facts();
        shulker.fullBlock = true;
        shulker.placeAgainst = true;
        shulker.excludedShape = true;
        assertEquals(
                PlacementRules.SUPPORT_EXCLUDED_SHAPE,
                PlacementRules.supportRejection(shulker.build()));
    }

    @Test
    void supportOutsideBorderOrInsideTheOneBlockMarginIsRejected() {
        Facts outside = new Facts();
        outside.outsideBorder = true;
        assertEquals(
                PlacementRules.SUPPORT_OUTSIDE_WORLD_BORDER,
                PlacementRules.supportRejection(outside.build()));

        Facts margin = new Facts();
        margin.borderMargin = true;
        assertEquals(
                PlacementRules.SUPPORT_OUTSIDE_WORLD_BORDER,
                PlacementRules.supportRejection(margin.build()));

        Facts unloaded = new Facts();
        unloaded.loaded = false;
        assertEquals(
                PlacementRules.SUPPORT_UNLOADED,
                PlacementRules.supportRejection(unloaded.build()));
    }

    @Test
    void replaceableAirAndPlantsAreValidTargets() {
        assertNull(PlacementRules.targetRejection(new Facts().build()));

        Facts grass = new Facts();
        grass.replaceable = true;
        assertNull(PlacementRules.targetRejection(grass.build()));
    }

    @Test
    void waterloggedTargetIsRejectedWithWaterloggedReason() {
        Facts target = new Facts();
        target.replaceable = false;
        target.waterlogged = true;
        target.fluidSource = true;
        assertEquals(
                PlacementRules.TARGET_WATERLOGGED,
                PlacementRules.targetRejection(target.build()));
    }

    @Test
    void blockEntityAndFallingBlockTargetsAreRejected() {
        Facts chest = new Facts();
        chest.replaceable = false;
        chest.blockEntity = true;
        assertEquals(
                PlacementRules.TARGET_BLOCK_ENTITY,
                PlacementRules.targetRejection(chest.build()));

        Facts sand = new Facts();
        sand.replaceable = false;
        sand.fallingBlock = true;
        assertEquals(
                PlacementRules.TARGET_FALLING_BLOCK,
                PlacementRules.targetRejection(sand.build()));
    }

    @Test
    void doublePlantIsRejectedEvenThoughVanillaCanReplaceIt() {
        Facts tallGrass = new Facts();
        tallGrass.doublePlant = true;
        assertEquals(
                PlacementRules.TARGET_DOUBLE_PLANT,
                PlacementRules.targetRejection(tallGrass.build()));
    }

    @Test
    void onlySingleLayerSnowIsAValidTarget() {
        Facts single = new Facts();
        single.snowLayer = true;
        single.thickSnow = false;
        assertNull(PlacementRules.targetRejection(single.build()));

        Facts thick = new Facts();
        thick.snowLayer = true;
        thick.thickSnow = true;
        thick.replaceable = false;
        assertEquals(
                PlacementRules.TARGET_SNOW_LAYER,
                PlacementRules.targetRejection(thick.build()));
    }

    @Test
    void fluidTargetsHaveDistinctSourceAndFlowingReasons() {
        Facts source = new Facts();
        source.replaceable = true;
        source.fluidSource = true;
        assertEquals(
                PlacementRules.TARGET_FLUID_SOURCE,
                PlacementRules.targetRejection(source.build()));

        Facts flowing = new Facts();
        flowing.replaceable = true;
        flowing.fluidFlowing = true;
        assertEquals(
                PlacementRules.TARGET_FLUID_FLOWING,
                PlacementRules.targetRejection(flowing.build()));
    }

    @Test
    void nonReplaceableTargetAndOutsideBorderAreRejected() {
        Facts torch = new Facts();
        torch.replaceable = false;
        assertEquals(
                PlacementRules.TARGET_NOT_REPLACEABLE,
                PlacementRules.targetRejection(torch.build()));

        Facts border = new Facts();
        border.outsideBorder = true;
        assertEquals(
                PlacementRules.TARGET_OUTSIDE_WORLD_BORDER,
                PlacementRules.targetRejection(border.build()));

        Facts unloaded = new Facts();
        unloaded.loaded = false;
        assertEquals(
                PlacementRules.TARGET_UNLOADED,
                PlacementRules.targetRejection(unloaded.build()));
    }

    @Test
    void headroomOnlyRejectsFluidWaterloggedOrUnloadedCells() {
        Facts air = new Facts();
        air.replaceable = false;
        assertNull(PlacementRules.headroomRejection(air.build()),
                "a non-replaceable headroom cell is still a valid stand cell");

        Facts source = new Facts();
        source.fluidSource = true;
        assertEquals(
                PlacementRules.TARGET_FLUID_SOURCE,
                PlacementRules.headroomRejection(source.build()));

        Facts waterlogged = new Facts();
        waterlogged.waterlogged = true;
        assertEquals(
                PlacementRules.TARGET_WATERLOGGED,
                PlacementRules.headroomRejection(waterlogged.build()));

        Facts unloaded = new Facts();
        unloaded.loaded = false;
        assertEquals(
                PlacementRules.TARGET_UNLOADED,
                PlacementRules.headroomRejection(unloaded.build()));
    }

    @Test
    void fluidOnAPlacementFaceHasSourceAndFlowingReasons() {
        Facts source = new Facts();
        source.fullBlock = false;
        source.placeAgainst = false;
        source.fluidSource = true;
        assertEquals(
                PlacementRules.FACE_FLUID_SOURCE,
                PlacementRules.fluidRejection(source.build()));

        Facts flowing = new Facts();
        flowing.fluidFlowing = true;
        assertEquals(
                PlacementRules.FACE_FLUID_FLOWING,
                PlacementRules.fluidRejection(flowing.build()));

        assertNull(PlacementRules.fluidRejection(new Facts().build()));
    }

    @Test
    void genericThrowawayDenylistCoversSpecialPlacements() {
        assertTrue(PlacementRules.isGenericThrowaway("minecraft:dirt"));
        assertTrue(PlacementRules.isGenericThrowaway("minecraft:cobblestone"));
        for (String blocked : new String[] {
            "minecraft:red_bed",
            "minecraft:oak_door",
            "minecraft:oak_sign",
            "minecraft:chest",
            "minecraft:furnace",
            "minecraft:shulker_box",
            "minecraft:tnt",
            "minecraft:white_banner"
        }) {
            assertFalse(PlacementRules.isGenericThrowaway(blocked), blocked);
        }
        assertFalse(PlacementRules.isGenericThrowaway(null));
        assertFalse(PlacementRules.isGenericThrowaway("not an id"));
    }

    @Test
    void airIdsAreRecognisedForRollbackObservation() {
        assertTrue(PlacementRules.isAirId("minecraft:air"));
        assertTrue(PlacementRules.isAirId("minecraft:cave_air"));
        assertTrue(PlacementRules.isAirId("minecraft:void_air"));
        assertFalse(PlacementRules.isAirId("minecraft:stone"));
        assertFalse(PlacementRules.isAirId(null));
    }

    /** Mutable test fact builder; defaults are a full-cube valid support. */
    private static final class Facts {
        private boolean loaded = true;
        private boolean replaceable = true;
        private boolean fluidSource;
        private boolean fluidFlowing;
        private boolean blockEntity;
        private boolean fullBlock = true;
        private boolean placeAgainst = true;
        private boolean excludedShape;
        private boolean fallingBlock;
        private boolean doublePlant;
        private boolean snowLayer;
        private boolean thickSnow;
        private boolean waterlogged;
        private boolean outsideBorder;
        private boolean borderMargin;
        private boolean door;

        private PlacementRules.CellFacts build() {
            return new PlacementRules.CellFacts(
                    loaded,
                    replaceable,
                    fluidSource,
                    fluidFlowing,
                    blockEntity,
                    fullBlock,
                    placeAgainst,
                    excludedShape,
                    fallingBlock,
                    doublePlant,
                    snowLayer,
                    thickSnow,
                    waterlogged,
                    outsideBorder,
                    borderMargin,
                    door);
        }
    }
}
