package dev.silian.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractFurnaceScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

/** Real client-thread implementation of the smelt seam. */
final class MinecraftSmeltBody implements SmeltBody {
    static final String FURNACE_ITEM = "minecraft:furnace";

    private final Minecraft minecraft;
    private final MinecraftStationBody station;

    MinecraftSmeltBody(Minecraft minecraft, MinecraftStationBody station) {
        this.minecraft = minecraft;
        this.station = station;
    }

    @Override
    public String cancellationReason(boolean expectScreen) {
        return station.cancellationReason(
                expectScreen, screen -> screen instanceof AbstractFurnaceScreen<?>);
    }

    @Override
    public String hazardReason() {
        return station.hazardReason();
    }

    @Override
    public boolean playerReady() {
        try {
            station.requirePlayer();
            return true;
        } catch (ClientException exception) {
            return false;
        }
    }

    @Override
    public void clearInput() {
        station.clearInput();
    }

    @Override
    public boolean furnaceMenuOpen() {
        return currentMenu() != null;
    }

    @Override
    public void closeFurnaceMenu() {
        LocalPlayer player = minecraft.player;
        if (player != null && player.containerMenu instanceof AbstractFurnaceMenu) {
            player.closeContainer();
        }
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
    public int inputSlot() {
        return AbstractFurnaceMenu.INGREDIENT_SLOT;
    }

    @Override
    public int fuelSlot() {
        return AbstractFurnaceMenu.FUEL_SLOT;
    }

    @Override
    public int resultSlot() {
        return AbstractFurnaceMenu.RESULT_SLOT;
    }

    @Override
    public int slotCount(int slot) {
        AbstractFurnaceMenu menu = currentMenu();
        return menu == null ? 0 : menu.getSlot(slot).getItem().getCount();
    }

    @Override
    public boolean resultPresent() {
        AbstractFurnaceMenu menu = currentMenu();
        return menu != null && menu.getSlot(AbstractFurnaceMenu.RESULT_SLOT).hasItem();
    }

    @Override
    public boolean slotItemMatches(int slot, String itemId) {
        AbstractFurnaceMenu menu = currentMenu();
        if (menu == null) {
            return false;
        }
        ItemStack stack = menu.getSlot(slot).getItem();
        return !stack.isEmpty() && itemId.equals(MinecraftStationBody.itemId(stack));
    }

    @Override
    public boolean smeltable(String itemId) throws ClientException {
        LocalPlayer player = station.requirePlayer();
        ItemStack stack = stackOf(itemId);
        return !stack.isEmpty()
                && player.level()
                        .getRecipeManager()
                        .getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(stack), player.level())
                        .isPresent();
    }

    @Override
    public boolean fuel(String itemId) throws ClientException {
        station.requirePlayer();
        ItemStack stack = stackOf(itemId);
        return !stack.isEmpty() && AbstractFurnaceBlockEntity.isFuel(stack);
    }

    @Override
    public int insertInput(String itemId) throws ClientException {
        return insertInto(AbstractFurnaceMenu.INGREDIENT_SLOT, itemId);
    }

    @Override
    public int insertFuel(String itemId) throws ClientException {
        return insertInto(AbstractFurnaceMenu.FUEL_SLOT, itemId);
    }

    @Override
    public int collectResult() throws ClientException {
        LocalPlayer player = station.requirePlayer();
        AbstractFurnaceMenu menu = requireMenu();
        Slot slot = menu.getSlot(AbstractFurnaceMenu.RESULT_SLOT);
        if (!slot.hasItem()) {
            return 0;
        }
        int before = slot.getItem().getCount();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        minecraft.gameMode.handleInventoryMouseClick(
                menu.containerId, AbstractFurnaceMenu.RESULT_SLOT, 0, ClickType.QUICK_MOVE, player);
        int after = menu.getSlot(AbstractFurnaceMenu.RESULT_SLOT).getItem().getCount();
        return Math.max(0, before - after);
    }

    @Override
    public float litProgress() {
        AbstractFurnaceMenu menu = currentMenu();
        return menu == null ? 0.0F : clamp(menu.getLitProgress());
    }

    @Override
    public float burnProgress() {
        AbstractFurnaceMenu menu = currentMenu();
        return menu == null ? 0.0F : clamp(menu.getBurnProgress());
    }

    @Override
    public boolean lit() {
        AbstractFurnaceMenu menu = currentMenu();
        return menu != null && menu.isLit();
    }

    @Override
    public int freeSlots() {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return 0;
        }
        int free = 0;
        for (ItemStack stack : player.getInventory().items) {
            if (stack.isEmpty()) {
                free++;
            }
        }
        return free;
    }

    private int insertInto(int targetSlot, String itemId) throws ClientException {
        LocalPlayer player = station.requirePlayer();
        AbstractFurnaceMenu menu = requireMenu();
        int source = findPlayerSlot(menu, itemId);
        if (source < 0) {
            return -1;
        }
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        int before = menu.getSlot(targetSlot).getItem().getCount();
        minecraft.gameMode.handleInventoryMouseClick(menu.containerId, source, 0, ClickType.QUICK_MOVE, player);
        int after = menu.getSlot(targetSlot).getItem().getCount();
        return Math.max(0, after - before);
    }

    private int findPlayerSlot(AbstractFurnaceMenu menu, String itemId) {
        for (int index = 0; index < menu.slots.size(); index++) {
            Slot slot = menu.getSlot(index);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            int containerSlot = slot.getContainerSlot();
            if (containerSlot < 0 || containerSlot >= 36) {
                continue;
            }
            if (slot.hasItem() && itemId.equals(MinecraftStationBody.itemId(slot.getItem()))) {
                return index;
            }
        }
        return -1;
    }

    private static ItemStack stackOf(String itemId) {
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id == null) {
            return ItemStack.EMPTY;
        }
        Item item = BuiltInRegistries.ITEM.get(id);
        return item == null ? ItemStack.EMPTY : item.getDefaultInstance();
    }

    private AbstractFurnaceMenu currentMenu() {
        LocalPlayer player = minecraft.player;
        return player != null && player.containerMenu instanceof AbstractFurnaceMenu furnaceMenu
                ? furnaceMenu
                : null;
    }

    private AbstractFurnaceMenu requireMenu() throws ClientException {
        AbstractFurnaceMenu menu = currentMenu();
        if (menu == null) {
            throw new ClientException(409, "smelt_rejected", "No furnace menu is open");
        }
        return menu;
    }

    private static float clamp(float value) {
        if (!Float.isFinite(value)) {
            return 0.0F;
        }
        return Math.max(0.0F, Math.min(1.0F, value));
    }
}
