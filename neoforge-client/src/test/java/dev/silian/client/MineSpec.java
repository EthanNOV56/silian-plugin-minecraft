package dev.silian.client;

/** One bounded mine request. maxItems is a safety cap, not a guarantee. */
record MineSpec(MineTargetKind kind, int maxItems, int maxDistance) {
    static final int MAX_ITEMS_CAP = 64;
    static final int MIN_DISTANCE = 4;
    static final int MAX_DISTANCE = 24;
}
