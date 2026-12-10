package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class GatherVisibilityTest {
    @Test
    void fullySealedBlockIsNotExposed() {
        NavWorldSnapshot world = sealedBuilder().build();
        assertFalse(GatherVisibility.isExposed(world, 0, NavTestWorld.GROUND, 0));
        assertTrue(GatherVisibility.exposedFaces(world, 0, NavTestWorld.GROUND, 0).isEmpty());
    }

    @Test
    void oneAirOrPassableFaceIsEnough() {
        NavWorldSnapshot.Builder builder = sealedBuilder();
        builder.set(0, NavTestWorld.GROUND + 1, 0, NavBlockKind.AIR, null);
        NavWorldSnapshot air = builder.build();
        assertTrue(GatherVisibility.isExposed(air, 0, NavTestWorld.GROUND, 0));
        assertEquals(List.of(Direction.UP), GatherVisibility.exposedFaces(air, 0, NavTestWorld.GROUND, 0));

        NavWorldSnapshot.Builder passableBuilder = sealedBuilder();
        passableBuilder.set(0, NavTestWorld.GROUND + 1, 0, NavBlockKind.PASSABLE, "minecraft:short_grass");
        NavWorldSnapshot passable = passableBuilder.build();
        assertTrue(GatherVisibility.isExposed(passable, 0, NavTestWorld.GROUND, 0));
    }

    @Test
    void unloadedWaterLavaLeavesAndObstaclesDoNotCountAsOpen() {
        for (NavBlockKind kind : List.of(
                NavBlockKind.UNLOADED,
                NavBlockKind.WATER,
                NavBlockKind.LAVA,
                NavBlockKind.FIRE,
                NavBlockKind.LEAVES,
                NavBlockKind.OBSTACLE)) {
            NavWorldSnapshot.Builder builder = sealedBuilder();
            builder.set(0, NavTestWorld.GROUND + 1, 0, kind, "test:" + kind.name().toLowerCase());
            NavWorldSnapshot world = builder.build();
            assertFalse(
                    GatherVisibility.isExposed(world, 0, NavTestWorld.GROUND, 0),
                    kind + " must not expose a mining target");
            assertTrue(GatherVisibility.exposedFaces(world, 0, NavTestWorld.GROUND, 0).isEmpty());
        }
    }

    private static NavWorldSnapshot.Builder sealedBuilder() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(4);
        builder.set(0, NavTestWorld.GROUND, 0, NavBlockKind.SOLID, "minecraft:coal_ore");
        for (Direction direction : Direction.values()) {
            builder.set(
                    direction.getStepX(),
                    NavTestWorld.GROUND + direction.getStepY(),
                    direction.getStepZ(),
                    NavBlockKind.SOLID,
                    "minecraft:stone");
        }
        return builder;
    }
}
