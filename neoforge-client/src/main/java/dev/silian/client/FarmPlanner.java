package dev.silian.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure projection of bounded {@link FarmScan} facts into the read-only
 * {@link FarmView}. No Minecraft type, world access, input or inventory
 * mutation is involved, so crop maturity and animal facts are directly
 * testable.
 *
 * <p>Maturity follows the vanilla age pair: a normal crop is ready at
 * {@code age >= max_age}; right-click crops (sweet berries) are ready one age
 * step before their maximum because picking is allowed from age 2. Bonemeal is
 * reported exactly as the live body's {@code isValidBonemealTarget} fact, and
 * is false on a mature crop.
 */
final class FarmPlanner {
    static final double DEFAULT_RADIUS = 6.0;
    static final double MIN_RADIUS = 2.0;
    static final double MAX_RADIUS = 8.0;
    static final int MAX_CROPS = 64;
    static final int MAX_SOIL = 64;
    static final int MAX_WATER = 32;
    static final int MAX_ANIMALS = 32;

    static final String HARVEST_BREAK = "break";
    static final String HARVEST_USE = "use";

    private FarmPlanner() {}

    static FarmView view(FarmScan scan) {
        if (scan == null) {
            return new FarmView(
                    DEFAULT_RADIUS, List.of(), List.of(), List.of(), List.of(), null, 0, "no_crops", false);
        }
        boolean truncated = scan.truncated();
        List<FarmView.Crop> crops = new ArrayList<>(Math.min(scan.crops().size(), MAX_CROPS));
        int ready = 0;
        for (CropFact fact : scan.crops()) {
            if (crops.size() >= MAX_CROPS) {
                truncated = true;
                break;
            }
            boolean cropReady = ready(fact.age(), fact.maxAge(), fact.harvestMode());
            if (cropReady) {
                ready++;
            }
            crops.add(new FarmView.Crop(
                    fact.x(),
                    fact.y(),
                    fact.z(),
                    fact.block(),
                    fact.age(),
                    fact.maxAge(),
                    growth(fact.age(), fact.maxAge()),
                    cropReady,
                    cropReady ? null : "not_ready",
                    fact.bonemealable(),
                    fact.harvestMode(),
                    fact.soil(),
                    fact.moisture(),
                    fact.hydrated(),
                    finite(fact.waterDistance()),
                    fact.light(),
                    fact.skyLight(),
                    fact.blockLight(),
                    finite(fact.distance()),
                    fact.inReach(),
                    fact.visible()));
        }
        List<FarmView.Soil> soil = new ArrayList<>(Math.min(scan.soil().size(), MAX_SOIL));
        for (SoilFact fact : scan.soil()) {
            if (soil.size() >= MAX_SOIL) {
                truncated = true;
                break;
            }
            soil.add(new FarmView.Soil(
                    fact.x(),
                    fact.y(),
                    fact.z(),
                    fact.block(),
                    fact.moisture(),
                    fact.hydrated(),
                    finite(fact.waterDistance()),
                    fact.crop(),
                    fact.light(),
                    finite(fact.distance())));
        }
        List<FarmView.Water> water = new ArrayList<>(Math.min(scan.water().size(), MAX_WATER));
        for (WaterFact fact : scan.water()) {
            if (water.size() >= MAX_WATER) {
                truncated = true;
                break;
            }
            water.add(new FarmView.Water(
                    fact.x(), fact.y(), fact.z(), fact.block(), finite(fact.distance())));
        }
        List<FarmView.Animal> animals = new ArrayList<>(Math.min(scan.animals().size(), MAX_ANIMALS));
        for (AnimalFact fact : scan.animals()) {
            if (animals.size() >= MAX_ANIMALS) {
                truncated = true;
                break;
            }
            animals.add(new FarmView.Animal(
                    fact.entityId(),
                    fact.type(),
                    fact.baby(),
                    fact.age(),
                    fact.cooldown(),
                    fact.inLove(),
                    fact.inLoveTicks(),
                    fact.breedable(),
                    fact.canFeed(),
                    fact.food(),
                    finite(fact.distance()),
                    fact.inReach(),
                    fact.visible()));
        }
        String reason = crops.isEmpty() ? "no_crops" : ready == 0 ? "no_ready_crops" : null;
        return new FarmView(
                finite(scan.radius()),
                crops,
                soil,
                water,
                animals,
                new FarmView.Light(scan.light(), scan.skyLight(), scan.blockLight()),
                ready,
                reason,
                truncated);
    }

    static boolean ready(int age, int maxAge, String harvestMode) {
        if (maxAge <= 0) {
            return false;
        }
        if (HARVEST_USE.equals(harvestMode)) {
            return age >= Math.max(0, maxAge - 1);
        }
        return age >= maxAge;
    }

    static double growth(int age, int maxAge) {
        if (maxAge <= 0) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, age / (double) maxAge));
    }

    private static double finite(double value) {
        return Double.isFinite(value) ? value : -1.0;
    }
}
