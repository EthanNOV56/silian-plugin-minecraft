package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Offline replay/evaluation CLI for the local raw-perception fixture.
 *
 * <p>Usage:
 * {@code ./gradlew perceptionReplay --offline --args="--fixture PATH --radius 24"}.
 * The tool only reads one gzip fixture. It calls production {@link SceneProbe},
 * {@link NavigationPathfinder}, {@link NavGeometry} and
 * {@link GatherPickupPlanner}, plus test-scope {@link GatherTreeFinder} and
 * {@link MineTargetFinder} that are retained only for historical fixture
 * diagnostics after the gather/mine RPC retirement. It never writes files,
 * opens a world, sends chat or touches the live client. The fixture contains
 * coordinates and stays local.
 */
final class PerceptionReplay {
    static final int DEFAULT_RADIUS = SceneProbe.MAX_RADIUS;
    static final int TREE_MAX_DISTANCE = 24;
    static final int MINE_MAX_DISTANCE = 24;
    static final int MINE_MAX_ITEMS = 16;
    /**
     * Production computes reach from {@code player.blockInteractionRange() - 0.25}.
     * The fixture has no player attributes, so replay uses the vanilla 4.5 range.
     */
    static final double MINE_REACH = 4.25;
    static final double TREE_REACH = 4.0;
    private static final int TEXT_CANDIDATES = 8;

    private PerceptionReplay() {}

    public static void main(String[] args) {
        int exit = run(args, System.out, System.err);
        if (exit != 0) {
            System.exit(exit);
        }
    }

    /** Testable entry point: never calls {@link System#exit}. */
    static int run(String[] args, PrintStream out, PrintStream err) {
        Options options;
        try {
            options = Options.parse(args);
        } catch (IllegalArgumentException exception) {
            err.println("PERCEPTION_REPLAY_USAGE_ERROR " + exception.getMessage());
            usage(err);
            return 2;
        }
        if (options.help()) {
            usage(out);
            return 0;
        }

        PerceptionFixture fixture;
        try {
            fixture = PerceptionFixture.load(options.fixture());
        } catch (PerceptionFixture.FixtureFormatException exception) {
            return error(out, options.json(), "fixture_format", exception.getMessage(), 2);
        } catch (IOException exception) {
            return error(out, options.json(), "fixture_io", exception.getMessage(), 2);
        } catch (RuntimeException exception) {
            return error(out, options.json(), "fixture_io", exception.toString(), 2);
        }

        Report report;
        try {
            report = replay(fixture, options.radius(), options.expectedTreeBase());
        } catch (ReplayPathValidator.ValidationException exception) {
            return error(out, options.json(), "replay_invariant", exception.getMessage(), 1);
        } catch (IllegalArgumentException exception) {
            return error(out, options.json(), "replay_usage", exception.getMessage(), 2);
        }

        if (options.json()) {
            JsonObject json = report.toJson(options.fixture().toString());
            out.println(json);
        } else {
            printText(out, report, options.fixture());
        }
        return report.complete() ? 0 : 1;
    }

    static Report replay(PerceptionFixture fixture, int radius) {
        return replay(fixture, radius, null);
    }

