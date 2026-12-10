package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class ScreenshotControllerTest {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    void capturesOneFrameWithHudHiddenAndRestoresIt() throws Exception {
        FakeBackend backend = new FakeBackend();
        ScreenshotController controller = new ScreenshotController(backend, 2_000);
        Future<ScreenshotResult> future = executor.submit(() -> controller.capture());
        awaitPending(controller);

        assertFalse(backend.hudHidden);
        controller.onRenderFramePre();
        assertTrue(backend.hudHidden, "the HUD must be hidden before the frame is rendered");
        controller.onRenderFramePost();

        ScreenshotResult result = future.get(2, TimeUnit.SECONDS);
        assertTrue(backend.hudHiddenDuringCapture, "capture must run while the HUD is hidden");
        assertFalse(backend.hudHidden, "the previous HUD state must be restored in Post");
        assertTrue(result.hudHidden());
        assertEquals(960, result.width());
        assertEquals(540, result.height());
        assertEquals("minecraft:overworld", result.dimension());
        assertEquals(12345L, result.timeOfDay());
        assertEquals(12.5F, result.yaw());
        assertEquals(-3.5F, result.pitch());
        assertNotNull(backend.lastImage);
        assertTrue(backend.lastImage.closed(), "the caller-owned NativeImage must be closed after encoding");
        assertEquals(1, backend.captureCalls);
    }

    @Test
    void concurrentCaptureReturnsScreenshotBusy() throws Exception {
        FakeBackend backend = new FakeBackend();
        ScreenshotController controller = new ScreenshotController(backend, 2_000);
        Future<ScreenshotResult> first = executor.submit(() -> controller.capture());
        awaitPending(controller);

        ClientException busy = assertThrows(ClientException.class, () -> controller.capture());
        assertEquals(429, busy.httpStatus());
        assertEquals("screenshot_busy", busy.code());

        controller.onRenderFramePre();
        controller.onRenderFramePost();
        assertNotNull(first.get(2, TimeUnit.SECONDS));
    }

    @Test
    void screenOpenFailsWithoutHidingOrCapturing() throws Exception {
        FakeBackend backend = new FakeBackend();
        backend.inspectFailure = new ClientException(409, "screen_open", "Close the current screen");
        ScreenshotController controller = new ScreenshotController(backend, 2_000);
        Future<ScreenshotResult> future = executor.submit(() -> controller.capture());
        awaitPending(controller);

        controller.onRenderFramePre();

        assertFailure(future, 409, "screen_open");
        assertFalse(backend.hudHidden);
        assertEquals(0, backend.captureCalls);
    }

    @Test
    void oversizedSourceFailsWithoutHidingOrCapturing() throws Exception {
        FakeBackend backend = new FakeBackend();
        backend.info = new FrameInfo(4000, 4001, "minecraft:overworld", 0L, 0.0F, 0.0F);
        ScreenshotController controller = new ScreenshotController(backend, 2_000);
        Future<ScreenshotResult> future = executor.submit(() -> controller.capture());
        awaitPending(controller);

        controller.onRenderFramePre();

        assertFailure(future, 409, "resolution_too_large");
        assertFalse(backend.hudHidden);
        assertEquals(0, backend.captureCalls);
    }

    @Test
    void captureExceptionRestoresHud() throws Exception {
        FakeBackend backend = new FakeBackend();
        backend.captureFailure = new ClientException(409, "screen_open", "A screen opened before capture");
        ScreenshotController controller = new ScreenshotController(backend, 2_000);
        Future<ScreenshotResult> future = executor.submit(() -> controller.capture());
        awaitPending(controller);

        controller.onRenderFramePre();
        assertTrue(backend.hudHidden);
        controller.onRenderFramePost();

        assertFailure(future, 409, "screen_open");
        assertFalse(backend.hudHidden, "capture failure must restore the HUD");
    }

    @Test
    void genericCaptureFailureBecomesScreenshotFailed() throws Exception {
        FakeBackend backend = new FakeBackend();
        backend.captureFailure = new IllegalStateException("render target disappeared");
        ScreenshotController controller = new ScreenshotController(backend, 2_000);
        Future<ScreenshotResult> future = executor.submit(() -> controller.capture());
        awaitPending(controller);

        controller.onRenderFramePre();
        controller.onRenderFramePost();

        assertFailure(future, 503, "screenshot_failed");
        assertFalse(backend.hudHidden);
    }

    @Test
    void timeoutRestoresHudAndReturnsScreenshotTimeout() throws Exception {
        FakeBackend backend = new FakeBackend();
        ScreenshotController controller = new ScreenshotController(backend, 250);
        Future<ScreenshotResult> future = executor.submit(() -> controller.capture());
        awaitPending(controller);

        controller.onRenderFramePre();
        assertTrue(backend.hudHidden);

        assertFailure(future, 503, "screenshot_timeout");
        assertFalse(backend.hudHidden, "the timeout cleanup must restore the HUD");
        controller.onClientTick();
    }

    @Test
    void missingPostRestoresHudAndFailsTheRequest() throws Exception {
        FakeBackend backend = new FakeBackend();
        ScreenshotController controller = new ScreenshotController(backend, 2_000);
        Future<ScreenshotResult> future = executor.submit(() -> controller.capture());
        awaitPending(controller);

        controller.onRenderFramePre();
        assertTrue(backend.hudHidden);
        controller.onRenderFramePre();

        assertFailure(future, 503, "screenshot_timeout");
        assertFalse(backend.hudHidden, "a stale hidden frame must not survive the next Pre");
        assertEquals(0, backend.captureCalls);
    }

    @Test
    void disconnectCancellationRestoresHud() throws Exception {
        FakeBackend backend = new FakeBackend();
        ScreenshotController controller = new ScreenshotController(backend, 2_000);
        Future<ScreenshotResult> future = executor.submit(() -> controller.capture());
        awaitPending(controller);

        controller.onRenderFramePre();
        assertTrue(backend.hudHidden);
        controller.cancel("player_not_ready", "The player left the world");

        assertFailure(future, 409, "player_not_ready");
        assertFalse(backend.hudHidden);
    }

    private static void awaitPending(ScreenshotController controller) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline) {
            if (controller.isPending()) {
                return;
            }
            Thread.sleep(1);
        }
        fail("screenshot capture did not become pending");
    }

    private static void assertFailure(Future<ScreenshotResult> future, int httpStatus, String code) throws Exception {
        ExecutionException exception = assertThrows(ExecutionException.class, () -> future.get(2, TimeUnit.SECONDS));
        ClientException cause = assertInstanceOf(ClientException.class, exception.getCause());
        assertEquals(httpStatus, cause.httpStatus());
        assertEquals(code, cause.code());
    }

    private static final class FakeBackend implements ScreenshotBackend {
        private FrameInfo info = new FrameInfo(1920, 1080, "minecraft:overworld", 12345L, 12.5F, -3.5F);
        private ClientException inspectFailure;
        private Exception captureFailure;
        private boolean hudHidden;
        private int captureCalls;
        private boolean hudHiddenDuringCapture;
        private ScreenshotTestImages.Image lastImage;

        @Override
        public FrameInfo inspect() throws ClientException {
            if (inspectFailure != null) {
                throw inspectFailure;
            }
            return info;
        }

        @Override
        public ScreenshotImage capture() throws Exception {
            captureCalls++;
            hudHiddenDuringCapture = hudHidden;
            if (captureFailure != null) {
                throw captureFailure;
            }
            lastImage = ScreenshotTestImages.solid(1920, 1080);
            return lastImage;
        }

        @Override
        public boolean hudHidden() {
            return hudHidden;
        }

        @Override
        public void setHudHidden(boolean hidden) {
            hudHidden = hidden;
        }

        @Override
        public void runOnClientThread(Runnable task) {
            task.run();
        }
    }
}
