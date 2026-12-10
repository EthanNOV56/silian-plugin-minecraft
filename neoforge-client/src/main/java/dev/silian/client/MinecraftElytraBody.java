package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Real client-thread implementation of the E7 elytra facts seam.
 *
 * <p>Everything here is read-only. Equipment comes from the existing E1
 * {@link InventoryBody} snapshot, motion from public {@code LocalPlayer}
 * getters, hazards from vanilla fluid/collision/world-border state and a
 * bounded headroom scan, and the landing candidates from
 * {@link ElytraLandingPlanner} over a bounded {@code ClientLevel} probe. No
 * packet is sent and no input is written by this class.
 *
 * <p>Vanilla fact mapping (1.21.1): gliding is shared flag 7
 * ({@code LivingEntity.isFallFlying()}); it can only continue while the chest
 * stack's item reports {@code canElytraFly} and the remaining durability is at
 * least 2 ({@code ElytraItem.isFlyEnabled}). Water/lava/levitation/passenger
 * states make a vanilla start impossible; those are reported as facts and the
 * controller fails closed.
 */
final class MinecraftElytraBody implements ElytraBody {
    /** Bounded radius for the "a rocket of mine is already flying" fact. */
    static final double ROCKET_SCAN_RADIUS = 16.0;

    private final Minecraft minecraft;
    private final InventoryBody inventory;

    MinecraftElytraBody(Minecraft minecraft, InventoryBody inventory) {
        this.minecraft = minecraft;
        this.inventory = inventory;
    }

