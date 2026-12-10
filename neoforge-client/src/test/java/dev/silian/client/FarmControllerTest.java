package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class FarmControllerTest {
    private static final String WHEAT = "minecraft:wheat";
    private static final String SEED = "minecraft:wheat_seeds";
    private static final String BONE_MEAL = "minecraft:bone_meal";

    @Test
    void plantRejectsNonFarmlandSoil() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.plantCheck = validPlantCheck();
        body.plantCheck = new PlantCheck(
                true, true, WHEAT, false, true, true, true, 2.0, true, true);
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.plant(SEED, 0, 64, 0));
        assertEquals("not_farmland", error.code());
        assertEquals(FarmStatus.FAILED, controller.status().state());
        assertEquals("not_farmland", controller.status().reason());
        assertEquals(0, body.plantCalls);
    }

    @Test
    void plantRejectsMissingSeedItem() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.hasItem = false;
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.plant(SEED, 0, 64, 0));
        assertEquals("no_seed", error.code());
        assertEquals(0, body.plantCalls);
    }

    @Test
    void plantRejectsNonSeedItem() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.plantCheck = PlantCheck.notSeed();
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.plant("minecraft:dirt", 0, 64, 0));
        assertEquals("no_seed", error.code());
        assertEquals(0, body.plantCalls);
    }

    @Test
    void plantRejectsScreenOpen() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.cancellation = "screen_open";
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.plant(SEED, 0, 64, 0));
        assertEquals("screen_open", error.code());
        assertEquals(409, error.httpStatus());
    }

    @Test
    void plantRejectsOutOfReach() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.plantCheck = new PlantCheck(
                true, true, WHEAT, true, true, true, true, 9.0, false, true);
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.plant(SEED, 0, 64, 0));
        assertEquals("out_of_reach", error.code());
        assertEquals(0, body.plantCalls);
    }

    @Test
    void plantSuccessUsesOneVanillaInteraction() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        FarmController controller = new FarmController(body, new FakeBreakBody());

        FarmStatus status = controller.plant(SEED, 1, 64, 2);

        assertEquals(FarmStatus.ACTION_PLANT, status.action());
        assertEquals(FarmStatus.DONE, status.state());
        assertEquals(SEED, status.item());
        assertEquals(WHEAT, status.block());
        assertEquals(1, body.plantCalls);
        assertEquals(SEED, body.usedItem);
        assertEquals(1, body.usedX);
        assertEquals(64, body.usedY);
        assertEquals(2, body.usedZ);
    }

    @Test
    void bonemealRejectsMatureOrNonCropTarget() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(7, 7, false, "break");
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.bonemeal(0, 64, 0));
        assertEquals("no_bonemeal", error.code());
        assertEquals(0, body.bonemealCalls);

        body.probe = new BlockProbe(
                true, "minecraft:stone", false, -1, -1, false, false, null,
                false, -1, false, -1.0, null, -1, false, -1.0, false,
                15, 15, 0, 2.0, true, true);
        error = assertThrows(ClientException.class, () -> controller.bonemeal(0, 64, 0));
        assertEquals("no_bonemeal", error.code());
    }

    @Test
    void bonemealRejectsMissingBoneMeal() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(4, 7, true, "break");
        body.hasItem = false;
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.bonemeal(0, 64, 0));
        assertEquals("no_bonemeal", error.code());
        assertEquals(0, body.bonemealCalls);
    }

    @Test
    void bonemealSuccessUsesBoneMeal() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(4, 7, true, "break");
        FarmController controller = new FarmController(body, new FakeBreakBody());

        FarmStatus status = controller.bonemeal(0, 64, 0);

        assertEquals(FarmStatus.DONE, status.state());
        assertEquals(BONE_MEAL, status.item());
        assertEquals(1, body.bonemealCalls);
        assertEquals(BONE_MEAL, body.usedItem);
    }

    @Test
    void harvestRejectsImmatureCrop() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(3, 7, true, "break");
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.harvest(0, 64, 0));
        assertEquals("not_ready", error.code());
    }

    @Test
    void harvestRejectsFullInventory() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(7, 7, false, "break");
        body.inventoryFull = true;
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.harvest(0, 64, 0));
        assertEquals("inventory_full", error.code());
        assertEquals(409, error.httpStatus());
    }

    @Test
    void harvestRejectsOutOfReach() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(7, 7, false, "break");
        body.probe = new BlockProbe(
                true, WHEAT, true, 7, 7, true, false, "break",
                false, -1, false, -1.0, "minecraft:farmland", 7, true, 2.0, false,
                15, 15, 0, 5.0, false, true);
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.harvest(0, 64, 0));
        assertEquals("out_of_reach", error.code());
    }

    @Test
    void harvestStartsPrivateBreakAndCompletes() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(7, 7, false, "break");
        FakeBreakBody breakBody = new FakeBreakBody();
        FarmController controller = new FarmController(body, breakBody);

        FarmStatus started = controller.harvest(1, 64, 2);

        assertEquals(FarmStatus.ACTION_HARVEST, started.action());
        assertEquals(FarmStatus.BREAKING, started.state());
        assertEquals(WHEAT, started.block());
        assertEquals(1, started.x());
        assertEquals(64, started.y());
        assertEquals(2, started.z());
        assertTrue(controller.isActive());

        for (int tick = 0; tick < 5 && controller.isActive(); tick++) {
            controller.onClientTick();
        }

        assertTrue(breakBody.startCalls >= 1);
        assertFalse(controller.isActive());
        FarmStatus done = controller.status();
        assertEquals(FarmStatus.DONE, done.state());
        assertEquals(WHEAT, done.block());
        assertTrue(done.ready());
    }

    @Test
    void harvestRightClickCropUsesEmptyHand() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(2, 3, true, FarmPlanner.HARVEST_USE);
        FarmController controller = new FarmController(body, new FakeBreakBody());

        FarmStatus status = controller.harvest(0, 64, 0);

        assertEquals(FarmStatus.DONE, status.state());
        assertEquals(1, body.emptyHarvestCalls);
        assertFalse(controller.isActive());
    }

    @Test
    void tillRejectsNonHoe() {
        FakeFarmBody body = new FakeFarmBody();
        body.tillCheck = TillCheck.notHoe();
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.till("minecraft:iron_hoe", 0, 64, 0));
        assertEquals("no_hoe", error.code());
        assertEquals(0, body.tillCalls);
    }

    @Test
    void tillRejectsNonTillableTarget() {
        FakeFarmBody body = new FakeFarmBody();
        body.tillCheck = new TillCheck(true, true, false, true, null, 2.0, true, true);
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.till("minecraft:iron_hoe", 0, 64, 0));
        assertEquals("not_tillable", error.code());
        assertEquals(0, body.tillCalls);
    }

    @Test
    void tillSuccessUsesOneVanillaInteraction() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        FarmController controller = new FarmController(body, new FakeBreakBody());

        FarmStatus status = controller.till("minecraft:iron_hoe", 0, 64, 0);

        assertEquals(FarmStatus.ACTION_TILL, status.action());
        assertEquals(FarmStatus.DONE, status.state());
        assertEquals("minecraft:farmland", status.block());
        assertEquals(1, body.tillCalls);
        assertEquals("minecraft:iron_hoe", body.usedItem);
    }

    @Test
    void feedRejectsBabyOrCooldownAnimal() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.animalProbe = animal(true, -1200, true, false);
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.feed(3, "minecraft:wheat"));
        assertEquals("not_breedable", error.code());
        assertEquals(0, body.feedCalls);

        body.animalProbe = animal(false, 6000, true, false);
        error = assertThrows(ClientException.class, () -> controller.feed(3, "minecraft:wheat"));
        assertEquals("not_breedable", error.code());
    }

    @Test
    void feedRejectsWrongFood() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.animalProbe = new AnimalProbe(
                true, true, true, 3, "minecraft:cow", false, 0, false, false, 0,
                true, false, "minecraft:stone", 2.0, true, true);
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.feed(3, "minecraft:stone"));
        assertEquals("no_food", error.code());
        assertEquals(0, body.feedCalls);
    }

    @Test
    void feedRejectsOutOfReach() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.animalProbe = new AnimalProbe(
                true, true, true, 3, "minecraft:cow", false, 0, false, false, 0,
                true, true, "minecraft:wheat", 9.0, false, true);
        FarmController controller = new FarmController(body, new FakeBreakBody());

        ClientException error = assertThrows(
                ClientException.class, () -> controller.feed(3, "minecraft:wheat"));
        assertEquals("out_of_reach", error.code());
    }

    @Test
    void feedSuccessUsesOneEntityInteraction() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        FarmController controller = new FarmController(body, new FakeBreakBody());

        FarmStatus status = controller.feed(3, "minecraft:wheat");

        assertEquals(FarmStatus.ACTION_FEED, status.action());
        assertEquals(FarmStatus.DONE, status.state());
        assertEquals(3, status.entityId());
        assertEquals("minecraft:wheat", status.item());
        assertEquals(1, body.feedCalls);
    }

    @Test
    void screenOpenIsRejected() {
        FakeFarmBody body = new FakeFarmBody();
        body.cancellation = "screen_open";
        FarmController controller = new FarmController(body, new FakeBreakBody());
        ClientException screen = assertThrows(
                ClientException.class, () -> controller.feed(3, "minecraft:wheat"));
        assertEquals("screen_open", screen.code());
    }

    @Test
    void harvestSingleFlightAndStop() throws Exception {
        FakeFarmBody body = new FakeFarmBody();
        body.probe = probe(7, 7, false, "break");
        FarmController controller = new FarmController(body, new FakeBreakBody());
        controller.harvest(0, 64, 0);
        ClientException busy = assertThrows(
                ClientException.class, () -> controller.harvest(0, 64, 0));
        assertEquals("farm_busy", busy.code());
        controller.stop("stop_requested");
        assertEquals(FarmStatus.CANCELLED, controller.status().state());
    }

    private static PlantCheck validPlantCheck() {
        return new PlantCheck(true, true, WHEAT, true, true, true, true, 2.0, true, true);
    }

    private static BlockProbe probe(int age, int maxAge, boolean bonemeal, String harvestMode) {
        boolean ready = age >= maxAge
                || (FarmPlanner.HARVEST_USE.equals(harvestMode) && age >= maxAge - 1);
        return new BlockProbe(
                true,
                WHEAT,
                true,
                age,
                maxAge,
                ready,
                bonemeal,
                harvestMode,
                false,
                -1,
                false,
                -1.0,
                "minecraft:farmland",
                7,
                true,
                2.0,
                true,
                15,
                15,
                0,
                2.0,
                true,
                true);
    }

    private static AnimalProbe animal(boolean baby, int age, boolean breedable, boolean food) {
        return new AnimalProbe(
                true,
                true,
                true,
                3,
                "minecraft:cow",
                baby,
                age,
                age > 0,
                false,
                0,
                breedable,
                food,
                "minecraft:wheat",
                2.0,
                true,
                true);
    }

    private static final class FakeFarmBody implements FarmBody {
        private String cancellation;
        private PlantCheck plantCheck = validPlantCheck();
        private BlockProbe probe = FarmControllerTest.probe(7, 7, false, "break");
        private TillCheck tillCheck = new TillCheck(
                true, true, true, true, "minecraft:farmland", 2.0, true, true);
        private AnimalProbe animalProbe = animal(false, 0, true, true);
        private boolean hasItem = true;
        private boolean inventoryFull;
        private String useResult = "success";
        private int plantCalls;
        private int bonemealCalls;
        private int tillCalls;
        private int feedCalls;
        private int emptyHarvestCalls;
        private String usedItem;
        private int usedX;
        private int usedY;
        private int usedZ;

        @Override
        public NavPlayerState playerState() {
            return new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        }

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public double blockInteractionRange() {
            return 4.5;
        }

        @Override
        public double entityInteractionRange() {
            return 3.0;
        }

        @Override
        public boolean inventoryFull() {
            return inventoryFull;
        }

        @Override
        public boolean hasUsableItem(String itemId) {
            return hasItem;
        }

        @Override
        public FarmScan scan(double radius) {
            return new FarmScan(radius, 15, 15, 0, List.of(), List.of(), List.of(), List.of(), false);
        }

        @Override
        public BlockProbe probe(GatherBlock pos) {
            return probe;
        }

        @Override
        public PlantCheck plantCheck(String seedItem, GatherBlock soil) {
            return plantCheck;
        }

        @Override
        public TillCheck tillCheck(String hoeItem, GatherBlock pos) {
            return tillCheck;
        }

        @Override
        public AnimalProbe probeAnimal(int entityId, String itemId) {
            return animalProbe;
        }

        @Override
        public String useItemOnBlock(String itemId, GatherBlock block) {
            if (SEED.equals(itemId)) {
                plantCalls++;
            } else if (BONE_MEAL.equals(itemId)) {
                bonemealCalls++;
            } else if (itemId.endsWith("_hoe")) {
                tillCalls++;
            }
            usedItem = itemId;
            usedX = block.x();
            usedY = block.y();
            usedZ = block.z();
            return useResult;
        }

        @Override
        public String useEmptyHandOnBlock(GatherBlock block) {
            emptyHarvestCalls++;
            return useResult;
        }

        @Override
        public String interactEntity(String itemId, int entityId) {
            feedCalls++;
            usedItem = itemId;
            return useResult;
        }
    }

    private static final class FakeBreakBody implements BreakBody {
        private boolean air;
        private String cancellation;
        private String hazard;
        private int startCalls;

        @Override
        public void executeOnClientThread(Runnable task) {
            task.run();
        }

        @Override
        public NavSnapshot captureSnapshot(int maxDistance) {
            throw new UnsupportedOperationException("farm harvest never captures navigation snapshots");
        }

        @Override
        public NavPlayerState playerState() {
            return new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        }

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public String hazardReason() {
            return hazard;
        }

        @Override
        public double blockInteractionRange() {
            return 4.5;
        }

        @Override
        public GatherTool selectTool(GatherBlock block) {
            return new GatherTool(0, "minecraft:iron_hoe", 1.0F, 100, false);
        }

        @Override
        public Direction bestFace(GatherBlock block, boolean requireExposed) {
            return Direction.UP;
        }

        @Override
        public void aimAt(GatherBlock block, Direction face) {}

        @Override
        public boolean aimReady(GatherBlock block, Direction face) {
            return true;
        }

        @Override
        public double aimErrorDegrees(GatherBlock block, Direction face) {
            return 0.0;
        }

        @Override
        public void startBreak(GatherBlock block, Direction face) {
            startCalls++;
            air = true;
        }

        @Override
        public void stopBreak(GatherBlock block, Direction face) {}

        @Override
        public void abortBreak(GatherBlock block, Direction face) {}

        @Override
        public void swing(GatherBlock block) {}

        @Override
        public void showBreakProgress(GatherBlock block, int stage) {}

        @Override
        public void clearBreakProgress(GatherBlock block) {}

        @Override
        public boolean isAir(GatherBlock block) {
            return air;
        }

        @Override
        public int breakTicks(GatherBlock block, GatherTool tool) {
            return 1;
        }

        @Override
        public List<UUID> scanDrops(List<GatherBlock> blocks, Set<String> dropItemIds) {
            return List.of();
        }

        @Override
        public List<UUID> scanDropsNear(Set<String> dropItemIds, double radius) {
            return List.of();
        }

        @Override
        public boolean dropExists(UUID uuid) {
            return false;
        }

        @Override
        public double dropDistance(UUID uuid) {
            return Double.POSITIVE_INFINITY;
        }

        @Override
        public NavPoint safeStandNearDrop(UUID uuid, double pickupRadius) {
            return null;
        }

        @Override
        public int inventoryCount() {
            return 0;
        }

        @Override
        public int countItems(Set<String> itemIds) {
            return 0;
        }

        @Override
        public boolean inventoryFull() {
            return false;
        }

        @Override
        public NavigationStatus navigatePoint(NavPoint point) {
            return NavigationStatus.idle();
        }

        @Override
        public NavigationStatus navigationStatus() {
            return NavigationStatus.idle();
        }

        @Override
        public void stopNavigation() {}

        @Override
        public void clearInput() {}

        @Override
        public String blockIdAt(GatherBlock block) {
            return WHEAT;
        }

        @Override
        public float destroySpeed(GatherBlock block) {
            return 1.0F;
        }

        @Override
        public double distanceFromEye(GatherBlock block) {
            return 2.0;
        }

        @Override
        public List<Direction> exposedFaces(GatherBlock block) {
            return List.of(Direction.UP);
        }

        @Override
        public boolean hazardAdjacent(GatherBlock block) {
            return false;
        }
    }
}
