package dev.silian.client;

/**
 * Client-thread seam for the E7 elytra facts. The live implementation is
 * {@link MinecraftElytraBody}; tests use a pure fake.
 *
 * <p>The split is deliberate: {@link #motion()} and {@link #hazards()} are
 * cheap per-tick reads, {@link #equipment()} reads the E1 inventory snapshot,
 * and {@link #landingScan} is the only bounded block scan. The controller
 * never asks for the expensive scan more than once per primitive start/view.
 * No live {@code LocalPlayer}, entity or item stack crosses this interface.
 */
interface ElytraBody {
    /**
     * Null when the primitive may run, otherwise the stable blocking reason
     * {@code disconnected}, {@code screen_open}, {@code paused}, {@code dead}
     * or {@code spectator}.
     */
    String cancellationReason();

    boolean playerReady();

    /**
     * Chest/elytra/firework facts from one E1 inventory snapshot. Throws the
     * E1 {@code player_not_ready} exception when the client has no player.
     */
    ElytraEquipment equipment() throws ClientException;

    /** Cheap per-tick player motion facts; never scans blocks or entities. */
    ElytraMotion motion();

    /** Cheap player-local danger facts including the bounded feet/headroom scan. */
    ElytraHazards hazards();

    /** Bounded landing-candidate scan inside the requested options box. */
    ElytraLandingScan landingScan(ElytraScanOptions options);

    /**
     * Send the vanilla right-click use of the firework rocket in the main
     * hand (or offhand when {@code offhand} is true). The server decides
     * whether the boost is legal/spawned; the controller confirms it on later
     * ticks instead of assuming success.
     */
    void useFirework(boolean offhand) throws ClientException;
}
