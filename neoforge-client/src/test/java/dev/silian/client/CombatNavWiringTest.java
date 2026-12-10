package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.AStarCombatPlanner;
import dev.silian.client.nav.NavPlayer;
import dev.silian.client.nav.CombatNavThreat;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end wiring: the real {@link CombatController} PvE policy with the M3b
 * navigator service over a deterministic fake body/nav body.
 *
 * <p>The fake nav body is a flat world with an optional one-block wall so a
 * CHASE route has to detour. That distinguishes navigator input from the
 * existing straight-line local approach while still letting the real PvE attack
 * and look policy run on top.
 */
final class CombatNavWiringTest {

    private static final int GROUND = NavTestWorld.GROUND;
    private static final UUID MOB_UUID = UUID.nameUUIDFromBytes("wiring-mob".getBytes());
    private static final UUID OPPONENT_UUID =
            UUID.nameUUIDFromBytes("wiring-opponent".getBytes());

    @TempDir
    Path gameDirectory;

    @Test
    void chaseUsesTheNavigatorWhileAttackAndLookStayPolicyOwned() {
        Harness body = new Harness();
        body.mobZ = 8.5;
        HarnessNavBody navBody = new HarnessNavBody(body);
        navBody.wallZ = 4; // detour through the x=1 gap
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        boolean sawActive = false;
        boolean lookRanWhileActive = false;
        boolean hotbarChangedWhileActive = false;
        float maxLeftWhileActive = 0.0F;
        for (int tick = 0; tick < 90 && controller.isActive(); tick++) {
            int looksBeforeTick = body.lookCalls;
            int hotbarBeforeTick = body.selectHotbarCalls;
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if (CombatNavService.STATE_ACTIVE.equals(controller.combatNavPathState())) {
                sawActive = true;
                if (body.lookCalls > looksBeforeTick) {
                    lookRanWhileActive = true;
                }
                if (body.selectHotbarCalls != hotbarBeforeTick) {
                    hotbarChangedWhileActive = true;
                }
                maxLeftWhileActive = Math.max(maxLeftWhileActive, Math.abs(body.inputLeft));
            }
        }

        assertTrue(sawActive, "CHASE must produce an active navigator route");
        assertTrue(maxLeftWhileActive > 0.1F,
                "navigator path must detour around the wall, left=" + maxLeftWhileActive);
        assertTrue(lookRanWhileActive,
                "look/aim must still run on navigator-owned movement ticks");
        assertTrue(body.attacks > 0, "attack must stay owned by the PvE policy");
        assertFalse(hotbarChangedWhileActive,
                "navigator movement must not own hotbar selection");
        assertTrue(controller.combatNavigatorConfigured());
    }

    @Test
    void retreatUsesTheNavigatorAndBacksAway() {
        Harness body = new Harness();
        body.health = 5.0F;
        body.mobZ = 4.5;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        boolean sawRetreatActive = false;
        float retreatForward = 0.0F;
        double startZ = body.z;
        for (int tick = 0; tick < 80 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if (CombatNavService.STATE_ACTIVE.equals(controller.combatNavPathState())
                    && "retreat".equals(controller.combatNavMode())
                    && nav.lastMove() != null) {
                sawRetreatActive = true;
                retreatForward = nav.lastMove().forward();
            }
        }

        assertTrue(sawRetreatActive, "RETREAT must produce an active navigator route");
        assertTrue(retreatForward < -0.1F,
                "RETREAT movement must point away from the target, forward=" + retreatForward);
        assertTrue(body.z < startZ - 1.0, "the player must actually move away");
        assertEquals(CombatStatus.DONE, controller.status().state());
        assertEquals("low_health", controller.status().stopReason());
    }

    @Test
    void flagOffNeverCapturesAndKeepsLegacyPveMovement() {
        Harness body = new Harness();
        body.mobZ = 6.5;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        // No navigation.json in the temp game directory -> safe/off.
        CombatController controller = controller(body, nav);
        start(controller);

        boolean sawLegacyForward = false;
        for (int tick = 0; tick < 40 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if (body.inputForward == 1.0F && body.inputLeft == 0.0F) {
                sawLegacyForward = true;
            }
        }

        assertEquals(0, navBody.captures, "flag off must never capture a combat snapshot");
        assertEquals(CombatNavService.STATE_OFF, controller.combatNavPathState());
        assertNull(controller.combatNavMode());
        assertFalse(controller.combatNavigatorEnabled());
        assertTrue(sawLegacyForward, "legacy local approach must still run");
        assertTrue(body.attacks > 0, "flag off must still attack normally");
    }

