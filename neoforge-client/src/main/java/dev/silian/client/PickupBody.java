package dev.silian.client;

import java.util.List;
import java.util.UUID;

/**
 * Minimal client-thread seam for the L2 nearby-drop pickup primitive. It only
 * reads the real player, nearby item entities and (for {@code walk=true}) the
 * existing navigation/stand planners; the pickup itself is vanilla
 * auto-pickup. There is no click or inventory-mutation method here, so this
 * primitive cannot move items between slots.
 *
 * <p>The walk methods are additive defaults: a fake/legacy body that does not
 * implement them keeps the historical scan-only behavior (navigation attempts
 * simply fail and the controller reports the partial result).
 */
interface PickupBody {
    NavPlayerState playerState() throws ClientException;

    /** Null when pickup may continue, otherwise a cancellation code such as screen_open. */
    String cancellationReason();

    /** Null when safe, otherwise low_health/hurt/monster_nearby/dangerous/disconnected. */
    String hazardReason();

    /**
     * Item entities within {@code radius} of the player matching {@code filter}
     * (a namespace:path item id; {@code null} matches every dropped item).
     */
    List<UUID> scanDropsNear(String filter, double radius) throws ClientException;

    boolean dropExists(UUID uuid);

    /** Whether vanilla's inflated player box intersects the item box. */
    boolean dropInPickupRange(UUID uuid);

    /** Item id of a tracked drop, or null when the entity is gone/unreadable. */
    default String dropItemId(UUID uuid) {
        return null;
    }

    /** Whether at least one empty/mergeable slot can accept the item id. */
    default boolean canAcceptItem(String itemId) {
        return true;
    }

    /** Number of empty main/hotbar slots, or -1 when the body cannot tell. */
    default int freeInventorySlots() {
        return -1;
    }

    /** Bounded safe stands from which the drop can be picked up (nearest first). */
    default List<NavPoint> safeStandsNearDrop(UUID uuid, double pickupRadius, int limit)
            throws ClientException {
        return List.of();
    }

    /** Starts exact point navigation; null/exception means the stand is unusable. */
    default NavigationStatus navigatePointExact(NavPoint point) throws ClientException {
        return null;
    }

    default NavigationStatus navigationStatus() {
        return null;
    }

    default void stopNavigation() {}
}
