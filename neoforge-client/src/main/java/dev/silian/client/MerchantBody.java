package dev.silian.client;

import net.minecraft.world.inventory.ClickType;

/**
 * Client-thread seam for the L2 merchant primitive. Menu/slot/click mechanics
 * reuse the E1 {@link ContainerBody} through {@link MinecraftContainerBody};
 * this seam only adds the villager-specific pieces mineflayer models in
 * {@code villager.js}: bounded entity lookup, entity interaction, merchant
 * offers and trade selection.
 */
interface MerchantBody {
    /**
     * Null when the merchant window may continue, otherwise
     * disconnected/paused/dead/spectator/screen_open/screen_closed. A missing
     * screen is only treated as {@code screen_closed} when {@code expectScreen}
     * is true.
     */
    String cancellationReason(boolean expectScreen);

    NavPlayerState playerState() throws ClientException;

    boolean playerReady();

    boolean merchantMenuOpen();

    boolean containerMenuOpen();

    ContainerSnapshot snapshot() throws ClientException;

    /** Parsed merchant menu facts; requires an open merchant menu. */
    MerchantSnapshot merchant() throws ClientException;

    void closeContainer();

    /**
     * Resolve one tradeable villager/wandering trader. A null {@code entityId}
     * scans only inside the bounded {@code radius}; a given id is still checked
     * against the same radius and interaction reach.
     */
    MerchantTarget findMerchant(Integer entityId, double radius) throws ClientException;

    boolean aimMerchant(MerchantTarget target);

    void interactMerchant(MerchantTarget target) throws ClientException;

    /** Vanilla select-trade: local hint/move prediction plus one packet. */
    void selectTrade(int index) throws ClientException;

    void clickSlot(int menuSlot, int button, ClickType type) throws ClientException;

    boolean cursorEmpty() throws ClientException;
}
