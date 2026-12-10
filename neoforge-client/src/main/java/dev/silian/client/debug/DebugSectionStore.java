package dev.silian.client.debug;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Sparse per-section block-state store, owned by the client tick thread.
 *
 * <p>Each tracked section is a 16x16x16 cell grid. Cells are indexed
 * {@code y,z,x} ({@code index = (y << 8) | (z << 4) | x}) and carry a palette
 * index plus one observed bit. An unobserved cell is <em>unknown</em>, not air:
 * {@link #loadSection} and {@link #diffSection} accept {@code null} elements and
 * leave the corresponding observed bit clear. A later observation of such a
 * cell produces a delta whose {@code oldState} is {@code null} (unknown), never
 * {@code minecraft:air}.
 *
 * <p>Sections are never deleted on unload. {@link #markStale} keeps the last
 * observed palette/mask and only flips the stale flag and the last tick, so the
 * recording still explains what was known when a section disappeared.
 */
public final class DebugSectionStore {
    public static final int SECTION_SIZE = 16;
    public static final int VOLUME = SECTION_SIZE * SECTION_SIZE * SECTION_SIZE;
    public static final int MASK_LONGS = VOLUME / 64;

    /** Identity of one 16^3 section in one dimension. */
    public record SectionKey(String dimension, int x, int y, int z) {
        public SectionKey {
            if (dimension == null || dimension.isBlank()) {
                throw new IllegalArgumentException("section dimension is required");
            }
        }

        public String describe() {
            return dimension + "@" + x + "," + y + "," + z;
        }
    }

    /** Immutable full-section payload written to {@code world/sections.bin}. */
    public record SectionSnapshot(
            SectionKey key,
            List<DebugBlockState> palette,
            int[] indices,
            long[] observedMask,
            int observedCount,
            long firstTick,
            long lastTick,
            boolean stale) {
        public SectionSnapshot {
            Objects.requireNonNull(key, "key");
            palette = List.copyOf(palette);
            indices = indices.clone();
            observedMask = observedMask.clone();
            if (indices.length != VOLUME || observedMask.length != MASK_LONGS) {
                throw new IllegalArgumentException("section payload has an invalid size");
            }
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

    /**
     * Immutable index metadata for one tracked section. Deliberately carries no
     * 4096-cell payload, so a content change can refresh the offline index
     * without copying the arrays again.
     */
    public record SectionMeta(
            SectionKey key,
            List<DebugBlockState> palette,
            int observedCount,
            long firstTick,
            long lastTick,
            boolean stale) {
        public SectionMeta {
            Objects.requireNonNull(key, "key");
            palette = List.copyOf(palette);
        }
    }

    /** One observed block-state change inside a section. */
    public record SectionDelta(
            SectionKey key,
            int x,
            int y,
            int z,
            DebugBlockState oldState,
            DebugBlockState newState) {
        public SectionDelta {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(newState, "newState");
        }
    }

    private static final class Section {
        private final ArrayList<DebugBlockState> palette = new ArrayList<>();
        private final Map<DebugBlockState, Integer> paletteIndex = new HashMap<>();
        private final int[] indices = new int[VOLUME];
        private final long[] mask = new long[MASK_LONGS];
        private int observedCount;
        private long firstTick;
        private long lastTick;
        private boolean stale;

        private int indexOf(DebugBlockState state) {
            Integer existing = paletteIndex.get(state);
            if (existing != null) {
                return existing;
            }
            int added = palette.size();
            palette.add(state);
            paletteIndex.put(state, added);
            return added;
        }

        private boolean observed(int index) {
            return (mask[index >>> 6] & (1L << (index & 63))) != 0L;
        }

        private void observe(int index, int paletteSlot) {
            indices[index] = paletteSlot;
            if (!observed(index)) {
                mask[index >>> 6] |= 1L << (index & 63);
                observedCount++;
            }
        }

        private SectionSnapshot snapshot(SectionKey key) {
            return new SectionSnapshot(
                    key, palette, indices, mask, observedCount, firstTick, lastTick, stale);
        }

        private SectionMeta meta(SectionKey key) {
            return new SectionMeta(key, palette, observedCount, firstTick, lastTick, stale);
        }
    }

    private final Map<SectionKey, Section> sections = new LinkedHashMap<>();

    /**
     * Records (or re-records) a full section observation. The returned snapshot
     * is the payload to append to {@code sections.bin}; a reload keeps the
     * original first tick and refreshes every cell/palette.
     */
    public SectionSnapshot loadSection(SectionKey key, DebugBlockState[] states, long tick) {
        Objects.requireNonNull(key, "key");
        requireVolume(states);
        Section section = sections.get(key);
        long firstTick = tick;
        if (section == null) {
            section = new Section();
            sections.put(key, section);
        } else {
            firstTick = section.firstTick;
            section.palette.clear();
            section.paletteIndex.clear();
            section.observedCount = 0;
            java.util.Arrays.fill(section.indices, 0);
            java.util.Arrays.fill(section.mask, 0L);
        }
        section.firstTick = firstTick;
        section.lastTick = tick;
        section.stale = false;
        boolean anyObserved = false;
        for (int index = 0; index < VOLUME; index++) {
            DebugBlockState state = states[index];
            if (state == null) {
                // Unknown, explicitly not air. The observed bit stays clear.
                continue;
            }
            anyObserved = true;
            section.observe(index, section.indexOf(state));
        }
        if (!anyObserved) {
            section.firstTick = tick;
        }
        return section.snapshot(key);
    }

    /**
     * Compares one full section against the tracked copy and returns every
     * observed change in index order. The first observation of a previously
     * unknown cell is reported with a null old state.
     */
    public List<SectionDelta> diffSection(SectionKey key, DebugBlockState[] states, long tick) {
        Objects.requireNonNull(key, "key");
        requireVolume(states);
        Section section = sections.get(key);
        if (section == null) {
            throw new IllegalStateException("section is not tracked: " + key.describe());
        }
        section.lastTick = tick;
        section.stale = false;
        List<SectionDelta> deltas = new ArrayList<>();
        for (int index = 0; index < VOLUME; index++) {
            DebugBlockState next = states[index];
            if (next == null) {
                // Unreadable in this sample; keep the previous observation.
                continue;
            }
            if (!section.observed(index)) {
                int slot = section.indexOf(next);
                section.observe(index, slot);
                deltas.add(delta(key, index, null, next));
                continue;
            }
            DebugBlockState previous = section.palette.get(section.indices[index]);
            // Live states are canonical instances, so unchanged cells normally
            // stop at the reference check; only a real change runs equals().
            if (previous != next && !previous.equals(next)) {
                section.observe(index, section.indexOf(next));
                deltas.add(delta(key, index, previous, next));
            }
        }
        return deltas;
    }

    /** Marks a tracked section stale without deleting its last payload. */
    public SectionSnapshot markStale(SectionKey key, long tick) {
        Section section = sections.get(key);
        if (section == null) {
            return null;
        }
        section.stale = true;
        section.lastTick = tick;
        return section.snapshot(key);
    }

    public boolean isTracked(SectionKey key) {
        return sections.containsKey(key);
    }

    public boolean isStale(SectionKey key) {
        Section section = sections.get(key);
        return section != null && section.stale;
    }

    public SectionSnapshot snapshot(SectionKey key) {
        Section section = sections.get(key);
        return section == null ? null : section.snapshot(key);
    }

    /** Index metadata only; no payload arrays are copied. */
    public SectionMeta meta(SectionKey key) {
        Section section = sections.get(key);
        return section == null ? null : section.meta(key);
    }

    public Set<SectionKey> trackedKeys() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(sections.keySet()));
    }

    public int trackedCount() {
        return sections.size();
    }

    /** Horizontal/vertical block-to-section helper shared with the sampler. */
    public static int sectionOf(int blockCoordinate) {
        return Math.floorDiv(blockCoordinate, SECTION_SIZE);
    }

    /** Index order is {@code y,z,x} inside a 16^3 section. */
    public static int indexOf(int localX, int localY, int localZ) {
        return (localY << 8) | (localZ << 4) | localX;
    }

    private static SectionDelta delta(
            SectionKey key, int index, DebugBlockState oldState, DebugBlockState newState) {
        int x = key.x() * SECTION_SIZE + (index & 15);
        int y = key.y() * SECTION_SIZE + (index >>> 8);
        int z = key.z() * SECTION_SIZE + ((index >>> 4) & 15);
        return new SectionDelta(key, x, y, z, oldState, newState);
    }

    private static void requireVolume(DebugBlockState[] states) {
        if (states == null || states.length != VOLUME) {
            throw new IllegalArgumentException("a section observation must contain exactly 4096 cells");
        }
    }
}
