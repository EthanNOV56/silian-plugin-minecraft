package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class CombatRangedCoreTest {
    @Test
    void loadoutPrefersBestSwordAndCountsArrows() {
        CombatLoadout loadout = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                0, "minecraft:wooden_sword",
                                1, "minecraft:iron_sword",
                                2, "minecraft:bow",
                                3, "minecraft:arrow",
                                9, "minecraft:arrow")),
                true);
        assertEquals(1, loadout.sword.slot());
        assertEquals("minecraft:iron_sword", loadout.sword.id());
        assertEquals(2, loadout.rangedSlot());
        assertEquals(2, loadout.arrowCount);
        assertTrue(loadout.canShoot());
        assertTrue(loadout.offhandShield);
    }

    @Test
    void infinityIsCarriedOnlyWithAtLeastOneArrow() {
        CombatLoadout infinite = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(0, "minecraft:bow", 1, "minecraft:arrow"),
                        null,
                        Set.of(0)),
                false);
        assertTrue(infinite.infiniteAmmo);
        assertTrue(infinite.canShoot());

        CombatLoadout noArrow = CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:bow"), null, Set.of(0)),
                false);
        assertTrue(noArrow.infiniteAmmo);
        assertFalse(noArrow.canShoot());
    }

    @Test
    void loadoutFallsBackWithoutRangedOrAmmo() {
        CombatLoadout noRanged = CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:stone_axe")), false);
        assertFalse(noRanged.hasRanged());
        assertFalse(noRanged.canShoot());
        assertEquals(0, noRanged.meleeSlot());

        CombatLoadout noAmmo = CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:bow")), false);
        assertTrue(noAmmo.hasRanged());
        assertFalse(noAmmo.canShoot());
    }

    @Test
    void onlyACrossbowNeverFallsBackToTheBow() {
        CombatLoadout crossbowOnly = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(0, "minecraft:iron_sword", 1, "minecraft:crossbow", 2, "minecraft:arrow")),
                false);
        assertFalse(crossbowOnly.hasBow());
        assertTrue(crossbowOnly.hasCrossbow());
        assertEquals(CombatLoadout.RangedChoice.CROSSBOW, crossbowOnly.rangedChoice());
        assertEquals(1, crossbowOnly.rangedSlot());
        assertEquals("minecraft:crossbow", crossbowOnly.rangedId());
    }

    @Test
    void meleeFallsBackSwordThenAxeThenEmptyHand() {
        CombatLoadout both = CombatLoadout.from(
                CombatFixtures.inventory(
                        0, Map.of(0, "minecraft:iron_axe", 1, "minecraft:diamond_sword")),
                false);
        assertTrue(both.canMelee());
        assertEquals("minecraft:diamond_sword", both.meleeWeapon().id());
        assertEquals(1, both.meleeSlot());

        CombatLoadout axeOnly = CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(2, "minecraft:stone_axe")), false);
        assertTrue(axeOnly.canMelee());
        assertEquals("minecraft:stone_axe", axeOnly.meleeWeapon().id());
        assertEquals(2, axeOnly.meleeSlot());
        assertFalse(axeOnly.hasSword());

        CombatLoadout empty = CombatLoadout.from(CombatFixtures.inventory(0, Map.of()), false);
        assertTrue(empty.canMelee());
        assertEquals(-1, empty.meleeSlot());
        assertEquals(0, empty.emptySlot);
        assertNull(empty.meleeWeapon().id());
        assertFalse(empty.meleeWeapon().available());
        assertFalse(empty.hasMeleeWeapon());
    }

    @Test
    void onlyMeleeNeverHasARangedChoice() {
        CombatLoadout melee = CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword")), false);
        assertTrue(melee.canMelee());
        assertFalse(melee.hasRanged());
        assertFalse(melee.canShoot());
        assertEquals(CombatLoadout.RangedChoice.NONE, melee.rangedChoice());
        assertEquals(-1, melee.rangedSlot());
        assertNull(melee.rangedId());
    }

    @Test
    void onlyABowStillChoosesTheBow() {
        CombatLoadout bowOnly = CombatLoadout.from(
                CombatFixtures.inventory(
                        0, Map.of(0, "minecraft:bow", 1, "minecraft:arrow")),
                false);
        assertEquals(CombatLoadout.RangedChoice.BOW, bowOnly.rangedChoice());
        assertEquals("minecraft:bow", bowOnly.rangedId());
        assertEquals(0, bowOnly.rangedSlot());
    }

    private static CombatLoadout mixedLoadout(String mode) {
        return CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                0, "minecraft:iron_sword",
                                1, "minecraft:iron_axe",
                                2, "minecraft:bow",
                                3, "minecraft:crossbow",
                                4, "minecraft:arrow")),
                false,
                mode);
    }

    @Test
    void swordLoadoutOnlyAllowsSwords() {
        CombatLoadout loadout = mixedLoadout(CombatSpec.LOADOUT_SWORD);
        assertEquals(CombatSpec.LOADOUT_SWORD, loadout.loadout);
        assertTrue(loadout.hasSword());
        assertFalse(loadout.hasAxe());
        assertFalse(loadout.hasRanged());
        assertEquals(CombatLoadout.RangedChoice.NONE, loadout.rangedChoice());
        assertEquals("minecraft:iron_sword", loadout.meleeWeapon().id());
        assertFalse(loadout.canShoot());

        CombatLoadout axeOnly = CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_axe")),
                false,
                CombatSpec.LOADOUT_SWORD);
        assertFalse(axeOnly.hasSword());
        assertFalse(axeOnly.hasAxe());
        assertFalse(axeOnly.hasRanged());
        assertFalse(axeOnly.meleeWeapon().available());
    }

    @Test
    void axeLoadoutOnlyAllowsAxes() {
        CombatLoadout loadout = mixedLoadout(CombatSpec.LOADOUT_AXE);
        assertFalse(loadout.hasSword());
        assertTrue(loadout.hasAxe());
        assertFalse(loadout.hasRanged());
        assertEquals(CombatLoadout.RangedChoice.NONE, loadout.rangedChoice());
        assertEquals("minecraft:iron_axe", loadout.meleeWeapon().id());

        CombatLoadout swordOnly = CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword")),
                false,
                CombatSpec.LOADOUT_AXE);
        assertFalse(swordOnly.hasSword());
        assertFalse(swordOnly.hasAxe());
        assertFalse(swordOnly.hasRanged());
        assertFalse(swordOnly.meleeWeapon().available());
    }

    @Test
    void bowLoadoutOnlyAllowsTheBow() {
        CombatLoadout loadout = mixedLoadout(CombatSpec.LOADOUT_BOW);
        assertTrue(loadout.hasBow());
        assertFalse(loadout.hasCrossbow());
        assertFalse(loadout.hasSword());
        assertFalse(loadout.hasAxe());
        assertEquals(CombatLoadout.RangedChoice.BOW, loadout.rangedChoice());
        assertEquals(2, loadout.rangedSlot());
        assertTrue(loadout.canShoot());
        assertFalse(loadout.meleeWeapon().available());

        CombatLoadout crossbowOnly = CombatLoadout.from(
                CombatFixtures.inventory(
                        0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:crossbow", 2, "minecraft:arrow")),
                false,
                CombatSpec.LOADOUT_BOW);
        assertFalse(crossbowOnly.hasRanged());
        assertEquals(CombatLoadout.RangedChoice.NONE, crossbowOnly.rangedChoice());
    }

    @Test
    void crossbowLoadoutOnlyAllowsTheCrossbow() {
        CombatLoadout loadout = mixedLoadout(CombatSpec.LOADOUT_CROSSBOW);
        assertTrue(loadout.hasCrossbow());
        assertFalse(loadout.hasBow());
        assertFalse(loadout.hasSword());
        assertFalse(loadout.hasAxe());
        assertEquals(CombatLoadout.RangedChoice.CROSSBOW, loadout.rangedChoice());
        assertEquals(3, loadout.rangedSlot());
        assertTrue(loadout.canShoot());
        assertFalse(loadout.meleeWeapon().available());

        CombatLoadout bowOnly = CombatLoadout.from(
                CombatFixtures.inventory(
                        0, Map.of(0, "minecraft:bow", 1, "minecraft:arrow")),
                false,
                CombatSpec.LOADOUT_CROSSBOW);
        assertFalse(bowOnly.hasRanged());
        assertEquals(CombatLoadout.RangedChoice.NONE, bowOnly.rangedChoice());
    }

    @Test
    void meleeLoadoutOnlyAllowsSwordAndAxe() {
        CombatLoadout loadout = mixedLoadout(CombatSpec.LOADOUT_MELEE);
        assertTrue(loadout.hasSword());
        assertTrue(loadout.hasAxe());
        assertFalse(loadout.hasRanged());
        assertEquals(CombatLoadout.RangedChoice.NONE, loadout.rangedChoice());
        assertEquals("minecraft:iron_sword", loadout.meleeWeapon().id());
    }

    @Test
    void rangedLoadoutOnlyAllowsBowAndCrossbow() {
        CombatLoadout loadout = mixedLoadout(CombatSpec.LOADOUT_RANGED);
        assertTrue(loadout.hasBow());
        assertTrue(loadout.hasCrossbow());
        assertFalse(loadout.hasSword());
        assertFalse(loadout.hasAxe());
        assertEquals(CombatLoadout.RangedChoice.BOW, loadout.rangedChoice());
        assertFalse(loadout.meleeWeapon().available());
        assertTrue(loadout.canMelee());
    }

    @Test
    void emptyLoadoutAllowsNoWeapons() {
        CombatLoadout loadout = mixedLoadout(CombatSpec.LOADOUT_EMPTY);
        assertFalse(loadout.hasSword());
        assertFalse(loadout.hasAxe());
        assertFalse(loadout.hasBow());
        assertFalse(loadout.hasCrossbow());
        assertFalse(loadout.hasRanged());
        assertFalse(loadout.canShoot());
        assertEquals(CombatLoadout.RangedChoice.NONE, loadout.rangedChoice());
        assertFalse(loadout.meleeWeapon().available());
        assertTrue(loadout.canMelee());
        assertEquals(5, loadout.emptySlot);
    }

    @Test
    void autoLoadoutKeepsTheHistoricalMixedBehavior() {
        CombatLoadout explicitAuto = mixedLoadout(CombatSpec.LOADOUT_AUTO);
        CombatLoadout defaultAuto = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                0, "minecraft:iron_sword",
                                1, "minecraft:iron_axe",
                                2, "minecraft:bow",
                                3, "minecraft:crossbow",
                                4, "minecraft:arrow")),
                false);
        assertEquals(CombatSpec.LOADOUT_AUTO, explicitAuto.loadout);
        assertTrue(explicitAuto.hasSword());
        assertTrue(explicitAuto.hasAxe());
        assertTrue(explicitAuto.hasBow());
        assertTrue(explicitAuto.hasCrossbow());
        assertEquals(CombatLoadout.RangedChoice.BOW, explicitAuto.rangedChoice());
        assertEquals(explicitAuto.sword.id(), defaultAuto.sword.id());
        assertEquals(explicitAuto.axe.id(), defaultAuto.axe.id());
        assertEquals(explicitAuto.rangedChoice(), defaultAuto.rangedChoice());
    }

    @Test
    void spendingAChargedCrossbowKeepsTheExplicitLoadout() {
        CombatLoadout ranged = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                0, "minecraft:bow",
                                1, "minecraft:crossbow",
                                2, "minecraft:arrow"),
                        null,
                        Set.of(),
                        Set.of(1)),
                false,
                CombatSpec.LOADOUT_RANGED);
        assertEquals(CombatLoadout.RangedChoice.CROSSBOW, ranged.rangedChoice());
        CombatLoadout spent = ranged.withCrossbowSpent();
        assertEquals(CombatSpec.LOADOUT_RANGED, spent.loadout);
        assertEquals(CombatLoadout.RangedChoice.BOW, spent.rangedChoice());
    }

    @Test
    void oldInventoryConstructorsDefaultTheChargedFactToFalse() {
        InventorySlot legacyThree = new InventorySlot(2, "minecraft:crossbow", 1);
        InventorySlot legacyFour = new InventorySlot(2, "minecraft:crossbow", 1, true);
        InventorySlot charged = new InventorySlot(2, "minecraft:crossbow", 1, false, true);
        assertFalse(legacyThree.crossbowCharged());
        assertFalse(legacyFour.crossbowCharged());
        assertTrue(legacyFour.infiniteAmmo());
        assertTrue(charged.crossbowCharged());
    }

    @Test
    void unchargedCrossbowDoesNotOutrankTheBow() {
        CombatLoadout loadout = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                0, "minecraft:iron_sword",
                                1, "minecraft:bow",
                                2, "minecraft:crossbow",
                                3, "minecraft:arrow")),
                false);
        assertTrue(loadout.hasBow());
        assertTrue(loadout.hasCrossbow());
        assertFalse(loadout.crossbowCharged);
        assertEquals(CombatLoadout.RangedChoice.BOW, loadout.rangedChoice);
        assertEquals(1, loadout.bowSlot());
        assertEquals(2, loadout.crossbowSlot());
        assertEquals(1, loadout.rangedSlot());
    }

    @Test
    void chargedCrossbowIsTheOpenerAndSpendingItFallsBackToTheBow() {
        CombatLoadout loadout = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                0, "minecraft:iron_sword",
                                1, "minecraft:bow",
                                2, "minecraft:crossbow",
                                3, "minecraft:arrow"),
                        null,
                        Set.of(),
                        Set.of(2)),
                false);
        assertTrue(loadout.crossbowCharged);
        assertEquals(CombatLoadout.RangedChoice.CROSSBOW, loadout.rangedChoice);
        assertEquals(2, loadout.rangedSlot());

        CombatLoadout spent = loadout.withCrossbowSpent();
        assertFalse(spent.crossbowCharged);
        assertEquals(CombatLoadout.RangedChoice.BOW, spent.rangedChoice);
        assertEquals(1, spent.rangedSlot());
        assertEquals("minecraft:bow", spent.rangedId());
    }

    @Test
    void crossbowIsTheChoiceOnlyWhenThereIsNoBow() {
        CombatLoadout loadout = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                0, "minecraft:iron_sword",
                                1, "minecraft:crossbow",
                                2, "minecraft:arrow")),
                false);
        assertEquals(CombatLoadout.RangedChoice.CROSSBOW, loadout.rangedChoice);
        assertEquals(1, loadout.crossbowSlot());
        assertEquals(1, loadout.rangedSlot());
    }

    @Test
    void infinityIsReadFromTheBowNotFromACrossbowSlot() {
        CombatLoadout loadout = CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                1, "minecraft:crossbow",
                                2, "minecraft:bow",
                                3, "minecraft:arrow"),
                        null,
                        Set.of(2)),
                false);
        assertTrue(loadout.infiniteAmmo);
        assertEquals(CombatLoadout.RangedChoice.BOW, loadout.rangedChoice);
        assertEquals(2, loadout.rangedSlot());
    }

    @Test
    void ballisticsAimsHighForAGravityDrop() {
        CombatBallistics.Look look = CombatBallistics.solve(
                30.0, 0.0, 0.0, 0.0, 0.0, 0.0, CombatBallistics.BOW_SPEED);
        assertTrue(look.pitch() < 0.0F, "negative pitch looks up to compensate for arrow drop");
        assertTrue(look.pitch() > -60.0F);
        assertTrue(look.flightTicks() > 0);
    }

    @Test
    void continuousPathHitsEvenWhenDiscreteTicksSkipTheBox() {
        CombatBallistics.Look look = CombatBallistics.solve(
                10.0, 0.0, 0.0, 0.0, 0.0, 0.0, CombatBallistics.BOW_SPEED);
        assertTrue(look.flightTicks() > 0);
        assertEquals(
                look.flightTicks(),
                CombatBallistics.hitTick(
                        look.yaw(),
                        look.pitch(),
                        10.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        CombatBallistics.BOW_SPEED,
                        0.6,
                        1.8));
    }

    @Test
    void hitboxSolverHandlesDistanceHeightAndMovingTargets() {
        for (double distance : new double[] {4.0, 12.0, 24.0}) {
            for (double height : new double[] {-1.0, 0.0, 1.5}) {
                CombatBallistics.Look look = CombatBallistics.solve(
                        distance,
                        height,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        CombatBallistics.BOW_SPEED,
                        0.6,
                        1.8);
                assertTrue(look.flightTicks() > 0, "distance=" + distance + " height=" + height);
                assertTrue(
                        CombatBallistics.hitTick(
                                        look.yaw(),
                                        look.pitch(),
                                        distance,
                                        height,
                                        0.0,
                                        0.0,
                                        0.0,
                                        0.0,
                                        CombatBallistics.BOW_SPEED,
                                        0.6,
                                        1.8)
                                > 0);
            }
        }
        CombatBallistics.Look moving = CombatBallistics.solve(
                14.0, 0.0, 0.0, 0.0, 0.0, 0.25, CombatBallistics.CROSSBOW_SPEED, 0.6, 1.8);
        assertTrue(
                CombatBallistics.hitTick(
                                moving.yaw(),
                                moving.pitch(),
                                14.0,
                                0.0,
                                0.0,
                                0.0,
                                0.0,
                                0.25,
                                CombatBallistics.CROSSBOW_SPEED,
                                0.6,
                                1.8)
                        > 0);
    }

    @Test
    void bowAndCrossbowSpeedsBothProduceHitboxHits() {
        CombatBallistics.Look bow = CombatBallistics.solve(
                28.0, 0.0, 0.0, 0.0, 0.0, 0.0, CombatBallistics.BOW_SPEED, 0.6, 1.8);
        CombatBallistics.Look crossbow = CombatBallistics.solve(
                28.0, 0.0, 0.0, 0.0, 0.0, 0.0, CombatBallistics.CROSSBOW_SPEED, 0.6, 1.8);
        assertTrue(bow.flightTicks() > 0);
        assertTrue(crossbow.flightTicks() > 0);
        assertTrue(
                CombatBallistics.hitTick(
                                bow.yaw(),
                                bow.pitch(),
                                28.0,
                                0.0,
                                0.0,
                                0.0,
                                0.0,
                                0.0,
                                CombatBallistics.BOW_SPEED,
                                0.6,
                                1.8)
                        > 0);
        assertTrue(
                CombatBallistics.hitTick(
                                crossbow.yaw(),
                                crossbow.pitch(),
                                28.0,
                                0.0,
                                0.0,
                                0.0,
                                0.0,
                                0.0,
                                CombatBallistics.CROSSBOW_SPEED,
                                0.6,
                                1.8)
                        > 0);
    }

    @Test
    void ballisticsLeadsAMovingTarget() {
        CombatBallistics.Look still = CombatBallistics.solve(
                10.0, 0.0, 0.0, 0.0, 0.0, 0.0, CombatBallistics.BOW_SPEED);
        CombatBallistics.Look moving = CombatBallistics.solve(
                10.0, 0.0, 0.0, 0.0, 0.0, 0.2, CombatBallistics.BOW_SPEED);
        assertTrue(Math.abs(moving.yaw() - still.yaw()) > 0.1F);
    }

    @Test
    void rangedStateDrawsThenReleasesAtCharge() {
        CombatRanged.Decision equip = CombatRanged.decide(observation(
                false, true, 0, 20, 0, 1, 0, false));
        assertEquals(CombatRanged.State.EQUIP, equip.next());
        assertTrue(equip.switchToRanged());

        CombatRanged.Decision start = CombatRanged.decide(observation(
                false, true, 0, 20, 1, 1, 0, false));
        assertEquals(CombatRanged.State.DRAWING, start.next());
        assertTrue(start.startUse());

        CombatRanged.Decision charging = CombatRanged.decide(observation(
                true, true, 12, 20, 1, 1, -1.0, false));
        assertEquals(CombatRanged.State.DRAWING, charging.next());
        assertFalse(charging.release());

        CombatRanged.Decision release = CombatRanged.decide(observation(
                true, true, 20, 20, 1, 1, -1.0, false));
        assertEquals(CombatRanged.State.RELEASE, release.next());
        assertTrue(release.release());
    }

    @Test
    void rangedStateQuickShootsAChargedCrossbowWithoutDrawing() {
        CombatRanged.Observation observation = new CombatRanged.Observation(
                true,
                true,
                true,
                4,
                2,
                2,
                false,
                null,
                0,
                25,
                10.0,
                false,
                -1.0,
                false,
                0,
                CombatLoadout.RangedChoice.CROSSBOW,
                true);
        CombatRanged.Decision decision = CombatRanged.decide(observation);
        assertEquals(CombatRanged.State.QUICK_SHOT, decision.next());
        assertTrue(decision.quickShot());
        assertFalse(decision.startUse());
        assertFalse(decision.release());
        assertFalse(decision.switchToMelee());
    }

    @Test
    void anUnchargedCrossbowStillNeedsItsFullCharge() {
        CombatRanged.Observation observation = new CombatRanged.Observation(
                true,
                true,
                true,
                4,
                2,
                2,
                true,
                "minecraft:crossbow",
                24,
                25,
                10.0,
                false,
                -1.0,
                false,
                0,
                CombatLoadout.RangedChoice.CROSSBOW,
                false);
        CombatRanged.Decision charging = CombatRanged.decide(observation);
        assertEquals(CombatRanged.State.DRAWING, charging.next());
        assertTrue(charging.holdUse());

        CombatRanged.Decision release = CombatRanged.decide(new CombatRanged.Observation(
                true,
                true,
                true,
                4,
                2,
                2,
                true,
                "minecraft:crossbow",
                25,
                25,
                10.0,
                false,
                -1.0,
                false,
                0,
                CombatLoadout.RangedChoice.CROSSBOW,
                false));
        assertEquals(CombatRanged.State.RELEASE, release.next());
        assertTrue(release.release());
    }

    @Test
    void rangedStateFallsBackOnBlockingOrNoAmmo() {
        CombatRanged.Decision blocking = CombatRanged.decide(new CombatRanged.Observation(
                true,
                true,
                true,
                8,
                1,
                1,
                true,
                "minecraft:bow",
                20,
                20,
                10.0,
                true,
                -1.0,
                false,
                0,
                CombatLoadout.RangedChoice.BOW,
                false));
        assertTrue(blocking.switchToMelee());

        CombatRanged.Decision noAmmo = CombatRanged.decide(new CombatRanged.Observation(
                true, true, true, 0, 0, 0, false, "minecraft:bow", 0, 20,
                10.0, false, -1.0, false, 0,
                CombatLoadout.RangedChoice.BOW, false));
        assertTrue(noAmmo.switchToMelee());
        assertEquals(CombatRanged.State.UNAVAILABLE, noAmmo.next());
    }


    @Test
    void closeRangeFallsBackToMeleeInsteadOfDrawing() {
        CombatRanged.Decision close = CombatRanged.decide(new CombatRanged.Observation(
                true, true, true, 8, 1, 1, false, null, 0, 20,
                5.9, false, -1.0, false, 0,
                CombatLoadout.RangedChoice.BOW, false));
        assertTrue(close.switchToMelee());
        assertFalse(close.startUse());
        assertFalse(close.release());

        CombatRanged.Decision edge = CombatRanged.decide(new CombatRanged.Observation(
                true, true, true, 8, 1, 1, false, null, 0, 20,
                6.0, false, -1.0, false, 0,
                CombatLoadout.RangedChoice.BOW, false));
        assertTrue(edge.startUse());
        assertFalse(edge.switchToMelee());
    }

    @Test
    void aChargedCrossbowDoesNotQuickShotAtCloseRange() {
        CombatRanged.Decision close = CombatRanged.decide(new CombatRanged.Observation(
                true, true, true, 4, 2, 2, false, null, 0, 25,
                5.9, false, -1.0, false, 0,
                CombatLoadout.RangedChoice.CROSSBOW, true));
        assertTrue(close.switchToMelee());
        assertFalse(close.quickShot());
        assertFalse(close.release());
    }

    private static CombatRanged.Observation observation(
            boolean using,
            boolean want,
            int useTicks,
            int charge,
            int selected,
            int ranged,
            double projectile,
            boolean blocking) {
        return new CombatRanged.Observation(
                true,
                want,
                true,
                8,
                ranged,
                selected,
                using,
                "minecraft:bow",
                useTicks,
                charge,
                10.0,
                blocking,
                projectile,
                false,
                0,
                CombatLoadout.RangedChoice.BOW,
                false);
    }
}
