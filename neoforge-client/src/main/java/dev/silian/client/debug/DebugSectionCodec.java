package dev.silian.client.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/**
 * Binary/JSON encoding of one sparse section.
 *
 * <p>{@code world/sections.bin} stores, per section, exactly 4096 unsigned
 * 16-bit little-endian palette indices followed by a 512-byte observed mask
 * (bit {@code i} of the mask = cell {@code i} was observed). A clear bit means
 * unknown and must never be decoded as air; the index bytes at that position
 * are meaningless. Palette entries are written to
 * {@code world/sections.index.json} as {@code {id, properties}} objects so the
 * full block state (not {@code NavBlockKind}) is recoverable.
 */
public final class DebugSectionCodec {
    public static final int INDEX_BYTES = DebugSectionStore.VOLUME * 2;
    public static final int MASK_BYTES = DebugSectionStore.MASK_LONGS * 8;
    public static final int SECTION_BYTES = INDEX_BYTES + MASK_BYTES;
    public static final String INDEX_BYTE_ORDER = "little";
    public static final String INDEX_ORDER = "y,z,x";

    private DebugSectionCodec() {}

    public static byte[] encode(DebugSectionStore.SectionSnapshot snapshot) {
        int[] indices = snapshot.indices();
        long[] mask = snapshot.observedMask();
        ByteBuffer buffer = ByteBuffer.allocate(SECTION_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (int index = 0; index < DebugSectionStore.VOLUME; index++) {
            int value = indices[index];
            if (value < 0 || value > 0xFFFF) {
                throw new IllegalArgumentException("palette index exceeds the u16 format");
            }
            buffer.putShort((short) value);
        }
        for (int word = 0; word < DebugSectionStore.MASK_LONGS; word++) {
            buffer.putLong(mask[word]);
        }
        return buffer.array();
    }

    /** Palette of a section as the JSON table stored in the index entry. */
    public static JsonArray paletteJson(List<DebugBlockState> palette) {
        JsonArray array = new JsonArray();
        for (DebugBlockState state : palette) {
            array.add(state.toJson());
        }
        return array;
    }

    /** Inverse of {@link #encode}; exposed for tests and future tooling. */
    public static DecodedSection decode(byte[] payload) {
        if (payload == null || payload.length != SECTION_BYTES) {
            throw new IllegalArgumentException("section payload must be exactly " + SECTION_BYTES + " bytes");
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        int[] indices = new int[DebugSectionStore.VOLUME];
        for (int index = 0; index < DebugSectionStore.VOLUME; index++) {
            indices[index] = Short.toUnsignedInt(buffer.getShort());
        }
        long[] mask = new long[DebugSectionStore.MASK_LONGS];
        for (int word = 0; word < DebugSectionStore.MASK_LONGS; word++) {
            mask[word] = buffer.getLong();
        }
        return new DecodedSection(indices, mask);
    }

    public record DecodedSection(int[] indices, long[] observedMask) {
        public DecodedSection {
            indices = indices.clone();
            observedMask = observedMask.clone();
        }

        @Override
        public int[] indices() {
            return indices.clone();
        }

        @Override
        public long[] observedMask() {
            return observedMask.clone();
        }

        public boolean observed(int index) {
            return (observedMask[index >>> 6] & (1L << (index & 63))) != 0L;
        }
    }

    /** Documented layout embedded in {@code sections.index.json}. */
    public static JsonObject formatJson() {
        JsonObject json = new JsonObject();
        json.addProperty("format", "silian-debug-sections-v1");
        json.addProperty("section_size", DebugSectionStore.SECTION_SIZE);
        json.addProperty("volume", DebugSectionStore.VOLUME);
        json.addProperty("index", "u16");
        json.addProperty("byte_order", INDEX_BYTE_ORDER);
        json.addProperty("order", INDEX_ORDER);
        json.addProperty("mask_bytes", MASK_BYTES);
        json.addProperty("unknown_means", "unknown, never air");
        return json;
    }
}
