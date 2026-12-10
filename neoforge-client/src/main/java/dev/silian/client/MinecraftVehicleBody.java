package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.monster.Strider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.MinecartFurnace;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.phys.AABB;

/**
 * Real client-thread implementation of the E6 vehicle seam. It reads bounded
 * entity facts and sends ordinary vanilla interactions; no packet layout is
 * hand-rolled, no dependency is added and no navigation/route decision is made
 * here.
 *
 * <p>Mounting mirrors mineflayer's {@code bot.mount}: the vanilla client's
 * use-entity interaction ({@code MultiPlayerGameMode#interact}, the same path
 * as a right-click on an entity). The server validates distance and the
 * vehicle's own seat rules and attaches the player; the controller waits for
 * that passenger fact on the client tick. Dismount is the vanilla sneak input
 * handled by the player controller. Steering writes the same {@code Input}
 * fields vanilla reads while riding.
 */
final class MinecraftVehicleBody implements VehicleBody {
    /** Server-side entity interaction padding used by handleInteract. */
    private static final double INTERACTION_PADDING = 1.0;

    private final Minecraft minecraft;

    MinecraftVehicleBody(Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    @Override
    public String cancellationReason() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return VehicleController.REASON_DISCONNECTED;
        }
        if (player.isDeadOrDying()) {
            return "dead";
        }
        if (player.isSpectator()) {
            return "spectator";
        }
        if (minecraft.screen != null) {
            return VehicleController.REASON_SCREEN_OPEN;
        }
        if (minecraft.isPaused()) {
            return "paused";
        }
        return null;
    }

    @Override
    public boolean playerReady() {
        return minecraft.player != null
                && minecraft.level != null
                && minecraft.getConnection() != null;
    }

    @Override
    public boolean mounted() {
        return minecraft.player != null && minecraft.player.isPassenger();
    }

    @Override
    public VehicleFact currentVehicle() {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return null;
        }
        Entity vehicle = player.getVehicle();
        return vehicle == null ? null : fact(vehicle, player);
    }

    @Override
    public VehicleFact target(int entityId, double radius) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return null;
        }
        Entity entity = minecraft.level.getEntity(entityId);
        if (entity == null || entity == player || entity.isRemoved() || entity.isSpectator()) {
            return null;
        }
        if (player.distanceToSqr(entity.getX(), entity.getY(), entity.getZ()) > radius * radius) {
            return null;
        }
        return fact(entity, player);
    }

    @Override
    public VehicleScan scan(double radius, int maxCandidates) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return VehicleScan.empty();
        }
        Entity currentVehicle = player.getVehicle();
        AABB area = player.getBoundingBox().inflate(radius);
        List<Entity> found = minecraft.level.getEntities(
                player,
                area,
                entity -> entity != currentVehicle
                        && !entity.isRemoved()
                        && !entity.isSpectator()
                        && VehicleCatalog.isSupported(typeId(entity)));
        List<VehicleFact> facts = new ArrayList<>(found.size());
        for (Entity entity : found) {
            facts.add(fact(entity, player));
        }
        facts.sort(Comparator.comparingDouble(
                        (VehicleFact fact) -> player.distanceToSqr(fact.x(), fact.y(), fact.z()))
                .thenComparingInt(VehicleFact::entityId));
        if (facts.size() > maxCandidates) {
            return new VehicleScan(List.copyOf(facts.subList(0, maxCandidates)), true);
        }
        return new VehicleScan(facts, false);
    }

    @Override
    public void mount(VehicleFact target) throws ClientException {
        LocalPlayer player = requirePlayer();
        Entity entity = minecraft.level.getEntity(target.entityId());
        if (entity == null || entity.isRemoved()) {
            throw new ClientException(
                    409, VehicleController.REASON_NO_VEHICLE, "The target vehicle is no longer loaded");
        }
        if (minecraft.gameMode == null) {
            throw new ClientException(
                    409, VehicleController.REASON_DISCONNECTED, "The client has no game mode");
        }
        // Mirror the server's own interaction reach gate (entity AABB plus the
        // vanilla 1.0 padding) instead of claiming an interaction the server
        // would silently drop.
        if (!player.canInteractWithEntity(entity, INTERACTION_PADDING)) {
            throw new ClientException(
                    409, VehicleController.REASON_OUT_OF_REACH, "Move closer to the vehicle before mounting");
        }
        // Sneak is the dismount/secondary-use input; a mount must not be routed
        // into horse-inventory or chest-boat container interaction.
        player.setShiftKeyDown(false);
        if (player.input != null) {
            player.input.shiftKeyDown = false;
        }
        InteractionResult result = minecraft.gameMode.interact(player, entity, InteractionHand.MAIN_HAND);
        if (result == InteractionResult.FAIL) {
            throw new ClientException(
                    409, VehicleController.REASON_SERVER_REJECTED, "The client rejected the vehicle interaction");
        }
    }

    @Override
    public void releaseControls() {
        LocalPlayer player = minecraft.player;
        if (player == null || player.input == null) {
            return;
        }
        var input = player.input;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.forwardImpulse = 0.0F;
        input.leftImpulse = 0.0F;
        input.shiftKeyDown = false;
        player.xxa = 0.0F;
        player.zza = 0.0F;
        player.setSprinting(false);
        player.setShiftKeyDown(false);
        // input.jumping is intentionally not cleared here; see VehicleBody.
    }

    @Override
    public void clearInput() {
        LocalPlayer player = minecraft.player;
        if (player == null || player.input == null) {
            return;
        }
        var input = player.input;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.forwardImpulse = 0.0F;
        input.leftImpulse = 0.0F;
        input.jumping = false;
        input.shiftKeyDown = false;
        player.xxa = 0.0F;
        player.zza = 0.0F;
        player.setJumping(false);
        player.setSprinting(false);
        player.setShiftKeyDown(false);
    }

    private LocalPlayer requirePlayer() throws ClientException {
        if (!playerReady()) {
            throw new ClientException(
                    409, VehicleController.REASON_DISCONNECTED, "Connect and wait for the real LocalPlayer first");
        }
        return minecraft.player;
    }

    /**
     * Immutable fact for one entity. Only public vanilla getters are used; no
     * reflection, reflection-like entity-data access or per-wood item lookup is
     * involved.
     */
    private VehicleFact fact(Entity entity, LocalPlayer player) {
        String type = typeId(entity);
        VehicleCatalog.Entry entry = VehicleCatalog.of(type);
        boolean isBoat = entity instanceof Boat;
        String variant = isBoat ? ((Boat) entity).getVariant().getName() : null;
        String kind = entry == null ? VehicleCatalog.KIND_OTHER : entry.kind();
        int passengers = entity.getPassengers().size();
        boolean mountedHere = player != null && player.getVehicle() == entity;
        Integer seat = null;
        if (mountedHere) {
            int index = entity.getPassengers().indexOf(player);
            seat = index < 0 ? null : index;
        }
        Float health = entity instanceof LivingEntity living ? living.getHealth() : null;
        Float maxHealth = entity instanceof LivingEntity living ? living.getMaxHealth() : null;
        Float damage = entity instanceof VehicleEntity vehicle ? vehicle.getDamage() : null;
        Boolean onRail = entity instanceof AbstractMinecart cart ? cart.isOnRails() : null;
        Boolean hasFuel =
                entity instanceof MinecartFurnace furnace
                        ? furnace.getDefaultDisplayBlockState().getValue(FurnaceBlock.LIT)
                        : null;
        Boolean tamed = entity instanceof AbstractHorse horse ? horse.isTamed() : null;
        Boolean saddled = saddleFact(entity);
        boolean controllable = false;
        String controlReason = null;
        if (mountedHere) {
            ControlFact control = controlFact(entity, player);
            controllable = control.controllable();
            controlReason = control.reason();
        }
        double distance = player == null
                ? 0.0
                : Math.sqrt(player.distanceToSqr(entity.getX(), entity.getY(), entity.getZ()));
        boolean inReach = player != null
                && player.canInteractWithEntity(entity, INTERACTION_PADDING);
        return new VehicleFact(
                entity.getId(),
                type,
                variant,
                kind,
                entry != null,
                entry != null && entry.rideable(),
                entry == null ? null : entry.seats(),
                passengers > 0,
                passengers,
                seat,
                health,
                maxHealth,
                damage,
                entity.getDeltaMovement().horizontalDistance(),
                entity.getX(),
                entity.getY(),
                entity.getZ(),
                round(distance),
                inReach,
                onRail,
                entity.isInWater(),
                hasFuel,
                tamed,
                saddled,
                controllable,
                controlReason);
    }

    private static Boolean saddleFact(Entity entity) {
        if (entity instanceof AbstractHorse horse) {
            return horse.isSaddled();
        }
        if (entity instanceof Pig pig) {
            return pig.isSaddled();
        }
        if (entity instanceof Strider strider) {
            return strider.isSaddled();
        }
        return null;
    }

    /**
     * Who may steer the vehicle right now. This mirrors vanilla
     * {@code getControllingPassenger} / steering-item rules rather than
     * assuming that sitting down grants control.
     */
    private static ControlFact controlFact(Entity entity, Player player) {
        if (entity instanceof Boat boat) {
            return boat.getControllingPassenger() == player
                    ? ControlFact.CONTROLLABLE
                    : new ControlFact(false, VehicleFact.CONTROL_REASON_NOT_CONTROLLING_SEAT);
        }
        if (entity instanceof AbstractMinecart) {
            return new ControlFact(false, VehicleFact.CONTROL_REASON_RAILS);
        }
        if (entity instanceof AbstractHorse horse) {
            if (!horse.isSaddled()) {
                return new ControlFact(false, VehicleFact.CONTROL_REASON_NOT_SADDLED);
            }
            return horse.getControllingPassenger() == player
                    ? ControlFact.CONTROLLABLE
                    : new ControlFact(false, VehicleFact.CONTROL_REASON_NOT_CONTROLLING_SEAT);
        }
        if (entity instanceof Pig pig) {
            if (!pig.isSaddled()) {
                return new ControlFact(false, VehicleFact.CONTROL_REASON_NOT_SADDLED);
            }
            if (!player.getMainHandItem().is(Items.CARROT_ON_A_STICK)) {
                return new ControlFact(false, VehicleFact.CONTROL_REASON_NO_STEERING_ITEM);
            }
            return pig.getControllingPassenger() == player
                    ? ControlFact.CONTROLLABLE
                    : new ControlFact(false, VehicleFact.CONTROL_REASON_NOT_CONTROLLING_SEAT);
        }
        if (entity instanceof Strider strider) {
            if (!strider.isSaddled()) {
                return new ControlFact(false, VehicleFact.CONTROL_REASON_NOT_SADDLED);
            }
            if (!player.getMainHandItem().is(Items.WARPED_FUNGUS_ON_A_STICK)) {
                return new ControlFact(false, VehicleFact.CONTROL_REASON_NO_STEERING_ITEM);
            }
            return strider.getControllingPassenger() == player
                    ? ControlFact.CONTROLLABLE
                    : new ControlFact(false, VehicleFact.CONTROL_REASON_NOT_CONTROLLING_SEAT);
        }
        return new ControlFact(false, VehicleFact.CONTROL_REASON_NOT_CONTROLLABLE);
    }

    private static String typeId(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private record ControlFact(boolean controllable, String reason) {
        static final ControlFact CONTROLLABLE = new ControlFact(true, null);
    }
}
