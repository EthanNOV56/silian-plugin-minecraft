package dev.silian.client;

/** Player state sampled on the client thread at snapshot time or per tick. */
record NavPlayerState(
        double x,
        double y,
        double z,
        float yaw,
        float pitch,
        boolean onGround,
        int footX,
        int footY,
        int footZ,
        boolean inWater,
        boolean onClimbable) {

    /**
     * Historical sample: no water/climbable facts. Kept so every pre-existing
     * call site (and every pure navigation test) stays source compatible; v1
     * arrival only treats those two as additive support facts.
     */
    NavPlayerState(
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            boolean onGround,
            int footX,
            int footY,
            int footZ) {
        this(x, y, z, yaw, pitch, onGround, footX, footY, footZ, false, false);
    }

    /** Vanilla standing-player half width, used for placement overlap checks. */
    static final double HALF_WIDTH = 0.3;
    /** Vanilla standing-player height, used for placement overlap checks. */
    static final double HEIGHT = 1.8;

    /**
     * Feet are carried by ground, water or a climbable (ladder/vine). v1 uses
     * this to consume a level waypoint; {@link #onGround()} alone would strand
     * a swim/climb waypoint that is otherwise at the right height.
     */
    boolean hasArrivalSupport() {
        return onGround || inWater || onClimbable;
    }

    double minX() {
        return x - HALF_WIDTH;
    }

    double minY() {
        return y;
    }

    double minZ() {
        return z - HALF_WIDTH;
    }

    double maxX() {
        return x + HALF_WIDTH;
    }

    double maxY() {
        return y + HEIGHT;
    }

    double maxZ() {
        return z + HALF_WIDTH;
    }

    /** Whether the standing player box strictly overlaps a block box. */
    boolean intersectsBlock(int blockX, int blockY, int blockZ) {
        return maxX() > blockX
                && minX() < blockX + 1.0
                && maxY() > blockY
                && minY() < blockY + 1.0
                && maxZ() > blockZ
                && minZ() < blockZ + 1.0;
    }

    double eyeY() {
        return y + 1.62;
    }

    double distanceTo(int blockX, int blockY, int blockZ) {
        double dx = blockX + 0.5 - x;
        double dy = blockY + 0.5 - (y + 0.5);
        double dz = blockZ + 0.5 - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
