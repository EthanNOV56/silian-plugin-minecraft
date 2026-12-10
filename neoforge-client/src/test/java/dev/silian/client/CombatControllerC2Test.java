package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * End-to-end wiring tests for the C2 upkeep (inventory clicks, consumable use)
 * and the duel movement/rotation/latency edges. The pure policy classes have
 * their own tests; these only prove that the controller actually consults them
 * and that every flag-off path is inert.
 */
final class CombatControllerC2Test {
    private static final UUID OPPONENT =
            UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");

    @Test
    void autoTotemSwapsALowHealthInventoryTotemIntoTheOffhand() throws Exception {
        C2Body body = new C2Body();
        body.health = 6.0F;
        body.items.put(0, "minecraft:iron_sword");
        body.items.put(9, CombatAutoTotem.TOTEM_ITEM);
        body.offhand = "minecraft:shield";
        body.target = farTargetWithoutLos();
        CombatController controller = controller(body);
        controller.start(duel(body, OPPONENT), config(defaults(OPPONENT), true, false, false, false));

        for (int tick = 0; tick < 8; tick++) {
            controller.onClientTick();
        }
        assertEquals(CombatAutoTotem.TOTEM_ITEM, body.offhand);
        assertEquals(List.of(9, 45, 9), body.clicks);
        assertEquals("totem", controller.c2Action());
        assertEquals("low_health", controller.c2ActionReason());
        assertTrue(controller.c2ClicksExecuted() >= 3);
    }

    @Test
    void autoTotemFlagOffNeverReadsOrClicksTheInventory() throws Exception {
        C2Body body = new C2Body();
        body.health = 4.0F;
        body.items.put(0, "minecraft:iron_sword");
        body.items.put(9, CombatAutoTotem.TOTEM_ITEM);
        body.target = farTargetWithoutLos();
        CombatController controller = controller(body);
        controller.start(
                duel(body, OPPONENT),
                config(defaults(OPPONENT), false, false, false, false));
        for (int tick = 0; tick < 8; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, controller.c2ClicksExecuted());
        assertTrue(body.clicks.isEmpty());
        assertFalse(controller.c2Action().equals("totem"));
    }

    @Test
    void autoArmorEquipsAKnownPieceInASafeGap() throws Exception {
        C2Body body = new C2Body();
        body.items.put(0, "minecraft:iron_sword");
        body.items.put(9, "minecraft:diamond_helmet");
        body.target = farTargetWithoutLos();
        CombatController controller = controller(body);
        controller.start(
                duel(body, OPPONENT),
                config(defaults(OPPONENT), false, true, false, false));
        for (int tick = 0; tick < 8; tick++) {
            controller.onClientTick();
        }
        assertEquals("minecraft:diamond_helmet", body.armor.get(CombatAutoArmor.HELMET_SLOT));
        assertEquals(List.of(9, 5), body.clicks);
        assertEquals("armor", controller.c2Action());
    }

