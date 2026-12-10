package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Real client-thread implementation of the merchant seam. It mirrors the
 * mineflayer reference behaviour ({@code bot.openEntity}, {@code villager.js}
 * trade list parsing, {@code select_trade}) while reusing the E1
 * {@link MinecraftContainerBody} for menu snapshots, slot clicks, cursor reads
 * and closing.
 *
 * <p>No entity is attacked or removed, no block is placed and no trade policy
 * lives here. The bounded scan only reports the single nearest tradeable
 * villager/wandering trader; it never exposes a list of nearby entities.
 */
final class MinecraftMerchantBody implements MerchantBody {
    private final Minecraft minecraft;
    private final MinecraftStationBody station;
    private final MinecraftContainerBody containerBody;

    MinecraftMerchantBody(
            Minecraft minecraft, MinecraftStationBody station, MinecraftContainerBody containerBody) {
        this.minecraft = minecraft;
        this.station = station;
        this.containerBody = containerBody;
    }

    @Override
    public String cancellationReason(boolean expectScreen) {
        return station.cancellationReason(
                expectScreen,
                screen -> screen instanceof MerchantScreen && merchantMenuOpen());
    }

    @Override
    public NavPlayerState playerState() throws ClientException {
        return containerBody.playerState();
    }

    @Override
    public boolean playerReady() {
        return containerBody.playerReady();
    }

    @Override
    public boolean merchantMenuOpen() {
        LocalPlayer player = minecraft.player;
        return player != null && player.containerMenu instanceof MerchantMenu;
    }

    @Override
    public boolean containerMenuOpen() {
        return containerBody.containerMenuOpen();
    }

    @Override
    public ContainerSnapshot snapshot() throws ClientException {
        return containerBody.snapshot();
    }

    @Override
    public MerchantSnapshot merchant() throws ClientException {
        LocalPlayer player = station.requirePlayer();
        if (!(player.containerMenu instanceof MerchantMenu menu)) {
            throw new ClientException(409, "trade_not_open", "No merchant menu is open");
        }
        ContainerSnapshot container = containerBody.snapshot();
        List<MerchantOfferFacts> offers = new ArrayList<>(menu.getOffers().size());
        ItemStack paymentA = menu.getSlot(0).getItem();
        ItemStack paymentB = menu.getSlot(1).getItem();
        for (int index = 0; index < menu.getOffers().size(); index++) {
            MerchantOffer offer = menu.getOffers().get(index);
            ItemDetail input2 = offer.getItemCostB().isPresent() ? detail(offer.getCostB()) : null;
            offers.add(new MerchantOfferFacts(
                    index,
                    detail(offer.getBaseCostA()),
                    input2,
                    detail(offer.getResult()),
                    offer.getCostA().getCount(),
                    offer.getUses(),
                    offer.getMaxUses(),
                    Math.max(0, offer.getMaxUses() - offer.getUses()),
                    offer.isOutOfStock(),
                    offer.getDemand(),
                    offer.getSpecialPriceDiff(),
                    offer.getPriceMultiplier(),
                    offer.getXp(),
                    offer.satisfiedBy(paymentA, paymentB)));
        }
        ResourceLocation menuKey = BuiltInRegistries.MENU.getKey(menu.getType());
        String type = menuKey == null ? "unknown" : menuKey.toString();
        String title = container.title();
        if (title == null && minecraft.screen instanceof MerchantScreen screen) {
            title = screen.getTitle().getString();
        }
        return new MerchantSnapshot(
                menu.containerId,
                type,
                title,
                menu.getTraderLevel(),
                menu.getTraderXp(),
                menu.canRestock(),
                offers,
                container);
    }

    @Override
    public void closeContainer() {
        containerBody.closeContainer();
    }

    @Override
    public MerchantTarget findMerchant(Integer entityId, double radius) throws ClientException {
        LocalPlayer player = station.requirePlayer();
        if (minecraft.level == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        if (entityId != null) {
            Entity entity = minecraft.level.getEntity(entityId);
            if (!(entity instanceof AbstractVillager villager) || !tradeable(villager)) {
                throw new ClientException(
                        409, "no_villager", "No tradeable villager or wandering trader was found");
            }
            if (player.distanceToSqr(entity) > radius * radius
                    || !player.hasLineOfSight(entity)
                    || !player.canInteractWithEntity(entity, 0.0)) {
                throw new ClientException(
                        409, "out_of_reach", "The merchant is outside the bounded interaction reach");
            }
            return targetOf(player, villager);
        }
        AABB area = player.getBoundingBox().inflate(radius);
        List<AbstractVillager> candidates = minecraft.level.getEntitiesOfClass(
                AbstractVillager.class, area, villager -> tradeable(villager));
        AbstractVillager best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        boolean inRangeCandidate = false;
        for (AbstractVillager candidate : candidates) {
            double distance = player.distanceToSqr(candidate);
            if (distance > radius * radius) {
                continue;
            }
            inRangeCandidate = true;
            if (!player.hasLineOfSight(candidate) || !player.canInteractWithEntity(candidate, 0.0)) {
                continue;
            }
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        if (best != null) {
            return targetOf(player, best);
        }
        if (inRangeCandidate) {
            throw new ClientException(
                    409, "out_of_reach", "The merchant is outside the bounded interaction reach");
        }
        throw new ClientException(
                409, "no_villager", "No tradeable villager or wandering trader is within the bounded radius");
    }

    @Override
    public boolean aimMerchant(MerchantTarget target) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return false;
        }
        Entity entity = minecraft.level.getEntity(target.entityId());
        if (entity == null) {
            return false;
        }
        return aimAt(player, entity.getEyePosition());
    }

