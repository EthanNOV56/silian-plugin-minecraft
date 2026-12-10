package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

final class DebugSectionCodecTest {
    private static final DebugSectionStore.SectionKey KEY =
            new DebugSectionStore.SectionKey("minecraft:overworld", 1, 2, 3);

    private static DebugSectionStore.SectionSnapshot snapshot() {
        DebugBlockState[] states = new DebugBlockState[DebugSectionStore.VOLUME];
        java.util.Arrays.fill(states, DebugBlockState.AIR);
        states[DebugSectionStore.indexOf(15, 15, 15)] =
                new DebugBlockState("minecraft:oak_door", java.util.Map.of("half", "upper"));
        DebugSectionStore store = new DebugSectionStore();
        return store.loadSection(KEY, states, 4L);
    }

    @Test
    void payloadHasFixedIndexAndMaskLayout() {
        byte[] payload = DebugSectionCodec.encode(snapshot());
        assertEquals(DebugSectionCodec.SECTION_BYTES, payload.length);
        assertEquals(DebugSectionStore.VOLUME * 2 + 512, payload.length);
        // No mask byte at the start of the payload; indices are u16 little-endian.
        ByteBuffer buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0, buffer.getShort(0));
        assertEquals(1, buffer.getShort(DebugSectionStore.VOLUME * 2 - 2));
    }

    @Test
    void maskBitsAndIndicesRoundTrip() {
        byte[] payload = DebugSectionCodec.encode(snapshot());
        DebugSectionCodec.DecodedSection decoded = DebugSectionCodec.decode(payload);
        assertEquals(4096, decoded.observedMask().length * 64);
        assertTrue(decoded.observed(0));
        assertTrue(decoded.observed(DebugSectionStore.indexOf(15, 15, 15)));
        assertEquals(1, decoded.indices()[DebugSectionStore.indexOf(15, 15, 15)]);
        assertEquals(0, decoded.indices()[0]);
    }

    @Test
    void unknownCellKeepsMaskClear() {
        DebugBlockState[] states = new DebugBlockState[DebugSectionStore.VOLUME];
        int cell = DebugSectionStore.indexOf(2, 3, 4);
        states[cell] = DebugBlockState.of("minecraft:water");
        DebugSectionStore store = new DebugSectionStore();
        DebugSectionStore.SectionSnapshot snapshot = store.loadSection(KEY, states, 1L);
        DebugSectionCodec.DecodedSection decoded = DebugSectionCodec.decode(DebugSectionCodec.encode(snapshot));
        assertTrue(decoded.observed(cell));
        assertFalse(decoded.observed(cell + 1));
        assertEquals(1, snapshot.observedCount());
    }

    @Test
    void paletteJsonIsAFullStateDictionary() {
        var palette = DebugSectionCodec.paletteJson(snapshot().palette());
        assertEquals(2, palette.size());
        assertEquals("minecraft:air", palette.get(0).getAsJsonObject().get("id").getAsString());
        assertEquals(
                "upper",
                palette.get(1).getAsJsonObject().getAsJsonObject("properties").get("half").getAsString());
    }

    @Test
    void formatJsonDocumentsUnknownSemantics() {
        var format = DebugSectionCodec.formatJson();
        assertEquals("silian-debug-sections-v1", format.get("format").getAsString());
        assertEquals(4096, format.get("volume").getAsInt());
        assertEquals("unknown, never air", format.get("unknown_means").getAsString());
        assertEquals("y,z,x", format.get("order").getAsString());
    }

    @Test
    void decodeRejectsWrongSize() {
        assertThrows(IllegalArgumentException.class, () -> DebugSectionCodec.decode(new byte[3]));
    }

    @Test
    void defensiveArrays() {
        DebugSectionStore.SectionSnapshot snapshot = snapshot();
        int[] expected = snapshot.indices();
        int[] indices = snapshot.indices();
        indices[0] = 77;
        assertArrayEquals(expected, snapshot.indices());
    }
}
