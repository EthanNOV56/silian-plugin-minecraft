package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

final class FarmPlannerTest {
    @Test
    void matureCropIsReadyAndNotBonemealable() {
        FarmView view = FarmPlanner.view(scan(List.of(crop(7, 7, false, "break")), List.of(), List.of(), List.of()));

        assertEquals(1, view.ready());
        assertNull(view.reason());
        FarmView.Crop crop = view.crops().get(0);
        assertTrue(crop.ready());
        assertNull(crop.reason());
        assertEquals(1.0, crop.growth(), 1.0E-9);
        assertFalse(crop.bonemeal());
        assertEquals("minecraft:wheat", crop.block());
        assertEquals("minecraft:farmland", crop.soil());
        assertEquals(7, crop.moisture());
        assertTrue(crop.hydrated());
        assertEquals(4.0, crop.waterDistance(), 1.0E-9);
    }

    @Test
    void immatureCropIsNotReadyAndKeepsBonemealFact() {
        FarmView view = FarmPlanner.view(scan(List.of(crop(3, 7, true, "break")), List.of(), List.of(), List.of()));

        assertEquals(0, view.ready());
        assertEquals("no_ready_crops", view.reason());
        FarmView.Crop crop = view.crops().get(0);
        assertFalse(crop.ready());
        assertEquals("not_ready", crop.reason());
        assertTrue(crop.bonemeal());
        assertEquals(3.0 / 7.0, crop.growth(), 1.0E-9);
    }

    @Test
    void rightClickCropIsReadyOneAgeBeforeMaximum() {
        FarmView.Crop penultimate = FarmPlannerTestSupport.onlyCrop(
                FarmPlanner.view(scan(List.of(crop(2, 3, true, FarmPlanner.HARVEST_USE)),
                        List.of(), List.of(), List.of())));
        assertTrue(penultimate.ready());
        assertEquals(2.0 / 3.0, penultimate.growth(), 1.0E-9);

        FarmView.Crop early = FarmPlannerTestSupport.onlyCrop(
                FarmPlanner.view(scan(List.of(crop(1, 3, true, FarmPlanner.HARVEST_USE)),
                        List.of(), List.of(), List.of())));
        assertFalse(early.ready());
        assertEquals("not_ready", early.reason());
    }

    @Test
    void emptyScanReportsNoCropsAndCarriesLight() {
        FarmView view = FarmPlanner.view(scan(List.of(), List.of(), List.of(), List.of()));

        assertEquals(0, view.ready());
        assertEquals("no_crops", view.reason());
        assertEquals(12, view.light().level());
        assertEquals(12, view.light().sky());
        assertEquals(0, view.light().block());
        assertTrue(view.crops().isEmpty());
    }

    @Test
    void soilWaterAndLightFactsAreCarried() {
        FarmScan scan = new FarmScan(
                6.0,
                14,
                14,
                0,
                List.of(crop(3, 7, true, "break")),
                List.of(new SoilFact(0, 63, 0, "minecraft:farmland", 6, true, 2.5, "minecraft:wheat", 14, 2.0)),
                List.of(new WaterFact(2, 63, 0, "minecraft:water", 2.5)),
                List.of(animal(3, "minecraft:cow", false, 0, false, false, 0, true, true, "minecraft:wheat")),
                true);

        FarmView view = FarmPlanner.view(scan);

        assertEquals(6, view.soil().get(0).moisture());
        assertTrue(view.soil().get(0).hydrated());
        assertEquals(2.5, view.soil().get(0).waterDistance(), 1.0E-9);
        assertEquals("minecraft:wheat", view.soil().get(0).crop());
        assertEquals("minecraft:water", view.water().get(0).block());
        FarmView.Animal cow = view.animals().get(0);
        assertEquals(3, cow.entityId());
        assertFalse(cow.baby());
        assertFalse(cow.cooldown());
        assertFalse(cow.inLove());
        assertTrue(cow.breedable());
        assertTrue(cow.canFeed());
        assertEquals("minecraft:wheat", cow.food());
        assertTrue(view.truncated());
    }

