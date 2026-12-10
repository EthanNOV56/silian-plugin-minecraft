package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Truth tables for the bounded ore facts view. These tests do not bootstrap
 * Minecraft: the snapshot carries every fact the pure scanner reads.
 */
final class OresViewTest {
    private static final int GROUND = 64;
    private static final int MIN_Y = 59;
    private static final NavPlayerState PLAYER = NavTestWorld.player(0, GROUND, 0);
    private static final double REACH = 4.25;

    @Test
    void exposedOreCarriesFaceStandReachLosAndReturnFacts() throws Exception {
        NavWorldSnapshot.Builder builder = base(6);
        solid(builder, 2, GROUND, 0, "minecraft:coal_ore");

        OresView view = find(builder.build(), new StatusQuery.Ores(8.0, 8, null, 16, true), true);

        assertEquals(1, view.matched());
        assertFalse(view.truncated());
        OreFact ore = view.items().get(0);
        assertEquals("minecraft:coal_ore", ore.id());
        assertEquals(2, ore.x());
        assertEquals(GROUND, ore.y());
        assertTrue(ore.exposed());
        assertNotNull(ore.face());
        assertNotNull(ore.stand());
        assertNotNull(ore.reach());
        assertTrue(ore.los());
        assertNull(ore.hazard());
        assertEquals("reachable", ore.reason());
        assertTrue(ore.safe());
        assertEquals(Boolean.TRUE, ore.returnable());
        assertNotNull(ore.pathLength());
    }

    @Test
    void sealedOreIsReportedButNotPretendedReachable() throws Exception {
        NavWorldSnapshot.Builder builder = base(6);
        builder.set(-2, GROUND - 1, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        solid(builder, -2, GROUND, 0, "minecraft:stone");

        OresView view = find(builder.build(), new StatusQuery.Ores(8.0, 8, null, 16, false), false);

        assertEquals(1, view.matched());
        OreFact ore = view.items().get(0);
        assertFalse(ore.exposed());
        assertNull(ore.face());
        assertNull(ore.stand());
        assertNull(ore.reach());
        assertFalse(ore.los());
        assertEquals("not_exposed", ore.reason());
        assertFalse(ore.safe());
    }

    @Test
    void waterLavaFallingAndDeepHoleAreStableHazards() throws Exception {
        NavWorldSnapshot.Builder water = base(6);
        solid(water, 2, GROUND, 0, "minecraft:coal_ore");
        water.set(3, GROUND, 0, NavBlockKind.WATER, "minecraft:water");
        assertEquals("water", first(water.build()).hazard());
        assertEquals("hazard", first(water.build()).reason());

        NavWorldSnapshot.Builder lava = base(6);
        solid(lava, 2, GROUND, 0, "minecraft:coal_ore");
        lava.set(3, GROUND, 0, NavBlockKind.LAVA, "minecraft:lava");
        assertEquals("lava", first(lava.build()).hazard());
        assertEquals("hazard", first(lava.build()).reason());

        NavWorldSnapshot.Builder falling = base(6);
        solid(falling, 2, GROUND, 0, "minecraft:coal_ore");
        solid(falling, 2, GROUND + 1, 0, "minecraft:sand");
        falling.flags(2, GROUND + 1, 0, NavCellFlags.FULL_BLOCK | NavCellFlags.FALLING_BLOCK);
        assertEquals("falling", first(falling.build()).hazard());

        NavWorldSnapshot.Builder hole = base(6);
        solid(hole, 2, GROUND, 0, "minecraft:coal_ore");
        for (int y = GROUND - 1; y >= MIN_Y; y--) {
            hole.set(2, y, 0, NavBlockKind.AIR, null);
        }
        assertEquals("deep_hole", first(hole.build()).hazard());
    }

    @Test
    void unloadedOreIsNeverScanned() throws Exception {
        NavWorldSnapshot.Builder builder = base(6);
        builder.set(2, GROUND, 0, NavBlockKind.UNLOADED, "minecraft:coal_ore");

        OresView view = find(builder.build(), new StatusQuery.Ores(8.0, 8, null, 16, false), false);

        assertEquals(0, view.matched());
        assertTrue(view.items().isEmpty());
    }

    @Test
    void explicitMatcherSupportsModdedOreIds() throws Exception {
        NavWorldSnapshot.Builder builder = base(6);
        solid(builder, 2, GROUND, 0, "terralith:coal_ore");

        OresView view = OreFinder.find(
                builder.build(),
                PLAYER,
                new StatusQuery.Ores(8.0, 8, List.of("terralith:coal_ore"), 4, false),
                id -> id.equals("terralith:coal_ore"),
                REACH,
                false);

        assertEquals(1, view.matched());
        assertEquals(1, view.items().size());
        assertEquals("terralith:coal_ore", view.items().get(0).id());
    }

    @Test
    void limitAndInventoryFullAreAdditiveBoundedFacts() throws Exception {
        NavWorldSnapshot.Builder builder = base(6);
        solid(builder, 2, GROUND, 0, "minecraft:coal_ore");
        solid(builder, 3, GROUND, 0, "minecraft:iron_ore");

        OresView view = find(
                builder.build(), new StatusQuery.Ores(8.0, 8, null, 1, false), true);

        assertEquals(2, view.matched());
        assertEquals(1, view.items().size());
        assertTrue(view.truncated());
        assertTrue(view.inventoryFull());
        assertEquals(1, view.limit());
    }

    @Test
    void radiusAndHeightAreActuallyBounded() throws Exception {
        NavWorldSnapshot.Builder builder = base(8);
        solid(builder, 6, GROUND, 0, "minecraft:coal_ore");
        solid(builder, 2, GROUND + 4, 0, "minecraft:iron_ore");

        OresView view = find(
                builder.build(), new StatusQuery.Ores(4.0, 2, null, 16, false), false);

        assertTrue(view.items().isEmpty(), "ore outside radius/height must not be scanned");
    }

    private static OreFact first(NavWorldSnapshot world) throws Exception {
        OresView view = find(world, new StatusQuery.Ores(8.0, 8, null, 16, false), false);
        assertEquals(1, view.items().size());
        return view.items().get(0);
    }

    private static OresView find(
            NavWorldSnapshot world, StatusQuery.Ores spec, boolean inventoryFull) throws Exception {
        return OreFinder.find(world, PLAYER, spec, id -> id.endsWith("_ore"), REACH, inventoryFull);
    }

    private static NavWorldSnapshot.Builder base(int radius) {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(
                -radius, MIN_Y, -radius, radius * 2 + 1, 12, radius * 2 + 1);
        for (int y = MIN_Y; y < MIN_Y + 12; y++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    if (y <= GROUND - 1) {
                        solid(builder, x, y, z, "minecraft:stone");
                    } else {
                        builder.set(x, y, z, NavBlockKind.AIR, null);
                    }
                }
            }
        }
        return builder;
    }

    private static void solid(
            NavWorldSnapshot.Builder builder, int x, int y, int z, String id) {
        builder.set(x, y, z, NavBlockKind.SOLID, id);
        builder.facts(x, y, z, NavCellFlags.FULL_BLOCK, 1.0F);
    }
}