    static Report replay(PerceptionFixture fixture, int radius, TreeExpectation expectedTree) {
        if (fixture == null) {
            throw new IllegalArgumentException("fixture is required");
        }
        if (radius < SceneProbe.MIN_RADIUS || radius > SceneProbe.MAX_RADIUS) {
            throw new IllegalArgumentException(
                    "radius must be between " + SceneProbe.MIN_RADIUS + " and " + SceneProbe.MAX_RADIUS);
        }
        PerceptionFixture.Metadata metadata = fixture.metadata();
        NavSnapshot snapshot = fixture.snapshot();
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();

        SceneSummary summary = SceneProbe.summarize(
                snapshot,
                radius,
                metadata.size(),
                metadata.dimension(),
                metadata.biome(),
                metadata.timeOfDay(),
                metadata.weather(),
                metadata.health(),
                metadata.food(),
                List.of());
        int blockCells = summary.blocks().stream().mapToInt(SceneSummary.BlockGroup::count).sum();
        int hazardCells = summary.hazards().stream().mapToInt(SceneSummary.BlockGroup::count).sum();
        SceneReport scene = new SceneReport(summary, blockCells, hazardCells);

        GatherTreeFinder.Result treeResult = GatherTreeFinder.find(snapshot, TREE_MAX_DISTANCE);
        List<GatherTree> trees = treeResult.trees();
        GatherTree nearestTree = trees.isEmpty() ? null : trees.get(0);
        GatherTree nearestAcacia = trees.stream()
                .filter(PerceptionReplay::isAcaciaTree)
                .findFirst()
                .orElse(null);
        int totalLogs = trees.stream().mapToInt(GatherTree::totalLogs).sum();
        int totalLeaves = trees.stream().mapToInt(GatherTree::totalLeaves).sum();
        int acaciaTrees = (int) trees.stream().filter(PerceptionReplay::isAcaciaTree).count();
        GatherTree expectedTreeMatch = expectedTree == null ? null : findTree(trees, expectedTree);
        TreeReport treeReport = new TreeReport(
                treeResult,
                nearestTree,
                nearestAcacia,
                totalLogs,
                totalLeaves,
                acaciaTrees,
                expectedTree,
                expectedTreeMatch);
        if (nearestTree != null) {
            validateTree(world, nearestTree);
        }
        if (nearestAcacia != null) {
            validateTree(world, nearestAcacia);
        }

        PathReport treePath = nearestTree == null
                ? null
                : pathTo(snapshot, "tree", nearestTree.standX(), nearestTree.standY(), nearestTree.standZ());
        if (nearestTree != null) {
            validateTreeStand(player, nearestTree);
        }

        List<MineReport> mines = new ArrayList<>();
        for (String kindName : List.of("coal", "iron", "stone")) {
            MineTargetKind kind = MineTargetKind.parse(kindName);
            if (kind == null) {
                throw new IllegalStateException("unsupported built-in mine kind " + kindName);
            }
            MineSpec spec = new MineSpec(kind, MINE_MAX_ITEMS, MINE_MAX_DISTANCE);
            MineTargetFinder.Result result = MineTargetFinder.find(snapshot, spec, MINE_REACH);
            MineTarget nearest = result.targets().isEmpty() ? null : result.targets().get(0);
            boolean exposed = nearest != null && validateMineTarget(world, player, nearest);
            PathReport path = nearest == null
                    ? null
                    : pathTo(snapshot, "mine_" + kindName, nearest.stand().x(), nearest.stand().y(), nearest.stand().z());
            mines.add(new MineReport(kindName, result, nearest, exposed, path));
        }

        PickupEstimate pickup = null;
        if (nearestTree != null) {
            double referenceX = nearestTree.trunkX() + 0.5;
            double referenceY = nearestTree.trunkY();
            double referenceZ = nearestTree.trunkZ() + 0.5;
            NavPoint stand = GatherPickupPlanner.bestStand(
                    world, player, referenceX, referenceY, referenceZ, PickupSpec.DEFAULT_RADIUS);
            double distance = stand == null
                    ? Double.NaN
                    : Math.sqrt(NavGeometry.distanceSq(player, stand));
            pickup = new PickupEstimate(
                    nearestTree.trunkX(),
                    nearestTree.trunkY(),
                    nearestTree.trunkZ(),
                    stand,
                    distance,
                    "tree trunk centre, not an observed item drop; geometry estimate only");
        }
        return new Report(fixture, radius, scene, treeReport, treePath, List.copyOf(mines), pickup);
    }

    private static boolean isAcaciaTree(GatherTree tree) {
        String id = tree.blockId().toLowerCase(Locale.ROOT);
        return id.contains("acacia") && id.endsWith("_log");
    }

    private static GatherTree findTree(List<GatherTree> trees, TreeExpectation expected) {
        for (GatherTree tree : trees) {
            if (tree.trunkX() == expected.x()
                    && tree.trunkY() == expected.y()
                    && tree.trunkZ() == expected.z()
                    && isAcaciaTree(tree)) {
                return tree;
            }
        }
        return null;
    }

