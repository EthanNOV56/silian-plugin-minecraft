package dev.silian.client.nav;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Test-only {@link NavWorld} decorator that adds the M4a block-operation facts
 * on top of an {@link ArrayNavWorld}.
 *
 * <p>Instances are immutable value snapshots built with the wither-style
 * {@code with*} methods; the wrapped geometry is delegated unchanged. This is
 * deliberately more than a getter test: the generator and A* consume the same
 * facts through the {@link NavWorld} default-method contract.
 */
final class DigTestWorld implements NavWorld {

    private final ArrayNavWorld base;
    private final Set<Long> breakable;
    private final Set<Long> placeable;
    private final Set<Long> pillarPlaceable;
    private final Set<Long> protectedCells;
    private final Map<Long, Double> breakCosts;
    private final Map<Long, Double> placeCosts;

    private DigTestWorld(
            ArrayNavWorld base,
            Set<Long> breakable,
            Set<Long> placeable,
            Set<Long> pillarPlaceable,
            Set<Long> protectedCells,
            Map<Long, Double> breakCosts,
            Map<Long, Double> placeCosts) {
        this.base = base;
        this.breakable = Set.copyOf(breakable);
        this.placeable = Set.copyOf(placeable);
        this.pillarPlaceable = Set.copyOf(pillarPlaceable);
        this.protectedCells = Set.copyOf(protectedCells);
        this.breakCosts = Map.copyOf(breakCosts);
        this.placeCosts = Map.copyOf(placeCosts);
    }

    /** Wraps a plain test world with no breakable/placeable cells. */
    static DigTestWorld wrap(ArrayNavWorld base) {
        Objects.requireNonNull(base, "base");
        return new DigTestWorld(
                base, Set.of(), Set.of(), Set.of(), Set.of(), Map.of(), Map.of());
    }

    /** Returns a copy with one breakable cell and the given mining duration. */
    DigTestWorld withBreakable(int x, int y, int z, double cost) {
        Set<Long> nextBreakable = new HashSet<>(breakable);
        Map<Long, Double> nextCosts = new HashMap<>(breakCosts);
        long key = NavNode.key(x, y, z);
        nextBreakable.add(key);
        nextCosts.put(key, cost);
        return new DigTestWorld(
                base, nextBreakable, placeable, pillarPlaceable,
                protectedCells, nextCosts, placeCosts);
    }

    /** Returns a copy with one placeable cell and the given surcharge. */
    DigTestWorld withPlaceable(int x, int y, int z, double cost) {
        Set<Long> nextPlaceable = new HashSet<>(placeable);
        Map<Long, Double> nextCosts = new HashMap<>(placeCosts);
        long key = NavNode.key(x, y, z);
        nextPlaceable.add(key);
        nextCosts.put(key, cost);
        return new DigTestWorld(
                base, breakable, nextPlaceable, pillarPlaceable,
                protectedCells, breakCosts, nextCosts);
    }

    /** Returns a copy with one pillar-only placeable cell. */
    DigTestWorld withPillarPlaceable(int x, int y, int z) {
        Set<Long> next = new HashSet<>(pillarPlaceable);
        next.add(NavNode.key(x, y, z));
        return new DigTestWorld(
                base, breakable, placeable, next, protectedCells, breakCosts, placeCosts);
    }

    /** Returns a copy with one protected cell. */
    DigTestWorld withProtected(int x, int y, int z) {
        Set<Long> nextProtected = new HashSet<>(protectedCells);
        nextProtected.add(NavNode.key(x, y, z));
        return new DigTestWorld(
                base, breakable, placeable, pillarPlaceable,
                nextProtected, breakCosts, placeCosts);
    }

    /** The wrapped geometry. */
    ArrayNavWorld base() {
        return base;
    }

    @Override
    public NavBlockKind kindAt(int x, int y, int z) {
        return base.kindAt(x, y, z);
    }

    @Override
    public boolean isLoaded(int x, int y, int z) {
        return base.isLoaded(x, y, z);
    }

    @Override
    public int minY() {
        return base.minY();
    }

    @Override
    public int maxY() {
        return base.maxY();
    }

    @Override
    public boolean canBreak(int x, int y, int z) {
        return breakable.contains(NavNode.key(x, y, z));
    }

    @Override
    public double breakCost(int x, int y, int z) {
        return breakCosts.getOrDefault(NavNode.key(x, y, z), 0.0);
    }

    @Override
    public boolean canPlace(int x, int y, int z) {
        return placeable.contains(NavNode.key(x, y, z));
    }

    @Override
    public boolean canPlacePillar(int x, int y, int z) {
        return pillarPlaceable.contains(NavNode.key(x, y, z));
    }

    @Override
    public double placeCost(int x, int y, int z) {
        return placeCosts.getOrDefault(NavNode.key(x, y, z), 0.0);
    }

    @Override
    public boolean isProtected(int x, int y, int z) {
        return protectedCells.contains(NavNode.key(x, y, z));
    }
}
