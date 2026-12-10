package dev.silian.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure elytra-fact builders shared by the E7 tests. Defaults describe a
 * healthy equipped elytra standing on clear ground; each test states only the
 * fact it cares about.
 */
final class ElytraFixtures {
    static final int MAX_DURABILITY = 432;

    private ElytraFixtures() {}

    static InventorySlot inventorySlot(int slot, String id, int count, int maxDamage, int damage) {
        return new InventorySlot(
                slot, id, count, false, false, 0, 0.0F, false, 0.0, 64, maxDamage, damage);
    }

    static InventorySlot elytraSlot(int slot, int remaining) {
        return inventorySlot(
                slot, ElytraEquipment.ELYTRA_ID, 1, MAX_DURABILITY, MAX_DURABILITY - remaining);
    }

    static InventorySlot fireworkSlot(int slot, int count) {
        return inventorySlot(slot, ElytraEquipment.FIREWORK_ID, count, 0, 0);
    }

    static ElytraEquipment equipped(int remaining) {
        return equipment(ElytraItemFact.of(elytraSlot(ElytraEquipment.CHEST_SLOT, remaining)), 1, List.of(), 0, false);
    }

    static ElytraEquipment equippedWithFireworks(int remaining, int hotbarSlot, int count) {
        return equipment(
                ElytraItemFact.of(elytraSlot(ElytraEquipment.CHEST_SLOT, remaining)),
                1,
                List.of(new ElytraFireworks.Slot(hotbarSlot, count)),
                count,
                false);
    }

    static ElytraEquipment equippedWithRocketActive(int remaining) {
        return equipment(
                ElytraItemFact.of(elytraSlot(ElytraEquipment.CHEST_SLOT, remaining)),
                1,
                List.of(new ElytraFireworks.Slot(0, 3)),
                3,
                true);
    }

    static ElytraEquipment unequipped(int elytraInInventory) {
        return equipment(ElytraItemFact.empty(ElytraEquipment.CHEST_SLOT), elytraInInventory, List.of(), 0, false);
    }

    static ElytraEquipment noElytra() {
        return equipment(ElytraItemFact.empty(ElytraEquipment.CHEST_SLOT), 0, List.of(), 0, false);
    }

    static ElytraEquipment emptyChestWithDiamondChestplate() {
        return equipment(ElytraItemFact.empty(ElytraEquipment.CHEST_SLOT), 0, List.of(), 0, false);
    }

    static ElytraEquipment equipment(
            ElytraItemFact chest,
            int elytraCount,
            List<ElytraFireworks.Slot> hotbar,
            int hotbarCount,
            boolean rocketActive) {
        int offhandCount = 0;
        int usable = hotbar.isEmpty() ? ElytraFireworks.NO_SLOT : hotbar.get(0).slot();
        int total = hotbarCount + offhandCount;
        return new ElytraEquipment(
                chest,
                elytraCount,
                new ElytraFireworks(
                        total,
                        hotbarCount,
                        hotbar,
                        offhandCount,
                        0,
                        usable,
                        false,
                        rocketActive));
    }

    static ElytraEquipment withOffhandFirework(ElytraEquipment base, int count) {
        ElytraFireworks fireworks = base.fireworks();
        return new ElytraEquipment(
                base.chest(),
                base.elytraCount(),
                new ElytraFireworks(
                        fireworks.totalCount() + count,
                        fireworks.hotbarCount(),
                        fireworks.hotbarSlots(),
                        count,
                        fireworks.selectedSlot(),
                        fireworks.usableSlot(),
                        true,
                        fireworks.rocketActive()));
    }

    static ElytraMotion grounded() {
        return at(0.5, 64.0, 0.5, true, false);
    }

    static ElytraMotion falling() {
        return at(0.5, 100.0, 0.5, false, false);
    }

    static ElytraMotion gliding() {
        return at(0.5, 100.0, 0.5, false, true);
    }

    static ElytraMotion at(double x, double y, double z, boolean onGround, boolean fallFlying) {
        return new ElytraMotion(
                x,
                y,
                z,
                y + 1.62,
                0.0F,
                0.0F,
                0.0,
                fallFlying ? -0.1 : -0.5,
                0.0,
                0.0,
                fallFlying ? -0.1 : -0.5,
                onGround,
                fallFlying,
                fallFlying ? "fall_flying" : onGround ? "standing" : "standing",
                fallFlying ? 20 : 0,
                y - 64,
                3.0,
                -64,
                320,
                100);
    }

    static ElytraHazards clear() {
        return ElytraHazards.empty();
    }

    static ElytraHazards hazards(String... codes) {
        List<String> list = new ArrayList<>(List.of(codes));
        boolean water = list.contains(ElytraHazards.WATER);
        boolean lava = list.contains(ElytraHazards.LAVA);
        boolean wall = list.contains(ElytraHazards.WALL);
        boolean border = list.contains(ElytraHazards.BORDER);
        boolean ceiling = list.contains(ElytraHazards.CEILING);
        boolean levitation = list.contains(ElytraHazards.LEVITATION);
        return new ElytraHazards(
                water,
                lava,
                false,
                wall,
                border,
                border,
                border ? 4.0 : Double.POSITIVE_INFINITY,
                ceiling ? 1 : 8,
                ceiling,
                false,
                false,
                levitation,
                list);
    }

    static ElytraLandingScan landing(int count) {
        List<ElytraLanding> candidates = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            candidates.add(new ElytraLanding(index, 64, 0, "minecraft:grass_block", index + 1.0, 36.0, true, index + 1.0));
        }
        return new ElytraLandingScan(candidates, count, false, count == 0 ? ElytraLandingScan.NO_SAFE_GROUND : null);
    }

    /** Configurable pure body used by the view and controller tests. */
    static final class FakeBody implements ElytraBody {
        boolean ready = true;
        String cancellation;
        ElytraEquipment equipment = equipped(300);
        ElytraMotion motion = grounded();
        ElytraHazards hazards = clear();
        ElytraLandingScan landing = landing(2);
        int landingScans;
        ElytraScanOptions lastOptions;
        ClientException fireworkFailure;
        int fireworkCalls;
        boolean fireworkOffhand;

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public boolean playerReady() {
            return ready;
        }

        @Override
        public ElytraEquipment equipment() throws ClientException {
            if (equipment == null) {
                throw new ClientException(409, "player_not_ready", "No player");
            }
            return equipment;
        }

        @Override
        public ElytraMotion motion() {
            return motion;
        }

        @Override
        public ElytraHazards hazards() {
            return hazards;
        }

        @Override
        public ElytraLandingScan landingScan(ElytraScanOptions options) {
            landingScans++;
            lastOptions = options;
            return landing;
        }

        @Override
        public void useFirework(boolean offhand) throws ClientException {
            fireworkCalls++;
            fireworkOffhand = offhand;
            if (fireworkFailure != null) {
                throw fireworkFailure;
            }
        }
    }
}
