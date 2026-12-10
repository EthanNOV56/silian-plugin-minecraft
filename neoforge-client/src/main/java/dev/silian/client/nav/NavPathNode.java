package dev.silian.client.nav;

/**
 * One reconstructed waypoint.
 *
 * @param x foot X
 * @param y foot Y
 * @param z foot Z
 * @param move edge that entered this waypoint, or {@code null} for the start
 * @param cost cost of that edge, or {@code 0} for the start
 */
public record NavPathNode(int x, int y, int z, NavMove move, double cost) {

    public NavPathNode {
        if (!Double.isFinite(cost) || cost < 0.0) {
            throw new IllegalArgumentException("cost must be finite and >= 0: " + cost);
        }
    }
}
