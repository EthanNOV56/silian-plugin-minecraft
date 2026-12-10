package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class CraftPlannerTest {
    @Test
    void choosesInventoryStationForCraftableTwoByTwoRecipe() {
        CraftPlanner.Selection selection = CraftPlanner.select(
                "minecraft:crafting_table", 3, "auto", List.of(candidate("minecraft:crafting_table", 1, true, 8)));
        assertTrue(selection.success());
        assertEquals(CraftStatus.METHOD_RECIPE_BOOK, selection.method());
        assertEquals(CraftStatus.STATION_INVENTORY, selection.station());
        assertEquals(3, selection.crafts());
    }

    @Test
    void choosesTableStationForThreeByThreeRecipeAndComputesCrafts() {
        CraftPlanner.Selection selection = CraftPlanner.select(
                "minecraft:wooden_pickaxe", 5, "auto", List.of(candidate("minecraft:wooden_pickaxe", 1, false, 2)));
        assertTrue(selection.success());
        assertEquals(CraftStatus.STATION_TABLE, selection.station());
        assertEquals(5, selection.crafts());

        CraftPlanner.Selection inventory = CraftPlanner.select(
                "minecraft:wooden_pickaxe", 1, "inventory", List.of(candidate("minecraft:wooden_pickaxe", 1, false, 2)));
        assertFalse(inventory.success());
        assertEquals(CraftPlanner.CRAFTING_TABLE_REQUIRED, inventory.error());
    }

    @Test
    void planksAliasChoosesTheMostCraftablePlanksCandidate() {
        CraftPlanner.Selection selection = CraftPlanner.select(
                "minecraft:planks",
                5,
                "auto",
                List.of(
                        candidate("minecraft:oak_planks", 4, true, "minecraft:oak_planks", true, true, 2, null),
                        candidate("minecraft:birch_planks", 4, true, "minecraft:birch_planks", true, false, 9, null)));
        assertTrue(selection.success());
        assertEquals("minecraft:planks", selection.item());
        assertEquals("minecraft:birch_planks", selection.resultId());
        assertEquals(CraftStatus.METHOD_MANUAL, selection.method());
        assertEquals(2, selection.crafts());
    }

    @Test
    void reportsMissingMaterialsWithoutStarting() {
        CraftPlanner.Selection selection = CraftPlanner.select(
                "minecraft:stone_pickaxe",
                2,
                "auto",
                List.of(candidate("minecraft:stone_pickaxe", 1, false, 0, "minecraft:stick")));
        assertFalse(selection.success());
        assertEquals(CraftPlanner.MISSING_MATERIALS, selection.error());
        assertEquals("minecraft:stick", selection.missing());
    }

    @Test
    void torchWithoutRecipeBookStillUsesTheManualFallback() {
        CraftPlanner.Selection selection = CraftPlanner.select(
                "minecraft:torch",
                6,
                "inventory",
                List.of(candidate("minecraft:torch", 4, true, false, false, 3, null)));
        assertTrue(selection.success());
        assertEquals(CraftStatus.METHOD_MANUAL, selection.method());
        assertEquals(CraftStatus.STATION_INVENTORY, selection.station());
        assertEquals("minecraft:torch", selection.item());
        assertEquals("minecraft:torch", selection.resultId());
        assertEquals(4, selection.resultCount());
        assertEquals(6, selection.requested());
        assertEquals(2, selection.crafts());
        assertFalse(selection.recipeKnown());
    }

    @Test
    void unsupportedManualFallbackIsRecipeUnavailable() {
        assertNull(CraftPlanner.manualRecipe("minecraft:iron_pickaxe"));
        CraftPlanner.Selection selection = CraftPlanner.select(
                "minecraft:iron_pickaxe",
                1,
                "auto",
                List.of(candidate("minecraft:iron_pickaxe", 1, false, false, false, 3, null)));
        assertFalse(selection.success());
        assertEquals(CraftPlanner.RECIPE_UNAVAILABLE, selection.error());
    }

    @Test
    void torchManualRecipeIsCoalAboveStick() {
        CraftPlanner.ManualRecipe recipe = CraftPlanner.manualRecipe("minecraft:torch");
        assertNotNull(recipe);
        assertEquals("minecraft:torch", recipe.resultId());
        assertEquals(4, recipe.resultCount());
        assertEquals(2, recipe.width());
        assertEquals(2, recipe.height());
        assertEquals(
                List.of(
                        new CraftPlanner.Cell(0, 0, CraftPlanner.IngredientKind.COAL),
                        new CraftPlanner.Cell(0, 1, CraftPlanner.IngredientKind.STICK)),
                recipe.cells());
    }

    @Test
    void manualPatternsCoverTheEarlyGameRecipes() {
        CraftPlanner.ManualRecipe planks = CraftPlanner.manualRecipe("minecraft:oak_planks");
        assertEquals(4, planks.resultCount());
        assertEquals(1, planks.cells().size());
        assertEquals(CraftPlanner.IngredientKind.LOG, planks.cells().get(0).kind());

        assertCells(
                "minecraft:stick",
                4,
                List.of(new int[] {0, 0}, new int[] {0, 1}),
                CraftPlanner.IngredientKind.PLANKS);
        assertCells(
                "minecraft:crafting_table",
                1,
                List.of(new int[] {0, 0}, new int[] {1, 0}, new int[] {0, 1}, new int[] {1, 1}),
                CraftPlanner.IngredientKind.PLANKS);
        assertCells(
                "minecraft:torch",
                4,
                List.of(new int[] {0, 0}),
                CraftPlanner.IngredientKind.COAL);
        assertCells(
                "minecraft:torch",
                4,
                List.of(new int[] {0, 1}),
                CraftPlanner.IngredientKind.STICK);
        assertCells(
                "minecraft:wooden_pickaxe",
                1,
                List.of(new int[] {0, 0}, new int[] {1, 0}, new int[] {2, 0}),
                CraftPlanner.IngredientKind.PLANKS);
        assertCells(
                "minecraft:wooden_pickaxe",
                1,
                List.of(new int[] {1, 1}, new int[] {1, 2}),
                CraftPlanner.IngredientKind.STICK);
        assertCells(
                "minecraft:wooden_axe",
                1,
                List.of(new int[] {0, 0}, new int[] {1, 0}, new int[] {0, 1}),
                CraftPlanner.IngredientKind.PLANKS);
        assertCells(
                "minecraft:wooden_axe",
                1,
                List.of(new int[] {1, 1}, new int[] {1, 2}),
                CraftPlanner.IngredientKind.STICK);
        assertCells(
                "minecraft:stone_pickaxe",
                1,
                List.of(new int[] {0, 0}, new int[] {1, 0}, new int[] {2, 0}),
                CraftPlanner.IngredientKind.COBBLESTONE);
        assertCells(
                "minecraft:furnace",
                1,
                List.of(
                        new int[] {0, 0}, new int[] {1, 0}, new int[] {2, 0},
                        new int[] {0, 1}, new int[] {2, 1},
                        new int[] {0, 2}, new int[] {1, 2}, new int[] {2, 2}),
                CraftPlanner.IngredientKind.COBBLESTONE);
        assertNull(CraftPlanner.manualRecipe("minecraft:iron_pickaxe"));
    }

    private static void assertCells(
            String item, int resultCount, List<int[]> positions, CraftPlanner.IngredientKind kind) {
        CraftPlanner.ManualRecipe recipe = CraftPlanner.manualRecipe(item);
        assertEquals(resultCount, recipe.resultCount());
        for (int[] position : positions) {
            assertTrue(
                    recipe.cells().stream()
                            .anyMatch(cell -> cell.x() == position[0] && cell.y() == position[1] && cell.kind() == kind),
                    item + " missing cell " + position[0] + "," + position[1] + " " + kind);
        }
    }

    private static CraftPlanner.Candidate candidate(String resultId, int resultCount, boolean twoByTwo, int craftable) {
        return candidate(resultId, resultCount, twoByTwo, false, true, craftable, null);
    }

    private static CraftPlanner.Candidate candidate(
            String resultId, int resultCount, boolean twoByTwo, int craftable, String missing) {
        return candidate(resultId, resultCount, twoByTwo, false, true, craftable, missing);
    }

    private static CraftPlanner.Candidate candidate(
            String resultId, int resultCount, boolean twoByTwo, String recipeId, boolean planks, boolean known, int craftable, String missing) {
        return new CraftPlanner.Candidate(
                "handle-" + resultId,
                recipeId,
                resultId,
                resultCount,
                twoByTwo,
                planks,
                known,
                craftable,
                missing);
    }

    private static CraftPlanner.Candidate candidate(
            String resultId, int resultCount, boolean twoByTwo, boolean planks, boolean known, int craftable, String missing) {
        return new CraftPlanner.Candidate(
                "handle-" + resultId,
                "recipe-" + resultId,
                resultId,
                resultCount,
                twoByTwo,
                planks,
                known,
                craftable,
                missing);
    }
}
