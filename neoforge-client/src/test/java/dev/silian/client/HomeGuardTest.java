package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** M4b1a HomeGuard truth tables: radius, anchor source, critical blocks, override. */
class HomeGuardTest {

    private static final int GROUND = NavTestWorld.GROUND;

    @Test
    void disabledGuardProtectsNothing() {
        HomeGuard guard = HomeGuard.disabled();

        assertFalse(guard.active());
        assertFalse(guard.isProtected(0, GROUND, 0));
        assertFalse(guard.protectsHome());
    }

    @Test
    void homeRadiusProtectsInsideAndBoundaryButNotOutside() {
        NavWorldSnapshot world = NavTestWorld.flat(12);
        HomeGuard guard = HomeGuard.of(
                world, NavHomeAnchor.bed(0, GROUND, 0), true, 4, false);

        assertTrue(guard.protectsHome());
        assertTrue(guard.isProtected(0, GROUND, 0));
        assertTrue(guard.isProtected(3, GROUND, 0));
        assertTrue(guard.isProtected(4, GROUND, 0), "boundary is inclusive");
        assertFalse(guard.isProtected(5, GROUND, 0));
        assertFalse(guard.isProtected(3, GROUND, 3), "3^2 + 3^2 > 4^2");
    }

    @Test
    void homeRadiusIsSphericalNotAnUnboundedColumn() {
        NavWorldSnapshot world = NavTestWorld.flat(12);
        HomeGuard guard = HomeGuard.of(
                world, NavHomeAnchor.bed(0, GROUND, 0), true, 4, false);

        assertTrue(guard.isProtected(0, GROUND + 4, 0));
        assertFalse(guard.isProtected(0, GROUND + 5, 0));
        assertFalse(guard.isProtected(1, GROUND + 4, 0), "1^2 + 4^2 > 4^2");
    }

    @Test
    void noAnchorLeavesOnlyTheCriticalBlockLayer() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(2, GROUND, 0, NavBlockKind.SOLID, "minecraft:chest")
                .facts(2, GROUND, 0, NavCellFlags.BLOCK_ENTITY | NavCellFlags.FULL_BLOCK, 1.0F);
        HomeGuard guard = HomeGuard.of(
                builder.build(), NavHomeAnchor.none(), true, 16, false);

