package dev.silian.client;

/**
 * Immutable block grid captured on the client thread and read only by the
 * planner/tests.
 *
 * <p>M4b1a adds two bounded per-cell side arrays: the {@link NavCellFlags} bits
 * used by the block-operation hooks and the best-hotbar normalized Baritone
 * {@code strVsBlock} ({@code (toolSpeed + Efficiency) / hardness / 30|100}).
 * Both default to zero, so a test or legacy capture that only knows the coarse
 * kind keeps every new fact fail-closed ({@code canBreak}/{@code canPlace} are
 * false without explicit facts). The same fact word also carries the tree
 * parity bits ({@link NavCellFlags#PERSISTENT_LEAVES},
 * {@link NavCellFlags#PLAYER_PLACED_LOG}); it is stored as an {@code int} so
 * future tree facts are not limited by the legacy 16-bit door/fluid mask.
 */
final class NavWorldSnapshot extends NavBlockView {
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final NavBlockKind[] kinds;
    private final String[] ids;
    private final int[] flags;
    private final float[] strVsBlocks;

    private NavWorldSnapshot(
            int minX,
            int minY,
            int minZ,
            int sizeX,
            int sizeY,
            int sizeZ,
            NavBlockKind[] kinds,
            String[] ids,
            int[] flags,
            float[] strVsBlocks) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.kinds = kinds;
        this.ids = ids;
        this.flags = flags;
        this.strVsBlocks = strVsBlocks;
    }

    static Builder builder(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ) {
        return new Builder(minX, minY, minZ, sizeX, sizeY, sizeZ);
    }

    int minX() {
        return minX;
    }

    int minY() {
        return minY;
    }

    int minZ() {
        return minZ;
    }

    int maxX() {
        return minX + sizeX - 1;
    }

    int maxY() {
        return minY + sizeY - 1;
    }

    int maxZ() {
        return minZ + sizeZ - 1;
    }

    @Override
    boolean isWithin(int x, int y, int z) {
        return x >= minX && x < minX + sizeX
                && y >= minY && y < minY + sizeY
                && z >= minZ && z < minZ + sizeZ;
    }

    int sizeX() {
        return sizeX;
    }

    int sizeY() {
        return sizeY;
    }

    int sizeZ() {
        return sizeZ;
    }

    int volume() {
        return sizeX * sizeY * sizeZ;
    }

    /**
     * Primitive cell index for A* node encoding; -1 outside the snapshot.
     * Inverse mapping: {@code x = index % sizeX}, {@code z = (index / sizeX) % sizeZ},
     * {@code y = index / (sizeX * sizeZ)} (offsets relative to the snapshot origin).
     */
    int indexOf(int x, int y, int z) {
        return isWithin(x, y, z) ? index(x, y, z) : -1;
    }

    @Override
    NavBlockKind kindAt(int x, int y, int z) {
        if (!isWithin(x, y, z)) {
            return NavBlockKind.UNLOADED;
        }
        return kinds[index(x, y, z)];
    }

    @Override
    String idAt(int x, int y, int z) {
        if (!isWithin(x, y, z)) {
            return null;
        }
        return ids[index(x, y, z)];
    }

    /** Per-cell fact bits; zero outside the snapshot or when no facts were captured. */
    int flagsAt(int x, int y, int z) {
        if (flags == null || !isWithin(x, y, z)) {
            return 0;
        }
        return flags[index(x, y, z)];
    }

    /**
     * Best-hotbar normalized Baritone {@code strVsBlock} for this block; zero
     * outside the snapshot or when the capture did not request block facts.
     */
    float strVsBlockAt(int x, int y, int z) {
        if (strVsBlocks == null || !isWithin(x, y, z)) {
            return 0.0F;
        }
        return strVsBlocks[index(x, y, z)];
    }

    private int index(int x, int y, int z) {
        return ((y - minY) * sizeZ + (z - minZ)) * sizeX + (x - minX);
    }

    static final class Builder {
        private final int minX;
        private final int minY;
        private final int minZ;
        private final int sizeX;
        private final int sizeY;
        private final int sizeZ;
        private final NavBlockKind[] kinds;
        private final String[] ids;
        /** Lazily allocated only when a caller records per-cell facts. */
        private int[] flags;
        /** Lazily allocated only when a caller records mining speed. */
        private float[] strVsBlocks;

        private Builder(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ) {
            if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) {
                throw new IllegalArgumentException("snapshot dimensions must be positive");
            }
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.sizeX = sizeX;
            this.sizeY = sizeY;
            this.sizeZ = sizeZ;
            this.kinds = new NavBlockKind[sizeX * sizeY * sizeZ];
            this.ids = new String[kinds.length];
            java.util.Arrays.fill(kinds, NavBlockKind.UNLOADED);
        }

        Builder set(int x, int y, int z, NavBlockKind kind, String id) {
            int index = indexOf(x, y, z);
            kinds[index] = kind;
            ids[index] = id;
            return this;
        }

        /** Sets the M4b1a fact bits and the normalized mining speed for one cell. */
        Builder facts(int x, int y, int z, int cellFlags, float strVsBlock) {
            int index = indexOf(x, y, z);
            ensureFlags()[index] = cellFlags;
            ensureStrVsBlocks()[index] = strVsBlock;
            return this;
        }

        /** Sets only the M4b1a fact bits for one cell. */
        Builder flags(int x, int y, int z, int cellFlags) {
            ensureFlags()[indexOf(x, y, z)] = cellFlags;
            return this;
        }

        /** Sets only the normalized Baritone mining speed for one cell. */
        Builder strVsBlock(int x, int y, int z, float value) {
            ensureStrVsBlocks()[indexOf(x, y, z)] = value;
            return this;
        }

        private int[] ensureFlags() {
            if (flags == null) {
                flags = new int[kinds.length];
            }
            return flags;
        }

        private float[] ensureStrVsBlocks() {
            if (strVsBlocks == null) {
                strVsBlocks = new float[kinds.length];
            }
            return strVsBlocks;
        }

        private int indexOf(int x, int y, int z) {
            if (x < minX || x >= minX + sizeX
                    || y < minY || y >= minY + sizeY
                    || z < minZ || z >= minZ + sizeZ) {
                throw new IllegalArgumentException("position outside snapshot");
            }
            return ((y - minY) * sizeZ + (z - minZ)) * sizeX + (x - minX);
        }

        NavWorldSnapshot build() {
            return new NavWorldSnapshot(
                    minX, minY, minZ, sizeX, sizeY, sizeZ, kinds, ids, flags, strVsBlocks);
        }
    }
}
