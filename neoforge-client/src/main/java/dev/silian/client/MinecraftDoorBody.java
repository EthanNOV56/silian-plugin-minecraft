package dev.silian.client;

import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * B4a live {@link MinecraftNavBlockOps.DoorBody}: the smallest client-thread
 * seam around the existing {@link NavBody} aim/cancellation path and the vanilla
 * use-item-on interaction.
 *
 * <p>It reads the real {@link BlockState} for the door facts (loaded, wooden,
 * iron, open), reuses {@link PlayerAim} and {@link NavBody#lookToward} for the
 * 10-degree-per-tick aim step, and sends one ordinary
 * {@link net.minecraft.client.multiplayer.MultiPlayerGameMode#useItemOn} click.
 * It never breaks the block, never selects an item or a hotbar slot, and never
 * moves the player. Reach and cancellation are rechecked by the adapter before
 * each stage; the executor's fresh-snapshot revalidation remains the authority
 * for the post-open state.
 */
final class MinecraftDoorBody implements MinecraftNavBlockOps.DoorBody {

    private final Minecraft minecraft;
    private final NavBody navBody;

    MinecraftDoorBody(Minecraft minecraft, NavBody navBody) {
        this.minecraft = Objects.requireNonNull(minecraft, "minecraft");
        this.navBody = Objects.requireNonNull(navBody, "navBody");
    }

    @Override
    public String cancellationReason() {
        return navBody.cancellationReason();
    }

    @Override
    public MinecraftNavBlockOps.DoorFacts factsAt(int x, int y, int z) throws ClientException {
        LocalPlayer player = requirePlayer();
        BlockPos pos = new BlockPos(x, y, z);
        if (minecraft.level == null || !minecraft.level.isLoaded(pos)) {
            return MinecraftNavBlockOps.DoorFacts.unloaded();
        }
        BlockState state = minecraft.level.getBlockState(pos);
        if (!(state.getBlock() instanceof DoorBlock door)) {
            return MinecraftNavBlockOps.DoorFacts.notDoor();
        }
        return new MinecraftNavBlockOps.DoorFacts(
                true,
                true,
                state.is(BlockTags.WOODEN_DOORS),
                door.type() == BlockSetType.IRON,
                state.getValue(DoorBlock.OPEN));
    }

    @Override
    public boolean aimAt(int x, int y, int z) throws ClientException {
        LocalPlayer player = requirePlayer();
        double targetX = x + 0.5;
        double targetY = y + 0.5;
        double targetZ = z + 0.5;
        Vec3 eye = player.getEyePosition();
        double desiredYaw = PlayerAim.yawTo(eye.x, eye.y, eye.z, targetX, targetY, targetZ);
        double desiredPitch = PlayerAim.pitchTo(eye.x, eye.y, eye.z, targetX, targetY, targetZ);
        if (PlayerAim.aimed(player.getYRot(), player.getXRot(), desiredYaw, desiredPitch)) {
            return true;
        }
        navBody.lookToward(targetX, targetY, targetZ);
        return PlayerAim.aimed(player.getYRot(), player.getXRot(), desiredYaw, desiredPitch);
    }

    @Override
    public void open(int x, int y, int z) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(
                    409, "player_not_ready", "The client game mode is not ready to open a door");
        }
        BlockPos pos = new BlockPos(x, y, z);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        InteractionResult result =
                minecraft.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        if (result == null || result == InteractionResult.FAIL) {
            throw new ClientException(
                    409, "door_open_failed", "The server-side door interaction was rejected");
        }
        if (result.shouldSwing()) {
            player.swing(InteractionHand.MAIN_HAND);
        }
    }

    @Override
    public double distanceFromEye(int x, int y, int z) throws ClientException {
        LocalPlayer player = requirePlayer();
        return player.getEyePosition().distanceTo(Vec3.atCenterOf(new BlockPos(x, y, z)));
    }

    @Override
    public double blockInteractionRange() {
        LocalPlayer player = minecraft.player;
        return player == null ? 0.0 : player.blockInteractionRange();
    }

    private LocalPlayer requirePlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(
                    409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        return player;
    }
}
