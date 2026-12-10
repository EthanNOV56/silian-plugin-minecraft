package dev.silian.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.StackedContents;

/** Real client-thread implementation of the craft seam. */
final class MinecraftCraftBody implements CraftBody {
    private final Minecraft minecraft;
    private final MinecraftStationBody station;

    MinecraftCraftBody(Minecraft minecraft, MinecraftStationBody station) {
        this.minecraft = minecraft;
        this.station = station;
    }

    @Override
    public String cancellationReason(boolean expectScreen) {
        return station.cancellationReason(expectScreen, screen -> screen instanceof CraftingScreen);
    }

    @Override
    public boolean craftingMenuOpen() {
        LocalPlayer player = minecraft.player;
        return player != null && player.containerMenu instanceof CraftingMenu;
    }

    @Override
    public boolean inventoryMenuOpen() {
        LocalPlayer player = minecraft.player;
        return player != null
                && minecraft.screen == null
                && player.containerMenu == player.inventoryMenu;
    }

    @Override
    public void closeCraftingMenu() {
        LocalPlayer player = minecraft.player;
        if (player != null && player.containerMenu instanceof CraftingMenu) {
            player.closeContainer();
        }
    }

    @Override
    public CraftPlanner.Selection resolve(String item, int count, String requestedStation) throws ClientException {
        LocalPlayer player = station.requirePlayer();
        List<CraftPlanner.Candidate> candidates = new ArrayList<>();
        StackedContents contents = new StackedContents();
        player.getInventory().fillStackedContents(contents);
        Map<String, Integer> inventoryCounts = inventoryCounts(player);
        List<RecipeHolder<CraftingRecipe>> recipes = player.level()
                .getRecipeManager()
                .getAllRecipesFor(RecipeType.CRAFTING);
        for (RecipeHolder<CraftingRecipe> holder : recipes) {
            ItemStack result;
            try {
                result = holder.value().getResultItem(player.level().registryAccess());
            } catch (Throwable throwable) {
                continue;
            }
            if (result.isEmpty()) {
                continue;
            }
            int craftable;
            try {
                craftable = Math.max(0, contents.getBiggestCraftableStack(holder, null));
            } catch (Throwable throwable) {
                craftable = 0;
            }
            String resultId = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
            candidates.add(new CraftPlanner.Candidate(
                    holder,
                    holder.id().toString(),
                    resultId,
                    result.getCount(),
                    holder.value().canCraftInDimensions(2, 2),
                    result.is(ItemTags.PLANKS),
                    player.getRecipeBook().contains(holder),
                    craftable,
                    craftable > 0 ? null : missingSummary(inventoryCounts, holder.value())));
        }
        return CraftPlanner.select(item, count, requestedStation, candidates);
    }

    @Override
    public StationPlacement findExistingStation(String blockItemId) {
        return station.findExistingStation(blockItemId);
    }

    @Override
    public boolean aimStation(StationPlacement placement) {
        return station.aimStation(placement);
    }

    @Override
    public void openStation(StationPlacement placement) throws ClientException {
        station.openStation(placement);
    }

    @Override
    public int menuWidth() {
        RecipeBookMenu<?, ?> menu = currentMenu();
        return menu == null ? 0 : menu.getGridWidth();
    }

    @Override
    public int menuHeight() {
        RecipeBookMenu<?, ?> menu = currentMenu();
        return menu == null ? 0 : menu.getGridHeight();
    }

    @Override
    public List<Integer> gridSlots() {
        RecipeBookMenu<?, ?> menu = currentMenu();
        if (menu == null) {
            return List.of();
        }
        return gridSlotList(menu);
    }

    /**
     * Only the actual crafting-grid slots, never the player inventory.  Both
     * {@link InventoryMenu} (2x2) and {@link CraftingMenu} (3x3) place the
     * result at {@code getResultSlotIndex()} and the grid immediately after it;
     * iterating the whole menu used to quick-move inventory stacks and made
     * manual crafting see a non-empty "grid" forever.
     */
    private static List<Integer> gridSlotList(RecipeBookMenu<?, ?> menu) {
        int count = menu.getGridWidth() * menu.getGridHeight();
        int first = menu.getResultSlotIndex() + 1;
        List<Integer> slots = new ArrayList<>(count);
        for (int offset = 0; offset < count; offset++) {
            int slot = first + offset;
            if (slot >= 0 && slot < menu.getSize()) {
                slots.add(slot);
            }
        }
        return List.copyOf(slots);
    }