    private static void validateTree(NavWorldSnapshot world, GatherTree tree) {
        if (tree.logs().isEmpty()) {
            throw new ReplayPathValidator.ValidationException("tree_empty_blocks:" + tree.blockId());
        }
        if (!GatherTreeFinder.isNaturalLog(tree.blockId())) {
            throw new ReplayPathValidator.ValidationException("tree_unnatural_block:" + tree.blockId());
        }
        for (GatherBlock log : tree.logs()) {
            if (world.kindAt(log.x(), log.y(), log.z()) != NavBlockKind.LOG) {
                throw new ReplayPathValidator.ValidationException("tree_log_kind_mismatch:" + log);
            }
            if (!GatherTreeFinder.isNaturalLog(world.idAt(log.x(), log.y(), log.z()))) {
                throw new ReplayPathValidator.ValidationException("tree_log_id_mismatch:" + log);
            }
        }
        for (GatherBlock leaf : tree.leaves()) {
            if (world.kindAt(leaf.x(), leaf.y(), leaf.z()) != NavBlockKind.LEAVES) {
                throw new ReplayPathValidator.ValidationException("tree_leaf_kind_mismatch:" + leaf);
            }
        }
    }

    private static void validateTreeStand(NavPlayerState player, GatherTree tree) {
        NavPlayerState standing = new NavPlayerState(
                tree.standX() + 0.5,
                tree.standY(),
                tree.standZ() + 0.5,
                0.0F,
                0.0F,
                true,
                tree.standX(),
                tree.standY(),
                tree.standZ());
        GatherBlock trunk = new GatherBlock(tree.trunkX(), tree.trunkY(), tree.trunkZ());
        if (GatherPlanner.reachDistance(standing, trunk) > TREE_REACH) {
            throw new ReplayPathValidator.ValidationException("tree_stand_out_of_reach:" + tree);
        }
    }

    private static boolean validateMineTarget(
            NavWorldSnapshot world, NavPlayerState player, MineTarget target) {
        GatherBlock block = target.block();
        if (!GatherVisibility.isExposed(world, block.x(), block.y(), block.z())) {
            throw new ReplayPathValidator.ValidationException("mine_target_not_exposed:" + block);
        }
        if (!GatherVisibility.isOpenAt(world, block.x(), block.y(), block.z(), target.face())) {
            throw new ReplayPathValidator.ValidationException("mine_target_face_not_open:" + block);
        }
        NavPoint stand = target.stand();
        if (!NavGeometry.isStandable(world, stand.x(), stand.y(), stand.z())) {
            throw new ReplayPathValidator.ValidationException("mine_stand_not_standable:" + stand);
        }
        NavPlayerState standing = new NavPlayerState(
                stand.x() + 0.5,
                stand.y(),
                stand.z() + 0.5,
                0.0F,
                0.0F,
                true,
                stand.x(),
                stand.y(),
                stand.z());
        if (!GatherPlanner.canReach(standing, block, MINE_REACH)) {
            throw new ReplayPathValidator.ValidationException("mine_stand_out_of_reach:" + stand);
        }
        return true;
    }

    private static PathReport pathTo(NavSnapshot snapshot, String label, int goalX, int goalY, int goalZ) {
        ReplayPathValidator.validateGoal(snapshot, goalX, goalY, goalZ);
        NavPathResult result = NavigationPathfinder.findPath(snapshot, goalX, goalY, goalZ);
        ReplayPathValidator.Report validation = result.success()
                ? ReplayPathValidator.validate(snapshot, goalX, goalY, goalZ, result)
                : null;
        return new PathReport(label, goalX, goalY, goalZ, result, validation);
    }

    private static int error(PrintStream out, boolean json, String code, String message, int exit) {
        if (json) {
            JsonObject error = new JsonObject();
            error.addProperty("ok", false);
            error.addProperty("error", code);
            error.addProperty("message", message == null ? "" : message);
            out.println(error);
        } else {
            out.println("PERCEPTION_REPLAY_" + code.toUpperCase(Locale.ROOT) + " "
                    + (message == null ? "" : message));
        }
        return exit;
    }

