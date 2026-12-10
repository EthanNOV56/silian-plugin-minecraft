package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pure reach/engagement-band math; no Minecraft or controller involved. */
final class CombatReachTest {
    private static CombatTarget target(
            String type,
            double width,
            boolean player,
            boolean creeper,
            boolean rangedWeapon) {
        double distance = 3.0;
        return new CombatTarget(
                1,
                type,
                UUID.nameUUIDFromBytes(type.getBytes(StandardCharsets.UTF_8)),
                0.0,
                0.0,
                distance,
                distance,
                20.0F,
                true,
                distance <= 3.0,
                true,
                player,
                true,
                creeper,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                rangedWeapon,
                0.0F,
                -1,
                false,
                0.23,
                0.0,
                0.0,
                0.0,
                false,
                false,
                width,
                1.8);
    }

    private static CombatTarget zombie() {
        return target("minecraft:zombie", 0.6, false, false, false);
    }

    @Test
    void normalZombieHasANarrowMeleeBandAndABowRing() {
        CombatTarget zombie = zombie();
        double expectedEnemy = (0.3 + 0.83 + 0.3) * Math.sqrt(2.0) + 0.25;
        assertEquals(3.3, CombatReach.myMeleeReach(zombie), 1.0E-9);
        assertEquals(expectedEnemy, CombatReach.enemyMeleeReach(zombie), 1.0E-9);
        assertEquals(0.0, CombatReach.enemyRangedThreat(zombie), 1.0E-9);

        assertEquals(3.2, CombatReach.attackReach(zombie), 1.0E-9);
        CombatReach.Band melee = CombatReach.meleeBand(zombie);
        assertTrue(melee.exists());
        assertEquals(expectedEnemy + CombatReach.MELEE_SAFE_MARGIN, melee.inner(), 1.0E-9);
        assertEquals(
                CombatReach.attackReach(zombie),
                melee.outer(),
                1.0E-9,
                "the band must end at the shared attack gate");

        CombatReach.Band bow = CombatReach.bowBand(zombie);
        assertTrue(bow.exists());
        assertEquals(expectedEnemy + CombatReach.DRAW_CLEARANCE, bow.inner(), 1.0E-9);
        assertEquals(CombatReach.BOW_OUTER, bow.outer(), 1.0E-9);
    }

    @Test
    void wideTargetPushesBothTheMeleeAndRangedInnerEdgesOut() {
        CombatTarget wide = target("minecraft:ravager", 4.0, false, false, false);
        double expectedEnemy = (2.0 + 0.83 + 0.3) * Math.sqrt(2.0) + 0.25;
        assertEquals(5.0, CombatReach.myMeleeReach(wide), 1.0E-9);
        assertEquals(4.9, CombatReach.attackReach(wide), 1.0E-9);
        assertEquals(expectedEnemy, CombatReach.enemyMeleeReach(wide), 1.0E-9);
        CombatReach.Band melee = CombatReach.meleeBand(wide);
        assertFalse(
                melee.exists(),
                "width 4: the threat envelope (4.933) is outside the 4.9 attack gate,"
                        + " so there is no attackable safe band");
        assertEquals(expectedEnemy + CombatReach.MELEE_SAFE_MARGIN, melee.inner(), 1.0E-9);
        assertEquals(CombatReach.attackReach(wide), melee.outer(), 1.0E-9);
        assertEquals(
                expectedEnemy + CombatReach.DRAW_CLEARANCE,
                CombatReach.bowBand(wide).inner(),
                1.0E-9);
    }

    @Test
    void mediumWideTargetBandEndsAtTheSharedAttackGate() {
        CombatTarget medium = target("minecraft:ravager", 3.0, false, false, false);
        assertEquals(4.5, CombatReach.myMeleeReach(medium), 1.0E-9);
        assertEquals(4.4, CombatReach.attackReach(medium), 1.0E-9);
        CombatReach.Band melee = CombatReach.meleeBand(medium);
        assertTrue(melee.exists(), "width 3 has an attackable safe band");
        assertEquals(CombatReach.attackReach(medium), melee.outer(), 1.0E-9);
        double inside = (melee.inner() + melee.outer()) / 2.0;
        assertTrue(inside <= CombatReach.attackReach(medium),
                "the movement band must never aim outside the attack gate");
    }

    @Test
    void veryWideTargetOutReachesMyMeleeAndCanEmptyTheBowRing() {
        CombatTarget giant = target("minecraft:giant", 16.0, false, false, false);
        assertFalse(CombatReach.meleeBand(giant).exists(),
                "the enemy envelope covers our whole melee reach");
        assertTrue(CombatReach.bowBand(giant).exists(),
                "a bow can still finish outside the giant's reach");

        CombatTarget huge = target("minecraft:giant", 40.0, false, false, false);
        assertFalse(CombatReach.bowBand(huge).exists(),
                "no point inside the kite cap clears the enemy reach");
    }

    @Test
    void bowAndCrossbowRingsAndRangedThreat() {
        CombatTarget zombie = zombie();
        CombatReach.Band bow = CombatReach.bowBand(zombie);
        CombatReach.Band crossbow = CombatReach.crossbowBand(zombie);
        assertEquals(bow.inner(), crossbow.inner(), 1.0E-9);
        assertEquals(CombatReach.BOW_OUTER, bow.outer(), 1.0E-9);
        assertEquals(CombatReach.CROSSBOW_OUTER, crossbow.outer(), 1.0E-9);

        CombatTarget skeleton = target("minecraft:skeleton", 0.6, false, false, true);
        assertEquals(CombatReach.ENEMY_RANGED_THREAT, CombatReach.enemyRangedThreat(skeleton), 1.0E-9);
        assertEquals(
                CombatReach.ENEMY_RANGED_THREAT + CombatReach.DRAW_CLEARANCE,
                CombatReach.bowBand(skeleton).inner(),
                1.0E-9);
    }

    @Test
    void creeperUsesBlastAndPlayerDuelsHaveNoSafeMeleeBand() {
        CombatTarget creeper = target("minecraft:creeper", 0.6, false, true, false);
        assertEquals(
                CombatCreeperPolicy.blastRadius(false) + SimplePvePolicy.CLOSE_MARGIN,
                CombatReach.enemyThreatReach(creeper),
                1.0E-9);
        assertFalse(CombatReach.meleeBand(creeper).exists(),
                "standing in creeper blast range is never a safe melee band");
        assertEquals(
                CombatReach.enemyThreatReach(creeper) + CombatReach.DRAW_CLEARANCE,
                CombatReach.bowBand(creeper).inner(),
                1.0E-9);

        CombatTarget duel = target("minecraft:player", 0.6, true, false, false);
        assertFalse(CombatReach.meleeBand(duel).exists(),
                "equal players trade, so there is no safe melee band");
        assertEquals(3.3, CombatReach.myMeleeReach(duel), 1.0E-9);
        assertEquals(3.3, CombatReach.enemyMeleeReach(duel), 1.0E-9);
    }
}
