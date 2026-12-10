package dev.silian.client;

import dev.silian.client.debug.DebugFrame;
import dev.silian.client.debug.DebugFrameProvider;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Live client-tick frame projection. It only reads the existing player, input
 * and status views; no simulation call, packet or world scan happens here.
 * Status suppliers are optional so the recorder can be constructed before the
 * navigation/combat controllers exist.
 */
final class MinecraftDebugFrames implements DebugFrameProvider {
    private final Minecraft minecraft;
    private final Supplier<NavigationStatus> navigation;
    private final Supplier<CombatStatus> combat;

    MinecraftDebugFrames(
            Minecraft minecraft,
            Supplier<NavigationStatus> navigation,
            Supplier<CombatStatus> combat) {
        this.minecraft = minecraft;
        this.navigation = navigation;
        this.combat = combat;
    }

    @Override
    public DebugFrame sample() {
        LocalPlayer player = minecraft.player;
        DebugFrame.Player playerFrame = null;
        DebugFrame.Input inputFrame = null;
        if (player != null) {
            var foot = player.blockPosition();
            playerFrame = new DebugFrame.Player(
                    player.getX(),
                    player.getY(),
                    player.getZ(),
                    player.getYRot(),
                    player.getXRot(),
                    player.onGround(),
                    player.getHealth(),
                    player.getFoodData().getFoodLevel(),
                    foot.getX(),
                    foot.getY(),
                    foot.getZ());
            if (player.input != null) {
                inputFrame = new DebugFrame.Input(
                        player.input.up,
                        player.input.down,
                        player.input.left,
                        player.input.right,
                        player.input.jumping,
                        player.isSprinting(),
                        player.input.shiftKeyDown,
                        player.input.forwardImpulse,
                        player.input.leftImpulse);
            }
        }
        DebugFrame.Nav navigationFrame = null;
        try {
            NavigationStatus status = navigation == null ? null : navigation.get();
            if (status != null) {
                navigationFrame = new DebugFrame.Nav(
                        status.state(),
                        status.engine(),
                        status.pathNodes(),
                        status.pathCost(),
                        status.replans(),
                        status.planMs(),
                        status.blockedReason(),
                        status.error(),
                        blockOp(status.blockOp()));
            }
        } catch (RuntimeException ignored) {
            // A status read must never break the client tick.
        }
        DebugFrame.Combat combatFrame = null;
        try {
            CombatStatus status = combat == null ? null : combat.get();
            if (status != null) {
                combatFrame = new DebugFrame.Combat(
                        status.state(),
                        status.mode(),
                        status.targetType(),
                        status.targets(),
                        status.kills(),
                        status.health(),
                        status.shieldReady(),
                        status.weapon(),
                        status.stopReason(),
                        status.error(),
                        status.style(),
                        status.outputMode());
            }
        } catch (RuntimeException ignored) {
            // A status read must never break the client tick.
        }
        return new DebugFrame(
                playerFrame,
                inputFrame,
                navigationFrame,
                combatFrame,
                navigationFrame == null ? null : navigationFrame.blockOp(),
                screen());
    }

    /**
     * Fully qualified class name of the currently open GUI, or null. Only a
     * stable read-only identifier is recorded, never a title or widget content.
     */
    private String screen() {
        return minecraft.screen == null ? null : minecraft.screen.getClass().getName();
    }

    private static DebugFrame.BlockOp blockOp(NavigationStatus.BlockOp blockOp) {
        if (blockOp == null) {
            return null;
        }
        return new DebugFrame.BlockOp(
                blockOp.kind(),
                blockOp.state(),
                blockOp.reason(),
                blockOp.index(),
                blockOp.x(),
                blockOp.y(),
                blockOp.z());
    }
}
