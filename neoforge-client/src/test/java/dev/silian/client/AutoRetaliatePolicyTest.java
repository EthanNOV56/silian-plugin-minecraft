package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class AutoRetaliatePolicyTest {
    private static final UUID ATTACKER =
            UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID OTHER =
            UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @Test
    void aFreshHurtByAPlayerStartsWhenIdle() {
        assertTrue(AutoRetaliatePolicy.shouldStart(obs().build()));
    }

    @Test
    void noHurtEdgeDoesNotStart() {
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().hurtChanged(false).build()));
    }

    @Test
    void aNonPlayerOrMissingAttackerDoesNotStart() {
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().attacker(null).build()));
    }

    @Test
    void allowlistOnlyRejectsAnUnlistedAttacker() {
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().allowlist(OTHER).build()));
        assertTrue(AutoRetaliatePolicy.shouldStart(obs().allowlist(ATTACKER).build()));
    }

    @Test
    void disablingAllowlistOnlyAllowsAnUnlistedAttacker() {
        assertTrue(AutoRetaliatePolicy.shouldStart(
                obs().allowlistOnly(false).allowlist(OTHER).build()));
    }

    @Test
    void cooldownOrBusyCombatBlocksTheStart() {
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().cooldown(1).build()));
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().combatIdle(false).build()));
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().actionBusy(true).build()));
    }

    @Test
    void screenPauseDeathCreativeAndSpectatorBlockTheStart() {
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().screenOpen(true).build()));
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().paused(true).build()));
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().dead(true).build()));
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().creative(true).build()));
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().spectator(true).build()));
    }

    @Test
    void configSwitchesMustBothBeOn() {
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().enabled(false).build()));
        assertFalse(AutoRetaliatePolicy.shouldStart(obs().autoRetaliate(false).build()));
    }

    private static ObservationBuilder obs() {
        return new ObservationBuilder();
    }

    @Test
    void aRetainedRevengeTargetAloneDoesNotAutoStartWithoutANewAttack() {
        // The old idle revenge retry was the only path that could start a duel
        // from a retained target alone. The remaining gate still requires a
        // fresh hurt edge or an observed attack attempt.
        assertFalse(AutoRetaliatePolicy.shouldStart(
                obs().attacker(ATTACKER).hurtChanged(false).attackObserved(false).build()));
    }

    @Test
    void anObservedAttackAttemptStartsEvenWithoutAHurtEdge() {
        assertTrue(
                AutoRetaliatePolicy.shouldStart(
                        obs().hurtChanged(false).attackObserved(true).build()));
    }

    private static final class ObservationBuilder {
        private boolean enabled = true;
        private boolean autoRetaliate = true;
        private boolean allowlistOnly = true;
        private Set<UUID> allowlist = Set.of(ATTACKER);
        private boolean combatIdle = true;
        private boolean actionBusy;
        private boolean screenOpen;
        private boolean paused;
        private boolean dead;
        private boolean creative;
        private boolean spectator;
        private UUID attacker = ATTACKER;
        private boolean hurtChanged = true;
        private boolean attackObserved;
        private int cooldown;

        private ObservationBuilder enabled(boolean value) {
            enabled = value;
            return this;
        }

        private ObservationBuilder autoRetaliate(boolean value) {
            autoRetaliate = value;
            return this;
        }

        private ObservationBuilder allowlistOnly(boolean value) {
            allowlistOnly = value;
            return this;
        }

        private ObservationBuilder allowlist(UUID value) {
            allowlist = Set.of(value);
            return this;
        }

        private ObservationBuilder combatIdle(boolean value) {
            combatIdle = value;
            return this;
        }

        private ObservationBuilder actionBusy(boolean value) {
            actionBusy = value;
            return this;
        }

        private ObservationBuilder screenOpen(boolean value) {
            screenOpen = value;
            return this;
        }

        private ObservationBuilder paused(boolean value) {
            paused = value;
            return this;
        }

        private ObservationBuilder dead(boolean value) {
            dead = value;
            return this;
        }

        private ObservationBuilder creative(boolean value) {
            creative = value;
            return this;
        }

        private ObservationBuilder spectator(boolean value) {
            spectator = value;
            return this;
        }

        private ObservationBuilder attacker(UUID value) {
            attacker = value;
            return this;
        }

        private ObservationBuilder hurtChanged(boolean value) {
            hurtChanged = value;
            return this;
        }

        private ObservationBuilder attackObserved(boolean value) {
            attackObserved = value;
            return this;
        }

        private ObservationBuilder cooldown(int value) {
            cooldown = value;
            return this;
        }

        private AutoRetaliatePolicy.Observation build() {
            return new AutoRetaliatePolicy.Observation(
                    enabled,
                    autoRetaliate,
                    allowlistOnly,
                    allowlist,
                    combatIdle,
                    actionBusy,
                    screenOpen,
                    paused,
                    dead,
                    creative,
                    spectator,
                    attacker,
                    hurtChanged,
                    attackObserved,
                    cooldown);
        }
    }
}
