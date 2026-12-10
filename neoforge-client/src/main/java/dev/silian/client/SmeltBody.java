package dev.silian.client;

/** Client-thread smelt operations used by the smelt state machine. */
interface SmeltBody {
    /** Null when the smelt may continue; see {@link CraftBody#cancellationReason}. */
    String cancellationReason(boolean expectScreen);

    /** Null when safe, otherwise low_health/hurt/monster_nearby/dangerous/disconnected. */
    String hazardReason();

    boolean playerReady();

    void clearInput();

    boolean furnaceMenuOpen();

    void closeFurnaceMenu();

    // ---- furnace discovery/opening ----

    /**
     * Nearest already placed furnace within interaction distance, or null.
     * Read-only: the controller never places a furnace block.
     */
    StationPlacement findExistingStation(String blockItemId) throws ClientException;

    boolean aimStation(StationPlacement placement) throws ClientException;

    void openStation(StationPlacement placement) throws ClientException;

    // ---- furnace menu ----

    int inputSlot();

    int fuelSlot();

    int resultSlot();

    int slotCount(int slot);

    boolean resultPresent();

    boolean slotItemMatches(int slot, String itemId);

    /** True when the level's smelting recipe manager accepts this item. */
    boolean smeltable(String itemId) throws ClientException;

    /** True when the item can burn as furnace fuel. */
    boolean fuel(String itemId) throws ClientException;

    /**
     * Shift-clicks one matching player-inventory stack into the ingredient
     * slot. Returns the number of moved items, 0 when vanilla rejected it and
     * -1 when no matching stack exists in the player inventory.
     */
    int insertInput(String itemId) throws ClientException;

    /** Same contract as {@link #insertInput} but for the fuel slot. */
    int insertFuel(String itemId) throws ClientException;

    /** Shift-clicks the result slot; returns the number of collected items. */
    int collectResult() throws ClientException;

    float litProgress();

    float burnProgress();

    boolean lit();

    int freeSlots();
}
