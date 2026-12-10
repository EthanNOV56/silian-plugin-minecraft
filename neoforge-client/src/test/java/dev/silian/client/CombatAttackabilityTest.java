package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** P0/P1 single pre-swing attackability fact tests. */
final class CombatAttackabilityTest {

    @Test
    void centreReachButHeightOutsideTheVerticalWindowIsNotSwingable() {
        CombatTarget target = CombatFixtures.targetVolume(2.9, 3.1, true, 0.6, 1.8);
        CombatHitValidation.Verdict verdict = CombatAttackability.swing(target, 0);
        assertFalse(verdict.ok());
        assertEquals("height", verdict.reason());
        assertFalse(CombatAttackability.inVolume(target));
    }

    @Test
    void wideBodyUsesTheAabbSurfaceInsteadOfCentreDistance() {
        CombatTarget target = CombatFixtures.targetVolume(4.9, 0.0, true, 4.0, 1.8);
        assertTrue(CombatAttackability.swing(target, 0).ok());
        assertTrue(CombatAttackability.inVolume(target));
    }

    @Test
    void targetCommitmentIgnoresLosButTheSwingRequiresIt() {
        CombatTarget walled = CombatFixtures.targetVolume(2.0, 0.0, false, 0.6, 1.8);
        assertTrue(CombatAttackability.inVolume(walled));
        CombatHitValidation.Verdict verdict = CombatAttackability.swing(walled, 0);
        assertFalse(verdict.ok());
        assertEquals("no_los", verdict.reason());
    }

    @Test
    void deadTargetIsNeverInVolume() {
        CombatTarget dead = CombatFixtures.targetVolume(2.0, 0.0, true, 0.6, 1.8);
        CombatTarget corpse = new CombatTarget(
                dead.entityId(),
                dead.type(),
                dead.uuid(),
                dead.relativeX(),
                dead.relativeY(),
                dead.relativeZ(),
                dead.distance(),
                0.0F,
                false,
                dead.inReach(),
                dead.hasLos(),
                dead.player(),
                dead.monster(),
                dead.creeper(),
                dead.allowlisted(),
                dead.swinging(),
                dead.blocking(),
                dead.swelling(),
                dead.creative(),
                dead.spectator(),
                dead.drawingRanged(),
                dead.rangedDrawTicks(),
                dead.rangedWeapon(),
                dead.creeperSwell(),
                dead.creeperFuseTicks(),
                dead.creeperPowered(),
                dead.movementSpeed(),
                dead.velocityX(),
                dead.velocityY(),
                dead.velocityZ(),
                dead.aimingAtPlayer(),
                dead.crossbowWeapon(),
                dead.width(),
                dead.height(),
                dead.crossbowCharged(),
                dead.shieldHeld(),
                dead.armor(),
                dead.axeWeapon(),
                dead.shieldFacingUs());
        assertFalse(CombatAttackability.inVolume(corpse));
        assertFalse(CombatAttackability.swing(corpse, 0).ok());
    }
}
