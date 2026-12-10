package dev.silian.client.nav;

/**
 * Supplies the latest read-only world view for block-operation execution.
 *
 * <p>The provider is called by {@link NavBlockExecutor} before every operation
 * and again after every completed operation. It must return the <em>current</em>
 * world, not the immutable A* planning snapshot: the whole point of the M4b
 * executor is to revalidate the remaining route after each applied block
 * change. The live `LiveNavWorldProvider` captures a fresh bounded snapshot or
 * reads a thread-safe live view on the client thread; a test implementation
 * returns a mutable fake world.
 *
 * <p>The returned {@link NavWorld} is read-only from the executor's point of
 * view; the executor never calls a mutator. It may be replaced between calls
 * (a new snapshot per tick) or mutated in place by the fake.
 */
@FunctionalInterface
public interface NavWorldProvider {

    /**
     * Returns the current world view.
     *
     * @return the current {@link NavWorld}; {@code null} is treated as
     *     {@code world_unavailable} by the executor and never dereferenced
     */
    NavWorld world();
}