    private static void usage(PrintStream out) {
        out.println("usage: perceptionReplay --fixture PATH [--radius 8..24] [--json]"
                + " [--expect-tree-base X,Y,Z]");
        out.println("  --fixture PATH          gzip JSON fixture from tools/mc_perception_snapshot.py (required)");
        out.println("  --radius N              scene candidate/entity radius, 8..24 (default 24)");
        out.println("  --json                  machine-readable JSON instead of the bounded text report");
        out.println("  --expect-tree-base X,Y,Z  assert the recorded acacia trunk is found");
    }

    private static void printText(PrintStream out, Report report, Path fixturePath) {
        PerceptionFixture.Metadata metadata = report.fixture().metadata();
        SceneReport scene = report.scene();
        TreeReport trees = report.trees();
        out.println(report.complete() ? "PERCEPTION_REPLAY_OK" : "PERCEPTION_REPLAY_INCOMPLETE");
        out.println("fixture=" + fixturePath
                + " size=" + metadata.size()
                + " dims=" + metadata.sizeX() + "x" + metadata.sizeY() + "x" + metadata.sizeZ()
                + " min=(" + metadata.minX() + "," + metadata.minY() + "," + metadata.minZ() + ")"
                + " cells=" + metadata.cellCount()
                + " palette=" + metadata.palette().size());
        out.println("player=(" + metadata.playerX() + "," + metadata.playerY() + "," + metadata.playerZ() + ")"
                + " foot=(" + metadata.footX() + "," + metadata.footY() + "," + metadata.footZ() + ")"
                + " on_ground=" + metadata.onGround()
                + " world=" + metadata.dimension()
                + " biome=" + metadata.biome()
                + " time=" + metadata.timeOfDay()
                + " weather=" + metadata.weather()
                + " health=" + metadata.health()
                + " food=" + metadata.food());
        out.println("scene radius=" + report.radius()
                + " perception=" + scene.summary().perception().size()
                + "/" + scene.summary().perception().mode()
                + "/" + scene.summary().perception().connectedOpenCells()
                + " blocks=" + scene.summary().blocks().size()
                + " hazards=" + scene.summary().hazards().size()
                + " candidates=" + scene.summary().candidates().size()
                + " block_cells=" + scene.blockCells()
                + " hazard_cells=" + scene.hazardCells());
        for (SceneSummary.BlockGroup block : scene.summary().blocks()) {
            out.println("  block " + block.id()
                    + " category=" + block.category()
                    + " count=" + block.count()
                    + " nearest=(" + block.nearest().x() + "," + block.nearest().y() + "," + block.nearest().z() + ")");
        }
        for (SceneSummary.BlockGroup hazard : scene.summary().hazards()) {
            out.println("  hazard " + hazard.id()
                    + " category=" + hazard.category()
                    + " count=" + hazard.count()
                    + " nearest=(" + hazard.nearest().x() + "," + hazard.nearest().y() + ","
                    + hazard.nearest().z() + ")");
        }
        for (int index = 0; index < Math.min(TEXT_CANDIDATES, scene.summary().candidates().size()); index++) {
            SceneSummary.Candidate candidate = scene.summary().candidates().get(index);
            out.println("  candidate (" + candidate.x() + "," + candidate.y() + "," + candidate.z() + ")"
                    + " distance=" + candidate.distance()
                    + " tags=" + candidate.tags());
        }
        out.println("trees count=" + trees.result().trees().size()
                + " nearest=" + treeText(trees.nearest())
                + " totals_logs=" + trees.totalLogs()
                + " totals_leaves=" + trees.totalLeaves()
                + " acacia_trees=" + trees.acaciaTrees()
                + " error=" + trees.result().error());
        out.println("  nearest_acacia=" + treeText(trees.nearestAcacia()));
        if (trees.expected() != null) {
            out.println("  expected_tree_base=(" + trees.expected().x() + "," + trees.expected().y() + ","
                    + trees.expected().z() + ") found=" + trees.expectedFound()
                    + " match=" + treeText(trees.expectedMatch()));
        }
        printPath(out, report.treePath(), "tree");
        for (MineReport mine : report.mines()) {
            String target = mine.nearest() == null
                    ? "none"
                    : "block=" + blockText(mine.nearest().block())
                            + " face=" + mine.nearest().face()
                            + " stand=" + pointText(mine.nearest().stand())
                            + " distance=" + mine.nearest().distance()
                            + " exposed=" + mine.exposed();
            out.println("mine " + mine.kind()
                    + " targets=" + mine.result().targets().size()
                    + " visible=" + mine.result().visible()
                    + " error=" + mine.result().error()
                    + " nearest=" + target);
            printPath(out, mine.path(), "mine_" + mine.kind());
        }
        if (report.pickup() != null) {
            PickupEstimate pickup = report.pickup();
            out.println("pickup reference=tree_trunk_centre=(" + pickup.referenceX() + "," + pickup.referenceY()
                    + "," + pickup.referenceZ() + ")"
                    + " stand=" + (pickup.stand() == null ? "none" : pointText(pickup.stand()))
                    + " distance=" + (Double.isFinite(pickup.distance()) ? pickup.distance() : "none")
                    + " note=\"" + pickup.note() + "\"");
        }
    }

