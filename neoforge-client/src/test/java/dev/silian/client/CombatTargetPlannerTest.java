package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class CombatTargetPlannerTest {
    private static final UUID OPPONENT =
            UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID THIRD_PARTY =
            UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");

    @Test
    void pveSelectsAnExplicitHostileType() {
        CombatTarget zombie = CombatFixtures.target(1, "minecraft:zombie", 3.0);
        CombatTarget blaze = CombatFixtures.target(2, "minecraft:blaze", 4.0);
        CombatTargetPlanner.Plan plan = planPve(List.of(zombie, blaze));

        assertEquals(zombie, plan.target());
        assertEquals(2, plan.candidates());
        assertFalse(plan.attackPaused());
        assertFalse(plan.mustStop());
    }

    @Test
    void nearbyZombieSelfDefenceOutranksADrawingSkeleton() {
        CombatTarget drawing = CombatFixtures.drawingRangedTarget(
                1, "minecraft:skeleton", 10.0);
        CombatTarget melee = CombatFixtures.target(2, "minecraft:zombie", 2.0);
        assertTrue(drawing.drawingRanged());
        CombatTargetPlanner.Plan plan = planPve(List.of(drawing, melee));
        assertEquals(melee, plan.target());
        assertFalse(plan.retained());
        assertEquals(2, plan.candidates());
    }


    @Test
    void pveSelectsSlimeAndHoglinFamiliesThatAreEnemyButNotMonster() {
        CombatTarget slime = CombatFixtures.target(1, "minecraft:slime", 2.0);
        CombatTarget magmaCube = CombatFixtures.target(2, "minecraft:magma_cube", 3.0);
        CombatTarget hoglin = CombatFixtures.target(3, "minecraft:hoglin", 4.0);
        CombatTargetPlanner.Plan plan = planPve(List.of(slime, magmaCube, hoglin));
        assertEquals(slime, plan.target());
        assertEquals(3, plan.candidates());
    }



    @Test
    void pveKeepsAnUnactionableCurrentTargetUntilANewBodyIsAttackable() {
        CombatTarget current = CombatFixtures.target(1, "minecraft:zombie", 8.0);
        CombatTarget closer = CombatFixtures.target(2, "minecraft:skeleton", 7.0);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "pve", List.of(current, closer), 1, null, Set.of(), 16);
        assertEquals(current, plan.target(), "target commitment keeps a far current target");
        assertTrue(plan.retained());

        CombatTarget attackable = CombatFixtures.target(2, "minecraft:skeleton", 2.8);
        CombatTargetPlanner.Plan switched = CombatTargetPlanner.plan(
                "pve", List.of(current, attackable), 1, null, Set.of(), 16);
        assertEquals(attackable, switched.target(),
                "a new body already in attack reach replaces an unattacakble current target");
        assertFalse(switched.retained());
    }


    @Test
    void twoZombiesDoNotChurnUntilOneIsAttackable() {
        CombatTarget current = CombatFixtures.target(1, "minecraft:zombie", 8.0);
        CombatTarget closer = CombatFixtures.target(2, "minecraft:zombie", 6.5);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "pve", List.of(current, closer), 1, null, Set.of(), 16);
        assertEquals(current, plan.target());
        assertTrue(plan.retained());
        assertEquals(2, plan.candidates());

        CombatTarget inReach = CombatFixtures.target(2, "minecraft:zombie", 2.9);
        CombatTargetPlanner.Plan switched = CombatTargetPlanner.plan(
                "pve", List.of(current, inReach), 1, null, Set.of(), 16);
        assertEquals(inReach, switched.target());
        assertFalse(switched.retained());
    }

    @Test
    void aFusedCreeperCompetesAsANormalTarget() {
        CombatTarget creeper = CombatFixtures.creeperTarget(1, 5.0, 0.89F, false);
        CombatTarget zombie = CombatFixtures.target(2, "minecraft:zombie", 2.0);
        CombatTargetPlanner.Plan plan = planPve(
                List.of(creeper, zombie), CombatTargetProfile.TEST_ALL);
        assertEquals(zombie, plan.target());
        assertFalse(plan.retained());
        assertEquals(2, plan.candidates());
    }

    @Test
    void aDormantCreeperDoesNotOutrankACloserZombie() {
        CombatTarget creeper = CombatFixtures.creeperTarget(1, 5.0, 0.0F, false);
        CombatTarget zombie = CombatFixtures.target(2, "minecraft:zombie", 2.0);
        CombatTargetPlanner.Plan plan = planPve(
                List.of(creeper, zombie), CombatTargetProfile.TEST_ALL);
        assertEquals(zombie, plan.target());
        assertEquals(2, plan.candidates());
    }

    @Test
    void aSelectionTieUsesEntityId() {
        CombatTarget second = CombatFixtures.target(2, "minecraft:zombie", 5.0);
        CombatTarget first = CombatFixtures.target(1, "minecraft:zombie", 5.0);
        CombatTargetPlanner.Plan plan = planPve(List.of(second, first));
        assertEquals(first, plan.target());
        assertEquals(2, plan.candidates());
    }

    @Test
    void aDeadCurrentTargetFallsBackToALiveCandidate() {
        CombatTarget dead = CombatFixtures.target(
                1,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes("dead-current".getBytes()),
                2.0,
                false,
                true,
                false,
                false,
                false,
                0.0F,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false);
        CombatTarget live = CombatFixtures.target(2, "minecraft:skeleton", 5.0);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "pve", List.of(dead, live), 1, null, Set.of(), 16);
        assertEquals(live, plan.target());
        assertFalse(plan.retained());
        assertEquals(1, plan.candidates());
    }

    @Test
    void pveSwitchesWhenCurrentTargetIsGone() {
        CombatTarget current = CombatFixtures.target(1, "minecraft:zombie", 8.0);
        CombatTarget closer = CombatFixtures.target(2, "minecraft:skeleton", 2.0);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "pve", List.of(closer), 1, null, Set.of(), 16);
        assertEquals(closer, plan.target());
        assertFalse(plan.retained());
    }

    @Test
    void pveDropsATargetBeyondTheLeash() {
        CombatTarget beyondLeash = CombatFixtures.target(1, "minecraft:zombie", 20.5);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "pve", List.of(beyondLeash), 1, null, Set.of(), 16);
        assertNull(plan.target());
        assertEquals(0, plan.candidates());
    }

    @Test
    void pveNearbyPlayerPausesThenStopsTheFight() {
        CombatTarget zombie = CombatFixtures.target(1, "minecraft:zombie", 2.5);
        CombatTarget near = CombatFixtures.playerTarget(2, THIRD_PARTY, 5.0);
        CombatTargetPlanner.Plan paused = planPve(List.of(zombie, near));
        assertEquals(zombie, paused.target());
        assertTrue(paused.attackPaused());
        assertFalse(paused.mustStop());
        assertEquals(5.0, paused.nearestOtherPlayerDistance(), 1.0E-9);

        CombatTarget veryNear = CombatFixtures.playerTarget(2, THIRD_PARTY, 2.9);
        CombatTargetPlanner.Plan stopped = planPve(List.of(zombie, veryNear));
        assertTrue(stopped.mustStop());
        assertTrue(stopped.attackPaused());
    }

    @Test
    void duelOnlySelectsTheAllowlistedOpponent() {
        CombatTarget opponent = CombatFixtures.playerTarget(1, OPPONENT, 3.0);
        CombatTarget thirdParty = CombatFixtures.playerTarget(2, THIRD_PARTY, 2.0);
        CombatTarget zombie = CombatFixtures.target(3, "minecraft:zombie", 0.5);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "duel",
                List.of(opponent, thirdParty, zombie),
                0,
                OPPONENT,
                Set.of(OPPONENT),
                16);
        assertEquals(opponent, plan.target());
        assertEquals(1, plan.candidates());
        assertEquals(2.0, plan.nearestOtherPlayerDistance(), 1.0E-9);
        assertTrue(plan.thirdPartyNearby());
        assertFalse(plan.mustStop());
    }

    @Test
    void duelRejectsAnOpponentMissingFromTheAllowlist() {
        CombatTarget opponent = CombatFixtures.playerTarget(1, OPPONENT, 3.0);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "duel", List.of(opponent), 0, OPPONENT, Set.of(), 16);
        assertNull(plan.target());
        assertEquals(0, plan.candidates());
    }

    @Test
    void duelAcceptsTheTargetFlagWhenTheCallerSetIsEmpty() {
        CombatTarget opponent = new CombatTarget(
                1,
                "minecraft:player",
                OPPONENT,
                0.0,
                0.0,
                3.0,
                3.0,
                20.0F,
                true,
                true,
                true,
                true,
                false,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "duel", List.of(opponent), 0, OPPONENT, Set.of(), 16);
        assertEquals(opponent, plan.target());
    }

    @Test
    void duelDoesNotCountTheOpponentAsAThirdParty() {
        CombatTarget opponent = CombatFixtures.playerTarget(1, OPPONENT, 2.0);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "duel", List.of(opponent), 0, OPPONENT, Set.of(OPPONENT), 16);
        assertFalse(plan.thirdPartyNearby());
        assertFalse(plan.attackPaused());
        assertEquals(Double.POSITIVE_INFINITY, plan.nearestOtherPlayerDistance());
    }

    @Test
    void duelPausesWhenAThirdPartyIsInsideSweepRange() {
        CombatTarget opponent = CombatFixtures.playerTarget(1, OPPONENT, 2.0);
        CombatTarget thirdParty = CombatFixtures.playerTarget(2, THIRD_PARTY, 2.9);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "duel",
                List.of(opponent, thirdParty),
                0,
                OPPONENT,
                Set.of(OPPONENT),
                16);
        assertTrue(plan.thirdPartyNearby());
        assertTrue(plan.attackPaused());
        assertEquals(2.9, plan.nearestOtherPlayerDistance(), 1.0E-9);
    }

    @Test
    void unknownModeSelectsNothing() {
        CombatTarget zombie = CombatFixtures.target(1, "minecraft:zombie", 2.0);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "invalid", List.of(zombie), 0, null, Set.of(), 16);
        assertEquals(0, plan.candidates());
        assertNull(plan.target());
    }

    private static CombatTargetPlanner.Plan planPve(List<CombatTarget> targets) {
        return CombatTargetPlanner.plan("pve", targets, -1, null, Set.of(), 16);
    }

    private static CombatTarget target(
            int id,
            String type,
            double distance,
            boolean monster,
            boolean creeper,
            boolean allowlisted,
            boolean player) {
        return CombatFixtures.target(
                id,
                type,
                UUID.nameUUIDFromBytes(("type-" + id).getBytes()),
                distance,
                player,
                monster,
                creeper,
                allowlisted,
                true,
                10.0F,
                distance <= 3.0,
                true,
                false,
                false,
                false);
    }


    @Test
    void passiveProfileAcceptsOnlyTheCommonFarmAnimals() {
        List<String> allowed = List.of(
                "minecraft:cow",
                "minecraft:sheep",
                "minecraft:pig",
                "minecraft:chicken",
                "minecraft:rabbit",
                "minecraft:horse",
                "minecraft:donkey",
                "minecraft:mule",
                "minecraft:llama",
                "minecraft:trader_llama");
        int id = 1;
        for (String type : allowed) {
            CombatTargetPlanner.Plan plan = planPve(
                    List.of(passiveTarget(id, type, 2.0)), CombatTargetProfile.PASSIVE);
            assertEquals(type, plan.target().type(), type);
            assertEquals(1, plan.candidates(), type);
            id++;
        }
    }

    @Test
    void passiveProfileRejectsVillagersPetsPlayersAndHostiles() {
        List<CombatTarget> rejected = List.of(
                passiveTarget(1, "minecraft:villager", 2.0),
                passiveTarget(2, "minecraft:wolf", 2.0),
                passiveTarget(3, "minecraft:cat", 2.0),
                passiveTarget(4, "minecraft:parrot", 2.0),
                CombatFixtures.playerTarget(5, THIRD_PARTY, 2.0),
                CombatFixtures.target(6, "minecraft:zombie", 2.0),
                CombatFixtures.creeperTarget(7, 2.0, 0.0F, false),
                passiveTarget(8, "mymod:cow", 2.0));
        CombatTargetPlanner.Plan plan = planPve(rejected, CombatTargetProfile.PASSIVE);
        assertNull(plan.target());
        assertEquals(0, plan.candidates());
    }

    @Test
    void simplePveChoosesTheNearestHostileIncludingCreepers() {
        CombatTarget skeleton = CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0);
        CombatTarget zombie = CombatFixtures.target(2, "minecraft:zombie", 5.0);
        CombatTarget creeper = CombatFixtures.creeperTarget(3, 2.0, 0.0F, false);
        CombatTargetPlanner.Plan nearestZombie = planPve(List.of(skeleton, zombie));
        assertEquals(zombie, nearestZombie.target());
        CombatTargetPlanner.Plan nearestCreeper = planPve(List.of(skeleton, zombie, creeper));
        assertEquals(creeper, nearestCreeper.target());
    }

    @Test
    void creeperProfileOnlyAcceptsCreepers() {
        CombatTarget zombie = CombatFixtures.target(1, "minecraft:zombie", 1.0);
        CombatTarget cow = passiveTarget(2, "minecraft:cow", 1.0);
        CombatTarget creeper = CombatFixtures.creeperTarget(3, 4.0, 0.0F, false);
        CombatTargetPlanner.Plan plan = planPve(
                List.of(zombie, cow, creeper), CombatTargetProfile.CREEPER);
        assertEquals(creeper, plan.target());
        assertEquals(1, plan.candidates());
        assertTrue(plan.creeperPresent());
        assertEquals(4.0, plan.nearestCreeperDistance(), 1.0E-9);
    }

    @Test
    void testAllProfileIsTheUnionOfTheThreeFamilies() {
        CombatTarget zombie = CombatFixtures.target(1, "minecraft:zombie", 4.0);
        CombatTarget cow = passiveTarget(2, "minecraft:cow", 3.0);
        CombatTarget creeper = CombatFixtures.creeperTarget(3, 2.0, 0.89F, false);
        CombatTargetPlanner.Plan plan = planPve(
                List.of(zombie, cow, creeper), CombatTargetProfile.TEST_ALL);
        assertEquals(creeper, plan.target());
        assertEquals(3, plan.candidates());
    }


    @Test
    void duelOnlyAllowsTheHostileProfile() {
        CombatTarget opponent = CombatFixtures.playerTarget(1, OPPONENT, 2.0);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "duel",
                List.of(opponent),
                0,
                OPPONENT,
                Set.of(OPPONENT),
                16,
                CombatTargetProfile.TEST_ALL);
        assertNull(plan.target());
        assertEquals(0, plan.candidates());
    }

    @Test
    void passiveProfileKeepsCommitmentUntilANewBodyIsAttackable() {
        CombatTarget current = passiveTarget(1, "minecraft:cow", 8.0);
        CombatTarget closer = passiveTarget(2, "minecraft:pig", 7.0);
        CombatTargetPlanner.Plan plan = CombatTargetPlanner.plan(
                "pve",
                List.of(current, closer),
                1,
                null,
                Set.of(),
                16,
                CombatTargetProfile.PASSIVE);
        assertEquals(current, plan.target());
        assertTrue(plan.retained());

        CombatTarget inReach = passiveTarget(2, "minecraft:pig", 2.8);
        CombatTargetPlanner.Plan switched = CombatTargetPlanner.plan(
                "pve",
                List.of(current, inReach),
                1,
                null,
                Set.of(),
                16,
                CombatTargetProfile.PASSIVE);
        assertEquals(inReach, switched.target());
        assertFalse(switched.retained());
    }

    @Test
    void passiveProfileKeepsThePlayerSafetyRules() {
        CombatTarget cow = passiveTarget(1, "minecraft:cow", 2.0);
        CombatTarget nearPlayer = CombatFixtures.playerTarget(2, THIRD_PARTY, 2.9);
        CombatTargetPlanner.Plan plan = planPve(
                List.of(cow, nearPlayer), CombatTargetProfile.PASSIVE);
        assertEquals(cow, plan.target());
        assertTrue(plan.mustStop());
        assertTrue(plan.attackPaused());
    }

    @Test
    void nonTargetCreeperFactsExcludeTheEngagedCreeper() {
        CombatTarget engaged = CombatFixtures.creeperTarget(1, 2.0, 0.89F, false);
        CombatTarget other = CombatFixtures.creeperTarget(2, 5.0, 0.3F, true);
        CombatTargetPlanner.Plan plan = planPve(
                List.of(engaged, other), CombatTargetProfile.CREEPER);
        assertEquals(engaged, plan.target());
        assertEquals(2.0, plan.nearestCreeperDistance(), 1.0E-9);
        assertEquals(5.0, plan.nearestOtherCreeperDistance(), 1.0E-9);
        assertTrue(plan.otherCreeperSwelling());
        assertTrue(plan.otherCreeperPresent());

        CombatTargetPlanner.Plan alone = planPve(
                List.of(engaged), CombatTargetProfile.CREEPER);
        assertFalse(alone.otherCreeperPresent());
        assertEquals(Double.POSITIVE_INFINITY, alone.nearestOtherCreeperDistance());
    }

    private static CombatTarget passiveTarget(int id, String type, double distance) {
        return CombatFixtures.target(
                id,
                type,
                UUID.nameUUIDFromBytes(("passive-" + id).getBytes()),
                distance,
                false,
                false,
                false,
                false,
                true,
                10.0F,
                distance <= 3.0,
                true,
                false,
                false,
                false);
    }

    private static CombatTargetPlanner.Plan planPve(
            List<CombatTarget> targets, CombatTargetProfile profile) {
        return CombatTargetPlanner.plan("pve", targets, -1, null, Set.of(), 16, profile);
    }
}
