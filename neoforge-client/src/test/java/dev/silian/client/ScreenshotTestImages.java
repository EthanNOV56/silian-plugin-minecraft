package dev.silian.client;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/** Test-only image factory; keeps the production codec free of AWT and files. */
final class ScreenshotTestImages {
    private ScreenshotTestImages() {}

    static Image solid(int width, int height) {
        return new Image(width, height, encode(width, height));
    }

    static Image raw(int width, int height, byte[] png) {
        return new Image(width, height, png);
    }

    static byte[] encode(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(0x3366aa));
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(new Color(0xaa6633));
            graphics.fillRect(0, 0, Math.max(1, width / 2), Math.max(1, height / 2));
        } finally {
            graphics.dispose();
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "PNG", output)) {
                throw new IllegalStateException("PNG writer is unavailable");
            }
            return output.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    static int pngWidth(byte[] png) {
        return readInt(png, 16);
    }

    static int pngHeight(byte[] png) {
        return readInt(png, 20);
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 24)
                | ((data[offset + 1] & 0xff) << 16)
                | ((data[offset + 2] & 0xff) << 8)
                | (data[offset + 3] & 0xff);
    }

    static final class Image implements ScreenshotImage {
        private final int width;
        private final int height;
        private final byte[] png;
        private final List<int[]> resizeRequests = new ArrayList<>();
        private int encodeCalls;
        private boolean closed;

        private Image(int width, int height, byte[] png) {
            this.width = width;
            this.height = height;
            this.png = png;
        }

        @Override
        public int width() {
            return width;
        }

        @Override
        public int height() {
            return height;
        }

        @Override
        public ScreenshotImage resizeTo(int targetWidth, int targetHeight) {
            resizeRequests.add(new int[] {targetWidth, targetHeight});
            return solid(targetWidth, targetHeight);
        }

        @Override
        public byte[] encodePng() {
            encodeCalls++;
            return png;
        }

        @Override
        public void close() {
            closed = true;
        }

        byte[] pngBytes() {
            return png;
        }

        List<int[]> resizeRequests() {
            return resizeRequests;
        }

        int encodeCalls() {
            return encodeCalls;
        }

        boolean closed() {
            return closed;
        }
    }
}
