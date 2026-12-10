package dev.silian.client;

import java.util.List;

/** Client-thread craft operations used by the craft state machine. */
interface CraftBody {
    /**
     * Null when the craft may continue. {@code expectScreen} is true while the
     * controller's own CraftingScreen is expected; a missing screen is then
     * reported as screen_closed rather than treated as success.
     */
    String cancellationReason(boolean expectScreen);

    /** True while the player's open menu is a CraftingMenu. */
    boolean craftingMenuOpen();

    /** True while the player inventory menu (2x2 grid, containerId 0) is active. */
    boolean inventoryMenuOpen();

    /** Closes the crafting table screen; safe when no container is open. */
    void closeCraftingMenu();

    CraftPlanner.Selection resolve(String item, int count, String station) throws ClientException;

    // ---- station discovery/opening ----

    /**
     * Nearest already placed station block within interaction distance, or
     * null. Read-only: the controller never places a station block.
     */
    StationPlacement findExistingStation(String blockItemId) throws ClientException;

    boolean aimStation(StationPlacement placement) throws ClientException;

    void openStation(StationPlacement placement) throws ClientException;

    // ---- crafting menu ----

    int menuWidth();

    int menuHeight();

    /** Menu slot ids of the crafting grid (result slot excluded). */
    List<Integer> gridSlots();

    int resultSlot();

    boolean gridEmpty();

    /** First non-empty grid menu slot, or -1. */
    int firstFilledGridSlot();

    boolean resultPresent();

    /** True when the menu's carried (mouse cursor) stack is empty. */
    boolean cursorEmpty();

    /**
     * Menu slot id of an empty player-inventory slot, or -1. Used to put a
     * carried stack back before a craft starts or after it fails, so a stale
     * cursor can never leak into the next craft operation.
     */
    int emptyInventorySlot();

    /** Counts matching items in the player inventory (main + offhand). */
    int countItem(String itemId) throws ClientException;

    /**
     * Human-readable missing ingredients for the fixed manual recipe of
     * {@code resultId}, or null when the recipe is not a manual recipe or all
     * of its ingredient kinds are present.
     */
    String missingIngredients(String resultId);

    boolean inventoryFull();

    /**
     * Places a recipe into the crafting grid. {@code placeAll} must be false
     * for RPC-driven crafting so one result stack is produced per placement;
     * the controller replays this until the requested count is reached.
     */
    void placeRecipe(Object handle, boolean placeAll) throws ClientException;

    void moveResult() throws ClientException;

    /**
     * Builds the one-click-per-step manual pattern. {@code handle} is the
     * resolved recipe holder; it may be null for tests where only the fixed
     * pattern shape matters.
     */
    List<CraftClick> planManualPlacement(
            String resultId, Object handle, int width, int height, List<Integer> gridSlots)
            throws ClientException;

    void clickMenuSlot(int slot, int button, boolean quickMove) throws ClientException;
}
