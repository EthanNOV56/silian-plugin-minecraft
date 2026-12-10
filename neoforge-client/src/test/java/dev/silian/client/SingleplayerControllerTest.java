package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class SingleplayerControllerTest {
    private static final long TIMEOUT_MS = 1_000L;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    void happyPathWaitsForPlayerThenReportsLoaded() throws Exception {
        FakeDriver driver = new FakeDriver();
        AtomicLong now = new AtomicLong(1_000_000_000L);
        SingleplayerController controller = controller(driver, now);

        WorldStatus opened = controller.open();

        assertEquals(WorldStatus.WAITING_PLAYER, opened.state());
        assertEquals("singleplayer", opened.mode());
        assertEquals("world-a", opened.id());
        assertEquals("World world-a", opened.name());
        assertFalse(opened.playerPresent());
        assertEquals(1, driver.loadCalls);
        assertEquals(0, driver.closeCalls);
        assertNotNull(driver.prepared);
        assertTrue(driver.prepared.transferred);

        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(25));
        driver.state = new WorldGameState(
                true, true, false, true, true, true, true, null, "singleplayer", false);
        controller.onClientTick();

        WorldStatus loaded = controller.status();
        assertEquals(WorldStatus.LOADED, loaded.state());
        assertEquals("singleplayer", loaded.mode());
        assertTrue(loaded.playerPresent());
        assertTrue(loaded.paused());
        assertTrue(loaded.published());
        assertEquals(25L, loaded.elapsedMs());
        assertEquals(0, driver.closeCalls, "successful loads must not close access");

        ClientException duplicate = assertThrows(ClientException.class, controller::open);
        assertEquals(409, duplicate.httpStatus());
        assertEquals("already_loaded", duplicate.code());
    }

    @Test
    void duplicateOpenWhileOpeningIsRejected() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.prepareEntered = new CountDownLatch(1);
        driver.prepareRelease = new CountDownLatch(1);
        SingleplayerController controller = controller(driver, new AtomicLong());

        Future<WorldStatus> first = executor.submit(() -> controller.open());
        assertTrue(driver.prepareEntered.await(2, TimeUnit.SECONDS));

        ClientException duplicate = assertThrows(ClientException.class, controller::open);
        assertEquals(409, duplicate.httpStatus());
        assertEquals("world_busy", duplicate.code());

        driver.prepareRelease.countDown();
        assertEquals(WorldStatus.WAITING_PLAYER, first.get(2, TimeUnit.SECONDS).state());
    }

    @Test
    void multiplayerBusyAndAlreadyLoadedAreRejectedBeforePreparation() throws Exception {
        FakeDriver busyDriver = new FakeDriver();
        busyDriver.state = new WorldGameState(
                true, true, true, false, false, false, false, "PauseScreen", "multiplayer", false);
        SingleplayerController busy = controller(busyDriver, new AtomicLong());
        ClientException busyError = assertThrows(ClientException.class, busy::open);
        assertEquals(409, busyError.httpStatus());
        assertEquals("world_busy", busyError.code());
        assertEquals(0, busyDriver.prepareCalls);
        assertEquals(WorldStatus.IDLE, busy.status().state());

        FakeDriver loadedDriver = new FakeDriver();
        loadedDriver.state = new WorldGameState(
                true, true, true, true, true, true, true, null, "singleplayer", false);
        SingleplayerController loaded = controller(loadedDriver, new AtomicLong());
        ClientException loadedError = assertThrows(ClientException.class, loaded::open);
        assertEquals(409, loadedError.httpStatus());
        assertEquals("already_loaded", loadedError.code());
        assertEquals(0, loadedDriver.prepareCalls);
        assertEquals(WorldStatus.LOADED, loaded.status().state());
    }

    @Test
    void connectScreenInProgressIsTreatedAsBusy() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.state = new WorldGameState(
                false, false, false, false, false, false, false, "ConnectScreen", "multiplayer", true);
        SingleplayerController controller = controller(driver, new AtomicLong());
        ClientException busy = assertThrows(ClientException.class, controller::open);
        assertEquals(409, busy.httpStatus());
        assertEquals("world_busy", busy.code());
        assertEquals(0, driver.prepareCalls);
    }

    @Test
    void preparationErrorsBecomeFailedStatusWithoutLeakingPaths() throws Exception {
        List<ClientException> failures = List.of(
                new ClientException(404, "world_not_found", "The configured world does not exist"),
                new ClientException(403, "world_symlink_forbidden", "Symbolic links are not allowed"),
                new ClientException(423, "world_locked", "The world is locked"),
                new ClientException(422, "world_corrupt", "The world is unreadable"),
                new ClientException(422, "world_incompatible", "The world is incompatible"));
        for (ClientException failure : failures) {
            FakeDriver driver = new FakeDriver();
            driver.prepareFailure = failure;
            SingleplayerController controller = controller(driver, new AtomicLong());
            ClientException thrown = assertThrows(ClientException.class, controller::open);
            assertEquals(failure.httpStatus(), thrown.httpStatus());
            assertEquals(failure.code(), thrown.code());
            WorldStatus status = controller.status();
            assertEquals(WorldStatus.FAILED, status.state());
            assertEquals(failure.code(), status.error());
            assertFalse(status.error().contains("/"));
            assertEquals(1, driver.prepareCalls);
            assertEquals(0, driver.closeCalls);
        }
    }

    @Test
    void loadFailureClosesPreparedWorld() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.deferLoad = true;
        driver.loadFailure = new ClientException(500, "world_open_failed", "The world could not be loaded");
        SingleplayerController controller = controller(driver, new AtomicLong());

        WorldStatus opening = controller.open();
        assertEquals(WorldStatus.OPENING, opening.state());
        driver.runDeferred();

        WorldStatus failed = controller.status();
        assertEquals(WorldStatus.FAILED, failed.state());
        assertEquals("world_open_failed", failed.error());
        assertEquals(1, driver.loadCalls);
        assertEquals(1, driver.closeCalls);
        assertTrue(driver.prepared.closed);
        assertFalse(driver.prepared.transferred);
    }

    @Test
    void waitingForPlayerTimesOutWithoutTouchingTheWorld() throws Exception {
        FakeDriver driver = new FakeDriver();
        AtomicLong now = new AtomicLong(1_000_000_000L);
        SingleplayerController controller = controller(driver, now);
        assertEquals(WorldStatus.WAITING_PLAYER, controller.open().state());

        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS + 1));
        controller.onClientTick();

        WorldStatus timedOut = controller.status();
        assertEquals(WorldStatus.FAILED, timedOut.state());
        assertEquals("world_open_timeout", timedOut.error());
        assertTrue(timedOut.timedOut());
        assertEquals(TIMEOUT_MS + 1, timedOut.elapsedMs());
        assertEquals(0, driver.closeCalls, "a loaded world must not be closed by a player timeout");
    }

    @Test
    void openingTimeoutCancelsQueuedLoadAndClosesPreparedWorld() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.deferLoad = true;
        AtomicLong now = new AtomicLong(1_000_000_000L);
        SingleplayerController controller = controller(driver, now);

        WorldStatus opening = controller.open();
        assertEquals(WorldStatus.OPENING, opening.state());
        assertEquals(0, driver.loadCalls);
        assertNotNull(driver.prepared);

        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS + 1));
        controller.onClientTick();
        driver.runDeferred();

        WorldStatus failed = controller.status();
        assertEquals(WorldStatus.FAILED, failed.state());
        assertEquals("world_open_timeout", failed.error());
        assertTrue(failed.timedOut());
        assertEquals(0, driver.loadCalls);
        assertEquals(1, driver.closeCalls);
        assertTrue(driver.prepared.closed);
    }

    @Test
    void disconnectOnlyResetsCompletedOrWaitingWorlds() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.deferLoad = true;
        SingleplayerController controller = controller(driver, new AtomicLong());
        assertEquals(WorldStatus.OPENING, controller.open().state());
        controller.onDisconnected();
        assertEquals(WorldStatus.OPENING, controller.status().state(), "doWorldLoad's internal disconnect must not cancel opening");

        driver.runDeferred();
        assertEquals(WorldStatus.WAITING_PLAYER, controller.status().state());
        controller.onDisconnected();
        assertEquals(WorldStatus.IDLE, controller.status().state());
    }

    @Test
    void openResolvesAliasAndDirectId() throws Exception {
        FakeDriver driver = new FakeDriver();
        SingleplayerController controller = aliasController(driver, new AtomicLong(1_000_000_000L));

        WorldStatus opened = controller.open(" MAIN ");
        assertEquals(WorldStatus.WAITING_PLAYER, opened.state());
        assertEquals("world-a", opened.id());
        assertEquals("World world-a", opened.name());
        assertNotNull(driver.prepared);
        assertEquals("world-a", driver.prepared.id());
        assertEquals(1, driver.loadCalls);

        driver.state = WorldGameState.empty();
        controller.onClientTick();
        assertEquals(WorldStatus.IDLE, controller.status().state());

        WorldStatus direct = controller.open("world-a");
        assertEquals("world-a", direct.id());
        assertEquals(2, driver.prepareCalls);
    }

    @Test
    void unknownDisallowedAndMalformedWorldsFailBeforePreparation() throws Exception {
        FakeDriver driver = new FakeDriver();
        SingleplayerController controller = aliasController(driver, new AtomicLong());

        ClientException unknown = assertThrows(ClientException.class, () -> controller.open("unknown"));
        assertEquals(403, unknown.httpStatus());
        assertEquals("world_not_allowed", unknown.code());

        ClientException notAllowed = assertThrows(ClientException.class, () -> controller.open("world-b"));
        assertEquals(403, notAllowed.httpStatus());
        assertEquals("world_not_allowed", notAllowed.code());

        ClientException malformed = assertThrows(ClientException.class, () -> controller.open("a/b"));
        assertEquals(400, malformed.httpStatus());
        assertEquals("invalid_world", malformed.code());

        assertEquals(0, driver.prepareCalls);
        assertEquals(WorldStatus.IDLE, controller.status().state());
    }

    @Test
    void aliasOpenConflictsWithInFlightOpen() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.prepareEntered = new CountDownLatch(1);
        driver.prepareRelease = new CountDownLatch(1);
        SingleplayerController controller = aliasController(driver, new AtomicLong());

        Future<WorldStatus> first = executor.submit(() -> controller.open("main"));
        assertTrue(driver.prepareEntered.await(2, TimeUnit.SECONDS));
        ClientException busy = assertThrows(ClientException.class, () -> controller.open("world-a"));
        assertEquals(409, busy.httpStatus());
        assertEquals("world_busy", busy.code());
        driver.prepareRelease.countDown();
        assertEquals(WorldStatus.WAITING_PLAYER, first.get(2, TimeUnit.SECONDS).state());
    }

    @Test
    void configDisabledAndInvalidHaveDistinctErrors() throws Exception {
        SingleplayerController disabled = new SingleplayerController(
                new FakeDriver(), WorldConfig.disabled(), null, System::nanoTime);
        assertEquals(WorldStatus.DISABLED, disabled.status().state());
        ClientException disabledError = assertThrows(ClientException.class, disabled::open);
        assertEquals(403, disabledError.httpStatus());
        assertEquals("world_disabled", disabledError.code());

        SingleplayerController invalid = new SingleplayerController(
                new FakeDriver(), WorldConfig.disabled(), "invalid_world_config", System::nanoTime);
        assertEquals(WorldStatus.FAILED, invalid.status().state());
        assertEquals("invalid_world_config", invalid.status().error());
        ClientException invalidError = assertThrows(ClientException.class, invalid::open);
        assertEquals(422, invalidError.httpStatus());
        assertEquals("invalid_world_config", invalidError.code());
    }

    @Test
    void serverConnectIsBlockedExactlyWhileSingleplayerIsActive() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.deferLoad = true;
        SingleplayerController controller = controller(driver, new AtomicLong());
        assertFalse(controller.blocksServerConnect());

        controller.open();
        assertTrue(controller.blocksServerConnect(), "opening must block /v1/connect");
        driver.runDeferred();
        assertTrue(controller.blocksServerConnect(), "waiting_player must block /v1/connect");

        driver.state = new WorldGameState(
                true, true, false, true, true, true, true, null, "singleplayer", false);
        controller.onClientTick();
        assertEquals(WorldStatus.LOADED, controller.status().state());
        assertTrue(controller.blocksServerConnect(), "loaded must block /v1/connect");

        controller.onDisconnected();
        driver.state = WorldGameState.empty();
        controller.onClientTick();
        assertFalse(controller.blocksServerConnect());
    }

    private static SingleplayerController controller(FakeDriver driver, AtomicLong now) {
        WorldConfig config = new WorldConfig(true, List.of("world-a"), "world-a", TIMEOUT_MS);
        return new SingleplayerController(driver, config, null, now::get);
    }

    private static SingleplayerController aliasController(FakeDriver driver, AtomicLong now) {
        WorldConfig config = new WorldConfig(
                true, List.of("world-a"), "world-a", TIMEOUT_MS, java.util.Map.of("main", "world-a"));
        return new SingleplayerController(driver, config, null, now::get);
    }

    private static final class FakeDriver implements WorldDriver {
        private volatile WorldGameState state = WorldGameState.empty();
        private ClientException prepareFailure;
        private ClientException loadFailure;
        private boolean deferLoad;
        private boolean deferNext;
        private final List<Runnable> deferred = new ArrayList<>();
        private CountDownLatch prepareEntered;
        private CountDownLatch prepareRelease;
        private int prepareCalls;
        private int loadCalls;
        private int closeCalls;
        private FakePrepared prepared;

        @Override
        public void executeOnClientThread(Runnable task) {
            synchronized (this) {
                if (deferNext) {
                    deferNext = false;
                    deferred.add(task);
                    return;
                }
            }
            task.run();
        }

        @Override
        public WorldGameState gameState() {
            return state;
        }

        @Override
        public WorldPrepared prepare(String worldId) throws ClientException {
            prepareCalls++;
            if (prepareEntered != null) {
                prepareEntered.countDown();
                try {
                    if (!prepareRelease.await(2, TimeUnit.SECONDS)) {
                        throw new ClientException(503, "world_unavailable", "test prepare gate timed out");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new ClientException(503, "world_unavailable", "test prepare interrupted");
                }
            }
            if (prepareFailure != null) {
                throw prepareFailure;
            }
            prepared = new FakePrepared(worldId, "World " + worldId);
            synchronized (this) {
                deferNext = deferLoad;
            }
            return prepared;
        }

        @Override
        public void load(WorldPrepared prepared) throws ClientException {
            loadCalls++;
            if (loadFailure != null) {
                throw loadFailure;
            }
            ((FakePrepared) prepared).transferred = true;
        }

        @Override
        public void close(WorldPrepared prepared) {
            closeCalls++;
            ((FakePrepared) prepared).closed = true;
        }

        private void runDeferred() {
            List<Runnable> tasks;
            synchronized (this) {
                tasks = new ArrayList<>(deferred);
                deferred.clear();
            }
            tasks.forEach(Runnable::run);
        }
    }

    private static final class FakePrepared implements WorldPrepared {
        private final String id;
        private final String name;
        private boolean closed;
        private boolean transferred;

        private FakePrepared(String id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
