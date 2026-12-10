package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure, bounded landmark assembly. Capture happens on the client thread in
 * {@link MinecraftLandmarkCapture}; this class never touches the world.
 *
 * <p>Two independent fact sources meet here:
 *
 * <ul>
 *   <li>{@code map_component}: a vanilla exploration-map
 *       {@code minecraft:map_decorations} entry the client already holds. The
 *       component stores the target block X/Z (but no Y/dimension), so this is
 *       the only source that may carry a {@code structure_id}.</li>
 *   <li>{@code block_signature}: bounded block/entity cells captured from the
 *       loaded client world. A signature hit is evidence only; it never
 *       fabricates a structure id. Tree and ore landmarks are built by reusing
 *       the P0 tree finder and the E2 ore view, then passed in as extras.</li>
 * </ul>
 */
final class LandmarkScanner {
    /** Hard bound on distinct map targets assembled by one view. */
    static final int MAX_MAP_FACTS = 64;
    /** P0 tree search and E2 ore scan are capped to this radius (dense work). */
    static final int MAX_DENSE_RADIUS = 24;
    /** E2 ore view radius is 16 by contract. */
    static final int MAX_ORE_RADIUS = 16;
    /** A cave region smaller than this is not reported as a cave landmark. */
    static final int MIN_CAVE_CELLS = 16;
    /** Pure flood fill bound even if a caller passes more cells. */
    static final int MAX_CAVE_CELLS = 4096;
    static final int MAX_PROFESSIONS = 8;

