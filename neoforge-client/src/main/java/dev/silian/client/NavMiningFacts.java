package dev.silian.client;

/**
 * Pure M4b1a mining-speed policy.
 *
 * <p>This is a clean-room parameterisation of the public Baritone 1.21.4
 * {@code ToolSet.calculateSpeedVsBlock} / {@code MovementHelper.getMiningDurationTicks}
 * rules:
 *
 * <pre>
 * strVsBlock = (toolSpeed + Efficiency) / hardness / (canHarvest ? 30 : 100)
 * breakCost  = 1 / strVsBlock + blockBreakAdditionalPenalty(2)
 * </pre>
 *
 * <p>{@code toolSpeed} is the vanilla tool/component speed ({@code ItemStack
 * .getDestroySpeed}); {@code Efficiency} is the 1.21
 * {@code Attributes.MINING_EFFICIENCY} attribute contribution (the vanilla
 * Efficiency enchantment adds {@code level^2}). Vanilla only adds the
 * efficiency attribute when the raw tool speed is above {@code 1.0}, and this
 * helper mirrors that rule.
 *
 * <p>Hardness {@code 0} is an instant-break block: the normalized speed is
 * infinite and the base duration reduces to the 2-tick additional penalty.
 * Negative hardness is unbreakable and returns {@code 0} (the adapter's
 * {@code canBreak} gate is the authority that rejects it). Non-positive or
 * non-finite inputs fail closed.
 *
 * <p>All values are in the same tick units as {@link dev.silian.client.nav}
 * movement costs. This helper has no Minecraft imports, so the independent
 * oracle tests can exercise the published formula without bootstrapping
 * Minecraft.
 */
final class NavMiningFacts {

    /** Baritone public default block-break additional penalty, in ticks. */
    static final double ADDITIONAL_PENALTY = 2.0;
    /** Harvest divisor when the tool can harvest the block. */
    static final double HARVEST_DIVISOR = 30.0;
    /** Harvest divisor when the tool cannot harvest the block. */
    static final double NO_HARVEST_DIVISOR = 100.0;

    private NavMiningFacts() {}

    /**
     * Returns Baritone's normalized {@code strVsBlock} for one tool candidate.
     *
     * @param hardness vanilla destroy speed; negative means unbreakable
     * @param toolSpeed {@code ItemStack#getDestroySpeed(BlockState)} (1.0 for
     *     an empty/plain hand)
     * @param miningEfficiency the 1.21 {@code MINING_EFFICIENCY} attribute
     *     contribution for this candidate
     * @param canHarvest whether the candidate can harvest drops (a block that
     *     does not require a correct tool always counts as harvestable)
     */
    static double strVsBlock(
            float hardness, float toolSpeed, double miningEfficiency, boolean canHarvest) {
        if (hardness < 0.0F) {
            return 0.0;
        }
        if (hardness == 0.0F) {
            return Double.POSITIVE_INFINITY;
        }
        double speed = toolSpeed;
        if (toolSpeed > 1.0F && Double.isFinite(miningEfficiency)) {
            speed += Math.max(0.0, miningEfficiency);
        }
        if (!(speed > 0.0) || !Double.isFinite(speed)) {
            return 0.0;
        }
        return speed / hardness / (canHarvest ? HARVEST_DIVISOR : NO_HARVEST_DIVISOR);
    }

    /**
     * Returns the efficiency term for one candidate tool.
     *
     * <p>{@code baseAttribute} is the live 1.21
     * {@code Attributes.MINING_EFFICIENCY} value (which already contains the
     * selected item's contribution). {@code selectedContribution} is the
     * selected item's {@code level^2}; the candidate's own {@code level^2} is
     * added back. When the enchantment registry/holder is unavailable,
     * {@code levelAvailable=false} makes this fail closed to {@code 0.0}
     * instead of reusing a possibly stale attribute value.
     */
    static double candidateEfficiency(
            double baseAttribute,
            double selectedContribution,
            int candidateLevel,
            boolean levelAvailable) {
        if (!levelAvailable) {
            return 0.0;
        }
        double candidate = (double) candidateLevel * candidateLevel;
        return Math.max(0.0, baseAttribute - selectedContribution + candidate);
    }

    /**
     * Returns the Baritone base mining duration in ticks.
     *
     * <p>An infinite normalized speed (instant-break hardness 0) costs only the
     * fixed additional penalty. Zero (unbreakable/unknown) and NaN fail closed.
     */
    static double breakCost(double strVsBlock) {
        if (Double.isInfinite(strVsBlock) && strVsBlock > 0.0) {
            return ADDITIONAL_PENALTY;
        }
        if (!(strVsBlock > 0.0) || !Double.isFinite(strVsBlock)) {
            return 0.0;
        }
        return 1.0 / strVsBlock + ADDITIONAL_PENALTY;
    }
}
