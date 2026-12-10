package dev.silian.client.nav;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Test-only ASCII/region builder for {@link ArrayNavWorld}.
 *
 * <p>Supported layer characters: {@code .} air, {@code #} solid, {@code ~}
 * water, {@code L} lava, {@code D} danger, {@code C} climbable, and {@code ?}
 * unloaded. Layers are indexed by absolute Y; rows are Z and characters are X,
 * starting at the requested origin.
 */
public final class NavWorldBuilder {

    private final Map<Long, Cell> cells = new HashMap<>();
    private int minX = Integer.MAX_VALUE;
    private int minY = Integer.MAX_VALUE;
    private int minZ = Integer.MAX_VALUE;
    private int maxX = Integer.MIN_VALUE;
    private int maxY = Integer.MIN_VALUE;
    private int maxZ = Integer.MIN_VALUE;

    /** Creates an empty builder. */
    public NavWorldBuilder() {}

    /** Creates a builder and adds one layer with origin X=0, Z=0. */
    public static NavWorldBuilder of(int y, String... rows) {
        return new NavWorldBuilder().layer(y, rows);
    }

    /** Adds a layer at {@code y}; rows start at X=0 and Z=0. */
    public NavWorldBuilder layer(int y, String... rows) {
        return layerAt(y, 0, 0, rows);
    }

    /** Adds a layer at {@code y}; row 0 is at {@code z0}, char 0 at {@code x0}. */
    public NavWorldBuilder layerAt(int y, int x0, int z0, String... rows) {
        Objects.requireNonNull(rows, "rows");
        for (int row = 0; row < rows.length; row++) {
            String line = Objects.requireNonNull(rows[row], "row");
            for (int column = 0; column < line.length(); column++) {
                char symbol = line.charAt(column);
                set(x0 + column, y, z0 + row, kindFor(symbol), loadedFor(symbol));
            }
        }
        return this;
    }

    /** Sets one loaded cell. */
    public NavWorldBuilder set(int x, int y, int z, NavBlockKind kind) {
        Objects.requireNonNull(kind, "kind");
        set(x, y, z, kind, true);
        return this;
    }

    /** Marks one cell unloaded; the stored kind is irrelevant. */
    public NavWorldBuilder unload(int x, int y, int z) {
        set(x, y, z, NavBlockKind.SOLID, false);
        return this;
    }

    /** Fills an inclusive box with a loaded kind. */
    public NavWorldBuilder fill(
            int x0, int y0, int z0, int x1, int y1, int z1, NavBlockKind kind) {
        Objects.requireNonNull(kind, "kind");
        int fromX = Math.min(x0, x1);
        int toX = Math.max(x0, x1);
        int fromY = Math.min(y0, y1);
        int toY = Math.max(y0, y1);
        int fromZ = Math.min(z0, z1);
        int toZ = Math.max(z0, z1);
        for (int x = fromX; x <= toX; x++) {
            for (int y = fromY; y <= toY; y++) {
                for (int z = fromZ; z <= toZ; z++) {
                    set(x, y, z, kind, true);
                }
            }
        }
        return this;
    }

    /** Builds the immutable world; at least one cell must have been added. */
    public ArrayNavWorld build() {
        if (cells.isEmpty()) {
            throw new IllegalStateException("cannot build an empty nav world");
        }
        int sizeX = maxX - minX + 1;
        int sizeY = maxY - minY + 1;
        int sizeZ = maxZ - minZ + 1;
        NavBlockKind[] kinds = new NavBlockKind[sizeX * sizeY * sizeZ];
        boolean[] loaded = new boolean[kinds.length];
        for (int i = 0; i < kinds.length; i++) {
            kinds[i] = NavBlockKind.SOLID;
        }
        for (Map.Entry<Long, Cell> entry : cells.entrySet()) {
            long key = entry.getKey();
            int x = unpackX(key);
            int y = unpackY(key);
            int z = unpackZ(key);
            int index = ((x - minX) * sizeY + (y - minY)) * sizeZ + (z - minZ);
            kinds[index] = entry.getValue().kind;
            loaded[index] = entry.getValue().loaded;
        }
        return new ArrayNavWorld(minX, minY, minZ, sizeX, sizeY, sizeZ, kinds, loaded);
    }

    private void set(int x, int y, int z, NavBlockKind kind, boolean isLoaded) {
        long key = NavNode.key(x, y, z);
        cells.put(key, new Cell(kind, isLoaded));
        minX = Math.min(minX, x);
        minY = Math.min(minY, y);
        minZ = Math.min(minZ, z);
        maxX = Math.max(maxX, x);
        maxY = Math.max(maxY, y);
        maxZ = Math.max(maxZ, z);
    }

    private static NavBlockKind kindFor(char symbol) {
        return switch (symbol) {
            case '.' -> NavBlockKind.PASSABLE;
            case '#' -> NavBlockKind.SOLID;
            case '~' -> NavBlockKind.WATER;
            case 'L' -> NavBlockKind.LAVA;
            case 'D' -> NavBlockKind.DANGER;
            case 'C' -> NavBlockKind.CLIMBABLE;
            case '?' -> NavBlockKind.SOLID;
            default -> throw new IllegalArgumentException("unknown layer symbol: " + symbol);
        };
    }

    private static boolean loadedFor(char symbol) {
        return symbol != '?';
    }

    private static int unpackX(long key) {
        int value = (int) (key & ((1L << 26) - 1));
        return (value << 6) >> 6;
    }

    private static int unpackY(long key) {
        int value = (int) ((key >>> 52) & ((1L << 12) - 1));
        return (value << 20) >> 20;
    }

    private static int unpackZ(long key) {
        int value = (int) ((key >>> 26) & ((1L << 26) - 1));
        return (value << 6) >> 6;
    }

    private record Cell(NavBlockKind kind, boolean loaded) {}
}
