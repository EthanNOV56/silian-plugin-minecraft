package dev.silian.client;

import java.util.List;

/**
 * Raw client-thread farm facts. The pure {@link FarmPlanner} turns these into
 * the read-only {@code views.farm} payload; the controller uses the same
 * records for operation preflight. Every list is already bounded by the live
 * body and only describes the requested radius, never a world scan.
 */
record FarmScan(
        double radius,
        int light,
        int skyLight,
        int blockLight,
        List<CropFact> crops,
        List<SoilFact> soil,
        List<WaterFact> water,
        List<AnimalFact> animals,
        boolean truncated) {
    FarmScan {
        crops = crops == null ? List.of() : List.copyOf(crops);
        soil = soil == null ? List.of() : List.copyOf(soil);
        water = water == null ? List.of() : List.copyOf(water);
        animals = animals == null ? List.of() : List.copyOf(animals);
    }
}

/**
 * One crop block fact. {@code age}/{@code maxAge} are the vanilla block-state
 * age pair; {@code ready} is computed by the pure planner from that pair and
 * the harvest mode. {@code harvestMode} is {@code break} for block-harvested
 * crops or {@code use} for right-click crops such as sweet berries.
 */
record CropFact(
        int x,
        int y,
        int z,
        String block,
        int age,
        int maxAge,
        boolean bonemealable,
        String harvestMode,
        String soil,
        int moisture,
        boolean hydrated,
        double waterDistance,
        int light,
        int skyLight,
        int blockLight,
        double distance,
        boolean inReach,
        boolean visible) {}

/** One farmland block fact (hydration is measured with vanilla farmland rules). */
record SoilFact(
        int x,
        int y,
        int z,
        String block,
        int moisture,
        boolean hydrated,
        double waterDistance,
        String crop,
        int light,
        double distance) {}

/** One water fluid block inside the bounded radius. */
record WaterFact(int x, int y, int z, String block, double distance) {}

/** One adult/baby animal fact; {@code heldFood} only reflects the main hand. */
record AnimalFact(
        int entityId,
        String type,
        boolean baby,
        int age,
        boolean cooldown,
        boolean inLove,
        int inLoveTicks,
        boolean breedable,
        boolean canFeed,
        String food,
        double distance,
        boolean inReach,
        boolean visible) {}

/**
 * One block probe. {@code ready}/{@code bonemealable} describe the crop itself;
 * {@code farmland}/{@code moisture}/{@code hydrated} describe the block when it
 * is farmland; {@code soil*} describe the crop's supporting block. Missing or
 * non-crop blocks leave the crop fields zero/false and {@code harvestMode} null.
 */
record BlockProbe(
        boolean loaded,
        String block,
        boolean crop,
        int age,
        int maxAge,
        boolean ready,
        boolean bonemealable,
        String harvestMode,
        boolean farmland,
        int moisture,
        boolean hydrated,
        double waterDistance,
        String soil,
        int soilMoisture,
        boolean soilHydrated,
        double soilWaterDistance,
        boolean aboveReplaceable,
        int light,
        int skyLight,
        int blockLight,
        double distance,
        boolean inReach,
        boolean visible) {
    static BlockProbe missing() {
        return new BlockProbe(
                false, null, false, -1, -1, false, false, null, false, -1, false,
                Double.POSITIVE_INFINITY, null, -1, false, Double.POSITIVE_INFINITY,
                false, 0, 0, 0, Double.POSITIVE_INFINITY, false, false);
    }
}

/**
 * Seed-placement check for one farmland/soil block. The four booleans are
 * independent world gates so the controller can report a deterministic reason;
 * {@code valid} is the conjunction used by the primitive.
 */
record PlantCheck(
        boolean loaded,
        boolean seed,
        String cropBlock,
        boolean support,
        boolean space,
        boolean survives,
        boolean entityFree,
        double distance,
        boolean inReach,
        boolean visible) {
    static PlantCheck notSeed() {
        return new PlantCheck(
                false, false, null, false, false, false, false, Double.POSITIVE_INFINITY, false, false);
    }

    boolean valid() {
        return loaded && seed && support && space && survives && entityFree && inReach && visible;
    }
}

/**
 * Hoe/till check for one block. {@code resultBlock} is the vanilla modified
 * block id (usually {@code minecraft:farmland}), or null when the target cannot
 * be tilled.
 */
record TillCheck(
        boolean loaded,
        boolean hoe,
        boolean tillable,
        boolean aboveAir,
        String resultBlock,
        double distance,
        boolean inReach,
        boolean visible) {
    static TillCheck notHoe() {
        return new TillCheck(false, false, false, false, null, Double.POSITIVE_INFINITY, false, false);
    }
}

/**
 * One animal probe. {@code food} is evaluated for the requested item (or the
 * held main-hand item when {@code itemId} is null); {@code breedable} is the
 * adult, off-cooldown, not-already-in-love gate used by {@code /v1/farm/feed}.
 */
record AnimalProbe(
        boolean found,
        boolean animal,
        boolean alive,
        int entityId,
        String type,
        boolean baby,
        int age,
        boolean cooldown,
        boolean inLove,
        int inLoveTicks,
        boolean breedable,
        boolean food,
        String item,
        double distance,
        boolean inReach,
        boolean visible) {
    static AnimalProbe missing() {
        return new AnimalProbe(
                false, false, false, -1, null, false, 0, false, false, 0, false, false,
                null, Double.POSITIVE_INFINITY, false, false);
    }
}
