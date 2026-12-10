package dev.silian.client;

import java.util.List;

/**
 * Immutable, bounded entity AABBs captured on the client thread.
 *
 * <p>The block-operation facts need to know whether a placement cell would
 * intersect the player or another entity. Only six doubles per entity are kept;
 * no live {@code Entity} reference crosses to the A* worker. Capture truncates
 * the list at {@link #MAX_BOXES}, so the snapshot stays bounded even in a
 * crowded area.
 */
final class NavEntityBoxes {

    /** Hard cap on captured entity boxes. */
    static final int MAX_BOXES = 128;

    private static final NavEntityBoxes EMPTY = new NavEntityBoxes(new double[0]);

    private final double[] coordinates;

    private NavEntityBoxes(double[] coordinates) {
        this.coordinates = coordinates;
    }

    static NavEntityBoxes empty() {
        return EMPTY;
    }

    /**
     * Capture predicate for entities that can block a placement.
     *
     * <p>Vanilla {@code Entity.canBeCollidedWith()} is true only for a few
     * special entities (boat/shulker); using it would drop every mob, other
     * player, animal, armor stand, item and experience orb. M4b1a therefore
     * includes every entity that is not the capturing player, not removed and
     * not a spectator. Items/experience orbs are intentionally included as
     * conservative AABB blockers; M4b1b revalidates the live placement.
     */
    static boolean shouldCapture(boolean self, boolean removed, boolean spectator) {
        return !self && !removed && !spectator;
    }

    /** Copies at most {@link #MAX_BOXES} six-double boxes. */
    static NavEntityBoxes of(List<double[]> boxes) {
        if (boxes == null || boxes.isEmpty()) {
            return EMPTY;
        }
        int count = Math.min(boxes.size(), MAX_BOXES);
        double[] copy = new double[count * 6];
        for (int i = 0; i < count; i++) {
            double[] box = boxes.get(i);
            if (box == null || box.length != 6) {
                throw new IllegalArgumentException("entity box must have six coordinates");
            }
            System.arraycopy(box, 0, copy, i * 6, 6);
        }
        return new NavEntityBoxes(copy);
    }

    /** Convenience factory for one box. */
    static NavEntityBoxes single(
            double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return of(List.of(new double[] {minX, minY, minZ, maxX, maxY, maxZ}));
    }

    int count() {
        return coordinates.length / 6;
    }

    double minX(int index) {
        return coordinates[index * 6];
    }

    double minY(int index) {
        return coordinates[index * 6 + 1];
    }

    double minZ(int index) {
        return coordinates[index * 6 + 2];
    }

    double maxX(int index) {
        return coordinates[index * 6 + 3];
    }

    double maxY(int index) {
        return coordinates[index * 6 + 4];
    }

    double maxZ(int index) {
        return coordinates[index * 6 + 5];
    }

    /**
     * Returns whether any captured box strictly overlaps the given block box.
     * Touching faces do not count, matching vanilla AABB overlap semantics.
     */
    boolean intersects(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        for (int i = 0; i < count(); i++) {
            if (maxX(i) > minX
                    && minX(i) < maxX
                    && maxY(i) > minY
                    && minY(i) < maxY
                    && maxZ(i) > minZ
                    && minZ(i) < maxZ) {
                return true;
            }
        }
        return false;
    }
}