    @Override
    public void interactMerchant(MerchantTarget target) throws ClientException {
        LocalPlayer player = station.requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        Entity entity = minecraft.level == null ? null : minecraft.level.getEntity(target.entityId());
        if (!(entity instanceof AbstractVillager villager) || !tradeable(villager)) {
            throw new ClientException(409, "no_villager", "The merchant is no longer available");
        }
        if (!player.hasLineOfSight(entity) || !player.canInteractWithEntity(entity, 0.0)) {
            throw new ClientException(
                    409, "out_of_reach", "The merchant moved outside the bounded interaction reach");
        }
        player.setShiftKeyDown(false);
        minecraft.gameMode.interact(player, entity, InteractionHand.MAIN_HAND);
    }

    @Override
    public void selectTrade(int index) throws ClientException {
        LocalPlayer player = station.requirePlayer();
        if (!(player.containerMenu instanceof MerchantMenu menu)) {
            throw new ClientException(409, "trade_not_open", "No merchant menu is open");
        }
        if (index < 0 || index >= menu.getOffers().size()) {
            throw new ClientException(400, "invalid_offer", "offer is outside the merchant offer list");
        }
        if (player.connection == null) {
            throw new ClientException(409, "player_not_ready", "The client connection is not ready");
        }
        // Mirrors vanilla MerchantScreen#postButtonClick: update the client
        // selection hint and local payment/result prediction before the packet.
        menu.setSelectionHint(index);
        menu.tryMoveItems(index);
        player.connection.send(new ServerboundSelectTradePacket(index));
    }

    @Override
    public void clickSlot(int menuSlot, int button, ClickType type) throws ClientException {
        containerBody.clickSlot(menuSlot, button, type);
    }

    @Override
    public boolean cursorEmpty() throws ClientException {
        return containerBody.cursorEmpty();
    }

    private static boolean tradeable(AbstractVillager villager) {
        if (villager.isRemoved() || !villager.isAlive() || villager.isBaby() || villager.isTrading()) {
            return false;
        }
        if (villager.isSleeping()) {
            return false;
        }
        String type = BuiltInRegistries.ENTITY_TYPE.getKey(villager.getType()).toString();
        return "minecraft:villager".equals(type) || "minecraft:wandering_trader".equals(type);
    }

    private static MerchantTarget targetOf(LocalPlayer player, AbstractVillager villager) {
        String type = BuiltInRegistries.ENTITY_TYPE.getKey(villager.getType()).toString();
        String profession = null;
        if (villager instanceof Villager actual) {
            VillagerData data = actual.getVillagerData();
            ResourceLocation key = BuiltInRegistries.VILLAGER_PROFESSION.getKey(data.getProfession());
            profession = key == null ? null : key.toString();
        }
        return new MerchantTarget(
                villager.getId(),
                type,
                profession,
                villager.getX(),
                villager.getY(),
                villager.getZ(),
                Math.sqrt(player.distanceToSqr(villager)));
    }

    private boolean aimAt(LocalPlayer player, Vec3 target) {
        Vec3 eye = player.getEyePosition();
        double desiredYaw = PlayerAim.yawTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        double desiredPitch = PlayerAim.pitchTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        float yaw = PlayerAim.turnYaw(player.getYRot(), desiredYaw);
        float pitch = PlayerAim.turnPitch(player.getXRot(), desiredPitch);
        if (PlayerAim.aimed(yaw, pitch, desiredYaw, desiredPitch)
                && PlayerAim.aimed(player.getYRot(), player.getXRot(), desiredYaw, desiredPitch)) {
            return true;
        }
        if (yaw != player.getYRot() || pitch != player.getXRot()) {
            player.absRotateTo(yaw, pitch);
            player.setYHeadRot(yaw);
            player.setYBodyRot(yaw);
            if (player.connection != null) {
                player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround()));
            }
        }
        return PlayerAim.aimed(yaw, pitch, desiredYaw, desiredPitch);
    }

    private static ItemDetail detail(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return ItemDetail.empty();
        }
        var food = stack.get(DataComponents.FOOD);
        ItemDetail.Durability durability = stack.getMaxDamage() > 0
                ? new ItemDetail.Durability(
                        stack.getMaxDamage(),
                        stack.getDamageValue(),
                        Math.max(0, stack.getMaxDamage() - stack.getDamageValue()),
                        Math.max(
                                0.0,
                                Math.min(
                                        1.0,
                                        (double) (stack.getMaxDamage() - stack.getDamageValue())
                                                / (double) stack.getMaxDamage())))
                : null;
        ItemDetail.Food foodFacts =
                food == null ? null : new ItemDetail.Food(food.nutrition(), food.saturation());
        return new ItemDetail(
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                stack.getCount(),
                stack.getMaxStackSize(),
                durability,
                foodFacts);
    }
}
