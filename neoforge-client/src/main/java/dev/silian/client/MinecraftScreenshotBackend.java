package dev.silian.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;

final class MinecraftScreenshotBackend implements ScreenshotBackend {
    private final Minecraft minecraft;

    MinecraftScreenshotBackend(Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    @Override
    public FrameInfo inspect() throws ClientException {
        LocalPlayer player = requireReady();
        RenderTarget target = requireTarget();
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        return new FrameInfo(
                target.width,
                target.height,
                minecraft.level.dimension().location().toString(),
                Math.floorMod(minecraft.level.getDayTime(), 24_000L),
                Float.isFinite(yaw) ? yaw : 0.0F,
                Float.isFinite(pitch) ? pitch : 0.0F);
    }

    @Override
    public ScreenshotImage capture() throws Exception {
        requireReady();
        RenderTarget target = requireTarget();
        if ((long) target.width * target.height > ScreenshotCodec.MAX_SOURCE_PIXELS) {
            throw new ClientException(409, "resolution_too_large", "The render target exceeds 16000000 pixels");
        }
        NativeImage image = Screenshot.takeScreenshot(target);
        return new NativeScreenshotImage(image);
    }

    @Override
    public boolean hudHidden() {
        return minecraft.options.hideGui;
    }

    @Override
    public void setHudHidden(boolean hidden) {
        minecraft.options.hideGui = hidden;
    }

    @Override
    public void runOnClientThread(Runnable task) {
        minecraft.execute(task);
    }

    private LocalPlayer requireReady() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        if (minecraft.screen != null) {
            throw new ClientException(409, "screen_open", "Close the current screen before taking a screenshot");
        }
        return player;
    }

    private RenderTarget requireTarget() throws ClientException {
        RenderTarget target = minecraft.getMainRenderTarget();
        if (target == null || target.width <= 0 || target.height <= 0) {
            throw new ClientException(409, "player_not_ready", "The main render target is not available");
        }
        return target;
    }
}
