package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.Direction;

/**
 * Additive read-only {@code views.ores} payload.
 *
 * <p>The scanner is a bounded local ore scan: only cells inside the captured
 * snapshot, within the requested horizontal radius and vertical height around
 * the player foot, and only cells that Minecraft reported as loaded are
 * considered. It never loads a chunk, never scans a whole dimension and never
 * writes the world, input, inventory or navigation. Exposed ores are reported
 * alongside sealed ores; the latter carry {@code exposed=false},
 * {@code face=null}, no stand/reach and a stable {@code not_exposed} reason so
 * L1 can decide whether to plan a tunnel instead of pretending the ore is
 * directly reachable.
 *
 * <p>Reference behaviour (clean-room): mineflayer {@code bot.findBlocks}
 * bounds the scan by {@code maxDistance}/{@code count} and sorts by distance;
 * mineflayer-collectblock only digs blocks with a safe break and a reachable
 * path; Baritone {@code MineProcess} filters unloaded chunks, implausible
 * (lava/bedrock) positions and optionally non-exposed ores, and caps the known
 * locations. This view mirrors those facts without importing or copying any
 * external code.
 */
record OresView(
        double radius,
        int height,
        int limit,
        List<String> selectors,
        boolean defaultSelectors,
        boolean checkReturn,
        boolean inventoryFull,
        int matched,
        boolean truncated,
        List<OreFact> items) {

    OresView {
        selectors = selectors == null ? List.of() : List.copyOf(selectors);
        items = items == null ? List.of() : List.copyOf(items);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("radius", radius);
        json.addProperty("height", height);
        json.addProperty("limit", limit);
        json.addProperty("check_return", checkReturn);
        json.addProperty("default_selectors", defaultSelectors);
        JsonArray selectorArray = new JsonArray();
        for (String selector : selectors) {
            selectorArray.add(selector);
        }
        json.add("selectors", selectorArray);
        json.addProperty("inventory_full", inventoryFull);
        json.addProperty("matched", matched);
        json.addProperty("truncated", truncated);
        JsonArray itemArray = new JsonArray();
        for (OreFact item : items) {
            itemArray.add(item.toJson());
        }
        json.add("items", itemArray);
        return json;
    }
}

/**
 * One loaded ore block and the geometry facts L1 needs to choose between a
 * direct reach target and a tunnel. Distances are metres; {@code reach} is the
 * eye-to-block-centre distance from the selected stand, not from the current
 * player position. Coordinates never belong in L0 text.
 */
record OreFact(
        String id,
        int x,
        int y,
        int z,
        double distance,
        boolean exposed,
        String face,
        NavPoint stand,
        Double reach,
        boolean los,
        String hazard,
        String reason,
        boolean safe,
        Boolean returnable,
        Integer pathLength) {

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("z", z);
        json.addProperty("distance", distance);
        json.addProperty("exposed", exposed);
        addNullable(json, "face", face);
        if (stand == null) {
            json.add("stand", JsonNull.INSTANCE);
        } else {
            JsonObject standJson = new JsonObject();
            standJson.addProperty("x", stand.x());
            standJson.addProperty("y", stand.y());
            standJson.addProperty("z", stand.z());
            json.add("stand", standJson);
        }
        addNullable(json, "reach", reach);
        json.addProperty("los", los);
        addNullable(json, "hazard", hazard);
        json.addProperty("reason", reason);
        json.addProperty("safe", safe);
        if (returnable != null) {
            json.addProperty("returnable", returnable);
        }
        if (pathLength != null) {
            json.addProperty("path_length", pathLength);
        }
        return json;
    }

    private static void addNullable(JsonObject json, String name, Object value) {
        if (value == null) {
            json.add(name, JsonNull.INSTANCE);
        } else if (value instanceof Number number) {
            json.addProperty(name, number);
        } else {
            json.addProperty(name, value.toString());
        }
    }
}

