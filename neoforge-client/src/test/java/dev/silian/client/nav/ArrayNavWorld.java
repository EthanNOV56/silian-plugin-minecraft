package dev.silian.client.nav;

/**
 * Immutable array-backed {@link NavWorld} used only by tests.
 *
 * <p>Coordinates outside the built bounds are unloaded. Unloaded cells report
 * {@link NavBlockKind#SOLID} from {@link #kindAt} as a conservative sentinel;
 * callers must consult {@link #isLoaded} first, exactly as the production
 * contract requires.
 */
public final class ArrayNavWorld implements NavWorld {

    private final int minX;
    private final int minY;
    private final int minZ;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final NavBlockKind[] kinds;
    private final boolean[] loaded;

    ArrayNavWorld(
            int minX,
            int minY,
            int minZ,
            int sizeX,
            int sizeY,
            int sizeZ,
            NavBlockKind[] kinds,
            boolean[] loaded) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.kinds = kinds;
        this.loaded = loaded;
    }

    @Override
    public NavBlockKind kindAt(int x, int y, int z) {
        if (!isLoaded(x, y, z)) {
            return NavBlockKind.SOLID;
        }
        return kinds[index(x, y, z)];
    }

    @Override
    public boolean isLoaded(int x, int y, int z) {
        return x >= minX && x < minX + sizeX
                && y >= minY && y < minY + sizeY
                && z >= minZ && z < minZ + sizeZ
                && loaded[index(x, y, z)];
    }

    @Override
    public int minY() {
        return minY;
    }

    @Override
    public int maxY() {
        return minY + sizeY - 1;
    }

    public int minX() {
        return minX;
    }

    public int maxX() {
        return minX + sizeX - 1;
    }

    public int minZ() {
        return minZ;
    }

    public int maxZ() {
        return minZ + sizeZ - 1;
    }

    private int index(int x, int y, int z) {
        return ((x - minX) * sizeY + (y - minY)) * sizeZ + (z - minZ);
    }
}
