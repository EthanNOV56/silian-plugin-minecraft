package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pure ingredient predicate contract for the Minecraft-backed craft body. The
 * item registry is bootstrapped with an empty mod list so {@link ItemStack} and
 * {@link Items} resolve without starting a client.
 */
final class MinecraftCraftBodyTest {
    @BeforeAll
    static void bootstrapItemRegistry() {
        SharedConstants.tryDetectVersion();
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        Bootstrap.bootStrap();
    }

    @Test
    void coalKindMatchesCoalAndCharcoalButNotOtherItems() {
        assertTrue(MinecraftCraftBody.matchesKind(
                new ItemStack(Items.COAL), CraftPlanner.IngredientKind.COAL, "minecraft:torch"));
        assertTrue(MinecraftCraftBody.matchesKind(
                new ItemStack(Items.CHARCOAL), CraftPlanner.IngredientKind.COAL, "minecraft:torch"));
        assertFalse(MinecraftCraftBody.matchesKind(
                new ItemStack(Items.STICK), CraftPlanner.IngredientKind.COAL, "minecraft:torch"));
        assertFalse(MinecraftCraftBody.matchesKind(
                new ItemStack(Items.COBBLESTONE), CraftPlanner.IngredientKind.COAL, "minecraft:torch"));
    }

    @Test
    void coalIngredientPredicateAcceptsCoalAndCharcoal() {
        Predicate<ItemStack> predicate =
                MinecraftCraftBody.ingredientPredicate(CraftPlanner.IngredientKind.COAL, "minecraft:torch", null);
        assertTrue(predicate.test(new ItemStack(Items.COAL)));
        assertTrue(predicate.test(new ItemStack(Items.CHARCOAL)));
        assertFalse(predicate.test(new ItemStack(Items.STICK)));
    }
}
