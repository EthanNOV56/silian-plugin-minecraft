package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M2b2 engine selection: navigation.json is re-read per request, v2 is the
 * default for both point and tree goals (including the safe/missing-config
 * fallback), and v1 is reachable only through an explicit custom v1 config or
 * a legacy start overload.
 */
final class NavigationEngineSelectionTest {
    private static final NavPoint POINT = new NavPoint(0, 64, 4);

    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void usesV2ForTreeAndPointWithADefaultOrV2Config() {
        assertTrue(NavigationController.usesV2("point", NavigationConfig.acceptance()));
        assertTrue(NavigationController.usesV2("tree", NavigationConfig.acceptance()));
        assertTrue(NavigationController.usesV2("point", NavigationConfig.safe()));
        assertTrue(NavigationController.usesV2("tree", NavigationConfig.safe()));
        assertTrue(NavigationController.usesV2("point", configV2()));
        assertTrue(NavigationController.usesV2("tree", configV2()));
        assertFalse(NavigationController.usesV2("point", configV1()));
        assertFalse(NavigationController.usesV2("tree", configV1()));
        assertFalse(NavigationController.usesV2("point", null));
    }

    @Test
    void safeConfigRunsV2ForPoint() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        CountingPlanner planner = new CountingPlanner(plan());
        NavigationController controller = controller(body, planner);