    @Override
    public String cancellationReason() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return ElytraPolicy.DISCONNECTED;
        }
        if (player.isDeadOrDying()) {
            return ElytraPolicy.DEAD;
        }
        if (player.isSpectator()) {
            return ElytraPolicy.SPECTATOR;
        }
        if (minecraft.screen != null) {
            return ElytraPolicy.SCREEN_OPEN;
        }
        if (minecraft.isPaused()) {
            return ElytraPolicy.PAUSED;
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
    public ElytraEquipment equipment() throws ClientException {
        InventorySnapshot snapshot = inventory.snapshot();
        ElytraItemFact chest = ElytraItemFact.of(snapshot.slot(ElytraEquipment.CHEST_SLOT));
        int elytraCount = 0;
        for (InventorySlot slot : snapshot.inventory()) {
            elytraCount += count(slot, ElytraEquipment.ELYTRA_ID);
        }
        for (InventorySlot slot : snapshot.offhand()) {
            elytraCount += count(slot, ElytraEquipment.ELYTRA_ID);
        }
        for (InventorySlot slot : snapshot.armor()) {
            elytraCount += count(slot, ElytraEquipment.ELYTRA_ID);
        }

        int hotbarCount = 0;
        int totalFireworks = 0;
        int usableSlot = ElytraFireworks.NO_SLOT;
        List<ElytraFireworks.Slot> hotbarSlots = new ArrayList<>();
        for (int index = 0; index < 9; index++) {
            InventorySlot slot = snapshot.hotbarSlot(index);
            if (!ElytraEquipment.FIREWORK_ID.equals(slot.id())) {
                continue;
            }
            hotbarCount += slot.count();
            hotbarSlots.add(new ElytraFireworks.Slot(index, slot.count()));
            if (usableSlot < 0) {
                usableSlot = index;
            }
        }
        for (InventorySlot slot : snapshot.inventory()) {
            totalFireworks += count(slot, ElytraEquipment.FIREWORK_ID);
        }
        int offhandCount = 0;
        for (InventorySlot slot : snapshot.offhand()) {
            int count = count(slot, ElytraEquipment.FIREWORK_ID);
            offhandCount += count;
            totalFireworks += count;
        }
        boolean offhand = offhandCount > 0;
        boolean rocketActive = rocketActive(minecraft.player);
        ElytraFireworks fireworks = new ElytraFireworks(
                totalFireworks,
                hotbarCount,
                hotbarSlots,
                offhandCount,
                snapshot.selectedSlot(),
                usableSlot,
                offhand,
                rocketActive);
        return new ElytraEquipment(chest, elytraCount, fireworks);
    }

    @Override
    public ElytraMotion motion() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return ElytraMotion.EMPTY;
        }
        Vec3 velocity = player.getDeltaMovement();
        int minY = minecraft.level.getMinBuildHeight();
        int maxY = minecraft.level.getMaxBuildHeight();
        return new ElytraMotion(
                player.getX(),
                player.getY(),
                player.getZ(),
                player.getEyeY(),
                player.getYRot(),
                player.getXRot(),
                velocity.x,
                velocity.y,
                velocity.z,
                velocity.horizontalDistance(),
                velocity.y,
                player.onGround(),
                player.isFallFlying(),
                player.getPose().name().toLowerCase(Locale.ROOT),
                player.getFallFlyingTicks(),
                player.getY() - minY,
                groundDistance(player),
                minY,
                maxY,
                player.tickCount);
    }

    @Override
    public ElytraHazards hazards() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return ElytraHazards.empty();
        }
        double borderDistance = minecraft.level.getWorldBorder().getDistanceToBorder(player);
        boolean outsideBorder =
                !minecraft.level.getWorldBorder().isWithinBounds(player.blockPosition());
        boolean nearBorder = borderDistance < ElytraPolicy.BORDER_MARGIN;
        int headroom = headroom(player);
        boolean ceilingBlocked = headroom < ElytraPolicy.MIN_TAKEOFF_HEADROOM;
        boolean passenger = player.isPassenger();
        boolean creativeFlying = player.getAbilities().flying;
        boolean levitation = player.hasEffect(MobEffects.LEVITATION);
        boolean inWater = player.isInWater();
        boolean inLava = player.isInLava();
        boolean touchingWall = player.horizontalCollision;
        List<String> hazards = new ArrayList<>();
        if (inWater) {
            hazards.add(ElytraHazards.WATER);
        }
        if (inLava) {
            hazards.add(ElytraHazards.LAVA);
        }
        if (touchingWall) {
            hazards.add(ElytraHazards.WALL);
        }
        if (outsideBorder || nearBorder) {
            hazards.add(ElytraHazards.BORDER);
        }
        if (ceilingBlocked) {
            hazards.add(ElytraHazards.CEILING);
        }
        if (levitation) {
            hazards.add(ElytraHazards.LEVITATION);
        }
        return new ElytraHazards(
                inWater,
                inLava,
                player.isOnFire(),
                touchingWall,
                nearBorder,
                outsideBorder,
                borderDistance,
                headroom,
                ceilingBlocked,
                passenger,
                creativeFlying,
                levitation,
                hazards);
    }

    /**
     * Vanilla firework right-click: {@code MultiPlayerGameMode.useItem} sends
     * the normal ServerboundUseItemPacket and runs the client-side
     * {@code FireworkRocketItem.use} prediction. The client cannot consume or
     * spawn the rocket itself; the server validates {@code isFallFlying},
     * spawns the attached rocket and syncs the stack count.
     */
    @Override
    public void useFirework(boolean offhand) throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(
                    409, ElytraPolicy.DISCONNECTED, "Connect and wait for the real LocalPlayer first");
        }
        if (minecraft.screen != null) {
            throw new ClientException(
                    409, ElytraPolicy.SCREEN_OPEN, "Close the current screen before boosting");
        }
        if (minecraft.gameMode == null) {
            throw new ClientException(
                    409, ElytraPolicy.PLAYER_NOT_READY, "The client game mode is not ready");
        }
        if (player.isUsingItem()) {
            throw new ClientException(
                    409, ElytraPolicy.ITEM_USE_BUSY, "Another item use is already active");
        }
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (!player.getItemInHand(hand).is(Items.FIREWORK_ROCKET)) {
            throw new ClientException(
                    409, ElytraPolicy.NO_FIREWORK, "No firework rocket in that hand");
        }
        InteractionResult result = minecraft.gameMode.useItem(player, hand);
        if (result == InteractionResult.FAIL) {
            throw new ClientException(
                    409, ElytraPolicy.SERVER_REJECTED, "The client rejected the firework use");
        }
    }

    @Override
    public ElytraLandingScan landingScan(ElytraScanOptions options) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return ElytraLandingScan.empty(ElytraLandingScan.NO_SAFE_GROUND);
        }
        return ElytraLandingPlanner.scan(
                new LevelProbe(),
                player.getX(),
                player.getY(),
                player.getZ(),
                player.getYRot(),
                options);
    }

    private boolean rocketActive(LocalPlayer player) {
        if (player == null || minecraft.level == null) {
            return false;
        }
        AABB area = player.getBoundingBox().inflate(ROCKET_SCAN_RADIUS);
        return !minecraft.level
                .getEntities(
                        player,
                        area,
                        entity -> entity instanceof FireworkRocketEntity rocket
                                && rocket.getOwner() == player)
                .isEmpty();
    }

    /** Bounded downward scan for the first collision surface below the player. */
    private double groundDistance(LocalPlayer player) {
        int feet = Mth.floor(player.getY());
        int bottom = Math.max(
                minecraft.level.getMinBuildHeight(), feet - ElytraMotion.GROUND_SCAN_DEPTH);
        int x = Mth.floor(player.getX());
        int z = Mth.floor(player.getZ());
        for (int y = feet; y >= bottom; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!minecraft.level.isLoaded(pos)) {
                return ElytraMotion.GROUND_SCAN_DEPTH;
            }
            VoxelShape shape = minecraft.level.getBlockState(pos).getCollisionShape(minecraft.level, pos);
            if (!shape.isEmpty()) {
                double top = y + shape.max(Direction.Axis.Y);
                return Math.max(0.0, player.getY() - top);
            }
        }
        return ElytraMotion.GROUND_SCAN_DEPTH;
    }

    /**
     * Consecutive collision-free blocks above the feet, capped at
     * {@link ElytraMotion#HEADROOM_SCAN_HEIGHT}. The center column is used;
     * a player straddling two columns of a 1-wide tunnel is reported from the
     * column under the player center, which is the conservative case for the
     * two-block body. Unloaded blocks stop the count.
     */
    private int headroom(LocalPlayer player) {
        int feet = Mth.floor(player.getY());
        int x = Mth.floor(player.getX());
        int z = Mth.floor(player.getZ());
        for (int offset = 0; offset < ElytraMotion.HEADROOM_SCAN_HEIGHT; offset++) {
            BlockPos pos = new BlockPos(x, feet + offset, z);
            if (!minecraft.level.isLoaded(pos)) {
                return offset;
            }
            VoxelShape shape = minecraft.level.getBlockState(pos).getCollisionShape(minecraft.level, pos);
            if (!shape.isEmpty()) {
                return offset;
            }
        }
        return ElytraMotion.HEADROOM_SCAN_HEIGHT;
    }

    private static int count(InventorySlot slot, String itemId) {
        return slot != null && itemId.equals(slot.id()) ? slot.count() : 0;
    }

    /** Bounded block probe used by the pure landing planner. */
    private final class LevelProbe implements ElytraLandingPlanner.Probe {
        @Override
        public ElytraLandingPlanner.Block block(int x, int y, int z) {
            if (minecraft.level == null
                    || y < minecraft.level.getMinBuildHeight()
                    || y >= minecraft.level.getMaxBuildHeight()) {
                return null;
            }
            BlockPos pos = new BlockPos(x, y, z);
            if (!minecraft.level.isLoaded(pos)) {
                return null;
            }
            BlockState state = minecraft.level.getBlockState(pos);
            boolean collides = !state.getCollisionShape(minecraft.level, pos).isEmpty();
            boolean liquid = !state.getFluidState().isEmpty();
            String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            return new ElytraLandingPlanner.Block(collides, liquid, hazard(state), id);
        }

        @Override
        public boolean withinBorder(int x, int z) {
            return minecraft.level != null
                    && minecraft.level.getWorldBorder().isWithinBounds(x, z);
        }

        @Override
        public int minY() {
            return minecraft.level == null ? 0 : minecraft.level.getMinBuildHeight();
        }
    }

    /**
     * Vanilla landing hazards. This is a conservative explicit list of block
     * damage/trap states, not a claim over every modded hazard; unknown blocks
     * are treated as ordinary ground.
     */
    static String hazard(BlockState state) {
        if (!state.getFluidState().isEmpty()) {
            return state.getFluidState().is(FluidTags.LAVA)
                    ? ElytraLandingPlanner.HAZARD_LAVA
                    : ElytraLandingPlanner.HAZARD_WATER;
        }
        if (state.is(BlockTags.FIRE)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE)) {
            return ElytraLandingPlanner.HAZARD_FIRE;
        }
        if (state.is(Blocks.MAGMA_BLOCK)) {
            return ElytraLandingPlanner.HAZARD_MAGMA;
        }
        if (state.is(Blocks.CACTUS)) {
            return ElytraLandingPlanner.HAZARD_CACTUS;
        }
        if (state.is(Blocks.POWDER_SNOW)) {
            return ElytraLandingPlanner.HAZARD_POWDER_SNOW;
        }
        if (state.is(Blocks.SWEET_BERRY_BUSH)) {
            return ElytraLandingPlanner.HAZARD_SWEET_BERRY;
        }
        return null;
    }
}
