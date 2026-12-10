package dev.silian.client;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * B4b read-only placement inventory facts carried by an immutable navigation
 * snapshot.
 *
 * <p>Only the nine hotbar slots and the offhand are kept. That is exactly the
 * item set the existing place primitive can use without moving items between
 * slots; the main inventory is deliberately not copied because a nav placement
 * must fail closed as {@code item_unavailable} when the only stack is in the
 * main inventory. Slot indexes 0..8 and the offhand slot come from the E1
 * {@link InventorySnapshot} read; no menu-slot geometry, hotbar-to-menu mapping
 * or swapping rule is duplicated here.
 *
 * <p>{@link #throwawayCandidates()} keeps selected-slot-first order and applies
 * the same {@link PlacementRules#isGenericThrowaway} id denylist as the live
 * adapter. Counts are read-only facts: the planner needs to know that a usable
 * stack exists; the live adapter re-reads the real stack before every click.
 */
record NavPlaceInventory(int selectedSlot, List<Item> hotbar, Item offhand) {

    /** The vanilla hotbar width used by the E1 snapshot. */
    static final int HOTBAR_SIZE = 9;

    /** One hotbar/offhand stack. {@code id} is null only for an empty slot. */
    record Item(String id, int count, boolean blockItem) {
        Item {
            if (id != null && count < 0) {
                throw new IllegalArgumentException("count must be non-negative");
            }
        }

        static Item emptyItem() {
            return new Item(null, 0, false);
        }

        boolean isEmpty() {
            return id == null || count <= 0;
        }
    }

    NavPlaceInventory {
        Objects.requireNonNull(hotbar, "hotbar");
        if (hotbar.size() != HOTBAR_SIZE) {
            throw new IllegalArgumentException("hotbar must contain exactly nine slots");
        }
        hotbar = List.copyOf(hotbar);
        if (offhand == null) {
            offhand = Item.emptyItem();
        }
    }

    static NavPlaceInventory empty() {
        List<Item> hotbar = new ArrayList<>(HOTBAR_SIZE);
        for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
            hotbar.add(Item.emptyItem());
        }
        return new NavPlaceInventory(-1, hotbar, Item.emptyItem());
    }

    /**
     * Reads the E1 player-inventory facts into the bounded hotbar/offhand shape.
     *
     * @param snapshot the authoritative E1 inventory snapshot
     * @param isBlockItem predicate resolving a namespace:path item id to a
     *     vanilla {@code BlockItem}; the live caller uses the item registry
     */
    static NavPlaceInventory from(
            InventorySnapshot snapshot, Predicate<String> isBlockItem) {
        if (snapshot == null) {
            return empty();
        }
        List<Item> hotbar = new ArrayList<>(HOTBAR_SIZE);
        for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
            hotbar.add(item(snapshot.slot(slot), isBlockItem));
        }
        return new NavPlaceInventory(
                snapshot.selectedSlot(), hotbar, item(snapshot.slot(40), isBlockItem));
    }

    private static Item item(InventorySlot slot, Predicate<String> isBlockItem) {
        if (slot == null || slot.isEmpty()) {
            return Item.emptyItem();
        }
        boolean block;
        try {
            block = isBlockItem != null && isBlockItem.test(slot.id());
        } catch (RuntimeException ignored) {
            block = false;
        }
        return new Item(slot.id(), slot.count(), block);
    }

    /** Hotbar stack at {@code 0..8}; never null. */
    Item hotbarItem(int slot) {
        if (slot < 0 || slot >= HOTBAR_SIZE) {
            return Item.emptyItem();
        }
        return hotbar.get(slot);
    }

    /** True when any hotbar/offhand stack is a block item. */
    boolean hasAnyBlockItem() {
        for (Item item : hotbar) {
            if (item.blockItem() && !item.isEmpty()) {
                return true;
            }
        }
        return offhand.blockItem() && !offhand.isEmpty();
    }

    /** True when a generic throwaway block is available without moving items. */
    boolean hasThrowawayBlock() {
        return !throwawayCandidates().isEmpty();
    }

    /**
     * Ordered, de-duplicated throwaway block ids: selected slot first, then the
     * other hotbar slots, then the offhand. Main-inventory stacks are absent by
     * construction.
     */
    List<String> throwawayCandidates() {
        Set<String> ids = new LinkedHashSet<>();
        addThrowaway(ids, hotbarItem(selectedSlot));
        for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
            addThrowaway(ids, hotbar.get(slot));
        }
        addThrowaway(ids, offhand);
        return List.copyOf(ids);
    }

    private static void addThrowaway(Set<String> ids, Item item) {
        if (item == null || item.isEmpty() || !item.blockItem()) {
            return;
        }
        if (PlacementRules.isGenericThrowaway(item.id())) {
            ids.add(item.id());
        }
    }

    /** Total count of one item id across the hotbar and offhand. */
    int countOf(String id) {
        if (id == null) {
            return 0;
        }
        int total = 0;
        for (Item item : hotbar) {
            if (id.equals(item.id())) {
                total += Math.max(0, item.count());
            }
        }
        if (id.equals(offhand.id())) {
            total += Math.max(0, offhand.count());
        }
        return total;
    }

    /** True when every hotbar and offhand slot is empty (tools still count as items). */
    boolean isEffectivelyEmpty() {
        for (Item item : hotbar) {
            if (!item.isEmpty()) {
                return false;
            }
        }
        return offhand.isEmpty();
    }
}
