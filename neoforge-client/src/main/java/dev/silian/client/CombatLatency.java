package dev.silian.client;

/**
 * Pure C2 latency policy. Everything here is conservative: it only delays an
 * attack, or raises a shield earlier, and never extends reach, never changes
 * hit validation, and never sends a packet of its own.
 *
 * <p>{@link CombatBody#serverPositionLagTicks()} is an estimate of how many
 * ticks the server's authoritative player position lags the client. The C1a
 * projectile solver and C1b hit validation already use it for their own
 * projections; C2 adds two optional edges:
 *
 * <ul>
 *   <li><b>Attack</b>: require a slightly higher attack-strength charge so the
 *       swing is not issued in the first tick the client thinks it is ready.
 *       The extra delay is bounded and monotone in the lag.</li>
 *   <li><b>Shield</b>: start the late-draw/crossbow guard that many ticks
 *       earlier, because the server's damage resolution sees the opponent's
 *       draw slightly in the past. The warmup still has to finish; the guard
 *       never blocks earlier than vanilla allows.</li>
 * </ul>
 *
 * <p>With {@code latency_compensation=false} the controller passes zero and
 * every value below is the pre-C2 constant.
 */
final class CombatLatency {
    /** Must match {@link CombatHitValidation#MAX_LATENCY_TICKS} and C1a's cap. */
    static final int MAX_TICKS = 3;
    /** Additional normalized charge per lag tick; bounded so 1.0 is reachable. */
    static final double CHARGE_PER_LAG_TICK = 0.02;
    static final double MAX_EXTRA_CHARGE = 0.08;

    private CombatLatency() {}

    static int clampTicks(int ticks) {
        return Math.max(0, Math.min(MAX_TICKS, ticks));
    }

    /** Attack-strength threshold with a bounded conservative delay. */
    static double minAttackCharge(int lagTicks) {
        int clamped = clampTicks(lagTicks);
        return CombatCrit.MIN_CHARGE + Math.min(MAX_EXTRA_CHARGE, CHARGE_PER_LAG_TICK * clamped);
    }

    /**
     * Ticks of earlier shield/draw guard. Zero when compensation is disabled
     * (the caller passes zero); otherwise the same bounded one-way lag.
     */
    static int shieldLeadTicks(int lagTicks) {
        return clampTicks(lagTicks);
    }

    /**
     * Aim lead in ticks for a moving target. Melee-range targets are never
     * led (the swing must point at the real box); beyond ranged distance a
     * bounded one/two-tick lead only keeps the view tracking, it is not silent
     * aim.
     */
    static int aimLeadTicks(int lagTicks, double distance) {
        int clamped = clampTicks(lagTicks);
        if (!Double.isFinite(distance) || distance < 6.0) {
            return 0;
        }
        return Math.min(2, clamped);
    }
}