    private static void printPath(PrintStream out, PathReport path, String fallbackLabel) {
        if (path == null) {
            out.println("path " + fallbackLabel + " absent=no_target");
            return;
        }
        StringBuilder line = new StringBuilder("path ").append(path.label())
                .append(" success=").append(path.result().success())
                .append(" nodes=").append(path.result().path().size())
                .append(" start=").append(path.start() == null ? "none" : pointText(path.start()))
                .append(" end=").append(path.end() == null ? "none" : pointText(path.end()));
        if (path.result().success()) {
            ReplayPathValidator.Report validation = path.validation();
            line.append(" validation=OK")
                    .append(" walk=").append(validation == null ? 0 : validation.walkEdges())
                    .append(" jump=").append(validation == null ? 0 : validation.jumpEdges())
                    .append(" drop=").append(validation == null ? 0 : validation.dropEdges())
                    .append(" drops=").append(validation == null ? "[]" : validation.dropSizes())
                    .append(" max_walk=").append(validation == null ? 0 : validation.maxWalkSteps())
                    .append(" max_drop=").append(validation == null ? 0 : validation.maxDrop())
                    .append(" gap_jumps=").append(validation == null ? 0 : validation.gapJumps());
        } else {
            line.append(" state=").append(path.result().state())
                    .append(" error=").append(path.result().error());
        }
        out.println(line);
    }

    private static String treeText(GatherTree tree) {
        if (tree == null) {
            return "none";
        }
        return tree.blockId()
                + " trunk=(" + tree.trunkX() + "," + tree.trunkY() + "," + tree.trunkZ() + ")"
                + " stand=(" + tree.standX() + "," + tree.standY() + "," + tree.standZ() + ")"
                + " logs=" + tree.totalLogs()
                + " leaves=" + tree.totalLeaves();
    }

    private static String blockText(GatherBlock block) {
        return "(" + block.x() + "," + block.y() + "," + block.z() + ")";
    }

    private static String pointText(NavPoint point) {
        return "(" + point.x() + "," + point.y() + "," + point.z() + ")";
    }

    private static String pointText(NavPathNode node) {
        return "(" + node.x() + "," + node.y() + "," + node.z() + ")";
    }

    record TreeExpectation(int x, int y, int z) {}

    record SceneReport(SceneSummary summary, int blockCells, int hazardCells) {}

    record TreeReport(
            GatherTreeFinder.Result result,
            GatherTree nearest,
            GatherTree nearestAcacia,
            int totalLogs,
            int totalLeaves,
            int acaciaTrees,
            TreeExpectation expected,
            GatherTree expectedMatch) {
        boolean expectedFound() {
            return expected == null || expectedMatch != null;
        }
    }

    record PathReport(
            String label,
            int goalX,
            int goalY,
            int goalZ,
            NavPathResult result,
            ReplayPathValidator.Report validation) {
        boolean success() {
            return result != null && result.success();
        }

        NavPathNode start() {
            return result == null || result.path().isEmpty() ? null : result.path().get(0);
        }

        NavPathNode end() {
            return result == null || result.path().isEmpty()
                    ? null
                    : result.path().get(result.path().size() - 1);
        }
    }

    record MineReport(
            String kind,
            MineTargetFinder.Result result,
            MineTarget nearest,
            boolean exposed,
            PathReport path) {}