        NavigationStatus started = controller.start(
                "point", 16, POINT, false, "corr", NavigationConfig.safe());
        assertEquals(NavigationStatus.ENGINE_V2, started.engine());
        assertEquals(0, planner.calls, "safe v2 must not run the v1 planner");
        controller.onClientTick();
        NavigationStatus navigating = controller.status();
        assertEquals(NavigationStatus.NAVIGATING, navigating.state());
        assertEquals(NavigationStatus.ENGINE_V2, navigating.engine());
        assertTrue(navigating.pathNodes() > 1);
        assertTrue(navigating.pathCost() > 0.0);
        assertEquals(0, planner.calls);
    }

    @Test
    void customV2ConfigRunsV2ForPoint() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        CountingPlanner planner = new CountingPlanner(plan());
        NavigationController controller = controller(body, planner);

        NavigationStatus started = controller.start(
                "point", 16, POINT, false, "corr", configV2());
        assertEquals(NavigationStatus.ENGINE_V2, started.engine());
        assertEquals(0, planner.calls, "custom v2 must not run the v1 planner");
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(NavigationStatus.ENGINE_V2, controller.status().engine());
        assertEquals(0, planner.calls);
    }

    @Test
    void acceptanceConfigRunsV2ForPoint() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        CountingPlanner planner = new CountingPlanner(plan());
        NavigationController controller = controller(body, planner);

        NavigationStatus started = controller.start(
                "point", 16, POINT, false, "corr", NavigationConfig.acceptance());
        assertEquals(NavigationStatus.ENGINE_V2, started.engine());
        assertEquals(0, planner.calls, "v1 planner must not run for the v2 engine");

        controller.onClientTick();
        NavigationStatus navigating = controller.status();
        assertEquals(NavigationStatus.NAVIGATING, navigating.state());
        assertEquals(NavigationStatus.ENGINE_V2, navigating.engine());
        assertTrue(navigating.pathNodes() > 1);
        assertTrue(navigating.pathCost() > 0.0);
        assertEquals(0, planner.calls);
    }

    @Test
    void acceptanceConfigRunsV2ForTree() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        body.snapshot = treeSnapshot();
        CountingPlanner planner = new CountingPlanner(treePlan());
        NavigationController controller = controller(body, planner);

        NavigationStatus started = controller.start(
                "tree", 8, null, false, "corr", NavigationConfig.acceptance());
        assertEquals(NavigationStatus.ENGINE_V2, started.engine());
        assertEquals(0, planner.calls, "v1 landmark planner must not run for v2 tree");

        controller.onClientTick();
        NavigationStatus navigating = controller.status();
        assertEquals(NavigationStatus.NAVIGATING, navigating.state());
        assertEquals(NavigationStatus.ENGINE_V2, navigating.engine());
        assertNotNull(navigating.target());
        assertEquals("tree", navigating.target().kind());
        assertEquals(0, navigating.target().trunkX());
        assertEquals(64, navigating.target().trunkY());
        assertEquals(5, navigating.target().trunkZ());
        assertEquals(4, navigating.target().standZ());
        assertEquals("minecraft:oak_log", navigating.target().blockId());
        assertTrue(navigating.pathNodes() > 1);
        assertTrue(navigating.pathCost() > 0.0);
        assertEquals(0, planner.calls);
    }

    @Test
    void v2TreeFailureStaysOnV2AndDoesNotFallBackToV1() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        CountingPlanner planner = new CountingPlanner(treePlan());
        NavigationController controller = controller(body, planner);

        controller.start("tree", 8, null, false, "corr", NavigationConfig.acceptance());
        controller.onClientTick();

        NavigationStatus failed = controller.status();
        assertEquals(NavigationStatus.ENGINE_V2, failed.engine());
        assertEquals(NavigationStatus.LANDMARK_NOT_FOUND, failed.state());
        assertEquals("no_tree_in_range", failed.error());
        assertEquals(0, planner.calls, "a failed v2 tree must not retry through v1");
    }

    @Test
    void safeConfigRunsV2ForTree() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        body.snapshot = treeSnapshot();
        CountingPlanner planner = new CountingPlanner(treePlan());
        NavigationController controller = controller(body, planner);

        NavigationStatus started = controller.start(
                "tree", 8, null, false, "corr", NavigationConfig.safe());
        assertEquals(NavigationStatus.ENGINE_V2, started.engine());
        assertEquals(0, planner.calls, "safe v2 tree must not run the v1 landmark planner");
        controller.onClientTick();
        NavigationStatus navigating = controller.status();
        assertEquals(NavigationStatus.NAVIGATING, navigating.state());
        assertEquals(NavigationStatus.ENGINE_V2, navigating.engine());
        assertNotNull(navigating.target());
        assertEquals("tree", navigating.target().kind());
        assertEquals(0, navigating.target().trunkX());
        assertEquals(64, navigating.target().trunkY());
        assertEquals(5, navigating.target().trunkZ());
        assertEquals(4, navigating.target().standZ());
        assertEquals("minecraft:oak_log", navigating.target().blockId());
        assertTrue(navigating.pathNodes() > 1);
        assertTrue(navigating.pathCost() > 0.0);
        assertEquals(0, planner.calls);
    }

    @Test
    void explicitV1ConfigRunsV1ForPoint() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        CountingPlanner planner = new CountingPlanner(plan());
        NavigationController controller = controller(body, planner);

        NavigationStatus started = controller.start(
                "point", 16, POINT, false, "corr", configV1());
        assertEquals(NavigationStatus.ENGINE_V1, started.engine());
        assertEquals(1, planner.calls);
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(NavigationStatus.ENGINE_V1, controller.status().engine());
    }

    @Test
    void explicitV1ConfigRunsV1ForTree() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        body.snapshot = treeSnapshot();
        CountingPlanner planner = new CountingPlanner(treePlan());
        NavigationController controller = controller(body, planner);

        NavigationStatus started = controller.start(
                "tree", 8, null, false, "corr", configV1());
        assertEquals(NavigationStatus.ENGINE_V1, started.engine());
        assertEquals(1, planner.calls);
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(NavigationStatus.ENGINE_V1, controller.status().engine());
    }

    @Test
    void legacyStartOverloadStaysOnV1() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        CountingPlanner planner = new CountingPlanner(plan());
        NavigationController controller = controller(body, planner);

        NavigationStatus started = controller.start("point", 16, POINT, false, "corr");
        assertEquals(NavigationStatus.ENGINE_V1, started.engine());
        assertEquals(1, planner.calls);
    }

    @Test
    void v1AndV2RejectEachOtherWhileActive() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        NavigationController controller = controller(body, new CountingPlanner(plan()));

        controller.start("point", 16, POINT, false, "corr", NavigationConfig.acceptance());
        ClientException v1Blocked = assertThrows(
                ClientException.class,
                () -> controller.start(
                        "tree", 8, null, false, "corr", configV1()));
        assertEquals(409, v1Blocked.httpStatus());
        assertEquals("navigation_busy", v1Blocked.code());

        FakeDispatchBody v1Body = new FakeDispatchBody();
        NavigationController v1 = controller(v1Body, new CountingPlanner(treePlan()));
        v1.start("tree", 8, null, false, "corr");
        ClientException v2Blocked = assertThrows(
                ClientException.class,
                () -> v1.start("point", 16, POINT, false, "corr", NavigationConfig.acceptance()));
        assertEquals(409, v2Blocked.httpStatus());
        assertEquals("navigation_busy", v2Blocked.code());
    }

    @Test
    void aNewV1StartAfterATerminalV2ReportsV1() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        CountingPlanner planner = new CountingPlanner(treePlan());
        NavigationController controller = controller(body, planner);

        controller.start("point", 16, POINT, false, "corr", NavigationConfig.acceptance());
        controller.onClientTick();
        controller.stop();
        assertEquals(NavigationStatus.CANCELLED, controller.status().state());
        assertEquals(NavigationStatus.ENGINE_V2, controller.status().engine());

        controller.start("tree", 8, null, false, "corr2");
        assertEquals(NavigationStatus.ENGINE_V1, controller.status().engine());
        controller.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, controller.status().state());
        assertEquals(NavigationStatus.ENGINE_V1, controller.status().engine());
    }

    @Test
    void failedV2StartRollsBackTheReportedEngine() throws Exception {
        FakeDispatchBody body = new FakeDispatchBody();
        NavigationController controller = controller(body, new CountingPlanner(treePlan()));
        assertEquals(NavigationStatus.ENGINE_V1, controller.status().engine());

        ClientException invalid = assertThrows(
                ClientException.class,
                () -> controller.start(
                        "point", 16, null, false, "corr", NavigationConfig.acceptance()));
        assertEquals("invalid_point", invalid.code());
        assertEquals(NavigationStatus.ENGINE_V1, controller.status().engine(),
                "an invalid v2 request must not select the v2 status");
        assertEquals(NavigationStatus.IDLE, controller.status().state());

        // A terminal v2 status also survives a later rejected v2 start.
        controller.start("point", 16, POINT, false, "corr", NavigationConfig.acceptance());
        controller.onClientTick();
        controller.stop();
        assertEquals(NavigationStatus.ENGINE_V2, controller.status().engine());
        assertEquals(NavigationStatus.CANCELLED, controller.status().state());

        ClientException badDistance = assertThrows(
                ClientException.class,
                () -> controller.start(
                        "point", 99, POINT, false, "corr2", NavigationConfig.acceptance()));
        assertEquals("invalid_max_distance", badDistance.code());
        assertEquals(NavigationStatus.ENGINE_V2, controller.status().engine());
        assertEquals(NavigationStatus.CANCELLED, controller.status().state());

        body.inWater = true;
        ClientException water = assertThrows(
                ClientException.class,
                () -> controller.start(
                        "point", 16, POINT, false, "corr3", configV2NoWater()));
        assertEquals("dangerous_terrain", water.code());
        assertEquals(NavigationStatus.ENGINE_V2, controller.status().engine(),
                "the previous terminal status is preserved after a water rejection");
        assertEquals(NavigationStatus.CANCELLED, controller.status().state());
    }

    @Test
    void navigateConfigLoadFallsBackToSafe(@TempDir Path gameDirectory) throws Exception {
        NavigationConfig missing =
                LocalPlayerController.loadNavigationConfig(gameDirectory.resolve("missing"));
        assertEquals(NavigationConfig.safe(), missing);
        assertTrue(missing.isV2(), "the missing-config fallback must route to v2");

        Path configFile = NavigationConfig.pathInGameDirectory(gameDirectory);
        Files.createDirectories(configFile.getParent());
        Files.writeString(configFile, "{\"preset\":\"acceptance\"}");
        try {
            Set<PosixFilePermission> permissions =
                    PosixFilePermissions.fromString("rw-------");
            Files.setPosixFilePermissions(configFile, permissions);
        } catch (UnsupportedOperationException exception) {
            Assumptions.assumeTrue(false, "POSIX permissions are required for the config file");
        }
        assertEquals(
                NavigationConfig.acceptance(),
                LocalPlayerController.loadNavigationConfig(gameDirectory));

        Files.writeString(configFile, "{not json");
        NavigationConfig malformed =
                LocalPlayerController.loadNavigationConfig(gameDirectory);
        assertEquals(NavigationConfig.safe(), malformed);
        assertTrue(malformed.isV2(), "the invalid-config fallback must route to v2");
    }

    /** Explicit custom v2; otherwise identical to the conservative safe values. */
    private static NavigationConfig configV2() {
        return new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                false,
                false,
                false,
                false,
                true,
                3,
                20_000,
                500,
                2,
                false,
                1.0,
                20.0,
                true,
                16,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    /** Explicit v1 fallback; otherwise identical to the conservative safe values. */
    private static NavigationConfig configV1() {
        return new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V1,
                false,
                false,
                false,
                false,
                true,
                3,
                20_000,
                500,
                2,
                false,
                1.0,
                20.0,
                true,
                16,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    private static NavigationConfig configV2NoWater() {
        return new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                false,
                false,
                false,
                false,
                true,
                3,
                20_000,
                500,
                0,
                false,
                1.0,
                20.0,
                true,
                16,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    private NavigationController controller(FakeDispatchBody body, NavigationPlanner planner) {
        return new NavigationController(body, planner, Runnable::run, now::get);
    }

    private static NavigationPlanner.PlanResult plan() {
        return NavigationPlanner.PlanResult.success(
                TreeTarget.point(0, 64, 4, 4.0), path());
    }

    private static NavigationPlanner.PlanResult treePlan() {
        TreeTarget target = new TreeTarget(
                "tree", 0, 64, 8, 0, 64, 8, "minecraft:oak_log", 8.0, 0.0);
        return NavigationPlanner.PlanResult.success(target, path());
    }

    private static List<NavPathNode> path() {
        List<NavPathNode> nodes = new ArrayList<>();
        nodes.add(new NavPathNode(0, 64, 0, false));
        for (int z = 1; z <= 4; z++) {
            nodes.add(new NavPathNode(0, 64, z, false));
        }
        return nodes;
    }

    private static NavSnapshot treeSnapshot() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        return NavTestWorld.snapshot(builder.build(), NavTestWorld.player(0, 64, 0));
    }

    private static final class FakeDispatchBody implements NavBody {
        private NavPlayerState state = NavTestWorld.player(0, 64, 0);
        private NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(12), NavTestWorld.player(0, 64, 0));
        private int clears;
        private boolean inWater;
        private final List<Float> forwards = new ArrayList<>();

        @Override
        public void executeOnClientThread(Runnable task) {
            task.run();
        }

        @Override
        public NavSnapshot captureSnapshot(int maxDistance) {
            return snapshot;
        }

        @Override
        public NavPlayerState playerState() {
            return state;
        }

        @Override
        public String cancellationReason() {
            return cancellationReason(false);
        }

        @Override
        public String cancellationReason(boolean allowWater) {
            return inWater && !allowWater ? "water" : null;
        }

        @Override
        public dev.silian.client.nav.NavPlayer navPlayer() {
            return new ClientNavPlayer(
                    state.x(),
                    state.y(),
                    state.z(),
                    state.onGround(),
                    false,
                    false,
                    false,
                    false,
                    false);
        }

        @Override
        public void applyInput(float forward, float left, boolean jumping) {
            forwards.add(forward);
        }

        @Override
        public void lookToward(double x, double y, double z) {}

        @Override
        public void clearInput() {
            clears++;
        }

        @Override
        public boolean targetPresent(TreeTarget target) {
            return true;
        }
    }

    private static final class CountingPlanner implements NavigationPlanner {
        private final NavigationPlanner.PlanResult result;
        private int calls;

        private CountingPlanner(NavigationPlanner.PlanResult result) {
            this.result = result;
        }

        @Override
        public NavigationPlanner.PlanResult plan(NavSnapshot snapshot, String kind, int maxDistance, NavPoint point) {
            calls++;
            return result;
        }
    }
}
