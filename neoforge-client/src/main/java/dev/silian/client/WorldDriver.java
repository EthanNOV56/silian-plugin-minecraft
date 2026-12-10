package dev.silian.client;

/**
 * Minecraft-facing operations for the singleplayer opener. Preflight and load
 * methods must run on the client thread; callers reach that thread through
 * {@link #executeOnClientThread(Runnable)}.
 */
interface WorldDriver {
    void executeOnClientThread(Runnable task);

    /** Must run on the client thread. */
    WorldGameState gameState() throws ClientException;

    /** Checks the existing world, lock and level data, and keeps the access lock. */
    WorldPrepared prepare(String worldId) throws ClientException;

    /** Blocking {@code loadWorldStem} + {@code doWorldLoad}; on success ownership transfers. */
    void load(WorldPrepared prepared) throws ClientException;

    /** Idempotent cleanup for a prepared world that was not successfully loaded. */
    void close(WorldPrepared prepared);
}
