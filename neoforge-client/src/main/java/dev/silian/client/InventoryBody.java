package dev.silian.client;

/** Client-thread inventory operations used by the inventory/equip seam. */
interface InventoryBody {
    InventorySnapshot snapshot() throws ClientException;

    /** Sends one normal PICKUP container click for the InventoryMenu slot id. */
    void clickSlot(int containerSlot) throws ClientException;

    /** Selects a hotbar slot and sends ServerboundSetCarriedItemPacket. */
    void selectHotbar(int slot) throws ClientException;

    /**
     * Whether the player inventory menu carries no item on the cursor. The
     * live body implements this through the real inventory menu; the default
     * keeps legacy fakes source compatible without claiming cursor state.
     */
    default boolean cursorEmpty() throws ClientException {
        return true;
    }
}
