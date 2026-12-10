package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure pickup-candidate fact builder shared by the client body and tests.
 * Reach, stand and capacity facts arrive as inputs; this class only orders,
 * truncates and derives the stable reason token, never moves the player or
 * mutates the inventory.
 */
final class PickupCandidatesPlanner {
    static final String REASON_IN_RANGE = "in_pickup_range";
    static final String REASON_WALKABLE = "walkable";
    static final String REASON_NO_STAND = "no_stand";
    static final String REASON_INVENTORY_FULL = "inventory_full";

    private PickupCandidatesPlanner() {}

    /** One drop fact already resolved on the client thread. */
    record Fact(
            String id,
            int count,
            double x,
            double y,
            double z,
            double distance,
            boolean inPickupRange,
            boolean canAccept,
            NavPoint stand) {}

    static PickupCandidatesView build(
            double radius,
            List<String> filter,
            List<Fact> facts,
            int freeSlots,
            boolean inventoryFull,
            int limit,
            boolean bodyTruncated) {
        if (facts == null || facts.isEmpty() || limit <= 0) {
            return PickupCandidatesView.empty(radius, filter, freeSlots, inventoryFull, bodyTruncated);
        }
        List<Fact> sorted = new ArrayList<>(facts);
        sorted.sort(Comparator
                .comparingDouble(Fact::distance)
                .thenComparingDouble(Fact::x)
                .thenComparingDouble(Fact::y)
                .thenComparingDouble(Fact::z)
                .thenComparing(fact -> fact.id() == null ? "" : fact.id()));
        boolean truncated = bodyTruncated || sorted.size() > limit;
        List<PickupCandidatesView.Item> items = new ArrayList<>(Math.min(limit, sorted.size()));
        for (Fact fact : sorted) {
            if (items.size() >= limit) {
                break;
            }
            String reason;
            if (!fact.canAccept()) {
                reason = REASON_INVENTORY_FULL;
            } else if (fact.stand() == null) {
                reason = REASON_NO_STAND;
            } else if (fact.inPickupRange()) {
                reason = REASON_IN_RANGE;
            } else {
                reason = REASON_WALKABLE;
            }
            boolean canPickup = fact.canAccept() && (fact.inPickupRange() || fact.stand() != null);
            items.add(new PickupCandidatesView.Item(
                    fact.id(),
                    fact.count(),
                    fact.x(),
                    fact.y(),
                    fact.z(),
                    fact.distance(),
                    fact.inPickupRange(),
                    canPickup,
                    fact.stand(),
                    fact.canAccept(),
                    reason));
        }
        return new PickupCandidatesView(radius, filter, items, freeSlots, inventoryFull, truncated);
    }
}
