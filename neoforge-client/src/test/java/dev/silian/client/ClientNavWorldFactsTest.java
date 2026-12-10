package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavSettings;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M4b1a truth tables for the {@link ClientNavWorld} block-operation hooks.
 *
 * <p>These tests use the same immutable snapshot the A* worker sees. They do not
 * bootstrap Minecraft: every fact (tool speed, block entity, fluid, full block,
 * replaceability, ...) is a {@link NavCellFlags} bit or a captured value, so the
 * adapter rules can be exercised in a plain JUnit process.
 */
class ClientNavWorldFactsTest {

    private static final int MIN = -2;
    private static final int SIZE = 5;

    @Test
    void plainFullBlockWithAToolSpeedCanBeBroken() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);

        ClientNavWorld world = world(snapshot(builder), true, false);

        assertTrue(world.canBreak(1, 1, 0));
        assertEquals(1.0 / 1.0 + ClientNavWorld.BREAK_ADDITIONAL_PENALTY,
                world.breakCost(1, 1, 0), 1.0e-9);
    }

    @Test
    void legacyFactoryKeepsEveryBlockOperationOff() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);
        NavSnapshot snapshot = snapshot(builder);
        ClientNavWorld world = ClientNavWorld.of(snapshot);

        assertFalse(world.canBreak(1, 1, 0));
        assertFalse(world.canPlace(1, 1, 0));
        assertFalse(world.isProtected(1, 1, 0));
        assertEquals(0.0, world.placeCost(1, 1, 0), 1.0e-9);
    }

    @Test
    void breakRequiresTheExplicitAllowBreakOptIn() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);

        ClientNavWorld world = world(snapshot(builder), false, false);

        assertFalse(world.canBreak(1, 1, 0));
    }

    @Test
    void breakRejectsUnloadedAndOutsideCells() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.UNLOADED, null);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
        assertFalse(world.canBreak(10, 1, 0));
    }

    @Test
    void blockEntityIsNeverBroken() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:chest")
                .facts(1, 1, 0, NavCellFlags.FULL_BLOCK | NavCellFlags.BLOCK_ENTITY, 1.0F);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
    }

    @Test
    void doorBedAndSignAreNeverBroken() {
        for (int flag : List.of(NavCellFlags.DOOR, NavCellFlags.BED, NavCellFlags.SIGN)) {
            NavWorldSnapshot.Builder builder = baseBuilder();
            builder.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:oak_door")
                    .facts(1, 1, 0, NavCellFlags.FULL_BLOCK | flag, 1.0F);
            ClientNavWorld world = world(snapshot(builder), true, false);

            assertFalse(world.canBreak(1, 1, 0), "flag " + flag);
        }
    }

    @Test
    void adjacentFluidSourceRejectsTheBreak() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);
        builder.set(2, 1, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(2, 1, 0, NavCellFlags.REPLACEABLE | NavCellFlags.FLUID_SOURCE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
    }

    @Test
    void flowingFluidWithNonLiquidBelowRejectsTheBreak() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);
        builder.set(2, 1, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(2, 1, 0, NavCellFlags.FLUID_FLOWING, 0.0F);
        // (2,0,0) stays the solid stone floor: the flowing cell would fall.
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
    }

    @Test
    void flowingFluidWithLiquidBelowDoesNotRejectTheBreak() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);
        builder.set(2, 1, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(2, 1, 0, NavCellFlags.FLUID_FLOWING, 0.0F);
        builder.set(2, 0, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(2, 0, 0, NavCellFlags.FLUID_SOURCE | NavCellFlags.REPLACEABLE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertTrue(world.canBreak(1, 1, 0));
    }

    @Test
    void unloadedFluidNeighbourFailsClosed() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);
        builder.set(2, 1, 0, NavBlockKind.UNLOADED, null);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
    }

    @Test
    void fallingBlockAboveRejectsTheBreak() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);
        builder.set(1, 2, 0, NavBlockKind.SOLID, "minecraft:sand")
                .facts(1, 2, 0, NavCellFlags.FULL_BLOCK | NavCellFlags.FALLING_BLOCK, 1.0F);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
    }

    @Test
    void unbreakableIceAndInfestedBlocksAreRejected() {
        for (int flag : List.of(
                NavCellFlags.UNBREAKABLE,
                NavCellFlags.AVOID_BREAKING)) {
            NavWorldSnapshot.Builder builder = baseBuilder();
            builder.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:bedrock")
                    .facts(1, 1, 0, NavCellFlags.FULL_BLOCK | flag, 1.0F);
            ClientNavWorld world = world(snapshot(builder), true, false);

            assertFalse(world.canBreak(1, 1, 0), "flag " + flag);
        }
    }

    @Test
    void playerSupportFootprintIsNeverMined() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 0, 0, 0);
        ClientNavWorld world = world(snapshot(builder), true, false);

        // Player foot is (-1, 1, 0); (0, 0, 0) is inside the 3x3 support layer.
        assertFalse(world.canBreak(0, 0, 0));
        // Two blocks away on X is outside the support footprint.
        assertTrue(world.canBreak(1, 0, 0));
    }

    @Test
    void playerOccupiedCellIsNeverMined() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, -1, 1, 0);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(-1, 1, 0));
    }

    @Test
    void missingToolSpeedFailsClosed() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:stone")
                .facts(1, 1, 0, NavCellFlags.FULL_BLOCK, 0.0F);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
        assertEquals(0.0, world.breakCost(1, 1, 0), 1.0e-9);
    }

    @Test
    void breakCostIsTheBareBaritoneBaseAndNeverPreScaled() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:stone")
                .facts(1, 1, 0, NavCellFlags.FULL_BLOCK, 4.0F);
        NavSettings settings = NavSettings.builder()
                .allowBreak(true)
                .allowSprint(false)
                .allowDiagonal(false)
                .breakCostScale(7.0)
                .placeCost(99.0)
                .build();
        NavSnapshot snapshot = snapshot(builder);
        ClientNavWorld world = ClientNavWorld.of(
                snapshot, settings, HomeGuard.from(snapshot, true, 16, false));

        assertEquals(1.0 / 4.0 + 2.0, world.breakCost(1, 1, 0), 1.0e-9);
        assertTrue(world.canBreak(1, 1, 0));
        assertEquals(0.0, world.placeCost(1, 1, 0), 1.0e-9);
    }

    @Test
    void waterloggedSolidIsRejectedEvenThoughItMapsToSolid() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.WATER_SOLID, "minecraft:oak_stairs")
                .facts(1, 1, 0, NavCellFlags.FULL_BLOCK | NavCellFlags.FLUID_SOURCE, 1.0F);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
    }

    @Test
    void partialBlockIsRejected() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.OBSTACLE, "minecraft:oak_fence")
                .facts(1, 1, 0, 0, 1.0F);
        ClientNavWorld world = world(snapshot(builder), true, false);

        assertFalse(world.canBreak(1, 1, 0));
    }

    @Test
    void homeGuardRejectsBreakAndMapsToIsProtected() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        stone(builder, 1, 1, 0);
        stone(builder, -1, 1, 1);
        NavSnapshot snapshot = new NavSnapshot(
                builder.build(), NavTestWorld.player(-1, 1, 0),
                NavHomeAnchor.bed(1, 1, 0), NavEntityBoxes.empty(), true);
        HomeGuard guard = HomeGuard.from(snapshot, true, 1, false);
        ClientNavWorld world = ClientNavWorld.of(snapshot, settings(true, false), guard);

        assertTrue(world.isProtected(1, 1, 0));
        assertFalse(world.canBreak(1, 1, 0));
        assertFalse(world.isProtected(-1, 1, 1));
        assertTrue(world.canBreak(-1, 1, 1));
    }

    @Test
    void plainReplaceableCellWithAFullFaceCanBePlaced() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertTrue(world.canPlace(1, 1, 0));
    }

    @Test
    void placeRequiresTheExplicitAllowPlaceOptIn() {
        ClientNavWorld world = world(snapshot(baseBuilder()), false, false);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void nonReplaceablePassableBlockIsRejected() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.PASSABLE, "minecraft:torch")
                .facts(1, 1, 0, 0, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void fluidTargetIsRejected() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(1, 1, 0, NavCellFlags.REPLACEABLE | NavCellFlags.FLUID_SOURCE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void fluidOnAPlacementFaceIsRejected() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(2, 1, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(2, 1, 0, NavCellFlags.REPLACEABLE | NavCellFlags.FLUID_SOURCE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void placementWithoutAFullFaceIsRejected() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        air(builder, 1, 0, 0);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void glassCountsAsAPlaceAgainstFace() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        air(builder, 1, 0, 0);
        builder.set(2, 1, 0, NavBlockKind.SOLID, "minecraft:glass")
                .facts(2, 1, 0, NavCellFlags.FULL_BLOCK, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertTrue(world.canPlace(1, 1, 0));
    }

    @Test
    void allFourSidesAndBelowAreValidPlaceAgainstFaces() {
        int[][] directions = {
            {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}
        };
        for (int[] direction : directions) {
            NavWorldSnapshot.Builder builder = baseBuilder();
            int faceX = 1 + direction[0];
            int faceY = 1 + direction[1];
            int faceZ = direction[2];
            if (direction[1] == -1) {
                faceY = 0;
            }
            builder.set(faceX, faceY, faceZ, NavBlockKind.SOLID, "minecraft:stone")
                    .facts(faceX, faceY, faceZ, NavCellFlags.FULL_BLOCK, 0.0F);
            // Remove the default floor face when testing a side/down direction.
            if (direction[1] != -1) {
                air(builder, 1, 0, 0);
            }
            ClientNavWorld world = world(snapshot(builder), false, true);

            assertTrue(world.canPlace(1, 1, 0),
                    "face " + direction[0] + "," + direction[1] + "," + direction[2]);
        }
    }

    @Test
    void noPlaceableInventoryBlockRejectsPlacement() {
        NavSnapshot snapshot = new NavSnapshot(
                baseBuilder().build(), NavTestWorld.player(-1, 1, 0));
        ClientNavWorld world = ClientNavWorld.of(
                snapshot,
                settings(false, true),
                HomeGuard.from(snapshot, true, 16, false));

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void playerOverlapRejectsPlacement() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        air(builder, -1, 1, 0);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(-1, 1, 0));
    }

    @Test
    void entityOverlapOnTheTargetCellRejectsPlacement() {
        NavSnapshot snapshot = new NavSnapshot(
                baseBuilder().build(),
                NavTestWorld.player(-1, 1, 0),
                NavHomeAnchor.none(),
                NavEntityBoxes.single(1.1, 1.1, 0.1, 1.2, 1.2, 0.2),
                true);
        ClientNavWorld world = ClientNavWorld.of(
                snapshot, settings(false, true), HomeGuard.from(snapshot, true, 16, false));

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void entityOverlapOnTheCellAboveRejectsPlacement() {
        NavSnapshot snapshot = new NavSnapshot(
                baseBuilder().build(),
                NavTestWorld.player(-1, 1, 0),
                NavHomeAnchor.none(),
                NavEntityBoxes.single(1.1, 2.1, 0.1, 1.2, 2.2, 0.2),
                true);
        ClientNavWorld world = ClientNavWorld.of(
                snapshot, settings(false, true), HomeGuard.from(snapshot, true, 16, false));

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void protectedPlacementCellIsRejected() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        NavSnapshot snapshot = new NavSnapshot(
                builder.build(), NavTestWorld.player(-1, 1, 0),
                NavHomeAnchor.bed(1, 1, 0), NavEntityBoxes.empty(), true);
        HomeGuard guard = HomeGuard.from(snapshot, true, 16, false);
        ClientNavWorld world = ClientNavWorld.of(snapshot, settings(false, true), guard);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void fluidAboveTheTargetRejectsPlacement() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 2, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(1, 2, 0, NavCellFlags.REPLACEABLE | NavCellFlags.FLUID_SOURCE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void unloadedCellAboveRejectsPlacement() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 2, 0, NavBlockKind.UNLOADED, null);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void snowLayerReplaceableObstacleIsAccepted() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.OBSTACLE, "minecraft:snow")
                .facts(1, 1, 0, NavCellFlags.REPLACEABLE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertTrue(world.canPlace(1, 1, 0));
    }

    @Test
    void waterloggedTargetIsRejectedForPlacement() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.WATER_SOLID, "minecraft:oak_stairs")
                .facts(1, 1, 0, NavCellFlags.REPLACEABLE | NavCellFlags.FLUID_SOURCE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void unloadedTargetIsRejectedForPlacement() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.UNLOADED, null);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void aCellWithoutTheReplaceableFactFailsClosed() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.facts(1, 1, 0, 0, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
    }

    @Test
    void pillarPlacementAllowsThePlayersOwnFootCellOnlyThroughThePillarHook() {
        NavSnapshot snapshot = snapshot(baseBuilder());
        ClientNavWorld world = world(snapshot, false, true);
        int footX = -1;
        int footY = 1;
        int footZ = 0;

        assertFalse(world.canPlace(footX, footY, footZ),
                "ordinary PLACE must keep rejecting the player's own cell");
        assertTrue(world.canPlacePillar(footX, footY, footZ),
                "only the B2a pillar hook may place a support under the player");
    }

    @Test
    void pillarPlacementKeepsTheAllowPlaceProtectionAndReplaceabilityRules() {
        NavSnapshot disabled = snapshot(baseBuilder());
        assertFalse(world(disabled, false, false).canPlacePillar(-1, 1, 0));

        NavSnapshot protectedFoot = new NavSnapshot(
                baseBuilder().build(),
                NavTestWorld.player(-1, 1, 0),
                NavHomeAnchor.bed(-1, 1, 0),
                NavEntityBoxes.empty(),
                true);
        ClientNavWorld guarded = ClientNavWorld.of(
                protectedFoot,
                settings(false, true),
                HomeGuard.from(protectedFoot, true, 1, false));
        assertFalse(guarded.canPlacePillar(-1, 1, 0));

        NavWorldSnapshot.Builder nonReplaceable = baseBuilder();
        nonReplaceable.set(-1, 1, 0, NavBlockKind.PASSABLE, "minecraft:torch")
                .facts(-1, 1, 0, 0, 0.0F);
        assertFalse(world(snapshot(nonReplaceable), false, true)
                .canPlacePillar(-1, 1, 0));
    }

    @Test
    void legacyFactoryKeepsPillarPlacementOff() {
        ClientNavWorld world = ClientNavWorld.of(snapshot(baseBuilder()));
        assertFalse(world.canPlacePillar(-1, 1, 0));
    }

    @Test
    void closedWoodenDoorIsTheOnlyOpenableDoorFact() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:oak_door")
                .facts(1, 1, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, 0.0F);
        builder.set(1, 2, 0, NavBlockKind.SOLID, "minecraft:oak_door")
                .facts(1, 2, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, 0.0F);
        NavSnapshot snapshot = snapshot(builder);
        ClientNavWorld world = ClientNavWorld.of(
                snapshot, doorSettings(true), HomeGuard.from(snapshot, true, 16, false));

        assertTrue(world.isClosedDoor(1, 1, 0));
        assertTrue(world.isClosedDoor(1, 2, 0));
        assertTrue(world.canOpenDoor(1, 1, 0));

        ClientNavWorld doorOff = ClientNavWorld.of(
                snapshot, doorSettings(false), HomeGuard.from(snapshot, true, 16, false));
        assertTrue(doorOff.isClosedDoor(1, 1, 0), "the fact is not gated by allowDoor");
        assertFalse(doorOff.canOpenDoor(1, 1, 0));
    }

    @Test
    void openAndIronDoorsAreNeverClosedOpenableDoors() {
        NavWorldSnapshot.Builder open = baseBuilder();
        open.set(1, 1, 0, NavBlockKind.PASSABLE, "minecraft:oak_door")
                .facts(1, 1, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN
                        | NavCellFlags.DOOR_OPEN, 0.0F);
        open.set(1, 2, 0, NavBlockKind.PASSABLE, "minecraft:oak_door")
                .facts(1, 2, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN
                        | NavCellFlags.DOOR_OPEN, 0.0F);
        NavSnapshot openSnapshot = snapshot(open);
        ClientNavWorld openWorld = ClientNavWorld.of(
                openSnapshot, doorSettings(true),
                HomeGuard.from(openSnapshot, true, 16, false));
        assertFalse(openWorld.isClosedDoor(1, 1, 0));
        assertFalse(openWorld.canOpenDoor(1, 1, 0));

        NavWorldSnapshot.Builder iron = baseBuilder();
        iron.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:iron_door")
                .facts(1, 1, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_IRON, 0.0F);
        iron.set(1, 2, 0, NavBlockKind.SOLID, "minecraft:iron_door")
                .facts(1, 2, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_IRON, 0.0F);
        NavSnapshot ironSnapshot = snapshot(iron);
        ClientNavWorld ironWorld = ClientNavWorld.of(
                ironSnapshot, doorSettings(true),
                HomeGuard.from(ironSnapshot, true, 16, false));
        assertFalse(ironWorld.isClosedDoor(1, 1, 0));
        assertFalse(ironWorld.canOpenDoor(1, 1, 0));
    }

    @Test
    void mismatchedOrUnloadedDoorHalvesFailClosed() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:oak_door")
                .facts(1, 1, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, 0.0F);
        builder.set(1, 2, 0, NavBlockKind.SOLID, "minecraft:spruce_door")
                .facts(1, 2, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, 0.0F);
        NavSnapshot snapshot = snapshot(builder);
        ClientNavWorld world = ClientNavWorld.of(
                snapshot, doorSettings(true), HomeGuard.from(snapshot, true, 16, false));
        assertFalse(world.canOpenDoor(1, 1, 0));

        NavWorldSnapshot.Builder unloaded = baseBuilder();
        unloaded.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:oak_door")
                .facts(1, 1, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, 0.0F);
        unloaded.set(1, 2, 0, NavBlockKind.UNLOADED, null);
        NavSnapshot unloadedSnapshot = snapshot(unloaded);
        ClientNavWorld unloadedWorld = ClientNavWorld.of(
                unloadedSnapshot, doorSettings(true),
                HomeGuard.from(unloadedSnapshot, true, 16, false));
        assertFalse(unloadedWorld.canOpenDoor(1, 1, 0));
    }

    @Test
    void doorCellIsNotProtectedButStayUnbreakableAndKeepsItsSupportProtected() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:oak_door")
                .facts(1, 1, 0, NavCellFlags.FULL_BLOCK | NavCellFlags.DOOR
                        | NavCellFlags.DOOR_WOODEN, 1.0F);
        builder.set(1, 2, 0, NavBlockKind.SOLID, "minecraft:oak_door")
                .facts(1, 2, 0, NavCellFlags.DOOR | NavCellFlags.DOOR_WOODEN, 0.0F);
        NavSnapshot snapshot = new NavSnapshot(
                builder.build(), NavTestWorld.player(-1, 1, 0),
                NavHomeAnchor.bed(1, 1, 0), NavEntityBoxes.empty(), true);
        HomeGuard guard = HomeGuard.from(snapshot, true, 16, false);
        ClientNavWorld world = ClientNavWorld.of(snapshot, doorSettings(true), guard);

        assertFalse(world.isProtected(1, 1, 0),
                "opening a door is not a break/build operation");
        assertFalse(world.canBreak(1, 1, 0), "the door itself stays unbreakable");
        assertTrue(world.isProtected(1, 0, 0),
                "the cell directly below a door stays protected");
        assertTrue(world.canOpenDoor(1, 1, 0));
    }

    @Test
    void climbablePassableCellsMapToTheClimbableKind() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.PASSABLE, "minecraft:ladder")
                .facts(1, 1, 0, NavCellFlags.CLIMBABLE, 0.0F);
        builder.set(2, 1, 0, NavBlockKind.PASSABLE, "minecraft:torch")
                .facts(2, 1, 0, 0, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, false);

        assertEquals(dev.silian.client.nav.NavBlockKind.CLIMBABLE, world.kindAt(1, 1, 0));
        assertEquals(dev.silian.client.nav.NavBlockKind.PASSABLE, world.kindAt(2, 1, 0));
    }

    @Test
    void climbableFactNeverTurnsACollidingBlockIntoAPassableClimbCell() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.OBSTACLE, "minecraft:scaffolding")
                .facts(1, 1, 0, NavCellFlags.CLIMBABLE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, false);

        assertEquals(dev.silian.client.nav.NavBlockKind.SOLID, world.kindAt(1, 1, 0));
    }

    @Test
    void backplacePlacementRelaxesOnlyThePlayerOverlapAtTheDestinationFootCell() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        NavSnapshot snapshot = new NavSnapshot(
                builder.build(),
                new NavPlayerState(1.2, 2.0, 0.5, 0.0F, 0.0F, true, 1, 2, 0),
                NavHomeAnchor.none(),
                NavEntityBoxes.empty(),
                true);
        ClientNavWorld world = ClientNavWorld.of(
                snapshot, settings(false, true), HomeGuard.from(snapshot, true, 16, false));

        // The player AABB overlaps the destination foot cell (1,2,0), not the
        // placement cell (1,1,0). Ordinary placement stays strict; backplace
        // permits exactly that expected sneak shape.
        assertFalse(world.canPlace(1, 1, 0));
        assertTrue(world.canPlaceBackplace(1, 1, 0));

        NavWorldSnapshot.Builder entity = baseBuilder();
        NavSnapshot entitySnapshot = new NavSnapshot(
                entity.build(),
                new NavPlayerState(1.2, 2.0, 0.5, 0.0F, 0.0F, true, 1, 2, 0),
                NavHomeAnchor.none(),
                NavEntityBoxes.single(1.1, 2.1, 0.1, 1.2, 2.2, 0.2),
                true);
        ClientNavWorld entityWorld = ClientNavWorld.of(
                entitySnapshot, settings(false, true),
                HomeGuard.from(entitySnapshot, true, 16, false));
        assertFalse(entityWorld.canPlaceBackplace(1, 1, 0),
                "other entities still reject the destination cell");

        NavSnapshot overlap = new NavSnapshot(
                baseBuilder().build(),
                new NavPlayerState(1.2, 1.0, 0.5, 0.0F, 0.0F, true, 1, 1, 0),
                NavHomeAnchor.none(),
                NavEntityBoxes.empty(),
                true);
        ClientNavWorld overlapWorld = ClientNavWorld.of(
                overlap, settings(false, true), HomeGuard.from(overlap, true, 16, false));
        assertFalse(overlapWorld.canPlaceBackplace(1, 1, 0),
                "the placement cell itself must not overlap the player");
    }

    @Test
    void baritonePlaceAgainstFactsReplaceTheLegacyFullBlockRule() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        air(builder, 1, 0, 0);
        builder.set(2, 1, 0, NavBlockKind.SOLID, "minecraft:glazed_terracotta")
                .facts(2, 1, 0,
                        NavCellFlags.FULL_BLOCK | NavCellFlags.PLACE_AGAINST, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertTrue(world.canPlaceAgainst(2, 1, 0));
        assertTrue(world.canPlace(1, 1, 0));
    }

    @Test
    void baritoneExcludedFullCubeIsNotAPlaceAgainstFace() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        air(builder, 1, 0, 0);
        builder.set(2, 1, 0, NavBlockKind.SOLID, "minecraft:shulker_box")
                .facts(2, 1, 0,
                        NavCellFlags.FULL_BLOCK
                                | NavCellFlags.PLACE_AGAINST
                                | NavCellFlags.NOT_PLACE_AGAINST,
                        0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlaceAgainst(2, 1, 0));
        assertFalse(world.canPlace(1, 1, 0));
        assertEquals("support_excluded_shape", world.placeBlocker(1, 1, 0));
    }

    @Test
    void stairsSlabsFencesAndWallsAreNotPlaceAgainstFaces() {
        for (String id : new String[] {
            "minecraft:oak_stairs", "minecraft:oak_slab",
            "minecraft:oak_fence", "minecraft:cobblestone_wall"
        }) {
            NavWorldSnapshot.Builder builder = baseBuilder();
            air(builder, 1, 0, 0);
            builder.set(2, 1, 0, NavBlockKind.OBSTACLE, id)
                    .facts(2, 1, 0, 0, 0.0F);
            ClientNavWorld world = world(snapshot(builder), false, true);

            assertFalse(world.canPlaceAgainst(2, 1, 0), id);
            assertFalse(world.canPlace(1, 1, 0), id);
            assertEquals("support_not_full_block", world.placeBlocker(1, 1, 0), id);
        }
    }

    @Test
    void fullCubeBlockEntityCanSupportButNotBeATarget() {
        NavWorldSnapshot.Builder support = baseBuilder();
        air(support, 1, 0, 0);
        support.set(2, 1, 0, NavBlockKind.SOLID, "minecraft:furnace")
                .facts(2, 1, 0,
                        NavCellFlags.FULL_BLOCK
                                | NavCellFlags.PLACE_AGAINST
                                | NavCellFlags.BLOCK_ENTITY,
                        0.0F);
        ClientNavWorld supportWorld = world(snapshot(support), false, true);
        assertTrue(supportWorld.canPlaceAgainst(2, 1, 0));
        assertTrue(supportWorld.canPlace(1, 1, 0));

        NavWorldSnapshot.Builder target = baseBuilder();
        target.set(1, 1, 0, NavBlockKind.SOLID, "minecraft:chest")
                .facts(1, 1, 0,
                        NavCellFlags.FULL_BLOCK
                                | NavCellFlags.PLACE_AGAINST
                                | NavCellFlags.BLOCK_ENTITY,
                        0.0F);
        ClientNavWorld targetWorld = world(snapshot(target), false, true);
        assertFalse(targetWorld.canPlace(1, 1, 0));
        assertEquals("target_block_entity", targetWorld.placeBlocker(1, 1, 0));
    }

    @Test
    void outsideWorldBorderSupportAndTargetAreRejected() {
        NavWorldSnapshot.Builder support = baseBuilder();
        air(support, 1, 0, 0);
        support.set(2, 1, 0, NavBlockKind.SOLID, "minecraft:stone")
                .facts(2, 1, 0,
                        NavCellFlags.FULL_BLOCK
                                | NavCellFlags.PLACE_AGAINST
                                | NavCellFlags.OUTSIDE_BORDER,
                        0.0F);
        ClientNavWorld supportWorld = world(snapshot(support), false, true);
        assertFalse(supportWorld.canPlaceAgainst(2, 1, 0));
        assertFalse(supportWorld.canPlace(1, 1, 0));
        assertEquals("support_outside_world_border", supportWorld.placeBlocker(1, 1, 0));

        NavWorldSnapshot.Builder target = baseBuilder();
        target.facts(1, 1, 0,
                NavCellFlags.REPLACEABLE | NavCellFlags.OUTSIDE_BORDER, 0.0F);
        ClientNavWorld targetWorld = world(snapshot(target), false, true);
        assertFalse(targetWorld.canPlace(1, 1, 0));
        assertEquals("target_outside_world_border", targetWorld.placeBlocker(1, 1, 0));
    }

    @Test
    void fallingDoublePlantThickSnowAndWaterloggedTargetsHaveReasons() {
        assertTargetReason(
                NavCellFlags.REPLACEABLE | NavCellFlags.FALLING_BLOCK,
                "target_falling_block");
        assertTargetReason(
                NavCellFlags.REPLACEABLE | NavCellFlags.DOUBLE_PLANT,
                "target_double_plant");
        assertTargetReason(
                NavCellFlags.SNOW_LAYER,
                "target_snow_layer_thick");
        assertTargetReason(
                NavCellFlags.REPLACEABLE
                        | NavCellFlags.FLUID_SOURCE
                        | NavCellFlags.WATERLOGGED,
                "target_waterlogged");
    }

    private static void assertTargetReason(int flags, String reason) {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(1, 1, 0, NavBlockKind.OBSTACLE, "minecraft:test")
                .facts(1, 1, 0, flags, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0), reason);
        assertEquals(reason, world.placeBlocker(1, 1, 0), reason);
    }

    @Test
    void fluidOnAPlacementFaceKeepsItsSourceReason() {
        NavWorldSnapshot.Builder builder = baseBuilder();
        builder.set(2, 1, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(2, 1, 0,
                        NavCellFlags.REPLACEABLE | NavCellFlags.FLUID_SOURCE, 0.0F);
        ClientNavWorld world = world(snapshot(builder), false, true);

        assertFalse(world.canPlace(1, 1, 0));
        assertEquals("support_fluid_source", world.placeBlocker(1, 1, 0));
    }

    @Test
    void hotbarThrowawayInventoryDrivesPlaceEligibility() {
        NavTemplate template = new NavTemplate();

        NavSnapshot emptyHand = template.snapshot(baseBuilder(), inventory(0));
        ClientNavWorld emptyWorld = ClientNavWorld.of(
                emptyHand, settings(false, true),
                HomeGuard.from(emptyHand, true, 16, false));
        assertFalse(emptyWorld.canPlace(1, 1, 0));
        assertEquals("item_unavailable", emptyWorld.placeBlocker(1, 1, 0));

        NavSnapshot noThrowaway = template.snapshot(
                baseBuilder(), inventory(0, "minecraft:iron_pickaxe"));
        ClientNavWorld noThrowawayWorld = ClientNavWorld.of(
                noThrowaway, settings(false, true),
                HomeGuard.from(noThrowaway, true, 16, false));
        assertFalse(noThrowawayWorld.canPlace(1, 1, 0));
        assertEquals("item_unavailable", noThrowawayWorld.placeBlocker(1, 1, 0));

        NavSnapshot dirt = template.snapshot(
                baseBuilder(), inventory(3, "minecraft:dirt"));
        ClientNavWorld dirtWorld = ClientNavWorld.of(
                dirt, settings(false, true), HomeGuard.from(dirt, true, 16, false));
        assertTrue(dirtWorld.canPlace(1, 1, 0));
        assertNull(dirtWorld.placeBlocker(1, 1, 0));

        NavSnapshot offhand = template.snapshot(
                baseBuilder(), inventoryWithOffhand("minecraft:cobblestone"));
        ClientNavWorld offhandWorld = ClientNavWorld.of(
                offhand, settings(false, true), HomeGuard.from(offhand, true, 16, false));
        assertTrue(offhandWorld.canPlace(1, 1, 0));

        NavSnapshot bedOnly = template.snapshot(
                baseBuilder(), inventory(0, "minecraft:red_bed"));
        ClientNavWorld bedWorld = ClientNavWorld.of(
                bedOnly, settings(false, true), HomeGuard.from(bedOnly, true, 16, false));
        assertFalse(bedWorld.canPlace(1, 1, 0));
        assertEquals("item_unavailable", bedWorld.placeBlocker(1, 1, 0));
    }

    @Test
    void placeCostIsAlwaysTheZeroSurcharge() {
        NavSettings settings = settings(false, true).toBuilder().placeCost(55.0).build();
        NavSnapshot snapshot = snapshot(baseBuilder());
        ClientNavWorld world = ClientNavWorld.of(
                snapshot, settings, HomeGuard.from(snapshot, true, 16, false));

        assertEquals(0.0, world.placeCost(1, 1, 0), 1.0e-9);
    }

    /** Snapshot helper that keeps the player at (-1,1,0) and supplies inventory facts. */
    private static final class NavTemplate {
        private NavSnapshot snapshot(NavWorldSnapshot.Builder builder, NavPlaceInventory inventory) {
            return new NavSnapshot(
                    builder.build(),
                    NavTestWorld.player(-1, 1, 0),
                    NavHomeAnchor.none(),
                    NavEntityBoxes.empty(),
                    inventory.hasAnyBlockItem(),
                    inventory);
        }
    }

    private static NavPlaceInventory inventory(int selected, String... hotbarIds) {
        return inventory(selected, hotbarIds, null);
    }

    private static NavPlaceInventory inventoryWithOffhand(String offhandId) {
        return inventory(0, new String[] {}, offhandId);
    }

    private static NavPlaceInventory inventory(
            int selected, String[] hotbarIds, String offhandId) {
        List<NavPlaceInventory.Item> hotbar = new java.util.ArrayList<>();
        for (int slot = 0; slot < NavPlaceInventory.HOTBAR_SIZE; slot++) {
            String id = slot < hotbarIds.length ? hotbarIds[slot] : null;
            hotbar.add(id == null
                    ? NavPlaceInventory.Item.emptyItem()
                    : new NavPlaceInventory.Item(id, 64, isBlockItem(id)));
        }
        NavPlaceInventory.Item offhand = offhandId == null
                ? NavPlaceInventory.Item.emptyItem()
                : new NavPlaceInventory.Item(offhandId, 64, isBlockItem(offhandId));
        return new NavPlaceInventory(selected, hotbar, offhand);
    }

    private static boolean isBlockItem(String id) {
        return id != null && !id.contains("pickaxe") && !id.contains("bread");
    }

    private static NavSettings settings(boolean allowBreak, boolean allowPlace) {
        return NavSettings.builder()
                .allowBreak(allowBreak)
                .allowPlace(allowPlace)
                .allowSprint(false)
                .allowDiagonal(false)
                .build();
    }

    private static NavSettings doorSettings(boolean allowDoor) {
        return NavSettings.builder()
                .allowBreak(true)
                .allowPlace(true)
                .allowDoor(allowDoor)
                .allowSprint(false)
                .allowDiagonal(false)
                .build();
    }

    private static ClientNavWorld world(
            NavSnapshot snapshot, boolean allowBreak, boolean allowPlace) {
        return ClientNavWorld.of(
                snapshot,
                settings(allowBreak, allowPlace),
                HomeGuard.from(snapshot, true, 16, false));
    }

    private static NavSnapshot snapshot(NavWorldSnapshot.Builder builder) {
        return new NavSnapshot(
                builder.build(),
                NavTestWorld.player(-1, 1, 0),
                NavHomeAnchor.none(),
                NavEntityBoxes.empty(),
                true);
    }

    private static NavWorldSnapshot.Builder baseBuilder() {
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(MIN, 0, MIN, SIZE, SIZE, SIZE);
        for (int y = 0; y < SIZE; y++) {
            for (int x = MIN; x < MIN + SIZE; x++) {
                for (int z = MIN; z < MIN + SIZE; z++) {
                    if (y == 0) {
                        stone(builder, x, y, z);
                    } else {
                        air(builder, x, y, z);
                    }
                }
            }
        }
        return builder;
    }

    private static void stone(NavWorldSnapshot.Builder builder, int x, int y, int z) {
        builder.set(x, y, z, NavBlockKind.SOLID, "minecraft:stone")
                .facts(x, y, z, NavCellFlags.FULL_BLOCK, 1.0F);
    }

    private static void air(NavWorldSnapshot.Builder builder, int x, int y, int z) {
        builder.set(x, y, z, NavBlockKind.AIR, "minecraft:air")
                .facts(x, y, z, NavCellFlags.REPLACEABLE, 0.0F);
    }
}
