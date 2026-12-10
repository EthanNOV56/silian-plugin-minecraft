package dev.silian.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure craft recipe/station selection and the fixed early-game manual recipe
 * patterns. The Minecraft body resolves recipe holders and stack counts; this
 * class only decides which candidate to use, which station it needs and how
 * many crafts are requested.
 */
final class CraftPlanner {
    static final String PLANKS_ALIAS = "minecraft:planks";
    static final String MISSING_MATERIALS = "missing_materials";
    static final String RECIPE_UNAVAILABLE = "recipe_unavailable";
    static final String CRAFTING_TABLE_REQUIRED = "crafting_table_required";

    private CraftPlanner() {}

    /** One recipe candidate as resolved on the client thread. */
    record Candidate(
            Object handle,
            String recipeId,
            String resultId,
            int resultCount,
            boolean twoByTwo,
            boolean planks,
            boolean known,
            int craftable,
            String missing) {}

    /**
     * Chosen recipe and execution plan. {@code item} is the requested id (the
     * planks alias stays an alias) while {@code resultId} is the concrete item
     * whose inventory count drives the {@code crafted} field.
     */
    record Selection(
            Object handle,
            String item,
            String recipeId,
            String resultId,
            int resultCount,
            int requested,
            int crafts,
            boolean recipeKnown,
            String method,
            String station,
            boolean planksAlias,
            String missing,
            String error) {
        boolean success() {
            return error == null;
        }
    }

    enum IngredientKind {
        LOG,
        PLANKS,
        STICK,
        /** Either {@code minecraft:coal} or {@code minecraft:charcoal}. */
        COAL,
        COBBLESTONE
    }

    record Cell(int x, int y, IngredientKind kind) {}

    record ManualRecipe(String resultId, int resultCount, int width, int height, List<Cell> cells) {
        ManualRecipe {
            cells = List.copyOf(cells);
        }
    }

