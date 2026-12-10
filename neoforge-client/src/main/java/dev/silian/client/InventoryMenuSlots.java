package dev.silian.client;

/**
 * Single authoritative player-slot to {@code InventoryMenu} slot mapping.
 *
 * <p>The E1 inventory primitives and the C2 combat inventory plans must never
 * each re-derive this geometry: a wrong armour/offhand menu slot silently
 * swaps the wrong item. The vanilla {@code InventoryMenu} layout is fixed:
 *
 * <ul>
 *   <li>menu 0 crafting result, 1..4 crafting grid, 5..8 armour
 *       (head, chest, legs, feet), 9..35 main inventory, 36..44 hotbar,
 *       45 offhand.</li>
 *   <li>player inventory index 0..8 hotbar, 9..35 main, 36..39 armour
 *       (feet..head), 40 offhand.</li>
 * </ul>
 *
 * <p>Therefore armour index {@code 36 + i} (feet first) maps to
 * {@code 44 - (36 + i)} (feet at 8, head at 5). This is pure integer mapping;
 * it never reads the world and never sends a click by itself.
 */
final class InventoryMenuSlots {
    static final int MENU_MAIN_START = 9;
    static final int MENU_MAIN_END = 35;
    static final int MENU_HOTBAR_START = 36;
    static final int MENU_HOTBAR_END = 44;
    static final int MENU_ARMOR_START = 5;
    static final int MENU_ARMOR_END = 8;
    static final int MENU_OFFHAND = 45;

    static final int PLAYER_HOTBAR_START = 0;
    static final int PLAYER_HOTBAR_END = 8;
    static final int PLAYER_MAIN_START = 9;
    static final int PLAYER_MAIN_END = 35;
    static final int PLAYER_ARMOR_START = 36;
    static final int PLAYER_ARMOR_END = 39;
    static final int PLAYER_OFFHAND = 40;

    private InventoryMenuSlots() {}

    /** Maps any player inventory index 0..40 to its {@code InventoryMenu} slot. */
    static int menuSlot(int playerSlot) {
        if (playerSlot >= PLAYER_HOTBAR_START && playerSlot <= PLAYER_HOTBAR_END) {
            return MENU_HOTBAR_START + playerSlot;
        }
        if (playerSlot >= PLAYER_MAIN_START && playerSlot <= PLAYER_MAIN_END) {
            return playerSlot;
        }
        if (playerSlot >= PLAYER_ARMOR_START && playerSlot <= PLAYER_ARMOR_END) {
            // Feet (36) -> 8, head (39) -> 5; vanilla InventoryMenu order.
            return MENU_ARMOR_END - (playerSlot - PLAYER_ARMOR_START);
        }
        if (playerSlot == PLAYER_OFFHAND) {
            return MENU_OFFHAND;
        }
        throw new IllegalArgumentException("player slot out of range: " + playerSlot);
    }

    /** Hotbar/main only; armour and offhand are not movable through E1 moves. */
    static int hotbarOrMainMenuSlot(int playerSlot) {
        if ((playerSlot >= PLAYER_HOTBAR_START && playerSlot <= PLAYER_HOTBAR_END)
                || (playerSlot >= PLAYER_MAIN_START && playerSlot <= PLAYER_MAIN_END)) {
            return menuSlot(playerSlot);
        }
        throw new IllegalArgumentException("player slot is not hotbar/main: " + playerSlot);
    }

    static boolean isArmorSlot(int playerSlot) {
        return playerSlot >= PLAYER_ARMOR_START && playerSlot <= PLAYER_ARMOR_END;
    }

    static boolean isHotbarSlot(int playerSlot) {
        return playerSlot >= PLAYER_HOTBAR_START && playerSlot <= PLAYER_HOTBAR_END;
    }
}
