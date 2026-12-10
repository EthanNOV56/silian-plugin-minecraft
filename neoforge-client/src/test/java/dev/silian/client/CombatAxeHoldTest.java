package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Charge projection and hold-state tests for {@link CombatAxeHold}. */
final class CombatAxeHoldTest {

    private static CombatAxeHold.EntryObservation entry(
            boolean blocking,
            boolean shieldHeld,
            boolean highArmor,
            boolean heldSwordCharged,
            boolean swordReadyToHit,
            float attackStrength,
            String heldItem,
            String axeItem) {
        return new CombatAxeHold.EntryObservation(
                true,
                true,
                true,
                true,
                2.0,
                blocking,
                shieldHeld,
                highArmor,
                false,
                false,
                false,
                heldSwordCharged,
                swordReadyToHit,
                attackStrength,
                heldItem,
                axeItem);
    }

    private static CombatAxeHold.HoldObservation hold(
            int tick,
            int enteredTick,
            boolean alive,
            boolean inReach,
            int ticksWithoutReason,
            boolean shieldBroken,
            int hits,
            int ticksSinceLastHit,
            boolean benefit) {
        return new CombatAxeHold.HoldObservation(
                tick,
                enteredTick,
                8,
                alive,
                inReach,
                2.0,
                ticksWithoutReason,
                shieldBroken,
                hits,
                ticksSinceLastHit,
                benefit);
    }

    @Test
    void chargedSwordProjectsAnUnderchargedIronAxe() {
        CombatAxeHold.Charge charge = CombatAxeHold.charge(
                1.0F, "minecraft:iron_sword", "minecraft:iron_axe");
        assertFalse(charge.readyNow());
        assertEquals(0.5625F, charge.projectedStrength(), 1.0E-4);
        assertEquals(8, charge.ticksUntilReady());
    }

    @Test
    void chargedSwordProjectsAnUnderchargedWoodenAxe() {
        CombatAxeHold.Charge charge = CombatAxeHold.charge(
                1.0F, "minecraft:iron_sword", "minecraft:wooden_axe");
        assertFalse(charge.readyNow());
        assertEquals(0.5F, charge.projectedStrength(), 1.0E-4);
        assertEquals(10, charge.ticksUntilReady());
    }

    @Test
    void heldAxeAtFullChargeIsReady() {
        CombatAxeHold.Charge charge = CombatAxeHold.charge(
                1.0F, "minecraft:iron_axe", "minecraft:iron_axe");
        assertTrue(charge.readyNow());
        assertEquals(0, charge.ticksUntilReady());
        assertEquals(1.0F, charge.projectedStrength(), 1.0E-4);
    }

    @Test
    void axeChargeFollowsTheSwitchTickerNotTheSwordGate() {
        // Sword 0.9+ while the axe is still ~0.56: entry must be allowed for a
        // blocking target, because the hold window, not the sword charge, owns
        // the decision. This is the exact live P0 regression.
        CombatAxeHold.Entry decision = CombatAxeHold.entry(entry(
                true,
                true,
                false,
                true,
                false,
                1.0F,
                "minecraft:iron_sword",
                "minecraft:iron_axe"));
        assertTrue(decision.eligible(), decision.reason());
        assertEquals(0.5625F, decision.charge().projectedStrength(), 1.0E-4);
    }

    @Test
    void noShieldLowArmorTargetIsNotEligible() {
        CombatAxeHold.Entry decision = CombatAxeHold.entry(entry(
                false,
                false,
                false,
                true,
                false,
                1.0F,
                "minecraft:iron_sword",
                "minecraft:iron_axe"));
        assertFalse(decision.eligible());
        assertEquals("no_shield_or_armor", decision.reason());
    }

    @Test
    void highArmorAloneIsNotAnAxeEntryReason() {
        CombatAxeHold.Entry decision = CombatAxeHold.entry(entry(
                false,
                false,
                true,
                true,
                false,
                1.0F,
                "minecraft:iron_sword",
                "minecraft:iron_axe"));
        assertFalse(decision.eligible());
        assertEquals("no_shield_or_armor", decision.reason());
    }