    static Selection select(String item, int count, String station, List<Candidate> candidates) {
        boolean planksAlias = PLANKS_ALIAS.equals(item);
        List<Candidate> matching = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (planksAlias ? candidate.planks() : item.equals(candidate.resultId())) {
                matching.add(candidate);
            }
        }
        if (matching.isEmpty()) {
            return failure(item, planksAlias, RECIPE_UNAVAILABLE, null);
        }
        Candidate best = matching.get(0);
        for (Candidate candidate : matching) {
            if (candidate.craftable() > best.craftable()) {
                best = candidate;
            }
        }
        if (best.resultCount() <= 0) {
            return failure(item, planksAlias, RECIPE_UNAVAILABLE, null);
        }
        if (best.craftable() <= 0) {
            return failure(item, planksAlias, MISSING_MATERIALS, best.missing());
        }
        String chosenStation;
        switch (station) {
            case CraftStatus.STATION_INVENTORY -> {
                if (!best.twoByTwo()) {
                    return failure(item, planksAlias, CRAFTING_TABLE_REQUIRED, null);
                }
                chosenStation = CraftStatus.STATION_INVENTORY;
            }
            case CraftStatus.STATION_TABLE -> chosenStation = CraftStatus.STATION_TABLE;
            default -> chosenStation = best.twoByTwo()
                    ? CraftStatus.STATION_INVENTORY
                    : CraftStatus.STATION_TABLE;
        }
        String method;
        if (best.known()) {
            method = CraftStatus.METHOD_RECIPE_BOOK;
        } else if (manualRecipe(best.resultId()) != null) {
            method = CraftStatus.METHOD_MANUAL;
        } else {
            return failure(item, planksAlias, RECIPE_UNAVAILABLE, null);
        }
        int crafts = craftsFor(count, best.resultCount());
        return new Selection(
                best.handle(),
                item,
                best.recipeId(),
                best.resultId(),
                best.resultCount(),
                count,
                crafts,
                best.known(),
                method,
                chosenStation,
                planksAlias,
                null,
                null);
    }

    private static Selection failure(String item, boolean planksAlias, String error, String missing) {
        return new Selection(
                null,
                item,
                null,
                null,
                0,
                0,
                0,
                false,
                CraftStatus.METHOD_NONE,
                CraftStatus.STATION_NONE,
                planksAlias,
                missing,
                error);
    }

    static int craftsFor(int count, int resultCount) {
        if (count <= 0 || resultCount <= 0) {
            return 0;
        }
        return (count + resultCount - 1) / resultCount;
    }

    /**
     * Fixed manual fallback patterns. Only the early-game recipes listed in the
     * contract are supported; everything else returns null.
     */
    static ManualRecipe manualRecipe(String resultId) {
        if (resultId == null) {
            return null;
        }
        if (resultId.endsWith("_planks")) {
            return new ManualRecipe(resultId, 4, 2, 2, List.of(new Cell(0, 0, IngredientKind.LOG)));
        }
        return switch (resultId) {
            case "minecraft:stick" -> new ManualRecipe(
                    resultId,
                    4,
                    2,
                    2,
                    List.of(new Cell(0, 0, IngredientKind.PLANKS), new Cell(0, 1, IngredientKind.PLANKS)));
            case "minecraft:crafting_table" -> new ManualRecipe(
                    resultId,
                    1,
                    2,
                    2,
                    List.of(
                            new Cell(0, 0, IngredientKind.PLANKS),
                            new Cell(1, 0, IngredientKind.PLANKS),
                            new Cell(0, 1, IngredientKind.PLANKS),
                            new Cell(1, 1, IngredientKind.PLANKS)));
            case "minecraft:torch" -> new ManualRecipe(
                    resultId,
                    4,
                    2,
                    2,
                    List.of(new Cell(0, 0, IngredientKind.COAL), new Cell(0, 1, IngredientKind.STICK)));
            case "minecraft:wooden_pickaxe" -> new ManualRecipe(
                    resultId,
                    1,
                    3,
                    3,
                    List.of(
                            new Cell(0, 0, IngredientKind.PLANKS),
                            new Cell(1, 0, IngredientKind.PLANKS),
                            new Cell(2, 0, IngredientKind.PLANKS),
                            new Cell(1, 1, IngredientKind.STICK),
                            new Cell(1, 2, IngredientKind.STICK)));
            case "minecraft:wooden_axe" -> new ManualRecipe(
                    resultId,
                    1,
                    3,
                    3,
                    List.of(
                            new Cell(0, 0, IngredientKind.PLANKS),
                            new Cell(1, 0, IngredientKind.PLANKS),
                            new Cell(0, 1, IngredientKind.PLANKS),
                            new Cell(1, 1, IngredientKind.STICK),
                            new Cell(1, 2, IngredientKind.STICK)));
            case "minecraft:stone_pickaxe" -> new ManualRecipe(
                    resultId,
                    1,
                    3,
                    3,
                    List.of(
                            new Cell(0, 0, IngredientKind.COBBLESTONE),
                            new Cell(1, 0, IngredientKind.COBBLESTONE),
                            new Cell(2, 0, IngredientKind.COBBLESTONE),
                            new Cell(1, 1, IngredientKind.STICK),
                            new Cell(1, 2, IngredientKind.STICK)));
            case "minecraft:furnace" -> new ManualRecipe(
                    resultId,
                    1,
                    3,
                    3,
                    List.of(
                            new Cell(0, 0, IngredientKind.COBBLESTONE),
                            new Cell(1, 0, IngredientKind.COBBLESTONE),
                            new Cell(2, 0, IngredientKind.COBBLESTONE),
                            new Cell(0, 1, IngredientKind.COBBLESTONE),
                            new Cell(2, 1, IngredientKind.COBBLESTONE),
                            new Cell(0, 2, IngredientKind.COBBLESTONE),
                            new Cell(1, 2, IngredientKind.COBBLESTONE),
                            new Cell(2, 2, IngredientKind.COBBLESTONE)));
            default -> null;
        };
    }
}
