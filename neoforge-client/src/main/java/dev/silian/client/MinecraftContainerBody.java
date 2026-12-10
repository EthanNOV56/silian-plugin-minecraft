package dev.silian.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Real client-thread implementation of the container window seam. It reuses
 * the station body for aiming/right-clicking an already placed container block
 * and sends ordinary {@code handleInventoryMouseClick} packets for clicks.
 * No block is placed, no player input is written and no transfer policy lives
 * here.
 */
final class MinecraftContainerBody implements ContainerBody {
    static final double NEARBY_RADIUS = 4.5;

    private final Minecraft minecraft;
    private final MinecraftStationBody station;
    private final MinecraftNavBody navBody;

    MinecraftContainerBody(Minecraft minecraft, MinecraftStationBody station, MinecraftNavBody navBody) {
        this.minecraft = minecraft;
        this.station = station;
        this.navBody = navBody;
    }

    @Override
    public String cancellationReason(boolean expectScreen) {
        return station.cancellationReason(
                expectScreen,
                screen -> screen instanceof AbstractContainerScreen<?> && containerMenuOpen());
    }

    @Override
    public NavPlayerState playerState() throws ClientException {
        return navBody.playerState();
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
    public boolean containerMenuOpen() {
        LocalPlayer player = minecraft.player;
        return player != null && player.containerMenu != player.inventoryMenu;
    }

    @Override
    public ContainerSnapshot snapshot() throws ClientException {
        LocalPlayer player = station.requirePlayer();
        if (!containerMenuOpen()) {
            throw new ClientException(409, "container_not_open", "No container menu is open");
        }
        AbstractContainerMenu menu = player.containerMenu;
        ResourceLocation menuKey = BuiltInRegistries.MENU.getKey(menu.getType());
        String type = menuKey == null ? "unknown" : menuKey.toString();
        String title = minecraft.screen instanceof AbstractContainerScreen<?> screen
                ? screen.getTitle().getString()
                : null;
        List<ContainerSlot> slots = new ArrayList<>(menu.slots.size());
        for (int index = 0; index < menu.slots.size(); index++) {
            slots.add(slotOf(player, index, menu.getSlot(index)));
        }
        ContainerSlot cursor = slotOfFacts(-1, "cursor", -1, menu.getCarried(), false, false);
        return new ContainerSnapshot(menu.containerId, type, title, slots, cursor, navBody.playerState());
    }

    @Override
    public void closeContainer() {
        LocalPlayer player = minecraft.player;
        if (player != null && containerMenuOpen()) {
            player.closeContainer();
        }
    }

    @Override
    public ContainerTarget findContainer(String blockId) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return null;
        }
        BlockPos center = player.blockPosition();
        ContainerTarget best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (BlockPos pos : BlockPos.betweenClosed(
                center.getX() - 5, center.getY() - 5, center.getZ() - 5,
                center.getX() + 5, center.getY() + 5, center.getZ() + 5)) {
            ContainerTarget candidate = targetAt(player, pos, blockId);
            if (candidate == null) {
                continue;
            }
            double distance = player.distanceToSqr(Vec3.atCenterOf(pos));
            if (distance >= bestDistance) {
                continue;
            }
            bestDistance = distance;
            best = candidate;
        }
        return best;
    }

    @Override
    public ContainerTarget containerAt(int x, int y, int z, String blockId) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return null;
        }
        return targetAt(player, new BlockPos(x, y, z), blockId);
    }

    private ContainerTarget targetAt(LocalPlayer player, BlockPos pos, String blockId) {
        if (!minecraft.level.isLoaded(pos)) {
            return null;
        }
        BlockState state = minecraft.level.getBlockState(pos);
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        if (!ContainerCatalog.isSupported(id)) {
            return null;
        }
        if (blockId != null && !blockId.equals(id)) {
            return null;
        }
        double distance = player.distanceToSqr(Vec3.atCenterOf(pos));
        if (distance > NEARBY_RADIUS * NEARBY_RADIUS) {
            return null;
        }
        if (!BlockSight.hasLineOfSight(minecraft.level, player, Vec3.atCenterOf(pos), pos)) {
            return null;
        }
        return new ContainerTarget(id, pos.getX(), pos.getY(), pos.getZ());
    }

    @Override
    public boolean aimContainer(ContainerTarget target) {
        return station.aimStation(placementOf(target));
    }

    @Override
    public void openContainer(ContainerTarget target) throws ClientException {
        station.openStation(placementOf(target));
    }

    private static StationPlacement placementOf(ContainerTarget target) {
        return new StationPlacement(
                target.x(), target.y(), target.z(), Direction.UP, target.x(), target.y(), target.z());
    }

    @Override
    public void clickSlot(int menuSlot, int button, ClickType type) throws ClientException {
        LocalPlayer player = station.requirePlayer();
        if (!containerMenuOpen()) {
            throw new ClientException(409, "container_not_open", "No container menu is open");
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menuSlot < 0 || menuSlot >= menu.slots.size()) {
            throw new ClientException(400, "invalid_slot", "slot is outside the open container menu");
        }
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        minecraft.gameMode.handleInventoryMouseClick(menu.containerId, menuSlot, button, type, player);
    }

    @Override
    public boolean cursorEmpty() {
        LocalPlayer player = minecraft.player;
        return player == null
                || player.containerMenu == player.inventoryMenu
                || player.containerMenu.getCarried().isEmpty();
    }

    @Override
    public Set<Integer> placeableSlots(String itemId) {
        LocalPlayer player = minecraft.player;
        if (player == null || itemId == null || !containerMenuOpen()) {
            return Set.of();
        }
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id == null) {
            return Set.of();
        }
        Item item = BuiltInRegistries.ITEM.get(id);
        if (item == null || item == Items.AIR) {
            return Set.of();
        }
        ItemStack probe = item.getDefaultInstance();
        AbstractContainerMenu menu = player.containerMenu;
        Set<Integer> placeable = new HashSet<>();
        for (int index = 0; index < menu.slots.size(); index++) {
            if (menu.getSlot(index).mayPlace(probe)) {
                placeable.add(index);
            }
        }
        return placeable;
    }

    private static ContainerSlot slotOf(LocalPlayer player, int menuSlot, Slot slot) {
        boolean playerInventory = slot.container instanceof Inventory;
        String kind;
        int containerIndex = slot.getContainerSlot();
        if (playerInventory) {
            kind = containerIndex < 9
                    ? "hotbar"
                    : containerIndex < 36 ? "inventory" : containerIndex < 40 ? "armor" : "offhand";
        } else {
            kind = slot instanceof ResultSlot || slot instanceof FurnaceResultSlot
                    ? "result"
                    : "container";
        }
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) {
            return new ContainerSlot(
                    menuSlot,
                    kind,
                    containerIndex,
                    null,
                    0,
                    slot.getMaxStackSize(),
                    0,
                    0,
                    false,
                    0,
                    0.0F,
                    slot.mayPickup(player),
                    slot instanceof ResultSlot);
        }
        return slotOfFacts(
                menuSlot,
                kind,
                containerIndex,
                stack,
                slot.mayPickup(player),
                slot instanceof ResultSlot);
    }

    private static ContainerSlot slotOfFacts(
            int menuSlot,
            String kind,
            int containerIndex,
            ItemStack stack,
            boolean mayPickup,
            boolean craftingResult) {
        if (stack == null || stack.isEmpty()) {
            return new ContainerSlot(
                    menuSlot, kind, containerIndex, null, 0, 0, 0, 0, false, 0, 0.0F, mayPickup, craftingResult);
        }
        var food = stack.get(DataComponents.FOOD);
        return new ContainerSlot(
                menuSlot,
                kind,
                containerIndex,
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                stack.getCount(),
                stack.getMaxStackSize(),
                stack.getMaxDamage(),
                stack.getDamageValue(),
                food != null,
                food == null ? 0 : food.nutrition(),
                food == null ? 0.0F : food.saturation(),
                mayPickup,
                craftingResult);
    }
}
