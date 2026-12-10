package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;

/** Reads the real LocalPlayer inventory and sends normal InventoryMenu clicks. */
final class MinecraftInventoryBody implements InventoryBody, InventoryActionBody {
    static final int ARMOR_SLOT_START = 36;
    static final int OFFHAND_SLOT = 40;

    private final Minecraft minecraft;

    MinecraftInventoryBody(Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    @Override
    public InventorySnapshot snapshot() throws ClientException {
        LocalPlayer player = requirePlayer();
        List<InventorySlot> inventory = new ArrayList<>(36);
        for (int index = 0; index < player.getInventory().items.size(); index++) {
            inventory.add(slotOf(player, index, player.getInventory().items.get(index)));
        }
        List<InventorySlot> armor = new ArrayList<>(4);
        for (int index = 0; index < player.getInventory().armor.size(); index++) {
            armor.add(slotOf(player, ARMOR_SLOT_START + index, player.getInventory().armor.get(index)));
        }
        List<InventorySlot> offhand = new ArrayList<>(1);
        for (int index = 0; index < player.getInventory().offhand.size(); index++) {
            offhand.add(slotOf(player, OFFHAND_SLOT + index, player.getInventory().offhand.get(index)));
        }
        return new InventorySnapshot(player.getInventory().selected, inventory, offhand, armor);
    }

    @Override
    public void clickSlot(int containerSlot) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.screen != null) {
            throw new ClientException(409, "screen_open", "Close the current screen before equipping");
        }
        if (player.containerMenu != player.inventoryMenu) {
            throw new ClientException(409, "container_open", "The player inventory menu is not active");
        }
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        minecraft.gameMode.handleInventoryMouseClick(
                player.inventoryMenu.containerId, containerSlot, 0, ClickType.PICKUP, player);
    }

    @Override
    public void clickInventorySlot(int inventorySlot, int button, ClickType type) throws ClientException {
        if (!InventoryActionPlanner.isMovableSlot(inventorySlot)) {
            throw new ClientException(400, "invalid_slot", "slot must be between 0 and 35");
        }
        LocalPlayer player = requirePlayer();
        if (minecraft.screen != null) {
            throw new ClientException(409, "screen_open", "Close the current screen before moving items");
        }
        if (player.containerMenu != player.inventoryMenu) {
            throw new ClientException(409, "container_open", "The player inventory menu is not active");
        }
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        int menuSlot = EquipPlanner.inventorySlotToMenuSlot(inventorySlot);
        minecraft.gameMode.handleInventoryMouseClick(
                player.inventoryMenu.containerId, menuSlot, button, type, player);
    }

    @Override
    public int maxStackSize(int inventorySlot) throws ClientException {
        if (!InventoryActionPlanner.isMovableSlot(inventorySlot)) {
            throw new ClientException(400, "invalid_slot", "slot must be between 0 and 35");
        }
        LocalPlayer player = requirePlayer();
        return player.inventoryMenu.getSlot(EquipPlanner.inventorySlotToMenuSlot(inventorySlot))
                .getMaxStackSize();
    }

    @Override
    public boolean cursorEmpty() throws ClientException {
        return requirePlayer().inventoryMenu.getCarried().isEmpty();
    }

    @Override
    public void selectHotbar(int slot) throws ClientException {
        if (slot < 0 || slot > 8) {
            throw new ClientException(409, "invalid_hotbar_slot", "Hotbar slot must be between 0 and 8");
        }
        LocalPlayer player = requirePlayer();
        player.getInventory().selected = slot;
        player.connection.send(new ServerboundSetCarriedItemPacket(slot));
    }

    private LocalPlayer requirePlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || player.connection == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        return player;
    }

    private static InventorySlot slotOf(LocalPlayer player, int slot, ItemStack stack) {
        if (stack.isEmpty()) {
            return InventorySlot.empty(slot);
        }
        int infinity = 0;
        try {
            infinity = stack
                    .getEnchantments()
                    .getLevel(player.level()
                            .registryAccess()
                            .lookupOrThrow(Registries.ENCHANTMENT)
                            .getOrThrow(Enchantments.INFINITY));
        } catch (RuntimeException ignored) {
            // Fail closed: an unreadable enchantment registry means no Infinity.
        }
        var food = stack.get(DataComponents.FOOD);
        boolean crossbowCharged = stack.is(Items.CROSSBOW) && CrossbowItem.isCharged(stack);
        double[] attackDamage = {0.0};
        stack.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
            if (attribute.is(Attributes.ATTACK_DAMAGE)) {
                attackDamage[0] += modifier.amount();
            }
        });
        return new InventorySlot(
                slot,
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                stack.getCount(),
                infinity > 0,
                food != null,
                food == null ? 0 : food.nutrition(),
                food == null ? 0.0F : food.saturation(),
                crossbowCharged,
                attackDamage[0],
                stack.getMaxStackSize(),
                stack.getMaxDamage(),
                stack.getDamageValue());
    }
}
