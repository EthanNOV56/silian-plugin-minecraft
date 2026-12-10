package dev.silian.client;

import java.util.Objects;

/**
 * M3c attack-time target guard.
 *
 * <p>The controller's scan snapshot may be up to {@code SCAN_INTERVAL_TICKS}
 * old by the time an attack is issued, and the camera look for that swing
 * happens first. Before every swing the controller therefore asks the body for
 * a fresh read of the same entity id and validates it here. This is the local
 * equivalent of {@code mineflayer-pvp}'s "look, then verify the target object
 * did not change" rule (MIT reference; no code is copied). The Java client has
 * no mineflayer-style entity generation counter, so the identity proxy is the
 * entity id plus UUID and type; the remaining hard checks are alive, current 3D
 * distance and the shared {@link CombatReach#attackReach}.
 *
 * <p>Material state (blocking, swelling, drawing a ranged weapon) is
 * deliberately not a hard guard: those facts legitimately flip between the scan
 * and the swing (or because the target was hit), and treating them as a target
 * change dropped legal attacks and cancelled the route. The local policy
 * re-evaluates them on the next tick instead; only identity, death, distance
 * cap and reach are hard conditions here.
 *
 * <p>Results are classified instead of throwing:
 *
 * <ul>
 *   <li>{@link Result#TARGET_LOST} — gone, dead or beyond the M3c
 *       {@value #MAX_TARGET_DISTANCE}-block cap (or the session scan radius
 *       when smaller). The controller skips the swing and cancels the combat
 *       navigation route.</li>
 *   <li>{@link Result#TARGET_CHANGED} — a different entity id/UUID/type after
 *       the look. The swing is discarded and the route is cancelled; the next
 *       scan resolves the new target.</li>
 *   <li>{@link Result#OUT_OF_REACH} — still the same, live target but now
 *       outside the swing reach. The swing is discarded without declaring the
 *       target lost and without cancelling the route; local spacing/CHASE can
 *       close the gap.</li>
 * </ul>
 *
 * <p>Pure and stateless: all inputs are immutable snapshots.
 */
final class CombatTargetGuard {

    /**
     * M3c attack-guard cap. This is intentionally much smaller than the
     * mineflayer-pvp default view distance (128); L2 scans up to the session
     * radius and combat navigation itself only captures within 24 blocks.
     */
    static final double MAX_TARGET_DISTANCE = 24.0;

    private static final double DISTANCE_EPSILON = 1.0E-6;

    enum Result {
        OK,
        TARGET_LOST,
        TARGET_CHANGED,
        OUT_OF_REACH
    }

    /**
     * Validation output. {@code reason} is a stable diagnostic token; it is
     * never part of the RPC/status contract.
     */
    record Verdict(Result result, String reason) {
        Verdict {
            result = result == null ? Result.TARGET_LOST : result;
            reason = reason == null ? "" : reason;
        }

        boolean ok() {
            return result == Result.OK;
        }
    }

    private CombatTargetGuard() {}

    /**
     * Validates the planned target against a fresh snapshot.
     *
     * @param planned scan-time target the attack plan was built from
     * @param fresh fresh targeted lookup for the same entity, or {@code null}
     * @param attackReach shared local melee gate for this target
     * @param maxDistance {@code min(session radius, 24)} cap; values below zero
     *     are treated as zero
     */
    static Verdict validate(
            CombatTarget planned, CombatTarget fresh, double maxDistance) {
        Verdict identity = validateIdentity(planned, fresh, maxDistance);
        if (identity.result() != Result.OK) {
            return identity;
        }
        CombatHitValidation.Verdict swing = CombatAttackability.swing(fresh, 0);
        if (!swing.ok()) {
            String reason = switch (swing.reason()) {
                case "out_of_reach", "target_moved" -> "out_of_reach";
                case "height" -> "height";
                case "no_los" -> "no_los";
                default -> "out_of_reach";
            };
            return new Verdict(Result.OUT_OF_REACH, reason);
        }
        return new Verdict(Result.OK, "ok");
    }

    /**
     * Legacy shape kept for callers/tests that pass the centre spacing budget.
     * Production uses the {@link #validate(CombatTarget, CombatTarget, double)}
     * overload with the shared attackability fact.
     */
    static Verdict validate(
            CombatTarget planned, CombatTarget fresh, double attackReach, double maxDistance) {
        Verdict identity = validateIdentity(planned, fresh, maxDistance);
        if (identity.result() != Result.OK) {
            return identity;
        }
        if (fresh.distance() > attackReach + DISTANCE_EPSILON) {
            return new Verdict(Result.OUT_OF_REACH, "target_out_of_reach");
        }
        return new Verdict(Result.OK, "ok");
    }

    private static Verdict validateIdentity(
            CombatTarget planned, CombatTarget fresh, double maxDistance) {
        if (planned == null) {
            return new Verdict(Result.TARGET_LOST, "no_planned_target");
        }
        if (fresh == null) {
            return new Verdict(Result.TARGET_LOST, "target_missing");
        }
        if (planned.entityId() != fresh.entityId()) {
            return new Verdict(Result.TARGET_CHANGED, "entity_id_changed");
        }
        if (!Objects.equals(planned.uuid(), fresh.uuid())) {
            return new Verdict(Result.TARGET_CHANGED, "uuid_changed");
        }
        if (!Objects.equals(planned.type(), fresh.type())) {
            return new Verdict(Result.TARGET_CHANGED, "type_changed");
        }
        if (!fresh.alive() || fresh.health() <= 0.0F) {
            return new Verdict(Result.TARGET_LOST, "target_dead");
        }
        if (fresh.distance() > Math.max(0.0, maxDistance) + DISTANCE_EPSILON) {
            return new Verdict(Result.TARGET_LOST, "target_out_of_range");
        }
        return new Verdict(Result.OK, "ok");
    }
}