/**
 * Pure bounded ore scanner behind {@link OresView}. The caller supplies the ore
 * predicate (vanilla/modded tags or an explicit whitelist) and an already
 * bounded snapshot; this class only reads it. Each returned candidate is
 * ranked by the existing reach planner, so the same stand/reach/return rules as
 * {@code views.reach} are reused rather than re-implemented here.
 */
final class OreFinder {
    /** How far below an ore to look for a floor before calling it a deep hole. */
    static final int DEEP_HOLE_DEPTH = 4;

    private OreFinder() {}

    static OresView find(
            NavWorldSnapshot world,
            NavPlayerState player,
            StatusQuery.Ores requested,
            Predicate<String> oreMatcher,
            double reach,
            boolean inventoryFull) throws ClientException {
        StatusQuery.Ores spec = requested == null ? new StatusQuery.Ores() : requested;
        if (world == null || player == null || oreMatcher == null) {
            return new OresView(
                    spec.radius(),
                    spec.height(),
                    spec.limit(),
                    spec.ores(),
                    spec.ores() == null || spec.ores().isEmpty(),
                    spec.checkReturn(),
                    inventoryFull,
                    0,
                    false,
                    List.of());
        }
        int minX = Math.max(world.minX(), player.footX() - (int) Math.ceil(spec.radius()));
        int maxX = Math.min(world.maxX(), player.footX() + (int) Math.ceil(spec.radius()));
        int minZ = Math.max(world.minZ(), player.footZ() - (int) Math.ceil(spec.radius()));
        int maxZ = Math.min(world.maxZ(), player.footZ() + (int) Math.ceil(spec.radius()));
        int minY = Math.max(world.minY(), player.footY() - spec.height());
        int maxY = Math.min(world.maxY(), player.footY() + spec.height());
        double radiusSq = spec.radius() * spec.radius();
        List<Candidate> candidates = new ArrayList<>();
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (!world.isWithin(x, y, z) || world.kindAt(x, y, z) == NavBlockKind.UNLOADED) {
                        continue;
                    }
                    String id = world.idAt(x, y, z);
                    if (id == null || "minecraft:air".equals(id) || !oreMatcher.test(id)) {
                        continue;
                    }
                    double dx = x + 0.5 - player.x();
                    double dz = z + 0.5 - player.z();
                    if (dx * dx + dz * dz > radiusSq) {
                        continue;
                    }
                    candidates.add(new Candidate(x, y, z, id, targetDistance(player, x, y, z)));
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::distance)
                .thenComparingInt(Candidate::y)
                .thenComparingInt(Candidate::x)
                .thenComparingInt(Candidate::z)
                .thenComparing(Candidate::id));
        int matched = candidates.size();
        boolean truncated = matched > spec.limit();
        List<OreFact> items = new ArrayList<>(Math.min(matched, spec.limit()));
        for (int i = 0; i < candidates.size() && i < spec.limit(); i++) {
            items.add(fact(world, player, candidates.get(i), reach, spec.checkReturn()));
        }
        return new OresView(
                spec.radius(),
                spec.height(),
                spec.limit(),
                spec.ores(),
                spec.ores() == null || spec.ores().isEmpty(),
                spec.checkReturn(),
                inventoryFull,
                matched,
                truncated,
                items);
    }

    private static OreFact fact(
            NavWorldSnapshot world,
            NavPlayerState player,
            Candidate candidate,
            double reach,
            boolean checkReturn) throws ClientException {
        GatherBlock target = new GatherBlock(candidate.x(), candidate.y(), candidate.z());
        boolean unbreakable =
                NavCellFlags.has(world.flagsAt(candidate.x(), candidate.y(), candidate.z()),
                        NavCellFlags.UNBREAKABLE);
        BlockReachResult reachResult = BlockReachPlanner.plan(
                world, player, target, candidate.id(), reach, unbreakable, checkReturn);
        List<Direction> faces = BlockReachPlanner.exposedFaces(world, target);
        boolean exposed = !faces.isEmpty();
        Direction face = reachResult.face();
        if (face == null && exposed) {
            face = BlockReachPlanner.nearestExposedFace(world, player, target);
        }
        NavPoint stand = reachResult.stand();
        NavPlayerState eyeState = stand == null
                ? player
                : new NavPlayerState(
                        stand.x() + 0.5,
                        stand.y(),
                        stand.z() + 0.5,
                        0.0F,
                        0.0F,
                        true,
                        stand.x(),
                        stand.y(),
                        stand.z());
        boolean los = face != null && BlockSight.hasLineOfSight(world, eyeState, target, face);
        String hazard = hazardOf(world, candidate.x(), candidate.y(), candidate.z());
        String reason = reasonFor(reachResult, exposed, hazard, unbreakable, faces.isEmpty());
        boolean safe = hazard == null && !unbreakable && reachResult.reachable();
        String faceName = face == null ? null : face.name().toLowerCase(java.util.Locale.ROOT);
        return new OreFact(
                candidate.id(),
                candidate.x(),
                candidate.y(),
                candidate.z(),
                round(candidate.distance()),
                exposed,
                faceName,
                stand,
                reachResult.reachable() ? reachResult.distance() : null,
                los,
                hazard,
                reason,
                safe,
                reachResult.returnable(),
                reachResult.pathLength());
    }

    /**
     * Stable hazard priority for one ore: fluid before falling before deep
     * hole. Water is deliberately reported even though the break primitive only
     * hard-refuses lava/fire; it is the caller's risk decision.
     */
    static String hazardOf(NavWorldSnapshot world, int x, int y, int z) {
        for (Direction direction : Direction.values()) {
            int nx = x + direction.getStepX();
            int ny = y + direction.getStepY();
            int nz = z + direction.getStepZ();
            if (!world.isWithin(nx, ny, nz)) {
                continue;
            }
            NavBlockKind kind = world.kindAt(nx, ny, nz);
            if (kind == NavBlockKind.LAVA) {
                return "lava";
            }
            if (kind == NavBlockKind.WATER || kind == NavBlockKind.WATER_SOLID) {
                return "water";
            }
            if (kind == NavBlockKind.FIRE) {
                return "fire";
            }
            if (kind == NavBlockKind.CACTUS || kind == NavBlockKind.POWDER_SNOW) {
                return "danger";
            }
        }
        if (NavCellFlags.has(world.flagsAt(x, y + 1, z), NavCellFlags.FALLING_BLOCK)) {
            return "falling";
        }
        for (int depth = 1; depth <= DEEP_HOLE_DEPTH; depth++) {
            if (!world.isWithin(x, y - depth, z)) {
                return "deep_hole";
            }
            NavBlockKind below = world.kindAt(x, y - depth, z);
            if (below == NavBlockKind.SOLID || below == NavBlockKind.OBSTACLE) {
                return null;
            }
        }
        return "deep_hole";
    }

    private static String reasonFor(
            BlockReachResult result,
            boolean exposed,
            String hazard,
            boolean unbreakable,
            boolean noFaces) {
        if (unbreakable) {
            return "unbreakable";
        }
        if (hazard != null) {
            return "hazard";
        }
        if (!exposed || noFaces) {
            return "not_exposed";
        }
        if (result.reachable()) {
            return "reachable";
        }
        return switch (result.error() == null ? "unreachable" : result.error()) {
            case "no_stand" -> "no_stand";
            case "out_of_range" -> "out_of_reach";
            case "not_exposed" -> "not_exposed";
            case "unbreakable" -> "unbreakable";
            case "target_mismatch" -> "target_mismatch";
            case "no_return" -> "no_return";
            default -> "unreachable";
        };
    }

    private static double targetDistance(NavPlayerState player, int x, int y, int z) {
        double dx = x + 0.5 - player.x();
        double dy = y + 0.5 - player.eyeY();
        double dz = z + 0.5 - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record Candidate(int x, int y, int z, String id, double distance) {}
}
