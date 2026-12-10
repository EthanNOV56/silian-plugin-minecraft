package dev.silian.client;

import java.io.IOException;

/**
 * A captured client frame. Implementations backed by {@code NativeImage} must
 * only be captured on the render thread; resizing and PNG encoding are plain
 * CPU work and may run on the RPC thread.
 */
interface ScreenshotImage extends AutoCloseable {
    int width();

    int height();

    ScreenshotImage resizeTo(int width, int height);

    byte[] encodePng() throws IOException;

    @Override
    void close();
}
