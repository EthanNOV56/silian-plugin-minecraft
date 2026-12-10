package dev.silian.client;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/**
 * Single-flight state machine for opening the configured existing singleplayer
 * world.
 *
 * <p>Preflight (title/multiplayer guard, path/lock/level-data validation) runs on
 * the client thread and may block the RPC caller only for that check. The
 * blocking {@code doWorldLoad} is then queued on the client thread, and the RPC
 * call returns 202 while the state remains {@code opening}. The render/RPC
 * threads never perform the world load.
 */
final class SingleplayerController {
    static final long PREFLIGHT_TIMEOUT_MS = 4_000L;

    private final WorldDriver driver;
    private final WorldConfig config;
    private final String configError;
    private final LongSupplier clock;
    private final Object lock = new Object();

    private String state;
    private String id;
    private String name;
    private String error;
    private boolean timedOut;
    private long startedAtNanos;
    private long elapsedMs;
    private WorldGameState gameState = WorldGameState.empty();
    private Attempt attempt;

    SingleplayerController(WorldDriver driver, WorldConfig config, String configError) {
        this(driver, config, configError, System::nanoTime);
    }

    SingleplayerController(WorldDriver driver, WorldConfig config, String configError, LongSupplier clock) {
        if (driver == null || config == null || clock == null) {
            throw new NullPointerException("driver, config and clock are required");
        }
        this.driver = driver;
        this.config = config;
        this.configError = configError;
        this.clock = clock;
        if (configError != null) {
            state = WorldStatus.FAILED;
            error = "invalid_world_config";
        } else if (!config.enabled()) {
            state = WorldStatus.DISABLED;
        } else {
            state = WorldStatus.IDLE;
            id = config.defaultWorldId();
        }
    }

    WorldStatus status() {
        synchronized (lock) {
            return new WorldStatus(
                    state,
                    derivedModeLocked(),
                    id,
                    name,
                    gameState.playerPresent(),
                    gameState.paused(),
                    error,
                    elapsedLocked(clock.getAsLong()),
                    timedOut,
                    gameState.published());
        }
    }

    /**
     * Opens the configured default world. Kept for callers/tests that do not
     * pass an alias or id.
     */
    WorldStatus open() throws Exception {
        return open(null);
    }

