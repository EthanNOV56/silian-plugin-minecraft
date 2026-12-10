package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Shared pure-test fixtures for the combat unit tests. */
final class CombatFixtures {
    static final UUID PLAYER_UUID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private CombatFixtures() {}

    static CombatTarget target(int entityId, String type, double distance) {
        return target(
                entityId,
                type,
                UUID.nameUUIDFromBytes(("target-" + entityId).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                10.0F,
                true,
                true,
                false,
                false,
                false);
    }

    static CombatTarget playerTarget(int entityId, UUID uuid, double distance) {
        return target(
                entityId,
                "minecraft:player",
                uuid,
                distance,
                true,
                false,
                false,
                false,
                true,
                20.0F,
                distance <= 3.0,
                true,
                false,
                false,
                false);
    }

    /**
     * A player visibly drawing a ranged weapon. {@code rangedWeapon} stays true
     * (the hand holds the bow) while {@code drawingRanged}/{@code drawTicks}
     * feed the late-draw shield guard.
     */
    static CombatTarget drawingRangedPlayer(
            int entityId, UUID uuid, double distance, int drawTicks) {
        return new CombatTarget(
                entityId,
                "minecraft:player",
                uuid,
                0.0,
                0.0,
                distance,
                distance,
                20.0F,
                true,
                distance <= 3.0,
                true,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                true,
                drawTicks,
                true,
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
                0.0F);
    }

    /**
     * Duel player target with the axe/projectile facts the live body now
     * exposes: shield held (even while not blocking), armor points, crossbow
     * weapon/charge and aim.
     */
    @SuppressWarnings("checkstyle:ParameterNumber")
    static CombatTarget duelPlayerFacts(
            int entityId,
            UUID uuid,
            double distance,
            boolean blocking,
            boolean shieldHeld,
            float armor,
            boolean crossbowWeapon,
            boolean crossbowCharged,
            boolean aimingAtPlayer,
            double movementSpeed) {
        return new CombatTarget(
                entityId,
                "minecraft:player",
                uuid,
                0.0,
                0.0,
                distance,
                distance,
                20.0F,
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
                crossbowWeapon,
                0.0F,
                -1,
                false,
                movementSpeed,
                0.0,
                0.0,
                0.0,
                aimingAtPlayer,
                crossbowWeapon,
                0.6,
                1.8,
                crossbowCharged,
                shieldHeld,
                armor);
    }

    static CombatTarget target(
            int entityId,
            String type,
            UUID uuid,
            double distance,
            boolean player,
            boolean monster,
            boolean creeper,
            boolean allowlisted,
            boolean alive,
            float health,
            boolean inReach,
            boolean hasLos,
            boolean swinging,
            boolean blocking,
            boolean swelling) {
        return target(
                entityId,
                type,
                uuid,
                distance,
                player,
                monster,
                creeper,
                allowlisted,
                alive,
                health,
                inReach,
                hasLos,
                swinging,
                blocking,
                swelling,
                false,
                false);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    static CombatTarget target(
            int entityId,
            String type,
            UUID uuid,
            double distance,
            boolean player,
            boolean monster,
            boolean creeper,
            boolean allowlisted,
            boolean alive,
            float health,
            boolean inReach,
            boolean hasLos,
            boolean swinging,
            boolean blocking,
            boolean swelling,
            boolean creative,
            boolean spectator) {
        return target(
                entityId,
                type,
                uuid,
                distance,
                player,
                monster,
                creeper,
                allowlisted,
                alive,
                health,
                inReach,
                hasLos,
                swinging,
                blocking,
                swelling,
                creative,
                spectator,
                false);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    static CombatTarget target(
            int entityId,
            String type,
            UUID uuid,
            double distance,
            boolean player,
            boolean monster,
            boolean creeper,
            boolean allowlisted,
            boolean alive,
            float health,
            boolean inReach,
            boolean hasLos,
            boolean swinging,
            boolean blocking,
            boolean swelling,
            boolean creative,
            boolean spectator,
            boolean drawingRanged) {
        return new CombatTarget(
                entityId,
                type,
                uuid,
                0.0,
                0.0,
                distance,
                distance,
                health,
                alive,
                inReach,
                hasLos,
                player,
                monster,
                creeper,
                allowlisted,
                swinging,
                blocking,
                swelling,
                creative,
                spectator,
                drawingRanged,
                0,
                false,
                0.0F,
                -1,
                false,
                movementSpeedForType(type));
    }

    /** A generic hostile target with an explicit movement-speed attribute. */
    static CombatTarget targetWithSpeed(
            int entityId, String type, double distance, double movementSpeed) {
        return new CombatTarget(
                entityId,
                type,
                UUID.nameUUIDFromBytes(("speed-" + entityId).getBytes()),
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
                movementSpeed);
    }

    static double movementSpeedForType(String type) {
        if (type == null) {
            return 0.0;
        }
        return switch (type) {
            case "minecraft:zombie",
                    "minecraft:zombie_villager",
                    "minecraft:husk",
                    "minecraft:drowned" -> 0.23;
            case "minecraft:skeleton", "minecraft:stray", "minecraft:bogged" -> 0.25;
            case "minecraft:creeper" -> 0.25;
            case "minecraft:player" -> 0.1;
            case "minecraft:spider", "minecraft:cave_spider" -> 0.30;
            case "minecraft:cow",
                    "minecraft:sheep",
                    "minecraft:pig",
                    "minecraft:chicken",
                    "minecraft:horse",
                    "minecraft:donkey",
                    "minecraft:mule",
                    "minecraft:llama",
                    "minecraft:trader_llama" -> 0.2;
            default -> 0.0;
        };
    }

    /** A skeleton-like ranged target: draws and holds the bow. */
    static CombatTarget drawingRangedTarget(int entityId, String type, double distance) {
        return drawingRangedTarget(entityId, type, distance, 20);
    }

    /** A skeleton-like target with an explicit draw-animation tick count. */
    static CombatTarget drawingRangedTarget(
            int entityId, String type, double distance, int rangedDrawTicks) {
        return new CombatTarget(
                entityId,
                type,
                UUID.nameUUIDFromBytes(("ranged-" + entityId + "-" + rangedDrawTicks).getBytes()),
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
                true,
                rangedDrawTicks,
                true,
                0.0F,
                -1,
                false,
                movementSpeedForType(type));
    }

    /**
     * A skeleton-like target aiming a fully charged crossbow. Both the
     * crossbow weapon fact and the charged/aiming flags are set, so the
     * reactive crossbow guard is actually exercised.
     */
    static CombatTarget aimedChargedCrossbowTarget(int entityId, double distance) {
        return new CombatTarget(
                entityId,
                "minecraft:skeleton",
                UUID.nameUUIDFromBytes(("aimed-crossbow-" + entityId).getBytes()),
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
                true,
                0.0F,
                -1,
                false,
                movementSpeedForType("minecraft:skeleton"),
                0.0,
                0.0,
                0.0,
                true,
                true,
                0.6,
                1.99,
                true);
    }

    /** A skeleton-like target that merely holds a bow, without drawing it. */
    static CombatTarget rangedWeaponTargetAt(
            int entityId, String type, double relativeX, double relativeZ) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                entityId,
                type,
                UUID.nameUUIDFromBytes(("ranged-weapon-" + entityId).getBytes()),
                relativeX,
                0.0,
                relativeZ,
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
                true,
                0.0F,
                -1,
                false,
                movementSpeedForType(type));
    }

    /** Ranged target at a relative position with an explicit LOS fact. */
    static CombatTarget rangedWeaponTargetAt(
            int entityId,
            String type,
            double relativeX,
            double relativeZ,
            boolean hasLos) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                entityId,
                type,
                UUID.nameUUIDFromBytes(("ranged-weapon-" + entityId).getBytes()),
                relativeX,
                0.0,
                relativeZ,
                distance,
                10.0F,
                true,
                distance <= 3.0,
                hasLos,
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
                true,
                0.0F,
                -1,
                false,
                movementSpeedForType(type));
    }

    /** A zombie-like melee target at an explicit position, optionally swinging. */
    static CombatTarget zombieAt(int entityId, double relativeX, double relativeZ, boolean swinging) {
        double distance = Math.hypot(relativeX, relativeZ);
        return new CombatTarget(
                entityId,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("zombie-at-" + entityId).getBytes()),
                relativeX,
                0.0,
                relativeZ,
                distance,
                10.0F,
                true,
                distance <= 3.0,
                true,
                false,
                true,
                false,
                false,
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
                0.23);
    }

    static CombatTarget rangedWeaponTarget(int entityId, String type, double distance) {
        return new CombatTarget(
                entityId,
                type,
                UUID.nameUUIDFromBytes(("ranged-weapon-" + entityId).getBytes()),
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
                true,
                0.0F,
                -1,
                false,
                movementSpeedForType(type));
    }

    static CombatTarget creeperTarget(
            int entityId, double distance, float creeperSwell, boolean creeperPowered) {
        return creeperTarget(
                entityId,
                distance,
                true,
                20.0F,
                creeperSwell,
                creeperSwell > 0.0F,
                creeperPowered);
    }

    static CombatTarget creeperTarget(
            int entityId,
            double distance,
            boolean alive,
            float health,
            float creeperSwell,
            boolean creeperPowered) {
        return creeperTarget(
                entityId,
                distance,
                alive,
                health,
                creeperSwell,
                creeperSwell > 0.0F,
                creeperPowered);
    }

    /**
     * A creeper whose vanilla fuse direction is lit but whose sampled swell is
     * unreadable/zero, so {@code creeperFuseTicks} is -1; used to exercise the
     * conservative direction-flag fallback.
     */
    static CombatTarget creeperUnreadableFuseTarget(
            int entityId, double distance, float creeperSwell, boolean creeperPowered) {
        return creeperTarget(
                entityId, distance, true, 20.0F, creeperSwell, true, -1, creeperPowered);
    }

    /** A creeper in the last-6-tick parry window (swell 0.89 -> fuse 5). */
    static CombatTarget creeperParryTarget(
            int entityId, double distance, boolean creeperPowered) {
        return creeperTarget(
                entityId, distance, true, 20.0F, 0.89F, true, creeperPowered);
    }

    static CombatTarget creeperTarget(
            int entityId,
            double distance,
            boolean alive,
            float health,
            float creeperSwell,
            boolean creeperSwelling,
            boolean creeperPowered) {
        int creeperFuseTicks = MinecraftCombatBody.creeperFuseTicks(creeperSwelling, creeperSwell);
        return creeperTarget(
                entityId,
                distance,
                alive,
                health,
                creeperSwell,
                creeperSwelling,
                creeperFuseTicks,
                creeperPowered);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    static CombatTarget creeperTarget(
            int entityId,
            double distance,
            boolean alive,
            float health,
            float creeperSwell,
            boolean creeperSwelling,
            int creeperFuseTicks,
            boolean creeperPowered) {
        return new CombatTarget(
                entityId,
                "minecraft:creeper",
                UUID.nameUUIDFromBytes(("creeper-" + entityId).getBytes()),
                0.0,
                0.0,
                distance,
                distance,
                health,
                alive,
                distance <= 3.0,
                true,
                false,
                true,
                true,
                false,
                false,
                false,
                creeperSwelling,
                false,
                false,
                false,
                0,
                false,
                creeperSwell,
                creeperFuseTicks,
                creeperPowered,
                0.25);
    }

    static InventorySlot foodSlot(int slot, String id, int nutrition, float saturation) {
        return new InventorySlot(slot, id, 1, false, true, nutrition, saturation);
    }

    static InventorySnapshot inventory(int selectedSlot, Map<Integer, String> items) {
        return inventory(selectedSlot, items, null);
    }

    static InventorySnapshot inventory(int selectedSlot, Map<Integer, String> items, String offhandItem) {
        return inventory(selectedSlot, items, offhandItem, Set.of());
    }

    static InventorySnapshot inventory(
            int selectedSlot,
            Map<Integer, String> items,
            String offhandItem,
            Set<Integer> infiniteSlots) {
        return inventory(selectedSlot, items, offhandItem, infiniteSlots, Set.of());
    }

    static InventorySnapshot inventory(
            int selectedSlot,
            Map<Integer, String> items,
            String offhandItem,
            Set<Integer> infiniteSlots,
            Set<Integer> chargedCrossbowSlots) {
        List<InventorySlot> inventory = new ArrayList<>(36);
        for (int slot = 0; slot < 36; slot++) {
            String item = items == null ? null : items.get(slot);
            inventory.add(item == null
                    ? InventorySlot.empty(slot)
                    : new InventorySlot(
                            slot,
                            item,
                            1,
                            infiniteSlots != null && infiniteSlots.contains(slot),
                            chargedCrossbowSlots != null && chargedCrossbowSlots.contains(slot)));
        }
        List<InventorySlot> offhand = new ArrayList<>(1);
        offhand.add(
                offhandItem == null
                        ? InventorySlot.empty(40)
                        : new InventorySlot(40, offhandItem, 1));
        return new InventorySnapshot(selectedSlot, inventory, offhand, List.of());
    }

    /** A hostile with an explicit hitbox width (both-side reach tests). */
    static CombatTarget targetWithWidth(
            int entityId, String type, double distance, double width) {
        return new CombatTarget(
                entityId,
                type,
                UUID.nameUUIDFromBytes(("width-" + entityId).getBytes()),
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
                movementSpeedForType(type),
                0.0,
                0.0,
                0.0,
                false,
                false,
                width,
                1.8,
                false);
    }

    /** Target with an explicit eye-relative offset, AABB size and LOS. */
    static CombatTarget targetVolume(
            double distance, double relativeY, boolean hasLos, double width, double height) {
        return new CombatTarget(
                1,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes("volume-target".getBytes()),
                0.0,
                relativeY,
                distance,
                distance,
                10.0F,
                true,
                true,
                hasLos,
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
                movementSpeedForType("minecraft:zombie"),
                0.0,
                0.0,
                0.0,
                false,
                false,
                width,
                height,
                false);
    }

    /** Player sample with an explicit attack charge (inter-swing tests). */
    static CombatBody.PlayerState playerState(float health, float attackStrength) {
        return new CombatBody.PlayerState(
                PLAYER_UUID,
                health,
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
                attackStrength,
                "minecraft:iron_sword",
                1,
                0,
                null,
                0,
                "Player",
                -1,
                false,
                null,
                0,
                null,
                20,
                5.0F,
                false,
                false);
    }

    static CombatBody.PlayerState playerState() {
        return playerState(20.0F);
    }

    static CombatBody.PlayerState playerState(float health) {
        return playerState(
                health,
                false,
                false,
                false,
                false,
                true,
                false,
                0.0,
                0.0F,
                0.0F,
                "minecraft:iron_sword",
                1);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    static CombatBody.PlayerState playerState(
            float health,
            boolean dead,
            boolean creative,
            boolean spectator,
            boolean blocking,
            boolean onGround,
            boolean sprinting,
            double fallDistance,
            float yaw,
            float pitch,
            String mainHandItem,
            int tickCount) {
        return new CombatBody.PlayerState(
                PLAYER_UUID,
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
                1.0F,
                mainHandItem,
                tickCount,
                0,
                null,
                0,
                "Player",
                -1,
                false,
                null,
                0,
                null,
                20,
                5.0F,
                false,
                false);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    static CombatBody.PlayerState playerState(
            float health,
            boolean dead,
            boolean creative,
            boolean spectator,
            boolean blocking,
            boolean onGround,
            boolean sprinting,
            double fallDistance,
            float yaw,
            float pitch,
            String mainHandItem,
            int tickCount,
            int hurtTime) {
        return new CombatBody.PlayerState(
                PLAYER_UUID,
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
                1.0F,
                mainHandItem,
                tickCount,
                hurtTime,
                null,
                0,
                "Player",
                -1,
                false,
                null,
                0,
                null,
                20,
                5.0F,
                false,
                false);
    }
}
