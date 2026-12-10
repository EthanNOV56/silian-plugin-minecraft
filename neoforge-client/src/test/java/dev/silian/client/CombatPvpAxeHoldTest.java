package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Tick-level duel simulation for the P0 axe hold fix.
 *
 * <p>The body is a small but vanilla-shaped model: the attack-strength ticker
 * advances every tick, is reset by a real swing and is re-normalized by the
 * item's attack speed after a hotbar switch. That is exactly the fact the old
 * unit fakes could not express and the live server exercised: a fully charged
 * sword becomes a ~0.5-charged axe after the switch.
 */
final class CombatPvpAxeHoldTest {
    private static final UUID OPPONENT =
            UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String SWORD = "minecraft:iron_sword";
    private static final String AXE = "minecraft:iron_axe";

    @Test
    void chargedSwordSwitchesToAxeHoldsUntilChargedThenAttacks() throws Exception {
        SimBody body = new SimBody();
        body.attackTicker = 12; // sword at 1.0 -> axe at ~0.56 after the switch
        body.blocking = true;
        body.shieldHeld = true;
        CombatController controller = startFight(body, false);

        // First fighting tick: the axe is selected, but the switch costs this
        // tick's swing and the axe is not charged yet.
        tick(controller, body);
        assertEquals("axe", controller.status().style());
        assertEquals(1, body.selectedSlot);
        assertEquals(0, body.attacks, "the switch tick must not also swing");
        assertEquals(1, controller.status().stats().styleSwitches());

        int guard = 0;
        while (body.attacks == 0 && guard++ < 24) {
            tick(controller, body);
            if (body.attacks == 0) {
                assertEquals("axe", controller.status().style(),
                        "AXE must survive the whole undercharged hold: tick=" + guard
                                + " charge=" + controller.axeCharge());
            }
        }

        assertTrue(body.attacks >= 1, "the charged axe must eventually swing");
        assertEquals(AXE, body.lastAttackItem);
        assertEquals(1, body.lastAttackSlot);
        assertTrue(controller.status().stats().axeHits() >= 1);
        assertEquals(1, controller.status().stats().styleSwitches(),
                "the undercharged hold must not flap back to the sword");
        assertTrue(controller.axeHoldTicks() >= 5,
                "axeHoldTicks=" + controller.axeHoldTicks());
    }

    @Test
    void shieldBreakReturnsToSwordAndTheNextSwordSwingLands() throws Exception {
        SimBody body = new SimBody();
        body.attackTicker = 12;
        body.blocking = true;
        body.shieldHeld = true;
        CombatController controller = startFight(body, false);
        tick(controller, body); // entry
        int guard = 0;
        while (controller.status().stats().axeHits() == 0 && guard++ < 24) {
            tick(controller, body);
        }
        assertEquals(1, controller.status().stats().axeHits());
        assertFalse(body.blocking, "the axe hit must disable the shield");

        guard = 0;
        while (!"melee".equals(controller.status().style()) && guard++ < 10) {
            tick(controller, body);
        }
        assertEquals("melee", controller.status().style());
        assertEquals("axe_shield_break", controller.axeExitReason());
        assertEquals(0, body.selectedSlot,
                "the exit tick must already put the sword back in hand");

        int attacksBeforeSword = body.attacks;
        guard = 0;
        while (body.attacks == attacksBeforeSword && guard++ < 16) {
            tick(controller, body);
        }
        assertTrue(body.attacks > attacksBeforeSword,
                "the sword must swing after the exit instead of losing the window");
        assertEquals(SWORD, body.lastAttackItem);
        assertEquals(0, body.lastAttackSlot);
    }

    @Test
    void noShieldTargetNeverSelectsTheAxe() throws Exception {
        SimBody body = new SimBody();
        body.attackTicker = 12;
        body.blocking = false;
        body.shieldHeld = false;
        body.armor = 0.0F;
        CombatController controller = startFight(body, false);
        for (int i = 0; i < 8; i++) {
            tick(controller, body);
        }

        assertEquals("melee", controller.status().style());
        assertEquals(0, body.selectedSlot);
        assertFalse(body.selectedHotbar.contains(1));
        assertTrue(body.attacks > 0);
        assertEquals(SWORD, body.lastAttackItem);
        assertEquals(0, controller.status().stats().styleSwitches());
        assertFalse(controller.axeEligible());
        assertNull(controller.axeExitReason());
    }

