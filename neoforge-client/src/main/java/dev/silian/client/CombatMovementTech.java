package dev.silian.client;

/**
 * Pure C2 melee movement tech: one-tick sprint reset and W-tap after a
 * <em>successfully issued</em> vanilla attack.
 *
 * <p>What the client can legitimately do is write the same movement input a
 * human writes: after a landed sprint hit, release the sprint bit for one tick
 * (sprint reset) and optionally release forward for that tick (W-tap), then
 * resume the normal approach. The local controller only arms this from the
 * tick after {@code CombatBody.attack} actually returned, i.e. after the local
 * attack-strength/reach/target-guard checks already accepted the swing. There
 * is no packet construction, no attack-rate bypass and no extra hit; with the
 * flags off the movement output is byte-for-byte the pre-C2 output.
 *
 * <p>Reference shape: the common PvP "sprint reset / W-tap" input rhythm
 * described in Meteor's KillAura movement options and the LiquidBounce
 * {@code KeepSprint} family; clean-room local implementation.
 */
final class CombatMovementTech {
    private CombatMovementTech() {}

    record Observation(
            boolean sprintResetEnabled,
            boolean wTapEnabled,
            boolean duel,
            boolean attackIssuedLastTick,
            boolean shielding,
            boolean usingItem,
            boolean retreating,
            boolean sprinting) {}

    record Output(boolean dropSprint, boolean dropForward, String reason) {
        static final Output NONE = new Output(false, false, "none");

        boolean active() {
            return dropSprint || dropForward;
        }
    }

    static Output decide(Observation observation) {
        if (observation == null) {
            return Output.NONE;
        }
        if ((!observation.sprintResetEnabled() && !observation.wTapEnabled())
                || !observation.duel()
                || !observation.attackIssuedLastTick()
                || observation.shielding()
                || observation.usingItem()
                || observation.retreating()) {
            return Output.NONE;
        }
        if (!observation.sprinting() && !observation.wTapEnabled()) {
            // Nothing to reset when the sprint bit is already off; W-tap still
            // releases forward to re-establish the rhythm if configured.
            return Output.NONE;
        }
        if (observation.wTapEnabled()) {
            return new Output(true, true, "w_tap");
        }
        return new Output(true, false, "sprint_reset");
    }
}
