package dev.silian.client.nav;

/**
 * Immutable secondary-hostile snapshot used by {@link CombatNavigator} terrain
 * scoring.
 *
 * <p>This is deliberately not a combat target: the primary target keeps its
 * existing {@link CombatNavTarget} shape and policy ownership. A secondary
 * threat is only a world-space body plus the radius around that body which a
 * combat route should avoid. The M5 adapter captures it from already-scanned
 * live hostiles and filters players, pets, allowlisted/protected entities and
 * the primary target out; the pure navigation layer does not classify entities.
 *
 * <p>{@code x}/{@code y}/{@code z} are world feet coordinates, matching
 * {@link NavPlayer} and {@link CombatNavTarget}. {@code avoidanceRadius} is the
 * horizontal body + attack envelope in blocks: an ordinary melee mob is
 * {@link #MELEE_AVOIDANCE_RADIUS}, a ranged body is
 * {@link #RANGED_AVOIDANCE_RADIUS}, and a swelling creeper is captured with its
 * blast radius. Values are finite and strictly positive.
 *
 * <p>{@link #bodyBlocks(int, int, int)} ports the entity-AABB block
 * rasterisation of mineflayer-pathfinder's
 * {@code Movements.updateCollisionIndex}/{@code getNumEntitiesAt} (entity
 * bounding box expanded to the block cells it intersects). The original
 * implementation charges {@code entityCost} (1 for ordinary entities, 100 for
 * entities in {@code entitiesToAvoid}); combat keeps only hostile secondaries,
 * so the body cell is a hard obstacle while the attack envelope remains a soft
 * route score. This is a clean-room reimplementation from the public algorithm,
 * not a dependency on or copy of the Node package.
 *
 * <p>The class is a data snapshot only. It never reads a world, never mutates
 * anything and never attacks.
 *
 * @param x threat foot X
 * @param y threat foot Y
 * @param z threat foot Z
 * @param avoidanceRadius horizontal body/attack envelope in blocks
 * @param width body width in blocks, used for the AABB block rasterisation
 * @param height body height in blocks, used for the AABB block rasterisation
 * @param type optional entity type label used for diagnostics, or {@code null}
 */
public record CombatNavThreat(
        double x,
        double y,
        double z,
        double avoidanceRadius,
        double width,
        double height,
        String type) {

    /** Default avoid radius for a melee hostile body (vanilla attack reach). */
    public static final double MELEE_AVOIDANCE_RADIUS = 3.0;
    /** Default avoid radius for a hostile holding/drawing a ranged weapon. */
    public static final double RANGED_AVOIDANCE_RADIUS = 8.0;
    /** Vanilla standing hostile body width used when the adapter has no sample. */
    public static final double DEFAULT_WIDTH = 0.6;
    /** Vanilla standing hostile body height used when the adapter has no sample. */
    public static final double DEFAULT_HEIGHT = 1.8;
    /**
     * Per-block weight for an avoided body, matching the public
     * mineflayer-pathfinder {@code entityCost} 100 for {@code entitiesToAvoid}.
     */
    public static final int ENTITY_BODY_COST = 100;

    public CombatNavThreat {
        requireFinite(x, "x");
        requireFinite(y, "y");
        requireFinite(z, "z");
        if (!Double.isFinite(avoidanceRadius) || avoidanceRadius <= 0.0) {
            throw new IllegalArgumentException(
                    "avoidanceRadius must be finite and > 0: " + avoidanceRadius);
        }
        if (!Double.isFinite(width) || width <= 0.0) {
            throw new IllegalArgumentException(
                    "width must be finite and > 0: " + width);
        }
        if (!Double.isFinite(height) || height <= 0.0) {
            throw new IllegalArgumentException(
                    "height must be finite and > 0: " + height);
        }
        if (type != null && type.isBlank()) {
            type = null;
        }
    }

    /** Creates a threat with the default vanilla hostile body dimensions. */
    public CombatNavThreat(
            double x, double y, double z, double avoidanceRadius, String type) {
        this(x, y, z, avoidanceRadius, DEFAULT_WIDTH, DEFAULT_HEIGHT, type);
    }

    /** Creates a threat with the default vanilla hostile body dimensions. */
    public CombatNavThreat(double x, double y, double z, double avoidanceRadius) {
        this(x, y, z, avoidanceRadius, DEFAULT_WIDTH, DEFAULT_HEIGHT, null);
    }

    /** Creates a threat with explicit body dimensions and no type label. */
    public CombatNavThreat(
            double x,
            double y,
            double z,
            double avoidanceRadius,
            double width,
            double height) {
        this(x, y, z, avoidanceRadius, width, height, null);
    }

    /** Creates a melee-radius threat at this position. */
    public static CombatNavThreat melee(double x, double y, double z, String type) {
        return new CombatNavThreat(
                x, y, z, MELEE_AVOIDANCE_RADIUS, DEFAULT_WIDTH, DEFAULT_HEIGHT, type);
    }

    /** Horizontal distance from this threat to a world point. */
    public double horizontalDistanceTo(double px, double pz) {
        return Math.hypot(x - px, z - pz);
    }

    /** Full 3D distance from this threat to a world point. */
    public double distanceTo(double px, double py, double pz) {
        double dx = x - px;
        double dy = y - py;
        double dz = z - pz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * True when a route cell intersects this threat's body AABB.
     *
     * <p>Ports the block rasterisation used by mineflayer-pathfinder:
     * {@code floor(centre - width/2) .. ceil(centre + width/2)} on X/Z and
     * {@code floor(y) .. ceil(y + height)} on Y, with the maximum edge
     * exclusive.
     */
    public boolean bodyBlocks(int cellX, int cellY, int cellZ) {
        double half = width / 2.0;
        int minX = (int) Math.floor(x - half);
        int maxX = (int) Math.ceil(x + half);
        int minY = (int) Math.floor(y);
        int maxY = (int) Math.ceil(y + height);
        int minZ = (int) Math.floor(z - half);
        int maxZ = (int) Math.ceil(z + half);
        return cellX >= minX
                && cellX < maxX
                && cellY >= minY
                && cellY < maxY
                && cellZ >= minZ
                && cellZ < maxZ;
    }

    /** True when a route cell lies inside this threat's body or attack envelope. */
    public boolean covers(int cellX, int cellY, int cellZ) {
        return covers(cellX, cellY, cellZ, 0.0);
    }

    /**
     * True when a route cell lies inside this threat's body or attack envelope.
     *
     * @param margin extra horizontal margin in blocks, {@code >= 0}
     */
    public boolean covers(int cellX, int cellY, int cellZ, double margin) {
        if (!Double.isFinite(margin) || margin < 0.0) {
            throw new IllegalArgumentException("margin must be finite and >= 0: " + margin);
        }
        return horizontalDistanceTo(cellX + 0.5, cellZ + 0.5)
                        <= avoidanceRadius + margin
                && verticalNear(cellY);
    }

    private boolean verticalNear(int cellY) {
        // Body feet within two blocks vertically: covers same-floor adjacent
        // mobs and a mob standing one or two blocks above/below a ledge.
        return Math.abs((double) cellY - y) < 2.5;
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
    }
}
