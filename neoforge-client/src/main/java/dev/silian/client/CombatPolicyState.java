package dev.silian.client;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable controller-owned counters that a {@link CombatPolicy} reads. The
 * controller updates them after applying a plan (it owns the session clock),
 * which keeps every policy deterministic and side-effect free: the same facts
 * plus the same state always produce the same plan.
 *
 * <p>{@code ticksInMode} is the time spent in the current style/action and
 * {@code ticksInTarget} the time on the current target. The two no-progress
 * counters drive the hard latch: a ranged commit that has not produced damage
 * or a kill for {@link PveCombatPolicy#RANGED_NO_PROGRESS_LATCH_TICKS} falls
 * back to melee until {@code rangedGiveUpUntilTick}, and
 * {@code noProgressTicks} is the session-wide stall counter.
 * {@code lastAttackTicks} is the per-target i-frame source. There is no
 * line-of-sight state: LOS is cosmetic in this kernel and never gates a
 * decision.
 */
record CombatPolicyState(
        String mode,
        int targetEntityId,
        CombatPvpPolicy.Style style,
        CombatPlan.Action action,
        int ticksInMode,
        int ticksInTarget,
        int noProgressTicks,
        int rangedNoProgressTicks,
        int rangedGiveUpUntilTick,
        int commitUntilTick,
        Map<Integer, Integer> lastAttackTicks) {

    CombatPolicyState {
        mode = mode == null ? "" : mode;
        style = style == null ? CombatPvpPolicy.Style.MELEE : style;
        action = action == null ? CombatPlan.Action.MELEE : action;
        ticksInMode = Math.max(0, ticksInMode);
        ticksInTarget = Math.max(0, ticksInTarget);
        noProgressTicks = Math.max(0, noProgressTicks);
        rangedNoProgressTicks = Math.max(0, rangedNoProgressTicks);
        lastAttackTicks = lastAttackTicks == null ? Map.of() : Map.copyOf(lastAttackTicks);
    }

    static CombatPolicyState initial(String mode) {
        return new CombatPolicyState(
                mode,
                -1,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                0,
                0,
                0,
                0,
                0,
                0,
                Map.of());
    }

    boolean rangedLatched(int tick) {
        return tick < rangedGiveUpUntilTick;
    }

    int lastAttackTick(int entityId) {
        Integer tick = lastAttackTicks.get(entityId);
        return tick == null ? Integer.MIN_VALUE / 2 : tick;
    }

    CombatPolicyState withTarget(int entityId) {
        return new CombatPolicyState(
                mode,
                entityId,
                style,
                action,
                ticksInMode,
                ticksInTarget,
                noProgressTicks,
                rangedNoProgressTicks,
                rangedGiveUpUntilTick,
                commitUntilTick,
                lastAttackTicks);
    }

    CombatPolicyState withStyle(CombatPvpPolicy.Style next) {
        return new CombatPolicyState(
                mode,
                targetEntityId,
                next,
                action,
                ticksInMode,
                ticksInTarget,
                noProgressTicks,
                rangedNoProgressTicks,
                rangedGiveUpUntilTick,
                commitUntilTick,
                lastAttackTicks);
    }

    CombatPolicyState withRangedGiveUpUntil(int tick) {
        return new CombatPolicyState(
                mode,
                targetEntityId,
                style,
                action,
                ticksInMode,
                ticksInTarget,
                noProgressTicks,
                rangedNoProgressTicks,
                tick,
                commitUntilTick,
                lastAttackTicks);
    }

    CombatPolicyState withCommitUntil(int tick) {
        return new CombatPolicyState(
                mode,
                targetEntityId,
                style,
                action,
                ticksInMode,
                ticksInTarget,
                noProgressTicks,
                rangedNoProgressTicks,
                rangedGiveUpUntilTick,
                tick,
                lastAttackTicks);
    }

    CombatPolicyState withRangedNoProgress(int ticks) {
        return new CombatPolicyState(
                mode,
                targetEntityId,
                style,
                action,
                ticksInMode,
                ticksInTarget,
                noProgressTicks,
                ticks,
                rangedGiveUpUntilTick,
                commitUntilTick,
                lastAttackTicks);
    }

    CombatPolicyState withLastAttack(int entityId, int tick) {
        Map<Integer, Integer> copy = new LinkedHashMap<>(lastAttackTicks);
        copy.put(entityId, tick);
        return new CombatPolicyState(
                mode,
                targetEntityId,
                style,
                action,
                ticksInMode,
                ticksInTarget,
                noProgressTicks,
                rangedNoProgressTicks,
                rangedGiveUpUntilTick,
                commitUntilTick,
                copy);
    }
}
