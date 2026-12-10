package dev.silian.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.InteractionHand;

/** Sends vanilla-shaped player-action packets; no Minecraft.gameMode destroy calls. */
final class MinecraftBlockBreaker implements GatherPacketSink {
    private final Minecraft minecraft;
    private int sequence;

    MinecraftBlockBreaker(Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    @Override
    public void send(GatherBreakAction action, GatherBlock block, Direction face) {
        LocalPlayer player = minecraft.player;
        if (player == null || player.connection == null) {
            return;
        }
        if (action == GatherBreakAction.SWING) {
            player.swing(InteractionHand.MAIN_HAND);
            return;
        }
        ServerboundPlayerActionPacket.Action packetAction = switch (action) {
            case START -> ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK;
            case STOP -> ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK;
            case ABORT -> ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK;
            case SWING -> throw new IllegalStateException("handled above");
        };
        Direction direction = face == null ? Direction.getNearest(player.getLookAngle()) : face;
        player.connection.send(new ServerboundPlayerActionPacket(
                packetAction, new BlockPos(block.x(), block.y(), block.z()), direction, sequence++));
    }
}