    private static final Comparator<Landmark> ORDER = Comparator
            .comparingDouble(Landmark::confidence)
            .reversed()
            .thenComparingDouble(Landmark::distance)
            .thenComparing(Landmark::kind)
            .thenComparing(Landmark::source)
            .thenComparingInt(landmark -> landmark.anchor().x())
            .thenComparing(
                    landmark -> landmark.anchor().y(),
                    Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparingInt(landmark -> landmark.anchor().z());

    private static final Comparator<LandmarkCell> CELL_ORDER = Comparator
            .comparingInt(LandmarkCell::y)
            .thenComparingInt(LandmarkCell::x)
            .thenComparingInt(LandmarkCell::z)
            .thenComparing(LandmarkCell::blockId);

    private LandmarkScanner() {}

    /**
     * One {@code minecraft:map_decorations} entry extracted on the client
     * thread. {@code x}/{@code z} are the target block coordinates stored by
     * the server; {@code rotation} is the decorative rotation and is kept only
     * as evidence. No map pixels or NBT are exposed.
     */
    record MapDecorationFact(String typeId, String itemId, int x, int z, float rotation) {}

    /** One interesting loaded block captured by the palette scan. */
    record LandmarkCell(int x, int y, int z, String blockId, String state) {}

    /** One visible villager captured for village profession evidence. */
    record LandmarkEntityFact(String entityType, String profession, int x, int y, int z) {}

    /** All bounded facts one view may assemble. */
    record Input(
            NavPlayerState player,
            double radius,
            Set<String> kinds,
            int max,
            String dimension,
            List<MapDecorationFact> mapDecorations,
            List<LandmarkCell> cells,
            List<LandmarkEntityFact> entities,
            List<Landmark> extras) {
        Input {
            kinds = kinds == null ? Set.of() : Set.copyOf(kinds);
            mapDecorations = mapDecorations == null ? List.of() : List.copyOf(mapDecorations);
            cells = cells == null ? List.of() : List.copyOf(cells);
            entities = entities == null ? List.of() : List.copyOf(entities);
            extras = extras == null ? List.of() : List.copyOf(extras);
        }

        /** Map-only input used by the map component topic and its tests. */
        Input(
                NavPlayerState player,
                double radius,
                Set<String> kinds,
                int max,
                String dimension,
                List<MapDecorationFact> mapDecorations) {
            this(player, radius, kinds, max, dimension,
                    mapDecorations, List.of(), List.of(), List.of());
        }
    }

    record Result(List<Landmark> landmarks, int matched, boolean truncated) {
        Result {
            landmarks = landmarks == null ? List.of() : List.copyOf(landmarks);
        }

        static Result empty() {
            return new Result(List.of(), 0, false);
        }

        /** Stable global order and the requested {@code max} cap. */
        static Result of(List<Landmark> landmarks, int max) {
            List<Landmark> sorted = new ArrayList<>(landmarks == null ? List.of() : landmarks);
            sorted.sort(ORDER);
            int matched = sorted.size();
            boolean truncated = matched > max;
            if (truncated) {
                sorted = new ArrayList<>(sorted.subList(0, Math.max(0, max)));
            }
            return new Result(sorted, matched, truncated);
        }
    }

    /** Converts the P0 selected tree target into a block-signature landmark. */
    static Landmark tree(TreeTarget target, String dimension, double requestedRadius) {
        double distance = round(target.distance());
        JsonObject evidence = new JsonObject();
        evidence.addProperty("block_id", target.blockId());
        evidence.addProperty("stand", true);
        evidence.addProperty("fov_visible", true);
        evidence.addProperty("distance", distance);
        return new Landmark(
                LandmarkKind.TREE.id(),
                LandmarkView.SOURCE_BLOCK_SIGNATURE,
                new LandmarkAnchor(target.trunkX(), target.trunkY(), target.trunkZ(), dimension),
                distance,
                Landmark.DISTANCE_3D,
                target.distance() <= requestedRadius,
                0.75,
                1,
                evidence,
                null);
    }

    /** Converts E2 {@link OreFact} items into ore landmarks without new geometry. */
    static List<Landmark> ores(List<OreFact> items, String dimension, double requestedRadius) {
        List<Landmark> landmarks = new ArrayList<>();
        if (items == null) {
            return landmarks;
        }
        for (OreFact ore : items) {
            JsonObject evidence = new JsonObject();
            evidence.addProperty("ore", ore.id());
            evidence.addProperty("exposed", ore.exposed());
            evidence.addProperty("safe", ore.safe());
            evidence.addProperty("reason", ore.reason());
            if (ore.hazard() != null) {
                evidence.addProperty("hazard", ore.hazard());
            }
            double confidence = ore.safe() ? 0.80 : ore.exposed() ? 0.50 : 0.35;
            landmarks.add(new Landmark(
                    LandmarkKind.ORE.id(),
                    LandmarkView.SOURCE_BLOCK_SIGNATURE,
                    new LandmarkAnchor(ore.x(), ore.y(), ore.z(), dimension),
                    round(ore.distance()),
                    Landmark.DISTANCE_3D,
                    ore.distance() <= requestedRadius,
                    confidence,
                    1,
                    evidence,
                    null));
        }
        return landmarks;
    }

    static Result scan(Input input) {
        List<Landmark> found = new ArrayList<>();
        appendMapComponents(found, input);
        Map<String, Map<String, List<LandmarkCell>>> grouped = group(input);
        appendVillage(found, input, grouped);
        appendMineshaft(found, input, grouped);
        appendAncientCity(found, input, grouped);
        appendTrial(found, input, grouped);
        appendRuinedPortal(found, input, grouped);
        appendStronghold(found, input, grouped);
        appendCave(found, input, grouped);
        appendExtras(found, input);
        return Result.of(found, input.max());
    }

    private static Map<String, Map<String, List<LandmarkCell>>> group(Input input) {
        Map<String, Map<String, List<LandmarkCell>>> grouped = new HashMap<>();
        for (LandmarkCell cell : input.cells()) {
            for (String kind : input.kinds()) {
                String category = LandmarkSignature.category(kind, cell.blockId());
                if (category == null) {
                    continue;
                }
                grouped.computeIfAbsent(kind, ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(category, ignored -> new ArrayList<>())
                        .add(cell);
            }
        }
        for (Map<String, List<LandmarkCell>> categories : grouped.values()) {
            for (List<LandmarkCell> cells : categories.values()) {
                cells.sort(CELL_ORDER);
            }
        }
        return grouped;
    }

    private static List<LandmarkCell> cells(
            Map<String, Map<String, List<LandmarkCell>>> grouped, String kind, String category) {
        Map<String, List<LandmarkCell>> categories = grouped.get(kind);
        if (categories == null) {
            return List.of();
        }
        return categories.getOrDefault(category, List.of());
    }

    /**
     * Converts exploration-map decorations into landmarks. Duplicate entries
     * for the same structure target (for example two copies of the same map)
     * are merged and counted; only mansion/monument/trial-chamber decoration
     * types are accepted, and every accepted landmark carries the vanilla
     * structure id of its decoration.
     */
    private static void appendMapComponents(List<Landmark> out, Input input) {
        if (input.mapDecorations().isEmpty()) {
            return;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, MapDecorationFact> first = new LinkedHashMap<>();
        for (MapDecorationFact fact : input.mapDecorations()) {
            LandmarkKind kind = LandmarkKind.mapDecorationKind(fact.typeId());
            if (kind == null || !input.kinds().contains(kind.id())) {
                continue;
            }
            String key = kind.id() + "|" + fact.x() + "|" + fact.z();
            if (!counts.containsKey(key) && counts.size() >= MAX_MAP_FACTS) {
                continue;
            }
            counts.merge(key, 1, Integer::sum);
            first.putIfAbsent(key, fact);
        }
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            MapDecorationFact fact = first.get(entry.getKey());
            LandmarkKind kind = LandmarkKind.mapDecorationKind(fact.typeId());
            if (kind == null) {
                continue;
            }
            double dx = fact.x() + 0.5 - input.player().x();
            double dz = fact.z() + 0.5 - input.player().z();
            double distance = Math.sqrt(dx * dx + dz * dz);
            JsonObject evidence = new JsonObject();
            evidence.addProperty("decoration", fact.typeId());
            evidence.addProperty("map_items", entry.getValue());
            if (fact.itemId() != null) {
                evidence.addProperty("item", fact.itemId());
            }
            out.add(new Landmark(
                    kind.id(),
                    LandmarkView.SOURCE_MAP_COMPONENT,
                    new LandmarkAnchor(fact.x(), null, fact.z(), null),
                    round(distance),
                    Landmark.DISTANCE_HORIZONTAL,
                    distance <= input.radius(),
                    0.95,
                    entry.getValue(),
                    evidence,
                    LandmarkKind.structureId(kind)));
        }
    }

    private static void appendVillage(
            List<Landmark> out,
            Input input,
            Map<String, Map<String, List<LandmarkCell>>> grouped) {
        if (!input.kinds().contains(LandmarkKind.VILLAGE.id())) {
            return;
        }
        List<LandmarkCell> bells = cells(grouped, "village", "bell");
        List<LandmarkCell> beds = cells(grouped, "village", "bed");
        List<LandmarkCell> workstations = cells(grouped, "village", "workstation");
        List<LandmarkEntityFact> villagers = new ArrayList<>();
        for (LandmarkEntityFact entity : input.entities()) {
            if (LandmarkSignature.isVillager(entity.entityType())) {
                villagers.add(entity);
            }
        }
        boolean enough = !bells.isEmpty()
                || (!beds.isEmpty() && !workstations.isEmpty() && !villagers.isEmpty());
        if (!enough) {
            return;
        }
        List<LandmarkCell> anchorCells = !bells.isEmpty()
                ? bells
                : !beds.isEmpty() ? beds : workstations;
        LandmarkCell anchor = nearest(anchorCells, input.player());
        double confidence = 0.5
                + (!bells.isEmpty() ? 0.15 : 0.0)
                + (beds.size() >= 2 ? 0.10 : 0.0)
                + (workstations.size() >= 2 ? 0.10 : 0.0)
                + (!villagers.isEmpty() ? 0.15 : 0.0);
        if (bells.isEmpty()) {
            confidence = Math.min(confidence, 0.75);
        }
        JsonObject evidence = new JsonObject();
        evidence.addProperty("bell", bells.size());
        evidence.addProperty("bed", beds.size());
        evidence.addProperty("workstation", workstations.size());
        evidence.addProperty("villagers", villagers.size());
        JsonArray professions = new JsonArray();
        Set<String> unique = new java.util.TreeSet<>();
        for (LandmarkEntityFact villager : villagers) {
            if (villager.profession() != null) {
                unique.add(villager.profession());
            }
        }
        for (String profession : unique) {
            if (professions.size() >= MAX_PROFESSIONS) {
                break;
            }
            professions.add(profession);
        }
        evidence.add("professions", professions);
        int count = bells.size() + beds.size() + workstations.size() + villagers.size();
        out.add(landmark(input, LandmarkKind.VILLAGE, anchor, confidence, count, evidence));
    }

    private static void appendMineshaft(
            List<Landmark> out,
            Input input,
            Map<String, Map<String, List<LandmarkCell>>> grouped) {
        if (!input.kinds().contains(LandmarkKind.MINESHAFT.id())) {
            return;
        }
        List<LandmarkCell> rails = cells(grouped, "mineshaft", "rail");
        List<LandmarkCell> planks = cells(grouped, "mineshaft", "plank");
        List<LandmarkCell> cobwebs = cells(grouped, "mineshaft", "cobweb");
        boolean enough = (!cobwebs.isEmpty() && rails.size() >= 2)
                || (rails.size() >= 4 && planks.size() >= 8);
        if (!enough) {
            return;
        }
        List<LandmarkCell> anchorCells = !cobwebs.isEmpty()
                ? cobwebs
                : !rails.isEmpty() ? rails : planks;
        LandmarkCell anchor = nearest(anchorCells, input.player());
        double confidence = 0.45
                + (!cobwebs.isEmpty() ? 0.20 : 0.0)
                + (rails.size() >= 2 ? 0.15 : 0.0)
                + (planks.size() >= 8 ? 0.10 : 0.0);
        JsonObject evidence = new JsonObject();
        evidence.addProperty("rail", rails.size());
        evidence.addProperty("plank", planks.size());
        evidence.addProperty("cobweb", cobwebs.size());
        out.add(landmark(
                input,
                LandmarkKind.MINESHAFT,
                anchor,
                confidence,
                rails.size() + planks.size() + cobwebs.size(),
                evidence));
    }

    private static void appendAncientCity(
            List<Landmark> out,
            Input input,
            Map<String, Map<String, List<LandmarkCell>>> grouped) {
        if (!input.kinds().contains(LandmarkKind.ANCIENT_CITY.id())) {
            return;
        }
        List<LandmarkCell> reinforced = cells(grouped, "ancient_city", "reinforced_deepslate");
        List<LandmarkCell> sculk = cells(grouped, "ancient_city", "sculk");
        List<LandmarkCell> shriekers = cells(grouped, "ancient_city", "sculk_shrieker");
        List<LandmarkCell> catalysts = cells(grouped, "ancient_city", "sculk_catalyst");
        if (reinforced.isEmpty()) {
            return;
        }
        LandmarkCell anchor = nearest(reinforced, input.player());
        double confidence = 0.60
                + (reinforced.size() >= 4 ? 0.15 : 0.0)
                + (sculk.size() >= 16 ? 0.10 : 0.0)
                + (!shriekers.isEmpty() ? 0.05 : 0.0);
        JsonObject evidence = new JsonObject();
        evidence.addProperty("reinforced_deepslate", reinforced.size());
        evidence.addProperty("sculk", sculk.size());
        evidence.addProperty("sculk_shrieker", shriekers.size());
        evidence.addProperty("sculk_catalyst", catalysts.size());
        out.add(landmark(
                input,
                LandmarkKind.ANCIENT_CITY,
                anchor,
                confidence,
                reinforced.size() + sculk.size() + shriekers.size() + catalysts.size(),
                evidence));
    }

    private static void appendTrial(
            List<Landmark> out,
            Input input,
            Map<String, Map<String, List<LandmarkCell>>> grouped) {
        if (!input.kinds().contains(LandmarkKind.TRIAL.id())) {
            return;
        }
        List<LandmarkCell> spawners = cells(grouped, "trial", "trial_spawner");
        List<LandmarkCell> vaults = cells(grouped, "trial", "vault");
        List<LandmarkCell> tuff = cells(grouped, "trial", "tuff");
        if (spawners.isEmpty() && vaults.isEmpty()) {
            // Tuff alone is far too common; it is supporting evidence only.
            return;
        }
        List<LandmarkCell> anchorCells = !spawners.isEmpty() ? spawners : vaults;
        LandmarkCell anchor = nearest(anchorCells, input.player());
        double confidence = 0.65
                + (!spawners.isEmpty() && !vaults.isEmpty() ? 0.15 : 0.0)
                + (tuff.size() >= 8 ? 0.10 : 0.0);
        JsonObject evidence = new JsonObject();
        evidence.addProperty("trial_spawner", spawners.size());
        evidence.addProperty("vault", vaults.size());
        evidence.addProperty("tuff", tuff.size());
        JsonArray states = new JsonArray();
        Set<String> unique = new java.util.TreeSet<>();
        for (LandmarkCell cell : spawners) {
            if (cell.state() != null) {
                unique.add(cell.state());
            }
        }
        for (LandmarkCell cell : vaults) {
            if (cell.state() != null) {
                unique.add(cell.state());
            }
        }
        for (String state : unique) {
            states.add(state);
        }
        evidence.add("states", states);
        out.add(landmark(
                input,
                LandmarkKind.TRIAL,
                anchor,
                confidence,
                spawners.size() + vaults.size() + tuff.size(),
                evidence));
    }

    private static void appendRuinedPortal(
            List<Landmark> out,
            Input input,
            Map<String, Map<String, List<LandmarkCell>>> grouped) {
        if (!input.kinds().contains(LandmarkKind.RUINED_PORTAL.id())) {
            return;
        }
        List<LandmarkCell> obsidian = cells(grouped, "ruined_portal", "obsidian");
        List<LandmarkCell> crying = cells(grouped, "ruined_portal", "crying_obsidian");
        List<LandmarkCell> netherrack = cells(grouped, "ruined_portal", "netherrack");
        boolean enough = !crying.isEmpty()
                || (obsidian.size() >= 4 && netherrack.size() >= 2);
        if (!enough) {
            return;
        }
        List<LandmarkCell> anchorCells = !crying.isEmpty()
                ? crying
                : !obsidian.isEmpty() ? obsidian : netherrack;
        LandmarkCell anchor = nearest(anchorCells, input.player());
        double confidence = 0.55
                + (!crying.isEmpty() ? 0.20 : 0.0)
                + (obsidian.size() >= 8 ? 0.10 : 0.0)
                + (netherrack.size() >= 4 ? 0.10 : 0.0);
        JsonObject evidence = new JsonObject();
        evidence.addProperty("obsidian", obsidian.size());
        evidence.addProperty("crying_obsidian", crying.size());
        evidence.addProperty("netherrack", netherrack.size());
        out.add(landmark(
                input,
                LandmarkKind.RUINED_PORTAL,
                anchor,
                confidence,
                obsidian.size() + crying.size() + netherrack.size(),
                evidence));
    }

    private static void appendStronghold(
            List<Landmark> out,
            Input input,
            Map<String, Map<String, List<LandmarkCell>>> grouped) {
        if (!input.kinds().contains(LandmarkKind.STRONGHOLD.id())) {
            return;
        }
        List<LandmarkCell> frames = cells(grouped, "stronghold", "end_portal_frame");
        if (frames.isEmpty()) {
            return;
        }
        int eyes = 0;
        for (LandmarkCell frame : frames) {
            if ("eye".equals(frame.state())) {
                eyes++;
            }
        }
        LandmarkCell anchor = nearest(frames, input.player());
        double confidence = 0.70
                + (frames.size() >= 6 ? 0.15 : 0.0)
                + (eyes >= 1 ? 0.10 : 0.0);
        JsonObject evidence = new JsonObject();
        evidence.addProperty("end_portal_frame", frames.size());
        evidence.addProperty("end_portal_frame_eye", eyes);
        out.add(landmark(
                input, LandmarkKind.STRONGHOLD, anchor, confidence, frames.size(), evidence));
    }

    private static void appendCave(
            List<Landmark> out,
            Input input,
            Map<String, Map<String, List<LandmarkCell>>> grouped) {
        if (!input.kinds().contains(LandmarkKind.CAVE.id())) {
            return;
        }
        List<LandmarkCell> air = cells(grouped, "cave", "cave_air");
        if (air.isEmpty()) {
            return;
        }
        List<Pos> ordered = new ArrayList<>(Math.min(air.size(), MAX_CAVE_CELLS));
        for (int i = 0; i < air.size() && i < MAX_CAVE_CELLS; i++) {
            LandmarkCell cell = air.get(i);
            ordered.add(new Pos(cell.x(), cell.y(), cell.z()));
        }
        List<List<Pos>> regions = caveRegions(ordered);
        regions.sort(Comparator
                .comparingInt((List<Pos> region) -> region.size())
                .reversed()
                .thenComparingInt(region -> region.get(0).x()));
        List<Pos> largest = regions.get(0);
        if (largest.size() < MIN_CAVE_CELLS) {
            return;
        }
        Pos anchor = null;
        double best = Double.POSITIVE_INFINITY;
        for (Pos pos : largest) {
            double distance = distance3d(input.player(), pos.x(), pos.y(), pos.z());
            if (distance < best
                    || (distance == best && anchor != null && comparePos(pos, anchor) < 0)) {
                best = distance;
                anchor = pos;
            }
        }
        boolean connectedToPlayer = false;
        for (Pos pos : largest) {
            if (pos.x() == input.player().footX()
                    && pos.y() == input.player().footY()
                    && pos.z() == input.player().footZ()) {
                connectedToPlayer = true;
                break;
            }
        }
        double confidence = 0.40
                + (largest.size() >= 64 ? 0.25 : 0.0)
                + (largest.size() >= 256 ? 0.15 : 0.0)
                + (connectedToPlayer ? 0.10 : 0.0);
        JsonObject evidence = new JsonObject();
        evidence.addProperty("cave_air", air.size());
        evidence.addProperty("largest_region", largest.size());
        evidence.addProperty("regions", regions.size());
        evidence.addProperty("connected_to_player", connectedToPlayer);
        LandmarkCell anchorCell = new LandmarkCell(anchor.x(), anchor.y(), anchor.z(), "minecraft:cave_air", null);
        out.add(landmark(
                input,
                LandmarkKind.CAVE,
                anchorCell,
                confidence,
                largest.size(),
                evidence));
    }

    private static void appendExtras(List<Landmark> out, Input input) {
        for (Landmark extra : input.extras()) {
            if (extra != null && input.kinds().contains(extra.kind())) {
                out.add(extra);
            }
        }
    }

    private static List<List<Pos>> caveRegions(List<Pos> cells) {
        Set<Pos> remaining = new LinkedHashSet<>(cells);
        List<List<Pos>> regions = new ArrayList<>();
        while (!remaining.isEmpty()) {
            Pos start = remaining.iterator().next();
            remaining.remove(start);
            List<Pos> region = new ArrayList<>();
            Deque<Pos> queue = new ArrayDeque<>();
            queue.addLast(start);
            region.add(start);
            while (!queue.isEmpty()) {
                Pos current = queue.removeFirst();
                for (int[] direction : SIX_DIRECTIONS) {
                    Pos next = new Pos(
                            current.x() + direction[0],
                            current.y() + direction[1],
                            current.z() + direction[2]);
                    if (remaining.remove(next)) {
                        region.add(next);
                        queue.addLast(next);
                    }
                }
            }
            region.sort(Comparator
                    .comparingInt(Pos::y)
                    .thenComparingInt(Pos::x)
                    .thenComparingInt(Pos::z));
            regions.add(region);
        }
        return regions;
    }

    private static final int[][] SIX_DIRECTIONS = {
        {0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private static Landmark landmark(
            Input input,
            LandmarkKind kind,
            LandmarkCell anchor,
            double confidence,
            int evidenceCount,
            JsonObject evidence) {
        double distance = distance3d(input.player(), anchor.x(), anchor.y(), anchor.z());
        return new Landmark(
                kind.id(),
                LandmarkView.SOURCE_BLOCK_SIGNATURE,
                new LandmarkAnchor(anchor.x(), anchor.y(), anchor.z(), input.dimension()),
                round(distance),
                Landmark.DISTANCE_3D,
                distance <= input.radius(),
                round(Math.min(0.95, Math.max(0.0, confidence))),
                evidenceCount,
                evidence,
                null);
    }

    private static LandmarkCell nearest(List<LandmarkCell> cells, NavPlayerState player) {
        LandmarkCell best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (LandmarkCell cell : cells) {
            double distance = distance3d(player, cell.x(), cell.y(), cell.z());
            if (distance < bestDistance
                    || (distance == bestDistance && best != null && CELL_ORDER.compare(cell, best) < 0)) {
                bestDistance = distance;
                best = cell;
            }
        }
        return best;
    }

    private static int comparePos(Pos left, Pos right) {
        int byY = Integer.compare(left.y(), right.y());
        if (byY != 0) {
            return byY;
        }
        int byX = Integer.compare(left.x(), right.x());
        return byX != 0 ? byX : Integer.compare(left.z(), right.z());
    }

    private static double distance3d(NavPlayerState player, int x, int y, int z) {
        double dx = x + 0.5 - player.x();
        double dy = y + 0.5 - player.eyeY();
        double dz = z + 0.5 - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record Pos(int x, int y, int z) {}
}