    @Test
    void animalBabyAndCooldownFactsAreExplicit() {
        FarmView view = FarmPlanner.view(scan(
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        animal(1, "minecraft:cow", true, -1200, false, false, 0, false, false, "minecraft:wheat"),
                        animal(2, "minecraft:cow", false, 6000, true, false, 0, false, false, "minecraft:wheat"),
                        animal(3, "minecraft:cow", false, 0, false, true, 600, false, true, "minecraft:wheat"))));

        FarmView.Animal baby = view.animals().get(0);
        assertTrue(baby.baby());
        assertFalse(baby.cooldown());
        assertFalse(baby.breedable());
        FarmView.Animal cooldown = view.animals().get(1);
        assertTrue(cooldown.cooldown());
        assertFalse(cooldown.breedable());
        FarmView.Animal inLove = view.animals().get(2);
        assertTrue(inLove.inLove());
        assertEquals(600, inLove.inLoveTicks());
        assertFalse(inLove.breedable());
    }

    @Test
    void cropAndAnimalListsAreCappedAndFlagTruncation() {
        List<CropFact> crops = new ArrayList<>();
        for (int i = 0; i < FarmPlanner.MAX_CROPS + 5; i++) {
            crops.add(crop(3, 7, true, "break"));
        }
        List<AnimalFact> animals = new ArrayList<>();
        for (int i = 0; i < FarmPlanner.MAX_ANIMALS + 5; i++) {
            animals.add(animal(i + 1, "minecraft:cow", false, 0, false, false, 0, true, true, "minecraft:wheat"));
        }
        FarmView view = FarmPlanner.view(scan(crops, List.of(), List.of(), animals));

        assertEquals(FarmPlanner.MAX_CROPS, view.crops().size());
        assertEquals(FarmPlanner.MAX_ANIMALS, view.animals().size());
        assertTrue(view.truncated());
    }

    @Test
    void jsonUsesAdditiveDocumentedKeys() {
        JsonObject json = FarmPlanner.view(scan(
                        List.of(crop(3, 7, true, "break")), List.of(), List.of(), List.of()))
                .toJson();

        assertTrue(json.has("radius"));
        assertTrue(json.has("crops"));
        assertTrue(json.has("soil"));
        assertTrue(json.has("water"));
        assertTrue(json.has("animals"));
        assertTrue(json.has("light"));
        assertEquals(0, json.get("ready").getAsInt());
        assertEquals("no_ready_crops", json.get("reason").getAsString());
        JsonObject crop = json.getAsJsonArray("crops").get(0).getAsJsonObject();
        assertEquals("not_ready", crop.get("reason").getAsString());
        assertTrue(crop.get("bonemeal").getAsBoolean());
        assertTrue(crop.has("sky_light"));
        assertTrue(crop.has("block_light"));
    }

    private static FarmScan scan(
            List<CropFact> crops, List<SoilFact> soil, List<WaterFact> water, List<AnimalFact> animals) {
        return new FarmScan(6.0, 12, 12, 0, crops, soil, water, animals, false);
    }

    private static CropFact crop(int age, int maxAge, boolean bonemeal, String harvestMode) {
        return new CropFact(
                0,
                64,
                0,
                "minecraft:wheat",
                age,
                maxAge,
                bonemeal,
                harvestMode,
                "minecraft:farmland",
                7,
                true,
                4.0,
                12,
                12,
                0,
                2.0,
                true,
                true);
    }

    private static AnimalFact animal(
            int entityId,
            String type,
            boolean baby,
            int age,
            boolean cooldown,
            boolean inLove,
            int inLoveTicks,
            boolean breedable,
            boolean canFeed,
            String food) {
        return new AnimalFact(
                entityId,
                type,
                baby,
                age,
                cooldown,
                inLove,
                inLoveTicks,
                breedable,
                canFeed,
                food,
                3.0,
                true,
                true);
    }

    private static final class FarmPlannerTestSupport {
        private static FarmView.Crop onlyCrop(FarmView view) {
            assertEquals(1, view.crops().size());
            return view.crops().get(0);
        }
    }
}