    /**
     * Accepts the request, performs the client-thread preflight synchronously,
     * then queues the blocking load and returns immediately. A second request
     * while opening/waiting/loaded is rejected with 409. {@code requested} is
     * an optional configured alias or allowlisted world id; null/blank means
     * the configured default. This only opens an existing world.
     */
    WorldStatus open(String requested) throws Exception {
        Attempt next;
        String resolvedWorldId;
        synchronized (lock) {
            if (configError != null) {
                throw new ClientException(422, "invalid_world_config", "The singleplayer world configuration is invalid");
            }
            if (!config.enabled()) {
                throw new ClientException(403, "world_disabled", "Singleplayer world opening is disabled");
            }
            WorldConfig.ResolveResult resolved = config.resolveRequest(requested);
            if (!resolved.success()) {
                int status = switch (resolved.error()) {
                    case "world_not_found" -> 404;
                    case "world_not_allowed" -> 403;
                    default -> 400;
                };
                throw new ClientException(
                        status, resolved.error(), "The requested singleplayer world is not allowed");
            }
            resolvedWorldId = resolved.worldId();
            if (WorldStatus.OPENING.equals(state)) {
                throw new ClientException(409, "world_busy", "A singleplayer world open is already in progress");
            }
            if (WorldStatus.WAITING_PLAYER.equals(state) || WorldStatus.LOADED.equals(state)) {
                throw new ClientException(409, "already_loaded", "A singleplayer world is already loaded");
            }
            if (gameState.singleplayerLoaded()) {
                state = WorldStatus.LOADED;
                id = null;
                name = null;
                error = null;
                timedOut = false;
                elapsedMs = 0;
                throw new ClientException(409, "already_loaded", "A singleplayer world is already loaded");
            }
            if (gameState.playerPresent()
                    || gameState.levelPresent()
                    || gameState.connectionPresent()
                    || gameState.connectingScreen()) {
                throw new ClientException(409, "world_busy", "Disconnect the current world before opening a singleplayer world");
            }
            state = WorldStatus.OPENING;
            id = resolvedWorldId;
            name = null;
            error = null;
            timedOut = false;
            startedAtNanos = clock.getAsLong();
            elapsedMs = 0;
            next = new Attempt(resolvedWorldId);
            attempt = next;
        }

        CompletableFuture<Preflight> preflight = new CompletableFuture<>();
        try {
            driver.executeOnClientThread(() -> preflight(next, preflight));
        } catch (Throwable throwable) {
            synchronized (lock) {
                if (attempt == next && WorldStatus.OPENING.equals(state)) {
                    failLocked("world_unavailable", false);
                    attempt = null;
                }
            }
            throw new ClientException(503, "world_unavailable", "The client could not schedule the world check");
        }

        Preflight checked;
        try {
            checked = preflight.get(PREFLIGHT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            synchronized (lock) {
                next.cancelled = true;
                if (attempt == next && WorldStatus.OPENING.equals(state)) {
                    failLocked("world_open_timeout", true);
                    attempt = null;
                }
            }
            preflight.thenAccept(result -> closePrepared(result == null ? null : result.prepared()));
            throw new ClientException(504, "world_open_timeout", "The client did not finish the world preflight in time");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            synchronized (lock) {
                next.cancelled = true;
                if (attempt == next && WorldStatus.OPENING.equals(state)) {
                    failLocked("world_unavailable", false);
                    attempt = null;
                }
            }
            preflight.thenAccept(result -> closePrepared(result == null ? null : result.prepared()));
            throw new ClientException(503, "world_unavailable", "The world open request was interrupted");
        } catch (ExecutionException exception) {
            ClientException cause = unwrap(exception.getCause());
            synchronized (lock) {
                if (attempt == next && WorldStatus.OPENING.equals(state)) {
                    next.cancelled = true;
                    if ("world_busy".equals(cause.code())) {
                        state = WorldStatus.IDLE;
                        id = config.defaultWorldId();
                        name = null;
                        error = null;
                        timedOut = false;
                        elapsedMs = 0;
                    } else if ("already_loaded".equals(cause.code())) {
                        state = WorldStatus.LOADED;
                        id = null;
                        name = null;
                        error = null;
                        timedOut = false;
                        elapsedMs = 0;
                    } else {
                        failLocked(cause.code(), false);
                    }
                    attempt = null;
                }
            }
            throw cause;
        }

        WorldPrepared prepared = checked.prepared();
        synchronized (lock) {
            if (next.cancelled || attempt != next || !WorldStatus.OPENING.equals(state)) {
                // The preflight result arrived after a timeout/cancellation.
            } else {
                attempt.prepared = prepared;
                gameState = checked.gameState();
                name = prepared.name();
                prepared = null;
            }
        }
        if (prepared != null) {
            closePrepared(prepared);
            throw new ClientException(503, "world_unavailable", "The world open was cancelled");
        }

        try {
            driver.executeOnClientThread(() -> load(next));
        } catch (Throwable throwable) {
            WorldPrepared owned;
            synchronized (lock) {
                owned = next.prepared;
                next.prepared = null;
                if (attempt == next) {
                    failLocked("world_unavailable", false);
                    attempt = null;
                }
            }
            closePrepared(owned);
            throw new ClientException(503, "world_unavailable", "The client could not start the world load");
        }
        return status();
    }

    /** ClientTickEvent.Post: update cached state and enforce waiting timeouts without interrupting. */
    void onClientTick() {
        WorldGameState current;
        try {
            current = driver.gameState();
        } catch (Throwable throwable) {
            return;
        }
        WorldPrepared close = null;
        synchronized (lock) {
            gameState = current;
            long now = clock.getAsLong();
            if (WorldStatus.OPENING.equals(state)) {
                if (timeoutExceededLocked(now)) {
                    failLocked("world_open_timeout", true);
                    if (attempt != null) {
                        attempt.cancelled = true;
                        close = attempt.prepared;
                        attempt.prepared = null;
                    }
                    attempt = null;
                }
            } else if (WorldStatus.WAITING_PLAYER.equals(state)) {
                if (timeoutExceededLocked(now)) {
                    failLocked("world_open_timeout", true);
                    attempt = null;
                } else if (current.singleplayerLoaded()
                        && current.playerPresent()
                        && current.levelPresent()
                        && current.screenNull()) {
                    long elapsed = elapsedSinceStart(now);
                    state = WorldStatus.LOADED;
                    error = null;
                    timedOut = false;
                    elapsedMs = elapsed;
                    attempt = null;
                } else if (!current.singleplayerLoaded() && !current.connectionPresent() && !current.levelPresent()) {
                    state = WorldStatus.IDLE;
                    id = config.defaultWorldId();
                    name = null;
                    error = null;
                    timedOut = false;
                    elapsedMs = 0;
                    attempt = null;
                }
            } else if (WorldStatus.LOADED.equals(state)) {
                if (!current.singleplayerLoaded()) {
                    state = WorldStatus.IDLE;
                    id = config.defaultWorldId();
                    name = null;
                    error = null;
                    timedOut = false;
                    elapsedMs = 0;
                    attempt = null;
                }
            } else if (WorldStatus.IDLE.equals(state) && current.singleplayerLoaded()) {
                state = WorldStatus.LOADED;
                id = null;
                name = null;
                error = null;
                timedOut = false;
                elapsedMs = 0;
            }
        }
        if (close != null) {
            closePrepared(close);
        }
    }

    /**
     * Logout callback. The internal disconnect performed by {@code doWorldLoad}
     * must not cancel the opening state, so only a completed/loading world is
     * reset here.
     */
    void onDisconnected() {
        synchronized (lock) {
            if (WorldStatus.WAITING_PLAYER.equals(state) || WorldStatus.LOADED.equals(state)) {
                state = WorldStatus.IDLE;
                id = config.defaultWorldId();
                name = null;
                error = null;
                timedOut = false;
                elapsedMs = 0;
                attempt = null;
            }
        }
    }

    /** Prevents /v1/connect from replacing an opening/loaded singleplayer world. */
    boolean blocksServerConnect() {
        synchronized (lock) {
            return WorldStatus.OPENING.equals(state)
                    || WorldStatus.WAITING_PLAYER.equals(state)
                    || WorldStatus.LOADED.equals(state)
                    || gameState.singleplayerLoaded();
        }
    }

    private void preflight(Attempt current, CompletableFuture<Preflight> result) {
        WorldPrepared prepared = null;
        try {
            if (current.cancelled) {
                throw new ClientException(503, "world_unavailable", "The world open was cancelled");
            }
            WorldGameState game = driver.gameState();
            if (game.singleplayerLoaded()) {
                throw new ClientException(409, "already_loaded", "A singleplayer world is already loaded");
            }
            if (game.playerPresent() || game.levelPresent() || game.connectionPresent() || game.connectingScreen()) {
                throw new ClientException(409, "world_busy", "Disconnect the current world before opening a singleplayer world");
            }
            prepared = driver.prepare(current.worldId);
            if (current.cancelled) {
                throw new ClientException(503, "world_unavailable", "The world open was cancelled");
            }
            if (!result.complete(new Preflight(game, prepared))) {
                throw new ClientException(503, "world_unavailable", "The world open was cancelled");
            }
            prepared = null;
        } catch (Throwable throwable) {
            result.completeExceptionally(throwable);
        } finally {
            if (prepared != null) {
                closePrepared(prepared);
            }
        }
    }

    private void load(Attempt current) {
        WorldPrepared prepared;
        boolean run;
        synchronized (lock) {
            prepared = current.prepared;
            current.prepared = null;
            run = !current.cancelled
                    && attempt == current
                    && WorldStatus.OPENING.equals(state);
        }
        if (!run || prepared == null || current.cancelled) {
            closePrepared(prepared);
            return;
        }

        try {
            driver.load(prepared);
            synchronized (lock) {
                if (attempt == current) {
                    long elapsed = elapsedSinceStart(clock.getAsLong());
                    state = WorldStatus.WAITING_PLAYER;
                    error = null;
                    timedOut = false;
                    elapsedMs = elapsed;
                    current.prepared = null;
                }
            }
        } catch (Throwable throwable) {
            ClientException failure = unwrap(throwable);
            synchronized (lock) {
                if (attempt == current) {
                    failLocked(failure.code(), false);
                    attempt = null;
                }
                current.prepared = null;
            }
            closePrepared(prepared);
        }
    }

    private void failLocked(String code, boolean timeout) {
        long elapsed = elapsedSinceStart(clock.getAsLong());
        state = WorldStatus.FAILED;
        error = code;
        timedOut = timeout;
        elapsedMs = elapsed;
    }

    private long elapsedSinceStart(long now) {
        if (startedAtNanos == 0L) {
            return 0L;
        }
        return Math.max(0L, (now - startedAtNanos) / 1_000_000L);
    }

    private long elapsedLocked(long now) {
        if (WorldStatus.OPENING.equals(state) || WorldStatus.WAITING_PLAYER.equals(state)) {
            return elapsedSinceStart(now);
        }
        return elapsedMs;
    }

    private boolean timeoutExceededLocked(long now) {
        return startedAtNanos != 0L
                && now - startedAtNanos >= TimeUnit.MILLISECONDS.toNanos(config.openTimeoutMs());
    }

    private String derivedModeLocked() {
        if (WorldStatus.OPENING.equals(state)
                || WorldStatus.WAITING_PLAYER.equals(state)
                || WorldStatus.LOADED.equals(state)) {
            return StatusProjection.SINGLEPLAYER;
        }
        if (gameState.singleplayerLoaded()) {
            return StatusProjection.SINGLEPLAYER;
        }
        return gameState.mode();
    }

    private void closePrepared(WorldPrepared prepared) {
        if (prepared == null) {
            return;
        }
        try {
            driver.executeOnClientThread(() -> driver.close(prepared));
        } catch (Throwable throwable) {
            try {
                driver.close(prepared);
            } catch (Throwable ignored) {
                // Best-effort cleanup; the original response is already on its way.
            }
        }
    }

    private static ClientException unwrap(Throwable throwable) {
        if (throwable instanceof ClientException clientException) {
            return clientException;
        }
        return new ClientException(500, "world_open_failed", "The singleplayer world could not be opened");
    }

    private record Preflight(WorldGameState gameState, WorldPrepared prepared) {}

    private static final class Attempt {
        private final String worldId;
        private WorldPrepared prepared;
        private volatile boolean cancelled;

        private Attempt(String worldId) {
            this.worldId = worldId;
        }
    }
}
