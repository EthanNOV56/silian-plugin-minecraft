package dev.silian.client;

/** One normal container click used by manual crafting placement. */
record CraftClick(int slot, int button, boolean quickMove) {
    static CraftClick pickup(int slot) {
        return new CraftClick(slot, 0, false);
    }

    static CraftClick rightClick(int slot) {
        return new CraftClick(slot, 1, false);
    }

    static CraftClick quickMove(int slot) {
        return new CraftClick(slot, 0, true);
    }
}
