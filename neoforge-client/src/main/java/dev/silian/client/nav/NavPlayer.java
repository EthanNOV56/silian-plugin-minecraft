package dev.silian.client.nav;

/**
 * Read-only player snapshot consumed by {@link NavPathFollower}.
 *
 * <p>Implementations must not perform world mutation or follow-up actions: the
 * follower only reads these facts for one tick. The live adapter is responsible
 * for projecting {@link NavInput} into Minecraft movement input, applying the
 * jump/sprint keys, and stopping the player. The navigation core deliberately
 * has no Minecraft or NeoForge dependency.
 */
public interface NavPlayer {

    /** Player foot X in world coordinates. */
    double x();

    /** Player foot Y in world coordinates. */
    double y();

    /** Player foot Z in world coordinates. */
    double z();

    /** True when the player is standing on a support below. */
    boolean onGround();

    /** True when the player's feet are inside water. */
    boolean inWater();

    /** True when the player's feet are inside lava. */
    boolean inLava();

    /**
     * True when the player's body is on a ladder/vine and can climb without
     * standing on a solid support.
     *
     * <p>This is an additive B2b fact with a safe default of {@code false}.
     * The live client adapter must map it to the real climbable state before
     * ladder paths can be followed; the core never reads the world itself.
     */
    default boolean onClimbable() {
        return false;
    }

    /**
     * True when the player is currently sprinting.
     *
     * <p>This is an informational snapshot; {@link NavPathFollower} does not use
     * it to decide intent. The follower emits the desired sprint key itself so
     * the adapter does not have to infer intent from the current state.
     */
    boolean sprinting();

    /** True when the player is dead. */
    boolean dead();

    /** True when a screen/container is open and normal movement input is blocked. */
    boolean screenOpen();
}
