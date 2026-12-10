package dev.silian.client.nav;

import java.util.HashSet;
import java.util.Set;

/**
 * Mutable test-only {@link NavWorld} for the M4b1b1 executor/revalidator tests.
 *
 * <p>Unlike {@link DigTestWorld}, which is an immutable value snapshot used by
 * the M4a planning tests, this world can be mutated in place: the fake block
 * operations update it on {@code DONE} exactly like a server block update, and
 * the executor's {@link NavWorldProvider} returns the same live object on every
 * call. Block-operation facts default to permissive so a test only needs to
 * state the exceptional cells it cares about.
 */
final class ExecutorTestWorld implements NavWorld {

    private ArrayNavWorld base;
    private final Set<Long> breakable = new HashSet<>();
    private final Set<Long> unbreakable = new HashSet<>();
    private final Set<Long> placeable = new HashSet<>();
    private final Set<Long> unplaceable = new HashSet<>();
    private final Set<Long> pillarPlaceable = new HashSet<>();
    private final Set<Long> pillarUnplaceable = new HashSet<>();
    private final Set<Long> protectedCells = new HashSet<>();
    private final Set<Long> closedDoors = new HashSet<>();
    private final Set<Long> unopenableDoors = new HashSet<>();
    private final Set<Long> slowParkourLaunches = new HashSet<>();
    private boolean canOpenDoors = true;
    private boolean breakableByDefault = true;
    private boolean placeableByDefault = true;
    private boolean pillarPlaceableByDefault;
    private double defaultBreakCost = 10.0;
    private double defaultPlaceCost = 0.0;
    private int canBreakCalls;
    private int canPlaceCalls;
    RuntimeException throwOnIsLoaded;
    RuntimeException throwOnKindAt;
    RuntimeException throwOnCanBreak;
    RuntimeException throwOnCanPlace;

    private ExecutorTestWorld(ArrayNavWorld base) {
        this.base = base;
    }

    /** Wraps an immutable array world. */
    static ExecutorTestWorld of(ArrayNavWorld base) {
        return new ExecutorTestWorld(base);
    }

    /** The wrapped current geometry. */
    ArrayNavWorld base() {
        return base;
    }

    /** Changes one cell to a loaded kind. */
    ExecutorTestWorld set(int x, int y, int z, NavBlockKind kind) {
        base = NavTestSupport.withCell(base, x, y, z, kind);
        return this;
    }

    /** Marks one cell unloaded. */
    ExecutorTestWorld unload(int x, int y, int z) {
        base = NavTestSupport.withUnloaded(base, x, y, z);
        return this;
    }

    /** Marks one cell protected. */
    ExecutorTestWorld protect(int x, int y, int z) {
        protectedCells.add(NavNode.key(x, y, z));
        return this;
    }

    /** Marks the two cells of a closed wooden door. */
    ExecutorTestWorld door(int x, int y, int z) {
        closedDoors.add(NavNode.key(x, y, z));
        closedDoors.add(NavNode.key(x, y + 1, z));
        return this;
    }

    /** Marks a door column that the adapter refuses to open. */
    ExecutorTestWorld unopenableDoor(int x, int y, int z) {
        door(x, y, z);
        unopenableDoors.add(NavNode.key(x, y, z));
        return this;
    }

    /** Marks the support below a parkour launch as soul sand/magma. */
    ExecutorTestWorld slowParkourLaunch(int x, int y, int z) {
        slowParkourLaunches.add(NavNode.key(x, y, z));
        return this;
    }

    /** Disables opening for every door without an explicit override. */
    ExecutorTestWorld canOpenDoors(boolean value) {
        canOpenDoors = value;
        return this;
    }

    /** Test-only door-open mutation: both cells become air. */
    void openDoor(int x, int y, int z) {
        closedDoors.remove(NavNode.key(x, y, z));
        closedDoors.remove(NavNode.key(x, y + 1, z));
        set(x, y, z, NavBlockKind.PASSABLE);
        set(x, y + 1, z, NavBlockKind.PASSABLE);
    }

    /** Marks one cell explicitly breakable. */
    ExecutorTestWorld breakable(int x, int y, int z) {
        breakable.add(NavNode.key(x, y, z));
        return this;
    }

