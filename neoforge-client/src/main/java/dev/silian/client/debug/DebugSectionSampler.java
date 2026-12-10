package dev.silian.client.debug;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Client-thread sparse section sampler.
 *
 * <p>A sampling pass enumerates the loaded sections around the player
 * (horizontal section radius plus vertical section radius, both bounded by the
 * dimension build limits and by {@code maxSections}). The pass is split into
 * bounded per-tick slices: {@code maxSectionsPerSample} is spread across
 * {@code sample_interval_ticks} ticks and additionally capped by
 * {@code section_bytes_per_tick}. A large session therefore cannot make one
 * client tick read hundreds of sections.
 *
 * <p>Every tracked section is probed with a raw {@link DebugWorld#readSection}
 * read and compared against the previous observation by object reference first.
 * An unchanged section is a complete no-op: no palette lookup, no delta list,
 * no index metadata and no bin write. Only a changed section runs the store
 * diff, and only a non-empty diff refreshes the section index entry.
 *
 * <p>A section that becomes loaded gets a full snapshot ({@code section_load});
 * a tracked section that disappears is marked stale, not deleted
 * ({@code section_unload}). A dimension change marks every old-dimension
 * section stale, emits a {@code dimension} event and starts the new dimension
 * from a clean tracking set. Unknown cells stay unknown (never air) because the
 * probe array carries {@code null} through to the store.
 */
public final class DebugSectionSampler {
    /** Receives sampler output; the recorder implements it with its writer. */
    public interface Sink {
        void dimension(String dimension, long tick);

        void loaded(DebugSectionStore.SectionSnapshot snapshot, long tick);

        void delta(DebugSectionStore.SectionDelta delta, long tick);

        /** Section content changed; refresh index metadata without new bin bytes. */
        void changed(DebugSectionStore.SectionMeta meta, long tick);

        void unloaded(DebugSectionStore.SectionKey key, long tick);

        void blockEntity(DebugBlockEntity entity, long tick, String trigger);
    }

    /** Work done by one {@link #sample} or {@link #tick} call. */
    public record SampleStats(
            int sectionsProbed, int sectionsLoaded, int sectionsChanged, int deltas, long probedBytes) {
        public static final SampleStats EMPTY = new SampleStats(0, 0, 0, 0, 0L);

        SampleStats plus(SampleStats other) {
            if (other == null || other == EMPTY) {
                return this;
            }
            return new SampleStats(
                    sectionsProbed + other.sectionsProbed,
                    sectionsLoaded + other.sectionsLoaded,
                    sectionsChanged + other.sectionsChanged,
                    deltas + other.deltas,
                    probedBytes + other.probedBytes);
        }
    }

    private static final Comparator<Candidate> BY_DISTANCE = Comparator
            .comparingLong(Candidate::distanceSquared)
            .thenComparingInt(candidate -> candidate.key().x())
            .thenComparingInt(candidate -> candidate.key().y())
            .thenComparingInt(candidate -> candidate.key().z());
    private static final Comparator<Candidate> BY_PRIORITY = Comparator
            .comparingInt((Candidate candidate) -> candidate.priority())
            .thenComparingLong(candidate -> candidate.lastSampledTick())
            .thenComparingLong(Candidate::distanceSquared)
            .thenComparingInt(candidate -> candidate.key().x())
            .thenComparingInt(candidate -> candidate.key().y())
            .thenComparingInt(candidate -> candidate.key().z());

    private final DebugSectionStore store = new DebugSectionStore();
    private final Map<DebugSectionStore.SectionKey, Long> lastSampledTick = new HashMap<>();
    /**
     * Last raw observation per tracked section. Live states are canonical, so
     * the comparison is mostly a reference compare; no strings, maps or copies
     * are built for unchanged cells.
     */
    private final Map<DebugSectionStore.SectionKey, DebugBlockState[]> lastObserved = new HashMap<>();
    private final DebugBlockState[] probe = new DebugBlockState[DebugSectionStore.VOLUME];
    private final int horizontalRadius;
    private final int verticalRadius;
    private final int maxSections;
    private final int maxSectionsPerSample;
    private final int sampleIntervalTicks;
    private final long sectionBytesPerTick;
    private String dimension;

    /** Remaining keys of the current pass, or null when no pass is active. */
    private List<DebugSectionStore.SectionKey> pass;
    private int passIndex;
    private long nextPassTick;

    /** Pre-budget constructor retained for direct sampler users and tests. */
    public DebugSectionSampler(
            int horizontalRadius, int verticalRadius, int maxSections, int maxSectionsPerSample) {
        this(horizontalRadius, verticalRadius, maxSections, maxSectionsPerSample, 1, Long.MAX_VALUE);
    }

    public DebugSectionSampler(
            int horizontalRadius,
            int verticalRadius,
            int maxSections,
            int maxSectionsPerSample,
            int sampleIntervalTicks,
            long sectionBytesPerTick) {
        this.horizontalRadius = Math.max(0, horizontalRadius);
        this.verticalRadius = Math.max(0, verticalRadius);
        this.maxSections = Math.max(1, maxSections);
        this.maxSectionsPerSample = Math.max(1, maxSectionsPerSample);
        this.sampleIntervalTicks = Math.max(1, sampleIntervalTicks);
        this.sectionBytesPerTick = Math.max(1L, sectionBytesPerTick);
    }

    /**
     * Runs one bounded pass slice immediately. This is the pre-existing entry
     * point: it processes up to {@code maxSectionsPerSample} candidates and is
     * kept for direct callers/tests. The recorder uses {@link #tick}.
     */
    public SampleStats sample(
            long tick, DebugWorld world, int playerBlockX, int playerBlockY, int playerBlockZ, Sink sink) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(sink, "sink");
        if (!ensureDimension(world, tick, sink)) {
            return SampleStats.EMPTY;
        }
        staleTracked(tick, world, sink);
        List<Candidate> candidates = candidates(playerBlockX, playerBlockY, playerBlockZ, world);
        candidates.sort(BY_DISTANCE);
        if (candidates.size() > maxSections) {
            candidates = new ArrayList<>(candidates.subList(0, maxSections));
        }
        candidates.sort(BY_PRIORITY);
        pruneLastObserved(candidates);
        int batch = Math.min(perPassSectionLimit(), candidates.size());
        SampleStats stats = SampleStats.EMPTY;
        for (int index = 0; index < batch; index++) {
            stats = stats.plus(process(candidates.get(index).key(), tick, world, sink));
        }
        return stats;
    }

    /**
     * Client-tick entry point. A missing pass starts every
     * {@code sample_interval_ticks}; each tick consumes at most
     * {@link #perTickSectionLimit()} sections from it (spread cap and byte
     * budget), so pass completion never blocks on an unbounded batch.
     */
    public SampleStats tick(
            long tick, DebugWorld world, int playerBlockX, int playerBlockY, int playerBlockZ, Sink sink) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(sink, "sink");
        if (!ensureDimension(world, tick, sink)) {
            return SampleStats.EMPTY;
        }
        if (pass == null) {
            if (tick < nextPassTick) {
                return SampleStats.EMPTY;
            }
            startPass(tick, world, playerBlockX, playerBlockY, playerBlockZ, sink);
            if (pass == null) {
                return SampleStats.EMPTY;
            }
        }
        int limit = perTickSectionLimit();
        SampleStats stats = SampleStats.EMPTY;
        int processed = 0;
        while (passIndex < pass.size() && processed < limit) {
            stats = stats.plus(process(pass.get(passIndex++), tick, world, sink));
            processed++;
        }
        if (passIndex >= pass.size()) {
            pass = null;
            passIndex = 0;
        }
        return stats;
    }

    /** Current tracked dimension, for the status/manifest seam. */
    public String dimension() {
        return dimension;
    }

    public DebugSectionStore store() {
        return store;
    }

    /** Maximum sections {@link #tick} may read in one client tick. */
    public int perTickSectionLimit() {
        int spread = (maxSectionsPerSample + sampleIntervalTicks - 1) / sampleIntervalTicks;
        return Math.max(1, Math.min(spread, byteBudgetSections()));
    }

    private int perPassSectionLimit() {
        return Math.max(1, Math.min(maxSectionsPerSample, byteBudgetSections()));
    }

    private int byteBudgetSections() {
        long sections = sectionBytesPerTick / DebugSectionCodec.SECTION_BYTES;
        return (int) Math.max(1L, Math.min(Integer.MAX_VALUE, sections));
    }

    private void startPass(
            long tick, DebugWorld world, int playerBlockX, int playerBlockY, int playerBlockZ, Sink sink) {
        staleTracked(tick, world, sink);
        List<Candidate> candidates = candidates(playerBlockX, playerBlockY, playerBlockZ, world);
        candidates.sort(BY_DISTANCE);
        if (candidates.size() > maxSections) {
            candidates = new ArrayList<>(candidates.subList(0, maxSections));
        }
        candidates.sort(BY_PRIORITY);
        int limit = Math.min(perPassSectionLimit(), candidates.size());
        nextPassTick = tick + sampleIntervalTicks;
        if (limit <= 0) {
            pass = null;
            return;
        }
        List<DebugSectionStore.SectionKey> keys = new ArrayList<>(limit);
        for (int index = 0; index < limit; index++) {
            keys.add(candidates.get(index).key());
        }
        pass = keys;
        passIndex = 0;
        pruneLastObserved(candidates);
    }

    private SampleStats process(
            DebugSectionStore.SectionKey key, long tick, DebugWorld world, Sink sink) {
        lastSampledTick.put(key, tick);
        if (!world.readSection(key.x(), key.y(), key.z(), probe)) {
            if (store.isTracked(key)) {
                markStale(key, tick, sink);
            }
            return SampleStats.EMPTY;
        }
        long bytes = DebugSectionCodec.SECTION_BYTES;
        if (!store.isTracked(key) || store.isStale(key)) {
            DebugSectionStore.SectionSnapshot snapshot = store.loadSection(key, probe, tick);
            remember(key, probe);
            sink.loaded(snapshot, tick);
            for (DebugBlockEntity entity : world.blockEntities(key.x(), key.y(), key.z())) {
                sink.blockEntity(entity, tick, "section_load");
            }
            return new SampleStats(1, 1, 0, 0, bytes);
        }
        DebugBlockState[] previous = lastObserved.get(key);
        if (previous != null && Arrays.equals(previous, probe)) {
            // Unchanged section: no palette lookup, no delta list, no index
            // refresh and no bin bytes.
            return new SampleStats(1, 0, 0, 0, bytes);
        }
        List<DebugSectionStore.SectionDelta> deltas = store.diffSection(key, probe, tick);
        remember(key, probe);
        if (deltas.isEmpty()) {
            return new SampleStats(1, 0, 0, 0, bytes);
        }
        for (DebugSectionStore.SectionDelta delta : deltas) {
            sink.delta(delta, tick);
            DebugBlockEntity entity = world.blockEntity(delta.x(), delta.y(), delta.z());
            if (entity != null) {
                sink.blockEntity(entity, tick, "block_delta");
            }
        }
        sink.changed(store.meta(key), tick);
        return new SampleStats(1, 0, 1, deltas.size(), bytes);
    }

    private void remember(DebugSectionStore.SectionKey key, DebugBlockState[] states) {
        DebugBlockState[] previous = lastObserved.get(key);
        if (previous == null) {
            lastObserved.put(key, Arrays.copyOf(states, states.length));
        } else {
            System.arraycopy(states, 0, previous, 0, states.length);
        }
    }

    private void pruneLastObserved(List<Candidate> candidates) {
        if (lastObserved.size() <= maxSections) {
            return;
        }
        Set<DebugSectionStore.SectionKey> keep = new HashSet<>(candidates.size());
        for (Candidate candidate : candidates) {
            keep.add(candidate.key());
        }
        lastObserved.keySet().removeIf(key -> !keep.contains(key));
    }

    private boolean ensureDimension(DebugWorld world, long tick, Sink sink) {
        String current = world.dimensionId();
        if (current == null) {
            return false;
        }
        if (dimension == null) {
            dimension = current;
            nextPassTick = 0L;
            sink.dimension(current, tick);
            return true;
        }
        if (!dimension.equals(current)) {
            staleAllOf(dimension, tick, sink);
            dimension = current;
            pass = null;
            passIndex = 0;
            nextPassTick = tick;
            sink.dimension(current, tick);
        }
        return true;
    }

    private boolean needsLoad(DebugSectionStore.SectionKey key) {
        return !store.isTracked(key) || store.isStale(key);
    }

    private void staleTracked(long tick, DebugWorld world, Sink sink) {
        for (DebugSectionStore.SectionKey key : store.trackedKeys()) {
            if (!key.dimension().equals(dimension)) {
                continue;
            }
            if (!world.isSectionLoaded(key.x(), key.y(), key.z())) {
                markStale(key, tick, sink);
            }
        }
    }

    private void staleAllOf(String dimensionId, long tick, Sink sink) {
        for (DebugSectionStore.SectionKey key : store.trackedKeys()) {
            if (key.dimension().equals(dimensionId)) {
                markStale(key, tick, sink);
            }
        }
    }

    private void markStale(DebugSectionStore.SectionKey key, long tick, Sink sink) {
        lastSampledTick.remove(key);
        lastObserved.remove(key);
        boolean alreadyStale = store.isStale(key);
        if (store.markStale(key, tick) != null && !alreadyStale) {
            sink.unloaded(key, tick);
        }
    }

    private List<Candidate> candidates(
            int playerBlockX, int playerBlockY, int playerBlockZ, DebugWorld world) {
        int centerX = DebugSectionStore.sectionOf(playerBlockX);
        int centerY = DebugSectionStore.sectionOf(playerBlockY);
        int centerZ = DebugSectionStore.sectionOf(playerBlockZ);
        int minY = Math.max(world.minSectionY(), centerY - verticalRadius);
        int maxY = Math.min(world.maxSectionY(), centerY + verticalRadius);
        List<Candidate> candidates = new ArrayList<>();
        for (int sectionX = centerX - horizontalRadius; sectionX <= centerX + horizontalRadius; sectionX++) {
            for (int sectionZ = centerZ - horizontalRadius; sectionZ <= centerZ + horizontalRadius; sectionZ++) {
                for (int sectionY = minY; sectionY <= maxY; sectionY++) {
                    if (!world.isSectionLoaded(sectionX, sectionY, sectionZ)) {
                        continue;
                    }
                    long dx = sectionX - centerX;
                    long dy = sectionY - centerY;
                    long dz = sectionZ - centerZ;
                    DebugSectionStore.SectionKey key =
                            new DebugSectionStore.SectionKey(dimension, sectionX, sectionY, sectionZ);
                    candidates.add(new Candidate(
                            key,
                            dx * dx + dy * dy + dz * dz,
                            needsLoad(key) ? 0 : 1,
                            lastSampledTick.getOrDefault(key, 0L)));
                }
            }
        }
        return candidates;
    }

    private record Candidate(
            DebugSectionStore.SectionKey key,
            long distanceSquared,
            int priority,
            long lastSampledTick) {}
}
