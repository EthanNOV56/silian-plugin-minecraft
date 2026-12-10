package dev.silian.client;

import dev.silian.client.debug.DebugBlockEntity;
import dev.silian.client.debug.DebugBlockEntityNbt;
import dev.silian.client.debug.DebugBlockState;
import dev.silian.client.debug.DebugSectionStore;
import dev.silian.client.debug.DebugWorld;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Live {@link DebugWorld} adapter on top of the already-captured client level.
 *
 * <p>It never loads a chunk: every read is gated by {@code hasChunk} /
 * {@code isSectionLoaded}. A successful section read still goes through
 * {@code getBlockState}, and a {@code null} result is treated as unknown, not
 * air. The horizontal chunk lookup is cached per section because the sampler
 * reads a whole 16^3 section in {@code y,z,x} order.
 */
final class MinecraftDebugWorld implements DebugWorld {
    /**
     * Client block states are canonical instances, so conversion to the pure
     * {@link DebugBlockState} is cached by identity. The cache is bounded; it
     * only ever holds distinct block states, never per-cell copies.
     */
    private static final int MAX_CACHED_BLOCK_STATES = 65_536;

    private final Minecraft minecraft;
    private final int maxBlockEntities;
    private final Map<BlockState, DebugBlockState> stateCache = new IdentityHashMap<>();
    private Level cachedLevel;
    private int cachedSectionX = Integer.MIN_VALUE;
    private int cachedSectionZ = Integer.MIN_VALUE;
    private boolean cachedLoaded;
    private Level cachedDimensionLevel;
    private String cachedDimension;

    MinecraftDebugWorld(Minecraft minecraft, int maxBlockEntities) {
        this.minecraft = minecraft;
        this.maxBlockEntities = Math.max(0, maxBlockEntities);
    }

    @Override
    public String dimensionId() {
        Level level = minecraft.level;
        if (level == null) {
            return null;
        }
        // The dimension id is a pure function of the level; building the
        // resource-location string on every tick/pending prediction is waste.
        if (level != cachedDimensionLevel) {
            cachedDimensionLevel = level;
            cachedDimension = level.dimension().location().toString();
        }
        return cachedDimension;
    }

    @Override
    public int minSectionY() {
        Level level = minecraft.level;
        return level == null ? 0 : level.getMinSection();
    }

    @Override
    public int maxSectionY() {
        Level level = minecraft.level;
        return level == null ? -1 : level.getMaxSection() - 1;
    }

    @Override
    public boolean isSectionLoaded(int sectionX, int sectionY, int sectionZ) {
        Level level = minecraft.level;
        if (level == null || sectionY < level.getMinSection() || sectionY >= level.getMaxSection()) {
            return false;
        }
        return level.hasChunk(sectionX, sectionZ);
    }

    @Override
    public DebugBlockState blockState(int x, int y, int z) {
        Level level = minecraft.level;
        if (level == null) {
            return null;
        }
        if (level.isOutsideBuildHeight(y)) {
            return null;
        }
        int sectionX = SectionPos.blockToSectionCoord(x);
        int sectionZ = SectionPos.blockToSectionCoord(z);
        if (level != cachedLevel || sectionX != cachedSectionX || sectionZ != cachedSectionZ) {
            cachedLevel = level;
            cachedSectionX = sectionX;
            cachedSectionZ = sectionZ;
            cachedLoaded = level.hasChunk(sectionX, sectionZ);
        }
        if (!cachedLoaded) {
            return null;
        }
        BlockState state = level.getBlockState(new BlockPos(x, y, z));
        return state == null ? null : debugState(state);
    }

