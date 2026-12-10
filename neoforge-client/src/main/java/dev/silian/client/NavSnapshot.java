package dev.silian.client;

import java.util.Objects;

/**
 * One immutable navigation snapshot captured on the client thread.
 *
 * <p>M4b1a carries the extra bounded facts needed by the block-operation hooks:
 * the home anchor, the captured collidable entity AABBs and whether the
 * inventory holds at least one placeable block. B4b adds
 * {@link NavPlaceInventory}, a read-only hotbar/offhand view built from the E1
 * {@link InventorySnapshot}: concrete block ids, counts and the selected slot,
 * with no menu-slot geometry and no main-inventory stack. These facts are only
 * sampled when the caller asks for them through
 * {@code NavBody.captureSnapshot(maxDistance, true)}; ordinary scene/combat
 * captures keep the old cheap snapshot. The two-argument constructor keeps
 * older tests and fake bodies working; it defaults to "no home anchor, no
 * entities, no placeable block", which makes every new fact fail closed.
 *
 * <p>{@code hasPlaceableBlock} stays the coarse pre-B4b hint: any
 * {@code BlockItem} anywhere in the inventory (including beds/doors and
 * non-hotbar slots). {@link #placeInventory()} is the authoritative
 * hotbar/offhand fact; when it is non-empty the adapter uses its concrete
 * throwaway candidates and only falls back to the coarse boolean for legacy
 * snapshots that carry no inventory detail at all.
 */
record NavSnapshot(
        NavWorldSnapshot world,
        NavPlayerState player,
        NavHomeAnchor home,
        NavEntityBoxes entities,
        boolean hasPlaceableBlock,
        NavPlaceInventory placeInventory) {

    NavSnapshot {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(home, "home");
        Objects.requireNonNull(entities, "entities");
        if (placeInventory == null) {
            placeInventory = NavPlaceInventory.empty();
        }
    }

    /** Legacy/fake snapshot with all M4b1a extras at their fail-closed defaults. */
    NavSnapshot(NavWorldSnapshot world, NavPlayerState player) {
        this(world, player, NavHomeAnchor.none(), NavEntityBoxes.empty(), false);
    }

    /** Snapshot with a home anchor but no entity/inventory facts. */
    NavSnapshot(NavWorldSnapshot world, NavPlayerState player, NavHomeAnchor home) {
        this(world, player, home, NavEntityBoxes.empty(), false);
    }

    /** Pre-B4b five-fact snapshot without the hotbar/offhand detail. */
    NavSnapshot(
            NavWorldSnapshot world,
            NavPlayerState player,
            NavHomeAnchor home,
            NavEntityBoxes entities,
            boolean hasPlaceableBlock) {
        this(world, player, home, entities, hasPlaceableBlock, NavPlaceInventory.empty());
    }
}
