package dev.silian.client.nav;

/**
 * Mutable A* node keyed by its foot coordinates.
 *
 * <p>Nodes are allocated once per distinct coordinate and then updated in place
 * when a cheaper route is found, so the open-set can implement decrease-key
 * through {@link #heapIndex}. Coordinates are packed into one {@code long}:
 *
 * <pre>
 * bits  0..25  x  (signed, 26 bits)
 * bits 26..51  z  (signed, 26 bits)
 * bits 52..63  y  (signed, 12 bits)
 * </pre>
 *
 * <p>The representable range is {@code x,z in [-33_554_432, 33_554_431]} and
 * {@code y in [-2048, 2047]}, which comfortably covers vanilla Minecraft world
 * limits including the 1.21 build range. Coordinates outside that range are not
 * supported by {@link #key(int, int, int)}.
 */
public final class NavNode {

    private static final int COORD_BITS = 26;
    private static final int Y_BITS = 12;
    private static final long COORD_MASK = (1L << COORD_BITS) - 1L;
    private static final long Y_MASK = (1L << Y_BITS) - 1L;
    private static final int Z_SHIFT = COORD_BITS;
    private static final int Y_SHIFT = COORD_BITS * 2;

    /** Inclusive minimum supported X/Z coordinate. */
    public static final int MIN_COORD = -(1 << 25);
    /** Inclusive maximum supported X/Z coordinate. */
    public static final int MAX_COORD = (1 << 25) - 1;
    /** Inclusive minimum supported Y coordinate. */
    public static final int MIN_Y = -(1 << 11);
    /** Inclusive maximum supported Y coordinate. */
    public static final int MAX_Y = (1 << 11) - 1;

    /** Foot X. */
    public int x;
    /** Foot Y. */
    public int y;
    /** Foot Z. */
    public int z;
    /** Cost from the start to this node. */
    public double g;
    /** Estimated total cost ({@code g + h}). */
    public double f;
    /** Predecessor on the best known route, or {@code null} for the start. */
    public NavNode prev;
    /** Move that entered this node, or {@code null} for the start. */
    public NavMove move;
    /** Index in the open-set heap, or {@code -1} when not queued. */
    public int heapIndex = -1;

    /** Creates a node with zero cost and no links. */
    public NavNode(int x, int y, int z) {
        reset(x, y, z);
    }

    /** Clears all search state and moves this node to the given coordinates. */
    public void reset(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.g = 0.0;
        this.f = 0.0;
        this.prev = null;
        this.move = null;
        this.heapIndex = -1;
    }

    /** Returns the packed coordinate key for this node. */
    public long key() {
        return key(x, y, z);
    }

    /** Returns the packed coordinate key for a foot position. */
    public static long key(int x, int y, int z) {
        return (x & COORD_MASK)
                | ((z & COORD_MASK) << Z_SHIFT)
                | ((y & Y_MASK) << Y_SHIFT);
    }

    /** Returns whether all three coordinates fit the packed-key layout. */
    public static boolean isRepresentable(int x, int y, int z) {
        return x >= MIN_COORD
                && x <= MAX_COORD
                && z >= MIN_COORD
                && z <= MAX_COORD
                && y >= MIN_Y
                && y <= MAX_Y;
    }
}
