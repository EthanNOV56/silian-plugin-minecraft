package dev.silian.client;

import net.minecraft.world.inventory.ClickType;

/**
 * Client-thread inventory actions used by the move/drop controller. Slots use
 * the player inventory index convention: 0-8 hotbar, 9-35 main inventory.
 * Armor (36-39) and offhand (40) are intentionally outside this MVP.
 */
interface InventoryActionBody {
    InventorySnapshot snapshot() throws ClientException;

    /** Sends one normal InventoryMenu click for an inventory-index slot. */
    void clickInventorySlot(int inventorySlot, int button, ClickType type) throws ClientException;

    int maxStackSize(int inventorySlot) throws ClientException;

    boolean cursorEmpty() throws ClientException;
}
