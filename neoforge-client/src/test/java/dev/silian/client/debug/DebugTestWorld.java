package dev.silian.client.debug;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Mutable in-memory {@link DebugWorld} used by the debug recorder tests. */
final class DebugTestWorld implements DebugWorld {
    record Pos(int x, int y, int z) {}

    record Section(int x, int y, int z) {}

    private final Map<Pos, DebugBlockState> blocks = new HashMap<>();
    private final Map<Pos, DebugBlockEntity> blockEntities = new HashMap<>();
    private final Set<Section> loaded = new HashSet<>();
    private final Map<String, DebugBlockState> defaultStates = new HashMap<>();
    String dimension = "minecraft:overworld";
    int minSectionY = 0;
    int maxSectionY = 15;
    int blockStateReads;

    Map<Pos, DebugBlockState> blocks() {
        return blocks;
    }

    Map<Pos, DebugBlockEntity> blockEntityMap() {
        return blockEntities;
    }

    void loadSection(int sectionX, int sectionY, int sectionZ) {
        loaded.add(new Section(sectionX, sectionY, sectionZ));
    }

    void unloadSection(int sectionX, int sectionY, int sectionZ) {
        loaded.remove(new Section(sectionX, sectionY, sectionZ));
    }

    void setBlock(int x, int y, int z, DebugBlockState state) {
        blocks.put(new Pos(x, y, z), state);
    }

    void clearBlock(int x, int y, int z) {
        blocks.remove(new Pos(x, y, z));
    }

    void setBlockEntity(DebugBlockEntity entity) {
        blockEntities.put(new Pos(entity.x(), entity.y(), entity.z()), entity);
    }

    void setDefaultState(String id, DebugBlockState state) {
        defaultStates.put(id, state);
    }

    int blockStateReadCount() {
        return blockStateReads;
    }

    @Override
    public String dimensionId() {
        return dimension;
    }

    @Override
    public int minSectionY() {
        return minSectionY;
    }

    @Override
    public int maxSectionY() {
        return maxSectionY;
    }

    @Override
    public boolean isSectionLoaded(int sectionX, int sectionY, int sectionZ) {
        return loaded.contains(new Section(sectionX, sectionY, sectionZ));
    }

    @Override
    public DebugBlockState blockState(int x, int y, int z) {
        blockStateReads++;
        if (!isSectionLoaded(
                Math.floorDiv(x, 16), Math.floorDiv(y, 16), Math.floorDiv(z, 16))) {
            return null;
        }
        return blocks.getOrDefault(new Pos(x, y, z), DebugBlockState.AIR);
    }

    @Override
    public DebugBlockState defaultState(String blockId) {
        return defaultStates.getOrDefault(blockId, DebugBlockState.of(blockId));
    }

    @Override
    public List<DebugBlockEntity> blockEntities(int sectionX, int sectionY, int sectionZ) {
        List<DebugBlockEntity> result = new ArrayList<>();
        for (DebugBlockEntity entity : blockEntities.values()) {
            if (Math.floorDiv(entity.x(), 16) == sectionX
                    && Math.floorDiv(entity.y(), 16) == sectionY
                    && Math.floorDiv(entity.z(), 16) == sectionZ) {
                result.add(entity);
            }
        }
        return result;
    }

    @Override
    public DebugBlockEntity blockEntity(int x, int y, int z) {
        return blockEntities.get(new Pos(x, y, z));
    }
}