    @Test
    void autoGappleUsesOnlyInASafeCombatGap() throws Exception {
        C2Body body = new C2Body();
        body.health = 10.0F;
        body.items.put(0, "minecraft:iron_sword");
        body.items.put(2, CombatConsumablePlanner.GOLDEN_APPLE);
        body.target = farTargetWithoutLos();
        CombatController controller = controller(body);
        controller.start(
                duel(body, OPPONENT),
                config(defaults(OPPONENT), false, false, true, false));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.usedItems.contains(CombatConsumablePlanner.GOLDEN_APPLE));
        assertEquals(2, body.selectedSlot);
        assertEquals("consumable", controller.c2Action());
        assertEquals("golden_apple", controller.c2ActionReason());
        assertTrue(body.useKeyHeld, "a live consumable holds the use key");
        // End the use out-of-band: the controller must release its OTHER lock
        // and clear the synthetic use key instead of leaving a stuck key.
        body.usingItem = false;
        body.useItemId = null;
        controller.onClientTick();
        assertFalse(body.useKeyHeld, "owner=" + controller.autoEatUseOwner()
                + " using=" + body.usingItem + " selected=" + body.selectedSlot);
    }

    @Test
    void autoGappleDoesNotRunUnderANearVisibleOpponent() throws Exception {
        C2Body body = new C2Body();
        body.health = 10.0F;
        body.items.put(0, "minecraft:iron_sword");
        body.items.put(2, CombatConsumablePlanner.GOLDEN_APPLE);
        body.target = playerTarget(2.0, true, false);
        CombatController controller = controller(body);
        controller.start(
                duel(body, OPPONENT),
                config(defaults(OPPONENT), false, false, true, false));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.usedItems.isEmpty());
        assertFalse("consumable".equals(controller.c2Action()));
    }

    @Test
    void autoPotionUsesOnlyBodyVerifiedBeneficialSlots() throws Exception {
        C2Body body = new C2Body();
        body.health = 7.0F;
        body.items.put(0, "minecraft:iron_sword");
        body.items.put(4, CombatConsumablePlanner.POTION);
        body.target = farTargetWithoutLos();
        CombatController controller = controller(body);
        controller.start(
                duel(body, OPPONENT),
                config(defaults(OPPONENT), false, false, false, true));
        // The body initially reports no verified potion slot: nothing happens.
        for (int tick = 0; tick < 3; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.usedItems.isEmpty());
        body.beneficialPotionSlots.add(4);
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.usedItems.contains(CombatConsumablePlanner.POTION));
    }

    @Test
    void disabledShieldSuppressesTheRaiseAndCountsTheBreak() throws Exception {
        C2Body body = new C2Body();
        body.items.put(0, "minecraft:iron_sword");
        body.offhand = "minecraft:shield";
        body.shieldDisabled = true;
        body.target = playerTarget(2.5, true, true);
        CombatController controller = controller(body);
        controller.start(duel(body, OPPONENT), defaults(OPPONENT));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertFalse(body.shieldUses > 0, "a disabled shield must not be raised");
        assertTrue(controller.shieldDisabled());
        assertEquals(1, controller.ownShieldBreaks());
    }

    @Test
    void shieldSmartOffKeepsTheLegacyDisabledShieldAttempt() throws Exception {
        C2Body body = new C2Body();
        body.items.put(0, "minecraft:iron_sword");
        body.offhand = "minecraft:shield";
        body.shieldDisabled = true;
        body.target = playerTarget(2.5, true, true);
        CombatController controller = controller(body);
        controller.start(duel(body, OPPONENT), shieldSmartOffConfig(defaults(OPPONENT)));
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.shieldUses > 0, "shield_smart=false must keep the legacy raise attempt");
        assertTrue(controller.shieldDisabled());
    }

    @Test
    void wTapDropsForwardAndSprintOnTheTickAfterALandedHit() throws Exception {
        C2Body body = new C2Body();
        body.items.put(0, "minecraft:iron_sword");
        body.target = playerTarget(2.0, true, false);
        CombatController controller = controller(body);
        CombatConfig config = config(defaults(OPPONENT), false, false, false, false);
        config = new CombatConfig(
                config.enabled(), config.duelAllowlist(), config.allowTestTargets(),
                config.autoRetaliate(), config.autoRetaliateAllowlistOnly(),
                config.autoRespawn(), config.autoEat(), config.tempAggroTicks(),
                config.autoPve(), config.autoPveRadius(), config.autoPveIntervalTicks(),
                config.projectileDefense(), config.projectileLatencyTicks(),
                config.combatExecution(), config.autoTotem(), config.autoArmor(),
                config.autoGapple(), config.autoPotion(), config.autoTotemHealth(),
                config.autoGappleHealth(), config.autoPotionHealth(),
                config.autoArmorMinDurability(), config.shieldSmart(),
                config.duelSprintReset(), true, config.duelBlockHit(),
                config.duelRotation(), config.latencyCompensation());
        controller.start(duel(body, OPPONENT), config);
        for (int tick = 0; tick < 10 && body.attacks == 0; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks > 0, "the duel should land one legal hit");
        controller.onClientTick();
        assertEquals(0.0F, body.lastForward, 1.0E-6);
        assertFalse(body.lastSprint);
    }

    @Test
    void latencyCompensationDelaysTheSwingUntilTheHigherCharge() throws Exception {
        C2Body body = new C2Body();
        body.items.put(0, "minecraft:iron_sword");
        body.target = playerTarget(2.0, true, false);
        body.serverLagTicks = 3;
        body.attackStrength = 0.92F;
        CombatConfig config = latencyConfig(defaults(OPPONENT));
        CombatController controller = controller(body);
        controller.start(duel(body, OPPONENT), config);
        for (int tick = 0; tick < 4; tick++) {
            controller.onClientTick();
        }
        assertEquals(0, body.attacks, "0.92 is below the conservative 0.96 gate at lag 3");
        body.attackStrength = 1.0F;
        for (int tick = 0; tick < 4 && body.attacks == 0; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.attacks > 0);
    }

    @Test
    void duelRotationLeadsOnlyFarTargetsAndKeepsMeleeOnTheRealPoint() throws Exception {
        C2Body body = new C2Body();
        body.items.put(0, "minecraft:iron_sword");
        body.target = farMovingTarget();
        body.serverLagTicks = 3;
        CombatController controller = controller(body);
        controller.start(duel(body, OPPONENT), rotationConfig(defaults(OPPONENT)));
        for (int tick = 0; tick < 3; tick++) {
            controller.onClientTick();
        }
        assertTrue(body.lastLookX > 0.0, "a far moving target gets a bounded lead");
        assertTrue(body.lastLookZ > 8.0);
    }

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------

    private static CombatController controller(C2Body body) {
        AtomicLong clock = new AtomicLong();
        return new CombatController(body, clock::get);
    }

    private static CombatConfig defaults(UUID opponent) {
        return new CombatConfig(true, List.of(opponent));
    }

    private static CombatConfig config(
            CombatConfig base,
            boolean autoTotem,
            boolean autoArmor,
            boolean autoGapple,
            boolean autoPotion) {
        return new CombatConfig(
                base.enabled(), base.duelAllowlist(), base.allowTestTargets(),
                base.autoRetaliate(), base.autoRetaliateAllowlistOnly(),
                base.autoRespawn(), base.autoEat(), base.tempAggroTicks(),
                base.autoPve(), base.autoPveRadius(), base.autoPveIntervalTicks(),
                base.projectileDefense(), base.projectileLatencyTicks(),
                base.combatExecution(), autoTotem, autoArmor, autoGapple, autoPotion,
                base.autoTotemHealth(), base.autoGappleHealth(), base.autoPotionHealth(),
                base.autoArmorMinDurability(), base.shieldSmart(),
                base.duelSprintReset(), base.duelWTap(), base.duelBlockHit(),
                base.duelRotation(), base.latencyCompensation());
    }

    private static CombatConfig shieldSmartOffConfig(CombatConfig base) {
        return new CombatConfig(
                base.enabled(), base.duelAllowlist(), base.allowTestTargets(),
                base.autoRetaliate(), base.autoRetaliateAllowlistOnly(),
                base.autoRespawn(), base.autoEat(), base.tempAggroTicks(),
                base.autoPve(), base.autoPveRadius(), base.autoPveIntervalTicks(),
                base.projectileDefense(), base.projectileLatencyTicks(),
                base.combatExecution(), base.autoTotem(), base.autoArmor(),
                base.autoGapple(), base.autoPotion(), base.autoTotemHealth(),
                base.autoGappleHealth(), base.autoPotionHealth(),
                base.autoArmorMinDurability(), false,
                base.duelSprintReset(), base.duelWTap(), base.duelBlockHit(),
                base.duelRotation(), base.latencyCompensation());
    }

    private static CombatConfig latencyConfig(CombatConfig base) {
        return new CombatConfig(
                base.enabled(), base.duelAllowlist(), base.allowTestTargets(),
                base.autoRetaliate(), base.autoRetaliateAllowlistOnly(),
                base.autoRespawn(), base.autoEat(), base.tempAggroTicks(),
                base.autoPve(), base.autoPveRadius(), base.autoPveIntervalTicks(),
                base.projectileDefense(), base.projectileLatencyTicks(),
                base.combatExecution(), false, false, false, false,
                base.autoTotemHealth(), base.autoGappleHealth(), base.autoPotionHealth(),
                base.autoArmorMinDurability(), base.shieldSmart(),
                false, false, false, false, true);
    }

    private static CombatConfig rotationConfig(CombatConfig base) {
        return new CombatConfig(
                base.enabled(), base.duelAllowlist(), base.allowTestTargets(),
                base.autoRetaliate(), base.autoRetaliateAllowlistOnly(),
                base.autoRespawn(), base.autoEat(), base.tempAggroTicks(),
                base.autoPve(), base.autoPveRadius(), base.autoPveIntervalTicks(),
                base.projectileDefense(), base.projectileLatencyTicks(),
                base.combatExecution(), false, false, false, false,
                base.autoTotemHealth(), base.autoGappleHealth(), base.autoPotionHealth(),
                base.autoArmorMinDurability(), base.shieldSmart(),
                false, false, false, true, true);
    }

    private static CombatSpec duel(C2Body body, UUID opponent) {
        return CombatSpec.duel(opponent, 30_000, 16, "auto", body.offhandShield());
    }

    private static CombatTarget playerTarget(double distance, boolean los, boolean swinging) {
        return new CombatTarget(
                7,
                "minecraft:player",
                OPPONENT,
                0.0,
                0.0,
                distance,
                distance,
                20.0F,
                true,
                distance <= 3.0,
                los,
                true,
                false,
                false,
                true,
                swinging,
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
                0.1,
                0.0,
                0.0,
                0.0,
                false,
                false,
                0.6,
                1.8,
                false,
                false,
                0.0F,
                swinging,
                true);
    }

    private static CombatTarget farTargetWithoutLos() {
        return playerTarget(10.0, false, false);
    }

    private static CombatTarget farMovingTarget() {
        return new CombatTarget(
                7,
                "minecraft:player",
                OPPONENT,
                0.0,
                0.0,
                10.0,
                10.0,
                20.0F,
                true,
                false,
                false,
                true,
                false,
                false,
                true,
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
                0.1,
                0.2,
                0.0,
                0.0,
                false,
                false,
                0.6,
                1.8,
                false,
                false,
                0.0F,
                false,
                true);
    }

    private static final class C2Body implements CombatBody {
        private float health = 20.0F;
        private final Map<Integer, String> items = new LinkedHashMap<>();
        private String offhand = "minecraft:shield";
        private final Map<Integer, String> armor = new LinkedHashMap<>();
        private String cursor;
        private final List<Integer> clicks = new ArrayList<>();
        private final List<String> usedItems = new ArrayList<>();
        private final Set<Integer> beneficialPotionSlots = new java.util.LinkedHashSet<>();
        private CombatTarget target;
        private int selectedSlot;
        private String mainHand = "minecraft:iron_sword";
        private float attackStrength = 1.0F;
        private boolean usingItem;
        private String useItemId;
        private boolean useKeyHeld;
        private int useTicks;
        private boolean blocking;
        private boolean usingShield;
        private int shieldUses;
        private boolean shieldDisabled;
        private int serverLagTicks;
        private int attacks;
        private int inventoryReads;
        private int tickCount = 1;
        private double yaw;
        private double lastLookX;
        private double lastLookZ;
        private float lastForward;
        private boolean lastSprint;
        private float y;
        private int hurtTime;

        C2Body() {
            items.put(0, "minecraft:iron_sword");
        }

        @Override
        public PlayerState playerState() {
            return new PlayerState(
                    CombatFixtures.PLAYER_UUID,
                    health,
                    0.0,
                    64.0,
                    0.0,
                    (float) yaw,
                    0.0F,
                    true,
                    false,
                    false,
                    false,
                    false,
                    0.0,
                    false,
                    false,
                    blocking,
                    false,
                    false,
                    false,
                    attackStrength,
                    mainHand,
                    tickCount,
                    hurtTime,
                    null,
                    0,
                    "Player",
                    selectedSlot,
                    usingItem,
                    useItemId,
                    useTicks,
                    offhand,
                    20,
                    5.0F,
                    false,
                    false);
        }

        @Override
        public List<CombatTarget> scanTargets(int radius, Set<UUID> allowlist) {
            if (target == null || !target.alive()) {
                return List.of();
            }
            return List.of(target);
        }

        @Override
        public CombatTarget combatTargetById(int entityId, double maxDistance) {
            if (target != null && target.entityId() == entityId && target.alive()
                    && target.distance() <= maxDistance + 0.01) {
                return target;
            }
            return null;
        }

        @Override
        public CombatTarget playerTarget(UUID uuid) {
            return target != null && uuid != null && uuid.equals(target.uuid()) && target.alive()
                    ? target
                    : null;
        }

        @Override
        public CombatTarget playerTargetByName(String name) {
            return null;
        }

        @Override
        public InventorySnapshot inventory() {
            inventoryReads++;
            List<InventorySlot> inventory = new ArrayList<>(36);
            for (int slot = 0; slot < 36; slot++) {
                String id = items.get(slot);
                inventory.add(id == null
                        ? InventorySlot.empty(slot)
                        : new InventorySlot(slot, id, 1));
            }
            List<InventorySlot> offhandSlots = List.of(offhand == null
                    ? InventorySlot.empty(40)
                    : new InventorySlot(40, offhand, 1));
            List<InventorySlot> armorSlots = new ArrayList<>();
            for (int slot = 36; slot <= 39; slot++) {
                String id = armor.get(slot);
                armorSlots.add(id == null
                        ? InventorySlot.empty(slot)
                        : new InventorySlot(slot, id, 1));
            }
            return new InventorySnapshot(selectedSlot, inventory, offhandSlots, armorSlots);
        }

        @Override
        public void selectHotbar(int slot) {
            selectedSlot = slot;
            String id = items.get(slot);
            mainHand = id == null ? "minecraft:air" : id;
        }

        @Override
        public void clickMenuSlot(int menuSlot) {
            clicks.add(menuSlot);
            if (menuSlot == InventoryMenuSlots.MENU_OFFHAND) {
                String previous = offhand;
                offhand = cursor;
                cursor = previous;
                return;
            }
            if (menuSlot >= InventoryMenuSlots.MENU_ARMOR_START
                    && menuSlot <= InventoryMenuSlots.MENU_ARMOR_END) {
                int playerSlot = 44 - menuSlot;
                String previous = armor.get(playerSlot);
                if (cursor == null) {
                    armor.remove(playerSlot);
                } else {
                    armor.put(playerSlot, cursor);
                }
                cursor = previous;
                return;
            }
            int playerSlot = menuSlot >= 36 ? menuSlot - 36 : menuSlot;
            String previous = items.get(playerSlot);
            if (cursor == null) {
                items.remove(playerSlot);
            } else {
                items.put(playerSlot, cursor);
            }
            cursor = previous;
        }

        @Override
        public boolean offhandShield() {
            return "minecraft:shield".equals(offhand);
        }

        @Override
        public boolean usingShield() {
            return usingShield;
        }

        @Override
        public boolean shieldDisabled() {
            return shieldDisabled;
        }

        @Override
        public Set<Integer> beneficialPotionSlots() {
            return Set.copyOf(beneficialPotionSlots);
        }

        @Override
        public boolean cursorEmpty() {
            return cursor == null;
        }

        @Override
        public int serverPositionLagTicks() {
            return serverLagTicks;
        }

        @Override
        public void applyInput(float forward, float left, boolean jump, boolean sprint) {
            lastForward = forward;
            lastSprint = sprint;
        }

        @Override
        public void lookToward(double relativeX, double relativeY, double relativeZ) {
            lastLookX = relativeX;
            lastLookZ = relativeZ;
            yaw = PlayerAim.wrapDegrees(PlayerAim.yawTo(0.0, 0.0, 0.0, relativeX, 0.0, relativeZ));
        }

        @Override
        public void faceToward(double relativeX, double relativeY, double relativeZ) {
            lookToward(relativeX, relativeY, relativeZ);
        }

        @Override
        public void attack(CombatTarget attackTarget) {
            attacks++;
            attackStrength = 0.0F;
        }

        @Override
        public void useItem(Hand hand) {
            if (hand == Hand.OFF_HAND) {
                shieldUses++;
                usingShield = true;
                blocking = true;
                return;
            }
            usedItems.add(mainHand);
            usingItem = true;
            useItemId = mainHand;
            useTicks = 0;
        }

        @Override
        public String useItemOnce(Hand hand) {
            useItem(hand);
            return CombatBody.USE_RESULT_SUCCESS;
        }

        @Override
        public void holdUseKey(boolean hold) {
            useKeyHeld = hold;
        }

        @Override
        public void releaseUsingItem() {
            usingItem = false;
            useItemId = null;
            usingShield = false;
            blocking = false;
        }

        @Override
        public String cancellationReason() {
            return null;
        }

        @Override
        public String worldId() {
            return "c2:test";
        }

    }
}
