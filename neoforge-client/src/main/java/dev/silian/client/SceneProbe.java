package dev.silian.client;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure, read-only scene summarizer. It consumes the same immutable
 * {@link NavSnapshot} as navigation and never touches Minecraft classes, so it
 * can be exercised directly against {@code NavTestWorld}.
 *
 * <p>All output lists are bounded: at most 16 block groups, 8 hazard groups,
 * 8 standable candidates and 8 nearby entities. Visible block/hazard reporting
 * covers the perception cube; candidates/entities remain bounded by the request
 * radius. A block is only reported when one of its six faces touches an open
 * cell in the player-connected component. Candidates additionally require
 * reachable foot/head cells, so sealed caves are not perceived. Each block
 * group also reports up to {@link #MAX_GROUP_POINTS} exposed coordinates
 * ({@code points}), sorted by player distance then x/y/z; hazard groups keep
 * only the legacy {@code nearest} field.
 */
final class SceneProbe {
    static final int MIN_RADIUS = 8;
    static final int MAX_RADIUS = 24;
    static final int DEFAULT_RADIUS = 16;
    static final int MAX_BLOCKS = 16;
    /** Maximum exposed coordinates reported per block group (nearest first). */
    static final int MAX_GROUP_POINTS = 4;
    static final int MAX_HAZARDS = 8;
    static final int MAX_CANDIDATES = 8;
    static final int MAX_ENTITIES = 8;
    static final int MIN_PERCEPTION_SIZE = 33;
    static final int MAX_PERCEPTION_SIZE = 65;
    static final int DEFAULT_PERCEPTION_SIZE = 57;
    static final String PERCEPTION_MODE = "exposed_connected";

    /** How far a candidate looks for nearby logs/ore/water/lava. */
    private static final int NEAR_RANGE = 3;
    /** Headroom required for the "open" tag. */
    private static final int OPEN_HEIGHT = 4;
    /** First-pass candidate spacing to keep the list spatially useful. */
    private static final int CANDIDATE_SPACING = 3;

    private static final Map<String, Integer> BLOCK_PRIORITY =
            Map.of(
                    "log", 0,
                    "leaves", 1,
                    "ore", 2,
                    // Stations are actionable blocks, but below the resource
                    // classes so a wall of tables cannot crowd out logs/ore.
                    "station", 3,
                    "water", 4,
                    "lava", 5,
                    "flower", 6,
                    "crop", 7,
                    // Stone is a very common exposed block; keep it below the
                    // resource/danger/station groups so it cannot crowd them
                    // out of the bounded block list.
                    "stone", 8);
    private static final Map<String, Integer> HAZARD_PRIORITY =
            Map.of("water", 0, "lava", 1, "fire", 2, "powder_snow", 3, "cactus", 4);

    /**
     * Stable order for per-group exposed coordinates: player distance first,
     * then x/y/z. It matches the legacy {@code nearest} tie-break so
     * {@code points[0]} is exactly {@code nearest}.
     */
    private static final Comparator<ScoredPoint> GROUP_POINT_ORDER =
            Comparator.comparingDouble(ScoredPoint::distance)
                    .thenComparingInt(ScoredPoint::x)
                    .thenComparingInt(ScoredPoint::y)
                    .thenComparingInt(ScoredPoint::z);

    private static final Set<String> FLOWER_PATHS = Set.of(
            "dandelion",
            "poppy",
            "blue_orchid",
            "allium",
            "azure_bluet",
            "red_tulip",
            "orange_tulip",
            "white_tulip",
            "pink_tulip",
            "oxeye_daisy",
            "cornflower",
            "lily_of_the_valley",
            "wither_rose",
            "sunflower",
            "lilac",
            "rose_bush",
            "peony",
            "torchflower",
            "pitcher_plant",
            "spore_blossom",
            "pink_petals",
            "closed_eyeblossom",
            "open_eyeblossom",
            "cactus_flower");
    private static final Set<String> CROP_PATHS = Set.of(
            "wheat",
            "carrots",
            "potatoes",
            "beetroots",
            "nether_wart",
            "cocoa",
            "sweet_berry_bush");
    /**
     * Common full-block stone family. Exact registry paths are used on purpose:
     * suffix/contains matching would swallow sandstone, redstone and modded
     * non-stone blocks, while ore ids (for example {@code deepslate_iron_ore})
     * must stay in the ore category.
     */
    private static final Set<String> STONE_PATHS = Set.of(
            "stone",
            "smooth_stone",
            "cobblestone",
            "mossy_cobblestone",
            "stone_bricks",
            "mossy_stone_bricks",
            "cracked_stone_bricks",
            "chiseled_stone_bricks",
            "granite",
            "polished_granite",
            "diorite",
            "polished_diorite",
            "andesite",
            "polished_andesite",
            "deepslate",
            "cobbled_deepslate",
            "polished_deepslate",
            "deepslate_bricks",
            "cracked_deepslate_bricks",
            "deepslate_tiles",
            "cracked_deepslate_tiles",
            "chiseled_deepslate",
            "tuff",
            "polished_tuff",
            "tuff_bricks",
            "chiseled_tuff",
            "chiseled_tuff_bricks",
            "calcite",
            "dripstone_block",
            "basalt",
            "smooth_basalt",
            "polished_basalt",
            "blackstone",
            "polished_blackstone",
            "polished_blackstone_bricks",
            "cracked_polished_blackstone_bricks",
            "chiseled_polished_blackstone",
            "gilded_blackstone",
            "end_stone",
            "end_stone_bricks");

    private SceneProbe() {}

    enum EntityCategory {
        HOSTILE("hostile"),
        PASSIVE("passive"),
        PLAYER("player"),
        OTHER("other");

        private final String jsonName;

        EntityCategory(String jsonName) {
            this.jsonName = jsonName;
        }

        String jsonName() {
            return jsonName;
        }
    }

    /** Client-thread entity sample; classification happens before this point. */
    record EntitySample(String type, EntityCategory category, double x, double y, double z) {
        EntitySample {
            type = type == null || type.isBlank() ? "minecraft:unknown" : type;
            category = category == null ? EntityCategory.OTHER : category;
        }
    }

    static SceneSummary summarize(
            NavSnapshot snapshot,
            int radius,
            String dimension,
            String biome,
            long timeOfDay,
            String weather,
            double health,
            int food,
            List<EntitySample> entities) {
        return summarize(
                snapshot,
                radius,
                DEFAULT_PERCEPTION_SIZE,
                dimension,
                biome,
                timeOfDay,
                weather,
                health,
                food,
                entities);
    }

    static SceneSummary summarize(
            NavSnapshot snapshot,
            int radius,
            int perceptionSize,
            String dimension,
            String biome,
            long timeOfDay,
            String weather,
            double health,
            int food,
            List<EntitySample> entities) {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            throw new IllegalArgumentException("snapshot must contain a world and player");
        }
        if (radius < MIN_RADIUS || radius > MAX_RADIUS) {
            throw new IllegalArgumentException("radius must be between " + MIN_RADIUS + " and " + MAX_RADIUS);
        }
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        int size = normalizePerceptionSize(perceptionSize);
        OpenCells open = reachableOpenCells(world, player, size);

        Map<String, Group> blockGroups = new HashMap<>();
        Map<String, Group> hazardGroups = new HashMap<>();
        Map<String, String> fallbackCategoryCache = new HashMap<>();
        List<CandidateSeed> candidateSeeds = new ArrayList<>();

        for (int y = open.minY(); y <= open.maxY(); y++) {
            for (int z = open.minZ(); z <= open.maxZ(); z++) {
                for (int x = open.minX(); x <= open.maxX(); x++) {
                    NavBlockKind kind = world.kindAt(x, y, z);
                    // AIR has no group/hazard category. UNLOADED cells are never
                    // visible because no reachable open neighbour can exist.
                    if (kind == NavBlockKind.UNLOADED || kind == NavBlockKind.AIR) {
                        continue;
                    }
                    // Visible blocks/hazards are reported across the whole
                    // perception cube (radius = size/2); the request radius
                    // still bounds candidates/entities below.
                    double blockDistance = blockCenterDistance(player, x, y, z);
                    if (!isVisible(open, x, y, z)) {
                        continue;
                    }
                    String id = world.idAt(x, y, z);
                    String blockCategory = blockCategory(kind, id, fallbackCategoryCache);
                    if (blockCategory != null) {
                        String groupId = blockId(kind, id);
                        blockGroups
                                .computeIfAbsent(
                                        groupKey(blockCategory, groupId),
                                        key -> new Group(groupId, blockCategory))
                                .add(x, y, z, blockDistance);
                    }
                    // Scene visibility is not a safety guarantee: L2
                    // controllers still perform their own hazard checks.
                    String hazardCategory = hazardCategory(kind);
                    if (hazardCategory != null) {
                        String groupId = blockId(kind, id);
                        hazardGroups
                                .computeIfAbsent(
                                        groupKey(hazardCategory, groupId),
                                        key -> new Group(groupId, hazardCategory))
                                .add(x, y, z, blockDistance);
                    }
                }
            }
        }

        for (int y = open.minY(); y <= open.maxY(); y++) {
            for (int z = open.minZ(); z <= open.maxZ(); z++) {
                for (int x = open.minX(); x <= open.maxX(); x++) {
                    if (x == player.footX() && y == player.footY() && z == player.footZ()) {
                        continue;
                    }
                    double distance = blockCenterDistance(player, x, y, z);
                    if (distance > radius) {
                        continue;
                    }
                    if (!NavGeometry.isStandable(world, x, y, z)) {
                        continue;
                    }
                    // Only footholds in the player's own open component are
                    // reachable; this filters standable cells in sealed caves.
                    if (!open.isOpen(x, y, z) || !open.isOpen(x, y + 1, z)) {
                        continue;
                    }
                    List<String> tags = tagsAt(world, open, x, y, z);
                    candidateSeeds.add(new CandidateSeed(x, y, z, distance, tags, candidateScore(tags)));
                }
            }
        }

        List<SceneSummary.BlockGroup> blocks = sortedGroups(blockGroups, BLOCK_PRIORITY, MAX_BLOCKS, true);
        List<SceneSummary.BlockGroup> hazards = sortedGroups(hazardGroups, HAZARD_PRIORITY, MAX_HAZARDS, false);
        List<SceneSummary.Candidate> candidates = selectCandidates(candidateSeeds);
        List<SceneSummary.EntityInfo> nearbyEntities = summarizeEntities(player, radius, entities);

        return new SceneSummary(
                dimension,
                biome,
                timeOfDay,
                weather,
                new SceneSummary.Player(player.x(), player.y(), player.z(), player.yaw(), player.pitch()),
                health,
                food,
                new SceneSummary.Perception(size, PERCEPTION_MODE, open.connectedOpenCells()),
                blocks,
                hazards,
                candidates,
                nearbyEntities);
    }

    /** Clamp the perception cube side to the supported [33, 65] range. */
    static int normalizePerceptionSize(int size) {
        return Math.max(MIN_PERCEPTION_SIZE, Math.min(MAX_PERCEPTION_SIZE, size));
    }

    /**
     * Exposed coordinates for the requested block ids, bounded to
     * {@link #MAX_GROUP_POINTS} nearest-first points per id. It uses the same
     * player-connected open component and visibility rule as
     * {@link #summarize}, but does not require a scene category: any registry
     * block id can be queried. The input snapshot is only read.
     */
    static Map<String, List<SceneSummary.Point>> requestedBlockPoints(
            NavSnapshot snapshot, int perceptionSize, List<String> ids) {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            throw new IllegalArgumentException("snapshot must contain a world and player");
        }
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        int size = normalizePerceptionSize(perceptionSize);
        OpenCells open = reachableOpenCells(world, player, size);
        Set<String> wanted = new HashSet<>(ids);
        Map<String, Group> groups = new HashMap<>();
        for (int y = open.minY(); y <= open.maxY(); y++) {
            for (int z = open.minZ(); z <= open.maxZ(); z++) {
                for (int x = open.minX(); x <= open.maxX(); x++) {
                    NavBlockKind kind = world.kindAt(x, y, z);
                    if (kind == NavBlockKind.UNLOADED || kind == NavBlockKind.AIR) {
                        continue;
                    }
                    String id = world.idAt(x, y, z);
                    if (id == null || !wanted.contains(id) || !isVisible(open, x, y, z)) {
                        continue;
                    }
                    groups.computeIfAbsent(id, key -> new Group(key, "target"))
                            .add(x, y, z, blockCenterDistance(player, x, y, z));
                }
            }
        }
        Map<String, List<SceneSummary.Point>> result = new HashMap<>();
        for (String id : wanted) {
            Group group = groups.get(id);
            if (group != null) {
                result.put(id, group.points());
            }
        }
        return Map.copyOf(result);
    }

    /**
     * Cube of open cells (AIR/PASSABLE) reachable from the player's foot and
     * head through 6-neighbour steps. Leaves, water, lava, solids and unloaded
     * cells never join this component, matching the strict visibility default.
     */
    private static OpenCells reachableOpenCells(NavWorldSnapshot world, NavPlayerState player, int size) {
        int half = size / 2;
        int minX = player.footX() - half;
        int minY = player.footY() - half;
        int minZ = player.footZ() - half;
        boolean[] cells = new boolean[size * size * size];
        int[] queue = new int[cells.length];
        int head = 0;
        int tail = 0;
        tail = enqueueOpen(
                world, queue, cells, tail, minX, minY, minZ, size, player.footX(), player.footY(), player.footZ());
        tail = enqueueOpen(
                world,
                queue,
                cells,
                tail,
                minX,
                minY,
                minZ,
                size,
                player.footX(),
                player.footY() + 1,
                player.footZ());
        while (head < tail) {
            int index = queue[head++];
            int localX = index % size;
            int remainder = index / size;
            int localZ = remainder % size;
            int localY = remainder / size;
            int x = minX + localX;
            int y = minY + localY;
            int z = minZ + localZ;
            tail = enqueueOpen(world, queue, cells, tail, minX, minY, minZ, size, x + 1, y, z);
            tail = enqueueOpen(world, queue, cells, tail, minX, minY, minZ, size, x - 1, y, z);
            tail = enqueueOpen(world, queue, cells, tail, minX, minY, minZ, size, x, y + 1, z);
            tail = enqueueOpen(world, queue, cells, tail, minX, minY, minZ, size, x, y - 1, z);
            tail = enqueueOpen(world, queue, cells, tail, minX, minY, minZ, size, x, y, z + 1);
            tail = enqueueOpen(world, queue, cells, tail, minX, minY, minZ, size, x, y, z - 1);
        }
        return new OpenCells(minX, minY, minZ, size, cells, tail);
    }

    private static int enqueueOpen(
            NavWorldSnapshot world,
            int[] queue,
            boolean[] cells,
            int tail,
            int minX,
            int minY,
            int minZ,
            int size,
            int x,
            int y,
            int z) {
        int localX = x - minX;
        int localY = y - minY;
        int localZ = z - minZ;
        if (localX < 0 || localX >= size || localY < 0 || localY >= size || localZ < 0 || localZ >= size) {
            return tail;
        }
        int index = (localY * size + localZ) * size + localX;
        if (cells[index]) {
            return tail;
        }
        if (!world.kindAt(x, y, z).isPassable()) {
            return tail;
        }
        cells[index] = true;
        queue[tail] = index;
        return tail + 1;
    }

    /**
     * An exposed block has at least one of its six faces adjacent to a cell in
     * the player-connected open component. Cells outside the perception cube or
     * outside the snapshot are not part of that component.
     */
    private static boolean isVisible(OpenCells open, int x, int y, int z) {
        return open.isOpen(x + 1, y, z)
                || open.isOpen(x - 1, y, z)
                || open.isOpen(x, y + 1, z)
                || open.isOpen(x, y - 1, z)
                || open.isOpen(x, y, z + 1)
                || open.isOpen(x, y, z - 1);
    }

    private static List<SceneSummary.BlockGroup> sortedGroups(
            Map<String, Group> groups, Map<String, Integer> priority, int limit, boolean includePoints) {
        List<Group> sorted = new ArrayList<>(groups.values());
        sorted.sort(Comparator
                .comparingInt((Group group) -> priority.getOrDefault(group.category, 99))
                .thenComparing(Comparator.comparingInt((Group group) -> group.count).reversed())
                .thenComparing(group -> group.id));
        List<SceneSummary.BlockGroup> result = new ArrayList<>();
        for (Group group : sorted) {
            if (result.size() >= limit) {
                break;
            }
            result.add(new SceneSummary.BlockGroup(
                    group.id,
                    group.category,
                    group.count,
                    new SceneSummary.Point(group.nearestX, group.nearestY, group.nearestZ),
                    includePoints ? group.points() : List.of()));
        }
        return List.copyOf(result);
    }

    private static List<SceneSummary.Candidate> selectCandidates(List<CandidateSeed> seeds) {
        List<CandidateSeed> ranked = new ArrayList<>(seeds);
        ranked.sort(Comparator
                .comparingInt((CandidateSeed seed) -> seed.score)
                .reversed()
                .thenComparingDouble(seed -> seed.distance)
                .thenComparingInt(seed -> seed.x)
                .thenComparingInt(seed -> seed.y)
                .thenComparingInt(seed -> seed.z));

        List<CandidateSeed> selected = new ArrayList<>();
        // Guarantee that useful resource classes are represented even when a
        // cluster of near_ore points would otherwise fill all eight slots.
        // L1 must be able to see a tree stand and an ore stand at the same
        // time; distance-only ranking hid the trees in the captured fixture.
        for (String requiredTag : new String[] {"near_logs", "near_ore"}) {
            for (CandidateSeed seed : ranked) {
                if (selected.size() >= MAX_CANDIDATES) {
                    break;
                }
                if (!seed.tags().contains(requiredTag) || selected.contains(seed)) {
                    continue;
                }
                if (farEnough(seed, selected, 1)) {
                    selected.add(seed);
                }
                break;
            }
        }
        // Prefer spatially separated footholds so L1 gets distinct options
        // rather than eight adjacent cells around the player.
        addCandidates(ranked, selected, CANDIDATE_SPACING);
        addCandidates(ranked, selected, 1);

        selected.sort(Comparator
                .comparingDouble((CandidateSeed seed) -> seed.distance)
                .thenComparingInt(seed -> seed.x)
                .thenComparingInt(seed -> seed.y)
                .thenComparingInt(seed -> seed.z));
        List<SceneSummary.Candidate> result = new ArrayList<>();
        for (CandidateSeed seed : selected) {
            if (result.size() >= MAX_CANDIDATES) {
                break;
            }
            result.add(new SceneSummary.Candidate(seed.x, seed.y, seed.z, round(seed.distance), seed.tags));
        }
        return List.copyOf(result);
    }

    private static void addCandidates(List<CandidateSeed> ranked, List<CandidateSeed> selected, int spacing) {
        for (CandidateSeed seed : ranked) {
            if (selected.size() >= MAX_CANDIDATES) {
                return;
            }
            if (selected.contains(seed)) {
                continue;
            }
            if (farEnough(seed, selected, spacing)) {
                selected.add(seed);
            }
        }
    }

    private static boolean farEnough(CandidateSeed seed, List<CandidateSeed> selected, int spacing) {
        for (CandidateSeed other : selected) {
            boolean closeHorizontally = Math.max(
                            Math.abs(seed.x - other.x), Math.abs(seed.z - other.z))
                    < spacing;
            if (closeHorizontally && Math.abs(seed.y - other.y) <= 2) {
                return false;
            }
        }
        return true;
    }

    private static int candidateScore(List<String> tags) {
        int score = 0;
        for (String tag : tags) {
            score += switch (tag) {
                case "near_logs", "near_ore", "open" -> 2;
                case "near_water" -> 1;
                case "near_lava" -> -1;
                default -> 0;
            };
        }
        return score;
    }

    private static List<String> tagsAt(NavWorldSnapshot world, OpenCells open, int x, int y, int z) {
        boolean logs = false;
        boolean leaves = false;
        boolean ores = false;
        boolean water = false;
        boolean lava = false;
        for (int dy = -NEAR_RANGE; dy <= NEAR_RANGE; dy++) {
            for (int dz = -NEAR_RANGE; dz <= NEAR_RANGE; dz++) {
                for (int dx = -NEAR_RANGE; dx <= NEAR_RANGE; dx++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    if (dx * dx + dy * dy + dz * dz > NEAR_RANGE * NEAR_RANGE) {
                        continue;
                    }
                    int bx = x + dx;
                    int by = y + dy;
                    int bz = z + dz;
                    if (!world.isWithin(bx, by, bz)) {
                        continue;
                    }
                    NavBlockKind kind = world.kindAt(bx, by, bz);
                    if (kind == NavBlockKind.LOG) {
                        // Only tags backed by exposed, player-connected blocks:
                        // a sealed cave log must not attract L1 candidates.
                        logs = logs || isVisible(open, bx, by, bz);
                    } else if (kind == NavBlockKind.WATER
                            || kind == NavBlockKind.WATER_SOLID) {
                        water = true;
                    } else if (kind == NavBlockKind.LAVA) {
                        lava = true;
                    } else if (kind == NavBlockKind.SOLID || kind == NavBlockKind.OBSTACLE) {
                        if (isOreId(world.idAt(bx, by, bz))) {
                            ores = ores || isVisible(open, bx, by, bz);
                        }
                    }
                }
            }
        }
        List<String> tags = new ArrayList<>(5);
        if (logs || leaves) {
            tags.add("near_logs");
        }
        if (ores) {
            tags.add("near_ore");
        }
        if (water) {
            tags.add("near_water");
        }
        if (lava) {
            tags.add("near_lava");
        }
        if (openAt(world, x, y, z)) {
            tags.add("open");
        }
        return List.copyOf(tags);
    }

    private static boolean openAt(NavWorldSnapshot world, int x, int y, int z) {
        for (int dy = 1; dy <= OPEN_HEIGHT; dy++) {
            if (!world.isWithin(x, y + dy, z)) {
                return false;
            }
            if (!world.kindAt(x, y + dy, z).isPassable()) {
                return false;
            }
        }
        return true;
    }

    private static List<SceneSummary.EntityInfo> summarizeEntities(
            NavPlayerState player, int radius, List<EntitySample> entities) {
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }
        List<SceneSummary.EntityInfo> result = new ArrayList<>();
        for (EntitySample entity : entities) {
            if (entity == null) {
                continue;
            }
            double dx = entity.x() - player.x();
            double dy = entity.y() - player.y();
            double dz = entity.z() - player.z();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance > radius) {
                continue;
            }
            result.add(new SceneSummary.EntityInfo(
                    entity.type(),
                    entity.category().jsonName(),
                    round(distance),
                    entity.x(),
                    entity.y(),
                    entity.z()));
        }
        result.sort(Comparator
                .comparingDouble(SceneSummary.EntityInfo::distance)
                .thenComparing(SceneSummary.EntityInfo::type));
        return result.size() <= MAX_ENTITIES
                ? List.copyOf(result)
                : List.copyOf(result.subList(0, MAX_ENTITIES));
    }

    private static String blockCategory(NavBlockKind kind, String id, Map<String, String> fallbackCache) {
        return switch (kind) {
            case LOG -> "log";
            case LEAVES -> "leaves";
            case WATER -> "water";
            case WATER_SOLID -> "water";
            case LAVA -> "lava";
            case FIRE, CACTUS, POWDER_SNOW, UNLOADED, AIR -> null;
            default -> {
                String cached = fallbackCache.get(id);
                if (cached != null) {
                    yield cached.isEmpty() ? null : cached;
                }
                String category = fallbackBlockCategory(id);
                fallbackCache.put(id, category == null ? "" : category);
                yield category;
            }
        };
    }

    /**
     * Ore/stone/flower/crop categories are not represented by
     * {@link NavBlockKind}, so this deliberately falls back to the registry id.
     * Ore suffix matching keeps planks/fences/slabs from being mistaken for
     * logs or crops; stone uses an exact family set so sandstone/redstone and
     * ores are not swallowed.
     */
    private static String fallbackBlockCategory(String id) {
        String path = path(id);
        if (path.isEmpty()) {
            return null;
        }
        if (isOrePath(path)) {
            return "ore";
        }
        if (StationCatalog.isSupported(id == null ? "" : id.toLowerCase(Locale.ROOT))) {
            return "station";
        }
        if (STONE_PATHS.contains(path)) {
            return "stone";
        }
        if (isCropPath(path)) {
            return "crop";
        }
        if (isFlowerPath(path)) {
            return "flower";
        }
        return null;
    }

    private static String hazardCategory(NavBlockKind kind) {
        return switch (kind) {
            case WATER -> "water";
            case WATER_SOLID -> "water";
            case LAVA -> "lava";
            case FIRE -> "fire";
            case CACTUS -> "cactus";
            case POWDER_SNOW -> "powder_snow";
            default -> null;
        };
    }

    private static String blockId(NavBlockKind kind, String id) {
        if (id != null && !id.isBlank()) {
            return id;
        }
        return switch (kind) {
            case LOG -> "minecraft:log";
            case LEAVES -> "minecraft:leaves";
            case WATER -> "minecraft:water";
            case WATER_SOLID -> "minecraft:water";
            case LAVA -> "minecraft:lava";
            case FIRE -> "minecraft:fire";
            case CACTUS -> "minecraft:cactus";
            case POWDER_SNOW -> "minecraft:powder_snow";
            default -> "minecraft:unknown";
        };
    }

    private static boolean isOreId(String id) {
        String path = path(id);
        return !path.isEmpty() && (isOrePath(path) || path.equals("ancient_debris"));
    }

    private static boolean isOrePath(String path) {
        return path.endsWith("_ore");
    }

    private static boolean isCropPath(String path) {
        return path.endsWith("_crop")
                || path.endsWith("_stem")
                || CROP_PATHS.contains(path);
    }

    private static boolean isFlowerPath(String path) {
        return !path.endsWith("_pot")
                && !path.endsWith("_leaves")
                && (FLOWER_PATHS.contains(path) || path.endsWith("_tulip") || path.contains("flower"));
    }

    private static String path(String id) {
        if (id == null) {
            return "";
        }
        String normalized = id.toLowerCase(Locale.ROOT);
        int colon = normalized.indexOf(':');
        return colon >= 0 ? normalized.substring(colon + 1) : normalized;
    }

    private static String groupKey(String category, String id) {
        return category + '\u0000' + id;
    }

    private static double blockCenterDistance(NavPlayerState player, int x, int y, int z) {
        double dx = x + 0.5 - player.x();
        double dy = y + 0.5 - player.y();
        double dz = z + 0.5 - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record CandidateSeed(int x, int y, int z, double distance, List<String> tags, int score) {}

    /** Exposed coordinate retained for a group's bounded nearest-first points list. */
    private record ScoredPoint(int x, int y, int z, double distance) {}

    /** Player-connected open component restricted to the perception cube. */
    private static final class OpenCells {
        private final int minX;
        private final int minY;
        private final int minZ;
        private final int size;
        private final boolean[] cells;
        private final int connectedOpenCells;

        private OpenCells(int minX, int minY, int minZ, int size, boolean[] cells, int connectedOpenCells) {
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.size = size;
            this.cells = cells;
            this.connectedOpenCells = connectedOpenCells;
        }

        private int minX() {
            return minX;
        }

        private int minY() {
            return minY;
        }

        private int minZ() {
            return minZ;
        }

        private int maxX() {
            return minX + size - 1;
        }

        private int maxY() {
            return minY + size - 1;
        }

        private int maxZ() {
            return minZ + size - 1;
        }

        private int connectedOpenCells() {
            return connectedOpenCells;
        }

        private boolean isOpen(int x, int y, int z) {
            int localX = x - minX;
            int localY = y - minY;
            int localZ = z - minZ;
            if (localX < 0 || localX >= size || localY < 0 || localY >= size || localZ < 0 || localZ >= size) {
                return false;
            }
            return cells[(localY * size + localZ) * size + localX];
        }
    }

    private static final class Group {
        private final String id;
        private final String category;
        private int count;
        private int nearestX;
        private int nearestY;
        private int nearestZ;
        private double nearestDistance = Double.MAX_VALUE;
        /**
         * Bounded nearest-first exposed coordinates. Only the first
         * {@link #MAX_GROUP_POINTS} candidates are retained, so a large stone
         * group never allocates one entry per block.
         */
        private final List<ScoredPoint> points = new ArrayList<>(MAX_GROUP_POINTS + 1);

        private Group(String id, String category) {
            this.id = id;
            this.category = category;
        }

        private void add(int x, int y, int z, double distance) {
            count++;
            if (distance < nearestDistance
                    || (distance == nearestDistance && isLexicographicallyEarlier(x, y, z))) {
                nearestDistance = distance;
                nearestX = x;
                nearestY = y;
                nearestZ = z;
            }
            ScoredPoint point = new ScoredPoint(x, y, z, distance);
            int index = Collections.binarySearch(points, point, GROUP_POINT_ORDER);
            if (index >= 0) {
                // Defensive de-duplication: the scan visits each coordinate at
                // most once, so an exact match can only be a repeated sample.
                return;
            }
            index = -index - 1;
            if (index >= MAX_GROUP_POINTS) {
                return;
            }
            points.add(index, point);
            if (points.size() > MAX_GROUP_POINTS) {
                points.remove(points.size() - 1);
            }
        }

        private List<SceneSummary.Point> points() {
            List<SceneSummary.Point> result = new ArrayList<>(points.size());
            for (ScoredPoint point : points) {
                result.add(new SceneSummary.Point(point.x(), point.y(), point.z()));
            }
            return List.copyOf(result);
        }

        private boolean isLexicographicallyEarlier(int x, int y, int z) {
            if (x != nearestX) {
                return x < nearestX;
            }
            if (y != nearestY) {
                return y < nearestY;
            }
            return z < nearestZ;
        }
    }
}
