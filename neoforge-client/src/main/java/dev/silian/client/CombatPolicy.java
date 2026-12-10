package dev.silian.client;

/**
 * Pure combat decision seam shared by PvE and (in the next phase) the duel
 * adapter. A policy only reads immutable {@link CombatFacts} and
 * {@link CombatPolicyState}; it never touches the body, the status contract or
 * a Minecraft type.
 *
 * <p>Implementations must be deterministic: the same facts and state produce
 * exactly the same {@link CombatPlan}. The controller is the only component
 * that applies a plan, updates the state counters or emits telemetry.
 */
interface CombatPolicy {
    CombatPlan decide(CombatFacts facts, CombatPolicyState state);
}