    @Test
    void highArmorAloneNeverSelectsTheAxe() throws Exception {
        SimBody body = new SimBody();
        body.attackTicker = 12;
        body.blocking = false;
        body.shieldHeld = false;
        body.armor = 20.0F;
        CombatController controller = startFight(body, false);
        for (int i = 0; i < 8; i++) {
            tick(controller, body);
        }
        assertEquals("melee", controller.status().style());
        assertEquals(0, body.selectedSlot);
        assertEquals(SWORD, body.lastAttackItem);
        assertFalse(controller.axeEligible());
        assertNull(controller.axeExitReason());
    }

    @Test
    void axeHoldStaysStableAcrossTheFortyTickStyleLock() throws Exception {
        SimBody body = new SimBody();
        body.attackTicker = 12;
        body.blocking = false;
        body.shieldHeld = true; // high armor + held shield
        body.armor = 20.0F;
        body.health = 200.0F;
        body.damagePerHit = 1.0F;
        CombatController controller = startFight(body, false);

        // The first fighting tick defers to the landing sword swing; the next
        // one starts a full-charge axe hold.
        tick(controller, body);
        assertEquals("melee", controller.status().style());
        assertTrue(body.attacks >= 1, "the deferred tick must use the sword");
        guardToStyle(controller, body, "axe");

        for (int i = 0; i < 48; i++) {
            tick(controller, body);
        }
        assertEquals("axe", controller.status().style(),
                "a beneficial hold must not be dropped by generic style noise");
        assertEquals(1, controller.status().stats().styleSwitches());
        assertTrue(controller.axeHoldTicks() >= 40,
                "axeHoldTicks=" + controller.axeHoldTicks());
        assertTrue(controller.status().stats().axeHits() >= 2,
                "axeHits=" + controller.status().stats().axeHits());
        assertEquals(1, body.selectedSlot);
        assertNull(controller.axeExitReason());
        assertTrue(controller.tickFacts().axeHoldTicks() >= 40);
        assertEquals("axe_entry", controller.tickFacts().styleSwitchReason());
    }

    @Test
    void c1bExecutionFlagDoesNotChangeTheAxeHold() throws Exception {
        for (boolean execution : new boolean[] {false, true}) {
            SimBody body = new SimBody();
            body.attackTicker = 12;
            body.blocking = true;
            body.shieldHeld = true;
            CombatController controller = startFight(body, execution);
            tick(controller, body);
            int guard = 0;
            while (controller.status().stats().axeHits() == 0 && guard++ < 24) {
                tick(controller, body);
            }
            assertEquals(1, controller.status().stats().axeHits(),
                    "execution=" + execution);
            assertEquals(AXE, body.lastAttackItem, "execution=" + execution);
            assertEquals("axe", controller.status().style(),
                    "execution=" + execution);
            if (execution) {
                assertEquals("ok", controller.hitValidationReason());
                assertNotNull(controller.tickFacts());
            }
        }
    }

    @Test
    void outOfReachRestoresTheSwordOnTheSameTickWithoutAFortyTickLatch() throws Exception {
        SimBody body = new SimBody();
        body.attackTicker = 12;
        body.blocking = true;
        body.shieldHeld = true;
        CombatController controller = startFight(body, false);
        tick(controller, body); // entry: axe selected
        assertEquals("axe", controller.status().style());

        // The opponent steps out of the shared reach and stops blocking.
        body.distance = 3.3;
        body.blocking = false;
        body.shieldHeld = false;
        int exitGuard = 0;
        while (!"melee".equals(controller.status().style()) && exitGuard++ < 6) {
            tick(controller, body);
        }
        assertEquals("melee", controller.status().style());
        assertEquals("axe_out_of_reach", controller.axeExitReason());
        assertEquals("out_of_reach", controller.axeLatchReason());
        assertEquals(0, body.selectedSlot,
                "the out-of-reach exit must restore the sword on the same tick");
        assertEquals(0, body.attacks,
                "3.3 is outside the unified reach, so no hit is legal yet");

        // Back in reach one tick later. There is no 40-tick latch: the sword
        // is charged by now and must attack immediately.
        body.distance = 2.0;
        int guard = 0;
        while (body.attacks == 0 && guard++ < 16) {
            tick(controller, body);
        }
        assertTrue(body.attacks > 0, "the sword must use the reach re-entry");
        assertEquals(SWORD, body.lastAttackItem);
        assertEquals("melee", controller.status().style());
    }

