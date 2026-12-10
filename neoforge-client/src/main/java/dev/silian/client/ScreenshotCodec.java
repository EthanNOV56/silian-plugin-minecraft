package dev.silian.client;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Pure screenshot sizing/encoding rules. This class never touches the
 * filesystem and accepts an image abstraction so the rules can be tested
 * without loading Minecraft classes.
 */
final class ScreenshotCodec {
    static final int TARGET_LONG_EDGE = 960;
    static final int MAX_TARGET_LONG_EDGE = 1280;
    static final long MAX_SOURCE_PIXELS = 16_000_000L;
    static final int MAX_PNG_BYTES = 1_500_000;

    private ScreenshotCodec() {}

    static ScreenshotResult encode(
            ScreenshotImage source, FrameInfo info, String capturedAt, boolean hudHidden) throws Exception {
        return encode(source, info, capturedAt, hudHidden, TARGET_LONG_EDGE);
    }

    static ScreenshotResult encode(
            ScreenshotImage source,
            FrameInfo info,
            String capturedAt,
            boolean hudHidden,
            int requestedLongEdge)
            throws Exception {
        if (source == null || info == null || capturedAt == null) {
            throw new ClientException(500, "internal_error", "The screenshot capture context is incomplete");
        }
        int sourceWidth = source.width();
        int sourceHeight = source.height();
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            throw new ClientException(503, "screenshot_failed", "The captured image is empty");
        }
        if ((long) sourceWidth * sourceHeight > MAX_SOURCE_PIXELS) {
            throw new ClientException(409, "resolution_too_large", "The render target exceeds 16000000 pixels");
        }

        int targetLongEdge = Math.min(Math.max(1, requestedLongEdge), MAX_TARGET_LONG_EDGE);
        int[] target = scaledSize(sourceWidth, sourceHeight, targetLongEdge);
        ScreenshotImage resized = null;
        try {
            ScreenshotImage image = source;
            if (target[0] != sourceWidth || target[1] != sourceHeight) {
                resized = source.resizeTo(target[0], target[1]);
                image = resized;
            }
            byte[] png = image.encodePng();
            if (png == null) {
                throw new ClientException(503, "screenshot_failed", "The client returned no PNG data");
            }
            if (png.length > MAX_PNG_BYTES) {
                throw new ClientException(413, "image_too_large", "The encoded PNG exceeds 1500000 bytes");
            }
            validatePng(png, target[0], target[1]);
            return new ScreenshotResult(
                    png,
                    target[0],
                    target[1],
                    sha256Hex(png),
                    capturedAt,
                    info.dimension(),
                    info.timeOfDay(),
                    info.yaw(),
                    info.pitch(),
                    hudHidden);
        } finally {
            if (resized != null) {
                resized.close();
            }
        }
    }

    static int[] scaledSize(int width, int height) {
        return scaledSize(width, height, TARGET_LONG_EDGE);
    }

    static int[] scaledSize(int width, int height, int targetLongEdge) {
        int clamped = Math.min(Math.max(1, targetLongEdge), MAX_TARGET_LONG_EDGE);
        int longest = Math.max(width, height);
        double scale = (double) clamped / longest;
        int scaledWidth = (int) Math.round(width * scale);
        int scaledHeight = (int) Math.round(height * scale);
        if (width >= height) {
            scaledWidth = clamped;
        } else {
            scaledHeight = clamped;
        }
        return new int[] {Math.max(1, scaledWidth), Math.max(1, scaledHeight)};
    }

    static void validatePng(byte[] png, int expectedWidth, int expectedHeight) throws ClientException {
        if (png.length < 24
                || png[0] != (byte) 0x89
                || png[1] != 'P'
                || png[2] != 'N'
                || png[3] != 'G'
                || png[4] != '\r'
                || png[5] != '\n'
                || png[6] != 0x1a
                || png[7] != '\n'
                || png[12] != 'I'
                || png[13] != 'H'
                || png[14] != 'D'
                || png[15] != 'R') {
            throw new ClientException(503, "screenshot_failed", "The client produced an invalid PNG");
        }
        int width = readInt(png, 16);
        int height = readInt(png, 20);
        if (width != expectedWidth || height != expectedHeight) {
            throw new ClientException(503, "screenshot_failed", "The PNG dimensions do not match the capture");
        }
    }

    static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 24)
                | ((data[offset + 1] & 0xff) << 16)
                | ((data[offset + 2] & 0xff) << 8)
                | (data[offset + 3] & 0xff);
    }
}