    /**
     * Direct chunk-section read: one cached {@link LevelChunk} lookup and local
     * palette reads per cell, with no {@link BlockPos} allocation and no
     * per-cell property/string conversion (see {@link #debugState}). An
     * all-air section is filled with the canonical air state without touching
     * 4096 palette entries.
     */
    @Override
    public boolean readSection(int sectionX, int sectionY, int sectionZ, DebugBlockState[] out) {
        if (out == null || out.length != DebugSectionStore.VOLUME) {
            throw new IllegalArgumentException("a section read needs exactly 4096 cells");
        }
        Level level = minecraft.level;
        if (level == null
                || sectionY < level.getMinSection()
                || sectionY >= level.getMaxSection()
                || !level.hasChunk(sectionX, sectionZ)) {
            return false;
        }
        LevelChunk chunk = level.getChunk(sectionX, sectionZ);
        int sectionIndex = chunk.getSectionIndexFromSectionY(sectionY);
        if (sectionIndex < 0 || sectionIndex >= chunk.getSections().length) {
            return false;
        }
        LevelChunkSection section = chunk.getSection(sectionIndex);
        if (section.hasOnlyAir()) {
            Arrays.fill(out, DebugBlockState.AIR);
            return true;
        }
        for (int localY = 0; localY < 16; localY++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                for (int localX = 0; localX < 16; localX++) {
                    out[DebugSectionStore.indexOf(localX, localY, localZ)] =
                            debugState(section.getBlockState(localX, localY, localZ));
                }
            }
        }
        return true;
    }

    private DebugBlockState debugState(BlockState state) {
        DebugBlockState cached = stateCache.get(state);
        if (cached != null) {
            return cached;
        }
        DebugBlockState converted = of(state);
        if (stateCache.size() >= MAX_CACHED_BLOCK_STATES) {
            stateCache.clear();
        }
        stateCache.put(state, converted);
        return converted;
    }

    @Override
    public DebugBlockState defaultState(String blockId) {
        if (blockId == null) {
            return DebugBlockState.AIR;
        }
        try {
            ResourceLocation id = ResourceLocation.tryParse(blockId);
            if (id != null) {
                Block block = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
                if (block != null) {
                    return of(block.defaultBlockState());
                }
            }
        } catch (RuntimeException ignored) {
            // A modded/removed id still yields a usable prediction label.
        }
        return DebugBlockState.of(blockId);
    }

    @Override
    public List<DebugBlockEntity> blockEntities(int sectionX, int sectionY, int sectionZ) {
        Level level = minecraft.level;
        if (level == null || maxBlockEntities == 0 || !level.hasChunk(sectionX, sectionZ)) {
            return List.of();
        }
        LevelChunk chunk = level.getChunk(sectionX, sectionZ);
        List<DebugBlockEntity> observed = new ArrayList<>();
        int minY = sectionY * 16;
        int maxY = minY + 15;
        for (Map.Entry<BlockPos, BlockEntity> entry : chunk.getBlockEntities().entrySet()) {
            BlockPos pos = entry.getKey();
            if (pos.getY() < minY || pos.getY() > maxY) {
                continue;
            }
            BlockEntity entity = entry.getValue();
            if (entity == null || entity.isRemoved()) {
                continue;
            }
            observed.add(blockEntity(entity, level.registryAccess()));
            if (observed.size() >= maxBlockEntities) {
                break;
            }
        }
        observed.sort(Comparator
                .comparingInt(DebugBlockEntity::y)
                .thenComparingInt(DebugBlockEntity::z)
                .thenComparingInt(DebugBlockEntity::x));
        return observed;
    }

    @Override
    public DebugBlockEntity blockEntity(int x, int y, int z) {
        Level level = minecraft.level;
        if (level == null || maxBlockEntities == 0) {
            return null;
        }
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isLoaded(pos)) {
            return null;
        }
        BlockEntity entity = level.getBlockEntity(pos);
        if (entity == null || entity.isRemoved()) {
            return null;
        }
        return blockEntity(entity, level.registryAccess());
    }

    static DebugBlockState of(BlockState state) {
        Map<String, String> properties = new java.util.TreeMap<>();
        for (Map.Entry<Property<?>, Comparable<?>> entry : state.getValues().entrySet()) {
            properties.put(entry.getKey().getName(), propertyValue(entry.getKey(), entry.getValue()));
        }
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return new DebugBlockState(id, properties);
    }

    private static <T extends Comparable<T>> String propertyValue(
            Property<T> property, Comparable<?> value) {
        @SuppressWarnings("unchecked")
        T typed = (T) value;
        return property.getName(typed);
    }

    private static DebugBlockEntity blockEntity(BlockEntity entity, HolderLookup.Provider registries) {
        String type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()).toString();
        BlockPos pos = entity.getBlockPos();
        try {
            return DebugBlockEntityNbt.of(
                    type, pos.getX(), pos.getY(), pos.getZ(), entity.getUpdateTag(registries));
        } catch (Throwable throwable) {
            // An unreadable update tag is not content: report unavailability
            // rather than a hash of an empty compound.
            return new DebugBlockEntity(
                    pos.getX(), pos.getY(), pos.getZ(), type, null, Map.of());
        }
    }
}
