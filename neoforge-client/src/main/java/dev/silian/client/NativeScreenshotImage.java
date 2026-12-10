package dev.silian.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;

/** {@link ScreenshotImage} backed by Minecraft's off-heap {@link NativeImage}. */
final class NativeScreenshotImage implements ScreenshotImage {
    private final NativeImage image;

    NativeScreenshotImage(NativeImage image) {
        this.image = image;
    }

    @Override
    public int width() {
        return image.getWidth();
    }

    @Override
    public int height() {
        return image.getHeight();
    }

    @Override
    public ScreenshotImage resizeTo(int width, int height) {
        NativeImage target = new NativeImage(width, height, false);
        try {
            image.resizeSubRectTo(0, 0, image.getWidth(), image.getHeight(), target);
        } catch (Throwable throwable) {
            target.close();
            throw throwable;
        }
        return new NativeScreenshotImage(target);
    }

    @Override
    public byte[] encodePng() throws IOException {
        return image.asByteArray();
    }

    @Override
    public void close() {
        image.close();
    }
}
