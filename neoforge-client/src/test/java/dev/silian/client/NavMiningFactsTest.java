package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Independent oracle for the Baritone mining-cost formula.
 *
 * <p>Expected values are written as plain arithmetic from the published
 * {@code ToolSet.calculateSpeedVsBlock} /
 * {@code MovementHelper.getMiningDurationTicks} rules, not derived by calling
 * the production helper. Representative vanilla values are used:
 *
 * <ul>
 *   <li>stone: hardness 1.5; diamond pick speed 8, correct tool;</li>
 *   <li>obsidian: hardness 50; diamond pick speed 8, correct tool;</li>
 *   <li>dirt: hardness 0.5; empty hand speed 1, no correct tool required;</li>
 *   <li>stone by hand: hardness 1.5, speed 1, cannot harvest.</li>
 * </ul>
 */
class NavMiningFactsTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void stoneWithDiamondPickMatchesThePublishedOracle() {
        double strVsBlock = NavMiningFacts.strVsBlock(1.5F, 8.0F, 0.0, true);

        assertEquals(8.0 / 1.5 / 30.0, strVsBlock, EPSILON);
        assertEquals(7.625, NavMiningFacts.breakCost(strVsBlock), 1.0e-9);
    }

    @Test
    void obsidianWithDiamondPickMatchesThePublishedOracle() {
        double strVsBlock = NavMiningFacts.strVsBlock(50.0F, 8.0F, 0.0, true);

        assertEquals(8.0 / 50.0 / 30.0, strVsBlock, EPSILON);
        assertEquals(189.5, NavMiningFacts.breakCost(strVsBlock), 1.0e-9);
    }

    @Test
    void dirtByHandMatchesThePublishedOracle() {
        // Dirt does not require a correct tool, so the harvest divisor is 30.
        double strVsBlock = NavMiningFacts.strVsBlock(0.5F, 1.0F, 0.0, true);

        assertEquals(1.0 / 0.5 / 30.0, strVsBlock, EPSILON);
        assertEquals(17.0, NavMiningFacts.breakCost(strVsBlock), 1.0e-9);
    }

    @Test
    void stoneByHandUsesTheNoHarvestDivisor() {
        double strVsBlock = NavMiningFacts.strVsBlock(1.5F, 1.0F, 0.0, false);

        assertEquals(1.0 / 1.5 / 100.0, strVsBlock, EPSILON);
        assertEquals(152.0, NavMiningFacts.breakCost(strVsBlock), 1.0e-9);
    }

    @Test
    void efficiencyFiveAddsTheVanillaSquaredLevelToTheToolSpeed() {
        // Efficiency V contributes 5^2 = 25 to MINING_EFFICIENCY.
        double strVsBlock = NavMiningFacts.strVsBlock(1.5F, 8.0F, 25.0, true);

        assertEquals((8.0 + 25.0) / 1.5 / 30.0, strVsBlock, EPSILON);
        assertEquals(1.0 / ((8.0 + 25.0) / 1.5 / 30.0) + 2.0,
                NavMiningFacts.breakCost(strVsBlock), 1.0e-9);
        assertEquals(3.3636363636363638, NavMiningFacts.breakCost(strVsBlock), 1.0e-9);
    }

    @Test
    void efficiencyIsNotAddedToAPlainHandSpeedOfOne() {
        // Vanilla Player.getDigSpeed only adds MINING_EFFICIENCY when f > 1.
        assertEquals(
                NavMiningFacts.strVsBlock(0.5F, 1.0F, 0.0, true),
                NavMiningFacts.strVsBlock(0.5F, 1.0F, 25.0, true),
                EPSILON);
    }

    @Test
    void wrongToolUsesTheHundredDivisorEvenWhenFast() {
        double strVsBlock = NavMiningFacts.strVsBlock(1.5F, 8.0F, 0.0, false);

        assertEquals(8.0 / 1.5 / 100.0, strVsBlock, EPSILON);
        assertEquals(1.0 / (8.0 / 1.5 / 100.0) + 2.0,
                NavMiningFacts.breakCost(strVsBlock), 1.0e-9);
    }

    @Test
    void instantBreakBlockCostsOnlyTheAdditionalPenalty() {
        double strVsBlock = NavMiningFacts.strVsBlock(0.0F, 1.0F, 0.0, true);

        assertTrue(Double.isInfinite(strVsBlock));
        assertEquals(2.0, NavMiningFacts.breakCost(strVsBlock), EPSILON);
    }

    @Test
    void unbreakableBlockHasNoCost() {
        assertEquals(0.0, NavMiningFacts.strVsBlock(-1.0F, 8.0F, 25.0, true), EPSILON);
        assertEquals(0.0, NavMiningFacts.breakCost(0.0), EPSILON);
    }

    @Test
    void candidateEfficiencyReplacesOnlyTheSelectedToolContribution() {
        // Selected Efficiency V contributes 25; a plain candidate adds 0.
        assertEquals(0.0, NavMiningFacts.candidateEfficiency(25.0, 25.0, 0, true), EPSILON);
        // A candidate with Efficiency V adds 25 back.
        assertEquals(25.0, NavMiningFacts.candidateEfficiency(25.0, 25.0, 5, true), EPSILON);
        // Non-selected attribute modifiers survive the replacement.
        assertEquals(5.0, NavMiningFacts.candidateEfficiency(30.0, 25.0, 0, true), EPSILON);
        assertEquals(30.0, NavMiningFacts.candidateEfficiency(30.0, 25.0, 5, true), EPSILON);
    }

    @Test
    void candidateEfficiencyFailsClosedWhenTheEnchantmentHolderIsUnavailable() {
        // baseAttribute may still look like 25 from the selected item; without
        // the registry we cannot read candidate levels and must not reuse it.
        assertEquals(0.0, NavMiningFacts.candidateEfficiency(25.0, 25.0, 5, false), EPSILON);
        assertEquals(0.0, NavMiningFacts.candidateEfficiency(0.0, 0.0, 5, false), EPSILON);
    }

    @Test
    void invalidInputsFailClosed() {
        assertEquals(0.0, NavMiningFacts.strVsBlock(1.5F, 0.0F, 0.0, true), EPSILON);
        assertEquals(0.0, NavMiningFacts.strVsBlock(1.5F, -1.0F, 0.0, true), EPSILON);
        assertEquals(0.0, NavMiningFacts.breakCost(Double.NaN), EPSILON);
        assertEquals(0.0, NavMiningFacts.breakCost(-1.0), EPSILON);
        assertEquals(
                NavMiningFacts.strVsBlock(1.5F, 8.0F, 0.0, true),
                NavMiningFacts.strVsBlock(1.5F, 8.0F, Double.NaN, true),
                EPSILON);
        assertEquals(
                NavMiningFacts.strVsBlock(1.5F, 8.0F, 0.0, true),
                NavMiningFacts.strVsBlock(1.5F, 8.0F, -5.0, true),
                EPSILON);
    }
}
