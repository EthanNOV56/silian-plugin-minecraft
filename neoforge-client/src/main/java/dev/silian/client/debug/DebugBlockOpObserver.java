package dev.silian.client.debug;

/**
 * Lifecycle hook installed on the live {@code MinecraftNavBlockOps} adapter.
 * Both methods are called on the client tick thread and must never throw into
 * navigation; the recorder contains every failure and ignores the hook while
 * no session is active.
 */
public interface DebugBlockOpObserver {

    /**
     * Called after the adapter's preflight accepted the operation and before
     * the underlying break/place controller starts.
     *
     * @param kind {@code "break"} or {@code "place"}
     * @param blockId registry id of the target block (break) or placed block (place)
     */
    void onPrediction(String kind, int x, int y, int z, String blockId);

    /**
     * Called once the adapter cleared its pending operation.
     *
     * @param ok adapter result is {@code DONE}
     * @param reason adapter token such as {@code place_confirmed} or {@code place_rolled_back}
     * @param stableTicks consecutive stable ticks observed by the adapter (place only)
     */
    void onSettled(
            String kind, int x, int y, int z, String blockId, boolean ok, String reason, int stableTicks);
}