    @Test
    void outOfReachReentersAxeImmediatelyWhenTheShieldReturns() throws Exception {
        SimBody body = new SimBody();
        body.attackTicker = 12;
        body.blocking = true;
        body.shieldHeld = true;
        CombatController controller = startFight(body, false);
        tick(controller, body);
        assertEquals("axe", controller.status().style());

        body.distance = 3.3;
        body.blocking = false;
        body.shieldHeld = false;
        int exitGuard = 0;
        while (!"melee".equals(controller.status().style()) && exitGuard++ < 6) {
            tick(controller, body);
        }
        assertEquals("melee", controller.status().style());
        assertEquals("axe_out_of_reach", controller.axeExitReason());

        // A genuinely re-engaged shield is a fresh entry, not a latch expiry.
        body.distance = 2.0;
        body.blocking = true;
        body.shieldHeld = true;
        guardToStyle(controller, body, "axe");
        assertEquals("axe", controller.status().style());
        assertNull(controller.axeExitReason());
    }

    @Test
    void disabledButStillHeldShieldDoesNotImmediatelyReEnterAxe() throws Exception {
        SimBody body = new SimBody();
        body.attackTicker = 12;
        body.blocking = true;
        body.shieldHeld = true;
        CombatController controller = startFight(body, false);
        tick(controller, body);
        int guard = 0;
        while (controller.status().stats().axeHits() == 0 && guard++ < 24) {
            tick(controller, body);
        }
        guard = 0;
        while (!"melee".equals(controller.status().style()) && guard++ < 10) {
            tick(controller, body);
        }
        assertEquals("melee", controller.status().style());
        assertTrue(body.shieldHeld, "the disabled shield is still in the target's hand");

        int attacksBefore = body.attacks;
        for (int i = 0; i < 30; i++) {
            tick(controller, body);
        }
        assertEquals("melee", controller.status().style(),
                "the 5 s shield-disable latch must keep AXE off");
        assertTrue(body.attacks > attacksBefore, "the sword must keep attacking");
        assertEquals(2, controller.status().stats().styleSwitches());
    }

    // ------------------------------------------------------------------
    // Simulation body
    // ------------------------------------------------------------------

    private static CombatController startFight(SimBody body, boolean execution) throws ClientException {
        CombatController controller = new CombatController(body, () -> 0L);
        CombatSpec spec = new CombatSpec(
                CombatSpec.MODE_DUEL, 30_000, 16, null, "auto", false, OPPONENT);
        controller.start(spec, execution ? executionConfig() : enabled());
        for (int i = 0; i < 8
                && controller.isActive()
                && !CombatStatus.FIGHTING.equals(controller.status().state()); i++) {
            tick(controller, body);
        }
        assertEquals(CombatStatus.FIGHTING, controller.status().state());
        return controller;
    }

    private static void guardToStyle(
            CombatController controller, SimBody body, String style) {
        int guard = 0;
        while (!style.equals(controller.status().style()) && guard++ < 12) {
            tick(controller, body);
        }
        assertEquals(style, controller.status().style());
    }

    private static void tick(CombatController controller, SimBody body) {
        body.advance();
        controller.onClientTick();
    }

    private static CombatConfig enabled() {
        return new CombatConfig(true, List.of(OPPONENT));
    }

