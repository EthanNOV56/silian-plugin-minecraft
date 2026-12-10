package dev.silian.client.debug;

/**
 * No-throw observer helpers for the owner-facing explicit block operations
 * ({@code /v1/block/break|place}) and any other code that wants to feed the
 * D1 prediction chain without depending on recorder internals.
 *
 * <p>The navigation adapter has its own equivalent wrappers; these helpers are
 * deliberately tiny so the explicit RPC path can register the same
 * prediction/confirmed/stable(12)/rollback chain with one line. Observer
 * failures are contained here and can never reach the block-operation
 * controller.
 */
public final class DebugBlockOpHooks {
    private DebugBlockOpHooks() {}

    /** Called after the explicit operation passed the controller preflight. */
    public static void prediction(
            DebugBlockOpObserver observer, String kind, int x, int y, int z, String blockId) {
        if (observer == null) {
            return;
        }
        try {
            observer.onPrediction(kind, x, y, z, blockId);
        } catch (RuntimeException ignored) {
            // Debug observation must never affect the operation.
        }
    }

    /** Reports a rejected/immediately failed explicit operation. */
    public static void settled(
            DebugBlockOpObserver observer,
            String kind,
            int x,
            int y,
            int z,
            String blockId,
            boolean ok,
            String reason,
            int stableTicks) {
        if (observer == null) {
            return;
        }
        try {
            observer.onSettled(kind, x, y, z, blockId, ok, reason, stableTicks);
        } catch (RuntimeException ignored) {
            // Debug observation must never affect the operation.
        }
    }
}
