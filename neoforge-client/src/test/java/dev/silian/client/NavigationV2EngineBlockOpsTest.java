package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavBlockOps;
import dev.silian.client.nav.NavCosts;
import dev.silian.client.nav.NavFollowerSettings;
import dev.silian.client.nav.NavGoal;
import dev.silian.client.nav.NavMove;
import dev.silian.client.nav.NavPath;
import dev.silian.client.nav.NavPathNode;
import dev.silian.client.nav.NavPlayer;
import dev.silian.client.nav.NavResult;
import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavStatus;
import dev.silian.client.nav.NavWorld;
import dev.silian.client.nav.OpResult;
import dev.silian.client.nav.OpState;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * M4b1b2 engine integration with a fake {@link NavBlockOps} and a mutable fake
 * snapshot. No Minecraft/NeoForge client is started.
 */
final class NavigationV2EngineBlockOpsTest {

    private static final NavPoint POINT = new NavPoint(1, 64, 0);
    private final AtomicLong now = new AtomicLong(1_000L);

    @Test
    void mineOperationPausesThenContinuesAndArrives() throws Exception {
        FakeWorld world = FakeWorld.mine();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.MINE, 10.0));
        FakePlanner planner = new FakePlanner(NavResult.found(path, 3, 1L));
        NavigationV2Engine engine = engine(body, planner, ops);

        engine.start("point", 16, POINT, false, "corr", config(true, false, 0));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        engine.onClientTick();

        assertEquals(1, ops.breakCalls);
        assertEquals(1, ops.lastX);
        assertEquals(64, ops.lastY);
        assertEquals(0, ops.lastZ);
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertNotNull(engine.status().blockOp());
        assertEquals("mine", engine.status().blockOp().kind());
        assertEquals("waiting", engine.status().blockOp().state());
        assertEquals(1, engine.status().blockOp().x());
        assertEquals(64, engine.status().blockOp().y());
        assertEquals(0, engine.status().blockOp().z());
        assertTrue(planner.lastSettings.allowBreak());
        assertFalse(planner.lastSettings.allowPlace());
        assertTrue(body.lastInput().forward() == 0.0F, "movement must pause during the operation");

        engine.onClientTick();
        engine.onClientTick();
        assertNotNull(engine.status().blockOp());
        assertEquals("done", engine.status().blockOp().state());
        engine.onMovementInput();
        assertTrue(body.inputs.stream().anyMatch(this::moves));

        body.state = NavTestWorld.player(1, 64, 0);
        engine.onClientTick();
        engine.onClientTick();
        assertEquals(NavigationStatus.ARRIVED, engine.status().state());
        assertNull(engine.status().error());
        assertTrue(body.factCaptures >= 1);
        assertTrue(body.liveCaptures >= 2, "preflight and post-DONE refresh must both capture");
        assertTrue(body.liveBoxContains(0, 64, 0));
        assertTrue(body.liveBoxContains(1, 64, 0));
    }

    @Test
    void placeOperationPausesThenContinuesAndArrives() throws Exception {
        FakeWorld world = FakeWorld.place();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, true);
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.PLACE, 20.0));
        FakePlanner planner = new FakePlanner(NavResult.found(path, 3, 1L));
        NavigationV2Engine engine = engine(body, planner, ops);

        engine.start("point", 16, POINT, false, "corr", config(false, true, 0));
        engine.onClientTick();
        engine.onClientTick();

        assertEquals(1, ops.placeCalls);
        assertEquals("place", engine.status().blockOp().kind());
        assertEquals("waiting", engine.status().blockOp().state());
        assertEquals(1, engine.status().blockOp().x());
        assertEquals(63, engine.status().blockOp().y(), "PLACE telemetry uses the placement cell");
        assertEquals(0, engine.status().blockOp().z());
        assertFalse(planner.lastSettings.allowBreak());
        assertTrue(planner.lastSettings.allowPlace());

        engine.onClientTick();
        engine.onClientTick();
        assertEquals("done", engine.status().blockOp().state());
        engine.onMovementInput();
        assertTrue(body.inputs.stream().anyMatch(this::moves));

        body.state = NavTestWorld.player(1, 64, 0);
        engine.onClientTick();
        engine.onClientTick();
        assertEquals(NavigationStatus.ARRIVED, engine.status().state());
    }

    @Test
    void rejectedOperationReplansWithTheBlockOperationReason() throws Exception {
        FakeWorld world = FakeWorld.mine();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        ops.startResult = OpResult.rejected("target_mismatch");
        NavPath minePath = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.MINE, 10.0));
        NavPath walkPath = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(0, 64, 1, NavMove.WALK, 4.633));
        NavigationV2Engine engine = engine(
                body,
                new FakePlanner(
                        NavResult.found(minePath, 3, 1L),
                        NavResult.found(walkPath, 3, 1L)),
                ops);

        engine.start("point", 16, POINT, false, "corr", config(true, false, 1));
        engine.onClientTick();
        engine.onClientTick();

        assertEquals(NavigationStatus.PLANNING, engine.status().state());
        assertEquals("block_op_rejected", engine.status().blockedReason());
        assertEquals(1, engine.status().replans());

        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        assertEquals(1, ops.breakCalls);
    }

    @Test
    void placeRollbackReplansWithThePlaceAckReason() throws Exception {
        FakeWorld world = FakeWorld.place();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, true);
        ops.startResult = OpResult.failed("place_rolled_back");
        NavPath placePath = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.PLACE, 20.0));
        NavPath walkPath = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(0, 64, 1, NavMove.WALK, 4.633));
        NavigationV2Engine engine = engine(
                body,
                new FakePlanner(
                        NavResult.found(placePath, 3, 1L),
                        NavResult.found(walkPath, 3, 1L)),
                ops);

        engine.start("point", 16, POINT, false, "corr", config(false, true, 1));
        engine.onClientTick();
        engine.onClientTick();

        assertEquals(NavigationStatus.PLANNING, engine.status().state());
        assertEquals("place_rolled_back", engine.status().blockedReason());
        assertEquals(1, engine.status().replans());
        assertNull(engine.status().blockOp());
    }

    @Test
    void placeRollbackWithoutReplansIsTheTerminalReason() throws Exception {
        FakeWorld world = FakeWorld.place();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, true);
        ops.startResult = OpResult.failed("place_rolled_back");
        NavPath placePath = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.PLACE, 20.0));
        NavigationV2Engine engine = engine(
                body, new FakePlanner(NavResult.found(placePath, 3, 1L)), ops);

        engine.start("point", 16, POINT, false, "corr", config(false, true, 0));
        engine.onClientTick();
        engine.onClientTick();

        assertEquals(NavigationStatus.STUCK, engine.status().state());
        assertEquals("place_rolled_back", engine.status().blockedReason());
        assertNull(engine.status().blockOp());
    }

    @Test
    void rejectedOperationWithoutReplansReportsBlockOpRejected() throws Exception {
        FakeWorld world = FakeWorld.mine();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        ops.startResult = OpResult.rejected("protected");
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.MINE, 10.0));
        NavigationV2Engine engine = engine(body, new FakePlanner(NavResult.found(path, 3, 1L)), ops);

        engine.start("point", 16, POINT, false, "corr", config(true, false, 0));
        engine.onClientTick();
        engine.onClientTick();

        assertEquals(NavigationStatus.STUCK, engine.status().state());
        assertEquals("block_op_rejected", engine.status().blockedReason());
        assertNull(engine.status().blockOp());
    }

    @Test
    void doneWithoutObservedWorldChangeFailsPostOperationRevalidation() throws Exception {
        FakeWorld world = FakeWorld.mine();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        ops.mutateWorld = false;
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.MINE, 10.0));
        NavigationV2Engine engine = engine(body, new FakePlanner(NavResult.found(path, 3, 1L)), ops);

        engine.start("point", 16, POINT, false, "corr", config(true, false, 0));
        engine.onClientTick();
        engine.onClientTick();
        engine.onClientTick();
        engine.onClientTick();

        assertEquals(NavigationStatus.STUCK, engine.status().state());
        assertEquals("revalidate_failed", engine.status().blockedReason());
        assertNull(engine.status().blockOp());
    }

    @Test
    void headMineTelemetryUsesTheActualMinedCell() throws Exception {
        FakeWorld world = FakeWorld.mineHead();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.MINE, 10.0));
        NavigationV2Engine engine = engine(body, new FakePlanner(NavResult.found(path, 3, 1L)), ops);

        engine.start("point", 16, POINT, false, "corr", config(true, false, 0));
        engine.onClientTick();
        engine.onClientTick();

        assertEquals(1, ops.breakCalls);
        assertEquals(65, engine.status().blockOp().y(), "MINE telemetry must name the head cell");
    }

    @Test
    void engineCancellationWhileWaitingStopsTheOperationAndClearsTelemetry() throws Exception {
        FakeWorld world = FakeWorld.mine();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.MINE, 10.0));
        NavigationV2Engine engine = engine(body, new FakePlanner(NavResult.found(path, 3, 1L)), ops);

        engine.start("point", 16, POINT, false, "corr", config(true, false, 0));
        engine.onClientTick();
        engine.onClientTick();
        assertEquals(1, ops.breakCalls);
        body.cancellation = "screen_open";

        engine.onClientTick();

        assertEquals(NavigationStatus.CANCELLED, engine.status().state());
        assertEquals(1, ops.cancelCalls);
        assertNull(engine.status().blockOp());
    }

    @Test
    void realAStarMineRouteReachesTheLiveAdapter() throws Exception {
        FakeWorld world = FakeWorld.mineCorridor();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        NavigationV2Engine engine = new NavigationV2Engine(
                body, Runnable::run, now::get, NavigationDiagnostics.NONE,
                NavV2PathPlanner.aStar());
        engine.setBlockOps(ops);

        engine.start("point", 16, new NavPoint(2, 64, 0), true, "corr", config(true, false, 0));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        engine.onClientTick();

        assertEquals(1, ops.breakCalls);
        assertEquals(1, ops.lastX);
        assertEquals(65, ops.lastY);
        assertEquals(0, ops.lastZ);
    }

    @Test
    void realAStarPlaceRouteReachesTheLiveAdapter() throws Exception {
        FakeWorld world = FakeWorld.placeCorridor();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, true);
        NavigationV2Engine engine = new NavigationV2Engine(
                body, Runnable::run, now::get, NavigationDiagnostics.NONE,
                NavV2PathPlanner.aStar());
        engine.setBlockOps(ops);

        engine.start("point", 16, new NavPoint(2, 64, 0), true, "corr", config(false, true, 0));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());
        engine.onClientTick();

        assertEquals(1, ops.placeCalls);
        assertEquals(1, ops.lastX);
        assertEquals(63, ops.lastY);
        assertEquals(0, ops.lastZ);
    }

    @Test
    void blockOperationTimeoutIsReportedAndTelemetryIsCleared() throws Exception {
        FakeWorld world = FakeWorld.mine();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        ops.complete = false;
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.MINE, 10.0));
        NavigationV2Engine engine = engine(body, new FakePlanner(NavResult.found(path, 3, 1L)), ops);

        engine.start("point", 16, POINT, false, "corr", config(true, false, 0));
        for (int tick = 0; tick < 130 && engine.isActive(); tick++) {
            engine.onClientTick();
        }

        assertEquals(NavigationStatus.STUCK, engine.status().state());
        assertEquals("block_op_timeout", engine.status().blockedReason());
        assertNull(engine.status().blockOp());
        assertTrue(ops.cancelCalls >= 1);
    }

    @Test
    void backplaceBacksOffWithSneakThenHoldsItThroughThePlacement() throws Exception {
        FakeWorld world = FakeWorld.backplace();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, true);
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(
                        1,
                        64,
                        0,
                        NavMove.BACKPLACE,
                        NavCosts.backplaceCost(0.0, 20.0)));
        NavigationV2Engine engine = engine(
                body, new FakePlanner(NavResult.found(path, 3, 1L)), ops);

        engine.start("point", 16, POINT, false, "corr",
                liveConfig(true, true));
        engine.onClientTick();
        assertEquals(NavigationStatus.NAVIGATING, engine.status().state());

        // The player is still hanging over the gap edge; the executor must ask
        // for a back-off instead of placing.
        body.state = new NavPlayerState(1.2, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        engine.onClientTick();
        assertEquals(0, ops.placeCalls, "no placement before the back-off");
        engine.onMovementInput();
        Input backoff = body.lastInput();
        assertTrue(backoff.sneak(), "backing off must hold the sneak key");
        assertTrue(moves(backoff), "backing off must move away from the edge");

        // The player backed off; the executor preflights and sends the support
        // placement. Sneak stays held while the operation is confirmed.
        body.state = NavTestWorld.player(0, 64, 0);
        engine.onClientTick();
        assertEquals(1, ops.placeCalls, ops.lastX + "," + ops.lastY + "," + ops.lastZ);
        assertEquals(1, ops.lastX);
        assertEquals(63, ops.lastY);
        assertEquals(0, ops.lastZ);
        engine.onMovementInput();
        Input hold = body.lastInput();
        assertTrue(hold.sneak(), "the sneak hold must survive the placement");
        assertFalse(moves(hold), "the player must not move while placing");

        engine.onClientTick();
        engine.onClientTick();
        assertEquals(1, ops.placeCalls);
        engine.onMovementInput();
        assertFalse(body.lastInput().sneak(),
                "sneak is released once the backplace operation is done");
    }

    @Test
    void stopCancelsTheInFlightOperation() throws Exception {
        FakeWorld world = FakeWorld.mine();
        FakeBody body = new FakeBody(world);
        FakeBlockOps ops = new FakeBlockOps(world, false);
        NavPath path = NavPath.of(
                new NavPathNode(0, 64, 0, null, 0.0),
                new NavPathNode(1, 64, 0, NavMove.MINE, 10.0));
        FakePlanner planner = new FakePlanner(NavResult.found(path, 3, 1L));
        NavigationV2Engine engine = engine(body, planner, ops);

        engine.start("point", 16, POINT, false, "corr", config(true, false, 0));
        engine.onClientTick();
        engine.onClientTick();
        assertEquals(1, ops.breakCalls);

        engine.stop();

        assertEquals(NavigationStatus.CANCELLED, engine.status().state());
        assertEquals(1, ops.cancelCalls);
        assertNull(engine.status().blockOp());
        assertTrue(body.clears >= 1);
    }

    private NavigationV2Engine engine(
            NavBody body, NavV2PathPlanner planner, NavBlockOps ops) {
        NavigationV2Engine engine = new NavigationV2Engine(
                body, Runnable::run, now::get, NavigationDiagnostics.NONE, planner);
        engine.setBlockOps(ops);
        return engine;
    }

    private static NavigationConfig config(
            boolean allowBreak, boolean allowPlace, int replanAttempts) {
        return new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                allowBreak,
                allowPlace,
                false,
                false,
                true,
                3,
                20_000,
                500,
                replanAttempts,
                false,
                1.0,
                20.0,
                true,
                16,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    private static NavigationConfig liveConfig(boolean allowPlace, boolean allowBackplace) {
        return new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                false,
                allowPlace,
                false,
                false,
                false,
                false,
                allowBackplace,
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

    private static final class FakePlanner implements NavV2PathPlanner {
        private final ArrayDeque<NavResult> results = new ArrayDeque<>();
        private int calls;
        private NavGoal lastGoal;
        private NavSettings lastSettings;

        private FakePlanner(NavResult... results) {
            Collections.addAll(this.results, results);
        }

        @Override
        public NavResult plan(
                NavWorld world,
                int startX,
                int startY,
                int startZ,
                NavGoal goal,
                NavSettings settings,
                boolean allowSupportedStart) {
            calls++;
            lastGoal = goal;
            lastSettings = settings;
            return results.size() > 1 ? results.pollFirst() : results.peekFirst();
        }
    }

    private static final class FakeBody implements NavBody {
        private final FakeWorld world;
        private NavPlayerState state = NavTestWorld.player(0, 64, 0);
        private final List<Input> inputs = new ArrayList<>();
        private int factCaptures;
        private int liveCaptures;
        private int clears;
        private String cancellation;
        private int liveMinX;
        private int liveMinY;
        private int liveMinZ;
        private int liveMaxX;
        private int liveMaxY;
        private int liveMaxZ;

        private FakeBody(FakeWorld world) {
            this.world = world;
        }

        private Input lastInput() {
            return inputs.isEmpty()
                    ? new Input(0.0F, 0.0F, false, false, false)
                    : inputs.get(inputs.size() - 1);
        }

        @Override
        public void executeOnClientThread(Runnable task) {
            task.run();
        }

        @Override
        public NavSnapshot captureSnapshot(int maxDistance) {
            return world.snapshot(state);
        }

        @Override
        public NavSnapshot captureSnapshot(int maxDistance, boolean captureBlockOperationFacts) {
            factCaptures++;
            return world.snapshot(state);
        }

        @Override
        public NavSnapshot captureLiveSnapshot(int maxDistance) {
            liveCaptures++;
            return world.snapshot(state);
        }

        @Override
        public NavSnapshot captureLiveSnapshot(
                int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            liveCaptures++;
            liveMinX = minX;
            liveMinY = minY;
            liveMinZ = minZ;
            liveMaxX = maxX;
            liveMaxY = maxY;
            liveMaxZ = maxZ;
            return world.snapshot(state);
        }

        private boolean liveBoxContains(int x, int y, int z) {
            return x >= liveMinX && x <= liveMaxX
                    && y >= liveMinY && y <= liveMaxY
                    && z >= liveMinZ && z <= liveMaxZ;
        }

        @Override
        public NavPlayerState playerState() {
            return state;
        }

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public String cancellationReason(boolean allowWater) {
            return cancellation;
        }

        @Override
        public NavPlayer navPlayer() {
            return new ClientNavPlayer(
                    state.x(), state.y(), state.z(), state.onGround(),
                    false, false, false, false, false);
        }

        @Override
        public void applyInput(float forward, float left, boolean jumping) {
            applyInput(forward, left, jumping, false);
        }

        @Override
        public void applyInput(float forward, float left, boolean jumping, boolean sprint) {
            applyInput(forward, left, jumping, sprint, false);
        }

        @Override
        public void applyInput(
                float forward, float left, boolean jumping, boolean sprint, boolean sneak) {
            inputs.add(new Input(forward, left, jumping, sprint, sneak));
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

    private boolean moves(Input input) {
        return Math.abs(input.forward()) > 0.5F || Math.abs(input.left()) > 0.5F;
    }

    private record Input(
            float forward, float left, boolean jumping, boolean sprint, boolean sneak) {}

    /**
     * Mutable client world used to model the server block update observed by the
     * live provider. Ground is solid at y&lt;64; the gap/destination overrides
     * are applied by the fake operations.
     */
    private static final class FakeWorld {
        private static final int RADIUS = 6;
        private static final int MIN_Y = 55;
        private static final int SIZE_Y = 20;
        private static final int GROUND = 63;
        private final List<Override> overrides = new ArrayList<>();
        private final boolean place;

        private FakeWorld(boolean place) {
            this.place = place;
        }

        private static FakeWorld mine() {
            FakeWorld world = new FakeWorld(false);
            world.set(1, 64, 0, NavBlockKind.SOLID, true, 10.0F);
            return world;
        }

        private static FakeWorld mineHead() {
            FakeWorld world = new FakeWorld(false);
            world.set(1, 65, 0, NavBlockKind.SOLID, true, 10.0F);
            return world;
        }

        private static FakeWorld mineCorridor() {
            FakeWorld world = new FakeWorld(false);
            for (int z = -RADIUS; z <= RADIUS; z++) {
                world.set(1, 65, z, NavBlockKind.SOLID, true, 10.0F);
            }
            return world;
        }

        private static FakeWorld place() {
            FakeWorld world = new FakeWorld(true);
            world.set(1, 63, 0, NavBlockKind.PASSABLE, false, 0.0F);
            return world;
        }

        private static FakeWorld backplace() {
            FakeWorld world = new FakeWorld(false);
            // A one-cell gap behind the source support: the destination support
            // is replaceable air and every non-source face is absent, so the
            // only placement face is the support behind the player.
            world.set(1, 63, 0, NavBlockKind.PASSABLE, false, 0.0F);
            world.set(1, 62, 0, NavBlockKind.AIR, false, 0.0F);
            world.set(2, 63, 0, NavBlockKind.AIR, false, 0.0F);
            world.set(1, 63, 1, NavBlockKind.AIR, false, 0.0F);
            world.set(1, 63, -1, NavBlockKind.AIR, false, 0.0F);
            return world;
        }

        private static FakeWorld placeCorridor() {
            FakeWorld world = new FakeWorld(true);
            // Depth 4 exceeds maxFallBlocks=3, so A* cannot simply drop into the
            // trench; the only way across is a PLACE bridge with a side support.
            for (int z = -RADIUS; z <= RADIUS; z++) {
                for (int y = 60; y <= 63; y++) {
                    world.set(1, y, z, NavBlockKind.PASSABLE, false, 0.0F);
                }
            }
            return world;
        }

        private void set(int x, int y, int z, NavBlockKind kind, boolean full, float speed) {
            Override override = new Override(x, y, z, kind, full, speed);
            overrides.removeIf(existing -> existing.samePosition(override));
            overrides.add(override);
        }

        private NavSnapshot snapshot(NavPlayerState player) {
            NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(
                    -RADIUS, MIN_Y, -RADIUS, RADIUS * 2 + 1, SIZE_Y, RADIUS * 2 + 1);
            for (int y = MIN_Y; y < MIN_Y + SIZE_Y; y++) {
                for (int x = -RADIUS; x <= RADIUS; x++) {
                    for (int z = -RADIUS; z <= RADIUS; z++) {
                        Cell cell = cellAt(x, y, z);
                        builder.set(x, y, z, cell.kind(), cell.kind() == NavBlockKind.SOLID
                                ? "minecraft:stone" : null);
                        int flags = cell.full()
                                ? NavCellFlags.FULL_BLOCK
                                : (cell.kind() == NavBlockKind.PASSABLE
                                        ? NavCellFlags.REPLACEABLE : 0);
                        builder.facts(x, y, z, flags, cell.speed());
                    }
                }
            }
            return new NavSnapshot(
                    builder.build(),
                    player,
                    NavHomeAnchor.none(),
                    NavEntityBoxes.empty(),
                    true);
        }

        private Cell cellAt(int x, int y, int z) {
            for (Override override : overrides) {
                if (override.x() == x && override.y() == y && override.z() == z) {
                    return new Cell(override.kind(), override.full(), override.speed());
                }
            }
            if (y < GROUND) {
                return new Cell(NavBlockKind.SOLID, true, 10.0F);
            }
            if (y == GROUND) {
                return new Cell(NavBlockKind.SOLID, true, 10.0F);
            }
            return new Cell(NavBlockKind.AIR, false, 0.0F);
        }

        private record Cell(NavBlockKind kind, boolean full, float speed) {}

        private record Override(
                int x, int y, int z, NavBlockKind kind, boolean full, float speed) {
            private boolean samePosition(Override other) {
                return x == other.x && y == other.y && z == other.z;
            }
        }
    }

    private static final class FakeBlockOps implements NavBlockOps {
        private final FakeWorld world;
        private final boolean place;
        private OpResult startResult = OpResult.accepted("accepted");
        private boolean mutateWorld = true;
        private boolean complete = true;
        private Pending pending;
        private int ticks;
        private int breakCalls;
        private int placeCalls;
        private int cancelCalls;
        private int lastX;
        private int lastY;
        private int lastZ;

        private FakeBlockOps(FakeWorld world, boolean place) {
            this.world = world;
            this.place = place;
        }

        @Override
        public OpResult breakBlock(int x, int y, int z) {
            breakCalls++;
            return start(false, x, y, z);
        }

        @Override
        public OpResult placeBlock(int x, int y, int z) {
            placeCalls++;
            return start(true, x, y, z);
        }

        private OpResult start(boolean placing, int x, int y, int z) {
            lastX = x;
            lastY = y;
            lastZ = z;
            if (startResult.state().isTerminal()) {
                return startResult;
            }
            pending = new Pending(placing, x, y, z);
            ticks = 0;
            return startResult;
        }

        @Override
        public OpResult poll() {
            if (pending == null) {
                return OpResult.failed("no_operation");
            }
            if (!complete) {
                return OpResult.accepted("running");
            }
            ticks++;
            if (ticks < 2) {
                return OpResult.accepted("running");
            }
            Pending completed = pending;
            pending = null;
            if (mutateWorld) {
                if (completed.place()) {
                    world.set(completed.x(), completed.y(), completed.z(),
                            NavBlockKind.SOLID, true, 10.0F);
                } else {
                    world.set(completed.x(), completed.y(), completed.z(),
                            NavBlockKind.AIR, false, 0.0F);
                }
            }
            return OpResult.done("done");
        }

        @Override
        public boolean isBusy() {
            return pending != null;
        }

        @Override
        public void cancel() {
            cancelCalls++;
            pending = null;
            ticks = 0;
        }

        private record Pending(boolean place, int x, int y, int z) {}
    }
}
