package dev.silian.client;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Pure encoder for the raw perception cube. Consumes the same immutable
 * {@link NavWorldSnapshot} as navigation/scene and produces the compressed
 * binary payload documented in the README.
 *
 * <p>The wire format is:
 * {@code "MCPS1"}, big-endian int version (1), minX/minY/minZ, sizeX/sizeY/sizeZ,
 * big-endian int paletteCount, palette entries as {@link DataOutputStream#writeUTF}
 * strings, then one record per cell in y,z,x order: unsigned byte
 * {@link NavBlockKind#ordinal()} and unsigned short palette index (0 means a
 * null block id). The whole binary is zlib-deflated; callers Base64-encode it.
 */
final class PerceptionSnapshotCodec {
    static final String MAGIC = "MCPS1";
    static final int VERSION = 1;
    static final int MAX_COMPRESSED_BYTES = 800 * 1024;

    private static final List<String> KINDS = Arrays.stream(NavBlockKind.values())
            .map(kind -> kind.name().toLowerCase(Locale.ROOT))
            .toList();

    private PerceptionSnapshotCodec() {}

    static List<String> kinds() {
        return KINDS;
    }

    static Encoded encode(NavWorldSnapshot world) throws SnapshotTooLargeException {
        return encode(world, MAX_COMPRESSED_BYTES);
    }

    static Encoded encode(NavWorldSnapshot world, int maxCompressedBytes) throws SnapshotTooLargeException {
        if (world == null) {
            throw new IllegalArgumentException("world must not be null");
        }
        if (maxCompressedBytes <= 0) {
            throw new IllegalArgumentException("maxCompressedBytes must be positive");
        }
        Map<String, Integer> paletteIndexes = new LinkedHashMap<>();
        int maxX = world.maxX();
        int maxY = world.maxY();
        int maxZ = world.maxZ();
        for (int y = world.minY(); y <= maxY; y++) {
            for (int z = world.minZ(); z <= maxZ; z++) {
                for (int x = world.minX(); x <= maxX; x++) {
                    String id = world.idAt(x, y, z);
                    if (id != null) {
                        paletteIndexes.putIfAbsent(id, paletteIndexes.size() + 1);
                    }
                }
            }
        }
        if (paletteIndexes.size() > 0xFFFF) {
            throw new IllegalArgumentException("palette does not fit in an unsigned short index");
        }

        byte[] binary = binary(world, paletteIndexes);
        byte[] compressed = deflate(binary);
        if (compressed.length > maxCompressedBytes) {
            throw new SnapshotTooLargeException(compressed.length, maxCompressedBytes);
        }
        return new Encoded(compressed, List.copyOf(paletteIndexes.keySet()));
    }

    private static byte[] binary(NavWorldSnapshot world, Map<String, Integer> paletteIndexes) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(world.volume() * 3 + 64);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeBytes(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(world.minX());
            out.writeInt(world.minY());
            out.writeInt(world.minZ());
            out.writeInt(world.sizeX());
            out.writeInt(world.sizeY());
            out.writeInt(world.sizeZ());
            out.writeInt(paletteIndexes.size());
            for (String id : paletteIndexes.keySet()) {
                out.writeUTF(id);
            }
            for (int y = world.minY(); y <= world.maxY(); y++) {
                for (int z = world.minZ(); z <= world.maxZ(); z++) {
                    for (int x = world.minX(); x <= world.maxX(); x++) {
                        String id = world.idAt(x, y, z);
                        int paletteIndex = id == null ? 0 : paletteIndexes.get(id);
                        out.writeByte(world.kindAt(x, y, z).ordinal());
                        out.writeShort(paletteIndex);
                    }
                }
            }
            out.flush();
        } catch (IOException exception) {
            // ByteArrayOutputStream does not throw in practice.
            throw new IllegalStateException("failed to encode perception snapshot", exception);
        }
        return bytes.toByteArray();
    }

    private static byte[] deflate(byte[] binary) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.max(1024, binary.length / 4));
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        try (DeflaterOutputStream out = new DeflaterOutputStream(bytes, deflater)) {
            out.write(binary);
        } catch (IOException exception) {
            throw new IllegalStateException("failed to compress perception snapshot", exception);
        } finally {
            deflater.end();
        }
        return bytes.toByteArray();
    }

    record Encoded(byte[] compressed, List<String> palette) {
        Encoded {
            compressed = compressed == null ? new byte[0] : compressed.clone();
            palette = palette == null ? List.of() : List.copyOf(palette);
        }

        @Override
        public byte[] compressed() {
            return compressed.clone();
        }
    }

    /** The payload exceeded the configured bound; the caller maps it to HTTP 500. */
    static final class SnapshotTooLargeException extends Exception {
        private final int bytes;
        private final int limit;

        SnapshotTooLargeException(int bytes, int limit) {
            super("compressed perception snapshot is " + bytes + " bytes, limit is " + limit);
            this.bytes = bytes;
            this.limit = limit;
        }

        int bytes() {
            return bytes;
        }

        int limit() {
            return limit;
        }
    }
}