    @Test
    void aSwordHitThatCanLandIsAHardVetoNotAOneTickDeferral() {
        CombatAxeHold.Entry first = CombatAxeHold.entry(entry(
                false,
                true,
                false,
                true,
                true,
                1.0F,
                "minecraft:iron_sword",
                "minecraft:iron_axe"));
        assertFalse(first.eligible());
        assertEquals("sword_hit_first", first.reason());

        // Even on the next tick the veto holds while the sword hit is still
        // available; the old one-tick deferral would have started the axe
        // here and lost the second sword swing.
        CombatAxeHold.Entry second = CombatAxeHold.entry(entry(
                false,
                true,
                false,
                true,
                true,
                1.0F,
                "minecraft:iron_sword",
                "minecraft:iron_axe"));
        assertFalse(second.eligible());
        assertEquals("sword_hit_first", second.reason());

        // Once the sword is no longer a hittable charged swing (it swung and
        // reset, or the target left the sword arc) the axe may enter.
        CombatAxeHold.Entry after = CombatAxeHold.entry(entry(
                false,
                true,
                false,
                false,
                false,
                0.4F,
                "minecraft:iron_sword",
                "minecraft:iron_axe"));
        assertTrue(after.eligible(), after.reason());
    }

    @Test
    void aBlockingTargetDoesNotCostTheSwordSwingWindow() {
        CombatAxeHold.Entry decision = CombatAxeHold.entry(entry(
                true,
                true,
                false,
                true,
                false,
                1.0F,
                "minecraft:iron_sword",
                "minecraft:iron_axe"));
        assertTrue(decision.eligible(), decision.reason());
    }

    @Test
    void emptySwordWoodenAxeStillFitsTheThirtyTickWindow() {
        // Vanilla resets attack strength on a hotbar switch; a wooden axe can
        // need ~22 ticks even with an empty sword. The 30-tick window keeps
        // that live shield-break eligible instead of falling back at tick 20.
        CombatAxeHold.Entry decision = CombatAxeHold.entry(entry(
                true,
                true,
                false,
                false,
                false,
                0.0F,
                "minecraft:iron_sword",
                "minecraft:wooden_axe"));
        assertTrue(decision.eligible(), decision.reason());
        assertTrue(decision.charge().ticksUntilReady() <= 30);
    }

    @Test
    void giveUpAndBlockedDrawLatchesKeepTheAxeOff() {
        CombatAxeHold.EntryObservation base = entry(
                true,
                true,
                false,
                false,
                false,
                0.8F,
                "minecraft:iron_sword",
                "minecraft:iron_axe");
        CombatAxeHold.EntryObservation giveUp = new CombatAxeHold.EntryObservation(
                base.duel(),
                base.hasAxe(),
                base.targetAlive(),
                base.inReach(),
                base.distance(),
                base.blocking(),
                base.shieldHeld(),
                base.highArmor(),
                true,
                false,
                false,
                false,
                false,
                0.8F,
                base.heldItemId(),
                base.axeItemId());
        assertEquals("axe_give_up", CombatAxeHold.entry(giveUp).reason());

        CombatAxeHold.EntryObservation drawLatch = new CombatAxeHold.EntryObservation(
                base.duel(),
                base.hasAxe(),
                base.targetAlive(),
                base.inReach(),
                base.distance(),
                base.blocking(),
                base.shieldHeld(),
                base.highArmor(),
                false,
                true,
                false,
                false,
                false,
                0.8F,
                base.heldItemId(),
                base.axeItemId());
        assertEquals("draw_blocked", CombatAxeHold.entry(drawLatch).reason());
    }

    @Test
    void holdDoesNotExitOnTheFirstUnderchargedTick() {
        CombatAxeHold.Hold decision = CombatAxeHold.hold(hold(
                12, 10, true, true, 0, false, 0, 10_000, false));
        assertFalse(decision.exitWanted());
        assertEquals(2, decision.holdTicks());
    }

