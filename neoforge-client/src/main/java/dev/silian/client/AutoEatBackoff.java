package dev.silian.client;

/**
 * Pure retry/backoff state for automatic eating. A failed auto-eat start used
 * to retry every 20 ticks forever (18 consecutive {@code auto_eat_failed}
 * events in the live log). Failures now back off 20 -> 40 -> 80 ticks, and the
 * fifth consecutive failure suspends automatic eating until the eligibility
 * condition changes (food full, combat ends, login/clone, or a later successful
 * start). The class is Minecraft-free so the retry contract is unit-testable.
 */
final class AutoEatBackoff {
    /** Normal hungry-check cadence while healthy. */
    static final int NORMAL_INTERVAL_TICKS = 20;
    static final int BASE_BACKOFF_TICKS = 20;
    static final int MAX_BACKOFF_TICKS = 80;
    static final int MAX_FAILURES = 5;
    /** Short defer while a shield/bow owns the right click. */
    static final int COMBAT_BUSY_DEFER_TICKS = 10;

    private int failures;

    int failures() {
        return failures;
    }

    boolean suspended() {
        return failures >= MAX_FAILURES;
    }

    /** Records one failed start and returns the next retry delay in ticks. */
    int onFailure() {
        if (failures < MAX_FAILURES) {
            failures++;
        }
        return backoffTicks();
    }

    /**
     * A combat right click (shield/bow) owns the use: defer, but never count it
     * as an eat failure. Three live {@code item_use_busy} retries at
     * 12:02:48/54/56 must not accumulate the suspension counter.
     */
    int onCombatBusy() {
        return COMBAT_BUSY_DEFER_TICKS;
    }

    int backoffTicks() {
        if (failures <= 0) {
            return 0;
        }
        int exponent = Math.min(failures - 1, 3);
        return Math.min(MAX_BACKOFF_TICKS, BASE_BACKOFF_TICKS << exponent);
    }

    void reset() {
        failures = 0;
    }

    /**
     * Stable short failure code for logs: a {@link ClientException} exposes its
     * HTTP-style code, any other throwable exposes its simple class name. This
     * keeps {@code auto_eat_failed} actionable instead of an opaque token.
     */
    static String errorCode(Throwable throwable) {
        if (throwable == null) {
            return "unknown";
        }
        if (throwable instanceof ClientException clientException) {
            String code = clientException.code();
            return code == null || code.isEmpty() ? "unknown" : code;
        }
        String simple = throwable.getClass().getSimpleName();
        return simple == null || simple.isEmpty()
                ? throwable.getClass().getName()
                : simple;
    }
}
