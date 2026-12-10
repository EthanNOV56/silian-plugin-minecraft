package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class CombatControllerTest {
    private static final UUID OPPONENT =
            UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID THIRD_PARTY =
            UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
    private static final String ZOMBIE = "minecraft:zombie";

    @Test
    void startTickAndFightToDone() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        CombatController controller = controller(body);

        CombatStatus started = controller.start(pve(false), enabled());
        assertEquals(CombatStatus.STARTING, started.state());
        assertEquals("pve", started.mode());
        assertEquals(20.0, started.health(), 1.0E-6);
        assertNull(started.weapon());
        assertTrue(controller.isActive());

        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals("minecraft:iron_sword", controller.status().weapon());

        controller.onClientTick();
        assertTrue(body.attacks >= 1);
        assertTrue(body.sprintAtAttack);
        assertEquals(ZOMBIE, controller.status().targetType());
        assertEquals(1, controller.status().targets());

        body.targets = List.of();
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals("no_targets", done.stopReason());
        assertNull(done.error());
        assertFalse(controller.isActive());
        assertEquals(0, done.targets());
        assertEquals(0, body.lastForward, 1.0E-6);
    }

    @Test
    void lowHealthRetreatsAndFinishesWithLowHealth() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 5.0F;
        body.targets = List.of(zombie(1, 9.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.RETREATING, controller.status().state());
        assertEquals(CombatPlan.Action.RETREAT, controller.pvePlan().action());
        assertTrue(controller.pvePlan().reason().contains("low_health"));

        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals("low_health", done.stopReason());
        assertFalse(controller.isActive());
    }

    @Test
    void retreatBlockedIsTerminal() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 4.0F;
        body.targets = List.of(zombie(1, 7.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.RETREATING, controller.status().state());
        for (int tick = 0; tick < CombatController.RETREAT_STUCK_TICKS + 1; tick++) {
            controller.onClientTick();
            if (!controller.isActive()) {
                break;
            }
        }
        assertEquals(CombatStatus.DONE, controller.status().state());
        assertEquals("retreat_blocked", controller.status().stopReason());
    }

    @Test
    void noTargetsFinishesImmediatelyOnceFighting() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of();
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.DONE, controller.status().state());
        assertEquals("no_targets", controller.status().stopReason());
    }


    @Test
    void durationFinishesTheSession() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        AtomicLong clock = new AtomicLong();
        CombatController controller = new CombatController(body, clock::get);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        clock.set(30_001);
        controller.onClientTick();
        assertEquals(CombatStatus.DONE, controller.status().state());
        assertEquals("duration", controller.status().stopReason());
    }

    @Test
    void stopCancelsTheSessionAndClearsInput() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();

        CombatStatus stopped = controller.stop();
        assertEquals(CombatStatus.CANCELLED, stopped.state());
        assertEquals("owner_stop", stopped.stopReason());
        assertNull(stopped.error());
        assertFalse(controller.isActive());
        assertFalse(body.usingItem, "stop must not invent an unowned release");
        assertEquals(0.0F, body.lastForward, 1.0E-6);
        assertFalse(body.lastSprint);
    }

    @Test
    void deathFailsWithPlayerDead() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        body.dead = true;
        body.health = 0.0F;
        controller.onClientTick();
        CombatStatus failed = controller.status();
        assertEquals(CombatStatus.FAILED, failed.state());
        assertEquals("player_dead", failed.error());
        assertEquals("player_dead", failed.stopReason());
        assertEquals(20.0, failed.damageTaken(), 1.0E-6);
        assertFalse(controller.isActive());
    }

    @Test
    void screenOpenCancelsBeforeTheFirstFightTick() throws Exception {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        body.cancellation = "screen_open";
        controller.onClientTick();
        assertEquals(CombatStatus.CANCELLED, controller.status().state());
        assertEquals("screen_open", controller.status().stopReason());
        assertFalse(controller.isActive());
    }

    @Test
    void ownerInputAndDifficultyFlagsMapToContractReasons() throws Exception {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        body.cancellation = "owner_input";
        controller.onClientTick();
        assertEquals(CombatStatus.CANCELLED, controller.status().state());
        assertEquals("owner_input", controller.status().stopReason());

        FakeBody legacy = new FakeBody();
        CombatController legacyController = controller(legacy);
        legacyController.start(pve(false), enabled());
        legacy.cancellation = "auto_jump_enabled";
        legacyController.onClientTick();
        assertEquals(CombatStatus.CANCELLED, legacyController.status().state());
        assertEquals("owner_input", legacyController.status().stopReason());
    }

    @Test
    void busyStartIsRejectedWithoutTouchingTheRunningSession() throws Exception {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        ClientException busy = assertThrows(
                ClientException.class, () -> controller.start(pve(false), enabled()));
        assertEquals(409, busy.httpStatus());
        assertEquals("attack_busy", busy.code());
        assertEquals(CombatStatus.STARTING, controller.status().state());
        assertTrue(controller.isActive());
    }

    @Test
    void disabledConfigIs403AndLeavesFailedStatus() throws Exception {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class, () -> controller.start(pve(false), disabled()));
        assertEquals(403, exception.httpStatus());
        assertEquals("combat_disabled", exception.code());
        assertEquals(CombatStatus.FAILED, controller.status().state());
        assertEquals("combat_disabled", controller.status().error());
        assertFalse(controller.isActive());
    }

    @Test
    void duelStartRecordsRevengeAndAKillClearsIt() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(playerTarget(1, OPPONENT, 2.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        assertEquals(OPPONENT, controller.revengeTargetUuid());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(deadPlayer(1, OPPONENT, 2.0));
        controller.onClientTick();
        controller.onClientTick();
        assertNull(controller.revengeTargetUuid());
        assertEquals(CombatStatus.DONE, controller.status().state());
    }

    @Test
    void safeToEatIsFalseCloseToALiveTargetAndTrueAfterLoss() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        assertTrue(controller.safeToEat());
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.safeToEat());

        body.targets = List.of();
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.isActive());
        assertTrue(controller.safeToEat());
    }

    @Test
    void safeToEatAllowsFarHostilesButRejectsThreats() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 20.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertTrue(controller.safeToEat(), "a 20-block-only hostile is safe to eat near");

        body.targets = List.of(zombie(1, 6.0));
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.safeToEat(), "a 6-block hostile is too close");

        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 12.0, 20));
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.safeToEat(), "a drawn bow at 12 is an attack window");

        body.targets = List.of(zombie(1, 20.0));
        body.projectileImpactTicks = 4.0;
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.safeToEat(), "incoming projectile blocks eating");
        body.projectileImpactTicks = -1.0;

        body.targets = List.of(zombie(1, 20.0), creeper(2, 3.0));
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.safeToEat(), "near creeper blocks eating");
    }

    @Test
    void safeToEatAllowsRetreatingWithOnlyABlockedOrDistantHostile() throws Exception {
        FakeBody blocked = new FakeBody();
        blocked.health = 5.0F;
        blocked.targets = List.of(zombieWithoutLos(1, 7.5));
        CombatController blockedController = controller(blocked);
        blockedController.start(pve(false), enabled());
        blockedController.onClientTick();
        blockedController.onClientTick();
        assertEquals(CombatStatus.RETREATING, blockedController.status().state());
        assertTrue(
                blockedController.safeToEat(),
                "LOS-blocked nearby hostile is explicitly out of reach");

        FakeBody close = new FakeBody();
        close.health = 5.0F;
        close.targets = List.of(zombie(1, 7.0));
        CombatController closeController = controller(close);
        closeController.start(pve(false), enabled());
        closeController.onClientTick();
        closeController.onClientTick();
        assertEquals(CombatStatus.RETREATING, closeController.status().state());
        assertFalse(closeController.safeToEat(), "a 7-block zombie with LOS is not safe");
    }

    @Test
    void safeEatingStaysActiveUntilAThreatEntersAndThenRestoresSword() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.health = 20.0F;
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:wooden_sword", 1),
                        CombatFixtures.foodSlot(1, "minecraft:rotten_flesh", 4, 0.8F)),
                List.of(),
                List.of());
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 20.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_SWORD), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(controller.safeToEat());

        EatController eat = new EatController(body, () -> 0L);
        assertEquals(ItemUseStatus.STARTED, eat.start(null, null).state());
        assertEquals(1, body.selectedSlot);
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(eat.isActive(), "a safe far hostile must not cancel the eat by weapon reconcile");

        body.targets = List.of(zombie(1, 3.0));
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.safeToEat(), "threat entered the eating window");
        eat.cancel("interrupted");
        assertFalse(eat.isActive());
        assertFalse(body.usingItem);
        assertTrue(body.releases >= 1);
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:wooden_sword", body.mainHandItem);
        assertTrue(
                body.lastAttackItem == null || "minecraft:wooden_sword".equals(body.lastAttackItem),
                "food must never be the attack item");
    }

    @Test
    void aTemporaryDuelPreservesThePersistentRevengeTarget() throws Exception {
        UUID temporary = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        controller.restoreRevenge(OPPONENT);
        body.targets = List.of(playerTarget(1, temporary, 2.0, false, false));
        controller.start(
                CombatSpec.duel(temporary, 30_000, 16, "auto", false),
                new CombatConfig(true, List.of(temporary)));
        assertEquals(OPPONENT, controller.revengeTargetUuid());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(deadPlayer(1, temporary, 2.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(OPPONENT, controller.revengeTargetUuid());
        assertEquals(CombatStatus.DONE, controller.status().state());

        body.targets = List.of(playerTarget(2, OPPONENT, 2.0, false, false));
        controller.start(duel(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(deadPlayer(2, OPPONENT, 2.0));
        controller.onClientTick();
        controller.onClientTick();
        assertNull(controller.revengeTargetUuid());
    }

    @Test
    void aTemporaryOpponentLostAlsoPreservesThePersistentTarget() throws Exception {
        UUID temporary = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        FakeBody body = new FakeBody();
        body.targets = List.of(playerTarget(1, temporary, 2.0, false, false));
        CombatController controller = controller(body);
        controller.restoreRevenge(OPPONENT);
        controller.start(
                CombatSpec.duel(temporary, 30_000, 16, "auto", false),
                new CombatConfig(true, List.of(temporary)));
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of();
        for (int tick = 0; tick <= CombatController.DUEL_TARGET_LOST_GRACE_TICKS + 2; tick++) {
            controller.onClientTick();
            if (!controller.isActive()) {
                break;
            }
        }
        assertEquals("opponent_lost", controller.status().stopReason());
        assertEquals(OPPONENT, controller.revengeTargetUuid());
    }

    @Test
    void opponentLostAndDeathKeepRevengeUntilKill() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(playerTarget(1, OPPONENT, 2.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of();
        for (int tick = 0; tick <= CombatController.DUEL_TARGET_LOST_GRACE_TICKS + 2; tick++) {
            controller.onClientTick();
            if (!controller.isActive()) {
                break;
            }
        }
        assertEquals("opponent_lost", controller.status().stopReason());
        assertEquals(OPPONENT, controller.revengeTargetUuid());

        controller.cancelIfActive("disconnected");
        assertEquals(OPPONENT, controller.revengeTargetUuid());
        controller.onClone();
        assertEquals(OPPONENT, controller.revengeTargetUuid());
    }

    @Test
    void duelOpponentMustBeOnTheAllowlist() throws Exception {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class,
                () -> controller.start(duel(false), new CombatConfig(true, List.of())));
        assertEquals(403, exception.httpStatus());
        assertEquals("duel_not_allowed", exception.code());
        assertEquals(CombatStatus.FAILED, controller.status().state());
    }

    @Test
    void duelByNameRejectsTheLocalPlayersNameCaseInsensitively() throws Exception {
        FakeBody body = new FakeBody();
        body.playerName = "Steve";
        body.opponentTarget = playerTarget(1, OPPONENT, 2.0, false, false);
        body.opponentName = "Steve";
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class,
                () -> controller.start(
                        CombatSpec.duelByName("sTeVe", 30_000, 16, "auto", true, false),
                        new CombatConfig(true, List.of(OPPONENT))));
        assertEquals(400, exception.httpStatus());
        assertEquals("invalid_opponent", exception.code());
    }

    @Test
    void ownerAuthorizationCannotDuelTheOwnerByName() throws Exception {
        FakeBody body = new FakeBody();
        body.playerName = "Steve";
        body.opponentName = "sTeVe";
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class,
                () -> controller.start(
                        CombatSpec.duelByName("sTeVe", 30_000, 16, "auto", true, true),
                        new CombatConfig(true, List.of())));
        assertEquals(400, exception.httpStatus());
        assertEquals("invalid_opponent", exception.code());
    }

    @Test
    void duelByNameResolvesTheLivePlayerAndUsesTheAllowlist() throws Exception {
        FakeBody body = new FakeBody();
        body.opponentTarget = playerTarget(1, OPPONENT, 2.0, false, false);
        body.opponentName = "Opponent";
        body.targets = List.of(body.opponentTarget);
        CombatController controller = controller(body);
        CombatStatus status = controller.start(
                CombatSpec.duelByName("Opponent", 30_000, 16, "auto", true, false),
                new CombatConfig(true, List.of(OPPONENT)));
        assertEquals(CombatStatus.STARTING, status.state());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:player", controller.status().targetType());
    }

    @Test
    void aNameDuelOutsideTheAllowlistIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.opponentTarget = playerTarget(1, OPPONENT, 2.0, false, false);
        body.opponentName = "Opponent";
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class,
                () -> controller.start(
                        CombatSpec.duelByName("Opponent", 30_000, 16, "auto", true, false),
                        new CombatConfig(true, List.of())));
        assertEquals(403, exception.httpStatus());
        assertEquals("duel_not_allowed", exception.code());
    }

    @Test
    void ownerAuthorizationBypassesTheNameAllowlistButStillValidatesTheTarget() throws Exception {
        FakeBody body = new FakeBody();
        body.opponentTarget = playerTarget(1, OPPONENT, 2.0, false, false);
        body.opponentName = "Opponent";
        body.targets = List.of(body.opponentTarget);
        CombatController controller = controller(body);
        controller.start(
                CombatSpec.duelByName("Opponent", 30_000, 16, "auto", true, true),
                new CombatConfig(true, List.of()));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:player", controller.status().targetType());

        FakeBody missing = new FakeBody();
        missing.opponentName = "Offline";
        CombatController missingController = controller(missing);
        ClientException offline = assertThrows(
                ClientException.class,
                () -> missingController.start(
                        CombatSpec.duelByName("Offline", 30_000, 16, "auto", true, true),
                        new CombatConfig(true, List.of())));
        assertEquals("invalid_opponent", offline.code());

        FakeBody self = new FakeBody();
        self.opponentTarget = playerTarget(
                1, CombatFixtures.PLAYER_UUID, 2.0, false, false);
        self.opponentName = "Self";
        CombatController selfController = controller(self);
        ClientException selfError = assertThrows(
                ClientException.class,
                () -> selfController.start(
                        CombatSpec.duelByName("Self", 30_000, 16, "auto", true, true),
                        new CombatConfig(true, List.of())));
        assertEquals("invalid_opponent", selfError.code());
    }

    @Test
    void ownerAuthorizationBypassesTheUuidAllowlist() throws Exception {
        FakeBody body = new FakeBody();
        body.opponentTarget = playerTarget(1, OPPONENT, 2.0, false, false);
        body.targets = List.of(body.opponentTarget);
        CombatController controller = controller(body);
        controller.start(
                new CombatSpec(
                        "duel",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        OPPONENT,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        true),
                new CombatConfig(true, List.of()));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:player", controller.status().targetType());
    }

    @Test
    void duelSelfTargetIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class,
                () -> controller.start(
                        new CombatSpec("duel", 30_000, 16, null, "auto", false, CombatFixtures.PLAYER_UUID),
                        new CombatConfig(true, List.of(CombatFixtures.PLAYER_UUID))));
        assertEquals(400, exception.httpStatus());
        assertEquals("invalid_opponent", exception.code());
    }

    @Test
    void duelMissingOpponentIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.opponentTarget = null;
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class, () -> controller.start(duel(false), enabled()));
        assertEquals(400, exception.httpStatus());
        assertEquals("invalid_opponent", exception.code());
    }

    @Test
    void duelCreativeOpponentIsRejectedAsNotAttackable() throws Exception {
        FakeBody body = new FakeBody();
        body.opponentTarget = playerTarget(1, OPPONENT, 2.0, true, false);
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class, () -> controller.start(duel(false), enabled()));
        assertEquals(400, exception.httpStatus());
        assertEquals("opponent_not_attackable", exception.code());
        assertEquals(CombatStatus.FAILED, controller.status().state());
        assertEquals("opponent_not_attackable", controller.status().error());
        assertFalse(controller.isActive());
    }

    @Test
    void duelSpectatorOpponentIsRejectedAsNotAttackable() throws Exception {
        FakeBody body = new FakeBody();
        body.opponentTarget = playerTarget(1, OPPONENT, 2.0, false, true);
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class, () -> controller.start(duel(false), enabled()));
        assertEquals(400, exception.httpStatus());
        assertEquals("opponent_not_attackable", exception.code());
        assertEquals(CombatStatus.FAILED, controller.status().state());
        assertEquals("opponent_not_attackable", controller.status().error());
        assertFalse(controller.isActive());
    }

    @Test
    void spectatorStyleCancellationUsesWorldChanged() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        // MinecraftCombatBody maps a mid-session spectator gamemode change to
        // world_changed because the frozen stop_reason set has no spectator
        // entry; the controller must cancel instead of continuing to fight.
        body.cancellation = "world_changed";
        controller.onClientTick();
        assertEquals(CombatStatus.CANCELLED, controller.status().state());
        assertEquals("world_changed", controller.status().stopReason());
        assertFalse(controller.isActive());
    }

    @Test
    void duelOpponentDeathFinishesWithKill() throws Exception {
        FakeBody body = duelBody();
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks >= 1);

        body.targets = List.of(deadPlayer(1, OPPONENT, 2.0));
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals("opponent_dead", done.stopReason());
        assertEquals(1, done.kills());
    }

    @Test
    void duelOpponentLossFinishesWithLost() throws Exception {
        FakeBody body = duelBody();
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of();
        body.opponentTarget = null;
        for (int tick = 0; tick <= CombatController.DUEL_TARGET_LOST_GRACE_TICKS + 2; tick++) {
            controller.onClientTick();
            if (!controller.isActive()) {
                break;
            }
        }
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals("opponent_lost", done.stopReason());
        assertEquals(0, done.kills());
    }

    @Test
    void duelOpponentRelogWithinGraceKeepsTheFight() throws Exception {
        FakeBody body = duelBody();
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(controller.isActive());

        body.targets = List.of();
        body.opponentTarget = null;
        for (int tick = 0; tick < 20; tick++) {
            controller.onClientTick();
        }
        assertTrue(controller.isActive(),
                "a brief relog/re-track gap must not finish the duel");

        body.opponentTarget = CombatFixtures.playerTarget(1, OPPONENT, 2.0);
        body.targets = List.of(body.opponentTarget);
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(controller.isActive());
        assertEquals("minecraft:player", controller.status().targetType());
    }

    @Test
    void shieldPlanFailureContinuesShieldless() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:torch");
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertFalse(controller.status().shieldReady());
        assertEquals(List.of(), body.clicks);
        controller.onClientTick();
        assertTrue(body.attacks >= 1);
    }

    @Test
    void shieldEquipUsesTwoClicksTwoTicksApart() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:shield"));
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        assertEquals(CombatStatus.STARTING, controller.status().state());
        assertEquals(List.of(40), body.clicks);

        controller.onClientTick();
        assertEquals(CombatStatus.STARTING, controller.status().state());
        assertEquals(List.of(40), body.clicks);

        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertTrue(controller.status().shieldReady());
        assertEquals(List.of(40, 45), body.clicks);
    }

    @Test
    void shieldClickFailureContinuesShieldless() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:shield"));
        body.failClick = true;
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertFalse(controller.status().shieldReady());
        assertTrue(controller.isActive());
    }

    @Test
    void failedSecondShieldClickReturnsTheShieldToItsSourceSlot() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:shield"));
        body.failClickAttempt = 2;
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        assertEquals(List.of(40), body.clicks);
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertFalse(controller.status().shieldReady());
        assertEquals(List.of(40, 40), body.clicks);
    }

    @Test
    void occupiedOffhandSwapUsesThreeClicksAndRestoresTheOldItem() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:shield"), "minecraft:torch");
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        assertEquals(CombatStatus.STARTING, controller.status().state());
        assertEquals(List.of(40), body.clicks);
        controller.onClientTick();
        assertEquals(List.of(40), body.clicks);
        controller.onClientTick();
        assertEquals(List.of(40, 45), body.clicks);
        controller.onClientTick();
        assertEquals(List.of(40, 45), body.clicks);
        controller.onClientTick();

        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals(List.of(40, 45, 40), body.clicks);
        assertTrue(controller.status().shieldReady());
        assertEquals("minecraft:shield", body.offhandItem);
        assertNull(body.cursorItem);
        assertEquals("minecraft:torch", body.inventoryItems.get(4));
    }

    @Test
    void shieldReadyRequiresAnEmptyCursor() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:shield"));
        body.cursorEmptyOverride = false;
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertFalse(controller.status().shieldReady());
        // The offhand really holds the shield; only the cursor fact makes the
        // controller report not-ready, so it never lies about the equip.
        assertEquals("minecraft:shield", body.offhandItem);
    }

    @Test
    void failedThirdShieldClickReturnsTheOldOffhandItem() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:shield"), "minecraft:torch");
        body.failClickAttempt = 3;
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertFalse(controller.status().shieldReady());
        assertEquals(List.of(40, 45, 40), body.clicks);
        assertEquals("minecraft:shield", body.offhandItem);
        assertNull(body.cursorItem);
        assertEquals("minecraft:torch", body.inventoryItems.get(4));
    }

    @Test
    void projectileImpactInsideTheParryWindowRaisesTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        assertEquals(0, body.useItems);

        body.projectileImpactTicks = 5.5;
        controller.onClientTick();
        assertTrue(body.useItems >= 1);
    }

    @Test
    void earlyRangedDrawDoesNotRaiseTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 15.0, 13));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.useItems, "the first 13 draw ticks must not pre-raise");
    }

    @Test
    void lateRangedDrawRaisesTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 15.0, 14));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        assertEquals(0, body.useItems);
        controller.onClientTick();
        assertTrue(body.useItems >= 1, "the final draw ticks must pre-raise");
    }

    @Test
    void lateRangedDrawBeyondTwentyFourBlocksDoesNotRaiseTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 25.0, 20));
        CombatController controller = controller(body);
        CombatSpec longRange =
                new CombatSpec("pve", 30_000, 64, 6.0, "auto", true, null);
        controller.start(longRange, enabled());
        controller.onClientTick();
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.useItems);
    }

    @Test
    void rangedDrawEndOpensAThirtyEightTickSafeWindow() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 5));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick(); // starting -> fighting
        controller.onClientTick(); // scan: the target is drawing
        assertEquals(0, controller.status().stats().safeWindowTicks());

        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0));
        controller.onClientTick(); // no scan: previous target snapshot is drawing
        controller.onClientTick(); // scan: drawing -> not drawing, window opens
        assertEquals(0, controller.status().stats().safeWindowTicks());

        for (int tick = 5; tick <= 4 + CombatController.RANGED_SAFE_TICKS; tick++) {
            controller.onClientTick();
            assertEquals(
                    tick - 4,
                    controller.status().stats().safeWindowTicks(),
                    "safe window tick " + tick);
            if (tick == 5) {
                assertEquals(1.0F, body.lastForward, 1.0E-6);
                assertTrue(body.lastSprint, "the safe window must sprint the approach");
                assertTrue(
                        controller.pveFacts().rangedSafeWindow(),
                        "the controller must expose the 38-tick window in the PvE facts");
            }
        }
        assertEquals(
                CombatController.RANGED_SAFE_TICKS,
                controller.status().stats().safeWindowTicks());
        controller.onClientTick(); // the tick after rangedSafeUntilTick
        assertEquals(
                CombatController.RANGED_SAFE_TICKS,
                controller.status().stats().safeWindowTicks(),
                "the window must end after exactly RANGED_SAFE_TICKS");
        assertFalse(
                controller.pveFacts().rangedSafeWindow(),
                "the fact must expire with the 38-tick window");
        assertTrue(controller.isActive());
    }

    @Test
    void switchingTargetsResetsTheRangedSafeWindow() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 5));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0));
        controller.onClientTick();
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, controller.status().stats().safeWindowTicks());

        body.targets = List.of(zombie(2, 10.0));
        controller.onClientTick(); // counts the tick, then the scan switches target
        assertEquals(2, controller.status().stats().safeWindowTicks());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals(
                2,
                controller.status().stats().safeWindowTicks(),
                "a target switch must clear the window instead of inheriting it");
        assertTrue(controller.isActive());
    }

    @Test
    void threatSeamBuildsProjectileThreatFromImpactTicks() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 10.0));
        body.projectileImpactTicks = 3.5;
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        CombatThreat threat = threatOfKind(
                controller.lastThreats(), CombatThreat.Kind.PROJECTILE);
        assertEquals(4, threat.ticksUntilImpact());
        assertTrue(threat.frontal());
        assertTrue(threat.lethal());
        assertEquals(ZOMBIE, threat.sourceType());
    }

    @Test
    void threatSeamBuildsMeleeThreatFromSwing() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 8.0F;
        body.targets = List.of(swingingZombie(1, 3.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        CombatThreat threat = threatOfKind(
                controller.lastThreats(), CombatThreat.Kind.MELEE);
        assertEquals(-1, threat.ticksUntilImpact());
        assertTrue(threat.frontal());
        assertFalse(threat.lethal());
    }

    @Test
    void threatSeamBuildsLateDrawThreat() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 15.0, 14));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        CombatThreat threat = threatOfKind(
                controller.lastThreats(), CombatThreat.Kind.RANGED_DRAW);
        assertEquals(6, threat.ticksUntilImpact());
        assertTrue(threat.frontal());
        assertFalse(threat.lethal());
        assertEquals("minecraft:skeleton", threat.sourceType());
    }

    @Test
    void threatSeamBuildsRangedWeaponThreat() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        CombatThreat threat = threatOfKind(
                controller.lastThreats(), CombatThreat.Kind.RANGED_WEAPON);
        assertEquals(-1, threat.ticksUntilImpact());
        assertTrue(threat.frontal());
    }

    @Test
    void threatSeamBuildsExplosionThreatFromCreeperParry() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, 0.89F, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        CombatThreat threat = threatOfKind(
                controller.lastThreats(), CombatThreat.Kind.EXPLOSION);
        assertEquals(5, threat.ticksUntilImpact());
        assertTrue(threat.lethal());
        assertEquals("minecraft:creeper", threat.sourceType());
        assertEquals(
                CombatIntent.Kind.KITE,
                controller.lastIntents().get(0).kind());
    }

    @Test
    void threatSeamClearsWhenTheTargetIsLost() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 10.0));
        body.projectileImpactTicks = 3.5;
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.lastThreats().isEmpty());
        body.targets = List.of();
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(controller.lastThreats().isEmpty());
        assertTrue(controller.lastIntents().isEmpty());
    }



    @Test
    void aSecondaryThreatOnTheRightMakesThePlayerStrafeLeft() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombieAt(1, 0.0, 3.0), zombieAt(2, -2.0, 3.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.lastLeft > 0.0F, "right other -> left strafe");
    }

    @Test
    void twoCloseTargetsForceABackOff() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombieAt(1, 0.0, 3.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(zombieAt(1, 0.0, 3.0), zombieAt(2, 0.5, 2.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(-1.0F, body.lastForward, 1.0E-6);
    }

    private static CombatStatus creeperExplosionAt(
            double distance, boolean powered, boolean blocking) throws Exception {
        return creeperExplosionAt(distance, powered, blocking, false, false);
    }

    private static CombatStatus creeperExplosionAt(
            double distance,
            boolean powered,
            boolean blocking,
            boolean damaged,
            boolean sourceOnly)
            throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.creeperTarget(1, distance, 0.70F, powered));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        body.blocking = blocking;
        if (damaged) {
            body.health = 8.0F;
        }
        if (damaged || sourceOnly) {
            body.lastDamageWasExplosion = true;
        }
        body.targets = List.of(CombatFixtures.creeperTarget(
                1, distance, false, 0.0F, 0.70F, powered));
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        return controller.status();
    }

    private static CombatStatus secondaryCreeperExplosionAt(
            double distance, boolean powered, boolean blocking) throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                zombie(1, 10.0),
                CombatFixtures.creeperTarget(2, distance, 0.70F, powered));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.blocking = blocking;
        body.targets = List.of(zombie(1, 10.0));
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        return controller.status();
    }

    private static CombatThreat threatOfKind(
            List<CombatThreat> threats, CombatThreat.Kind kind) {
        return threats.stream()
                .filter(threat -> threat.kind() == kind)
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing threat: " + kind));
    }

    @Test
    void safeWindowAllowsFollowUpAttacksAfterOurOwnHit() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 5));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick(); // starting -> fighting
        controller.onClientTick(); // scan: the target is drawing, not late yet

        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 2.0));
        controller.onClientTick(); // no scan
        controller.onClientTick(); // scan: draw ends and the first hit lands
        assertEquals(1, controller.status().stats().attacks());

        for (int tick = 0; tick < PveCombatPolicy.ATTACK_IFRAME_TICKS + 1; tick++) {
            controller.onClientTick(); // wait out the per-target i-frame
        }
        assertEquals(
                2,
                controller.status().stats().attacks(),
                "the safe window must allow the follow-up once the i-frame passes");
        assertEquals(0, body.useItems, "the own-hit melee shield trigger is suppressed");
        assertTrue(controller.isActive());
    }


    @Test
    void postHitShieldOnlyRunsWhenDuelBlockHitIsEnabled() throws Exception {
        for (boolean blockHit : new boolean[] {false, true}) {
            FakeBody body = new FakeBody();
            body.inventory = CombatFixtures.inventory(
                    0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
            body.targets = List.of(CombatFixtures.playerTarget(1, OPPONENT, 2.0));
            CombatController controller = new CombatController(body, () -> 0L);
            controller.start(duel(true), duelBlockHitConfig(blockHit));
            int guard = 0;
            while (body.attacks == 0 && guard++ < 10) {
                controller.onClientTick();
            }
            assertTrue(body.attacks > 0, "the baseline sword hit must land, blockHit=" + blockHit);

            // Drop the charge so the only remaining shield trigger is the
            // post-hit fact itself.
            body.attackStrength = 0.0F;
            for (int tick = 0; tick < 3; tick++) {
                controller.onClientTick();
            }
            if (blockHit) {
                assertTrue(
                        body.useItems >= 1,
                        "duel_block_hit=true must hold the shield after our own hit");
                assertEquals("POST_HIT_SHIELD", controller.attackGate(),
                        "the post-hit shield must be visible as its own deny token");
                assertEquals("POST_HIT_SHIELD", controller.denyReason());
            } else {
                assertEquals(
                        0,
                        body.useItems,
                        "the default duel_block_hit=false must never raise a post-hit shield");
            }
        }
    }

    @Test
    void axeSwingsWhileOurShieldIsUpInsteadOfBeingBlockedByIt() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"),
                "minecraft:shield");
        body.blocking = true;
        body.targets = List.of(CombatFixtures.duelPlayerFacts(
                1, OPPONENT, 2.0, true, true, 0.0F, false, false, false, 0.0));
        CombatController controller = controller(body);
        controller.start(duel(true), enabled());

        int guard = 0;
        while (controller.status().stats().axeHits() == 0 && guard++ < 20) {
            body.blocking = true;
            controller.onClientTick();
        }
        assertTrue(body.releases >= 1,
                "the shield must yield before the axe swing");
        assertTrue(body.attacks > 0, "the axe must not be swallowed by the shield");
        assertEquals(1, controller.status().stats().axeHits());
        assertEquals("minecraft:iron_axe", body.lastAttackItem);
        assertEquals(1, body.selectedSlot);
    }

    @Test
    void rangedWeaponTargetWithoutProjectileDoesNotRaiseTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 16.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.useItems, "pure parry must not pre-raise on a held bow");
    }

    @Test
    void heldBowTargetAtMeleeRangeCanStillBeAttacked() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.blocking = true;
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 2.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks, "the raised shield must release before attacking");
        assertTrue(body.releases >= 1, "a held bow must not keep the shield up at melee range");

        body.blocking = false;
        controller.onClientTick();
        assertTrue(
                body.attacks >= 1,
                "the next tick must attack instead of re-raising the shield");
        assertEquals(0, body.useItems, "a held bow must not re-raise the shield");
    }

    @Test
    void projectileImpactOutsideTheParryWindowDoesNotRaiseTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(zombie(1, 10.0));
        body.projectileImpactTicks = 7.0;
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.useItems);
    }

    @Test
    void projectileWithoutATargetDoesNotRaiseTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.projectileImpactTicks = 5.5;
        body.targets = List.of();
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.DONE, controller.status().state());
        assertEquals("no_targets", controller.status().stopReason());
        assertEquals(0, body.useItems);
    }

    @Test
    void parryHoldsWhileTheProjectileCountdownIsInsideTheWindow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        body.projectileImpactTicks = 5.5;
        controller.onClientTick();
        assertTrue(body.useItems >= 1, "the parry window must raise the shield");
        body.projectileImpactTicks = 4.5;
        controller.onClientTick();
        assertEquals(0, body.releases, "the parry holds while the countdown is still live");
        body.projectileImpactTicks = -1.0;
        body.blocking = true;
        controller.onClientTick();
        assertEquals(1, body.releases, "the parry releases once the threat resolves");
    }

    @Test
    void aBlockedHitIsCountedAndTheParryReleases() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        body.projectileImpactTicks = 5.5;
        controller.onClientTick();
        body.projectileImpactTicks = -1.0;
        body.blocking = true;
        body.hurtTime = 10;
        controller.onClientTick();
        assertEquals(1, body.releases, "the parry releases once the projectile is gone");
        assertEquals(1, controller.status().stats().blockedHits());
    }

    @Test
    void parryReleasesAfterTheProjectileResolves() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        body.projectileImpactTicks = 5.5;
        controller.onClientTick();
        assertTrue(body.useItems >= 1);
        body.projectileImpactTicks = -1.0;
        body.blocking = true;
        controller.onClientTick();
        assertEquals(1, body.releases,
                "once no projectile is incoming the shield is released into the attack");
    }

    @Test
    void projectileParrySuppressesAttacksWhileTheShieldIsUp() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        body.projectileImpactTicks = 5.5;
        controller.onClientTick();
        assertTrue(body.useItems >= 1, "the parry must raise the shield");
        assertEquals(0, body.attacks, "a raised parry shield suppresses the attack");
        assertEquals(0, body.releases, "it holds while the projectile is inside the window");
    }

    @Test
    void noShieldDoesNotLatchOnProjectileWindow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(zombie(1, 2.0));
        body.projectileImpactTicks = 5.5;
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks >= 1, "without a shield the normal attack path must run");
        assertEquals(0, body.releases);
    }

    @Test
    void aMissedProjectileDoesNotRaiseTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(zombie(1, 10.0));
        body.projectileImpactTicks = -1.0;
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.useItems);
        assertEquals(0, body.releases);
    }

    @Test
    void shieldWarmupKeepsUseAliveAndEventuallyBlocks() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 8.0F;
        body.attackStrength = 0.2F;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(swingingZombie(1, 3.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, body.useItems, "raise must start the shield use exactly once");
        assertTrue(body.usingShield);
        assertTrue(controller.status().shieldReady());

        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
            assertEquals(1, body.useItems, "warmup must not restart useItem");
            assertEquals(0, controller.status().stats().shieldTicks());
        }

        body.blocking = true;
        controller.onClientTick();
        assertEquals(1, body.useItems, "the fifth warmup tick must not restart useItem");
        assertTrue(
                controller.status().stats().shieldTicks() > 0,
                "blocking after warmup must accumulate shield ticks");
    }

    @Test
    void shieldWarmupRestartsAfterRelease() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 8.0F;
        body.attackStrength = 0.2F;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(swingingZombie(1, 3.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, body.useItems);
        assertTrue(body.usingShield);

        // Stop the melee threat and block: the shield releases.
        body.blocking = true;
        body.targets = List.of(zombie(1, 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, body.releases);
        assertFalse(body.usingShield);

        // A new melee threat must restart the use animation.
        body.blocking = false;
        body.targets = List.of(swingingZombie(1, 3.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(2, body.useItems, "a re-raise after release must restart the warmup");
        assertTrue(body.usingShield);
    }

    @Test
    void nearbyPlayerPausesAttacksAndVeryNearPlayerStopsTheFight() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                zombie(1, 2.0),
                CombatFixtures.playerTarget(2, THIRD_PARTY, 5.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals(0, body.attacks);

        body.targets = List.of(
                zombie(1, 2.0),
                CombatFixtures.playerTarget(2, THIRD_PARTY, 2.9));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.DONE, controller.status().state());
        assertEquals("player_nearby", controller.status().stopReason());
        assertEquals(0, body.attacks);
    }

    @Test
    void retreatDoesNotBackIntoAHazardBehindThePlayer() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 4.0F;
        body.hazardBehind = true;
        body.targets = List.of(zombie(1, 7.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        // The retreat decision must never emit negative forward input when the
        // block behind the player is lava/fire/cactus/powder snow.
        controller.onClientTick();
        assertEquals(CombatStatus.RETREATING, controller.status().state());
        controller.onClientTick();
        assertEquals(CombatStatus.RETREATING, controller.status().state());
        assertEquals(0.0F, body.lastForward, 1.0E-6);
        assertEquals(0.0F, body.lastLeft, 1.0E-6);
        assertFalse(body.lastSprint);
        assertFalse(body.lastJump);
    }

    @Test
    void cloneCancelsAndClearsOwnedInput() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();

        CombatStatus cloned = controller.onClone();
        assertEquals(CombatStatus.CANCELLED, cloned.state());
        assertEquals("world_changed", cloned.stopReason());
        assertFalse(controller.isActive());
        assertFalse(body.usingItem, "clone cleanup must not release an unowned use");
        assertEquals(0.0F, body.lastForward, 1.0E-6);
    }

    @Test
    void onMovementInputReappliesTheLastCombatMovement() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 5.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals(1.0F, body.lastForward, 1.0E-6);
        assertTrue(body.lastSprint);

        body.lastForward = 0.0F;
        body.lastSprint = false;
        controller.onMovementInput();
        assertEquals(1.0F, body.lastForward, 1.0E-6);
        assertTrue(body.lastSprint);
    }

    @Test
    void damageTakenIsAccumulated() throws Exception {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        body.health = 17.0F;
        controller.onClientTick();
        CombatStatus status = controller.status();
        assertEquals(CombatStatus.DONE, status.state());
        assertEquals(3.0, status.damageTaken(), 1.0E-6);
        assertEquals(17.0, status.health(), 1.0E-6);
    }

    @Test
    void pveKillIsCountedFromAPreviouslyEngagedTarget() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks >= 1);

        body.targets = List.of(deadZombie(1, 2.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.DONE, controller.status().state());
        assertEquals(1, controller.status().kills());
        assertEquals(0, controller.status().stats().explosionHits());
        assertEquals(0, controller.status().stats().creeperExplosions());
    }

    @Test
    void diagnosticsReceiveStartAndTerminalOnly() throws Exception {
        FakeBody body = new FakeBody();
        List<String> correlations = new ArrayList<>();
        List<CombatStatus> statuses = new ArrayList<>();
        AtomicLong clock = new AtomicLong();
        CombatController controller = new CombatController(
                body,
                clock::get,
                (correlationId, status) -> {
                    correlations.add(correlationId);
                    statuses.add(status);
                });
        controller.start(pve(false), enabled(), "corr-combat");
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(List.of("corr-combat", "corr-combat"), correlations);
        assertEquals(CombatStatus.STARTING, statuses.get(0).state());
        assertEquals(CombatStatus.DONE, statuses.get(1).state());
    }

    @Test
    void idleControllerDoesNothingOnTickOrStop() {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        controller.onClientTick();
        assertFalse(controller.isActive());
        assertEquals(CombatStatus.IDLE, controller.status().state());
    }

    @Test
    void lifecycleCancelKeepsIdleNeutralAndDoesNotFabricateCancelled() {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        CombatStatus status = controller.cancelIfActive("world_changed");
        assertEquals(CombatStatus.IDLE, status.state());
        assertNull(status.stopReason());
        assertEquals(CombatStatus.IDLE, controller.onClone().state());
        assertNull(controller.status().stopReason());
    }

    @Test
    void lifecycleCancelStopsAnActiveSessionWithTheGivenReason() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        CombatStatus cancelled = controller.cancelIfActive("disconnected");
        assertEquals(CombatStatus.CANCELLED, cancelled.state());
        assertEquals("disconnected", cancelled.stopReason());
        assertNull(cancelled.error());
        assertFalse(controller.isActive());
        assertEquals(0.0F, body.lastForward, 1.0E-6);
    }

    @Test
    void startingSelectsTheBestHotbarWeaponWhenTheCurrentSlotIsNotAWeapon() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:dirt", 2, "minecraft:iron_sword", 3, "minecraft:diamond_axe"));
        body.targets = List.of(zombie(1, 5.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals(List.of(3), body.selectedHotbar);
        assertEquals("minecraft:diamond_axe", controller.status().weapon());
    }

    @Test
    void duelSwitchesToAnAxeAgainstABlockingOpponent() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 3, "minecraft:iron_axe"));
        body.opponentTarget = blockingPlayer(1, OPPONENT, 2.0);
        body.targets = List.of(body.opponentTarget);
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.selectedHotbar.contains(3));
        assertEquals("minecraft:iron_axe", controller.status().weapon());
    }

    @Test
    void testProfilesRequireTheConfigGate() throws Exception {
        FakeBody body = new FakeBody();
        CombatController controller = controller(body);
        ClientException denied = assertThrows(
                ClientException.class,
                () -> controller.start(pve(false, CombatTargetProfile.PASSIVE), enabled()));
        assertEquals(403, denied.httpStatus());
        assertEquals("test_profile_not_allowed", denied.code());
        assertEquals(CombatStatus.FAILED, controller.status().state());
        assertEquals("test_profile_not_allowed", controller.status().error());
        assertEquals("passive", controller.status().targetProfile());
        assertFalse(controller.isActive());

        CombatStatus started = controller.start(
                pve(false, CombatTargetProfile.PASSIVE), new CombatConfig(true, List.of(), true));
        assertEquals(CombatStatus.STARTING, started.state());
        assertEquals("passive", started.targetProfile());
        assertTrue(controller.isActive());
    }

    @Test
    void passiveProfileSelectsFarmAnimalsAndRejectsHostilesAndVillagers() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.target(1, ZOMBIE, UUID.nameUUIDFromBytes("z".getBytes()), 1.0,
                        false, true, false, false, true, 10.0F, true, true, false, false, false),
                passiveTarget(2, "minecraft:villager", 1.5),
                passiveTarget(3, "minecraft:cow", 2.0));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.PASSIVE), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals("minecraft:cow", controller.status().targetType());
        assertEquals(1, controller.status().targets());

        body.targets = List.of(deadAnimal(3, "minecraft:cow", 2.0));
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals(1, done.kills());
        assertEquals(1, done.stats().killsByType().get("minecraft:cow"));
    }

    @Test
    void deadCowCorpseIsCountedBeforeItIsRemoved() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(passiveTarget(1, "minecraft:cow", 2.0));
        AtomicLong clock = new AtomicLong();
        CombatController controller = new CombatController(body, clock::get);
        controller.start(
                pve(false, CombatTargetProfile.PASSIVE), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals("minecraft:cow", controller.status().targetType());
        clock.set(1_234L);

        body.targets = List.of(deadAnimal(1, "minecraft:cow", 2.0));
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals("no_targets", done.stopReason());
        assertEquals(1, done.kills());
        assertEquals(1, done.stats().killsByType().get("minecraft:cow"));
        assertNotNull(done.stats().lastKillMs());
        assertEquals(1_234L, done.stats().lastKillMs().longValue());
        assertEquals(0, done.targets());
    }

    @Test
    void recentlyAttackedCowRemovedBeforeTheNextScanStillCountsAsAKill() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(passiveTarget(1, "minecraft:cow", 2.0));
        AtomicLong clock = new AtomicLong();
        CombatController controller = new CombatController(body, clock::get);
        controller.start(
                pve(false, CombatTargetProfile.PASSIVE), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertTrue(body.attacks >= 1);
        clock.set(777L);

        body.targets = List.of();
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals("no_targets", done.stopReason());
        assertEquals(1, done.kills());
        assertEquals(1, done.stats().killsByType().get("minecraft:cow"));
        assertNotNull(done.stats().lastKillMs());
        assertEquals(777L, done.stats().lastKillMs().longValue());
        assertEquals(0, done.targets());
    }

    @Test
    void unattackedCowThatDisappearsIsNotCountedAsAKill() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(passiveTarget(1, "minecraft:cow", 10.0));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.PASSIVE), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals(0, body.attacks);

        body.targets = List.of();
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals("no_targets", done.stopReason());
        assertEquals(0, done.kills());
        assertTrue(done.stats().killsByType().isEmpty());
        assertNull(done.stats().lastKillMs());
    }

    @Test
    void creeperProfileCanSelectACreeperWhileHostileCannot() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.target(1, "minecraft:zombie", 1.0),
                CombatFixtures.creeperTarget(2, 3.0, 0.0F, false));
        CombatController hostile = controller(body);
        hostile.start(pve(false), enabled());
        hostile.onClientTick();
        hostile.onClientTick();
        assertEquals("minecraft:zombie", hostile.status().targetType());

        FakeBody creeperBody = new FakeBody();
        creeperBody.targets = List.of(
                CombatFixtures.target(1, "minecraft:zombie", 1.0),
                CombatFixtures.creeperTarget(2, 3.0, 0.0F, false));
        CombatController controller = controller(creeperBody);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals("minecraft:creeper", controller.status().targetType());
    }

    @Test
    void testAllProfileCanMixHostilePassiveAndCreeperTargets() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.target(1, ZOMBIE, 1.0),
                passiveTarget(2, "minecraft:cow", 2.0),
                CombatFixtures.creeperTarget(3, 3.0, 0.0F, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.TEST_ALL), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertEquals(3, controller.status().targets());
    }

    @Test
    void missingWeaponItemIs400AndLeavesAFailedStatus() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class,
                () -> controller.start(
                        pve(false, CombatTargetProfile.HOSTILE, "minecraft:diamond_sword"),
                        enabled()));
        assertEquals(400, exception.httpStatus());
        assertEquals("weapon_unavailable", exception.code());
        assertEquals(CombatStatus.FAILED, controller.status().state());
        assertEquals("weapon_unavailable", controller.status().error());
        assertFalse(controller.isActive());
    }

    @Test
    void weaponItemIsSelectedEvenWhenItIsNotASwordOrAxe() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 5, "minecraft:torch"));
        body.targets = List.of(zombie(1, 5.0));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.HOSTILE, "minecraft:torch"), enabled());
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals(List.of(5), body.selectedHotbar);
        assertEquals("minecraft:torch", controller.status().weapon());
    }

    @Test
    void explicitWeaponItemWinsOverTheSwordCategoryFallback() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                1,
                Map.of(
                        0,
                        "minecraft:diamond_sword",
                        1,
                        "minecraft:torch",
                        2,
                        "minecraft:stone_sword"));
        body.targets = List.of(zombie(1, 5.0));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.HOSTILE, "minecraft:stone_sword"), enabled());
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertEquals(List.of(2), body.selectedHotbar);
        assertEquals("minecraft:stone_sword", controller.status().weapon());
    }

    @Test
    void weaponItemDoesNotChangeTheShieldPlan() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:shield"));
        body.targets = List.of(zombie(1, 5.0));
        CombatController controller = controller(body);
        controller.start(
                pve(true, CombatTargetProfile.HOSTILE, "minecraft:iron_sword"), enabled());
        controller.onClientTick();
        assertEquals(CombatStatus.STARTING, controller.status().state());
        assertEquals(List.of(40), body.clicks);
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        assertTrue(controller.status().shieldReady());
        assertEquals(List.of(40, 45), body.clicks);
    }

    @Test
    void weaponItemOutsideHotbarSlotsIsUnavailable() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 9, "minecraft:torch"));
        CombatController controller = controller(body);
        ClientException exception = assertThrows(
                ClientException.class,
                () -> controller.start(
                        pve(false, CombatTargetProfile.HOSTILE, "minecraft:torch"), enabled()));
        assertEquals(400, exception.httpStatus());
        assertEquals("weapon_unavailable", exception.code());
    }


    @Test
    void styleLockSurvivesZombieDistancePulseAndStillAttacks() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = mixInventory();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(zombie(1, 6.4));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 600; tick++) {
            double distance = (tick / 20) % 2 == 0 ? 6.4 : 2.0;
            body.targets = List.of(zombie(1, distance));
            controller.onClientTick();
        }
        System.out.println("style lock pulse switches="
                + controller.status().stats().styleSwitches()
                + " attacks=" + body.attacks);
        assertTrue(body.attacks > 0, "the pulse must still produce melee attacks");
        assertTrue(
                controller.status().stats().styleSwitches() < 10,
                "style switches=" + controller.status().stats().styleSwitches());
    }

    @Test
    void unlitCreeperAtSixStillAllowsTheZombieAttack() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(creeperAt(1, 0.0, 6.0, 0.0F, -1), zombieAt(2, 0.0, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertTrue(body.attacks > 0, "an unlit creeper must not forbid an in-reach zombie attack");
        assertTrue(body.lastForward < 0.0F, "the bot can attack while backing away from the creeper");
        assertFalse(body.lastSprint, "no blast sprint for an unlit creeper");
    }

    @Test
    void blockedDistanceCreationFallsBackToMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = mixInventory();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.hazard = true;
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                zombieAt(2, 0.0, 2.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 120; tick++) {
            controller.onClientTick();
        }
        System.out.println("blocked create attacks=" + body.attacks
                + " ranged=" + controller.status().stats().rangedShots()
                + " style=" + controller.status().stats().styleSwitches());
        assertTrue(body.attacks > 0, "when distance creation is blocked the bot must melee");
        assertTrue(controller.status().stats().styleSwitches() < 10);
    }

    @Test
    void nearestUnarmedCreeperIsAnOrdinaryTarget() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithInfiniteArrows();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                creeperAt(1, 0.0, 2.8, 0.0F, -1),
                zombieAt(2, 0.0, 8.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 40; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        // PvE target commitment is nearest-legal; an unarmed creeper is not a
        // special focus and is attacked like any other body when it closes.
        assertEquals("minecraft:creeper", controller.status().targetType());
        assertTrue(body.attacks > 0, "the nearby unarmed creeper must be attacked");
        assertTrue(controller.status().stats().styleSwitches() < 10);
    }

    @Test
    void withoutABowTheNearestZombieRemainsTheTarget() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                zombieAt(2, 0.0, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertTrue(body.attacks > 0);
    }

    @Test
    void drawBudgetUsesEnemyReachInsteadOfJustSix() {
        // Zombie safe inner = (0.3 + 0.83 + 0.3) * sqrt(2) + 0.25 + 0.75.
        assertFalse(CombatRangedBudget.expectedDistanceAllows(3.0, zombieAt(1, 0.0, 4.0)));
        assertTrue(CombatRangedBudget.expectedDistanceAllows(3.1, zombieAt(1, 0.0, 4.0)));
        assertTrue(CombatRangedBudget.expectedDistanceAllows(4.0, zombieAt(1, 0.0, 4.0)));
        assertTrue(CombatRangedBudget.expectedDistanceAllows(4.3, zombieAt(1, 0.0, 4.0)));
        // A creeper's threat is its blast radius, not melee reach.
        assertFalse(CombatRangedBudget.expectedDistanceAllows(
                4.2, creeperAt(2, 0.0, 6.0, 0.0F, -1)));
        assertTrue(CombatRangedBudget.expectedDistanceAllows(
                5.0, creeperAt(2, 0.0, 6.0, 0.0F, -1)));
    }

    @Test
    void duelDrawBudgetKeepsTheLegacyReach() {
        CombatTarget opponent = playerTarget(1, OPPONENT, 6.0, false, false);
        // PvE now derives ~4.05 for a player-width body; the duel path is
        // intentionally frozen at the old 3.5 + 0.75 = 4.25 threshold.
        assertFalse(CombatRangedBudget.legacyExpectedDistanceAllows(4.0, opponent));
        assertFalse(CombatRangedBudget.legacyExpectedDistanceAllows(4.2, opponent));
        assertTrue(CombatRangedBudget.legacyExpectedDistanceAllows(4.3, opponent));
    }

    @Test
    void fastTargetWithoutDrawBudgetDoesNotStartADraw() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithInfiniteArrows();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(fastZombieAt(1, 0.0, 8.5));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 30; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, controller.status().stats().rangedShots());
        assertFalse(body.usingItem, "insufficient draw budget must not start the bow");
        assertEquals("minecraft:zombie", controller.status().targetType());
    }

    @Test
    void enoughDrawBudgetStartsTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithInfiniteArrows();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(zombieAt(1, 0.0, 12.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 30; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() > 0);
    }

    @Test
    void creeperFuseVetoesTheDraw() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithInfiniteArrows();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                creeperAt(1, 0.0, 4.0, 0.5F, 5),
                zombieAt(2, 0.0, 8.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 30; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, controller.status().stats().rangedShots());
        assertFalse(body.usingItem, "a short creeper fuse must veto the draw");
    }

    @Test
    void kiteApproachesAnOutOfReachZombieInsteadOfIdling() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                creeperAt(1, 0.0, 6.0, 0.0F, -1),
                zombieAt(2, 0.0, 4.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        double zombieDistance = 4.0;
        for (int tick = 0; tick < 200; tick++) {
            body.targets = List.of(
                    creeperAt(1, 0.0, 6.0, 0.0F, -1),
                    zombieAt(2, 0.0, zombieDistance));
            controller.onClientTick();
            if (body.lastForward > 0.05F && zombieDistance > 3.0) {
                zombieDistance = Math.max(3.0, zombieDistance - 0.12);
            }
            if (zombieDistance <= 3.0) {
                zombieDistance = 2.0;
            }
        }
        System.out.println("kite approach attacks=" + body.attacks
                + " style=" + controller.status().stats().styleSwitches()
                + " distance=" + zombieDistance);
        assertTrue(body.attacks > 0, "the kite must approach instead of idling");
        assertTrue(controller.status().stats().styleSwitches() < 10);
        body.targets = List.of(
                creeperAt(1, 0.0, 6.0, 0.0F, -1),
                deadZombie(2, 0.0, zombieDistance));
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(controller.status().kills() >= 1, "the zombie must be killed");
    }

    @Test
    void fiveCreeperSixZombieFourRunsAttack() {
        for (int index = 0; index < 5; index++) {
            CombatArena.Run run = CombatArena.run(
                    "creeper6-zombie4-" + index,
                    new CombatSpec(
                            CombatSpec.MODE_PVE,
                            300_000,
                            64,
                            6.0,
                            CombatSpec.WEAPON_AUTO,
                            true,
                            null,
                            CombatTargetProfile.TEST_ALL,
                            null,
                            null,
                            false,
                            CombatSpec.STYLE_AUTO,
                            CombatSpec.LOADOUT_SWORD),
                    List.of(
                            CombatArena.MobSpec.zombie(0.0, 4.0, 3.0F),
                            CombatArena.MobSpec.creeper(0.0, 6.0 + index * 0.1)),
                    300);
            System.out.println("creeper6-zombie4 " + index + " attacks=" + run.attacks()
                    + " kills=" + run.kills() + " stop=" + run.status().stopReason()
                    + " switch=" + run.status().stats().styleSwitches()
                    + " hp=" + run.status().health()
                    + " exp=" + run.status().stats().explosionHits());
            assertTrue(run.attacks() > 0, "run " + index + " must attack");
        }
    }

    @Test
    void unlitFollowingCreeperDoesNotSuppressTheNearestZombie() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                creeperAt(1, 7.2, 0.0, 0.0F, -1),
                zombieAt(2, 0.0, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertTrue(body.attacks > 0, "unlit creeper must not suppress the nearest zombie");
        assertFalse(body.lastSprint, "no perpetual blast kite for an unlit creeper");
    }

    @Test
    void sustainedRangeShootsThenFallsBackToMeleeAtFive() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventory();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(zombie(1, 9.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 10; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals("ranged", controller.status().style());
        assertTrue(controller.status().stats().styleSwitches() <= 1);
        // Let the reserved draw finish even though the target closes to five;
        // only after the shot may the style fall back to melee.
        body.targets = List.of(zombie(1, 5.0));
        for (int tick = 0; tick < 40; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() >= 1,
                "an in-progress draw at five must complete");
        assertEquals("melee", controller.status().style(),
                "after the shot five blocks is not a legal draw distance");
        assertTrue(controller.status().stats().styleSwitches() <= 4);
        assertTrue(body.lastForward > 0.0F,
                "melee must close instead of freezing in the old 6..12 band");
    }

    @Test
    void trulyProgresslessAutoPveEventuallyStops() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 0.0F;
        body.targets = List.of(zombieAt(1, 0.0, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 700; tick++) {
            controller.onClientTick();
            if (!controller.isActive()) {
                break;
            }
        }
        assertFalse(controller.isActive());
        assertEquals("auto_pve_stalled", controller.status().stopReason());
    }

    @Test
    void styleDoesNotFlapAcrossTheRangedBandAndBothTargetsDie() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventory();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                zombie(1, 6.4),
                CombatFixtures.creeperTarget(2, 6.4, 0.0F, false));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 60; tick++) {
            double distance = tick % 2 == 0 ? 6.4 : 5.7;
            body.targets = List.of(
                    zombie(1, distance),
                    CombatFixtures.creeperTarget(2, distance, 0.0F, false));
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        // Mark each target dead in turn; the controller registers both deaths
        // as kills even though the fake has no projectile damage model.
        body.targets = List.of(
                deadZombie(1, 0.0, 5.7),
                CombatFixtures.creeperTarget(2, 5.7, 0.0F, false));
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(deadCreeper(2, 0.0, 5.7));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        CombatStatus status = controller.status();
        System.out.println("style flapped? switches=" + status.stats().styleSwitches()
                + " kills=" + status.kills() + " attacks=" + status.stats().attacks());
        assertTrue(status.kills() >= 2, "both targets must die, kills=" + status.kills()
                + " log=" + body.targets);
        assertTrue(
                status.stats().styleSwitches() < 20,
                "style switches=" + status.stats().styleSwitches());
    }

    @Test
    void simplePveSmallGapSprintsAndReleasesTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.blocking = true;
        body.blockOnUse = true;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.creeperTarget(1, 3.5, true, 20.0F, 0.30F, true, 10, false),
                zombie(2, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks);
        assertTrue(body.releases >= 1, "shield must be released for the sprint escape");
        assertFalse(body.blocking);
        assertEquals(1.0F, body.lastForward, 1.0E-6);
        assertTrue(body.lastSprint);
        assertEquals(0, body.useItems);
    }

    @Test
    void simplePveLargeGapTurnsAndSprints() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.creeperTarget(1, 2.0, true, 20.0F, 0.30F, true, 20, false),
                zombie(2, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks);
        assertEquals(1.0F, body.lastForward, 1.0E-6);
        assertTrue(body.lastSprint);
        assertEquals(-2.0, body.lastLookZ, 1.0E-6);
        assertEquals(0, body.useItems);
    }

    @Test
    void simplePveSafeRadiusStillSprintsAwayWithoutShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.creeperTarget(1, 4.0, true, 20.0F, 0.30F, true, 10, false),
                zombie(2, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks);
        assertEquals(1.0F, body.lastForward, 1.0E-6);
        assertTrue(body.lastSprint);
        assertEquals(0, body.useItems, "sprint wins; no shield is raised");
    }

    @Test
    void simplePvePointBlankShortFuseKeepsMovingInsteadOfShielding() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.creeperTarget(1, 0.5, true, 20.0F, 0.89F, true, 2, false),
                zombie(2, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks);
        assertEquals(0, body.useItems, "a shield does not stop the blast; do not raise it");
        assertTrue(
                body.lastForward > 0.0F || body.lastSprint,
                "the point-blank escape must keep moving");
    }

    @Test
    void simplePveHazardAheadSideStepsInsteadOfShielding() throws Exception {
        FakeBody body = new FakeBody();
        body.hazard = true;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.creeperTarget(1, 3.0, true, 20.0F, 0.30F, true, 10, false),
                zombie(2, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks);
        assertEquals(0, body.useItems, "a blocked direct escape must side-step, not shield");
        assertEquals(0.0F, body.lastForward, 1.0E-6);
        assertTrue(Math.abs(body.lastLeft) > 0.3F, "side-step away from the hazard");
    }

    @Test
    void simplePveSafeNearestZombieStillAttacks() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                CombatFixtures.creeperTarget(1, 10.0, 0.0F, false),
                zombieAt(2, 0.0, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks > 0, "safe nearest zombie must still be attacked");
        assertEquals("minecraft:zombie", controller.status().targetType());
    }

    @Test
    void anIntrudingCreeperIsNotMeleedAndTheZombieStaysTarget() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                creeperAt(1, 1.5, 2.0, 0.0F, -1),
                zombieAt(2, 0.0, 2.0));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.TEST_ALL),
                new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertNotNull(body.lastAttack);
        assertEquals("minecraft:zombie", body.lastAttack.type(),
                "a non-target creeper is never swung at");
        for (int tick = 0; tick < 45; tick++) {
            controller.onClientTick();
        }
        assertEquals("minecraft:zombie", controller.status().targetType());
    }

    @Test
    void zombieIsStillAttackedWhenTheCreeperIsOutsideContainment() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                creeperAt(1, 7.2, 0.0, 0.0F, -1),
                zombieAt(2, 0.0, 2.0));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.TEST_ALL),
                new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks > 0, "a safe zombie must still be attacked");
        assertNotNull(body.lastAttack);
        assertEquals("minecraft:zombie", body.lastAttack.type());
    }

    @Test
    void anOutOfReachIntrudingCreeperIsOrbitedInsteadOfChasingTheZombie() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                CombatFixtures.creeperTarget(1, 3.7, true, 20.0F, 0.0F, false),
                zombieAt(2, 0.0, 2.5));
        // Put the creeper on the player->zombie approach path without making it
        // reachable: the bot must contain/orbit, not walk through it to zombie.
        body.targets = List.of(
                creeperAt(1, 1.2, 3.5, 0.0F, -1),
                zombieAt(2, 0.0, 2.5));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.TEST_ALL),
                new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks, "out-of-reach creeper is not attacked");
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertTrue(body.lastForward < 0.0F,
                "containment must step/orbit away instead of chasing the zombie, forward="
                        + body.lastForward);
    }











    @Test
    void creeperExplosionHealthDropCountsTheHit() throws Exception {
        CombatStatus status = creeperExplosionAt(3.9, false, false, true, false);
        assertEquals(1, status.stats().creeperExplosions());
        assertEquals(1, status.stats().explosionHits());
        assertEquals(0, status.stats().explosionsWithShield());
    }

    @Test
    void fatalCreeperExplosionCountsTheHitAndStopsPlayerDead() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, 0.70F, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        body.health = 0.0F;
        body.dead = true;
        body.lastDamageWasExplosion = true;
        body.targets = List.of();
        controller.onClientTick();
        CombatStatus status = controller.status();
        assertEquals(CombatStatus.FAILED, status.state());
        assertEquals("player_dead", status.stopReason());
        assertEquals(1, status.stats().creeperExplosions());
        assertEquals(1, status.stats().explosionHits());
    }

    @Test
    void creeperSelfExplosionDoesNotStealTheZombieKill() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, 0.70F, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.TEST_ALL),
                new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(zombie(2, 2.0));
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of();
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        CombatStatus status = controller.status();
        assertEquals(1, status.stats().creeperExplosions());
        assertEquals(1, status.kills());
        assertEquals(1, status.stats().killsByType().get("minecraft:zombie"));
    }


    @Test
    void litCreeperOutsideTheBlastDoesNotFreezeTheFight() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.targets = List.of(zombieAt(1, 0.0, 2.0), creeperAt(2, 4.2, 0.0, 0.5F, 20));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks >= 1, "a creeper outside its blast envelope is not a panic");
        assertFalse(body.lastSprint, "no sprint away from an out-of-blast creeper");
        assertEquals(0, body.useItems, "no shield against a blast");
        assertFalse(controller.tickFacts().otherCreeperDanger());
    }

    @Test
    void dormantSecondaryCreeperDoesNotForceASprint() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.targets = List.of(zombieAt(1, 0.0, 2.0), creeperAt(2, 0.0, -3.0, 0.0F, -1));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks > 0, "an unlit creeper no longer forbids the zombie attack");
        assertFalse(body.lastSprint, "an unlit creeper does not force a blast sprint");
    }

    @Test
    void secondaryCreeperEscapeResumesTheZombieAfterItIsGone() throws Exception {
        FakeBody body = new FakeBody();
        body.attackStrength = 1.0F;
        body.targets = List.of(zombieAt(1, 0.0, 2.5), creeperAt(2, 0.0, -4.2, 0.5F, 20));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks);
        body.targets = List.of(zombieAt(1, 0.0, 2.0));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertTrue(body.attacks > 0, "the zombie fight must resume after the creeper is gone");
    }

    @Test
    void creeperParryWithoutAShieldSprintsAway() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.creeperParryTarget(1, 2.5, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks);
        assertEquals(1.0F, body.lastForward, 1.0E-6);
        assertTrue(body.lastSprint);
        assertEquals(-2.5, body.lastLookZ, 1.0E-6, "sprint retreat must look away from the creeper");
    }


    @Test
    void explosionHitsRequireDamageEvidence() throws Exception {
        assertEquals(0, creeperExplosionAt(2.5, false, false).stats().explosionHits());
        assertEquals(
                1,
                creeperExplosionAt(3.9, false, false, true, false)
                        .stats()
                        .explosionHits(),
                "a health drop proves the blast hit");
        assertEquals(
                1,
                creeperExplosionAt(3.9, false, false, false, true)
                        .stats()
                        .explosionHits(),
                "an explosion damage source proves the blast hit");
        assertEquals(
                1,
                creeperExplosionAt(3.9, false, true, true, false)
                        .stats()
                        .explosionHits());
        assertEquals(
                1,
                creeperExplosionAt(3.9, false, true, true, false)
                        .stats()
                        .explosionsWithShield());
    }

    @Test
    void blockingIsIndependentOfTheExplosionHitGeometry() throws Exception {
        CombatStatus outside = creeperExplosionAt(3.7, false, true);
        assertEquals(1, outside.stats().creeperExplosions());
        assertEquals(0, outside.stats().explosionHits());
        assertEquals(1, outside.stats().explosionsWithShield());
    }

    @Test
    void aFarDuelTargetDrawsAndReleasesTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 32; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        CombatStatus status = controller.status();
        assertEquals(1, status.stats().rangedShots());
        assertEquals(1, status.stats().arrowsUsed());
        assertTrue(status.stats().styleSwitches() >= 1);
        assertEquals(1, body.releases);
    }

    @Test
    void infinityKeepsOneArrowShootingAcrossMultipleDraws() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"),
                null,
                Set.of(1));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 90; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() >= 2);
        assertEquals(
                controller.status().stats().rangedShots(),
                controller.status().stats().arrowsUsed());
    }

    @Test
    void infinityWithBothBowAndCrossbowKeepsRepeatingOnTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:bow",
                        2, "minecraft:crossbow",
                        3, "minecraft:arrow"),
                null,
                Set.of(1));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 130; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() >= 2);
        assertEquals("ranged", controller.status().style());
        assertFalse(body.usedItemIds.contains("minecraft:crossbow"));
        assertEquals(
                controller.status().stats().rangedShots(),
                controller.status().stats().arrowsUsed());
    }

    @Test
    void anUnchargedCrossbowDoesNotDisplaceTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:bow",
                        2, "minecraft:crossbow",
                        3, "minecraft:arrow",
                        4, "minecraft:arrow",
                        5, "minecraft:arrow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 90; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() >= 1);
        assertTrue(body.usedItemIds.contains("minecraft:bow"));
        assertFalse(body.usedItemIds.contains("minecraft:crossbow"));
        assertTrue(body.selectedHotbar.contains(1));
        assertFalse(body.selectedHotbar.contains(2));
    }

    @Test
    void aChargedCrossbowFiresOnceThenTheBowTakesOver() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:bow",
                        2, "minecraft:crossbow",
                        3, "minecraft:arrow"),
                null,
                Set.of(),
                Set.of(2));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 80; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals(2, controller.status().stats().rangedShots());
        assertEquals(1, controller.status().stats().arrowsUsed());
        assertFalse(body.usedItemIds.isEmpty());
        assertEquals("minecraft:crossbow", body.usedItemIds.get(0));
        assertTrue(body.usedItemIds.contains("minecraft:bow"));
    }

    @Test
    void aChargedCrossbowWithoutABowFiresImmediatelyThenReloads() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:crossbow",
                        2, "minecraft:arrow"),
                null,
                Set.of(),
                Set.of(1));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 8; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals(1, controller.status().stats().rangedShots());
        assertEquals(0, controller.status().stats().arrowsUsed());
        assertEquals(1, body.selectedSlot);
        assertTrue(body.usedItemIds.contains("minecraft:crossbow"));
    }

    @Test
    void withoutInfinityOneArrowAllowsOnlyOneShot() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 90; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals(1, controller.status().stats().rangedShots());
        assertEquals(1, controller.status().stats().arrowsUsed());
    }

    @Test
    void infinityStillRequiresAtLeastOneArrow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow"), null, Set.of(1));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 40; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, controller.status().stats().rangedShots());
        assertEquals("melee", controller.status().style());
    }

    @Test
    void aCrossbowNeedsTwentyFiveTicksBeforeRelease() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:crossbow", 2, "minecraft:arrow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 24; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals(0, controller.status().stats().rangedShots());
        for (int tick = 0; tick < 12; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals(1, controller.status().stats().rangedShots());
    }

    @Test
    void aTargetAtFivePointNineUsesMeleeInsteadOfTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 5.9, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
        assertFalse(body.usedItemIds.contains("minecraft:bow"));
    }

    @Test
    void aTargetOutsideSixUsesTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 7.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 15; tick++) {
            controller.onClientTick();
        }
        assertEquals("ranged", controller.status().style());
        assertTrue(body.usedItemIds.contains("minecraft:bow"));
    }

    @Test
    void switchingFromRangedToMeleeCancelsTheBowUse() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 8; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(body.usingItem);
        body.targets = List.of(playerTarget(1, OPPONENT, 5.9, false, false));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertFalse(body.usingItem);
        assertFalse(body.useItemId != null && body.useItemId.equals("minecraft:bow"));
        assertEquals(0, controller.status().stats().rangedShots());
        assertTrue(body.releases >= 1);
    }

    @Test
    void aCloseDuelTargetKeepsTheSwordAndDoesNotDraw() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 2.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 8; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
    }

    @Test
    void aRangedDuelWithoutArrowsFallsBackToMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow"));
        body.targets = List.of(playerTarget(1, OPPONENT, 10.0, false, false));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 8; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
        assertEquals(0, controller.status().stats().arrowsUsed());
    }








    @Test
    void rangedDuelKitesAwayFromANearbyZombieWhileAimingThePrimary() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(
                playerTarget(1, OPPONENT, 10.0, false, false),
                zombieAt(2, 0.0, 3.0));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals("ranged", controller.status().style());
        assertTrue(body.lastForward < 0.0F, "forward=" + body.lastForward + " left=" + body.lastLeft + " status=" + controller.status());
    }


    private static CombatTarget noLosTarget(int id, String type, double distance) {
        return CombatFixtures.target(
                id,
                type,
                java.util.UUID.nameUUIDFromBytes(("no-los-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                10.0F,
                distance <= 3.0,
                false,
                false,
                false,
                false);
    }

    @Test
    void aNoLosTargetIsSelectedButNotSwungThroughAWall() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(noLosTarget(1, "minecraft:zombie", 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType(),
                "LOS must not hide the target");
        assertEquals(0, body.attacks, "a no-LOS target must not be swung through a wall");
    }

    @Test
    void aNoLosTargetDoesNotHoldTheRangedRelease() throws Exception {
        FakeBody body = new FakeBody();
        Map<Integer, String> items = new java.util.HashMap<>();
        items.put(0, "minecraft:iron_sword");
        items.put(1, "minecraft:bow");
        items.put(2, "minecraft:arrow");
        for (int slot = 3; slot < 9; slot++) {
            items.put(slot, "minecraft:arrow");
        }
        body.inventory = CombatFixtures.inventory(0, items);
        body.targets = List.of(noLosTarget(1, "minecraft:zombie", 12.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 60; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals(1, controller.status().stats().rangedShots(),
                "the release is decided by ballistics/feasibility, not LOS");
    }

    @Test
    void formationDoesNotOverrideAHazardProbe() throws Exception {
        FakeBody body = new FakeBody();
        body.hazard = true;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                CombatFixtures.rangedWeaponTargetAt(1, "minecraft:skeleton", 0.0, 5.0),
                zombieAt(2, 0.0, 8.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0.0F, body.lastForward, 1.0E-6F);
        assertTrue(body.lastLeft != 0.0F, "forward=" + body.lastForward + " left=" + body.lastLeft + " status=" + controller.status());
    }

    @Test
    void lowHealthSwingingZombiesDoNotStarveTheAttackWindow() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 8.0F;
        body.blockOnUse = true;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(swingingZombie(1, 2.5), swingingZombie(2, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        for (int tick = 0; tick < 40; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks > 0, "blocking must release into an attack");
    }

    @Test
    void highHealthSwingingZombiesDoNotRaiseTheMeleeShield() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 20.0F;
        body.blockOnUse = true;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(swingingZombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        for (int tick = 0; tick < 20; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks > 0);
        assertFalse(body.usingShield);
    }


    @Test
    void aLateDrawShieldReleasesIntoAnAttackAfterTheDrawEnds() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 20.0F;
        body.blockOnUse = true;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 2.0, 20));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.usingShield);
        body.targets = List.of(CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 2.0));
        for (int tick = 0; tick < 8; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks > 0);
    }

    @Test
    void fakeFaceTowardTurnsDirectlyToASideTarget() {
        FakeBody body = new FakeBody();
        body.faceToward(10.0, 0.0, 0.0);
        assertEquals(10.0, body.lastLookX, 1.0E-6);
        assertEquals(-90.0F, body.yaw, 1.0E-3F);
    }

    @Test
    void blockingDuelAttacksWithTheAxeOnTheFirstPossibleTick() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(blockingPlayer(1, OPPONENT, 2.0));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        // Tick 1 starts, tick 2 selects the axe (a switch costs that tick's
        // swing), tick 3 is the first tick the axe can actually be swung.
        controller.onClientTick();
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks >= 1, "first attackable tick must use the axe");
        assertEquals("minecraft:iron_axe", body.lastAttackItem);
        assertTrue(controller.status().stats().axeHits() >= 1);
        assertEquals("axe", controller.status().style());
    }

    @Test
    void explicitMeleeStyleStillUsesTheAxeAgainstABlockingOpponent() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(blockingPlayer(1, OPPONENT, 2.0));
        CombatController controller = controller(body);
        controller.start(duelStyle(CombatSpec.STYLE_MELEE), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks >= 1);
        assertEquals("minecraft:iron_axe", body.lastAttackItem);
        assertEquals("axe", controller.status().style());
    }

    @Test
    void repeatedBlockingKeepsTheAxeAndDropsItAfterTheShieldBreaks() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(blockingPlayer(1, OPPONENT, 2.0));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 8; tick++) {
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().axeHits() >= 1);
        assertTrue(controller.status().stats().shieldBreaks() == 0);

        body.targets = List.of(playerTarget(1, OPPONENT, 2.0, false, false, false));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals(1, controller.status().stats().shieldBreaks());
        assertEquals("melee", controller.status().style());
        assertEquals("minecraft:iron_sword", body.lastAttackItem);

        body.targets = List.of(blockingPlayer(1, OPPONENT, 2.0));
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("axe", controller.status().style());
        assertTrue(controller.status().stats().axeHits() >= 2);

        body.targets = List.of(playerTarget(1, OPPONENT, 2.0, false, false, false));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals(2, controller.status().stats().shieldBreaks());
        assertEquals("melee", controller.status().style());
        assertEquals("minecraft:iron_sword", body.lastAttackItem);
    }

    @Test
    void simplePveTargetsTheNearestHostileInsteadOfTheOldRangedPrimary() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0),
                zombie(2, 4.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertEquals(CombatFormation.Mode.NONE, controller.tickFacts().formationDecision().mode());
    }

    @Test
    void simplePveDoesNotAttackASwellingCreeperAndSprintsAway() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(creeperAt(1, 0.0, 6.0, 0.8F, 20));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, body.attacks);
        assertTrue(body.lastSprint);
        assertEquals(1.0F, body.lastForward, 1.0E-6F);
        assertEquals(0, body.useItems, "sprint wins; no shield");
    }

    @Test
    void simplePveCloseExplodingCreeperKeepsMovingInsteadOfShielding() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(creeperAt(1, 0.0, 2.0, 0.8F, 2));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, body.attacks);
        assertEquals(0, body.useItems, "a shield does not stop the blast; do not raise it");
        assertFalse(body.usingShield);
        assertTrue(
                body.lastForward > 0.0F || body.lastSprint,
                "the close-blast escape must keep moving");
    }

    @Test
    void aBlockingDuelTargetUsesTheAxeThenSwitchesBackToSword() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(playerTarget(1, OPPONENT, 2.0, false, false, true));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertEquals("axe", controller.status().style());
        assertTrue(controller.status().stats().axeHits() >= 1);

        body.targets = List.of(playerTarget(1, OPPONENT, 2.0, false, false, false));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, controller.status().stats().shieldBreaks());
        assertEquals("melee", controller.status().style());
    }

    @Test
    void damageDealtAccumulatesHealthDropsAndResetsOnTargetSwitch() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(zombieHealth(1, 10.0, 10.0F));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();

        body.targets = List.of(zombieHealth(1, 10.0, 6.0F));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(4.0, controller.status().stats().damageDealt(), 1.0E-9);

        body.targets = List.of(zombieHealth(2, 10.0, 10.0F));
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(zombieHealth(2, 10.0, 8.0F));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(2.0, controller.status().stats().damageDealt(), 1.0E-9);
    }

    @Test
    void eatStartRefusesAnotherOwnersUseAndReleasesOnlyItsOwn() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0,
                List.of(CombatFixtures.foodSlot(0, "minecraft:bread", 5, 6.0F)),
                List.of(),
                List.of());
        CombatUseLock useLock = new CombatUseLock();
        EatController eat = new EatController(body, () -> 0L, useLock);
        body.usingItem = true;
        body.useItemId = "minecraft:bow";
        body.useTicks = 5;
        assertTrue(useLock.acquire(CombatUseLock.Owner.RANGED, 3, "bow_draw"));
        ClientException busy = assertThrows(ClientException.class, () -> eat.start(null, null));
        assertEquals("item_use_busy", busy.code());
        assertEquals(0, body.useItems, "a refused eat must not start a use");
        assertTrue(useLock.holds(CombatUseLock.Owner.RANGED));

        assertTrue(useLock.release(CombatUseLock.Owner.RANGED, 4, "draw_end"));
        body.usingItem = false;
        body.useItemId = null;
        body.useTicks = 0;
        assertEquals(ItemUseStatus.STARTED, eat.start(null, null).state());
        assertTrue(useLock.holds(CombatUseLock.Owner.EAT));
        eat.cancel("interrupted");
        assertEquals(CombatUseLock.Owner.NONE, useLock.owner());
        assertFalse(body.usingItem);
    }

    @Test
    void eatControllerCompletesWhenFoodRises() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        CombatFixtures.foodSlot(0, "minecraft:bread", 5, 6.0F),
                        CombatFixtures.foodSlot(1, "minecraft:cooked_beef", 8, 12.8F)),
                List.of(),
                List.of());
        EatController eat = new EatController(body, () -> 0L);
        ItemUseStatus started = eat.start(null, null);
        assertEquals(ItemUseStatus.STARTED, started.state());
        assertEquals(1, started.slot());
        assertEquals(1, body.useItems);

        body.food = 16;
        body.usingItem = false;
        body.useItemId = null;
        eat.onClientTick();
        assertEquals(ItemUseStatus.DONE, eat.status().state());
        assertEquals(1, body.releases);
    }

    @Test
    void eatControllerInterruptsOnDamageAndReleases() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0, List.of(CombatFixtures.foodSlot(0, "minecraft:bread", 5, 6.0F)), List.of(), List.of());
        EatController eat = new EatController(body, () -> 0L);
        eat.start(null, null);
        body.hurtTime = 1;
        eat.onClientTick();
        assertEquals(ItemUseStatus.INTERRUPTED, eat.status().state());
        assertFalse(eat.isActive());
        assertEquals(1, body.releases);
    }

    @Test
    void eatControllerReportsNotHungryNoFoodAndInvalidItem() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 20;
        body.inventory = new InventorySnapshot(
                0, List.of(CombatFixtures.foodSlot(0, "minecraft:bread", 5, 6.0F)), List.of(), List.of());
        EatController eat = new EatController(body, () -> 0L);
        assertEquals(ItemUseStatus.NOT_HUNGRY, eat.start(null, null).state());

        body.food = 10;
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        assertEquals(ItemUseStatus.NO_FOOD, eat.start(null, null).state());

        ClientException invalid = assertThrows(
                ClientException.class, () -> eat.start(0, "minecraft:iron_sword"));
        assertEquals("invalid_item", invalid.code());
    }

    @Test
    void eatControllerAcceptsExplicitFoodSlotAndItem() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0, List.of(CombatFixtures.foodSlot(3, "minecraft:apple", 4, 2.4F)), List.of(), List.of());
        EatController eat = new EatController(body, () -> 0L);
        assertEquals(ItemUseStatus.STARTED, eat.start(3, "minecraft:apple").state());
        assertEquals(3, body.selectedSlot);
    }

    @Test
    void explicitBlockItemUsesUseItemOnAndRestoresSlot() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 3, "minecraft:oak_planks"));
        body.mainHandItem = "minecraft:iron_sword";
        body.useItemOnTargetResult = CombatBody.USE_RESULT_SUCCESS;
        body.useItemOnTargetStartsUsing = false;
        UseItemController use = new UseItemController(body, () -> 0L);

        ItemUseStatus status = use.start(3, null);

        assertEquals(ItemUseStatus.DONE, status.state());
        assertEquals(3, status.slot());
        assertEquals("minecraft:oak_planks", status.item());
        assertNull(status.error());
        assertEquals(1, body.useItemOnTargetCalls);
        assertEquals(0, body.useItemOnceCalls);
        assertFalse(use.isActive());
        assertFalse(body.usingItem);
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:iron_sword", body.mainHandItem);
        assertEquals(CombatUseLock.Owner.NONE, use.useLock().owner());
    }

    @Test
    void explicitBlockUseItemOnPassFallsBackButFailIsTerminal() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:potion"));
        body.useItemStartsUsing = false;
        body.useItemOnTargetStartsUsing = false;
        body.useItemOnTargetResult = CombatBody.USE_RESULT_PASS;
        UseItemController pass = new UseItemController(body, () -> 0L);

        ItemUseStatus done = pass.start(1, null);

        assertEquals(ItemUseStatus.DONE, done.state());
        assertEquals(1, body.useItemOnTargetCalls);
        assertEquals(1, body.useItemOnceCalls, "PASS on a block target falls through to useItem");
        assertEquals(1, body.useItems);
        assertEquals(0, body.selectedSlot);
        assertEquals(CombatUseLock.Owner.NONE, pass.useLock().owner());

        body.useItemOnTargetResult = CombatBody.USE_RESULT_FAIL;
        body.useItemOnceResult = CombatBody.USE_RESULT_SUCCESS;
        UseItemController failed = new UseItemController(body, () -> 0L);

        ItemUseStatus notUsable = failed.start(1, null);

        assertEquals(ItemUseStatus.NOT_USABLE, notUsable.state());
        assertEquals(2, body.useItemOnTargetCalls);
        assertEquals(1, body.useItemOnceCalls, "FAIL on a block target is terminal");
        assertEquals(0, body.selectedSlot);
        assertEquals(CombatUseLock.Owner.NONE, failed.useLock().owner());
    }

    @Test
    void explicitNonBlockItemFallsBackToUseItem() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 4, "minecraft:potion"));
        body.useItemOnTargetResult = null;
        body.useItemStartsUsing = false;
        UseItemController use = new UseItemController(body, () -> 0L);

        ItemUseStatus status = use.start(null, "minecraft:potion");

        assertEquals(ItemUseStatus.DONE, status.state());
        assertEquals(4, status.slot());
        assertEquals("minecraft:potion", status.item());
        assertEquals(1, body.useItemOnTargetCalls, "no crosshair block target");
        assertEquals(1, body.useItemOnceCalls);
        assertEquals(1, body.useItems);
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:iron_sword", body.mainHandItem);
    }

    @Test
    void explicitFoodBypassesFoodPlannerAndCompletesWhenFull() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 20;
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:iron_sword", 1),
                        CombatFixtures.foodSlot(2, "minecraft:bread", 5, 6.0F)),
                List.of(),
                List.of());
        body.useItemStartsUsing = false;
        UseItemController use = new UseItemController(body, () -> 0L);

        ItemUseStatus status = use.start(2, "minecraft:bread");

        assertEquals(ItemUseStatus.DONE, status.state());
        assertEquals("minecraft:bread", status.item());
        assertEquals(1, body.useItemOnceCalls);
        assertEquals(1, body.useItems);
        // EatPlanner would have returned NOT_HUNGRY at food=20; the generic
        // explicit path must not consult it.
        assertFalse(ItemUseStatus.NOT_HUNGRY.equals(status.state()));
    }

    @Test
    void explicitContinuousUseReportsUsingThenReleasesToDone() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:potion"));
        body.useItemStartsUsing = true;
        UseItemController use = new UseItemController(body, () -> 0L);

        ItemUseStatus started = use.start(1, null);
        assertEquals(ItemUseStatus.STARTED, started.state());
        assertTrue(use.isActive());
        assertTrue(body.usingItem);
        assertTrue(body.useKeyHeld);
        assertEquals(1, body.selectedSlot);

        use.onClientTick();
        assertEquals(ItemUseStatus.USING, use.status().state());
        assertTrue(use.isActive());

        body.usingItem = false;
        body.useItemId = null;
        use.onClientTick();

        assertEquals(ItemUseStatus.DONE, use.status().state());
        assertNull(use.status().error());
        assertFalse(use.isActive());
        assertEquals(1, body.releases);
        assertFalse(body.useKeyHeld);
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:iron_sword", body.mainHandItem);
        assertEquals(CombatUseLock.Owner.NONE, use.useLock().owner());
    }

    @Test
    void explicitContinuousUseIsBoundedAtFortyTicks() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow"));
        body.useItemStartsUsing = true;
        UseItemController use = new UseItemController(body, () -> 0L);
        use.start(1, null);

        for (int tick = 0; tick < UseItemController.MAX_USE_TICKS - 1; tick++) {
            use.onClientTick();
        }
        assertEquals(ItemUseStatus.USING, use.status().state());
        assertTrue(use.isActive());

        use.onClientTick();

        assertEquals(ItemUseStatus.DONE, use.status().state());
        assertEquals("max_use", use.status().error());
        assertFalse(use.isActive());
        assertTrue(body.releases >= 1);
        assertFalse(body.useKeyHeld);
        assertEquals(0, body.selectedSlot);
    }

    @Test
    void explicitUseReportsNoItemForMissingHotbarSelection() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        UseItemController use = new UseItemController(body, () -> 0L);

        assertEquals(ItemUseStatus.NO_ITEM, use.start(2, null).state());
        assertEquals(ItemUseStatus.NO_ITEM, use.start(null, "minecraft:potion").state());
        assertTrue(body.selectedHotbar.isEmpty());
        assertEquals(CombatUseLock.Owner.NONE, use.useLock().owner());
    }

    @Test
    void explicitUseMapsPassAndFailToNotUsable() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:oak_planks"));
        body.useItemStartsUsing = false;
        body.useItemOnceResult = CombatBody.USE_RESULT_PASS;
        UseItemController use = new UseItemController(body, () -> 0L);

        ItemUseStatus pass = use.start(1, null);
        assertEquals(ItemUseStatus.NOT_USABLE, pass.state());
        assertEquals(1, pass.slot());
        assertEquals("minecraft:oak_planks", pass.item());
        assertNull(pass.error());
        assertEquals(0, body.selectedSlot);
        assertEquals(CombatUseLock.Owner.NONE, use.useLock().owner());

        body.useItemOnceResult = CombatBody.USE_RESULT_FAIL;
        UseItemController second = new UseItemController(body, () -> 0L);
        assertEquals(ItemUseStatus.NOT_USABLE, second.start(1, null).state());
        assertEquals(0, body.selectedSlot);
    }

    @Test
    void explicitUseInterruptsOnScreenWorldAndDisconnect() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:potion"));
        body.useItemStartsUsing = true;
        UseItemController use = new UseItemController(body, () -> 0L);
        use.start(1, null);

        body.cancellation = "screen_open";
        use.onClientTick();

        assertEquals(ItemUseStatus.INTERRUPTED, use.status().state());
        assertEquals("screen_open", use.status().error());
        assertFalse(use.isActive());
        assertEquals(1, body.releases);
        assertFalse(body.useKeyHeld);
        assertEquals(0, body.selectedSlot);
        assertEquals(CombatUseLock.Owner.NONE, use.useLock().owner());

        body.cancellation = null;
        UseItemController world = new UseItemController(body, () -> 0L);
        world.start(1, null);
        body.cancellation = "world_changed";
        world.onClientTick();
        assertEquals(ItemUseStatus.INTERRUPTED, world.status().state());
        assertEquals("world_changed", world.status().error());
        assertEquals(0, body.selectedSlot);

        body.cancellation = null;
        UseItemController disconnected = new UseItemController(body, () -> 0L);
        disconnected.start(1, null);
        body.cancellation = "disconnected";
        disconnected.onClientTick();
        assertEquals(ItemUseStatus.INTERRUPTED, disconnected.status().state());
        assertEquals("disconnected", disconnected.status().error());
        assertEquals(0, body.selectedSlot);
    }

    @Test
    void explicitUseInterruptsOnCombatPreemption() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow"));
        body.useItemStartsUsing = true;
        UseItemController use = new UseItemController(body, () -> 0L);
        use.start(1, null);

        LocalPlayerController.preemptItemUseForCombat(null, use);

        assertEquals(ItemUseStatus.INTERRUPTED, use.status().state());
        assertEquals("combat_started", use.status().error());
        assertFalse(use.isActive());
        assertTrue(body.releases >= 1);
        assertEquals(0, body.selectedSlot);
        assertEquals(CombatUseLock.Owner.NONE, use.useLock().owner());
    }

    @Test
    void explicitUseInterruptsOnStopRequest() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:potion"));
        body.useItemStartsUsing = true;
        UseItemController use = new UseItemController(body, () -> 0L);
        use.start(1, null);

        use.cancel("stop_requested");

        assertEquals(ItemUseStatus.INTERRUPTED, use.status().state());
        assertEquals("stop_requested", use.status().error());
        assertFalse(use.isActive());
        assertEquals(0, body.selectedSlot);
    }

    @Test
    void explicitUseInterruptsOnHurtOrDeadPlayer() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:potion"));
        body.useItemStartsUsing = true;
        UseItemController hurtUse = new UseItemController(body, () -> 0L);
        hurtUse.start(1, null);

        body.hurtTime = 1;
        hurtUse.onClientTick();
        assertEquals(ItemUseStatus.INTERRUPTED, hurtUse.status().state());
        assertEquals("hurt", hurtUse.status().error());
        assertEquals(0, body.selectedSlot);

        UseItemController deadUse = new UseItemController(body, () -> 0L);
        deadUse.start(1, null);
        body.dead = true;
        deadUse.onClientTick();
        assertEquals(ItemUseStatus.INTERRUPTED, deadUse.status().state());
        assertEquals("player_not_ready", deadUse.status().error());
        assertEquals(0, body.selectedSlot);
    }

    @Test
    void explicitUseAndEatCannotOverlapOnTheSharedUseLock() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:iron_sword", 1),
                        CombatFixtures.foodSlot(1, "minecraft:bread", 5, 6.0F),
                        new InventorySlot(2, "minecraft:potion", 1)),
                List.of(),
                List.of());
        CombatUseLock useLock = new CombatUseLock();
        EatController eat = new EatController(body, () -> 0L, useLock);
        UseItemController use = new UseItemController(body, () -> 0L, useLock);

        assertEquals(ItemUseStatus.STARTED, eat.start(null, null).state());
        assertTrue(useLock.holds(CombatUseLock.Owner.EAT));
        ClientException busy = assertThrows(ClientException.class, () -> use.start(2, null));
        assertEquals("item_use_busy", busy.code());
        assertTrue(useLock.holds(CombatUseLock.Owner.EAT), "generic use must not steal EAT");
        assertTrue(eat.isActive());

        eat.cancel("interrupted");
        assertEquals(CombatUseLock.Owner.NONE, useLock.owner());
        assertEquals(0, body.selectedSlot);

        assertEquals(ItemUseStatus.STARTED, use.start(2, null).state());
        assertTrue(useLock.holds(CombatUseLock.Owner.OTHER));
        ClientException eatBusy = assertThrows(ClientException.class, () -> eat.start(null, null));
        assertEquals("item_use_busy", eatBusy.code());
        assertTrue(useLock.holds(CombatUseLock.Owner.OTHER));
        use.cancel("stop_requested");
        assertEquals(0, body.selectedSlot);
    }

    @Test
    void itemUseStatusJsonKeepsOnlyContractFields() {
        ItemUseStatus status = new ItemUseStatus(
                ItemUseStatus.USING, 2, "minecraft:potion", null);
        assertEquals(Set.of("state", "slot", "item"), status.toJson().keySet());

        ItemUseStatus interrupted = new ItemUseStatus(
                ItemUseStatus.INTERRUPTED, 2, "minecraft:potion", "max_use");
        assertEquals(
                Set.of("state", "slot", "item", "error"),
                interrupted.toJson().keySet());
    }

    @Test
    void pveFarTargetDrawsAndReleasesTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 32; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals(1, controller.status().stats().rangedShots());
        assertEquals(1, controller.status().stats().arrowsUsed());
        assertTrue(body.usedItemIds.contains("minecraft:bow"));
        assertTrue(controller.isActive());
    }

    @Test
    void anEnteringCloseHostileCancelsAnInProgressBowDrawSameTick() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventory();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 20.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 6; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(body.usingItem, "far skeleton starts the draw");
        assertEquals("minecraft:bow", body.useItemId);

        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 20.0),
                followingZombieAt(2, 0.0, 5.5));
        boolean observed = false;
        for (int tick = 0; tick < 2 && !observed; tick++) {
            controller.onClientTick();
            if ("minecraft:zombie".equals(controller.status().targetType())) {
                observed = true;
                // The old draw belongs to the skeleton. A new 5.5-block zombie
                // with a real closing speed is not a legal ranged target.
                assertEquals("melee", controller.status().style());
                assertEquals(0, body.selectedSlot, "the sword is selected");
                assertFalse(body.usingItem, "the skeleton draw is cancelled");
            }
        }
        assertTrue(observed, "the 5.5-block zombie must become the target");
        assertEquals(0, controller.status().stats().rangedShots());
    }

    @Test
    void movingBowReleasesWithBallisticMotionCompensation() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 10.0));
        body.motion = new CombatBody.PlayerMotion(0.25, 0.0, 0.0);
        body.serverLagTicks = 1;
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 40; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(body.releases >= 1,
                "a moving charged bow must still release when a ballistic solution exists");
        assertEquals(1, controller.status().stats().rangedShots());
        assertTrue(controller.isActive());
    }

    @Test
    void pveCloseTargetUsesMeleeInsteadOfDrawing() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
        assertEquals(0, body.useItems);
        assertTrue(body.attacks >= 1);
    }

    @Test
    void pveWithoutArrowsFallsBackToMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
        assertEquals(0, body.useItems);
        assertTrue(controller.isActive());
    }

    @Test
    void closeGuardWithADifferentNearbyHostileKeepsTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                // The bow target itself must be at a feasible draw distance; the
                // non-target zombie at six is the close-hostile exception.
                creeperAt(1, 0.0, 12.0, 0.0F, -1),
                zombieAt(2, 0.0, 6.0));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER),
                new CombatConfig(true, List.of(), true));
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("ranged", controller.status().style(),
                "a different close hostile must not close-guard the bow kite");
    }

    @Test
    void liveBowKiteDoesNotCancelWhenTargetEntersSix() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(zombieAt(2, 0.0, 9.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        boolean drawing = false;
        for (int tick = 0; tick < 40 && !drawing; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
            drawing = body.usingItem;
        }
        assertTrue(drawing, "the nine-block draw must start");
        body.targets = List.of(zombieAt(2, 0.0, 5.9));
        for (int tick = 0; tick < 60; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() > 0,
                "the in-progress draw must complete and fire at six");
        assertTrue(controller.status().stats().styleSwitches() < 10);
        // After the shot a 5.9-block closing zombie is not a legal draw band;
        // melee is the correct handoff (the P0 rule only protects a live draw).
        assertEquals("melee", controller.status().style());
    }

    @Test
    void drawBudgetAtNineIsEnoughWithReleaseMargin() {
        assertFalse(CombatRangedBudget.expectedDistanceAllows(3.0, zombieAt(1, 0.0, 4.0)));
        assertTrue(CombatRangedBudget.expectedDistanceAllows(3.1, zombieAt(1, 0.0, 4.0)));
        assertTrue(CombatRangedBudget.expectedDistanceAllows(4.3, zombieAt(1, 0.0, 4.0)));
        assertTrue(CombatRangedBudget.expectedDistanceAllows(4.5, zombieAt(1, 0.0, 4.0)));
    }

    @Test
    void nineBlockReleaseBudgetDraws() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(followingZombieAt(1, 0.0, 9.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 40; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() > 0,
                "9 blocks with a 0.23-speed zombie satisfies 4.4 > 4.25");
    }

    @Test
    void bowAtNineDrawsAndDoesNotCancelWhenTheTargetEntersSix() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(followingZombieAt(2, 0.0, 9.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        boolean drawing = false;
        for (int tick = 0; tick < 15 && !drawing; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
            drawing = body.usingItem;
        }
        assertTrue(drawing, "nine blocks with a closing zombie must start the draw");
        assertEquals("ranged", controller.status().style());

        body.targets = List.of(followingZombieAt(2, 0.0, 5.9));
        for (int tick = 0; tick < 4; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
            assertTrue(body.usingItem, "a live draw must not be canceled at six, tick " + tick);
        }
        for (int tick = 0; tick < 20; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() >= 1,
                "the in-progress draw must complete and fire");
    }

    @Test
    void blockedRangedPatienceLatchesMeleeWhenDistanceDoesNotImprove() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                followingZombieAt(1, 0.0, 9.0),
                // Lit creeper outside the quick-fuse danger band but inside the
                // draw budget veto: distance is fine, the fuse is not.
                creeperAt(2, 0.0, 14.0, 0.0F, 10));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        boolean drew = false;
        for (int tick = 0; tick < 25; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
            drew |= body.usingItem;
        }
        assertFalse(drew, "the fuse veto must block the draw");
        assertEquals("melee", controller.status().style(),
                "20 blocked ticks must latch melee");
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
            assertEquals("melee", controller.status().style(),
                    "the give-up latch must hold for the cooldown");
        }
        body.targets = List.of(
                followingZombieAt(1, 0.0, 2.0),
                creeperAt(2, 0.0, 14.0, 0.0F, 10));
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks > 0, "the latch must attack instead of standing");
    }

    @Test
    void ownBowDrawIgnoresATargetLateDrawButYieldsToARealProjectile() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"),
                "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 20.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        boolean drawing = false;
        for (int tick = 0; tick < 12 && !drawing; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
            drawing = body.usingItem;
        }
        assertTrue(drawing, "the far skeleton must start our own draw");
        assertEquals("minecraft:bow", body.useItemId);

        // The same target enters its late-draw guard. Incoming skeletons may
        // raise the shield, but they must not cancel our own live draw.
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 20.0, 15));
        for (int tick = 0; tick < 4; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
            assertTrue(body.usingItem, "target late-draw must not cancel our draw");
            assertFalse(body.usingShield, "the guard alone must not raise our shield");
        }

        // A real projectile inside the parry window still wins: release the
        // draw first, then raise the shield on the next tick (single owner).
        body.projectileImpactTicks = 3.5;
        controller.onClientTick();
        assertFalse(body.usingItem, "the projectile must release our draw");
        assertFalse(body.usingShield, "the shield waits for the next tick");
        controller.onClientTick();
        assertTrue(body.usingShield, "a real projectile must raise the shield");
    }

    @Test
    void initialCloseTargetStartsWithMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                followingZombieAt(2, 0.0, 4.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("minecraft:zombie", controller.status().targetType());
        // A four-block closing zombie needs ~9 blocks to finish a 20-tick draw;
        // entering RANGED here was the live zero-attack latch.
        assertEquals("melee", controller.status().style());
        assertEquals(0, body.selectedSlot, "the sword stays selected at four blocks");
        assertEquals(0, body.useItems, "no impossible draw may start");
    }

    @Test
    void initialThreePointFiveBlockTargetUsesMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                followingZombieAt(2, 0.0, 3.5));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, body.useItems);
    }

    @Test
    void initialThreeBlockTargetMeleesAndAttacks() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                zombieAt(2, 0.0, 2.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertTrue(body.attacks > 0, "a three-block target must be hit, not frozen");
    }

    @Test
    void blockedPointBlankTargetStaysMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.hazardBehind = true;
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                zombieAt(2, 0.0, 3.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
    }

    @Test
    void initialNoBowStaysMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                zombieAt(2, 0.0, 4.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
    }

    @Test
    void initialBlockedRetreatStaysMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.hazardBehind = true;
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                zombieAt(2, 0.0, 4.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
    }

    @Test
    void initialCloseTargetMeleesThenPulledTargetShootsAndKills() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithArrows(10);
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                creeperAt(1, 0.0, 8.0, 0.0F, -1),
                followingZombieAt(2, 0.0, 4.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style(),
                "a four-block target is inside the impossible draw band");
        assertEquals(0, body.useItems, "no draw at four blocks");

        // After the player creates distance the same zombie is a legal shot.
        body.targets = List.of(
                creeperAt(1, 0.0, 12.0, 0.0F, -1),
                followingZombieAt(2, 0.0, 9.0));
        for (int tick = 0; tick < 40; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() > 0,
                "the pulled target must draw and fire");
        body.targets = List.of(
                creeperAt(1, 0.0, 12.0, 0.0F, -1),
                deadZombie(2, 0.0, 9.0));
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(controller.status().kills() >= 1, "the zombie must die");
        assertTrue(controller.status().stats().styleSwitches() < 10);
    }

    void pveWithoutLineOfSightKeepsRangedTargetAndHoldsTheShot() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(zombieWithoutLos(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertEquals("ranged", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
        assertTrue(body.useItems > 0, "LOS must not prevent starting the draw");
        assertTrue(controller.isActive());
    }

    @Test
    void pveOnlyMeleeNeverEntersRanged() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(zombie(1, 12.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
        assertEquals(0, body.useItems);
        assertTrue(controller.isActive());
    }

    @Test
    void pveOnlyCrossbowNeverFallsBackToTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:crossbow", 2, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 12.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 45; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() >= 1);
        assertTrue(body.usedItemIds.contains("minecraft:crossbow"));
        assertFalse(body.usedItemIds.contains("minecraft:bow"));
    }

    @Test
    void pveExplicitRangedWithABowStaysRanged() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pveStyle(CombatSpec.STYLE_RANGED), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertEquals("ranged", controller.status().style());
        assertTrue(body.usingItem);
    }

    @Test
    void pveExplicitRangedWithoutRangedCapabilityFallsBackToMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pveStyle(CombatSpec.STYLE_RANGED), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, body.useItems);
        assertTrue(controller.isActive());

        body.targets = List.of(zombie(1, 2.0));
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks >= 1, "the fallback must still fight, not stall");
    }

    @Test
    void pveAxePreferenceSelectsTheAxeOverTheSword() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pveWeapon(CombatSpec.WEAPON_AXE), enabled());
        controller.onClientTick();
        assertEquals("minecraft:iron_axe", controller.status().weapon());
        assertEquals(1, body.selectedSlot);
        controller.onClientTick();
        assertTrue(body.attacks >= 1);
    }

    @Test
    void pveSwordPreferenceFallsBackToAnAxe() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:dirt", 2, "minecraft:iron_axe"));
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pveWeapon(CombatSpec.WEAPON_SWORD), enabled());
        controller.onClientTick();
        assertEquals("minecraft:iron_axe", controller.status().weapon());
        assertEquals(2, body.selectedSlot);
        controller.onClientTick();
        assertTrue(body.attacks >= 1);
    }

    @Test
    void pveEmptyHandStillAttacks() throws Exception {
        FakeBody body = new FakeBody();
        body.mainHandItem = null;
        body.inventory = CombatFixtures.inventory(0, Map.of());
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertNull(controller.status().weapon());
        assertTrue(body.attacks >= 1, "an empty hand must not block the attack path");
        assertEquals("melee", controller.status().style());
    }

    @Test
    void pveCloseTargetKeepsTheBowInsteadOfEmptyHand() throws Exception {
        FakeBody body = new FakeBody();
        body.mainHandItem = null;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 8; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(body.usingItem, "the bow should be drawing at range");
        body.targets = List.of(zombie(1, 2.0));
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertEquals("ranged", controller.status().style());
        assertEquals(1, body.selectedSlot, "the bow stays selected");
    }

    @Test
    void pveNewClosePrimaryDropsTheBowAndMelees() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 12.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 8; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(body.usingItem);

        // The closer zombie becomes primary. The old draw belongs to entity 1
        // and must not continue against a new point-blank target.
        body.targets = List.of(zombie(1, 12.0), zombie(2, 2.0));
        for (int tick = 0; tick < 8; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        CombatStatus status = controller.status();
        assertEquals(2, status.targets());
        assertEquals("melee", status.style());
        assertEquals(0, body.selectedSlot, "the sword must be selected");
        assertFalse(body.usingItem, "the old bow draw must be released");
        assertTrue(status.stats().attacks() > 0, "the close zombie must be hit");
    }

    @Test
    void pveBlockingMobNeverSelectsTheAxe() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(blockingZombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().shieldBreaks());
        assertEquals(0, body.selectedSlot);
    }

    @Test
    void pveAxeHitsNeverBecomeShieldBreaks() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_axe"));
        body.targets = List.of(blockingZombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().axeHits() >= 1);

        body.targets = List.of(zombie(1, 2.0));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, controller.status().stats().shieldBreaks());
    }

    @Test
    void pveBowLoadoutIgnoresSwordAxeAndCrossbow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:iron_axe",
                        2, "minecraft:bow",
                        3, "minecraft:crossbow",
                        4, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_BOW), enabled());
        for (int tick = 0; tick < 32; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        CombatStatus status = controller.status();
        assertEquals(1, status.stats().rangedShots());
        assertTrue(body.usedItemIds.contains("minecraft:bow"));
        assertFalse(body.usedItemIds.contains("minecraft:crossbow"));
        assertEquals(2, body.selectedHotbar.get(0));
        assertTrue(
                body.selectedHotbar.stream().noneMatch(slot -> slot == 0 || slot == 1),
                "sword/axe must not be selected in bow-only mode");
    }

    @Test
    void pveSwordLoadoutNeverDrawsTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:iron_axe",
                        2, "minecraft:bow",
                        3, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_SWORD), enabled());
        for (int tick = 0; tick < 12; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
        assertEquals(0, body.useItems);
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:iron_sword", body.mainHandItem);

        body.targets = List.of(zombie(1, 2.0));
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks >= 1);
    }

    @Test
    void pveCrossbowLoadoutNeverUsesTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:bow",
                        2, "minecraft:crossbow",
                        3, "minecraft:arrow"));
        body.targets = List.of(zombie(1, 12.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_CROSSBOW), enabled());
        for (int tick = 0; tick < 45; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(controller.status().stats().rangedShots() >= 1);
        assertTrue(body.usedItemIds.contains("minecraft:crossbow"));
        assertFalse(body.usedItemIds.contains("minecraft:bow"));
        assertEquals(2, body.selectedHotbar.get(0));
    }

    @Test
    void chargedCrossbowWaitsForTheEquipTickBeforeFiring() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:crossbow",
                        2, "minecraft:arrow"),
                null,
                Set.of(),
                Set.of(1));
        body.targets = List.of(zombie(1, 12.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_CROSSBOW), enabled());
        controller.onClientTick(); // STARTING -> FIGHTING
        controller.onClientTick(); // equip tick: select and aim only
        assertEquals(1, body.selectedSlot, "the crossbow slot is selected");
        assertEquals(0, controller.status().stats().rangedShots(),
                "no charged crossbow may fire on the hotbar-switch tick");
        assertFalse(body.usedItemIds.contains("minecraft:crossbow"),
                "the crossbow must not be used before it is held");

        controller.onClientTick(); // held and aligned
        assertEquals(1, controller.status().stats().rangedShots(),
                "the charged crossbow fires on the next tick");
        assertTrue(body.usedItemIds.contains("minecraft:crossbow"));
    }

    @Test
    void pveEmptyLoadoutAttacksWithAnEmptyHand() throws Exception {
        FakeBody body = new FakeBody();
        body.mainHandItem = null;
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:iron_axe",
                        2, "minecraft:bow",
                        3, "minecraft:crossbow"));
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_EMPTY), enabled());
        for (int tick = 0; tick < 5; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, body.useItems);
        assertEquals(4, body.selectedSlot);
        assertNull(controller.status().weapon());
        assertTrue(body.attacks >= 1);
    }

    @Test
    void pveBowLoadoutWithoutABowFallsBackToAnEmptyHand() throws Exception {
        FakeBody body = new FakeBody();
        body.mainHandItem = null;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_BOW), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, body.useItems);
        assertEquals(2, body.selectedSlot);
        assertTrue(controller.isActive());

        body.targets = List.of(zombie(1, 2.0));
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks >= 1);
    }

    @Test
    void pveRangedLoadoutWithoutAmmoStaysMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:crossbow"));
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_RANGED), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, body.useItems);
        assertTrue(controller.isActive());
    }

    @Test
    void pveWeaponItemOutsideTheLoadoutIsIgnored() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(
                pveLoadoutWithItem(CombatSpec.LOADOUT_SWORD, "minecraft:iron_axe"), enabled());
        controller.onClientTick();
        assertEquals("minecraft:iron_sword", controller.status().weapon());
        assertEquals(0, body.selectedSlot);
        controller.onClientTick();
        assertTrue(body.attacks >= 1);
    }

    @Test
    void duelBowLoadoutIgnoresMeleeWeaponsAtRange() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:iron_axe",
                        2, "minecraft:bow",
                        3, "minecraft:arrow"));
        body.opponentTarget = playerTarget(1, OPPONENT, 10.0, false, false);
        body.targets = List.of(body.opponentTarget);
        CombatController controller = controller(body);
        controller.start(duelLoadout(CombatSpec.LOADOUT_BOW), enabled());
        for (int tick = 0; tick < 32; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertTrue(body.usedItemIds.contains("minecraft:bow"));
        assertEquals(2, body.selectedHotbar.get(0));
        assertTrue(
                body.selectedHotbar.stream().noneMatch(slot -> slot == 0 || slot == 1));
    }

    @Test
    void duelMeleeLoadoutNeverRanges() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow", 2, "minecraft:arrow"));
        body.opponentTarget = playerTarget(1, OPPONENT, 10.0, false, false);
        body.targets = List.of(body.opponentTarget);
        CombatController controller = controller(body);
        controller.start(duelLoadout(CombatSpec.LOADOUT_MELEE), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().rangedShots());
        assertEquals(0, body.useItems);

        body.opponentTarget = playerTarget(1, OPPONENT, 2.0, false, false);
        body.targets = List.of(body.opponentTarget);
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks >= 1);
    }

    @Test
    void duelSwordLoadoutDoesNotSwitchToTheAxeAgainstABlockingOpponent() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.opponentTarget = blockingPlayer(1, OPPONENT, 2.0);
        body.targets = List.of(body.opponentTarget);
        CombatController controller = controller(body);
        controller.start(duelLoadout(CombatSpec.LOADOUT_SWORD), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, controller.status().stats().shieldBreaks());
        assertEquals(0, body.selectedSlot);
        assertFalse(body.selectedHotbar.contains(1));
    }



    @Test
    void aCreeperThatSwitchesFromPrimaryToSecondaryIsCountedOnlyOnce() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, 0.70F, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.TEST_ALL),
                new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:creeper", controller.status().targetType());

        body.targets = List.of(
                zombie(2, 1.0),
                CombatFixtures.creeperTarget(1, 2.5, 0.70F, false));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());

        body.targets = List.of(zombie(2, 1.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, controller.status().stats().creeperExplosions());
    }

    @Test
    void creeperExplosionIsCountedAndNotAKill() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, 0.70F, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();

        body.blocking = true;
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, false, 0.0F, 0.70F, false));
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals(0, done.kills());
        assertTrue(done.stats().killsByType().isEmpty());
        assertEquals(1, done.stats().creeperExplosions());
        assertEquals(0, done.stats().explosionHits(), "no damage/source evidence");
        assertEquals(1, done.stats().explosionsWithShield());
    }

    @Test
    void creeperRemovedWithALitFuseIsAnExplosion() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, 0.70F, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of();
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals(0, done.kills());
        assertEquals(1, done.stats().creeperExplosions());
        assertEquals(0, done.stats().explosionHits(), "no damage/source evidence");
    }

    @Test
    void creeperKilledWithALowFuseCountsAsANormalKill() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, 0.0F, false));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(CombatFixtures.creeperTarget(1, 2.5, false, 0.0F, 0.10F, false));
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(CombatStatus.DONE, done.state());
        assertEquals(1, done.kills());
        assertEquals(1, done.stats().killsByType().get("minecraft:creeper"));
        assertEquals(0, done.stats().creeperExplosions());
    }

    @Test
    void hurtTimeRisingEdgeCountsEvenWhenNoDamageIsTaken() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();

        body.hurtTime = 10;
        controller.onClientTick();
        assertEquals(1, controller.status().stats().hitsTaken());
        controller.onClientTick();
        assertEquals(1, controller.status().stats().hitsTaken(), "a held hurt animation is one hit");
        body.hurtTime = 0;
        controller.onClientTick();
        body.hurtTime = 10;
        controller.onClientTick();
        assertEquals(2, controller.status().stats().hitsTaken());
        assertEquals(0.0, controller.status().damageTaken(), 1.0E-9);
    }

    @Test
    void blockingOnAHurtEdgeCountsABlockedHitAndShieldTicksEveryTick() throws Exception {
        FakeBody body = new FakeBody();
        body.blocking = true;
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        body.hurtTime = 10;
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus status = controller.status();
        assertEquals(0, status.stats().attacksReceived());
        assertEquals(1, status.stats().hitsTaken());
        assertEquals(1, status.stats().blockedHits());
        assertEquals(3, status.stats().shieldTicks());
    }

    @Test
    void rangedReleaseCountsOneIncomingAttack() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 5));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, controller.status().stats().attacksReceived());

        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, controller.status().stats().attacksReceived());
        controller.onClientTick();
        assertEquals(1, controller.status().stats().attacksReceived(), "no repeated shot");
    }

    @Test
    void meleeSwingRisingEdgeCountsOneIncomingAttack() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, controller.status().stats().attacksReceived());

        body.targets = List.of(swingingZombie(1, 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, controller.status().stats().attacksReceived());
        controller.onClientTick();
        assertEquals(1, controller.status().stats().attacksReceived(), "no repeated swing");

        body.targets = List.of(zombie(1, 10.0));
        controller.onClientTick();
        body.targets = List.of(swingingZombie(1, 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(2, controller.status().stats().attacksReceived());
    }

    @Test
    void switchingTargetsResetsIncomingAttackEdges() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 5));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(2, "minecraft:skeleton", 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(
                0,
                controller.status().stats().attacksReceived(),
                "a target switch must not attribute the old draw to the new entity");
    }

    @Test
    void hurtEdgesDoNotCountAsIncomingAttackAttempts() throws Exception {
        FakeBody body = new FakeBody();
        body.blocking = true;
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        body.hurtTime = 10;
        controller.onClientTick();
        assertEquals(0, controller.status().stats().attacksReceived());
        assertEquals(1, controller.status().stats().hitsTaken());
        assertEquals(1, controller.status().stats().blockedHits());

        body.hurtTime = 0;
        body.blocking = false;
        controller.onClientTick();
        body.hurtTime = 10;
        controller.onClientTick();
        assertEquals(0, controller.status().stats().attacksReceived());
        assertEquals(2, controller.status().stats().hitsTaken());
        assertEquals(1, controller.status().stats().blockedHits());
    }

    @Test
    void shieldGuardsCountsRangedAttemptWhileBlocking() throws Exception {
        FakeBody body = new FakeBody();
        body.blocking = true;
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 5));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, controller.status().stats().attacksReceived());
        assertEquals(1, controller.status().stats().shieldGuards());
        assertEquals(0, controller.status().stats().hitsTaken());
        assertEquals(0, controller.status().stats().blockedHits());
        controller.onClientTick();
        assertEquals(1, controller.status().stats().shieldGuards(), "an edge counts once");
    }

    @Test
    void shieldGuardsCountsMeleeSwingWhileUsingShield() throws Exception {
        FakeBody body = new FakeBody();
        body.usingShield = true;
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        // shield ALLOWED: an active use shield is preserved and still covers the
        // swing edge even before the vanilla blocking flag turns true.
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(swingingZombie(1, 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, controller.status().stats().attacksReceived());
        assertEquals(1, controller.status().stats().shieldGuards());
        assertFalse(body.blocking, "using the shield is enough without a block tick");
    }

    @Test
    void pveStatusExposesTheConcreteResolvedOutputMode() throws Exception {
        FakeBody explicitBody = new FakeBody();
        explicitBody.targets = List.of(zombie(1, 10.0));
        CombatController explicit = controller(explicitBody);
        explicit.start(
                new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        6.0,
                        "auto",
                        false,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        CombatSpec.LOADOUT_AUTO,
                        "pure_melee"),
                enabled());
        assertEquals("pure_melee", explicit.status().outputMode());
        explicit.onClientTick();
        explicit.onClientTick();
        assertEquals("pure_melee", explicit.status().outputMode());

        FakeBody shieldBody = new FakeBody();
        shieldBody.targets = List.of(zombie(1, 10.0));
        CombatController shield = controller(shieldBody);
        shield.start(pve(true), enabled());
        assertEquals(
                "mixed_shield",
                shield.status().outputMode(),
                "legacy auto+shield derives the mixed_shield mode");

        FakeBody noShieldBody = new FakeBody();
        noShieldBody.targets = List.of(zombie(1, 10.0));
        CombatController noShield = controller(noShieldBody);
        noShield.start(pve(false), enabled());
        assertEquals("mixed", noShield.status().outputMode());
    }

    @Test
    void neverShieldModeReleasesAPreActiveShield() throws Exception {
        FakeBody body = new FakeBody();
        body.usingShield = true;
        body.targets = List.of(zombie(1, 10.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.releases > 0, "a NEVER-shield session releases the active shield");
        assertFalse(body.usingShield, "no shield use survives a NEVER-shield plan");
    }

    @Test
    void shieldGuardsDoesNotCountWithoutShieldCover() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 5));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, controller.status().stats().attacksReceived());
        assertEquals(0, controller.status().stats().shieldGuards());
    }

    @Test
    void shieldGuardsDoesNotInheritAnEdgeAcrossATargetSwitch() throws Exception {
        FakeBody body = new FakeBody();
        body.blocking = true;
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 5));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(2, "minecraft:skeleton", 10.0));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, controller.status().stats().attacksReceived());
        assertEquals(0, controller.status().stats().shieldGuards());
    }

    @Test
    void highHealthPveSwingDoesNotRaiseTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(swingingZombie(1, 3.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.useItems);
        assertFalse(body.usingShield);
    }

    @Test
    void lowHealthPveSwingRaisesTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.health = CombatController.PVE_MELEE_GUARD_HEALTH;
        // Inter-swing guard: the shield is raised while the swing is not ready.
        body.attackStrength = 0.2F;
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        body.targets = List.of(swingingZombie(1, 3.0));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.useItems >= 1);
    }

    @Test
    void duelAttacksThroughTheOld295To30DeadBand() throws Exception {
        for (double distance : new double[] {2.96, 3.0, 3.1}) {
            FakeBody body = new FakeBody();
            body.inventory = CombatFixtures.inventory(
                    0, Map.of(0, "minecraft:iron_sword"));
            body.targets = List.of(CombatFixtures.playerTarget(1, OPPONENT, distance));
            CombatController controller = controller(body);
            controller.start(duel(false), enabled());
            int guard = 0;
            while (body.attacks == 0 && guard++ < 8) {
                controller.onClientTick();
            }
            assertTrue(body.attacks > 0,
                    "distance=" + distance + " must be attackable, facts="
                            + controller.tickFacts());
            assertEquals("melee", controller.status().style());
            assertTrue(controller.tickFacts().canAttack(),
                    "distance=" + distance + " canAttack=" + controller.tickFacts().canAttack());
            if (distance > CombatMovement.HOLD_MAX) {
                assertEquals(1.0F, controller.tickFacts().movement().forward(), 1.0E-6,
                        "outside the local hold band the bot must keep moving forward");
            }
        }
    }

    @Test
    void attackGateAndSwingEventsExposeDenyTokensAndCadence() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(CombatFixtures.playerTarget(1, OPPONENT, 4.0));
        List<CombatStyleTelemetry.Event> events = new ArrayList<>();
        AtomicLong clock = new AtomicLong();
        CombatController controller = new CombatController(
                body, clock::get, CombatDiagnostics.NONE, events::add);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 4; tick++) {
            clock.addAndGet(50L);
            controller.onClientTick();
        }
        assertEquals("REACH", controller.attackGate());
        assertEquals("REACH", controller.denyReason());
        assertEquals(20, controller.tps());
        assertEquals(50, controller.tickGapMs());

        CombatStyleTelemetry.Event reachEvent = events.stream()
                .filter(event -> "attack_gate".equals(event.kind()))
                .filter(event -> "REACH".equals(event.attackGate()))
                .findFirst()
                .orElseThrow();
        var reachJson = reachEvent.toJson();
        assertEquals("REACH", reachJson.get("deny_reason").getAsString());
        assertTrue(reachJson.has("style_switch_reason"));
        assertTrue(reachJson.has("draw_cancel_reason"));
        assertTrue(reachJson.has("aim_ready"));
        assertEquals(20, reachJson.get("tps").getAsInt());

        body.targets = List.of(CombatFixtures.playerTarget(1, OPPONENT, 2.0));
        int guard = 0;
        while (body.attacks == 0 && guard++ < 6) {
            clock.addAndGet(50L);
            controller.onClientTick();
        }
        assertTrue(body.attacks > 0);
        assertEquals("allow", controller.attackGate());
        assertTrue(events.stream().anyMatch(event -> "swing".equals(event.kind())),
                "every issued swing must emit a swing telemetry event");
    }

    @Test
    void measuredTpsMakesDebugSamplingSlowdownVisible() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(CombatFixtures.playerTarget(1, OPPONENT, 8.0));
        AtomicLong clock = new AtomicLong();
        CombatController controller = new CombatController(body, clock::get);
        controller.start(duel(false), enabled());
        clock.set(1_000L);
        controller.onClientTick();
        clock.set(1_100L);
        controller.onClientTick();

        assertEquals(100, controller.tickGapMs());
        assertEquals(10, controller.tps(),
                "a 10 tps debug sample must be visible without changing the 20 tps logic");
    }

    @Test
    void playerSwingRaisesTheShieldAtFullHealth() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield");
        CombatTarget opponent = CombatFixtures.target(
                1,
                "minecraft:player",
                OPPONENT,
                3.6,
                true,
                false,
                false,
                true,
                true,
                20.0F,
                true,
                true,
                true,
                false,
                false,
                false,
                false,
                false);
        body.opponentTarget = opponent;
        body.targets = List.of(opponent);
        CombatController controller = controller(body);
        controller.start(duel(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.useItems >= 1);
    }

    @Test
    void successfulAttacksAreCountedInStats() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick(); // starting -> fighting
        controller.onClientTick();
        assertEquals(1, body.attacks);
        assertEquals(1, controller.status().stats().attacks());
        for (int tick = 0; tick < PveCombatPolicy.ATTACK_IFRAME_TICKS; tick++) {
            controller.onClientTick();
        }
        assertEquals(2, body.attacks, "the per-target i-frame must not block forever");
        assertEquals(2, controller.status().stats().attacks());
    }

    @Test
    void failedAttacksAndLostTargetsAreNotCounted() throws Exception {
        FakeBody body = new FakeBody();
        body.failAttack = true;
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, controller.status().stats().attacks());
        assertTrue(controller.isActive());

        body.failAttack = false;
        body.failAttackRuntime = true;
        controller.onClientTick();
        assertEquals(0, controller.status().stats().attacks());
        assertTrue(controller.isActive());

        body.failAttackRuntime = false;
        controller.onClientTick();
        assertEquals(1, body.attacks);
        assertEquals(1, controller.status().stats().attacks());
    }

    @Test
    void killStatsRecordTypeAndAcquisitionToDeathLatency() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.0));
        AtomicLong clock = new AtomicLong();
        CombatController controller = new CombatController(body, clock::get);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());

        clock.set(5_234);
        body.targets = List.of(deadZombie(1, 2.0));
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus done = controller.status();
        assertEquals(1, done.kills());
        assertEquals(1, done.stats().killsByType().get("minecraft:zombie"));
        assertEquals(5_234L, done.stats().lastKillMs());
        assertEquals(
                UUID.nameUUIDFromBytes("dead-1".getBytes()),
                controller.consumeLastKilledUuid());
        assertNull(controller.consumeLastKilledUuid());
    }

    @Test
    void statusCarriesTheEffectiveProfileAndStatsObject() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(CombatFixtures.target(1, ZOMBIE, 2.0));
        CombatController controller = controller(body);
        controller.start(
                pve(false, CombatTargetProfile.CREEPER), new CombatConfig(true, List.of(), true));
        controller.onClientTick();
        controller.onClientTick();
        CombatStatus status = controller.status();
        assertEquals("creeper", status.targetProfile());
        assertEquals(CombatStats.empty().killsByType(), status.stats().killsByType());
        assertNull(status.stats().lastKillMs());
    }

    private static CombatTarget blockingPlayer(int id, UUID uuid, double distance) {
        return CombatFixtures.target(
                id,
                "minecraft:player",
                uuid,
                distance,
                true,
                false,
                false,
                true,
                true,
                20.0F,
                true,
                true,
                false,
                true,
                false);
    }

    @Test
    void eatControllerRestoresThePreviousHotbarSlot() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:wooden_sword", 1),
                        CombatFixtures.foodSlot(1, "minecraft:rotten_flesh", 4, 0.8F)),
                List.of(),
                List.of());
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        EatController eat = new EatController(body, () -> 0L);
        assertEquals(ItemUseStatus.STARTED, eat.start(null, null).state());
        assertEquals(1, body.selectedSlot);
        assertEquals("minecraft:rotten_flesh", body.mainHandItem);

        body.food = 14;
        body.usingItem = false;
        body.useItemId = null;
        eat.onClientTick();
        assertEquals(ItemUseStatus.DONE, eat.status().state());
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:wooden_sword", body.mainHandItem);

        body.food = 10;
        EatController interrupted = new EatController(body, () -> 0L);
        interrupted.start(null, null);
        assertEquals(1, body.selectedSlot);
        interrupted.cancel("interrupted");
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:wooden_sword", body.mainHandItem);
    }

    @Test
    void externalFoodSlotDoesNotAttackAsFood() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:wooden_sword", 1),
                        CombatFixtures.foodSlot(1, "minecraft:rotten_flesh", 4, 0.8F)),
                List.of(),
                List.of());
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(zombie(1, 2.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_SWORD), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.attacks > 0);
        body.selectHotbar(1);
        body.attacks = 0;
        for (int tick = 0; tick < 16; tick++) {
            controller.onClientTick();
        }
        assertEquals("minecraft:wooden_sword", body.lastAttackItem);
        assertTrue(body.attacks > 0);
        assertEquals(0, body.selectedSlot);
    }

    @Test
    void noUsableWeaponSlotNeverAttacksWithFood() throws Exception {
        FakeBody body = new FakeBody();
        java.util.Map<Integer, String> items = new java.util.HashMap<>();
        for (int slot = 0; slot < 9; slot++) {
            items.put(slot, "minecraft:rotten_flesh");
        }
        body.inventory = CombatFixtures.inventory(1, items, "minecraft:shield");
        body.selectedSlot = 1;
        body.mainHandItem = "minecraft:rotten_flesh";
        body.targets = List.of(zombie(1, 2.4));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_SWORD), enabled());
        for (int tick = 0; tick < 20; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, body.attacks, "food must never be used as a weapon");
        assertNull(body.lastAttackItem);
    }

    @Test
    void safeToEatRejectsALiveTargetEvenInThePostShotWindow() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 10.0, 20),
                zombie(2, 5.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        controller.onClientTick();
        // Same skeleton stops drawing: this opens the 38-tick post-shot window.
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 10.0),
                zombie(2, 5.0));
        controller.onClientTick();
        controller.onClientTick();
        assertFalse(controller.safeToEat(), "a live target is never an eating window");
    }

    @Test
    void aNearZombieOutranksADistantVisibleSkeleton() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:wooden_sword"));
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 20.0),
                zombieAt(2, 0.0, 3.4));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_SWORD), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());

        body.targets = List.of(zombieAt(2, 0.0, 3.4));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());
    }

    @Test
    void combatStartPreemptsActiveAutoEatInsteadOfItemUseBusy() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:wooden_sword", 1),
                        CombatFixtures.foodSlot(1, "minecraft:rotten_flesh", 4, 0.8F)),
                List.of(),
                List.of());
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(zombie(1, 2.0));

        EatController eat = new EatController(body, () -> 0L);
        assertEquals(ItemUseStatus.STARTED, eat.start(null, null).state());
        assertTrue(eat.isActive());
        assertEquals(1, body.selectedSlot);
        // This is the exact old order: the attack start reached the item-use
        // gate while auto-eat was active and returned 409 item_use_busy.
        ClientException busy = assertThrows(
                ClientException.class,
                () -> LocalPlayerController.rejectActiveItemUse(eat));
        assertEquals("item_use_busy", busy.code());

        LocalPlayerController.preemptItemUseForCombat(eat);
        assertFalse(eat.isActive());
        assertDoesNotThrow(() -> LocalPlayerController.rejectActiveItemUse(eat));
        assertEquals(ItemUseStatus.INTERRUPTED, eat.status().state());
        assertEquals("combat_started", eat.status().error());
        assertFalse(body.usingItem);
        assertTrue(body.releases >= 1);
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:wooden_sword", body.mainHandItem);

        CombatController controller = controller(body);
        java.util.concurrent.atomic.AtomicLong clock =
                new java.util.concurrent.atomic.AtomicLong();
        controller = new CombatController(body, clock::get);
        controller.start(pveLoadout(CombatSpec.LOADOUT_SWORD), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:wooden_sword", body.lastAttackItem);
    }

    @Test
    void manualItemUseIsPreemptedByCombatStartToo() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:wooden_sword", 1),
                        CombatFixtures.foodSlot(1, "minecraft:rotten_flesh", 4, 0.8F)),
                List.of(),
                List.of());
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        EatController eat = new EatController(body, () -> 0L);
        assertEquals(ItemUseStatus.STARTED, eat.start(1, "minecraft:rotten_flesh").state());
        assertEquals(1, body.selectedSlot);

        // Manual /v1/item/use shares EatController with auto-eat; the chosen
        // policy is that combat preempts both rather than special-casing only
        // the auto path.
        LocalPlayerController.preemptItemUseForCombat(eat);
        assertFalse(eat.isActive());
        assertEquals("combat_started", eat.status().error());
        assertEquals(0, body.selectedSlot);
        assertEquals("minecraft:wooden_sword", body.mainHandItem);
    }

    @Test
    void consecutiveCombatStartsDoNotInheritAnActiveEat() throws Exception {
        FakeBody body = new FakeBody();
        body.food = 10;
        body.inventory = new InventorySnapshot(
                0,
                List.of(
                        new InventorySlot(0, "minecraft:wooden_sword", 1),
                        CombatFixtures.foodSlot(1, "minecraft:rotten_flesh", 4, 0.8F)),
                List.of(),
                List.of());
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(zombie(1, 2.0));
        EatController eat = new EatController(body, () -> 0L);
        for (int trial = 0; trial < 3; trial++) {
            assertEquals(ItemUseStatus.STARTED, eat.start(null, null).state());
            assertTrue(eat.isActive());
            LocalPlayerController.preemptItemUseForCombat(eat);
            assertFalse(eat.isActive());
            assertEquals(0, body.selectedSlot);
            body.attacks = 0;
            CombatController controller = controller(body);
            controller.start(pveLoadout(CombatSpec.LOADOUT_SWORD), enabled());
            controller.onClientTick();
            controller.onClientTick();
            assertTrue(body.attacks > 0, "trial " + trial + " did not attack");
            assertEquals("minecraft:wooden_sword", body.lastAttackItem);
            controller.stop();
        }
    }

    private static InventorySnapshot mixInventoryWithArrows(int arrowCount) {
        Map<Integer, String> items = new java.util.HashMap<>();
        items.put(0, "minecraft:wooden_sword");
        items.put(1, "minecraft:wooden_axe");
        items.put(2, "minecraft:bow");
        items.put(3, "minecraft:crossbow");
        items.put(4, "minecraft:arrow");
        for (int slot = 5; slot < 9; slot++) {
            items.put(slot, "minecraft:dirt");
        }
        List<InventorySlot> slots = new ArrayList<>(36);
        for (int slot = 0; slot < 36; slot++) {
            String item = items.get(slot);
            slots.add(item == null
                    ? InventorySlot.empty(slot)
                    : new InventorySlot(
                            slot, item, slot == 4 ? Math.max(1, arrowCount) : 1, false, false));
        }
        return new InventorySnapshot(
                0,
                slots,
                List.of(new InventorySlot(40, "minecraft:shield", 1)),
                List.of());
    }

    private static InventorySnapshot mixInventoryWithInfiniteArrows() {
        Map<Integer, String> items = new java.util.HashMap<>();
        items.put(0, "minecraft:wooden_sword");
        items.put(1, "minecraft:wooden_axe");
        items.put(2, "minecraft:bow");
        items.put(3, "minecraft:crossbow");
        items.put(4, "minecraft:arrow");
        for (int slot = 5; slot < 9; slot++) {
            items.put(slot, "minecraft:dirt");
        }
        return CombatFixtures.inventory(0, items, "minecraft:shield", Set.of(4));
    }

    private static InventorySnapshot mixInventory() {
        Map<Integer, String> items = new java.util.HashMap<>();
        items.put(0, "minecraft:wooden_sword");
        items.put(1, "minecraft:wooden_axe");
        items.put(2, "minecraft:bow");
        items.put(3, "minecraft:crossbow");
        items.put(4, "minecraft:arrow");
        for (int slot = 5; slot < 9; slot++) {
            items.put(slot, "minecraft:dirt");
        }
        return CombatFixtures.inventory(0, items, "minecraft:shield");
    }

    @Test
    void nearZombieImmediatelyUsesMeleeWithMixLoadout() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventory();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(
                CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 20.0),
                zombie(2, 4.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals("minecraft:zombie", controller.status().targetType());
        assertEquals("melee", controller.status().style());
        assertEquals(0, body.selectedSlot, "sword slot, not the bow");
        assertFalse(body.usingItem, "must not start the bow at 4 blocks");
    }

    @Test
    void skeletonRangedThenNearZombieRecomputesStyleAndCancelsDraw() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventory();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(CombatFixtures.rangedWeaponTarget(1, "minecraft:skeleton", 20.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }
        assertEquals("minecraft:skeleton", controller.status().targetType());
        assertEquals("ranged", controller.status().style());
        assertEquals(2, body.selectedSlot, "bow slot");
        assertTrue(body.useItems > 0, "far skeleton starts the draw");

        body.targets = List.of(zombie(2, 4.0));
        boolean switched = false;
        for (int tick = 0; tick < 2 && !switched; tick++) {
            controller.onClientTick();
            if ("minecraft:zombie".equals(controller.status().targetType())) {
                switched = true;
                // On the exact tick the near target is observed, style and the
                // held slot must already be MELEE, not the stale RANGED bow.
                assertEquals("melee", controller.status().style());
                assertEquals(0, body.selectedSlot, "the sword must be selected");
                assertFalse(body.usingItem, "the skeleton draw must be cancelled");
            }
        }
        assertTrue(switched, "the near zombie target must be observed");
        body.targets = List.of(zombie(2, 2.0));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks > 0, "the near zombie must be attacked");
    }


    // ------------------------------------------------------------------
    // C1a projectile prediction / evade / shield facing
    // ------------------------------------------------------------------

    @Test
    void incomingArrowTriggersALateralEvadeWithoutRaisingTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 6.0));
        body.inventory = swordAndShield();
        body.projectiles = List.of(arrow(0.0, 64.9, 6.0, 0.0, -0.05, -3.0));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, false);
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        tickIntoFight(controller);

        assertEquals(1, controller.pveFacts().incomingProjectiles().size());
        assertEquals(0.0F, body.lastForward, 1.0E-6);
        assertTrue(Math.abs(body.lastLeft) > 0.5F,
                "lateral strafe expected: plan=" + controller.pvePlan()
                        + " lastLeft=" + body.lastLeft + " lastForward=" + body.lastForward
                        + " useItems=" + body.useItems);
        assertEquals(0, body.useItems, "an evade must not raise the shield");
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
    }

    @Test
    void unsafeDodgeSpaceRaisesTheShieldAndFacesTheArrowSource() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 6.0));
        body.inventory = swordAndShield();
        // Deep-water/cliff/choke is folded into UNSAFE by the body probe.
        body.evadeSpace = ProjectileDefense.EvadeSpace.UNSAFE;
        body.blockOnUse = true;
        // Source is side-on (+X/+Z); the shield must turn there, not just at
        // the zombie target on +Z.
        body.projectiles = List.of(arrow(4.0, 64.9, 2.0, -2.5, -0.4, -1.2));
        CombatController controller = controller(body);
        controller.start(pve(true), enabled());
        tickIntoFight(controller);

        assertTrue(body.useItems >= 1, "no safe evade must raise the shield");
        assertTrue(body.usingShield);
        assertTrue(controller.pveFacts().incomingProjectile());
        assertTrue(body.lastLookX > 2.0F,
                "shield source X expected: plan=" + controller.pvePlan()
                        + " look=" + body.lastLookX + "," + body.lastLookZ);
        assertTrue(body.lastLookZ > 0.5F, "shield must face the projectile source Z");

        controller.onClientTick();
        assertEquals(1, body.useItems, "a blocking shield is held, not re-used");
        assertTrue(body.usingShield);
        assertTrue(controller.pveFacts().shieldUseTicks() >= 1,
                "the hold / warmup counter must advance every tick");
    }

    @Test
    void flagOffKeepsTheLegacyLinearParryAndSkipsPrediction() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 6.0));
        body.inventory = swordAndShield();
        body.projectiles = List.of(arrow(0.0, 64.9, 6.0, 0.0, -0.05, -3.0));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, false);
        body.projectileImpactTicks = 5.5;
        CombatController controller = controller(body);
        controller.start(pve(true), projectileConfig(false, 1));
        tickIntoFight(controller);

        assertTrue(controller.pveFacts().incomingProjectiles().isEmpty());
        assertTrue(body.useItems >= 1, "the legacy linear parry still raises");
    }

    @Test
    void unknownProjectileTypeDoesNotTriggerTheC1aDefense() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 6.0));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, false);
        body.projectiles = List.of(arrow("minecraft:fireball", 0.0, 64.9, 6.0, 0.0, 0.0, -3.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        tickIntoFight(controller);

        assertTrue(controller.pveFacts().incomingProjectiles().isEmpty());
        assertEquals(0, body.useItems);
        assertTrue(body.lastForward > 0.0F, "normal melee approach still runs");
    }

    @Test
    void chargedCritWindowIsNotInterruptedByANonLethalArrow() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.5));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.attackStrength = 1.0F;
        body.onGround = false;
        body.fallDistance = 1.0;
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, false);
        body.projectiles = List.of(arrow(0.0, 64.9, 6.0, 0.0, -0.05, -3.0));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        tickIntoFight(controller);
        for (int tick = 0; tick < 3 && body.attacks == 0; tick++) {
            controller.onClientTick();
        }

        assertEquals(1, controller.pveFacts().incomingProjectiles().size());
        assertTrue(body.attacks > 0, "the crit must land instead of evading");
    }

    @Test
    void lethalArrowOutranksACloserSnowballForShieldFacing() throws Exception {
        FakeBody body = new FakeBody();
        body.health = 5.0F;
        body.targets = List.of(zombie(1, 6.0));
        body.inventory = swordAndShield();
        body.blockOnUse = true;
        body.evadeSpace = ProjectileDefense.EvadeSpace.UNSAFE;
        body.projectiles = List.of(
                arrow("minecraft:snowball", -6.0, 64.9, 2.0, 3.0, -0.05, -1.0),
                arrow(6.0, 64.9, 2.0, -3.0, -0.05, -1.0));
        CombatController controller = controller(body);
        controller.start(pveNoRetreat(true), enabled());
        tickIntoFight(controller);

        assertEquals(2, controller.pveFacts().incomingProjectiles().size());
        assertTrue(body.useItems >= 1);
        assertTrue(body.lastLookX > 2.0F, "the lethal arrow source owns the guard");
    }

    @Test
    void latencyConfigMovesThePredictedImpactEarlier() throws Exception {
        FakeBody lowerLatency = new FakeBody();
        lowerLatency.targets = List.of(zombie(1, 6.0));
        lowerLatency.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        lowerLatency.projectiles = List.of(arrow(0.0, 64.9, 9.0, 0.0, -0.05, -3.0));
        lowerLatency.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, false);
        CombatController first = controller(lowerLatency);
        first.start(pve(false), projectileConfig(true, 0));
        tickIntoFight(first);
        double withoutLatency = first.pveFacts().projectileImpactTicks();

        FakeBody higherLatency = new FakeBody();
        higherLatency.targets = List.of(zombie(1, 6.0));
        higherLatency.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        higherLatency.projectiles = List.of(arrow(0.0, 64.9, 9.0, 0.0, -0.05, -3.0));
        higherLatency.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, false);
        CombatController second = controller(higherLatency);
        second.start(pve(false), projectileConfig(true, 3));
        tickIntoFight(second);
        double withLatency = second.pveFacts().projectileImpactTicks();

        assertTrue(withoutLatency >= 3.0, "the raw flight is ~3 ticks");
        assertTrue(withLatency <= withoutLatency - 2.0,
                "three one-way ticks must shift the estimate earlier");
    }

    // ------------------------------------------------------------------
    // L2 PvP duel fixes: draw fallback / C1a defense / axe ROI / pre-raise
    // ------------------------------------------------------------------

    @Test
    void duelRepeatedDrawBlockFallsBackToMeleeImmediately() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithInfiniteArrows();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(CombatFixtures.duelPlayerFacts(
                1, OPPONENT, 8.0, false, false, 0.0F, false, false, false, 0.3));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }

        assertEquals("melee", controller.status().style(),
                "a repeated blocked draw must not stay RANGED for 7 seconds");
        assertTrue(controller.drawBlockedCount() >= 2,
                "draw_blocked_count=" + controller.drawBlockedCount());
        assertEquals("draw_blocked_repeated", controller.drawFallbackReason());
        assertEquals("minecraft:wooden_sword", controller.status().weapon());
        assertEquals(0, controller.status().stats().rangedShots());
        assertTrue(controller.status().stats().styleSwitches() <= 3,
                "style_switches=" + controller.status().stats().styleSwitches());
    }

    @Test
    void drawFallbackTelemetryRecordsCountAndReason() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventoryWithInfiniteArrows();
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:wooden_sword";
        body.targets = List.of(CombatFixtures.duelPlayerFacts(
                1, OPPONENT, 8.0, false, false, 0.0F, false, false, false, 0.3));
        List<CombatStyleTelemetry.Event> events = new ArrayList<>();
        AtomicLong clock = new AtomicLong();
        CombatController controller = new CombatController(
                body, clock::get, CombatDiagnostics.NONE, events::add);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 10; tick++) {
            controller.onClientTick();
        }

        CombatStyleTelemetry.Event fallback = events.stream()
                .filter(event -> "draw_fallback".equals(event.kind()))
                .findFirst()
                .orElseThrow();
        assertEquals(2, fallback.drawBlockedCount());
        assertEquals("draw_blocked_repeated", fallback.fallbackReason());
        var json = fallback.toJson();
        assertEquals(2, json.get("draw_blocked_count").getAsInt());
        assertEquals("draw_blocked_repeated", json.get("fallback_reason").getAsString());
    }

    @Test
    void duelIncomingArrowEvadesLaterallyWithoutRaisingTheShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.targets = List.of(CombatFixtures.playerTarget(1, OPPONENT, 6.0));
        body.projectiles = List.of(arrow(0.0, 64.9, 6.0, 0.0, -0.05, -3.0));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, false);
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        controller.onClientTick();
        controller.onClientTick();

        assertEquals(1, controller.lastDuelProjectiles().size(),
                "the duel path must run the C1a projectile scan");
        assertTrue(controller.lastDuelProjectileDecision().evading());
        assertEquals(0, body.useItems, "an evade must not raise the shield");
        assertTrue(Math.abs(body.lastLeft) > 0.5F,
                "lateral strafe expected: lastLeft=" + body.lastLeft
                        + " decision=" + controller.lastDuelProjectileDecision());
    }

    @Test
    void duelUnsafeDodgeSpaceRaisesTheShieldAndFacesTheArrowSource() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = swordAndShield();
        body.blockOnUse = true;
        body.targets = List.of(CombatFixtures.playerTarget(1, OPPONENT, 6.0));
        body.evadeSpace = ProjectileDefense.EvadeSpace.UNSAFE;
        // Side-on incoming arrow (+X); the shield must turn there, not just at
        // the duel target on +Z.
        body.projectiles = List.of(arrow(6.0, 64.9, 0.0, -3.0, -0.05, 0.0));
        CombatController controller = controller(body);
        controller.start(duel(true), enabled());
        controller.onClientTick();
        controller.onClientTick();

        assertTrue(controller.lastDuelProjectileDecision().shielding(),
                "decision=" + controller.lastDuelProjectileDecision());
        assertTrue(body.useItems >= 1, "no safe evade must raise the shield");
        assertTrue(body.usingShield);
        assertTrue(body.lastLookX > 2.0F,
                "shield must face the projectile source X, look=" + body.lastLookX);
    }

    @Test
    void duelAutoStartPreRaisesAgainstAHeldCrossbow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = swordAndShield();
        body.targets = List.of(CombatFixtures.duelPlayerFacts(
                1, OPPONENT, 10.0, false, false, 0.0F, true, false, true, 0.1));
        CombatController controller = controller(body);
        controller.start(duel(true), enabled());
        controller.onClientTick();
        controller.onClientTick();

        assertTrue(body.useItems >= 1,
                "a held/aiming crossbow at duel start must pre-raise the shield");
        assertTrue(body.usingShield);
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
    }

    @Test
    void safeCombatGapReleasesTheShieldForAutoEat() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = swordAndShield();
        body.targets = List.of(CombatFixtures.drawingRangedPlayer(
                1, OPPONENT, 20.0, 20));
        CombatController controller = controller(body);
        controller.start(duel(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.usingShield, "late-draw guard must own the shield first");
        assertTrue(controller.safeToEat(), "20 blocks is outside the eat threat radius");
        assertTrue(controller.autoEatUseBusy());
        assertEquals("shield", controller.autoEatUseOwner());

        assertTrue(controller.prepareForEat());
        assertFalse(body.usingShield, "the safe-gap eat edge releases the shield");
        assertFalse(controller.autoEatUseBusy());
    }

    @Test
    void autoEatNeverCancelsALiveDuelDraw() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:bow",
                        2, "minecraft:arrow"));
        body.selectedSlot = 0;
        body.mainHandItem = "minecraft:iron_sword";
        body.targets = List.of(CombatFixtures.duelPlayerFacts(
                1, OPPONENT, 10.0, false, false, 0.0F, false, false, false, 0.1));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());

        boolean drawing = false;
        for (int tick = 0; tick < 20 && controller.isActive(); tick++) {
            controller.onClientTick();
            if (body.usingItem && "minecraft:bow".equals(body.useItemId)) {
                drawing = true;
                break;
            }
        }
        assertTrue(drawing, "the duel must start a bow draw at ten blocks");
        int releases = body.releases;

        assertTrue(controller.autoEatUseBusy());
        assertFalse(controller.safeToEat(),
                "a live draw is an attack window, not an eating gap");
        assertFalse(controller.prepareForEat(),
                "auto-eat must defer instead of cancelling the draw");
        assertEquals("ranged_draw", controller.autoEatDefer());
        assertTrue(body.usingItem, "the draw must survive prepareForEat");
        assertEquals(releases, body.releases, "no release may be issued for a meal");
        assertNull(controller.drawCancelReason());
    }

    @Test
    void sprintingDuelReleasesSprintBeforeTheCritJump() throws Exception {
        FakeBody body = new FakeBody();
        body.sprinting = true;
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, true, true);
        CombatTarget opponent = CombatFixtures.duelPlayerFacts(
                1, OPPONENT, 2.6, false, false, 0.0F, false, false, false, 0.1);
        body.targets = List.of(opponent);
        body.freshTargets.put(1, opponent);
        CombatController controller = controller(body);
        controller.start(duel(false), executionEnabled());

        boolean jumped = false;
        for (int tick = 0; tick < 8 && controller.isActive(); tick++) {
            controller.onClientTick();
            if (body.lastJump) {
                jumped = true;
                break;
            }
        }
        assertTrue(jumped, "a sprinting charged duel must start the crit jump");
        assertFalse(body.lastSprint,
                "the crit jump tick must release sprint so the hit can crit");

        // Simulate the falling window the jump opens: the held swing must be
        // spent as the real (non-sprint) crit instead of being lost.
        body.sprinting = false;
        body.onGround = false;
        body.fallDistance = 0.5;
        int attacksBefore = body.attacks;
        controller.onClientTick();
        assertTrue(body.attacks > attacksBefore,
                "the falling window must produce the held crit swing");
        assertFalse(body.sprintAtAttack, "a crit hit must not be a sprint attack");
    }

    @Test
    void highArmorAloneDoesNotSelectTheAxe() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(CombatFixtures.duelPlayerFacts(
                1, OPPONENT, 2.0, false, false, 20.0F, false, false, false, 0.1));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 6; tick++) {
            controller.onClientTick();
        }

        assertEquals("melee", controller.status().style(),
                "armor alone is not a shield-break reason: facts=" + controller.tickFacts());
        assertEquals("minecraft:iron_sword", controller.status().weapon());
        assertTrue(body.attacks > 0, "the sword must keep using the attack window");
        assertEquals("minecraft:iron_sword", body.lastAttackItem);
        assertFalse(controller.axeEligible());
    }

    @Test
    void axeIsStableWhileTheShieldIsOnlyHeldAndTheBlockFlagFlickers() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(CombatFixtures.duelPlayerFacts(
                1, OPPONENT, 2.0, true, true, 0.0F, false, false, false, 0.1));
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 24; tick++) {
            // Two-tick scan interval: toggle every two ticks so both states are
            // sampled, just like a live opponent pulsing the shield.
            boolean blocking = (tick / 2) % 2 == 0;
            body.targets = List.of(CombatFixtures.duelPlayerFacts(
                    1, OPPONENT, 2.0, blocking, true, 0.0F, false, false, false, 0.1));
            controller.onClientTick();
        }

        assertEquals("axe", controller.status().style(),
                "a held shield must keep AXE selected across isBlocking pulses");
        assertTrue(controller.status().stats().styleSwitches() <= 2,
                "style_switches=" + controller.status().stats().styleSwitches());
    }

    @Test
    void axeNoHitWindowFallsBackToSwordAndLatchesMelee() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(blockingPlayer(1, OPPONENT, 2.0));
        body.failAttack = true;
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 40; tick++) {
            controller.onClientTick();
        }

        assertEquals("melee", controller.status().style(),
                "0 axe hits must not keep churning the axe style");
        assertEquals("minecraft:iron_sword", controller.status().weapon());
        assertEquals("axe_no_hit", controller.axeFallbackReason());
    }

    @Test
    void axeTwoLandedSwingsWithoutBenefitFallBack() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:iron_axe"));
        body.targets = List.of(blockingPlayer(1, OPPONENT, 2.0));
        // Two real axe swings, then no further hit so the ROI window can run
        // without the fake body attacking every tick (unlike vanilla cooldown).
        body.attackLimit = 2;
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < 40; tick++) {
            controller.onClientTick();
        }

        assertEquals("melee", controller.status().style());
        assertEquals("minecraft:iron_sword", controller.status().weapon());
        assertEquals("axe_no_benefit", controller.axeFallbackReason());
    }

    // ------------------------------------------------------------------
    // C1b execution: sticky strafe, crit window and hit validation
    // ------------------------------------------------------------------

    @Test
    void flagOffKeepsLegacyStrafeAndSkipsHitValidation() throws Exception {
        FakeBody body = new FakeBody();
        body.onGround = false;
        body.fallDistance = 1.0;
        body.targets = List.of(zombie(1, 2.85));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        tickIntoFight(controller);
        assertTrue(body.attacks >= 1, "flag off must not need a fresh target read");
        assertNull(controller.hitValidationReason());
        assertTrue(body.lastLeft > 0.0F);
        for (int tick = 0; tick < 45; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.lastLeft < 0.0F,
                "flag off must keep the periodic legacy side flip: lastLeft=" + body.lastLeft);
    }

    @Test
    void combatExecutionHoldsTheMeleeOrbitSide() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.85));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, true);
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);
        assertTrue(body.lastLeft > 0.0F);
        assertEquals(1, controller.combatStrafeDirection());
        for (int tick = 0; tick < 55; tick++) {
            controller.onClientTick();
            assertTrue(body.lastLeft > 0.0F,
                    "sticky side flipped at tick " + tick + ": " + body.lastLeft);
            assertEquals(1, controller.combatStrafeDirection());
        }
    }

    @Test
    void combatExecutionRefusesTheUnsafeLateralCellUntilCommitExpires() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.85));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, false, false, true);
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);
        assertEquals(1, controller.combatStrafeDirection());

        // The left lane becomes a cliff/choke; the bot must stop the lateral
        // input first instead of stepping into it or mirroring immediately.
        body.evadeSpace = new ProjectileDefense.EvadeSpace(false, true, false, true);
        controller.onClientTick();
        assertEquals(0.0F, body.lastLeft, 1.0E-6);
        controller.onClientTick();
        assertEquals(0.0F, body.lastLeft, 1.0E-6);

        for (int tick = 0; tick < 12; tick++) {
            controller.onClientTick();
        }
        assertEquals(-1, controller.combatStrafeDirection());
        assertTrue(body.lastLeft < 0.0F, "the safe right side must be used after commit");
    }

    @Test
    void combatExecutionDoesNotOrbitInRangedStyle() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = mixInventory();
        body.targets = List.of(zombie(1, 9.0));
        CombatController controller = controller(body);
        controller.start(pveLoadout(CombatSpec.LOADOUT_AUTO), executionEnabled());
        for (int tick = 0; tick < 12; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals("ranged", controller.status().style());
        assertEquals(0, controller.combatStrafeDirection(),
                "ranged style must not inherit a melee orbit side");
    }

    @Test
    void combatExecutionBlocksAStaleOutOfReachSwing() throws Exception {
        FakeBody body = new FakeBody();
        body.onGround = false;
        body.fallDistance = 1.0;
        body.targets = List.of(zombie(1, 2.8));
        body.freshTargets.put(1, zombie(1, 3.5));
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);
        assertEquals(0, body.attacks);
        assertEquals("out_of_reach", controller.hitValidationReason());
    }

    @Test
    void combatExecutionBlocksNoLosAndMovedTargets() throws Exception {
        FakeBody noLos = new FakeBody();
        noLos.onGround = false;
        noLos.fallDistance = 1.0;
        noLos.targets = List.of(zombie(1, 2.8));
        noLos.freshTargets.put(1, zombieWithLos(1, 2.8, false));
        CombatController noLosController = controller(noLos);
        noLosController.start(pve(false), executionEnabled());
        tickIntoFight(noLosController);
        assertEquals(0, noLos.attacks);
        assertEquals("no_los", noLosController.hitValidationReason());

        FakeBody moved = new FakeBody();
        moved.onGround = false;
        moved.fallDistance = 1.0;
        moved.targets = List.of(zombie(1, 2.8));
        moved.freshTargets.put(1, zombie(2, 2.8));
        CombatController movedController = controller(moved);
        movedController.start(pve(false), executionEnabled());
        tickIntoFight(movedController);
        assertEquals(0, moved.attacks);
        assertEquals("target_moved", movedController.hitValidationReason());
    }

    @Test
    void combatExecutionUsesTheBoundedLatencyProjection() throws Exception {
        FakeBody body = new FakeBody();
        body.onGround = false;
        body.fallDistance = 1.0;
        body.serverLagTicks = 3;
        body.targets = List.of(zombie(1, 2.8));
        body.freshTargets.put(1, zombieMoving(1, 2.8, 0.5));
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);
        assertEquals(0, body.attacks);
        assertEquals("target_moved", controller.hitValidationReason());

        FakeBody lowLatency = new FakeBody();
        lowLatency.onGround = false;
        lowLatency.fallDistance = 1.0;
        lowLatency.serverLagTicks = 0;
        lowLatency.targets = List.of(zombie(1, 2.8));
        lowLatency.freshTargets.put(1, zombieMoving(1, 2.8, 0.5));
        CombatController lowLatencyController = controller(lowLatency);
        lowLatencyController.start(pve(false), executionEnabled());
        tickIntoFight(lowLatencyController);
        assertTrue(lowLatency.attacks >= 1);
        assertEquals("ok", lowLatencyController.hitValidationReason());
    }

    @Test
    void combatExecutionAllowsAFreshLegalSwing() throws Exception {
        FakeBody body = new FakeBody();
        body.onGround = false;
        body.fallDistance = 1.0;
        body.targets = List.of(zombie(1, 2.8));
        body.freshTargets.put(1, zombie(1, 2.8));
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);
        assertTrue(body.attacks >= 1);
        assertEquals("ok", controller.hitValidationReason());
    }

    @Test
    void critJumpHoldsTheChargedSwingUntilFalling() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.85));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, true);
        body.freshTargets.put(1, zombie(1, 2.85));
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);

        assertTrue(
                controller.tickFacts().jumpRequested(),
                "a legal crit jump should start: facts=" + controller.pveFacts()
                        + " plan=" + controller.pvePlan()
                        + " tick=" + controller.tickFacts());
        assertEquals(0, body.attacks, "the jump tick must not spend the charged swing");
        assertTrue(body.lastJump);

        body.onGround = false;
        body.fallDistance = 0.0;
        controller.onClientTick();
        assertEquals(0, body.attacks, "the ascent must not spend a non-crit swing");
        assertFalse(body.lastJump, "the jump bit is one-shot");
        assertFalse(body.lastSprint, "sprinting would cancel the crit");

        body.fallDistance = 0.5;
        controller.onClientTick();
        assertEquals(1, body.attacks, "the falling window spends the crit");
        assertFalse(body.sprintAtAttack, "the falling crit must not sprint");
        assertEquals("ok", controller.hitValidationReason());
    }

    @Test
    void critJumpIsNotRequestedWithoutHeadroom() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.85));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, false);
        body.freshTargets.put(1, zombie(1, 2.85));
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);

        assertFalse(controller.tickFacts().jumpRequested());
        assertEquals(1, body.attacks, "no headroom means a legal grounded swing instead of a jump");
        assertTrue(body.sprintAtAttack);
    }

    @Test
    void critJumpAbortsWhenTheTargetLeavesTheCritBand() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.85));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, true);
        body.freshTargets.put(1, zombie(1, 2.85));
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);
        assertTrue(controller.tickFacts().jumpRequested());

        body.onGround = false;
        body.fallDistance = 0.0;
        body.targets = List.of(zombie(1, 3.15));
        body.freshTargets.put(1, zombie(1, 3.15));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(1, body.attacks,
                "outside the crit band the charged swing must be used, not held forever");
        assertTrue(body.sprintAtAttack);
    }

    @Test
    void critJumpFallsBackWhenTheBodyNeverLeavesTheGround() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.85));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, true);
        body.freshTargets.put(1, zombie(1, 2.85));
        CombatController controller = controller(body);
        controller.start(pve(false), executionEnabled());
        tickIntoFight(controller);
        assertTrue(controller.tickFacts().jumpRequested());
        assertEquals(0, body.attacks);

        // The fake body never simulates the hop. After at most one retry tick
        // the latch must be dropped and the grounded swing must land.
        for (int tick = 0; tick < 3 && body.attacks == 0; tick++) {
            controller.onClientTick();
        }
        assertTrue(
                body.attacks >= 1,
                "a blocked jump must not starve the attack: plan=" + controller.pvePlan()
                        + " tick=" + controller.tickFacts() + " lastJump=" + body.lastJump);
        assertFalse(body.lastJump);
    }

    @Test
    void flagOffStillSpendsTheSwingDuringTheJumpAscent() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 2.85));
        body.inventory = CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, true);
        CombatController controller = controller(body);
        controller.start(pve(false), enabled());
        tickIntoFight(controller);
        assertTrue(controller.tickFacts().jumpRequested(),
                "flag off should still request the legacy jump: facts="
                        + controller.pveFacts() + " plan=" + controller.pvePlan()
                        + " tick=" + controller.tickFacts());
        assertEquals(0, body.attacks);

        body.onGround = false;
        body.fallDistance = 0.0;
        controller.onClientTick();
        assertEquals(1, body.attacks,
                "pre-C1b behaviour spends the ascent swing instead of holding");
        assertTrue(body.sprintAtAttack);
    }

    @Test
    void duelCritJumpAlsoHoldsUntilFalling() throws Exception {
        FakeBody body = new FakeBody();
        body.opponentTarget = CombatFixtures.playerTarget(1, OPPONENT, 2.8);
        body.targets = List.of(body.opponentTarget);
        body.freshTargets.put(1, body.opponentTarget);
        body.evadeSpace = new ProjectileDefense.EvadeSpace(true, true, false, true);
        CombatController controller = controller(body);
        controller.start(duel(false), executionEnabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(controller.tickFacts().jumpRequested(), "duel crit jump expected");
        assertEquals(0, body.attacks);

        body.onGround = false;
        body.fallDistance = 0.0;
        controller.onClientTick();
        assertEquals(0, body.attacks, "duel ascent must also hold the swing");
        body.fallDistance = 0.5;
        controller.onClientTick();
        assertEquals(1, body.attacks);
        assertFalse(body.sprintAtAttack);
    }

    @Test
    void duelCombatExecutionValidatesTheFreshTarget() throws Exception {
        FakeBody body = new FakeBody();
        body.onGround = false;
        body.fallDistance = 1.0;
        body.opponentTarget = CombatFixtures.playerTarget(1, OPPONENT, 2.8);
        body.targets = List.of(body.opponentTarget);
        CombatController controller = controller(body);
        controller.start(duel(false), executionEnabled());
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(0, body.attacks, "a missing fresh read must fail closed");
        assertEquals("target_moved", controller.hitValidationReason());

        body.freshTargets.put(1, body.opponentTarget);
        controller.onClientTick();
        assertTrue(body.attacks >= 1);
        assertEquals("ok", controller.hitValidationReason());
    }

    private static void tickIntoFight(CombatController controller) {
        for (int tick = 0; tick < 8 && controller.isActive()
                && !CombatStatus.FIGHTING.equals(controller.status().state()); tick++) {
            controller.onClientTick();
        }
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        // The tick that acquires the target only enters FIGHTING; the next one
        // builds the first CombatFacts and applies a plan.
        if (controller.isActive()) {
            controller.onClientTick();
        }
        assertNotNull(controller.pveFacts(), "the first PvE decision tick must run");
    }

    private static CombatBody.ProjectileSnapshot arrow(
            double x, double y, double z, double vx, double vy, double vz) {
        return arrow("minecraft:arrow", x, y, z, vx, vy, vz);
    }

    private static CombatBody.ProjectileSnapshot arrow(
            String type, double x, double y, double z, double vx, double vy, double vz) {
        return new CombatBody.ProjectileSnapshot(type, x, y, z, vx, vy, vz, null, false);
    }

    private static CombatConfig projectileConfig(boolean defense, int latency) {
        return new CombatConfig(
                true,
                List.of(OPPONENT),
                true,
                true,
                false,
                true,
                true,
                TemporaryAggroTracker.DEFAULT_WINDOW_TICKS,
                true,
                16,
                20,
                defense,
                latency);
    }

    private static InventorySnapshot swordAndShield() {
        return CombatFixtures.inventory(
                0,
                Map.of(0, "minecraft:iron_sword", 1, "minecraft:shield"),
                "minecraft:shield");
    }

    @Test
    void attachToTheSameRevengeOpponentReusesTheActiveDuel() throws Exception {
        FakeBody body = duelBody();
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());

        CombatStatus attached = controller.attachToDuel(revenge(OPPONENT));

        assertNotNull(attached);
        assertTrue(attached.attached());
        assertEquals("api", attached.duelSource());
        assertEquals(CombatStatus.STARTING, attached.state());
    }

    @Test
    void revengeAuthorizationRejectsANonPersistedKiller() throws Exception {
        FakeBody body = duelBody();
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        controller.stop("test");
        body.opponentTarget = CombatFixtures.playerTarget(2, THIRD_PARTY, 2.0);
        body.targets = List.of(body.opponentTarget);

        ClientException rejected = assertThrows(
                ClientException.class,
                () -> controller.start(revenge(THIRD_PARTY), enabled()));

        assertEquals("revenge_target_mismatch", rejected.code());
    }

    @Test
    void trulyProgresslessDuelUsesItsOwnStallReason() throws Exception {
        FakeBody body = duelBody();
        body.attackStrength = 0.0F;
        CombatController controller = controller(body);
        controller.start(duel(false), enabled());
        for (int tick = 0; tick < CombatController.AUTO_PVE_STALL_TICKS + 2; tick++) {
            controller.onClientTick();
            if (!controller.isActive()) {
                break;
            }
        }
        assertFalse(controller.isActive());
        assertEquals("duel_stalled", controller.status().stopReason());
    }

    private static CombatSpec revenge(UUID opponent) {
        return new CombatSpec(
                "duel",
                0,
                64,
                null,
                "auto",
                true,
                opponent,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_AUTO,
                CombatOutputMode.AUTO_ID,
                true);
    }

    private static CombatSpec pveNoRetreat(boolean shield) {
        return new CombatSpec("pve", 30_000, 16, 0.0, "auto", shield, null);
    }

    private static CombatController controller(FakeBody body) {
        AtomicLong clock = new AtomicLong();
        return new CombatController(body, clock::get);
    }

    private static CombatSpec pve(boolean shield) {
        return new CombatSpec("pve", 30_000, 16, 6.0, "auto", shield, null);
    }

    private static CombatSpec pveWeapon(String weapon) {
        return new CombatSpec("pve", 30_000, 16, 6.0, weapon, false, null);
    }

    private static CombatSpec pveStyle(String style) {
        return new CombatSpec(
                "pve",
                30_000,
                16,
                6.0,
                "auto",
                false,
                null,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                style);
    }

    private static CombatSpec pveLoadout(String loadout) {
        return new CombatSpec(
                "pve",
                30_000,
                16,
                6.0,
                "auto",
                false,
                null,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                loadout);
    }

    private static CombatSpec pveLoadoutShield(String loadout) {
        return new CombatSpec(
                "pve",
                30_000,
                16,
                6.0,
                "auto",
                true,
                null,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                loadout);
    }

    private static CombatSpec pveLoadoutWithItem(String loadout, String weaponItem) {
        return new CombatSpec(
                "pve",
                30_000,
                16,
                6.0,
                "auto",
                false,
                null,
                CombatTargetProfile.HOSTILE,
                weaponItem,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                loadout);
    }

    private static CombatSpec duelLoadout(String loadout) {
        return new CombatSpec(
                "duel",
                30_000,
                16,
                null,
                "auto",
                false,
                OPPONENT,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                loadout);
    }

    private static CombatTarget zombieWithoutLos(int id, double distance) {
        return CombatFixtures.target(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("no-los-zombie-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                20.0F,
                distance <= 3.0,
                false,
                false,
                false,
                false,
                false,
                false);
    }

    private static CombatTarget blockingZombie(int id, double distance) {
        return CombatFixtures.target(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("blocking-zombie-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                20.0F,
                distance <= 3.0,
                true,
                false,
                true,
                false,
                false,
                false);
    }

    private static CombatSpec duel(boolean shield) {
        return new CombatSpec("duel", 30_000, 16, null, "auto", shield, OPPONENT);
    }

    private static CombatConfig duelBlockHitConfig(boolean blockHit) {
        return new CombatConfig(
                true,
                List.of(OPPONENT),
                false,
                false,
                false,
                false,
                false,
                TemporaryAggroTracker.DEFAULT_WINDOW_TICKS,
                false,
                16,
                20,
                true,
                0,
                false,
                true,
                false,
                false,
                false,
                10,
                12,
                8,
                15,
                true,
                false,
                false,
                blockHit,
                false,
                false);
    }

    private static CombatSpec duelStyle(String style) {
        return new CombatSpec(
                "duel",
                30_000,
                16,
                null,
                "auto",
                false,
                OPPONENT,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                style,
                CombatSpec.LOADOUT_AUTO);
    }

    private static CombatConfig enabled() {
        return new CombatConfig(true, List.of(OPPONENT));
    }

    private static CombatConfig executionEnabled() {
        return new CombatConfig(
                true,
                List.of(OPPONENT),
                true,
                true,
                false,
                true,
                true,
                TemporaryAggroTracker.DEFAULT_WINDOW_TICKS,
                true,
                16,
                20,
                true,
                ProjectilePredictor.DEFAULT_LATENCY_TICKS,
                true);
    }

    private static CombatTarget zombieWithLos(int id, double distance, boolean hasLos) {
        return CombatFixtures.target(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("target-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                10.0F,
                distance <= 3.0,
                hasLos,
                false,
                false,
                false);
    }

    private static CombatTarget zombieMoving(int id, double distance, double velocityZ) {
        return new CombatTarget(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("target-" + id).getBytes()),
                0.0,
                0.0,
                distance,
                distance,
                10.0F,
                true,
                distance <= 3.0,
                true,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.23,
                0.0,
                0.0,
                velocityZ,
                false,
                false,
                0.6,
                1.8,
                false,
                false,
                0.0F);
    }

    private static CombatConfig disabled() {
        return new CombatConfig(false, List.of());
    }

    private static FakeBody duelBody() {
        FakeBody body = new FakeBody();
        body.opponentTarget = CombatFixtures.playerTarget(1, OPPONENT, 2.0);
        body.targets = List.of(body.opponentTarget);
        return body;
    }

    private static CombatTarget zombie(int id, double distance) {
        return CombatFixtures.target(id, ZOMBIE, distance);
    }

    private static CombatTarget zombieHealth(int id, double distance, float health) {
        return CombatFixtures.target(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("zombie-health-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                health,
                distance <= 3.0,
                true,
                false,
                false,
                false,
                false,
                false);
    }

    private static CombatTarget zombieAt(int id, double relativeX, double relativeZ) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("zombie-at-" + id).getBytes()),
                relativeX,
                0.0,
                relativeZ,
                distance,
                10.0F,
                true,
                true,
                true,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false);
    }

    private static CombatTarget followingZombieAt(int id, double relativeX, double relativeZ) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("following-zombie-at-" + id).getBytes()),
                relativeX,
                0.0,
                relativeZ,
                distance,
                10.0F,
                true,
                true,
                true,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.23);
    }

    private static CombatTarget fastZombieAt(int id, double relativeX, double relativeZ) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("fast-zombie-at-" + id).getBytes()),
                relativeX,
                0.0,
                relativeZ,
                distance,
                10.0F,
                true,
                true,
                true,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.3);
    }

    private static CombatTarget deadZombie(int id, double relativeX, double relativeZ) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("dead-zombie-" + id).getBytes()),
                relativeX,
                0.0,
                relativeZ,
                distance,
                0.0F,
                false,
                false,
                true,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.0);
    }

    private static CombatTarget deadCreeper(int id, double relativeX, double relativeZ) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                id,
                "minecraft:creeper",
                UUID.nameUUIDFromBytes(("dead-creeper-" + id).getBytes()),
                relativeX,
                0.0,
                relativeZ,
                distance,
                0.0F,
                false,
                false,
                true,
                false,
                true,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.25);
    }

    private static CombatTarget creeperAt(
            int id, double relativeX, double relativeZ, float swell, int fuseTicks) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                id,
                "minecraft:creeper",
                UUID.nameUUIDFromBytes(("creeper-at-" + id).getBytes()),
                relativeX,
                0.0,
                relativeZ,
                distance,
                20.0F,
                true,
                distance <= 3.0,
                true,
                false,
                true,
                true,
                false,
                false,
                false,
                swell > 0.0F,
                false,
                false,
                false,
                0,
                false,
                swell,
                fuseTicks,
                false,
                0.25);
    }

    private static CombatTarget swingingZombie(int id, double distance) {
        return CombatFixtures.target(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("swinging-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                20.0F,
                distance <= 3.0,
                true,
                true,
                false,
                false,
                false,
                false,
                false);
    }

    private static CombatTarget creeper(int id, double distance) {
        return CombatFixtures.target(
                id,
                "minecraft:creeper",
                UUID.nameUUIDFromBytes(("creeper-" + id).getBytes()),
                distance,
                false,
                true,
                true,
                false,
                true,
                20.0F,
                distance <= 3.0,
                true,
                false,
                false,
                false);
    }

    private static CombatTarget playerTargetHealth(
            int id, double distance, float health) {
        return CombatFixtures.target(
                id,
                "minecraft:player",
                OPPONENT,
                distance,
                true,
                false,
                false,
                true,
                true,
                health,
                distance <= 3.0,
                true,
                false,
                false,
                false,
                false,
                false);
    }

    private static CombatTarget playerTarget(
            int id, UUID uuid, double distance, boolean creative, boolean spectator) {
        return playerTarget(id, uuid, distance, creative, spectator, false);
    }

    private static CombatTarget playerTarget(
            int id,
            UUID uuid,
            double distance,
            boolean creative,
            boolean spectator,
            boolean blocking) {
        return CombatFixtures.target(
                id,
                "minecraft:player",
                uuid,
                distance,
                true,
                false,
                false,
                true,
                true,
                20.0F,
                distance <= 3.0,
                true,
                false,
                blocking,
                false,
                creative,
                spectator);
    }

    private static CombatSpec pve(boolean shield, CombatTargetProfile profile) {
        return CombatSpec.pve(30_000, 16, 6.0, "auto", shield, profile, null);
    }

    private static CombatSpec pve(
            boolean shield, CombatTargetProfile profile, String weaponItem) {
        return CombatSpec.pve(30_000, 16, 6.0, "auto", shield, profile, weaponItem);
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

    private static CombatTarget deadAnimal(int id, String type, double distance) {
        return CombatFixtures.target(
                id,
                type,
                UUID.nameUUIDFromBytes(("dead-passive-" + id).getBytes()),
                distance,
                false,
                false,
                false,
                false,
                false,
                0.0F,
                true,
                true,
                false,
                false,
                false);
    }

    private static CombatTarget deadZombie(int id, double distance) {
        return CombatFixtures.target(
                id,
                ZOMBIE,
                UUID.nameUUIDFromBytes(("dead-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                false,
                0.0F,
                true,
                true,
                false,
                false,
                false);
    }

    private static CombatTarget deadPlayer(int id, UUID uuid, double distance) {
        return CombatFixtures.target(
                id,
                "minecraft:player",
                uuid,
                distance,
                true,
                false,
                false,
                true,
                false,
                0.0F,
                true,
                true,
                false,
                false,
                false);
    }

    private static CombatController controller(FakeBody body, CombatUseLock useLock) {
        AtomicLong clock = new AtomicLong();
        return new CombatController(
                body,
                clock::get,
                CombatDiagnostics.NONE,
                CombatStyleTelemetry.NONE,
                useLock);
    }

    @Test
    void pveTickClearsAStaleUseLockFromTheBodyState() throws Exception {
        FakeBody body = new FakeBody();
        body.targets = List.of(zombie(1, 10.0));
        CombatUseLock useLock = new CombatUseLock();
        assertTrue(useLock.acquire(CombatUseLock.Owner.RANGED, 1, "stale"));
        CombatController controller = controller(body, useLock);
        controller.start(pve(false), enabled());
        controller.onClientTick();
        assertEquals(
                CombatUseLock.Owner.NONE,
                useLock.owner(),
                "a body that is not using an item must clear the stale owner");
    }

    @Test
    void pveShieldAndBowNeverOverlapAndShieldReleaseOnlyReleasesShield() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:bow",
                        2, "minecraft:arrow"),
                "minecraft:shield");
        body.targets = List.of(
                CombatFixtures.drawingRangedTarget(1, "minecraft:skeleton", 12.0, 20));
        CombatUseLock useLock = new CombatUseLock();
        CombatController controller = controller(body, useLock);
        controller.start(pve(true), enabled());
        controller.onClientTick();
        controller.onClientTick();
        assertTrue(body.usingShield, "the late draw must raise the shield");
        assertTrue(useLock.holds(CombatUseLock.Owner.SHIELD));
        assertTrue(
                body.useSequence.contains("use:OFF_HAND:shield"),
                body.useSequence.toString());

        body.targets = List.of(zombie(2, 12.0));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        int shieldRelease = body.useSequence.indexOf("release:shield");
        int bowUse = body.useSequence.indexOf("use:MAIN_HAND:minecraft:bow");
        assertTrue(shieldRelease >= 0, body.useSequence.toString());
        assertTrue(bowUse > shieldRelease,
                "the bow may only start after the shield release: " + body.useSequence);
        assertFalse(body.usingShield, "the bow draw must not keep the shield live");
        assertFalse(useLock.holds(CombatUseLock.Owner.SHIELD));
        for (int index = bowUse; index < body.useSequence.size(); index++) {
            assertFalse(
                    "release:shield".equals(body.useSequence.get(index)),
                    "a shield release must not appear after the bow took over: "
                            + body.useSequence);
        }
    }

    @Test
    void realProjectileParryReleasesRangedBeforeShieldAndShieldReleaseLeavesTheBow() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:bow",
                        2, "minecraft:arrow"),
                "minecraft:shield");
        body.targets = List.of(zombie(1, 12.0));
        CombatUseLock useLock = new CombatUseLock();
        CombatController controller = controller(body, useLock);
        controller.start(pve(true), enabled());
        for (int tick = 0; tick < 30 && !body.usingItem; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.usingItem, "the bow draw must start: " + body.useSequence);
        assertTrue(useLock.holds(CombatUseLock.Owner.RANGED));

        body.projectileImpactTicks = 4.0;
        controller.onClientTick();
        int bowRelease = body.useSequence.lastIndexOf("release:item");
        assertTrue(bowRelease >= 0, body.useSequence.toString());
        assertFalse(body.usingItem);
        assertFalse(body.usingShield);
        assertFalse(
                body.useSequence.contains("use:OFF_HAND:shield"),
                "the shield must be acquired on a later tick, not in the release tick: "
                        + body.useSequence);

        controller.onClientTick();
        int shieldUse = body.useSequence.lastIndexOf("use:OFF_HAND:shield");
        assertTrue(shieldUse > bowRelease,
                "the parry must release the bow before raising the shield: "
                        + body.useSequence);
        assertTrue(body.usingShield);
        assertTrue(useLock.holds(CombatUseLock.Owner.SHIELD));

        body.projectileImpactTicks = -1.0;
        controller.onClientTick();
        assertEquals(1, body.useSequence.stream().filter("release:shield"::equals).count(),
                "the shield is released exactly once: " + body.useSequence);
        for (int index = shieldUse; index < body.useSequence.size(); index++) {
            assertFalse(
                    "release:item".equals(body.useSequence.get(index)),
                    "a shield cleanup must not release the bow: " + body.useSequence);
        }
    }

    @Test
    void chargedBowReleasesExactlyOnceEvenWhenAimNeverConverges() throws Exception {
        FakeBody body = new FakeBody();
        body.inventory = CombatFixtures.inventory(
                0,
                Map.of(
                        0, "minecraft:iron_sword",
                        1, "minecraft:bow",
                        2, "minecraft:arrow"));
        body.ignorePreciseLook = true;
        body.targets = List.of(zombie(1, 12.0));
        CombatUseLock useLock = new CombatUseLock();
        CombatController controller = controller(body, useLock);
        controller.start(
                new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        6.0,
                        "auto",
                        false,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        CombatSpec.LOADOUT_AUTO,
                        "pure_ranged"),
                enabled());
        for (int tick = 0; tick < 120 && controller.status().stats().rangedShots() == 0; tick++) {
            if (body.usingItem) {
                body.useTicks++;
            }
            controller.onClientTick();
        }
        assertEquals(
                1,
                controller.status().stats().rangedShots(),
                "a charged draw must fire even without a converging aim: "
                        + body.useSequence);
        assertEquals(1, body.releases, "exactly one release for the shot: " + body.useSequence);
        assertEquals(
                0,
                body.useSequence.stream().filter("release:shield"::equals).count(),
                "pure_ranged has no shield to release: " + body.useSequence);
        assertFalse(useLock.holds(CombatUseLock.Owner.RANGED));
    }

    private static final class FakeBody implements CombatBody {
        private float health = 20.0F;
        private boolean dead;
        private boolean creative;
        private boolean spectator;
        private boolean blocking;
        private boolean onGround = true;
        private boolean sprinting;
        private double fallDistance;
        private float attackStrength = 1.0F;
        private float yaw;
        private float pitch;
        private double lastLookX;
        private double lastLookY;
        private double lastLookZ;
        private String mainHandItem = "minecraft:iron_sword";
        private int tickCount = 1;
        private int hurtTime;
        private String lastHurtByPlayerUuid;
        private int lastHurtByTimestamp;
        private String playerName = "Player";
        private int selectedSlot;
        private boolean usingItem;
        private String useItemId;
        private int useTicks;
        private int food = 20;
        private float saturation = 5.0F;
        private boolean lastDamageFromPlayer;
        private boolean lastDamageWasProjectile;
        private boolean lastDamageWasExplosion;
        private CombatBody.PlayerMotion motion = CombatBody.PlayerMotion.ZERO;
        private int serverLagTicks;
        private String cancellation;
        private String world = "minecraft:overworld";
        private boolean hazard;
        private boolean hazardBehind;
        private List<CombatTarget> targets = List.of();
        /** C1b fresh by-id reads; absent ids fail closed like a live client. */
        private final Map<Integer, CombatTarget> freshTargets = new java.util.HashMap<>();
        private CombatTarget opponentTarget;
        private String opponentName;
        private InventorySnapshot inventory =
                CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"));
        private boolean failClick;
        private int failClickAttempt = -1;
        private int clickAttempts;
        private List<Integer> clicks = new ArrayList<>();
        private List<Integer> selectedHotbar = new ArrayList<>();
        private Map<Integer, String> inventoryItems = new java.util.HashMap<>();
        private String offhandItem;
        private String cursorItem;
        private boolean inventoryStateLoaded;
        private Boolean cursorEmptyOverride;
        private double projectileImpactTicks = -1.0;
        private UUID projectileOwnerUuid;
        private List<CombatBody.ProjectileSnapshot> projectiles = List.of();
        private ProjectileDefense.EvadeSpace evadeSpace =
                ProjectileDefense.EvadeSpace.UNSAFE;
        private int respawns;
        private boolean usingShield;
        private boolean useKeyHeld;
        private boolean ignorePreciseLook;
        private final List<String> useSequence = new ArrayList<>();
        private boolean blockOnUse;
        private boolean failAttack;
        private boolean failAttackRuntime;
        /** Stop successful attacks after this many; -1 means unlimited. */
        private int attackLimit = -1;
        private int attacks;
        private boolean sprintAtAttack;
        private int useItems;
        private int releases;
        private boolean useItemStartsUsing = true;
        private String useItemOnceResult = CombatBody.USE_RESULT_SUCCESS;
        private String useItemOnTargetResult;
        private boolean useItemOnTargetStartsUsing;
        private boolean useItemOnceThrows;
        private int useItemOnceCalls;
        private int useItemOnTargetCalls;
        private final List<String> usedItemIds = new ArrayList<>();
        private float lastForward;
        private float lastLeft;
        private boolean lastJump;
        private boolean lastSprint;
        private CombatTarget lastAttack;
        private String lastAttackItem;

        @Override
        public PlayerState playerState() {
            return new PlayerState(
                    CombatFixtures.PLAYER_UUID,
                    health,
                    0.0,
                    64.0,
                    0.0,
                    yaw,
                    pitch,
                    onGround,
                    sprinting,
                    false,
                    false,
                    false,
                    fallDistance,
                    false,
                    false,
                    blocking,
                    dead,
                    creative,
                    spectator,
                    attackStrength,
                    mainHandItem,
                    tickCount,
                    hurtTime,
                    lastHurtByPlayerUuid,
                    lastHurtByTimestamp,
                    playerName,
                    selectedSlot,
                    usingItem,
                    useItemId,
                    useTicks,
                    offhandItem,
                    food,
                    saturation,
                    lastDamageFromPlayer,
                    lastDamageWasProjectile);
        }

        @Override
        public List<CombatTarget> scanTargets(int radius, Set<UUID> allowlist) {
            return List.copyOf(targets);
        }

        @Override
        public CombatTarget combatTargetById(int entityId, double maxDistance) {
            CombatTarget fresh = freshTargets.get(entityId);
            if (fresh == null || fresh.distance() > maxDistance + 0.01) {
                return null;
            }
            return fresh;
        }

        @Override
        public CombatTarget playerTarget(UUID uuid) {
            if (opponentTarget != null && uuid != null && uuid.equals(opponentTarget.uuid())) {
                return opponentTarget;
            }
            for (CombatTarget target : targets) {
                if (target.player() && uuid != null && uuid.equals(target.uuid())) {
                    return target;
                }
            }
            return null;
        }

        @Override
        public CombatTarget playerTargetByName(String name) {
            if (opponentTarget != null && name != null && name.equals(opponentName)) {
                return opponentTarget;
            }
            return null;
        }

        @Override
        public ProjectileThreat projectileThreat() {
            return new ProjectileThreat(projectileImpactTicks, projectileOwnerUuid);
        }

        @Override
        public void respawn() {
            respawns++;
        }

        @Override
        public InventorySnapshot inventory() throws ClientException {
            if (inventory == null) {
                throw new ClientException(409, "screen_open", "inventory unavailable");
            }
            return inventory;
        }

        @Override
        public void selectHotbar(int slot) {
            selectedHotbar.add(slot);
            selectedSlot = slot;
            InventorySlot selected = inventory.slot(slot);
            mainHandItem = selected.isEmpty() ? null : selected.id();
        }

        @Override
        public void clickMenuSlot(int menuSlot) throws ClientException {
            clickAttempts++;
            if (failClick || clickAttempts == failClickAttempt) {
                throw new ClientException(409, "screen_open", "click failed");
            }
            syncInventoryState();
            clicks.add(menuSlot);
            if (menuSlot == CombatOffhandPlanner.OFFHAND_MENU_SLOT) {
                String previousOffhand = offhandItem;
                offhandItem = cursorItem;
                cursorItem = previousOffhand;
                return;
            }
            int inventoryIndex = menuSlotToInventoryIndex(menuSlot);
            if (inventoryIndex >= 0) {
                String previous = inventoryItems.get(inventoryIndex);
                if (cursorItem == null) {
                    inventoryItems.remove(inventoryIndex);
                } else {
                    inventoryItems.put(inventoryIndex, cursorItem);
                }
                cursorItem = previous;
            }
        }

        /**
         * Minimal InventoryMenu PICKUP simulation: slot contents and the cursor
         * swap exactly like the vanilla menu, so the three-click offhand swap
         * can be asserted end to end.
         */
        private void syncInventoryState() {
            if (inventoryStateLoaded) {
                return;
            }
            inventoryStateLoaded = true;
            InventorySlot offhand = inventory.slot(CombatOffhandPlanner.OFFHAND_INVENTORY_SLOT);
            offhandItem = offhand.isEmpty() ? null : offhand.id();
            for (InventorySlot slot : inventory.inventory()) {
                if (!slot.isEmpty()) {
                    inventoryItems.put(slot.slot(), slot.id());
                }
            }
        }

        private static int menuSlotToInventoryIndex(int menuSlot) {
            if (menuSlot >= 36 && menuSlot <= 44) {
                return menuSlot - 36;
            }
            if (menuSlot >= 9 && menuSlot <= 35) {
                return menuSlot;
            }
            return -1;
        }

        @Override
        public boolean offhandShield() {
            syncInventoryState();
            return CombatOffhandPlanner.SHIELD_ITEM.equals(offhandItem);
        }

        @Override
        public boolean usingShield() {
            return usingShield;
        }

        @Override
        public CombatBody.PlayerMotion playerMotion() {
            return motion;
        }

        @Override
        public boolean lastDamageWasExplosion() {
            return lastDamageWasExplosion;
        }

        @Override
        public int serverPositionLagTicks() {
            return serverLagTicks;
        }

        @Override
        public boolean cursorEmpty() {
            return cursorEmptyOverride != null ? cursorEmptyOverride : cursorItem == null;
        }

        @Override
        public double projectileImpactTicks() {
            return projectileImpactTicks;
        }

        @Override
        public List<ProjectileSnapshot> scanProjectiles(int radius) {
            return List.copyOf(projectiles);
        }

        @Override
        public ProjectileDefense.EvadeSpace evadeSpace() {
            return evadeSpace;
        }

        @Override
        public void applyInput(float forward, float left, boolean jump, boolean sprint) {
            lastForward = forward;
            lastLeft = left;
            lastJump = jump;
            lastSprint = sprint;
        }

        @Override
        public void lookToward(double relativeX, double relativeY, double relativeZ) {
            lastLookX = relativeX;
            lastLookY = relativeY;
            lastLookZ = relativeZ;
            yaw = 0.0F;
            pitch = 0.0F;
        }

        @Override
        public void faceToward(double relativeX, double relativeY, double relativeZ) {
            lastLookX = relativeX;
            lastLookY = relativeY;
            lastLookZ = relativeZ;
            yaw = (float) PlayerAim.wrapDegrees(
                    PlayerAim.yawTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ));
            pitch = (float) PlayerAim.pitchTo(
                    0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        }

        @Override
        public void lookTowardPrecise(double relativeX, double relativeY, double relativeZ) {
            lastLookX = relativeX;
            lastLookY = relativeY;
            lastLookZ = relativeZ;
            if (ignorePreciseLook) {
                return;
            }
            CombatAim.Look look = CombatAim.stepExact(yaw, pitch, relativeX, relativeY, relativeZ);
            yaw = look.yaw();
            pitch = look.pitch();
        }

        @Override
        public void attack(CombatTarget target) throws ClientException {
            if (failAttack) {
                throw new ClientException(409, "target_lost", "the target vanished");
            }
            if (failAttackRuntime) {
                throw new IllegalStateException("attack failed");
            }
            if (attackLimit >= 0 && attacks >= attackLimit) {
                throw new ClientException(409, "target_lost", "limited test attacks");
            }
            attacks++;
            sprintAtAttack = lastSprint;
            lastAttack = target;
            lastAttackItem = mainHandItem;
        }

        @Override
        public void useItem(Hand hand) {
            useItems++;
            if (hand == Hand.OFF_HAND) {
                useSequence.add("use:OFF_HAND:shield");
                usingShield = true;
                if (blockOnUse) {
                    blocking = true;
                }
            } else {
                useSequence.add("use:MAIN_HAND:" + mainHandItem);
                if (useItemStartsUsing) {
                    usingItem = true;
                    useItemId = mainHandItem;
                    useTicks = 0;
                    usedItemIds.add(mainHandItem);
                }
            }
        }

        @Override
        public String useItemOnce(Hand hand) throws ClientException {
            useItemOnceCalls++;
            if (useItemOnceThrows) {
                throw new ClientException(409, "player_not_ready", "not ready");
            }
            useItem(hand);
            return useItemOnceResult;
        }

        @Override
        public String useItemOnTarget(Hand hand) throws ClientException {
            useItemOnTargetCalls++;
            if (useItemOnTargetResult == null) {
                return null;
            }
            if (useItemOnTargetStartsUsing) {
                useItem(hand);
            }
            return useItemOnTargetResult;
        }

        @Override
        public void holdUseKey(boolean hold) {
            useKeyHeld = hold;
            useSequence.add("hold:" + hold);
        }

        @Override
        public void releaseUsingItem() {
            releases++;
            useSequence.add(
                    "release:"
                            + (usingShield ? "shield" : usingItem ? "item" : "none"));
            usingShield = false;
            if (blockOnUse) {
                blocking = false;
            }
            usingItem = false;
            useItemId = null;
            useTicks = 0;
        }

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public String worldId() {
            return world;
        }

        @Override
        public boolean hazardAhead() {
            return hazard;
        }

        @Override
        public boolean hazardBehind() {
            return hazardBehind;
        }
    }
}
