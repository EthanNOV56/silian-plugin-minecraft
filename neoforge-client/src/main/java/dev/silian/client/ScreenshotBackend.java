package dev.silian.client;

/**
 * Render-thread operations needed by {@link ScreenshotController}. Keeping
 * these behind an interface makes the A1 hide/capture/restore state machine
 * testable without a live Minecraft client.
 */
interface ScreenshotBackend {
    /** Checks world readiness and samples frame metadata. Must run on the client thread. */
    FrameInfo inspect() throws ClientException;

    /** Downloads the current main render target. Must run on the render thread. */
    ScreenshotImage capture() throws Exception;

    boolean hudHidden();

    void setHudHidden(boolean hidden);

    /** Queues a task on the client thread; the controller never blocks the render thread. */
    void runOnClientThread(Runnable task);
}