        assertFalse(guard.protectsHome());
        assertFalse(guard.isProtected(0, GROUND, 0));
        assertTrue(guard.isProtected(2, GROUND, 0));
    }

    @Test
    void protectHomeFalseDisablesOnlyTheRadiusLayer() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(2, GROUND, 0, NavBlockKind.SOLID, "minecraft:chest")
                .facts(2, GROUND, 0, NavCellFlags.BLOCK_ENTITY | NavCellFlags.FULL_BLOCK, 1.0F);
        HomeGuard guard = HomeGuard.of(
                builder.build(), NavHomeAnchor.bed(0, GROUND, 0), false, 16, false);

        assertFalse(guard.protectsHome());
        assertFalse(guard.isProtected(1, GROUND, 0));
        assertTrue(guard.isProtected(2, GROUND, 0));
    }

    @Test
    void taskOverrideBypassesOnlyTheHomeRadiusLayer() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(2, GROUND, 0, NavBlockKind.SOLID, "minecraft:chest")
                .facts(2, GROUND, 0, NavCellFlags.BLOCK_ENTITY | NavCellFlags.FULL_BLOCK, 1.0F);
        HomeGuard guard = HomeGuard.of(
                builder.build(), NavHomeAnchor.bed(0, GROUND, 0), true, 16, true);

        assertTrue(guard.allowHomeOverride());
        assertFalse(guard.isProtected(1, GROUND, 0), "override opens the home radius");
        assertTrue(guard.isProtected(2, GROUND, 0), "criticals stay protected");
    }

    @Test
    void blockEntityDoorBedAndSignAreAlwaysProtected() {
        for (int flag : List.of(
                NavCellFlags.BLOCK_ENTITY,
                NavCellFlags.DOOR,
                NavCellFlags.BED,
                NavCellFlags.SIGN)) {
            NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
            builder.set(1, GROUND, 0, NavBlockKind.SOLID, "minecraft:oak_door")
                    .facts(1, GROUND, 0, NavCellFlags.FULL_BLOCK | flag, 1.0F);
            HomeGuard guard = HomeGuard.of(
                    builder.build(), NavHomeAnchor.bed(0, GROUND, 0), true, 16, true);

            assertTrue(guard.isProtected(1, GROUND, 0), "flag " + flag);
        }
    }

    @Test
    void liquidSourceIsAlwaysProtected() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, GROUND, 0, NavBlockKind.WATER, "minecraft:water")
                .facts(1, GROUND, 0, NavCellFlags.FLUID_SOURCE, 0.0F);
        HomeGuard guard = HomeGuard.of(
                builder.build(), NavHomeAnchor.none(), false, 16, false);

        assertTrue(guard.isProtected(1, GROUND, 0));
    }

    @Test
    void cellSupportingAFallingBlockIsProtected() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, GROUND + 1, 0, NavBlockKind.SOLID, "minecraft:sand")
                .facts(1, GROUND + 1, 0,
                        NavCellFlags.FULL_BLOCK | NavCellFlags.FALLING_BLOCK, 1.0F);
        HomeGuard guard = HomeGuard.of(
                builder.build(), NavHomeAnchor.none(), false, 16, false);

        assertTrue(guard.isProtected(1, GROUND, 0));
        assertFalse(guard.isProtected(1, GROUND - 1, 0));
    }

    @Test
    void cellSupportingACriticalBlockIsProtected() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(8);
        builder.set(1, GROUND + 1, 0, NavBlockKind.SOLID, "minecraft:chest")
                .facts(1, GROUND + 1, 0,
                        NavCellFlags.FULL_BLOCK | NavCellFlags.BLOCK_ENTITY, 1.0F);
        HomeGuard guard = HomeGuard.of(
                builder.build(), NavHomeAnchor.none(), false, 16, false);

        assertTrue(guard.isProtected(1, GROUND, 0));
    }

    @Test
    void normalCellUnderNormalBlockIsNotProtected() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        HomeGuard guard = HomeGuard.of(
                world, NavHomeAnchor.none(), false, 16, false);

        assertFalse(guard.isProtected(1, GROUND, 0));
    }

    @Test
    void outsideSnapshotAndUnloadedCellsAreNotReportedProtected() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(4);
        builder.set(1, GROUND, 0, NavBlockKind.UNLOADED, null);
        HomeGuard guard = HomeGuard.of(
                builder.build(), NavHomeAnchor.bed(0, GROUND, 0), true, 16, false);

        assertFalse(guard.isProtected(1, GROUND, 0), "unloaded");
        assertFalse(guard.isProtected(99, GROUND, 0), "outside snapshot");
    }

    @Test
    void fromSnapshotUsesTheCapturedBedAnchor() {
        NavSnapshot snapshot = new NavSnapshot(
                NavTestWorld.flat(8),
                NavTestWorld.player(0, GROUND, 0),
                NavHomeAnchor.bed(3, GROUND, 3),
                NavEntityBoxes.empty(),
                true);
        HomeGuard guard = HomeGuard.from(snapshot, true, 4, false);

        assertEquals(NavHomeAnchor.Source.BED, guard.home().source());
        assertTrue(guard.isProtected(3, GROUND, 3));
        assertTrue(guard.isProtected(3, GROUND + 4, 3));
        assertFalse(guard.isProtected(8, GROUND, 3));
    }

    @Test
    void fromSnapshotUsesTheWorldSpawnAnchorWhenNoBedWasSeen() {
        NavSnapshot snapshot = new NavSnapshot(
                NavTestWorld.flat(8),
                NavTestWorld.player(0, GROUND, 0),
                NavHomeAnchor.worldSpawn(-4, GROUND, -4),
                NavEntityBoxes.empty(),
                true);
        HomeGuard guard = HomeGuard.from(snapshot, true, 2, false);

        assertEquals(NavHomeAnchor.Source.WORLD_SPAWN, guard.home().source());
        assertTrue(guard.isProtected(-4, GROUND, -4));
        assertFalse(guard.isProtected(0, GROUND, 0));
    }

    @Test
    void radiusBoundsAreValidated() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        NavHomeAnchor home = NavHomeAnchor.bed(0, GROUND, 0);

        assertThrows(IllegalArgumentException.class,
                () -> HomeGuard.of(world, home, true, 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> HomeGuard.of(world, home, true, 65, false));
        assertEquals(1, HomeGuard.of(world, home, true, 1, false).radius());
        assertEquals(64, HomeGuard.of(world, home, true, 64, false).radius());
    }

    @Test
    void withAllowHomeOverrideReturnsACopyAndPreservesTheOriginal() {
        NavWorldSnapshot world = NavTestWorld.flat(8);
        NavHomeAnchor home = NavHomeAnchor.bed(0, GROUND, 0);
        HomeGuard original = HomeGuard.of(world, home, true, 4, false);

        HomeGuard overridden = original.withAllowHomeOverride(true);

        assertFalse(original.allowHomeOverride());
        assertTrue(overridden.allowHomeOverride());
        assertSame(original, original.withAllowHomeOverride(false));
        assertEquals(original.home(), overridden.home());
        assertEquals(original.radius(), overridden.radius());
        assertTrue(original.isProtected(1, GROUND, 0));
        assertFalse(overridden.isProtected(1, GROUND, 0));
    }

    @Test
    void anchorAccessorsStayConsistent() {
        NavHomeAnchor none = NavHomeAnchor.none();
        NavHomeAnchor bed = NavHomeAnchor.bed(1, 2, 3);
        NavHomeAnchor spawn = NavHomeAnchor.worldSpawn(4, 5, 6);

        assertFalse(none.present());
        assertEquals(NavHomeAnchor.Source.NONE, none.source());
        assertTrue(bed.present());
        assertEquals(1, bed.x());
        assertEquals(2, bed.y());
        assertEquals(3, bed.z());
        assertEquals(NavHomeAnchor.Source.BED, bed.source());
        assertEquals(NavHomeAnchor.Source.WORLD_SPAWN, spawn.source());
    }
}