    record PickupEstimate(
            int referenceX,
            int referenceY,
            int referenceZ,
            NavPoint stand,
            double distance,
            String note) {}

    record Report(
            PerceptionFixture fixture,
            int radius,
            SceneReport scene,
            TreeReport trees,
            PathReport treePath,
            List<MineReport> mines,
            PickupEstimate pickup) {
        Report {
            mines = List.copyOf(mines);
        }

        boolean invariantsOk() {
            if (!trees.expectedFound()) {
                return false;
            }
            if (treePath != null && !treePath.success()) {
                return false;
            }
            for (MineReport mine : mines) {
                if (mine.path() != null && !mine.path().success()) {
                    return false;
                }
            }
            return true;
        }

        boolean complete() {
            if (trees.nearest() == null || treePath == null || !treePath.success()) {
                return false;
            }
            for (MineReport mine : mines) {
                if (mine.nearest() == null || mine.path() == null || !mine.path().success()) {
                    return false;
                }
            }
            return invariantsOk();
        }

        JsonObject toJson(String fixturePath) {
            PerceptionFixture.Metadata metadata = fixture.metadata();
            JsonObject json = new JsonObject();
            json.addProperty("ok", complete());
            json.addProperty("fixture", fixturePath);
            JsonObject snapshot = new JsonObject();
            snapshot.addProperty("version", metadata.version());
            snapshot.addProperty("format", metadata.format());
            snapshot.addProperty("size", metadata.size());
            snapshot.add("min", point(metadata.minX(), metadata.minY(), metadata.minZ()));
            snapshot.add("dims", point(metadata.sizeX(), metadata.sizeY(), metadata.sizeZ()));
            snapshot.addProperty("cells", metadata.cellCount());
            snapshot.addProperty("palette", metadata.palette().size());
            snapshot.add("player", player(metadata));
            snapshot.addProperty("dimension", metadata.dimension());
            snapshot.addProperty("biome", metadata.biome());
            snapshot.addProperty("time_of_day", metadata.timeOfDay());
            snapshot.addProperty("weather", metadata.weather());
            snapshot.addProperty("health", metadata.health());
            snapshot.addProperty("food", metadata.food());
            json.add("snapshot", snapshot);

            JsonObject sceneJson = new JsonObject();
            sceneJson.addProperty("radius", radius);
            sceneJson.add("perception", perception(scene.summary().perception()));
            sceneJson.addProperty("block_groups", scene.summary().blocks().size());
            sceneJson.addProperty("hazard_groups", scene.summary().hazards().size());
            sceneJson.addProperty("candidates", scene.summary().candidates().size());
            sceneJson.addProperty("block_cells", scene.blockCells());
            sceneJson.addProperty("hazard_cells", scene.hazardCells());
            sceneJson.add("blocks", blocks(scene.summary().blocks()));
            sceneJson.add("hazards", blocks(scene.summary().hazards()));
            sceneJson.add("candidate_list", candidates(scene.summary().candidates()));
            json.add("scene", sceneJson);

            JsonObject treesJson = new JsonObject();
            treesJson.addProperty("count", trees.result().trees().size());
            treesJson.addProperty("error", trees.result().error());
            treesJson.addProperty("total_logs", trees.totalLogs());
            treesJson.addProperty("total_leaves", trees.totalLeaves());
            treesJson.addProperty("acacia_trees", trees.acaciaTrees());
            treesJson.add("nearest", tree(trees.nearest()));
            treesJson.add("nearest_acacia", tree(trees.nearestAcacia()));
            if (trees.expected() == null) {
                treesJson.add("expected", JsonNull.INSTANCE);
                treesJson.addProperty("expected_found", true);
            } else {
                treesJson.add("expected", point(trees.expected().x(), trees.expected().y(), trees.expected().z()));
                treesJson.addProperty("expected_found", trees.expectedFound());
            }
            json.add("trees", treesJson);

            json.add("tree_path", path(treePath));
            JsonArray mineArray = new JsonArray();
            for (MineReport mine : mines) {
                JsonObject mineJson = new JsonObject();
                mineJson.addProperty("kind", mine.kind());
                mineJson.addProperty("targets", mine.result().targets().size());
                mineJson.addProperty("visible", mine.result().visible());
                mineJson.addProperty("error", mine.result().error());
                mineJson.add("nearest", mineTarget(mine.nearest(), mine.exposed()));
                mineJson.add("path", path(mine.path()));
                mineArray.add(mineJson);
            }
            json.add("mines", mineArray);

            JsonObject pickupJson = new JsonObject();
            if (pickup == null) {
                pickupJson.add("stand", JsonNull.INSTANCE);
            } else {
                pickupJson.add("reference", point(pickup.referenceX(), pickup.referenceY(), pickup.referenceZ()));
                pickupJson.add("stand", pickup.stand() == null ? JsonNull.INSTANCE : point(pickup.stand()));
                if (Double.isFinite(pickup.distance())) {
                    pickupJson.addProperty("distance", pickup.distance());
                } else {
                    pickupJson.add("distance", JsonNull.INSTANCE);
                }
                pickupJson.addProperty("note", pickup.note());
            }
            json.add("pickup", pickupJson);
            return json;
        }

        private static JsonObject player(PerceptionFixture.Metadata metadata) {
            JsonObject player = new JsonObject();
            player.addProperty("x", metadata.playerX());
            player.addProperty("y", metadata.playerY());
            player.addProperty("z", metadata.playerZ());
            player.addProperty("yaw", metadata.yaw());
            player.addProperty("pitch", metadata.pitch());
            player.addProperty("on_ground", metadata.onGround());
            player.add("foot", point(metadata.footX(), metadata.footY(), metadata.footZ()));
            return player;
        }

        private static JsonObject perception(SceneSummary.Perception perception) {
            JsonObject json = new JsonObject();
            json.addProperty("size", perception.size());
            json.addProperty("mode", perception.mode());
            json.addProperty("connected_open_cells", perception.connectedOpenCells());
            return json;
        }

        private static JsonArray blocks(List<SceneSummary.BlockGroup> groups) {
            JsonArray array = new JsonArray();
            for (SceneSummary.BlockGroup group : groups) {
                JsonObject json = new JsonObject();
                json.addProperty("id", group.id());
                json.addProperty("category", group.category());
                json.addProperty("count", group.count());
                json.add("nearest", point(group.nearest().x(), group.nearest().y(), group.nearest().z()));
                array.add(json);
            }
            return array;
        }

        private static JsonArray candidates(List<SceneSummary.Candidate> candidates) {
            JsonArray array = new JsonArray();
            for (SceneSummary.Candidate candidate : candidates) {
                JsonObject json = new JsonObject();
                json.addProperty("x", candidate.x());
                json.addProperty("y", candidate.y());
                json.addProperty("z", candidate.z());
                json.addProperty("distance", candidate.distance());
                JsonArray tags = new JsonArray();
                for (String tag : candidate.tags()) {
                    tags.add(tag);
                }
                json.add("tags", tags);
                array.add(json);
            }
            return array;
        }

        private static JsonElement tree(GatherTree tree) {
            if (tree == null) {
                return JsonNull.INSTANCE;
            }
            JsonObject json = new JsonObject();
            json.addProperty("block_id", tree.blockId());
            json.add("trunk", point(tree.trunkX(), tree.trunkY(), tree.trunkZ()));
            json.add("stand", point(tree.standX(), tree.standY(), tree.standZ()));
            json.addProperty("logs", tree.totalLogs());
            json.addProperty("leaves", tree.totalLeaves());
            json.addProperty("distance", tree.distance());
            return json;
        }

        private static JsonElement mineTarget(MineTarget target, boolean exposed) {
            if (target == null) {
                return JsonNull.INSTANCE;
            }
            JsonObject json = new JsonObject();
            json.add("block", point(target.block().x(), target.block().y(), target.block().z()));
            json.addProperty("face", target.face().name().toLowerCase(Locale.ROOT));
            json.add("stand", point(target.stand().x(), target.stand().y(), target.stand().z()));
            json.addProperty("distance", target.distance());
            json.addProperty("exposed", exposed);
            return json;
        }

        private static JsonElement path(PathReport path) {
            if (path == null) {
                return JsonNull.INSTANCE;
            }
            JsonObject json = new JsonObject();
            json.addProperty("label", path.label());
            json.add("goal", point(path.goalX(), path.goalY(), path.goalZ()));
            json.addProperty("success", path.result().success());
            json.addProperty("state", path.result().state());
            json.addProperty("error", path.result().error());
            json.addProperty("nodes", path.result().path().size());
            json.add("start", path.start() == null ? JsonNull.INSTANCE : point(path.start()));
            json.add("end", path.end() == null ? JsonNull.INSTANCE : point(path.end()));
            ReplayPathValidator.Report validation = path.validation();
            if (validation == null) {
                json.add("validation", JsonNull.INSTANCE);
            } else {
                JsonObject validationJson = new JsonObject();
                validationJson.addProperty("walk_edges", validation.walkEdges());
                validationJson.addProperty("jump_edges", validation.jumpEdges());
                validationJson.addProperty("drop_edges", validation.dropEdges());
                JsonArray drops = new JsonArray();
                for (int drop : validation.dropSizes()) {
                    drops.add(drop);
                }
                validationJson.add("drops", drops);
                validationJson.addProperty("max_walk_steps", validation.maxWalkSteps());
                validationJson.addProperty("max_drop", validation.maxDrop());
                validationJson.addProperty("gap_jumps", validation.gapJumps());
                json.add("validation", validationJson);
            }
            return json;
        }

        private static JsonObject point(int x, int y, int z) {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }

        private static JsonObject point(NavPoint point) {
            return point(point.x(), point.y(), point.z());
        }

        private static JsonObject point(NavPathNode node) {
            return point(node.x(), node.y(), node.z());
        }
    }

