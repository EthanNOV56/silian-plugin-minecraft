package dev.silian.client;

import java.util.Set;
import net.minecraft.world.inventory.ClickType;

/**
 * Client-thread seam for the L2 generic container window primitive. It only
 * opens an already placed container block, reads menu slots and sends normal
 * container clicks; it never places blocks, moves the player or decides what
 * to transfer.
 */
interface ContainerBody {
    /**
     * Null when the window may continue, otherwise disconnected/paused/dead/
     * spectator/screen_open/screen_closed. {@code expectScreen} is true while
     * the controller owns an open container; a missing screen is then reported
     * as {@code screen_closed} instead of being treated as success.
     */
    String cancellationReason(boolean expectScreen);

    NavPlayerState playerState() throws ClientException;

    boolean playerReady();

    boolean containerMenuOpen();

    ContainerSnapshot snapshot() throws ClientException;

    void closeContainer();

    /** Nearest loaded supported container block, optionally filtered by block id. */
    ContainerTarget findContainer(String blockId) throws ClientException;

    /** The supported container block at exact coordinates, or null. */
    ContainerTarget containerAt(int x, int y, int z, String blockId) throws ClientException;

    boolean aimContainer(ContainerTarget target) throws ClientException;

    void openContainer(ContainerTarget target) throws ClientException;

    void clickSlot(int menuSlot, int button, ClickType type) throws ClientException;

    boolean cursorEmpty() throws ClientException;

    /**
     * Menu slots that accept {@code itemId} right now (vanilla
     * {@code Slot#mayPlace}); result slots and incompatible furnace slots are
     * excluded by the real body.
     */
    Set<Integer> placeableSlots(String itemId) throws ClientException;
}