    @Override
    public int resultSlot() {
        RecipeBookMenu<?, ?> menu = currentMenu();
        return menu == null ? 0 : menu.getResultSlotIndex();
    }

    @Override
    public boolean gridEmpty() {
        RecipeBookMenu<?, ?> menu = currentMenu();
        if (menu == null) {
            return true;
        }
        for (int index : gridSlotList(menu)) {
            if (menu.getSlot(index).hasItem()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int firstFilledGridSlot() {
        RecipeBookMenu<?, ?> menu = currentMenu();
        if (menu == null) {
            return -1;
        }
        for (int index : gridSlotList(menu)) {
            if (menu.getSlot(index).hasItem()) {
                return index;
            }
        }
        return -1;
    }

    @Override
    public boolean resultPresent() {
        RecipeBookMenu<?, ?> menu = currentMenu();
        return menu != null && menu.getSlot(menu.getResultSlotIndex()).hasItem();
    }

    @Override
    public boolean cursorEmpty() {
        LocalPlayer player = minecraft.player;
        return player == null || player.containerMenu.getCarried().isEmpty();
    }

    @Override
    public int emptyInventorySlot() {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return -1;
        }
        AbstractContainerMenu menu = player.containerMenu;
        for (int index = 0; index < menu.slots.size(); index++) {
            Slot slot = menu.getSlot(index);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            int containerSlot = slot.getContainerSlot();
            if (containerSlot < 0 || containerSlot >= 36) {
                continue;
            }
            if (!slot.hasItem()) {
                return index;
            }
        }
        return -1;
    }

    @Override
    public String missingIngredients(String resultId) {
        CraftPlanner.ManualRecipe recipe = CraftPlanner.manualRecipe(resultId);
        LocalPlayer player = minecraft.player;
        if (recipe == null || player == null) {
            return null;
        }
        List<String> missing = new ArrayList<>();
        for (CraftPlanner.Cell cell : recipe.cells()) {
            if (!hasIngredientKind(player, cell.kind(), resultId)) {
                String label = switch (cell.kind()) {
                    case LOG -> "minecraft:oak_log";
                    case PLANKS -> "minecraft:oak_planks";
                    case STICK -> "minecraft:stick";
                    case COAL -> "minecraft:coal";
                    case COBBLESTONE -> "minecraft:cobblestone";
                };
                if (!missing.contains(label)) {
                    missing.add(label);
                }
            }
        }
        return missing.isEmpty() ? null : String.join(", ", missing);
    }

    private static boolean hasIngredientKind(LocalPlayer player, CraftPlanner.IngredientKind kind, String resultId) {
        for (ItemStack stack : player.getInventory().items) {
            if (!stack.isEmpty() && matchesKind(stack, kind, resultId)) {
                return true;
            }
        }
        for (ItemStack stack : player.getInventory().offhand) {
            if (!stack.isEmpty() && matchesKind(stack, kind, resultId)) {
                return true;
            }
        }
        return false;
    }

    static boolean matchesKind(ItemStack stack, CraftPlanner.IngredientKind kind, String resultId) {
        return switch (kind) {
            case PLANKS -> stack.is(ItemTags.PLANKS);
            case STICK -> stack.is(Items.STICK);
            case COAL -> stack.is(Items.COAL) || stack.is(Items.CHARCOAL);
            case COBBLESTONE -> stack.is(Items.COBBLESTONE);
            case LOG -> stack.is(ItemTags.LOGS);
        };
    }

    @Override
    public int countItem(String itemId) throws ClientException {
        LocalPlayer player = station.requirePlayer();
        int count = 0;
        for (ItemStack stack : player.getInventory().items) {
            if (!stack.isEmpty() && itemId.equals(MinecraftStationBody.itemId(stack))) {
                count += stack.getCount();
            }
        }
        for (ItemStack stack : player.getInventory().offhand) {
            if (!stack.isEmpty() && itemId.equals(MinecraftStationBody.itemId(stack))) {
                count += stack.getCount();
            }
        }
        return count;
    }

    @Override
    public boolean inventoryFull() {
        LocalPlayer player = minecraft.player;
        return player != null && player.getInventory().getFreeSlot() == -1;
    }

    @Override
    public void placeRecipe(Object handle, boolean placeAll) throws ClientException {
        if (!(handle instanceof RecipeHolder<?> holder)) {
            throw new ClientException(409, CraftPlanner.RECIPE_UNAVAILABLE, "The recipe is not available");
        }
        RecipeBookMenu<?, ?> menu = requireMenu();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        // RPC crafting always places one recipe set at a time; the controller
        // repeats the place/collect cycle until the requested count is met.
        minecraft.gameMode.handlePlaceRecipe(menu.containerId, holder, placeAll);
    }

    @Override
    public void moveResult() throws ClientException {
        RecipeBookMenu<?, ?> menu = requireMenu();
        clickMenuSlot(menu.getResultSlotIndex(), 0, true);
    }

    @Override
    public List<CraftClick> planManualPlacement(
            String resultId, Object handle, int width, int height, List<Integer> gridSlots)
            throws ClientException {
        CraftPlanner.ManualRecipe recipe = CraftPlanner.manualRecipe(resultId);
        if (recipe == null) {
            throw new ClientException(409, CraftPlanner.RECIPE_UNAVAILABLE, "No manual recipe for " + resultId);
        }
        if (recipe.width() > width || recipe.height() > height) {
            throw new ClientException(
                    409, CraftPlanner.CRAFTING_TABLE_REQUIRED, "This recipe needs a crafting table");
        }
        RecipeBookMenu<?, ?> menu = requireMenu();
        List<CraftClick> steps = new ArrayList<>();
        for (int slot : gridSlots) {
            if (menu.getSlot(slot).hasItem()) {
                steps.add(CraftClick.quickMove(slot));
            }
        }
        Map<CraftPlanner.IngredientKind, List<CraftPlanner.Cell>> groups = new LinkedHashMap<>();
        for (CraftPlanner.Cell cell : recipe.cells()) {
            groups.computeIfAbsent(cell.kind(), ignored -> new ArrayList<>()).add(cell);
        }
        Set<Integer> usedSources = new LinkedHashSet<>();
        for (Map.Entry<CraftPlanner.IngredientKind, List<CraftPlanner.Cell>> entry : groups.entrySet()) {
            Predicate<ItemStack> predicate = ingredientPredicate(entry.getKey(), resultId, handle);
            List<Integer> destinations = new ArrayList<>(entry.getValue().size());
            for (CraftPlanner.Cell cell : entry.getValue()) {
                int index = cell.y() * width + cell.x();
                if (index < 0 || index >= gridSlots.size()) {
                    throw new ClientException(409, "craft_rejected", "The manual pattern is outside the grid");
                }
                destinations.add(gridSlots.get(index));
            }
            int parsed = 0;
            while (parsed < destinations.size()) {
                int source = findSourceSlot(menu, predicate, usedSources);
                if (source < 0) {
                    throw new ClientException(
                            409, CraftPlanner.MISSING_MATERIALS, "Missing manual crafting ingredient");
                }
                usedSources.add(source);
                int available = menu.getSlot(source).getItem().getCount();
                steps.add(CraftClick.pickup(source));
                int used = 0;
                while (parsed < destinations.size() && used < available) {
                    steps.add(CraftClick.rightClick(destinations.get(parsed)));
                    parsed++;
                    used++;
                }
                if (used < available) {
                    steps.add(CraftClick.pickup(source));
                }
            }
        }
        return List.copyOf(steps);
    }

    @Override
    public void clickMenuSlot(int slot, int button, boolean quickMove) throws ClientException {
        RecipeBookMenu<?, ?> menu = requireMenu();
        if (slot < 0 || slot >= menu.slots.size()) {
            throw new ClientException(409, "craft_rejected", "Menu slot is out of range");
        }
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        ClickType clickType = quickMove ? ClickType.QUICK_MOVE : ClickType.PICKUP;
        minecraft.gameMode.handleInventoryMouseClick(menu.containerId, slot, button, clickType, menuPlayer());
    }

    private LocalPlayer menuPlayer() throws ClientException {
        return station.requirePlayer();
    }

    private RecipeBookMenu<?, ?> currentMenu() {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return null;
        }
        if (player.containerMenu instanceof CraftingMenu craftingMenu) {
            return craftingMenu;
        }
        if (player.containerMenu instanceof InventoryMenu inventoryMenu) {
            return inventoryMenu;
        }
        return null;
    }

    private RecipeBookMenu<?, ?> requireMenu() throws ClientException {
        RecipeBookMenu<?, ?> menu = currentMenu();
        if (menu == null) {
            throw new ClientException(409, "craft_rejected", "No crafting menu is open");
        }
        return menu;
    }

    private static Map<String, Integer> inventoryCounts(LocalPlayer player) {
        Map<String, Integer> counts = new HashMap<>();
        for (ItemStack stack : player.getInventory().items) {
            if (!stack.isEmpty()) {
                counts.merge(MinecraftStationBody.itemId(stack), stack.getCount(), Integer::sum);
            }
        }
        for (ItemStack stack : player.getInventory().offhand) {
            if (!stack.isEmpty()) {
                counts.merge(MinecraftStationBody.itemId(stack), stack.getCount(), Integer::sum);
            }
        }
        return counts;
    }

    private static String missingSummary(Map<String, Integer> counts, Recipe<?> recipe) {
        List<String> missing = new ArrayList<>();
        for (Ingredient ingredient : recipe.getIngredients()) {
            if (ingredient.isEmpty()) {
                continue;
            }
            boolean found = false;
            for (ItemStack option : ingredient.getItems()) {
                if (counts.getOrDefault(MinecraftStationBody.itemId(option), 0) > 0) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                ItemStack[] options = ingredient.getItems();
                String label = options.length == 0 ? "materials" : MinecraftStationBody.itemId(options[0]);
                if (!missing.contains(label)) {
                    missing.add(label);
                }
                if (missing.size() >= 3) {
                    break;
                }
            }
        }
        return missing.isEmpty() ? "materials" : String.join(", ", missing);
    }

    private static int findSourceSlot(
            AbstractContainerMenu menu, Predicate<ItemStack> predicate, Set<Integer> used) {
        for (int index = 0; index < menu.slots.size(); index++) {
            if (used.contains(index)) {
                continue;
            }
            Slot slot = menu.getSlot(index);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            int containerSlot = slot.getContainerSlot();
            if (containerSlot < 0 || containerSlot >= 36) {
                continue;
            }
            if (slot.hasItem() && predicate.test(slot.getItem())) {
                return index;
            }
        }
        return -1;
    }

    static Predicate<ItemStack> ingredientPredicate(
            CraftPlanner.IngredientKind kind, String resultId, Object handle) {
        return switch (kind) {
            case PLANKS -> stack -> stack.is(ItemTags.PLANKS);
            case STICK -> stack -> stack.is(Items.STICK);
            case COAL -> stack -> stack.is(Items.COAL) || stack.is(Items.CHARCOAL);
            case COBBLESTONE -> stack -> stack.is(Items.COBBLESTONE);
            case LOG -> logPredicate(resultId, handle);
        };
    }

    private static Predicate<ItemStack> logPredicate(String resultId, Object handle) {
        if (resultId.endsWith("_planks") && handle instanceof RecipeHolder<?> holder) {
            for (Ingredient ingredient : holder.value().getIngredients()) {
                if (ingredient.isEmpty()) {
                    continue;
                }
                ItemStack[] options = ingredient.getItems();
                if (options.length == 0) {
                    continue;
                }
                return stack -> {
                    for (ItemStack option : options) {
                        if (stack.getItem() == option.getItem()) {
                            return true;
                        }
                    }
                    return false;
                };
            }
        }
        return stack -> stack.is(ItemTags.LOGS);
    }
}
