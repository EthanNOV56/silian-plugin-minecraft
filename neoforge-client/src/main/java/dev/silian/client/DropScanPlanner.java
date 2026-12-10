package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure L2 annotation of the bounded nearby-drop list behind {@code views.drops}.
 *
 * <p>The Minecraft body already filtered and selected the nearest
 * {@link StatusQuery#MAX_DROPS} items; this planner adds only read-only facts:
 * the stand from the existing pickup planner, the player-to-drop distance and,
 * when {@code check_return} is set, whether the stand has a bounded return path
 * from the current player foot. The return BFS runs once for the whole list on
 * the unchanged snapshot (no virtual block removal) and a truncated search is a
 * conservative {@code returnable=false}. An item with no stand keeps its
 * measured coordinates, {@code stand=null} and {@code returnable=false}; no
 * foot coordinate is fabricated.
 *
 * <p>Output order is distance ascending, then x/y/z/id, so L1 can consume the
 * list as-is. This class never writes the world, input, inventory or
 * navigation.
 */
final class DropScanPlanner {
    private DropScanPlanner() {}

    /** Raw read-only fact for one dropped item; UUID/owner/NBT never enter here. */
    record Drop(String id, int count, double x, double y, double z) {}

    static List<DropsView.Item> annotate(
            NavWorldSnapshot world,
            NavPlayerState player,
            List<Drop> drops,
            double pickupRadius,
            boolean checkReturn) {
        if (world == null || player == null || drops == null || drops.isEmpty()) {
            return List.of();
        }
        ReachReturnPath.Result returnPath = checkReturn ? ReachReturnPath.search(world, player) : null;
        List<ScoredItem> scored = new ArrayList<>(drops.size());
        for (Drop drop : drops) {
            List<NavPoint> stands = GatherPickupPlanner.bestStands(
                    world, player, drop.x(), drop.y(), drop.z(), pickupRadius, 1, true);
            NavPoint stand = stands.isEmpty() ? null : stands.get(0);
            double exactDistance = distance(player, drop);
            Boolean returnable = null;
            if (checkReturn) {
                returnable = stand != null
                        && returnPath != null
                        && returnPath.reachable(stand);
            }
            scored.add(new ScoredItem(
                    new DropsView.Item(
                            drop.id(),
                            drop.count(),
                            drop.x(),
                            drop.y(),
                            drop.z(),
                            stand,
                            round(exactDistance),
                            returnable),
                    exactDistance));
        }
        scored.sort(Comparator.comparingDouble(ScoredItem::exactDistance)
                .thenComparingDouble(item -> item.item().x())
                .thenComparingDouble(item -> item.item().y())
                .thenComparingDouble(item -> item.item().z())
                .thenComparing(item -> item.item().id()));
        List<DropsView.Item> items = new ArrayList<>(scored.size());
        for (ScoredItem item : scored) {
            items.add(item.item());
        }
        return List.copyOf(items);
    }

    private static double distance(NavPlayerState player, Drop drop) {
        double dx = drop.x() - player.x();
        double dy = drop.y() - player.y();
        double dz = drop.z() - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record ScoredItem(DropsView.Item item, double exactDistance) {}
}
