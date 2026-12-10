package dev.silian.client.nav;

/**
 * Pure block-operation seam used by {@link NavBlockExecutor}.
 *
 * <p>The navigation core never loads chunks, mines or places anything itself.
 * This interface is the only place where a block-operation route leaves the pure
 * world model: the live `MinecraftNavBlockOps` adapter maps {@link #breakBlock} and
 * {@link #placeBlock} onto the existing break/place primitives, and a future
 * live door adapter maps {@link #openDoor} onto the door interaction; tests use
 * a fake. Implementations may finish synchronously (return {@link
 * OpState#DONE}/{@link OpState#FAILED}/{@link OpState#REJECTED} directly) or
 * asynchronously (return {@link OpState#ACCEPTED} and complete through
 * {@link #poll()}).
 *
 * <h2>Coordinates</h2>
 * <ul>
 *   <li>{@link #breakBlock} receives the <em>block to break</em>, i.e. the
 *       destination foot or head cell selected by the MINE edge. A B2a
 *       MINE_TWO edge calls it twice for the same waypoint: first the
 *       destination head, then the foot. The executor waits for each
 *       {@code DONE} and revalidates the live world before the second call.</li>
 *   <li>A B2a PILLAR waypoint may first call {@link #breakBlock} once for the
 *       destination head ({@code src.above(2)}) when that cell is solid, then
 *       {@link #placeBlock} for the support in the source foot cell. The
 *       executor waits for the head {@code DONE}, revalidates, and only then
 *       starts the placement.</li>
 *   <li>{@link #placeBlock} receives the <em>placement cell</em>: the support
 *       directly below a PLACE/PARKOUR_PLACE/BACKPLACE destination, or the
 *       source foot cell for a B2a PILLAR self-scaffold (the only placement
 *       call in the player's own column). It is never the destination foot
 *       cell.</li>
 *   <li>{@link #openDoor} receives the <em>lower closed door cell</em> of a
 *       {@link NavMove#DOOR} edge. It is an open operation, never a break; a
 *       live adapter must not destroy the door. The default reports
 *       {@link OpResult#rejected(String)} because no live door operation is
 *       wired yet.</li>
 * </ul>
 *
 * <h2>Result contract</h2>
 * <p>A successful implementation must only report {@link OpState#DONE} after
 * the world change is visible to the live {@link NavWorld} returned by the
 * executor's {@link NavWorldProvider}. The executor revalidates the next edge
 * and the route goal against that live world after every {@code DONE}; a
 * premature {@code DONE} is reported as {@code revalidate_failed}.
 *
 * <p>Throwing is allowed but not required for failures: the executor catches
 * runtime exceptions and converts them into a failed operation without
 * escaping the tick. A live adapter should prefer returning
 * {@link OpResult#rejected(String)} for a preflight refusal and
 * {@link OpResult#failed(String)} for a started session that ended badly.
 *
 * <p>{@link #poll()}, {@link #isBusy()} and {@link #cancel()} are optional:
 * the defaults model an implementation that finishes in the start call. An
 * asynchronous implementation must override {@link #poll()} and should
 * override {@link #cancel()} so an executor timeout or stale route can stop
 * the session.
 */
public interface NavBlockOps {

    /**
     * Requests that one block be broken.
     *
     * @param x block X
     * @param y block Y
     * @param z block Z
     * @return an {@link OpResult}; must not be {@code null}
     */
    OpResult breakBlock(int x, int y, int z);

    /**
     * Requests that one support block be placed at the given placement cell.
     *
     * @param x placement-cell X (support below the route destination)
     * @param y placement-cell Y (support below the route destination)
     * @param z placement-cell Z (support below the route destination)
     * @return an {@link OpResult}; must not be {@code null}
     */
    OpResult placeBlock(int x, int y, int z);

    /**
     * Requests that the closed wooden door whose lower cell is given be opened.
     *
     * <p>The default refuses the operation, so a door edge cannot be executed
     * unless an adapter explicitly implements it. The B4a live adapter
     * ({@code MinecraftNavBlockOps.openDoor}) sends the ordinary door
     * interaction and reports {@code DONE} only after the open state is visible
     * through the live {@link NavWorld}; it never breaks the door. Opening an
     * already-open door may report {@code DONE} as a no-op.
     *
     * @param x lower door cell X
     * @param y lower door cell Y
     * @param z lower door cell Z
     * @return an {@link OpResult}; must not be {@code null}
     */
    default OpResult openDoor(int x, int y, int z) {
        return OpResult.rejected("door_open_unsupported");
    }

    /**
     * Advances an in-flight operation and returns its current result.
     *
     * <p>Only called while the executor is waiting for an asynchronous
     * operation. The default keeps the operation pending; a synchronous
     * implementation never needs to override it. A {@code DONE} result must
     * mean the live world already reflects the change.
     *
     * @return an {@link OpResult}; must not be {@code null}
     */
    default OpResult poll() {
        return OpResult.accepted("pending");
    }

    /**
     * True when this adapter already has an operation in flight.
     *
     * <p>The executor never starts a second operation while this is true: it
     * waits (pausing route movement) until the adapter is free or its own tick
     * budget expires. The default is {@code false}.
     */
    default boolean isBusy() {
        return false;
    }

    /**
     * Best-effort cancellation of the current operation.
     *
     * <p>Called by the executor on timeout, explicit cancel and a stale route.
     * Must not throw; the executor also guards this call. The default is a
     * no-op.
     */
    default void cancel() {}
}
