package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * Pure selection/classification step of {@code views.stations}. Minecraft-side
 * scanning lives in {@link MinecraftStationBody}; this class only consumes
 * already-measured facts, so the frozen distance/blocked-reason contract can be
 * tested without a client.
 *
 * <p>The scan reuses {@link MinecraftStationBody#NEARBY_RADIUS} for
 * {@code in_range} and the existing line-of-sight check. Selection is stable:
 * distance first, then type/x/y/z; at most {@value #MAX_STATIONS} entries and
 * {@code truncated=true} when more matched.
 */
final class StationViewPlanner {
    static final int MAX_STATIONS = 16;

    private static final Comparator<Fact> FACT_ORDER =
            Comparator.comparingDouble(Fact::distance)
                    .thenComparing(Fact::type)
                    .thenComparingInt(Fact::x)
                    .thenComparingInt(Fact::y)
                    .thenComparingInt(Fact::z);

    private StationViewPlanner() {}

    /**
     * Raw fact measured on the client thread. {@code loaded} is retained so the
     * frozen {@code unloaded} priority remains representable when a caller can
     * no longer read the chunk; the current scanner cannot discover a block in
     * an unloaded chunk, so it emits only loaded matches.
     */
    record Fact(
            String type,
            int x,
            int y,
            int z,
            double distance,
            boolean loaded,
            boolean hasLos,
            NavPoint stand,
            Direction face,
            Boolean returnable) {
        Fact withStand(NavPoint stand, Direction face, Boolean returnable) {
            return new Fact(type, x, y, z, distance, loaded, hasLos, stand, face, returnable);
        }
    }

    record Selection(List<Fact> facts, boolean truncated) {
        Selection {
            facts = List.copyOf(facts);
        }
    }

    /** Sort and truncate raw facts, matching the response ordering. */
    static Selection select(List<Fact> facts) {
        if (facts == null || facts.isEmpty()) {
            return new Selection(List.of(), false);
        }
        List<Fact> sorted = new ArrayList<>(facts);
        sorted.sort(FACT_ORDER);
        boolean truncated = sorted.size() > MAX_STATIONS;
        return new Selection(
                truncated ? List.copyOf(sorted.subList(0, MAX_STATIONS)) : List.copyOf(sorted),
                truncated);
    }

    /** Test/simple-caller helper: select and classify in one step. */
    static StationsView build(double radius, List<Fact> facts) {
        Selection selection = select(facts);
        return build(radius, selection.facts(), selection.truncated());
    }

    /** Classify already-selected facts (at most {@link #MAX_STATIONS}). */
    static StationsView build(double radius, List<Fact> facts, boolean truncated) {
        List<StationsView.Station> stations = new ArrayList<>(facts.size());
        for (Fact fact : facts) {
            stations.add(classify(fact));
        }
        return new StationsView(radius, stations, truncated);
    }

    static StationsView.Station classify(Fact fact) {
        boolean inRange = fact.distance() <= MinecraftStationBody.NEARBY_RADIUS;
        boolean usable = inRange && fact.hasLos();
        String blockedReason;
        if (!fact.loaded()) {
            blockedReason = "unloaded";
        } else if (!inRange) {
            blockedReason = "out_of_range";
        } else if (!fact.hasLos()) {
            blockedReason = "no_los";
        } else if (fact.stand() == null) {
            blockedReason = "no_stand";
        } else {
            blockedReason = null;
        }
        return new StationsView.Station(
                fact.type(),
                fact.x(),
                fact.y(),
                fact.z(),
                round(fact.distance()),
                inRange,
                fact.hasLos(),
                usable,
                fact.stand(),
                fact.face(),
                fact.returnable(),
                blockedReason);
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
