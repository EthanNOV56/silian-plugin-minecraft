package dev.silian.client;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Single-flight A1 screenshot state machine.
 *
 * <p>The RPC thread arms a request and waits on a future. On the render thread
 * {@link #onRenderFramePre()} checks readiness, hides the vanilla HUD for the
 * frame, and {@link #onRenderFramePost()} downloads the frame, restores the HUD
 * in a finally block, and hands the raw image to the RPC thread for scaling and
 * PNG encoding. The render thread never waits for another frame, so a paused or
 * slow client cannot deadlock the RPC handler.
 *
 * <p>HUD restore is attempted on every exit path: normal capture, capture
 * exception, a missing post event (next pre or client tick watchdog), request
 * timeout, and disconnect.
 */
final class ScreenshotController {
    static final long CAPTURE_TIMEOUT_MS = 5_000L;
    static final long HIDE_TIMEOUT_MS = 1_000L;

    private final ScreenshotBackend backend;
    private final long captureTimeoutMs;
    private final Object lock = new Object();
    private Pending pending;
    private boolean inFlight;

    ScreenshotController(ScreenshotBackend backend) {
        this(backend, CAPTURE_TIMEOUT_MS);
    }

    ScreenshotController(ScreenshotBackend backend, long captureTimeoutMs) {
        if (backend == null) {
            throw new NullPointerException("backend");
        }
        if (captureTimeoutMs < 1) {
            throw new IllegalArgumentException("captureTimeoutMs must be positive");
        }
        this.backend = backend;
        this.captureTimeoutMs = captureTimeoutMs;
    }

    ScreenshotResult capture() throws Exception {
        return capture(ScreenshotCodec.TARGET_LONG_EDGE);
    }

    ScreenshotResult capture(int maxWidth) throws Exception {
        int targetLongEdge = Math.min(Math.max(1, maxWidth), ScreenshotCodec.MAX_TARGET_LONG_EDGE);
        Pending capture;
        synchronized (lock) {
            if (inFlight) {
                throw new ClientException(429, "screenshot_busy", "A screenshot capture is already in progress");
            }
            inFlight = true;
            capture = new Pending();
            pending = capture;
        }

        try {
            CapturedFrame frame;
            try {
                frame = capture.future.get(captureTimeoutMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException exception) {
                closeIfDelivered(capture);
                abandon(capture);
                throw new ClientException(503, "screenshot_timeout", "The client did not produce a screenshot in time");
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                closeIfDelivered(capture);
                abandon(capture);
                throw new ClientException(503, "screenshot_timeout", "The screenshot request was interrupted");
            } catch (CancellationException exception) {
                closeIfDelivered(capture);
                abandon(capture);
                throw new ClientException(503, "screenshot_timeout", "The screenshot request was cancelled");
            } catch (ExecutionException exception) {
                throw unwrap(exception.getCause());
            }
            try {
                return ScreenshotCodec.encode(
                        frame.image(), frame.info(), frame.capturedAt(), true, targetLongEdge);
            } finally {
                frame.image().close();
            }
        } finally {
            synchronized (lock) {
                if (pending == capture) {
                    pending = null;
                }
                // A timed-out capture that still has the HUD hidden keeps the
                // in-flight slot until the client thread restores it.
                if (!capture.abandoned || !capture.hideApplied) {
                    inFlight = false;
                }
            }
        }
    }

    /** Called from {@code RenderFrameEvent.Pre} on the render thread. */
    void onRenderFramePre() {
        Pending capture;
        synchronized (lock) {
            capture = pending;
            if (capture == null) {
                return;
            }
            if (capture.abandoned || capture.future.isDone()) {
                restoreLocked(capture);
                if (capture.abandoned) {
                    // The queued cleanup may not run if ticks are stalled; the
                    // render thread is already active, so release it here.
                    pending = null;
                    inFlight = false;
                }
                return;
            }
            if (capture.hideApplied) {
                // The previous frame never reached Post; never leave the HUD
                // hidden while trying again.
                restoreLocked(capture);
                pending = null;
                capture.future.completeExceptionally(
                        new ClientException(503, "screenshot_timeout", "The previous screenshot frame did not finish"));
                return;
            }
        }

        FrameInfo info;
        try {
            info = backend.inspect();
        } catch (ClientException exception) {
            fail(capture, exception);
            return;
        } catch (Throwable throwable) {
            fail(capture, new ClientException(503, "screenshot_failed", "The client could not inspect the frame"));
            return;
        }
        if ((long) info.width() * info.height() > ScreenshotCodec.MAX_SOURCE_PIXELS) {
            fail(capture, new ClientException(409, "resolution_too_large", "The render target exceeds 16000000 pixels"));
            return;
        }

        synchronized (lock) {
            if (pending != capture || capture.abandoned || capture.future.isDone()) {
                return;
            }
            capture.info = info;
            capture.previousHideGui = backend.hudHidden();
            backend.setHudHidden(true);
            capture.hideApplied = true;
            capture.hiddenAtNanos = System.nanoTime();
        }
    }

    /** Called from {@code RenderFrameEvent.Post} on the render thread. */
    void onRenderFramePost() {
        Pending capture;
        FrameInfo info;
        boolean previousHideGui;
        synchronized (lock) {
            capture = pending;
            if (capture == null || !capture.hideApplied) {
                return;
            }
            info = capture.info;
            previousHideGui = capture.previousHideGui;
        }

        ScreenshotImage image = null;
        ClientException failure = null;
        try {
            image = backend.capture();
        } catch (ClientException exception) {
            failure = exception;
        } catch (Throwable throwable) {
            failure = new ClientException(503, "screenshot_failed", "The client could not capture the frame");
        }
        String capturedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString();

        synchronized (lock) {
            boolean abandoned = capture.abandoned || pending != capture || capture.future.isDone();
            if (capture.hideApplied) {
                backend.setHudHidden(previousHideGui);
                capture.hideApplied = false;
            }
            if (abandoned) {
                if (image != null) {
                    image.close();
                }
                if (pending == capture) {
                    pending = null;
                }
                inFlight = false;
                return;
            }
            if (failure != null) {
                if (image != null) {
                    image.close();
                }
                pending = null;
                capture.future.completeExceptionally(failure);
                return;
            }
            if (image == null) {
                pending = null;
                capture.future.completeExceptionally(
                        new ClientException(503, "screenshot_failed", "The client returned no image"));
                return;
            }
            pending = null;
            capture.future.complete(new CapturedFrame(image, info, capturedAt));
        }
    }

    /** Watchdog for a post event that never arrived; must run on the client thread. */
    void onClientTick() {
        synchronized (lock) {
            Pending capture = pending;
            if (capture == null) {
                return;
            }
            if (capture.abandoned) {
                cleanupAbandonedLocked(capture);
                return;
            }
            if (capture.hideApplied
                    && System.nanoTime() - capture.hiddenAtNanos > TimeUnit.MILLISECONDS.toNanos(HIDE_TIMEOUT_MS)) {
                restoreLocked(capture);
                pending = null;
                capture.future.completeExceptionally(
                        new ClientException(503, "screenshot_timeout", "The screenshot frame did not finish"));
            }
        }
    }

    /** Fails any pending capture and restores the HUD. Must run on the client thread. */
    void cancel(String code, String message) {
        synchronized (lock) {
            Pending capture = pending;
            if (capture == null) {
                return;
            }
            capture.abandoned = true;
            restoreLocked(capture);
            pending = null;
            inFlight = false;
            capture.future.completeExceptionally(new ClientException(409, code, message));
        }
    }

    boolean isPending() {
        synchronized (lock) {
            return pending != null;
        }
    }

    private void abandon(Pending capture) {
        Runnable cleanup = null;
        synchronized (lock) {
            if (pending != capture) {
                return;
            }
            capture.abandoned = true;
            capture.future.cancel(false);
            if (capture.hideApplied) {
                cleanup = () -> cleanupAbandoned(capture);
            } else {
                pending = null;
                inFlight = false;
            }
        }
        if (cleanup != null) {
            try {
                backend.runOnClientThread(cleanup);
            } catch (Throwable throwable) {
                cleanup.run();
            }
        }
    }

    private void cleanupAbandoned(Pending capture) {
        synchronized (lock) {
            cleanupAbandonedLocked(capture);
        }
    }

    private void cleanupAbandonedLocked(Pending capture) {
        if (pending != capture) {
            return;
        }
        restoreLocked(capture);
        pending = null;
        inFlight = false;
    }

    private void fail(Pending capture, ClientException exception) {
        synchronized (lock) {
            if (pending != capture || capture.future.isDone()) {
                return;
            }
            restoreLocked(capture);
            pending = null;
            capture.future.completeExceptionally(exception);
        }
    }

    private void restoreLocked(Pending capture) {
        if (capture.hideApplied) {
            backend.setHudHidden(capture.previousHideGui);
            capture.hideApplied = false;
        }
    }

    private static Exception unwrap(Throwable cause) {
        if (cause instanceof ClientException clientException) {
            return clientException;
        }
        if (cause instanceof Exception exception) {
            return exception;
        }
        return new ClientException(500, "internal_error", "The screenshot capture failed");
    }

    /**
     * If a frame is handed over while this thread is timing out or being
     * interrupted, no one will encode it; close it instead of leaking the
     * NativeImage. If the future is still incomplete, the callback runs only if
     * a delivery later wins the race with {@link #abandon(Pending)}.
     */
    private static void closeIfDelivered(Pending capture) {
        capture.future.thenAccept(frame -> frame.image().close());
    }

    private record CapturedFrame(ScreenshotImage image, FrameInfo info, String capturedAt) {}

    private static final class Pending {
        private final CompletableFuture<CapturedFrame> future = new CompletableFuture<>();
        private FrameInfo info;
        private boolean previousHideGui;
        private boolean hideApplied;
        private boolean abandoned;
        private long hiddenAtNanos;
    }
}