    private static CombatConfig executionConfig() {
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

    private static final class SimBody implements CombatBody {
        private int tickCount = 1;
        private int attackTicker = 12;
        private int selectedSlot;
        private String mainHandItem = SWORD;
        private boolean blocking;
        private boolean shieldHeld;
        private float armor;
        private float health = 20.0F;
        private float damagePerHit = 7.0F;
        private double distance = 2.0;
        private int attacks;
        private String lastAttackItem;
        private int lastAttackSlot = -1;
        private final List<Integer> selectedHotbar = new ArrayList<>();
        private final InventorySnapshot inventory =
                CombatFixtures.inventory(0, Map.of(0, SWORD, 1, AXE));

        void advance() {
            tickCount++;
            if (attackTicker < 100) {
                attackTicker++;
            }
        }

        float attackStrength() {
            double delay = CombatAxeHold.attackDelay(mainHandItem);
            return (float) Math.min(1.0, (attackTicker + 0.5) / delay);
        }

        private CombatTarget target() {
            return new CombatTarget(
                    1,
                    "minecraft:player",
                    OPPONENT,
                    0.0,
                    0.0,
                    distance,
                    distance,
                    health,
                    true,
                    distance <= 3.0,
                    true,
                    true,
                    false,
                    false,
                    false,
                    false,
                    blocking,
                    false,
                    false,
                    false,
                    false,
                    0,
                    false,
                    0.0F,
                    -1,
                    false,
                    0.1,
                    0.0,
                    0.0,
                    0.0,
                    false,
                    false,
                    0.6,
                    1.8,
                    false,
                    shieldHeld,
                    armor);
        }

        @Override
        public PlayerState playerState() {
            return new PlayerState(
                    CombatFixtures.PLAYER_UUID,
                    20.0F,
                    0.0,
                    64.0,
                    0.0,
                    0.0F,
                    0.0F,
                    true,
                    false,
                    false,
                    false,
                    false,
                    0.0,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    attackStrength(),
                    mainHandItem,
                    tickCount,
                    0,
                    null,
                    0,
                    "Player",
                    selectedSlot,
                    false,
                    null,
                    0,
                    null,
                    20,
                    5.0F,
                    false,
                    false);
        }

        @Override
        public List<CombatTarget> scanTargets(int radius, Set<UUID> allowlist) {
            return List.of(target());
        }

        @Override
        public CombatTarget combatTargetById(int entityId, double maxDistance) {
            CombatTarget target = target();
            return entityId == 1 && target.distance() <= maxDistance + 0.01
                    ? target
                    : null;
        }

        @Override
        public CombatTarget playerTarget(UUID uuid) {
            return OPPONENT.equals(uuid) ? target() : null;
        }

        @Override
        public CombatTarget playerTargetByName(String name) {
            return "Opponent".equals(name) ? target() : null;
        }

        @Override
        public InventorySnapshot inventory() {
            return inventory;
        }

        @Override
        public void selectHotbar(int slot) {
            selectedSlot = slot;
            selectedHotbar.add(slot);
            InventorySlot selected = inventory.slot(slot);
            mainHandItem = selected == null || selected.isEmpty() ? null : selected.id();
        }

        @Override
        public void clickMenuSlot(int menuSlot) {}

        @Override
        public boolean offhandShield() {
            return false;
        }

        @Override
        public void applyInput(float forward, float left, boolean jump, boolean sprint) {}

        @Override
        public void lookToward(double relativeX, double relativeY, double relativeZ) {}

        @Override
        public void attack(CombatTarget attackTarget) throws ClientException {
            attacks++;
            lastAttackItem = mainHandItem;
            lastAttackSlot = selectedSlot;
            attackTicker = 0;
            boolean axe = AXE.equals(mainHandItem);
            if (axe && blocking) {
                // Vanilla axe hit disables the shield; the item remains in the
                // target's hand during the 5 s cooldown.
                blocking = false;
            }
            if (!blocking) {
                health = Math.max(0.0F, health - damagePerHit);
            }
        }

        @Override
        public void useItem(Hand hand) {}

        @Override
        public void releaseUsingItem() {}

        @Override
        public String cancellationReason() {
            return null;
        }

        @Override
        public String worldId() {
            return "minecraft:overworld";
        }

        @Override
        public String toString() {
            return String.format(
                    Locale.ROOT,
                    "SimBody[tick=%d slot=%d item=%s strength=%.2f blocking=%s shield=%s attacks=%d]",
                    tickCount,
                    selectedSlot,
                    mainHandItem,
                    attackStrength(),
                    blocking,
                    shieldHeld,
                    attacks);
        }
    }
}
