package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.silian.client.JsonSupport;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

final class DebugBlockEntityNbtTest {

    @Test
    void hashIsCanonicalAcrossMapInsertionOrder() {
        CompoundTag first = new CompoundTag();
        first.putString("id", "minecraft:chest");
        first.putInt("x", 10);
        first.putInt("y", 64);
        first.putInt("z", -3);
        CompoundTag second = new CompoundTag();
        second.putInt("z", -3);
        second.putInt("y", 64);
        second.putInt("x", 10);
        second.putString("id", "minecraft:chest");

        DebugBlockEntity left = DebugBlockEntityNbt.of("minecraft:chest", 10, 64, -3, first);
        DebugBlockEntity right = DebugBlockEntityNbt.of("minecraft:chest", 10, 64, -3, second);
        assertEquals(left.dataHash(), right.dataHash());
        assertEquals(64, left.dataHash().length());
    }

    @Test
    void selectedFieldsAreScalarAllowlistedOnly() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", "minecraft:chest");
        tag.putInt("x", 10);
        tag.putInt("y", 64);
        tag.putInt("z", -3);
        tag.putString("CustomName", "TOP-SECRET-NAME");
        tag.putByte("is_waxed", (byte) 1);
        tag.putString("secret_blob", "TOP-SECRET-CONTENT");

        DebugBlockEntity entity = DebugBlockEntityNbt.of("minecraft:chest", 10, 64, -3, tag);
        assertEquals("minecraft:chest", entity.fields().get("id"));
        assertEquals("10", entity.fields().get("x"));
        assertEquals("1", entity.fields().get("is_waxed"));
        assertFalse(entity.fields().containsKey("CustomName"));
        assertFalse(entity.fields().containsKey("secret_blob"));

        String json = JsonSupport.toJson(entity.toJson());
        assertFalse(json.contains("TOP-SECRET-NAME"));
        assertFalse(json.contains("TOP-SECRET-CONTENT"));
    }

    @Test
    void anyTagContentChangeAltersTheHash() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", "minecraft:chest");
        tag.putString("CustomName", "one");
        String first = DebugBlockEntityNbt.of("minecraft:chest", 0, 0, 0, tag).dataHash();

        CompoundTag changed = tag.copy();
        changed.putString("CustomName", "two");
        String second = DebugBlockEntityNbt.of("minecraft:chest", 0, 0, 0, changed).dataHash();
        assertNotEquals(first, second);
    }

    @Test
    void emptyTagReportsUnavailableInsteadOfTheEmptyJsonHash() {
        DebugBlockEntity nullTag = DebugBlockEntityNbt.of("minecraft:furnace", 1, 2, 3, null);
        DebugBlockEntity emptyTag =
                DebugBlockEntityNbt.of("minecraft:banner", 1, 2, 3, new CompoundTag());
        for (DebugBlockEntity entity : new DebugBlockEntity[] {nullTag, emptyTag}) {
            assertNull(entity.dataHash());
            assertFalse(entity.dataAvailable());
            assertTrue(entity.fields().isEmpty());
            JsonObject json = entity.toJson();
            assertTrue(json.get("data_hash").isJsonNull());
            assertFalse(json.get("data_available").getAsBoolean());
        }
        assertEquals("minecraft:furnace", nullTag.type());
        assertEquals(1, nullTag.x());
        assertEquals(2, nullTag.y());
        assertEquals(3, nullTag.z());
    }

    @Test
    void nonEmptyTagStillProducesAPayloadFreeHash() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", "minecraft:chest");
        DebugBlockEntity entity = DebugBlockEntityNbt.of("minecraft:chest", 0, 0, 0, tag);
        assertEquals(64, entity.dataHash().length());
        assertTrue(entity.dataAvailable());
    }

    @Test
    void blankHashIsNormalizedToUnavailable() {
        DebugBlockEntity entity =
                new DebugBlockEntity(0, 0, 0, "minecraft:chest", "   ", java.util.Map.of());
        assertNull(entity.dataHash());
        assertFalse(entity.dataAvailable());
        assertTrue(entity.toJson().get("data_hash").isJsonNull());
    }

    @Test
    void hashNeverContainsRawPayloadText() {
        CompoundTag tag = new CompoundTag();
        tag.putString("PlainPayload", "raw-secret-value");
        DebugBlockEntity entity = DebugBlockEntityNbt.of("minecraft:sign", 0, 0, 0, tag);
        assertFalse(entity.dataHash().contains("raw-secret-value"));
        assertTrue(entity.dataHash().matches("[0-9a-f]{64}"));
    }
}
