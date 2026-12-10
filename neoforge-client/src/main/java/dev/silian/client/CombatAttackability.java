package dev.silian.client;

/**
 * Single pre-swing attackability fact shared by PvE policy/engine, combat
 * navigation HOLD, the duel attack window and the M3c target guard.
 *
 * <p>Two related but deliberately different questions:
 *
 * <ul>
 *   <li>{@link #swing} — can a swing land <em>now</em>? It reuses the final
 *       {@link CombatHitValidation} geometry (eye-to-AABB surface, vertical
 *       gap, LOS, latency, identity/alive). C1B still performs the same check
 *       on a fresh live target immediately before the packet; this method is
 *       the scan-time pre-gate that keeps HOLD/attack decisions from
 *       disagreeing with that final gate.</li>
 *   <li>{@link #inVolume} — is the target inside the melee volume ignoring
 *       LOS? Target commitment deliberately does not use LOS as a legality
 *       signal (a target behind a wall is still a target), but the swing and
 *       HOLD paths must use {@link #swing}.</li>
 * </ul>
 *
 * <p>Spacing remains {@link CombatReach}: the centre budget is not the swing
 * truth, it is the band/repulsion input. Pure and Minecraft-free.
 */
final class CombatAttackability {

    private CombatAttackability() {}

    /**
     * Scan-time swing pre-gate. A zero-latency call is the same fact the nav
     * HOLD and duel attack window use; C1B repeats it with the live latency.
     */
    static CombatHitValidation.Verdict swing(CombatTarget target, int latencyTicks) {
        if (target == null) {
            return new CombatHitValidation.Verdict(
                    CombatHitValidation.Result.TARGET_MOVED,
                    "no_target",
                    0.0,
                    0.0,
                    0.0);
        }
        return CombatHitValidation.validate(target, target, latencyTicks);
    }

    /** Melee volume without LOS, for target commitment and spacing choices. */
    static boolean inVolume(CombatTarget target) {
        return target != null
                && target.alive()
                && target.health() > 0.0F
                && CombatHitValidation.inAttackVolume(target);
    }
}