    /** Marks one cell explicitly unbreakable. */
    ExecutorTestWorld unbreakable(int x, int y, int z) {
        unbreakable.add(NavNode.key(x, y, z));
        return this;
    }

    /** Marks one cell explicitly placeable. */
    ExecutorTestWorld placeable(int x, int y, int z) {
        placeable.add(NavNode.key(x, y, z));
        return this;
    }

    /** Marks one cell explicitly unplaceable. */
    ExecutorTestWorld unplaceable(int x, int y, int z) {
        unplaceable.add(NavNode.key(x, y, z));
        return this;
    }

    /** Marks one cell explicitly pillar-placeable (the B2a self-column hook). */
    ExecutorTestWorld pillarPlaceable(int x, int y, int z) {
        pillarPlaceable.add(NavNode.key(x, y, z));
        return this;
    }

    /** Marks one cell explicitly not pillar-placeable. */
    ExecutorTestWorld pillarUnplaceable(int x, int y, int z) {
        pillarUnplaceable.add(NavNode.key(x, y, z));
        return this;
    }

    /** Enables the pillar hook for every cell without an explicit override. */
    ExecutorTestWorld pillarPlaceableByDefault(boolean value) {
        this.pillarPlaceableByDefault = value;
        return this;
    }

    /** Disables break eligibility for every cell without an explicit override. */
    ExecutorTestWorld breakableByDefault(boolean value) {
        this.breakableByDefault = value;
        return this;
    }

    /** Disables place eligibility for every cell without an explicit override. */
    ExecutorTestWorld placeableByDefault(boolean value) {
        this.placeableByDefault = value;
        return this;
    }

    /** Changes the default mining duration reported by {@link #breakCost}. */
    ExecutorTestWorld defaultBreakCost(double cost) {
        this.defaultBreakCost = cost;
        return this;
    }

    /** Changes the default placement surcharge reported by {@link #placeCost}. */
    ExecutorTestWorld defaultPlaceCost(double cost) {
        this.defaultPlaceCost = cost;
        return this;
    }

    int canBreakCalls() {
        return canBreakCalls;
    }

    int canPlaceCalls() {
        return canPlaceCalls;
    }

    @Override
    public NavBlockKind kindAt(int x, int y, int z) {
        if (throwOnKindAt != null) {
            throw throwOnKindAt;
        }
        return base.kindAt(x, y, z);
    }

    @Override
    public boolean isLoaded(int x, int y, int z) {
        if (throwOnIsLoaded != null) {
            throw throwOnIsLoaded;
        }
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
        if (throwOnCanBreak != null) {
            throw throwOnCanBreak;
        }
        canBreakCalls++;
        long key = NavNode.key(x, y, z);
        if (unbreakable.contains(key)) {
            return false;
        }
        if (breakable.contains(key)) {
            return true;
        }
        return breakableByDefault;
    }

    @Override
    public double breakCost(int x, int y, int z) {
        return defaultBreakCost;
    }

    @Override
    public boolean canPlace(int x, int y, int z) {
        if (throwOnCanPlace != null) {
            throw throwOnCanPlace;
        }
        canPlaceCalls++;
        long key = NavNode.key(x, y, z);
        if (unplaceable.contains(key)) {
            return false;
        }
        if (placeable.contains(key)) {
            return true;
        }
        return placeableByDefault;
    }

    @Override
    public boolean canPlacePillar(int x, int y, int z) {
        long key = NavNode.key(x, y, z);
        if (pillarUnplaceable.contains(key)) {
            return false;
        }
        if (pillarPlaceable.contains(key)) {
            return true;
        }
        return pillarPlaceableByDefault;
    }

    @Override
    public double placeCost(int x, int y, int z) {
        return defaultPlaceCost;
    }

    @Override
    public boolean isProtected(int x, int y, int z) {
        return protectedCells.contains(NavNode.key(x, y, z));
    }

    @Override
    public boolean isClosedDoor(int x, int y, int z) {
        return closedDoors.contains(NavNode.key(x, y, z));
    }

    @Override
    public boolean canOpenDoor(int x, int y, int z) {
        long key = NavNode.key(x, y, z);
        return canOpenDoors && closedDoors.contains(key) && !unopenableDoors.contains(key);
    }

    @Override
    public boolean isSlowParkourLaunch(int x, int y, int z) {
        return slowParkourLaunches.contains(NavNode.key(x, y, z));
    }
}
