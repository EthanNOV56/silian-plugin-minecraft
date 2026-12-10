package dev.silian.client.debug;

import java.util.List;

/**
 * Read-only client-world seam used by {@link DebugSectionSampler}. The live
 * implementation reads the {@code ClientLevel} on the client tick thread; tests
 * use a mutable in-memory world. No method may force a chunk load: a section is
 * only read when {@link #isSectionLoaded} already reports it as loaded.
 */
public interface DebugWorld {

    /** Current dimension id, for example {@code minecraft:overworld}; null without a level. */
    String dimensionId();

    /** Lowest section coordinate present in the dimension (inclusive). */
    int minSectionY();

    /** Highest section coordinate present in the dimension (inclusive). */
    int maxSectionY();

    boolean isSectionLoaded(int sectionX, int sectionY, int sectionZ);

    /**
     * Full block state at a world position. Returns {@code null} when the
     * position is not loaded/readable; null is recorded as <em>unknown</em>,
     * never as air.
     */
    DebugBlockState blockState(int x, int y, int z);

    /**
     * Default state for a namespaced block id. Used only to describe the
     * expected result of an L2 place prediction; the prediction matcher itself
     * compares block ids.
     */
    DebugBlockState defaultState(String blockId);

    /**
     * Reads all 4096 cells of one section into {@code out} in the store's
     * {@code y,z,x} order and returns {@code true}. Returns {@code false} when
     * the section is not currently loaded/readable; {@code out} is then
     * unspecified.
     *
     * <p>The default implementation is the correctness reference: one
     * {@link #blockState} call per cell. The live adapter overrides it with a
     * direct chunk-section read and a block-state conversion cache, so an
     * unchanged section costs only raw {@code BlockState} reads and reference
     * comparisons instead of per-cell strings/JSON.
     */
    default boolean readSection(int sectionX, int sectionY, int sectionZ, DebugBlockState[] out) {
        if (out == null || out.length != DebugSectionStore.VOLUME) {
            throw new IllegalArgumentException("a section read needs exactly 4096 cells");
        }
        if (!isSectionLoaded(sectionX, sectionY, sectionZ)) {
            return false;
        }
        int baseX = sectionX * DebugSectionStore.SECTION_SIZE;
        int baseY = sectionY * DebugSectionStore.SECTION_SIZE;
        int baseZ = sectionZ * DebugSectionStore.SECTION_SIZE;
        for (int localY = 0; localY < DebugSectionStore.SECTION_SIZE; localY++) {
            for (int localZ = 0; localZ < DebugSectionStore.SECTION_SIZE; localZ++) {
                for (int localX = 0; localX < DebugSectionStore.SECTION_SIZE; localX++) {
                    out[DebugSectionStore.indexOf(localX, localY, localZ)] =
                            blockState(baseX + localX, baseY + localY, baseZ + localZ);
                }
            }
        }
        return true;
    }

    /** Block entities currently present in one section, bounded by the adapter. */
    List<DebugBlockEntity> blockEntities(int sectionX, int sectionY, int sectionZ);

    /** One block entity at a world position, or null. */
    DebugBlockEntity blockEntity(int x, int y, int z);
}