    record Options(Path fixture, int radius, boolean json, boolean help, TreeExpectation expectedTreeBase) {
        static Options parse(String[] args) {
            Path fixture = null;
            int radius = DEFAULT_RADIUS;
            boolean json = false;
            boolean help = false;
            TreeExpectation expected = null;
            for (int index = 0; index < args.length; index++) {
                String argument = args[index];
                if ("--json".equals(argument)) {
                    json = true;
                } else if ("--help".equals(argument) || "-h".equals(argument)) {
                    help = true;
                } else if ("--fixture".equals(argument)) {
                    fixture = Path.of(requireValue(args, ++index, argument));
                } else if (argument.startsWith("--fixture=")) {
                    fixture = Path.of(argument.substring("--fixture=".length()));
                } else if ("--radius".equals(argument)) {
                    radius = parseRadius(requireValue(args, ++index, argument));
                } else if (argument.startsWith("--radius=")) {
                    radius = parseRadius(argument.substring("--radius=".length()));
                } else if ("--expect-tree-base".equals(argument)) {
                    expected = parseBase(requireValue(args, ++index, argument));
                } else if (argument.startsWith("--expect-tree-base=")) {
                    expected = parseBase(argument.substring("--expect-tree-base=".length()));
                } else {
                    throw new IllegalArgumentException("unknown argument " + argument);
                }
            }
            if (!help && fixture == null) {
                throw new IllegalArgumentException("--fixture is required");
            }
            return new Options(fixture, radius, json, help, expected);
        }

        private static String requireValue(String[] args, int index, String argument) {
            if (index >= args.length) {
                throw new IllegalArgumentException(argument + " requires a value");
            }
            return args[index];
        }

        private static int parseRadius(String value) {
            try {
                int radius = Integer.parseInt(value);
                if (radius < SceneProbe.MIN_RADIUS || radius > SceneProbe.MAX_RADIUS) {
                    throw new IllegalArgumentException(
                            "--radius must be between " + SceneProbe.MIN_RADIUS + " and "
                                    + SceneProbe.MAX_RADIUS);
                }
                return radius;
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("--radius must be an integer", exception);
            }
        }

        private static TreeExpectation parseBase(String value) {
            String[] parts = value.split(",", -1);
            if (parts.length != 3) {
                throw new IllegalArgumentException("--expect-tree-base must be X,Y,Z");
            }
            try {
                return new TreeExpectation(
                        Integer.parseInt(parts[0].trim()),
                        Integer.parseInt(parts[1].trim()),
                        Integer.parseInt(parts[2].trim()));
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("--expect-tree-base must be X,Y,Z integers", exception);
            }
        }
    }
}