    @Test
    void holdWaitsOutTheMinimumHoldBeforeATrueExit() {
        CombatAxeHold.Hold early = CombatAxeHold.hold(hold(
                11, 10, true, true, 2, true, 0, 10_000, true));
        assertFalse(early.exitWanted(), "min hold must gate an immediate break");

        CombatAxeHold.Hold later = CombatAxeHold.hold(hold(
                13, 10, true, true, 0, true, 1, 1, true));
        assertTrue(later.exitWanted());
        assertEquals("axe_shield_break", later.reason());
    }

    @Test
    void holdKeepsAxeThroughAOneTickShieldFlicker() {
        CombatAxeHold.Hold flicker = CombatAxeHold.hold(hold(
                20, 10, true, true, 1, false, 1, 2, true));
        assertFalse(flicker.exitWanted());

        CombatAxeHold.Hold gone = CombatAxeHold.hold(hold(
                21, 10, true, true, 2, false, 1, 3, true));
        assertTrue(gone.exitWanted());
        assertEquals("axe_no_shield", gone.reason());
    }

    @Test
    void holdFallsBackAfterThirtyTwoTicksWithoutAnAxeHit() {
        CombatAxeHold.Hold stillWaiting = CombatAxeHold.hold(hold(
                41, 10, true, true, 0, false, 0, 10_000, false));
        assertFalse(stillWaiting.exitWanted());

        CombatAxeHold.Hold noHit = CombatAxeHold.hold(hold(
                42, 10, true, true, 0, false, 0, 10_000, false));
        assertTrue(noHit.exitWanted());
        assertEquals("axe_no_hit", noHit.reason());
    }

    @Test
    void holdFallsBackAfterTwoUnbeneficialHits() {
        CombatAxeHold.Hold early = CombatAxeHold.hold(hold(
                33, 10, true, true, 0, false, 2, 19, false));
        assertFalse(early.exitWanted());

        CombatAxeHold.Hold noBenefit = CombatAxeHold.hold(hold(
                34, 10, true, true, 0, false, 2, 20, false));
        assertTrue(noBenefit.exitWanted());
        assertEquals("axe_no_benefit", noBenefit.reason());
    }

    @Test
    void holdKeepsAxeWhileDamageOrBreakFlows() {
        CombatAxeHold.Hold beneficial = CombatAxeHold.hold(hold(
                80, 10, true, true, 0, false, 5, 2, true));
        assertFalse(beneficial.exitWanted());
    }

    @Test
    void holdTimesOutWithoutBenefitAtTheStyleLockBoundary() {
        CombatAxeHold.Hold before = CombatAxeHold.hold(hold(
                49, 10, true, true, 0, false, 1, 25, false));
        assertFalse(before.exitWanted());

        CombatAxeHold.Hold timeout = CombatAxeHold.hold(hold(
                50, 10, true, true, 0, false, 1, 26, false));
        assertTrue(timeout.exitWanted());
        assertEquals("axe_timeout", timeout.reason());
    }

    @Test
    void holdExitsOutOfReachOnTheSameTick() {
        CombatAxeHold.Hold left = CombatAxeHold.hold(hold(
                11, 10, true, false, 0, false, 1, 2, true));
        assertTrue(left.exitWanted(), "a real reach exit must not wait for a grace tick");
        assertEquals("axe_out_of_reach", left.reason());

        // Target alive but out of reach after the minimum hold: still exits
        // immediately; there is no 40-tick controller latch to justify a hold.
        CombatAxeHold.Hold later = CombatAxeHold.hold(hold(
                20, 10, true, false, 0, false, 1, 2, true));
        assertTrue(later.exitWanted());
        assertEquals("axe_out_of_reach", later.reason());
    }

    @Test
    void targetRelevanceMatchesTheShieldEntryRule() {
        assertTrue(CombatAxeHold.targetRelevant(true, false));
        assertTrue(CombatAxeHold.targetRelevant(false, true));
        assertFalse(CombatAxeHold.targetRelevant(false, false),
                "high armor alone must not keep the axe relevant");
    }
}
