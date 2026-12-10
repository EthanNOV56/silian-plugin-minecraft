package dev.silian.client;

final class NavTestWorld {
    static final int GROUND = 64;

    private NavTestWorld() {}

    static NavWorldSnapshot.Builder flatBuilder(int radius) {
        return flatBuilder(radius, GROUND - 3, 12);
    }

    static NavWorldSnapshot.Builder flatBuilder(int radius, int minY, int sizeY) {
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(-radius, minY, -radius, radius * 2 + 1, sizeY, radius * 2 + 1);
        for (int y = minY; y < minY + sizeY; y++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    builder.set(x, y, z, y < GROUND - 1 ? NavBlockKind.SOLID : NavBlockKind.AIR, null);
                }
            }
        }
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                builder.set(x, GROUND - 1, z, NavBlockKind.SOLID, "minecraft:stone");
            }
        }
        return builder;
    }

    static NavWorldSnapshot flat(int radius) {
        return flatBuilder(radius).build();
    }

    static NavPlayerState player(int x, int y, int z, float yaw, float pitch) {
        return new NavPlayerState(x + 0.5, y, z + 0.5, yaw, pitch, true, x, y, z);
    }

    static NavPlayerState player(int x, int y, int z) {
        return player(x, y, z, 0.0F, 0.0F);
    }

    static NavSnapshot snapshot(NavWorldSnapshot world, NavPlayerState player) {
        return new NavSnapshot(world, player);
    }

    static void addTree(NavWorldSnapshot.Builder builder, int x, int z, int height) {
        for (int y = GROUND; y < GROUND + height; y++) {
            builder.set(x, y, z, NavBlockKind.LOG, "minecraft:oak_log");
        }
        int top = GROUND + height;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                builder.set(x + dx, top, z + dz, NavBlockKind.LEAVES, "minecraft:oak_leaves");
            }
        }
    }

    static void addLeaves(NavWorldSnapshot.Builder builder, int x, int y, int z, int count) {
        int placed = 0;
        for (int dx = -1; dx <= 1 && placed < count; dx++) {
            for (int dz = -1; dz <= 1 && placed < count; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                builder.set(x + dx, y, z + dz, NavBlockKind.LEAVES, "minecraft:oak_leaves");
                placed++;
            }
        }
    }
}
