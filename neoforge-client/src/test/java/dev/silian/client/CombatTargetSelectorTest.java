package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class CombatTargetSelectorTest {
    @Test
    void emptyAndAllDeadCandidatesProduceNoPrimary() {
        CombatTargetSelector.Selection empty =
                CombatTargetSelector.select(List.of(), -1, 0);
        assertNull(empty.primary());
        assertTrue(empty.secondary().isEmpty());
        assertFalse(empty.retained());

        CombatTargetSelector.Selection dead = CombatTargetSelector.select(
                List.of(zombie(1, 5.0, 10.0F, false)), -1, 0);
        assertNull(dead.primary());
        assertTrue(dead.secondary().isEmpty());
    }

    @Test
    void withoutACurrentTargetCloserLowHealthZombieWins() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(zombie(1, 10.0, 10.0F, true), zombie(2, 5.0, 10.0F, true)),
                -1,
                0);
        assertEquals(2, selection.primary().entityId());
        assertEquals(List.of(1), ids(selection.secondary()));
        assertFalse(selection.retained());
    }

    @Test
    void nearbyZombieSelfDefenceOutranksADrawingSkeleton() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(
                        zombie(1, 3.0, 10.0F, true),
                        CombatFixtures.drawingRangedTarget(2, "minecraft:skeleton", 15.0, 14)),
                -1,
                0);
        assertEquals(1, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    @Test
    void aDrawingSkeletonOutranksADistantZombieOutsideSelfDefenceRange() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(
                        zombie(1, 6.6, 10.0F, true),
                        CombatFixtures.drawingRangedTarget(2, "minecraft:skeleton", 15.0, 14)),
                -1,
                0);
        assertEquals(2, selection.primary().entityId());
        assertEquals(
                CombatTargetSelector.PRIORITY_RANGED_DRAW,
                CombatTargetSelector.priority(selection.primary()));
    }

    @Test
    void aFusedCreeperCompetesAsANormalTarget() {
        CombatTarget creeper = CombatFixtures.creeperTarget(2, 3.0, 0.89F, false);
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(zombie(1, 2.0, 10.0F, true), creeper), -1, 0);
        assertEquals(1, selection.primary().entityId());
        assertEquals(
                CombatTargetSelector.PRIORITY_NORMAL,
                CombatTargetSelector.priority(creeper));
    }

    @Test
    void aSlightlyCloserZombieReplacesACreeperOfAnotherType() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(
                        zombie(1, 5.5, 10.0F, true),
                        CombatFixtures.creeperTarget(2, 6.0, 0.0F, false)),
                2,
                0);
        assertEquals(1, selection.primary().entityId());
        assertFalse(selection.retained());
    }

    @Test
    void sameTypeStillUsesTheOneAndAHalfHysteresis() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(zombie(1, 5.5, 10.0F, true), zombie(2, 6.0, 10.0F, true)),
                2,
                0);
        assertEquals(2, selection.primary().entityId());
        assertTrue(selection.retained());
    }

    @Test
    void ordinaryCreeperLosesToACloserZombie() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(
                        zombie(1, 2.0, 10.0F, true),
                        CombatFixtures.creeperTarget(2, 3.0, 0.0F, false)),
                -1,
                0);
        assertEquals(1, selection.primary().entityId());
        assertFalse(selection.retained());
    }

    @Test
    void aSwellingCreeperWithUnknownFuseStaysNormal() {
        CombatTarget unknown = CombatFixtures.creeperUnreadableFuseTarget(2, 3.0, 0.0F, false);
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(zombie(1, 2.0, 10.0F, true), unknown), -1, 0);
        assertEquals(1, selection.primary().entityId());
        assertEquals(
                CombatTargetSelector.PRIORITY_NORMAL,
                CombatTargetSelector.priority(unknown));
    }

    @Test
    void anUnreadableSwellingCreeperOutsideTheBlastStaysNormal() {
        CombatTarget far = CombatFixtures.creeperUnreadableFuseTarget(2, 6.0, 0.0F, false);
        assertEquals(CombatTargetSelector.PRIORITY_NORMAL, CombatTargetSelector.priority(far));
    }

    @Test
    void anOrdinaryCreeperWinsWhenItIsCloser() {
        CombatTarget creeper = CombatFixtures.creeperTarget(2, 2.0, 0.0F, false);
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(zombie(1, 5.0, 10.0F, true), creeper), -1, 0);
        assertEquals(2, selection.primary().entityId());
        assertEquals(
                CombatTargetSelector.PRIORITY_NORMAL,
                CombatTargetSelector.priority(creeper));
    }

    @Test
    void aSwingingZombieInMeleeRangeGetsSelfDefenceOverAHeldBow() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(
                        swingingZombie(1, 1.0),
                        CombatFixtures.rangedWeaponTarget(2, "minecraft:skeleton", 15.0)),
                -1,
                0);
        assertEquals(1, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    @Test
    void aSwingingZombieInMeleeRangeGetsSelfDefenceOverADrawingSkeleton() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(
                        swingingZombie(1, 1.0),
                        CombatFixtures.drawingRangedTarget(2, "minecraft:skeleton", 15.0, 14)),
                -1,
                0);
        assertEquals(1, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    @Test
    void aFastBabyZombieOutranksACloserNormalZombie() {
        CombatTarget slow = CombatFixtures.targetWithSpeed(1, "minecraft:zombie", 2.0, 0.23);
        CombatTarget fast = CombatFixtures.targetWithSpeed(2, "minecraft:zombie", 8.0, 0.35);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(slow, fast), -1, 0);
        assertEquals(2, selection.primary().entityId());
        assertEquals(
                CombatTargetSelector.PRIORITY_FAST_MELEE,
                CombatTargetSelector.priority(selection.primary()));
    }

    @Test
    void aSpiderAtTheSpeedThresholdIsFastMelee() {
        CombatTarget zombie = CombatFixtures.targetWithSpeed(1, "minecraft:zombie", 2.0, 0.23);
        CombatTarget spider = CombatFixtures.target(2, "minecraft:spider", 8.0);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(zombie, spider), -1, 0);
        assertEquals(2, selection.primary().entityId());
        assertEquals(
                CombatTargetSelector.PRIORITY_FAST_MELEE,
                CombatTargetSelector.priority(selection.primary()));
    }

    @Test
    void fastMeleeInSelfDefenceRangeOutranksAHeldBow() {
        CombatTarget fast = CombatFixtures.targetWithSpeed(1, "minecraft:zombie", 1.0, 0.35);
        CombatTarget skeleton =
                CombatFixtures.rangedWeaponTarget(2, "minecraft:skeleton", 15.0);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(fast, skeleton), -1, 0);
        assertEquals(1, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    @Test
    void aFastMeleeOutranksAFusedCreeper() {
        CombatTarget fast = CombatFixtures.targetWithSpeed(1, "minecraft:zombie", 1.0, 0.35);
        CombatTarget creeper = CombatFixtures.creeperTarget(2, 5.0, 0.89F, false);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(fast, creeper), -1, 0);
        assertEquals(1, selection.primary().entityId());
        assertEquals(
                CombatTargetSelector.PRIORITY_FAST_MELEE,
                CombatTargetSelector.priority(selection.primary()));
    }

    @Test
    void aSpeedGapBelowPointZeroFiveDoesNotSwitch() {
        CombatTarget current = CombatFixtures.targetWithSpeed(1, "minecraft:zombie", 5.0, 0.23);
        CombatTarget other = CombatFixtures.targetWithSpeed(2, "minecraft:zombie", 4.0, 0.27);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(current, other), 1, 0);
        assertEquals(1, selection.primary().entityId());
        assertTrue(selection.retained());
    }

    @Test
    void aClearlyFasterTargetSwitchesEvenIfItIsFarther() {
        CombatTarget current = CombatFixtures.targetWithSpeed(1, "minecraft:zombie", 5.0, 0.23);
        CombatTarget faster = CombatFixtures.targetWithSpeed(2, "minecraft:zombie", 7.0, 0.28);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(current, faster), 1, 0);
        assertEquals(2, selection.primary().entityId());
        assertFalse(selection.retained());
        assertEquals("faster_same_class", selection.reason());
    }

    @Test
    void currentTargetIsRetainedWithinTheSamePriorityClass() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(zombie(1, 10.0, 10.0F, true), zombie(2, 9.0, 5.0F, true)),
                1,
                0);
        assertEquals(1, selection.primary().entityId());
        assertEquals(List.of(2), ids(selection.secondary()));
        assertTrue(selection.retained());
    }

    @Test
    void aSameClassTargetWinsWhenCloserByOnePointFive() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(zombie(1, 10.0, 10.0F, true), zombie(2, 8.5, 5.0F, true)),
                1,
                0);
        assertEquals(2, selection.primary().entityId());
        assertFalse(selection.retained());
        assertEquals("nearer_same_class", selection.reason());
    }

    @Test
    void selfDefenceKeepsTheNearbyCurrentTargetOverADistantDrawingSkeleton() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(
                        zombie(1, 2.0, 10.0F, true),
                        CombatFixtures.drawingRangedTarget(2, "minecraft:skeleton", 15.0, 14)),
                1,
                0);
        assertEquals(1, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    @Test
    void selfDefenceEndsWhenTheMeleeTargetLeavesOrTheRangedTargetIsInReach() {
        CombatTarget nearZombie = zombie(1, 3.0, 10.0F, true);
        CombatTarget farSkeleton =
                CombatFixtures.rangedWeaponTarget(2, "minecraft:skeleton", 15.0);
        assertEquals(
                "self_defence",
                CombatTargetSelector.select(
                                List.of(nearZombie, farSkeleton), -1, 0)
                        .reason());
        CombatTarget walkingAway = zombie(1, 6.6, 10.0F, true);
        CombatTargetSelector.Selection restored = CombatTargetSelector.select(
                List.of(walkingAway, farSkeleton), -1, 0);
        assertEquals(2, restored.primary().entityId());
        assertEquals("best_available", restored.reason());

        CombatTarget closeSkeleton =
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 2.9);
        CombatTarget zombie = zombie(2, 3.2, 10.0F, true);
        CombatTargetSelector.Selection attackable = CombatTargetSelector.select(
                List.of(zombie, closeSkeleton), -1, 0);
        assertEquals(1, attackable.primary().entityId());
    }

    @Test
    void tiesAreDeterministicByEntityId() {
        List<CombatTarget> first = List.of(
                zombie(2, 5.0, 10.0F, true), zombie(1, 5.0, 10.0F, true));
        CombatTargetSelector.Selection forward = CombatTargetSelector.select(first, -1, 0);
        CombatTargetSelector.Selection reverse = CombatTargetSelector.select(
                List.of(first.get(1), first.get(0)), -1, 0);
        assertEquals(1, forward.primary().entityId());
        assertEquals(1, reverse.primary().entityId());
        assertEquals(List.of(2), ids(forward.secondary()));
    }

    @Test
    void aDeadCurrentTargetIsNotRetained() {
        CombatTargetSelector.Selection selection = CombatTargetSelector.select(
                List.of(zombie(1, 2.0, 10.0F, false), zombie(2, 10.0, 10.0F, true)),
                1,
                0);
        assertEquals(2, selection.primary().entityId());
        assertFalse(selection.retained());
    }


    @Test
    void aTouchingZombieGetsSelfDefenceEvenWhenTheSkeletonHasLineOfSight() {
        CombatTarget skeleton =
                CombatFixtures.rangedWeaponTargetAt(1, "minecraft:skeleton", 0.0, 10.0, true);
        CombatTarget zombie = CombatFixtures.zombieAt(2, 2.9, 0.5, true);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(zombie, skeleton), -1, 0);
        assertEquals(2, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    @Test
    void aTouchingZombieThatBodyBlocksTheSkeletonGetsSelfDefence() {
        CombatTarget skeleton =
                CombatFixtures.rangedWeaponTargetAt(1, "minecraft:skeleton", 0.0, 10.0, true);
        CombatTarget zombie = CombatFixtures.zombieAt(2, 0.0, 2.0, true);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(zombie, skeleton), -1, 0);
        assertEquals(2, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    @Test
    void aTouchingZombieGetsSelfDefenceWhenTheSkeletonHasNoLineOfSight() {
        CombatTarget skeleton =
                CombatFixtures.rangedWeaponTargetAt(1, "minecraft:skeleton", 0.0, 10.0, false);
        CombatTarget zombie = CombatFixtures.zombieAt(2, 3.0, 0.0, true);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(zombie, skeleton), -1, 0);
        assertEquals(2, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    @Test
    void aWalkingZombieInsideFourPointFiveStealsTheVisibleSkeleton() {
        CombatTarget skeleton =
                CombatFixtures.rangedWeaponTargetAt(1, "minecraft:skeleton", 0.0, 20.0, true);
        CombatTarget zombie = CombatFixtures.zombieAt(2, 3.4, 0.0, false);
        CombatTargetSelector.Selection selection =
                CombatTargetSelector.select(List.of(zombie, skeleton), -1, 0);
        assertEquals(2, selection.primary().entityId());
        assertEquals("self_defence", selection.reason());
    }

    private static CombatTarget zombie(
            int id, double distance, float health, boolean alive) {
        return CombatFixtures.target(
                id,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("selector-zombie-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                alive,
                health,
                true,
                true,
                false,
                false,
                false,
                false,
                false,
                false);
    }

    private static CombatTarget swingingZombie(int id, double distance) {
        return CombatFixtures.target(
                id,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("selector-swinging-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                10.0F,
                distance <= 3.0,
                true,
                true,
                false,
                false,
                false,
                false,
                false);
    }

    private static List<Integer> ids(List<CombatTarget> targets) {
        return targets.stream().map(CombatTarget::entityId).toList();
    }
}
