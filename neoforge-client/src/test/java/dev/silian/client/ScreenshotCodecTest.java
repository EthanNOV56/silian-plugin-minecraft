package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ScreenshotCodecTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void encodesScaledPngWithMetadataWithoutWritingFiles() throws Exception {
        ScreenshotTestImages.Image source = ScreenshotTestImages.solid(1920, 1080);
        FrameInfo info = new FrameInfo(1920, 1080, "minecraft:overworld", 12345L, 12.5F, -3.5F);

        ScreenshotResult result = ScreenshotCodec.encode(
                source, info, "2026-11-06T13:45:00.123Z", true);

        assertEquals(960, result.width());
        assertEquals(540, result.height());
        assertArrayEquals(
                new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'},
                java.util.Arrays.copyOf(result.png(), 8));
        assertEquals(960, ScreenshotTestImages.pngWidth(result.png()));
        assertEquals(540, ScreenshotTestImages.pngHeight(result.png()));
        assertEquals(result.png().length, result.bytes());
        assertEquals(64, result.sha256().length());
        assertEquals(ScreenshotCodec.sha256Hex(result.png()), result.sha256());
        assertEquals("2026-11-06T13:45:00.123Z", result.capturedAt());
        assertEquals("minecraft:overworld", result.dimension());
        assertEquals(12345L, result.timeOfDay());
        assertEquals(12.5F, result.yaw());
        assertEquals(-3.5F, result.pitch());
        assertTrue(result.hudHidden());
        assertEquals(1, source.resizeRequests().size());
        assertArrayEquals(new int[] {960, 540}, source.resizeRequests().get(0));
        assertEquals(0, source.encodeCalls());
        try (var files = Files.list(temporaryDirectory)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void scalesPortraitAndSquareToLongEdge960() throws Exception {
        ScreenshotTestImages.Image portrait = ScreenshotTestImages.solid(1080, 1920);
        ScreenshotResult portraitResult = ScreenshotCodec.encode(
                portrait,
                new FrameInfo(1080, 1920, "minecraft:the_nether", 0L, 0.0F, 0.0F),
                "2026-11-06T13:45:00Z",
                true);
        assertEquals(540, portraitResult.width());
        assertEquals(960, portraitResult.height());
        assertArrayEquals(new int[] {540, 960}, portrait.resizeRequests().get(0));

        ScreenshotTestImages.Image square = ScreenshotTestImages.solid(1000, 1000);
        ScreenshotResult squareResult = ScreenshotCodec.encode(
                square,
                new FrameInfo(1000, 1000, "minecraft:overworld", 0L, 0.0F, 0.0F),
                "2026-11-06T13:45:00Z",
                true);
        assertEquals(960, squareResult.width());
        assertEquals(960, squareResult.height());
        assertArrayEquals(new int[] {960, 960}, square.resizeRequests().get(0));
    }

    @Test
    void rejectsSourceOverSixteenMegapixelsBeforeResizing() {
        ScreenshotTestImages.Image source = ScreenshotTestImages.raw(4000, 4001, new byte[0]);

        ClientException exception = assertThrows(
                ClientException.class,
                () -> ScreenshotCodec.encode(
                        source,
                        new FrameInfo(4000, 4001, "minecraft:overworld", 0L, 0.0F, 0.0F),
                        "2026-11-06T13:45:00Z",
                        true));

        assertEquals(409, exception.httpStatus());
        assertEquals("resolution_too_large", exception.code());
        assertEquals(0, source.resizeRequests().size());
        assertEquals(0, source.encodeCalls());
    }

    @Test
    void rejectsPngOverOnePointFiveMegabytes() {
        ScreenshotImage source = new ScreenshotImage() {
            @Override
            public int width() {
                return 1920;
            }

            @Override
            public int height() {
                return 1080;
            }

            @Override
            public ScreenshotImage resizeTo(int width, int height) {
                return ScreenshotTestImages.raw(width, height, new byte[ScreenshotCodec.MAX_PNG_BYTES + 1]);
            }

            @Override
            public byte[] encodePng() {
                throw new AssertionError("the source image must not be encoded when resizing is needed");
            }

            @Override
            public void close() {}
        };

        ClientException exception = assertThrows(
                ClientException.class,
                () -> ScreenshotCodec.encode(
                        source,
                        new FrameInfo(1920, 1080, "minecraft:overworld", 0L, 0.0F, 0.0F),
                        "2026-11-06T13:45:00Z",
                        true));

        assertEquals(413, exception.httpStatus());
        assertEquals("image_too_large", exception.code());
    }

    @Test
    void rejectsCorruptPngDimensions() {
        ScreenshotTestImages.Image source = ScreenshotTestImages.raw(960, 540, new byte[24]);

        ClientException exception = assertThrows(
                ClientException.class,
                () -> ScreenshotCodec.encode(
                        source,
                        new FrameInfo(960, 540, "minecraft:overworld", 0L, 0.0F, 0.0F),
                        "2026-11-06T13:45:00Z",
                        true));

        assertEquals(503, exception.httpStatus());
        assertEquals("screenshot_failed", exception.code());
        List<int[]> requests = source.resizeRequests();
        assertTrue(requests.isEmpty());
        assertNotEquals(0, source.encodeCalls());
        assertFalse(source.closed(), "the codec must not close the caller-owned source image");
    }

    @Test
    void respectsRequestedMaxWidthAndCapsAt1280() throws Exception {
        ScreenshotTestImages.Image source = ScreenshotTestImages.solid(1920, 1080);
        FrameInfo info = new FrameInfo(1920, 1080, "minecraft:overworld", 6000L, 0.0F, 0.0F);

        ScreenshotResult small = ScreenshotCodec.encode(source, info, "2026-12-02T00:00:00Z", true, 640);
        assertEquals(640, small.width());
        assertEquals(360, small.height());

        ScreenshotResult capped = ScreenshotCodec.encode(source, info, "2026-12-02T00:00:00Z", true, 2560);
        assertEquals(1280, capped.width());
        assertEquals(720, capped.height());
    }
}
