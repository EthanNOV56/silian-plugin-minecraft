package dev.silian.client;

/**
 * Client-thread seam for the E6 vehicle primitive. The real implementation is
 * {@link MinecraftVehicleBody}; tests use a pure fake.
 *
 * <p>This seam intentionally mirrors vanilla/mineflayer interaction instead of
 * inventing a vehicle protocol: mounting is a normal use-entity interaction
 * ({@code bot.mount} / right-click), dismounting is the vanilla sneak input
 * that makes the server's {@code Player.rideTick} call {@code stopRiding},
 * and steering writes the same {@code Input} fields the vanilla client uses
 * for a riding player. Facts are bounded and immutable; no live entity crosses
 * this interface.
 */
interface VehicleBody {
    /**
     * Null when the primitive may run, otherwise the stable blocking reason
     * {@code disconnected}, {@code screen_open}, {@code paused}, {@code dead}
     * or {@code spectator}.
     */
    String cancellationReason();

    boolean playerReady();

    /** True when the local player currently rides any entity. */
    boolean mounted();

    /** Immutable fact for the entity the player rides, or null. */
    VehicleFact currentVehicle();

    /**
     * Fact for the entity id when it is loaded and within {@code radius} blocks
     * of the player, or null. Unsupported entities are returned as facts with
     * {@code supported=false} so the controller can fail with
     * {@code not_rideable} instead of a vague missing target.
     */
    VehicleFact target(int entityId, double radius);

    /** Bounded nearby supported-vehicle scan, sorted by player distance. */
    VehicleScan scan(double radius, int maxCandidates);

    /**
     * Send the vanilla use-entity interaction for the target (mineflayer's
     * {@code bot.mount}). The server attaches the player asynchronously; the
     * controller waits for the passenger fact on client ticks.
     */
    void mount(VehicleFact target) throws ClientException;

    /**
     * Release steering input after a control window expires. Movement keys are
     * cleared but {@code input.jumping} is deliberately left untouched: the
     * vanilla horse jump is a press/release edge detected from the previous
     * tick's jump flag, so letting the next normal input tick clear it is what
     * actually performs the charge-release jump.
     */
    void releaseControls();

    /** Clear any input field this primitive wrote (control latch or sneak). */
    void clearInput();
}