    @Test
    void targetInsideAttackBandUsesHoldWithoutPlanning() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);
        boolean sawHold = false;
        boolean sawLocalSpacing = false;
        for (int tick = 0; tick < 30 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if ("hold".equals(controller.combatNavMode())) {
                sawHold = true;
                sawLocalSpacing |= body.inputForward != 0.0F || body.inputLeft != 0.0F;
            }
        }

        assertEquals(0, navBody.captures, "in-band spacing must not plan a route");
        assertTrue(sawHold, "the melee band must select the HOLD mode");
        assertEquals("hold", controller.combatNavMode());
        assertNotNull(nav.lastMove());
        assertTrue(nav.lastMove().hold(), "HOLD must return the zero-hold move");
        assertEquals(0.0F, nav.lastMove().forward());
        assertEquals(0.0F, nav.lastMove().left());
        assertTrue(sawLocalSpacing,
                "HOLD must release horizontal movement to the local spacing policy");
        assertTrue(body.attacks > 0);
    }

    @Test
    void rangedPvePolicyUsesKiteStandoff() {
        Harness body = new Harness();
        body.mobZ = 10.5;
        body.inventory = bowInventory();
        body.mainHandItem = "minecraft:bow";
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        boolean sawRanged = false;
        boolean sawKite = false;
        for (int tick = 0; tick < 40 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if (CombatSpec.STYLE_RANGED.equals(controller.status().style())) {
                sawRanged = true;
            }
            if ("kite".equals(controller.combatNavMode())) {
                sawKite = true;
            }
        }

        assertTrue(sawRanged, "the bow loadout must select the ranged policy");
        assertTrue(sawKite, "ranged ticks must select the KITE standoff");
        assertTrue(navBody.captures > 0, "KITE must request a bounded navigation goal");
    }

    @Test
    void creeperHitAndRunUsesKiteMovement() {
        Harness body = new Harness();
        body.mobCreeper = true;
        body.mobType = "minecraft:creeper";
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        boolean sawKite = false;
        for (int tick = 0; tick < 50 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if ("kite".equals(controller.combatNavMode())) {
                sawKite = true;
            }
        }

        assertTrue(sawKite, "the creeper hit-and-run retreat must use KITE");
        assertTrue(navBody.captures > 0, "creeper KITE must request a route");
        assertTrue(body.attacks > 0, "the local creeper attack decision must still run");
        assertEquals(AttackScheduler.STATE_CREEPER_BYPASS, controller.attackScheduleState(),
                "creeper attacks must bypass the melee cooldown scheduler");
        assertEquals(0, controller.attackScheduleCooldown(),
                "a bypassed creeper attack must not install a weapon cooldown");
    }

    @Test
    void meleeSwingsFollowTheSwordCadenceAndLookPrecedesAttack() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        for (int tick = 0; tick < 60 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }

        assertTrue(body.attackTicks.size() >= 3, "attacks=" + body.attackTicks);
        int expected = AttackScheduler.cooldownTicks("minecraft:iron_sword");
        for (int index = 1; index < body.attackTicks.size(); index++) {
            int gap = body.attackTicks.get(index) - body.attackTicks.get(index - 1);
            assertTrue(gap >= expected,
                    "sword swings must respect the " + expected + "-tick cadence, gap=" + gap);
        }
        for (int attackTick : body.attackTicks) {
            int look = body.eventLog.indexOf(attackTick + ":look");
            int attack = body.eventLog.indexOf(attackTick + ":attack");
            assertTrue(look >= 0 && look < attack,
                    "the local look must run before the scheduled swing at tick " + attackTick);
        }
        assertTrue(controller.attackScheduleCooldown() >= 0);
    }

    @Test
    void shieldIsReleasedThenAttackThenReRaised() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        body.offhandShield = true;
        body.shieldUseKeyHeld = true;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller, true);

        for (int tick = 0; tick < 40 && controller.isActive(); tick++) {
            if (!body.attackTicks.isEmpty()) {
                // After the scheduled swing, drop the sampled charge so the
                // inter-swing shield decision can actually request a raise
                // again (the fake otherwise reports a permanently full bar).
                body.attackStrength = 0.5F;
            }
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }

        assertFalse(body.shieldReleaseTicks.isEmpty(), "the shield must be released for an attack");
        assertFalse(body.attackTicks.isEmpty(), "the attack after the release must happen");
        int release = body.shieldReleaseTicks.get(0);
        int attack = body.attackTicks.get(0);
        assertTrue(attack >= release + AttackScheduler.SHIELD_DEACTIVATE_DELAY_TICKS,
                "release=" + release + " attack=" + attack
                        + " must wait two ticks after deactivation");
        boolean reRaised = false;
        for (int raiseTick : body.shieldRaiseTicks) {
            if (raiseTick >= attack + AttackScheduler.SHIELD_REACTIVATE_DELAY_TICKS) {
                reRaised = true;
            }
            assertFalse(raiseTick > attack
                            && raiseTick < attack + AttackScheduler.SHIELD_REACTIVATE_DELAY_TICKS,
                    "shield must not reactivate inside the 150 ms hold-off: " + raiseTick);
        }
        assertTrue(reRaised, "the local shield decision must resume after the hold-off");
    }

    @Test
    void attackGuardDropsSwingsWhenTheTargetLookupIsGone() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        for (int tick = 0; tick < 20 && body.attacks == 0; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }
        assertTrue(body.attacks > 0, "the baseline swing must happen before the guard test");
        body.targetLookupMissing = true;
        int attacksBefore = body.attacks;

        for (int tick = 0; tick < 20; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }

        assertEquals(attacksBefore, body.attacks,
                "no swing may be issued after the fresh target lookup is gone");
        assertEquals("target_lost", controller.targetGuardState());
        assertEquals("target_missing", controller.targetGuardDetail());
        assertTrue(controller.targetGuardRouteCleared(),
                "target_lost must request a nav-route clear");
    }

    @Test
    void attackGuardOutOfReachKeepsTheRouteOpen() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        for (int tick = 0; tick < 20 && body.attacks == 0; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }
        assertTrue(body.attacks > 0);
        body.targetLookupDistance = 3.6;
        int attacksBefore = body.attacks;
        for (int tick = 0; tick < 20; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }

        assertEquals(attacksBefore, body.attacks,
                "an out-of-reach fresh target must not be swung at");
        assertEquals("out_of_reach", controller.targetGuardState());
        assertFalse(controller.targetGuardRouteCleared(),
                "out_of_reach must keep the route for CHASE/local spacing");
    }

    @Test
    void attackGuardChangedIdentityClearsTheRoute() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        for (int tick = 0; tick < 20 && body.attacks == 0; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }
        assertTrue(body.attacks > 0);
        body.targetLookupType = "minecraft:skeleton";
        int attacksBefore = body.attacks;
        for (int tick = 0; tick < 20; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }

        assertEquals(attacksBefore, body.attacks,
                "a changed-identity fresh target must not be swung at");
        assertEquals("target_changed", controller.targetGuardState());
        assertTrue(controller.targetGuardRouteCleared(),
                "target_changed must request a nav-route clear");
    }

    @Test
    void scheduledSwingWaitsForTheLocalChargeGate() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        body.attackStrength = 0.5F;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }
        assertEquals(0, body.attacks,
                "the scheduler must not swing before the local 0.9 charge");
        assertEquals(AttackScheduler.STATE_NOT_CHARGED, controller.attackScheduleState());

        body.attackStrength = 1.0F;
        for (int tick = 0; tick < 20 && body.attacks == 0; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }
        assertTrue(body.attacks > 0, "a fully charged target must still be attacked");
    }

    @Test
    void holdHazardKeepsLocalSpacingInput() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        body.hazard = true;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        boolean sawHold = false;
        boolean sawLocalSideStep = false;
        for (int tick = 0; tick < 30 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if ("hold".equals(controller.combatNavMode())) {
                sawHold = true;
                if (body.inputLeft != 0.0F || body.inputForward != 0.0F) {
                    sawLocalSideStep = true;
                }
            }
        }

        assertTrue(sawHold, "the melee band must still select HOLD");
        assertTrue(sawLocalSideStep,
                "a hazard must keep the local spacing input instead of zeroing it");
    }

    @Test
    void swellingCreeperNearbyKeepsLocalBlastAwareMovement() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        body.mobHealth = 10.0F;
        body.secondaryCreeper = true;
        body.secondaryCreeperX = 3.0;
        body.secondaryCreeperZ = 2.0;
        body.secondaryCreeperSwelling = true;
        body.secondaryCreeperFuseTicks = 20;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        boolean sawAttack = false;
        boolean sawKiteOrLocalInput = false;
        for (int tick = 0; tick < 40 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if (body.attacks > 0) {
                sawAttack = true;
            }
            if (body.inputForward != 0.0F || body.inputLeft != 0.0F) {
                sawKiteOrLocalInput = true;
            }
        }

        assertTrue(sawAttack, "the low-health finish window must still attack");
        assertTrue(sawKiteOrLocalInput,
                "blast-volume spacing must keep a non-zero local movement input");
        assertNull(controller.combatNavMode(),
                "a swelling creeper nearby must suppress navigator HOLD/KITE");
        assertNull(nav.lastMove(), "the navigator must not own the blast tick");
    }

    @Test
    void shieldRaiseSurvivesNavigatorMovement() {
        Harness body = new Harness();
        body.mobZ = 8.5;
        // A parry-window projectile makes the existing PvE shield policy raise
        // while the zombie CHASE still belongs to the navigator.
        body.projectileImpactTicks = 3.0;
        body.offhandShield = true;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller, true);

        boolean sawActive = false;
        boolean shieldWhileActive = false;
        for (int tick = 0; tick < 90 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if (CombatNavService.STATE_ACTIVE.equals(controller.combatNavPathState())) {
                sawActive = true;
                if (body.shieldUseKeyHeld || body.offhandUses > 0) {
                    shieldWhileActive = true;
                }
            }
        }

        assertTrue(sawActive, "the zombie CHASE must use the navigator");
        assertTrue(shieldWhileActive,
                "the existing paranoid shield must still run on navigator ticks");
    }

    @Test
    void nearbySecondaryHostilesReachTheNavigatorButThePrimaryDoesNot() {
        Harness body = new Harness();
        body.mobZ = 8.5;
        body.secondaryCreeper = true;
        body.secondaryCreeperX = 3.0;
        body.secondaryCreeperZ = 2.0;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        List<CombatNavThreat> seen = List.of();
        for (int tick = 0; tick < 20 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if (!nav.lastThreats().isEmpty()) {
                seen = nav.lastThreats();
                break;
            }
        }

        assertEquals(1, seen.size(), "only the non-primary scan body is a nav threat");
        String primaryType = controller.status().targetType();
        assertNotNull(primaryType);
        assertNotEquals(primaryType, seen.get(0).type(),
                "the primary target must not be repeated as a secondary threat");
        assertTrue(seen.get(0).avoidanceRadius()
                        >= CombatNavThreat.MELEE_AVOIDANCE_RADIUS,
                "the secondary threat carries at least its melee envelope");
    }

    @Test
    void duelChaseUsesTheNavigatorAndStillAttacks() {
        Harness body = duelHarness();
        body.mobZ = 8.5;
        HarnessNavBody navBody = new HarnessNavBody(body);
        navBody.wallZ = 4; // detour through the x=1 gap
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        startDuel(controller);

        boolean sawChase = false;
        boolean sawActive = false;
        for (int tick = 0; tick < 90 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if ("chase".equals(controller.combatNavMode())) {
                sawChase = true;
            }
            if (CombatNavService.STATE_ACTIVE.equals(controller.combatNavPathState())) {
                sawActive = true;
            }
        }

        assertTrue(controller.combatNavigatorConfigured(), "duel must read the flag");
        assertTrue(controller.combatNavigatorEnabled(), "duel must enable the navigator");
        assertTrue(sawChase, "a far visible duel target must select CHASE");
        assertTrue(sawActive, "CHASE must produce an active route for a duel");
        assertTrue(body.attacks > 0, "attack stays controller-owned in a duel");
        assertTrue(body.z > 2.0, "the duel must actually close the gap");
    }

    @Test
    void duelInReachWithLosHoldsWithoutPlanning() {
        Harness body = duelHarness();
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        startDuel(controller);

        boolean sawHold = false;
        for (int tick = 0; tick < 20 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if ("hold".equals(controller.combatNavMode())) {
                sawHold = true;
            }
        }

        assertTrue(sawHold, "visible in-reach duel spacing must be HOLD");
        assertEquals(0, navBody.captures, "HOLD must not plan a route");
        assertNotNull(nav.lastMove());
        assertTrue(nav.lastMove().hold());
    }

    @Test
    void duelAtTheSharedReachBoundaryHoldsAndStillAttacks() {
        Harness body = duelHarness();
        // Centre distance ~3.08: inside the shared 3.2 centre budget but
        // outside the old 2.95/3.0 gates and the body's 2.9 inReach fact.
        body.mobZ = 3.0;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        startDuel(controller);

        boolean sawHold = false;
        for (int tick = 0; tick < 20 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            if ("hold".equals(controller.combatNavMode())) {
                sawHold = true;
            }
        }

        assertTrue(sawHold, "a target inside 3.2 must HOLD, not stop at 2.95");
        assertEquals(0, navBody.captures, "HOLD must not plan a route");
        assertNotNull(nav.lastMove());
        assertTrue(nav.lastMove().hold());
        assertTrue(body.attacks > 0, "HOLD must not suppress the legal swing");
    }

    @Test
    void duelInReachWithoutLosChasesInsteadOfHolding() {
        Harness body = duelHarness();
        body.mobZ = 2.4;
        body.mobLos = false;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        startDuel(controller);

        boolean sawChase = false;
        boolean sawHold = false;
        for (int tick = 0; tick < 12 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            sawChase |= "chase".equals(controller.combatNavMode());
            sawHold |= "hold".equals(controller.combatNavMode());
        }

        assertTrue(sawChase, "no LOS inside the band must ask for a LOS route");
        assertFalse(sawHold, "HOLD behind a wall would never restore the shot");
    }

    @Test
    void duelRangedWithLosKites() {
        Harness body = duelHarness();
        body.mobZ = 10.5;
        body.inventory = bowInventory();
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        startDuel(controller);

        boolean sawKite = false;
        for (int tick = 0; tick < 30 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            sawKite |= "kite".equals(controller.combatNavMode());
        }

        assertTrue(sawKite, "a visible ranged duel target must select KITE");
    }

    @Test
    void duelLowHealthRetreatsWithTheNavigator() {
        Harness body = duelHarness();
        body.mobZ = 6.5;
        body.health = 5.0F;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        startDuel(controller);

        double startZ = body.z;
        boolean sawRetreat = false;
        for (int tick = 0; tick < 40 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            sawRetreat |= "retreat".equals(controller.combatNavMode());
        }

        assertTrue(sawRetreat, "low-health duel must select RETREAT");
        assertTrue(body.z < startZ - 1.0, "RETREAT must actually back away");
    }

    @Test
    void duelNoPathFallsBackToLocalStepUpMovement() {
        Harness body = duelHarness();
        body.mobZ = 8.5;
        body.stepUp = true;
        HarnessNavBody navBody = new HarnessNavBody(body);
        navBody.wallZ = 4;
        navBody.wallMinX = -20;
        navBody.wallMaxX = 20; // full-width wall: A* has no route
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        startDuel(controller);

        boolean sawNoPath = false;
        boolean sawFallbackForward = false;
        boolean sawFallbackJump = false;
        for (int tick = 0; tick < 12 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            sawNoPath |= CombatNavService.STATE_NO_PATH.equals(
                    controller.combatNavPathState());
            if (body.inputForward >= 0.5F) {
                sawFallbackForward = true;
                sawFallbackJump |= body.inputJump;
            }
        }

        assertTrue(sawNoPath, "a full wall must be reported as no_path");
        assertTrue(sawFallbackForward,
                "no route must fall back to local forward movement, mode="
                        + controller.combatNavMode());
        assertTrue(sawFallbackJump,
                "the local fallback must still jump the one-block step");
        assertTrue(body.stepUpProbes > 0);
    }

    @Test
    void duelStepUpFallbackWorksWithTheFlagOff() {
        Harness body = duelHarness();
        body.mobZ = 5.5;
        body.stepUp = true;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        // No navigation.json -> flag off.
        CombatController controller = controller(body, nav);
        startDuel(controller);

        boolean sawJump = false;
        for (int tick = 0; tick < 16 && controller.isActive(); tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
            sawJump |= body.inputJump;
        }

        assertFalse(controller.combatNavigatorConfigured());
        assertEquals(0, navBody.captures);
        assertTrue(sawJump, "flag off must still step up a blocked local approach");
        assertTrue(body.stepUpProbes > 0);
    }

    @Test
    void navigatorFlagOffStillRunsAttackSchedulerAndGuard() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        CombatController controller = controller(body, nav);
        start(controller);

        assertFalse(controller.combatNavigatorConfigured(), "test requires nav flag off");
        for (int tick = 0; tick < 20; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }
        assertTrue(controller.attackSchedulingEnabled(),
                "attack execution must not depend on the navigator flag");
        assertNotEquals(AttackScheduler.STATE_DISABLED, controller.attackScheduleState());
    }

    @Test
    void executionOffDisablesSchedulerEvenWithNav() {
        Harness body = new Harness();
        body.mobZ = 2.4;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        try {
            controller.start(
                    CombatSpec.pve(300_000, 16, 6.0, "auto", false),
                    config(List.of(), false));
        } catch (ClientException exception) {
            throw new AssertionError("combat start failed", exception);
        }
        controller.onClientTick();
        worker.runAll();
        body.tick++;
        assertFalse(controller.attackSchedulingEnabled());
        assertEquals(AttackScheduler.STATE_DISABLED, controller.attackScheduleState());
    }

    @Test
    void duelNearbyLitCreeperDoesNotDisableTheOpponentExchange() {
        Harness body = duelHarness();
        body.mobZ = 2.2;
        body.secondaryCreeper = true;
        body.secondaryCreeperSwelling = true;
        body.secondaryCreeperX = 1.0;
        body.secondaryCreeperZ = 2.2;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        startDuel(controller);

        for (int tick = 0; tick < 30; tick++) {
            controller.onClientTick();
            worker.runAll();
            body.tick++;
        }
        assertTrue(body.attacks > 0,
                "a third-party lit creeper must not cancel the duel attack");
    }

    @Test
    void stopReleasesTheNavigatorAndItsWorkerState() {
        Harness body = new Harness();
        body.mobZ = 8.5;
        HarnessNavBody navBody = new HarnessNavBody(body);
        ManualExecutor worker = new ManualExecutor();
        CombatNavService nav = service(navBody, worker);
        writeAcceptance();
        CombatController controller = controller(body, nav);
        start(controller);

        controller.onClientTick();
        worker.runAll();
        body.tick++;
        controller.onClientTick();
        worker.runAll();
        body.tick++;

        controller.stop("owner_stop");

        assertFalse(nav.enabled());
        assertEquals(CombatNavService.STATE_OFF, controller.combatNavPathState());
        assertNull(controller.combatNavMode());
    }

    private CombatController controller(Harness body, CombatNavService nav) {
        return new CombatController(body, body.clock::get, nav);
    }

    private static Harness duelHarness() {
        Harness body = new Harness();
        body.mobPlayer = true;
        body.mobType = "minecraft:player";
        body.mobUuid = OPPONENT_UUID;
        return body;
    }

    private static CombatConfig config(List<UUID> allowlist, boolean combatExecution) {
        return new CombatConfig(
                true,
                allowlist,
                true,
                true,
                false,
                true,
                true,
                100,
                true,
                16,
                20,
                true,
                2,
                combatExecution);
    }

    private void startDuel(CombatController controller) {
        try {
            controller.start(
                    CombatSpec.duel(OPPONENT_UUID, 300_000, 16, "auto", false),
                    config(List.of(OPPONENT_UUID), true));
        } catch (ClientException exception) {
            throw new AssertionError("duel start failed", exception);
        }
    }

    private void start(CombatController controller) {
        start(controller, false);
    }

    private void start(CombatController controller, boolean shield) {
        try {
            controller.start(
                    CombatSpec.pve(300_000, 16, 6.0, "auto", shield),
                    config(List.of(), true));
        } catch (ClientException exception) {
            throw new AssertionError("combat start failed", exception);
        }
    }

    private static InventorySnapshot bowInventory() {
        List<InventorySlot> slots = new ArrayList<>(36);
        for (int slot = 0; slot < 36; slot++) {
            slots.add(InventorySlot.empty(slot));
        }
        slots.set(0, new InventorySlot(0, "minecraft:bow", 1));
        slots.set(1, new InventorySlot(1, "minecraft:iron_sword", 1));
        slots.set(2, new InventorySlot(2, "minecraft:arrow", 32));
        return new InventorySnapshot(
                0, slots, List.of(InventorySlot.empty(40)), List.of());
    }

    private CombatNavService service(HarnessNavBody body, Executor worker) {
        return new CombatNavService(
                body, gameDirectory, worker, System::currentTimeMillis, new AStarCombatPlanner());
    }

    private void writeAcceptance() {
        try {
            SecureFiles.writeAtomically(
                    NavigationConfig.pathInGameDirectory(gameDirectory),
                    "{\"preset\":\"acceptance\"}");
        } catch (IOException exception) {
            throw new AssertionError("failed to write navigation config", exception);
        }
    }

    /** Mutable fake player/target world for the real PvE/duel policy. */
    private static final class Harness implements CombatBody {
        private final AtomicLong clock = new AtomicLong();
        private double x = 0.5;
        private double y = GROUND;
        private double z = 0.5;
        private double mobX = 0.5;
        private double mobZ = 8.5;
        private String mobType = "minecraft:zombie";
        private UUID mobUuid = MOB_UUID;
        private boolean mobPlayer;
        private boolean mobLos = true;
        private boolean stepUp;
        private int stepUpProbes;
        private boolean mobCreeper;
        private boolean mobDrawingRanged;
        private boolean mobRangedWeapon;
        private int mobRangedDrawTicks;
        private float mobHealth = 20.0F;
        private boolean mobAlive = true;
        private float health = 20.0F;
        private float yaw;
        private int tick = 1;
        private int attacks;
        private int lookCalls;
        private int selectHotbarCalls;
        private int offhandUses;
        private boolean offhandShield;
        private boolean shieldUseKeyHeld;
        private boolean mainHandUsing;
        private double projectileImpactTicks = -1.0;
        private int selectedSlot;
        private String mainHandItem = "minecraft:iron_sword";
        private InventorySnapshot inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), null);
        private float inputForward;
        private float inputLeft;
        private boolean inputJump;
        private boolean inputSprint;
        private boolean targetLookupMissing;
        private Double targetLookupDistance;
        private String targetLookupType;
        private boolean hazard;
        private boolean hazardBehind;
        private boolean secondaryCreeper;
        private double secondaryCreeperX = 3.0;
        private double secondaryCreeperZ = 2.0;
        private boolean secondaryCreeperSwelling;
        private int secondaryCreeperFuseTicks = -1;
        private float secondaryCreeperHealth = 20.0F;
        private float attackStrength = 1.0F;
        private final List<Integer> attackTicks = new ArrayList<>();
        private final List<Integer> shieldRaiseTicks = new ArrayList<>();
        private final List<Integer> shieldReleaseTicks = new ArrayList<>();
        private final List<String> eventLog = new ArrayList<>();

        private CombatTarget targetOf() {
            double relX = mobX - x;
            double relZ = mobZ - z;
            double height = mobPlayer ? 1.8 : mobCreeper ? 1.7
                    : "minecraft:skeleton".equals(mobType) ? 1.99 : 1.95;
            double centreY = y + height / 2.0;
            double relY = centreY - (y + CombatBody.DEFAULT_EYE_HEIGHT);
            double distance = Math.sqrt(relX * relX + relY * relY + relZ * relZ);
            return new CombatTarget(
                    1,
                    mobType,
                    mobUuid,
                    relX,
                    relY,
                    relZ,
                    distance,
                    mobHealth,
                    mobAlive,
                    distance <= 2.9,
                    mobLos,
                    mobPlayer,
                    !mobPlayer,
                    mobCreeper,
                    mobPlayer,
                    false,
                    false,
                    false,
                    false,
                    false,
                    mobDrawingRanged,
                    mobRangedDrawTicks,
                    mobRangedWeapon,
                    0.0F,
                    -1,
                    false,
                    0.23,
                    0.0,
                    0.0,
                    0.0,
                    false,
                    false,
                    0.6,
                    height,
                    false);
        }

        /** Optional second hostile used by the swelling-creeper P1 scenario. */
        private CombatTarget secondaryCreeperOf() {
            double relX = secondaryCreeperX - x;
            double relZ = secondaryCreeperZ - z;
            double height = 1.7;
            double centreY = y + height / 2.0;
            double relY = centreY - (y + CombatBody.DEFAULT_EYE_HEIGHT);
            double distance = Math.sqrt(relX * relX + relY * relY + relZ * relZ);
            return new CombatTarget(
                    2,
                    "minecraft:creeper",
                    UUID.nameUUIDFromBytes("wiring-secondary-creeper".getBytes()),
                    relX,
                    relY,
                    relZ,
                    distance,
                    secondaryCreeperHealth,
                    true,
                    distance <= 2.9,
                    true,
                    false,
                    true,
                    true,
                    false,
                    false,
                    false,
                    secondaryCreeperSwelling,
                    false,
                    false,
                    false,
                    0,
                    false,
                    0.1F,
                    secondaryCreeperFuseTicks,
                    false,
                    0.25,
                    0.0,
                    0.0,
                    0.0,
                    false,
                    false,
                    0.6,
                    height,
                    false);
        }

        /** Copies a snapshot while overriding only the guard-visible facts. */
        private static CombatTarget guardCopy(
                CombatTarget source, double distance, String type) {
            double horizontal = Math.hypot(source.relativeX(), source.relativeZ());
            double scale = horizontal > 1.0E-6 ? distance / horizontal : 0.0;
            return new CombatTarget(
                    source.entityId(),
                    type,
                    source.uuid(),
                    source.relativeX() * scale,
                    source.relativeY(),
                    source.relativeZ() * scale,
                    distance,
                    source.health(),
                    source.alive(),
                    source.inReach(),
                    source.hasLos(),
                    source.player(),
                    source.monster(),
                    source.creeper(),
                    source.allowlisted(),
                    source.swinging(),
                    source.blocking(),
                    source.swelling(),
                    source.creative(),
                    source.spectator(),
                    source.drawingRanged(),
                    source.rangedDrawTicks(),
                    source.rangedWeapon(),
                    source.creeperSwell(),
                    source.creeperFuseTicks(),
                    source.creeperPowered(),
                    source.movementSpeed(),
                    source.velocityX(),
                    source.velocityY(),
                    source.velocityZ(),
                    source.aimingAtPlayer(),
                    source.crossbowWeapon(),
                    source.width(),
                    source.height(),
                    source.crossbowCharged());
        }

        @Override
        public PlayerState playerState() {
            boolean using = shieldUseKeyHeld || mainHandUsing;
            String useItemId = shieldUseKeyHeld
                    ? "minecraft:shield"
                    : mainHandUsing ? mainHandItem : null;
            return new PlayerState(
                    CombatFixtures.PLAYER_UUID,
                    health,
                    x,
                    y,
                    z,
                    yaw,
                    0.0F,
                    true,
                    inputSprint,
                    false,
                    false,
                    false,
                    0.0,
                    false,
                    false,
                    shieldUseKeyHeld,
                    false,
                    false,
                    false,
                    attackStrength,
                    mainHandItem,
                    tick,
                    0,
                    null,
                    0,
                    "Player",
                    selectedSlot,
                    using,
                    useItemId,
                    0,
                    offhandShield ? "minecraft:shield" : null,
                    20,
                    5.0F,
                    false,
                    false);
        }

        @Override
        public List<CombatTarget> scanTargets(int radius, java.util.Set<UUID> allowlist) {
            List<CombatTarget> targets = new ArrayList<>();
            if (mobAlive) {
                targets.add(targetOf());
            }
            if (secondaryCreeper) {
                targets.add(secondaryCreeperOf());
            }
            return targets;
        }

        @Override
        public CombatTarget combatTargetById(int entityId, double maxDistance) {
            if (targetLookupMissing) {
                return null;
            }
            if (entityId == 2 && secondaryCreeper) {
                return secondaryCreeperOf();
            }
            if (entityId != 1 || !mobAlive) {
                return null;
            }
            CombatTarget fresh = targetOf();
            if (targetLookupDistance != null || targetLookupType != null) {
                fresh = guardCopy(
                        fresh,
                        targetLookupDistance == null ? fresh.distance() : targetLookupDistance,
                        targetLookupType == null ? fresh.type() : targetLookupType);
            }
            return fresh;
        }

        @Override
        public CombatTarget playerTarget(UUID uuid) {
            return mobPlayer && mobUuid.equals(uuid) ? targetOf() : null;
        }

        @Override
        public CombatTarget playerTargetByName(String name) {
            return null;
        }

        @Override
        public InventorySnapshot inventory() {
            return inventory;
        }

        @Override
        public void selectHotbar(int slot) {
            selectHotbarCalls++;
            selectedSlot = slot;
            InventorySlot selected = inventory.slot(slot);
            mainHandItem = selected == null || selected.isEmpty()
                    ? "minecraft:air"
                    : selected.id();
        }

        @Override
        public void clickMenuSlot(int menuSlot) {}

        @Override
        public boolean offhandShield() {
            return offhandShield;
        }

        @Override
        public boolean usingShield() {
            return shieldUseKeyHeld;
        }

        @Override
        public void applyInput(float forward, float left, boolean jump, boolean sprint) {
            inputForward = forward;
            inputLeft = left;
            inputJump = jump;
            inputSprint = sprint;
            double magnitude = Math.hypot(forward, left);
            if (magnitude <= 1.0E-9) {
                return;
            }
            double nf = forward / magnitude;
            double nl = left / magnitude;
            boolean sprinting = sprint && nf > 0.0;
            double speed = sprinting ? 0.28 : 0.216;
            double radians = Math.toRadians(yaw);
            double sin = Math.sin(radians);
            double cos = Math.cos(radians);
            x += (nl * cos - nf * sin) * speed;
            z += (nf * cos + nl * sin) * speed;
        }

        @Override
        public void lookToward(double relativeX, double relativeY, double relativeZ) {
            lookCalls++;
            eventLog.add(tick + ":look");
            yaw = (float) PlayerAim.wrapDegrees(PlayerAim.yawTo(
                    0.0, 0.0, 0.0, relativeX, relativeY, relativeZ));
        }

        @Override
        public void attack(CombatTarget target) {
            attacks++;
            attackTicks.add(tick);
            eventLog.add(tick + ":attack");
        }

        @Override
        public void useItem(Hand hand) {
            if (hand == Hand.OFF_HAND) {
                offhandUses++;
                shieldUseKeyHeld = true;
                shieldRaiseTicks.add(tick);
                eventLog.add(tick + ":shield_use");
            } else {
                mainHandUsing = true;
                eventLog.add(tick + ":item_use");
            }
        }

        @Override
        public void releaseUsingItem() {
            if (shieldUseKeyHeld) {
                shieldReleaseTicks.add(tick);
                eventLog.add(tick + ":shield_release");
            }
            shieldUseKeyHeld = false;
            mainHandUsing = false;
        }

        @Override
        public double projectileImpactTicks() {
            return projectileImpactTicks;
        }

        @Override
        public String cancellationReason() {
            return null;
        }

        @Override
        public String worldId() {
            return "test:flat";
        }

        @Override
        public boolean hazardAhead() {
            return hazard;
        }

        @Override
        public boolean hazardBehind() {
            return hazardBehind;
        }

        @Override
        public boolean stepUpAhead() {
            stepUpProbes++;
            return stepUp;
        }
    }

    /** Client-thread nav body: flat world, optional wall, bounded snapshots. */
    private static final class HarnessNavBody implements NavBody {
        private final Harness harness;
        private int captures;
        private int lastCaptureDistance;
        private int wallZ = Integer.MIN_VALUE;
        private int wallMinX = -4;
        private int wallMaxX = 0;

        HarnessNavBody(Harness harness) {
            this.harness = harness;
        }

        @Override
        public void executeOnClientThread(Runnable task) {
            task.run();
        }

        @Override
        public NavSnapshot captureSnapshot(int maxDistance) {
            return captureCombatSnapshot(maxDistance);
        }

        @Override
        public NavSnapshot captureCombatSnapshot(int maxDistance) {
            captures++;
            lastCaptureDistance = maxDistance;
            int cx = (int) Math.floor(harness.x);
            int cy = (int) Math.floor(harness.y);
            int cz = (int) Math.floor(harness.z);
            int radius = Math.max(4, maxDistance);
            int minY = cy - 3;
            int sizeY = 8;
            NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(
                    cx - radius, minY, cz - radius, radius * 2 + 1, sizeY, radius * 2 + 1);
            for (int yy = minY; yy < minY + sizeY; yy++) {
                for (int zz = cz - radius; zz <= cz + radius; zz++) {
                    for (int xx = cx - radius; xx <= cx + radius; xx++) {
                        builder.set(
                                xx,
                                yy,
                                zz,
                                yy < cy ? NavBlockKind.SOLID : NavBlockKind.PASSABLE,
                                yy == cy - 1 ? "minecraft:stone" : null);
                    }
                }
            }
            if (wallZ != Integer.MIN_VALUE) {
                for (int xx = wallMinX; xx <= wallMaxX; xx++) {
                    builder.set(xx, cy, wallZ, NavBlockKind.SOLID, "minecraft:stone");
                    builder.set(xx, cy + 1, wallZ, NavBlockKind.SOLID, "minecraft:stone");
                }
            }
            return new NavSnapshot(
                    builder.build(),
                    new NavPlayerState(harness.x, harness.y, harness.z, harness.yaw, 0.0F,
                            true, cx, cy, cz));
        }

        @Override
        public NavPlayerState playerState() {
            return new NavPlayerState(
                    harness.x, harness.y, harness.z, harness.yaw, 0.0F, true,
                    (int) Math.floor(harness.x),
                    (int) Math.floor(harness.y),
                    (int) Math.floor(harness.z));
        }

        @Override
        public String cancellationReason() {
            return null;
        }

        @Override
        public NavPlayer navPlayer() {
            return new ClientNavPlayer(
                    harness.x, harness.y, harness.z, true, false, false, false, false, false);
        }

        @Override
        public void applyInput(float forward, float left, boolean jumping) {}

        @Override
        public void lookToward(double x, double y, double z) {}

        @Override
        public void clearInput() {}

        @Override
        public boolean targetPresent(TreeTarget target) {
            return false;
        }
    }

    private static final class ManualExecutor implements Executor {
        private final Deque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable command) {
            tasks.add(command);
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                tasks.removeFirst().run();
            }
        }
    }
}
