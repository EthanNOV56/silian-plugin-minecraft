package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class AutoDefenseTest {
    private static final UUID PLAYER =
            UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID ATTACKER =
            UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @Test
    void drawingAtSixtyFourIsObservedButSixtyFiveIsNot() {
        assertEquals(
                ATTACKER,
                AutoDefense.selectAttacker(
                                List.of(target(1, ATTACKER, 64.0, false, true, true, true)),
                                null,
                                PLAYER)
                        .uuid());
        assertNull(AutoDefense.selectAttacker(
                List.of(target(1, ATTACKER, 65.0, false, true, true, true)), null, PLAYER));
    }

    @Test
    void meleeSwingStaysInsideFourAndAHalfBlocks() {
        assertEquals(
                ATTACKER,
                AutoDefense.selectAttacker(
                                List.of(target(1, ATTACKER, 4.5, true, false, true, true)),
                                null,
                                PLAYER)
                        .uuid());
        assertNull(AutoDefense.selectAttacker(
                List.of(target(1, ATTACKER, 4.6, true, false, true, true)), null, PLAYER));
    }

    @Test
    void aSwingOrDrawAimedAwayDoesNotTriggerAutoAggro() {
        assertNull(AutoDefense.selectAttacker(
                List.of(target(1, ATTACKER, 4.0, true, false, true, false)), null, PLAYER));
        assertNull(AutoDefense.selectAttacker(
                List.of(target(1, ATTACKER, 30.0, false, true, true, false)), null, PLAYER));
    }

    @Test
    void aPrechargedCrossbowHeldAndAimedAtThePlayerTriggersAuto() {
        assertEquals(
                ATTACKER,
                AutoDefense.selectAttacker(
                                List.of(target(1, ATTACKER, 30.0, false, false, true, true, true)),
                                null,
                                PLAYER)
                        .uuid());
    }

    @Test
    void aCrossbowAimedAwayDoesNotTriggerAuto() {
        assertNull(AutoDefense.selectAttacker(
                List.of(target(1, ATTACKER, 30.0, false, false, true, false, true)),
                null,
                PLAYER));
    }

    @Test
    void aBowOnlyHeldWithoutDrawingDoesNotTriggerAuto() {
        assertNull(AutoDefense.selectAttacker(
                List.of(target(1, ATTACKER, 30.0, false, false, true, true, false)), null, PLAYER));
    }

    @Test
    void rangedAimerSelectsOnlyBowOrCrossbowAimAtUs() {
        assertEquals(
                ATTACKER,
                AutoDefense.selectRangedAimer(
                                List.of(target(1, ATTACKER, 30.0, false, true, true, true)),
                                PLAYER)
                        .uuid());
        assertEquals(
                ATTACKER,
                AutoDefense.selectRangedAimer(
                                List.of(target(1, ATTACKER, 16.0, false, false, true, true, true)),
                                PLAYER)
                        .uuid());
        assertNull(AutoDefense.selectRangedAimer(
                List.of(target(1, ATTACKER, 4.0, true, false, true, true)), PLAYER));
        assertNull(AutoDefense.selectRangedAimer(
                List.of(target(1, ATTACKER, 30.0, false, true, true, false)), PLAYER));
        assertNull(AutoDefense.selectRangedAimer(
                List.of(target(1, ATTACKER, 30.0, false, false, true, true, false)), PLAYER));
        assertNull(AutoDefense.selectRangedAimer(
                List.of(target(1, ATTACKER, 30.0, false, false, true, true, true, false)),
                PLAYER));
    }

    @Test
    void multipleAimersPickTheNearestWithoutDueling() {
        UUID second = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        assertEquals(
                second,
                AutoDefense.selectRangedAimer(
                                List.of(
                                        target(1, ATTACKER, 30.0, false, true, true, true),
                                        target(2, second, 10.0, false, true, true, true)),
                                PLAYER)
                        .uuid());
    }

    @Test
    void hurtFallbackWithoutProjectileSelectsNearestMeleePlayer() {
        assertEquals(
                ATTACKER,
                AutoDefense.selectHurtFallback(
                                List.of(target(1, ATTACKER, 4.0, false, false, true, false)),
                                false,
                                PLAYER)
                        .uuid());
        assertNull(AutoDefense.selectHurtFallback(
                List.of(target(1, ATTACKER, 4.6, false, false, true, false)), false, PLAYER));
        assertNull(AutoDefense.selectHurtFallback(
                List.of(target(1, PLAYER, 4.0, true, false, true, false)), false, PLAYER));
        assertNull(AutoDefense.selectHurtFallback(List.of(), false, PLAYER));
    }

    @Test
    void hurtFallbackWithProjectileUsesSixteenToSixtyFourAndLos() {
        assertEquals(
                ATTACKER,
                AutoDefense.selectHurtFallback(
                                List.of(target(1, ATTACKER, 16.0, false, false, true, false)),
                                true,
                                PLAYER)
                        .uuid());
        assertNull(AutoDefense.selectHurtFallback(
                List.of(target(1, ATTACKER, 15.9, false, false, true, false)), true, PLAYER));
        assertNull(AutoDefense.selectHurtFallback(
                List.of(target(1, ATTACKER, 30.0, false, false, false, false)), true, PLAYER));
    }

    @Test
    void unarmedFacingAwayStillDoesNotTrigger() {
        assertNull(AutoDefense.selectAttacker(
                List.of(target(1, ATTACKER, 4.0, true, false, true, false)), null, PLAYER));
    }

    @Test
    void projectileOwnerWinsEvenWithoutSwingDrawDamageOrLos() {
        CombatTarget owner = target(1, ATTACKER, 60.0, false, false, false, false);
        assertEquals(
                ATTACKER,
                AutoDefense.selectAttacker(
                                List.of(owner),
                                new CombatBody.ProjectileThreat(3.0, ATTACKER),
                                PLAYER)
                        .uuid());
    }

    @Test
    void projectileWithoutOwnerOrOwnedBySelfIsIgnored() {
        CombatTarget other = target(1, ATTACKER, 30.0, false, false, true, false);
        assertNull(AutoDefense.selectAttacker(
                List.of(other), new CombatBody.ProjectileThreat(3.0, null), PLAYER));
        assertNull(AutoDefense.selectAttacker(
                List.of(other), new CombatBody.ProjectileThreat(3.0, PLAYER), PLAYER));
    }

    private static CombatTarget target(
            int id,
            UUID uuid,
            double distance,
            boolean swinging,
            boolean drawing,
            boolean hasLos,
            boolean aiming) {
        return target(id, uuid, distance, swinging, drawing, hasLos, aiming, false);
    }

    private static CombatTarget target(
            int id,
            UUID uuid,
            double distance,
            boolean swinging,
            boolean drawing,
            boolean hasLos,
            boolean aiming,
            boolean crossbow) {
        return target(id, uuid, distance, swinging, drawing, hasLos, aiming, crossbow, crossbow);
    }

    private static CombatTarget target(
            int id,
            UUID uuid,
            double distance,
            boolean swinging,
            boolean drawing,
            boolean hasLos,
            boolean aiming,
            boolean crossbow,
            boolean crossbowCharged) {
        return new CombatTarget(
                id,
                "minecraft:player",
                uuid,
                0.0,
                0.0,
                distance,
                distance,
                20.0F,
                true,
                false,
                hasLos,
                true,
                false,
                false,
                true,
                swinging,
                false,
                false,
                false,
                false,
                drawing,
                20,
                true,
                0.0F,
                -1,
                false,
                0.25,
                0.0,
                0.0,
                0.0,
                aiming,
                crossbow,
                0.6,
                1.8,
                crossbowCharged);
    }
}
