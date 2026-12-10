package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.MapDecorations;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.VaultBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.phys.AABB;

/**
 * Client-thread capture for {@code views.landmark}.
 *
 * <p>This class only reads the already-loaded client world, the player's
 * inventory/open container and the entities the client already sees. It never
 * sends a structure-locate request, never reads a seed, never loads a chunk and
 * never writes the world, input, inventory or navigation.
 *
 * <p>The block scan is palette-first: for every loaded chunk section in the
 * bounded box it asks {@link LevelChunkSection#maybeHas} whether any palette
 * entry can match a requested signature, and only then walks the 16x16x16
 * cells. The section list is sorted by distance and bounded, so a huge draw
 * distance cannot turn one status call into an unbounded scan.
 */
final class MinecraftLandmarkCapture {
    /** Upper bound on item stacks inspected for map decorations. */
    static final int MAX_MAP_STACKS = 128;
    /** Upper bound on raw map-decoration entries per capture. */
    static final int MAX_MAP_DECORATIONS = 64;
    /** Upper bound on chunk sections visited per capture. */
    static final int MAX_SECTIONS = 2048;
    /** Upper bound on collected cells for every signature kind except cave_air. */
    static final int MAX_CELLS_PER_KIND = 512;
    /** Upper bound on collected cave_air cells (cave connectivity is bounded too). */
    static final int MAX_CAVE_CELLS = 4096;
    /** Upper bound on villager profession facts. */
    static final int MAX_VILLAGERS = 64;

    private MinecraftLandmarkCapture() {}

    /** One bounded signature capture. */
    record Scan(
            List<LandmarkScanner.LandmarkCell> cells,
            List<LandmarkScanner.LandmarkEntityFact> entities,
            int chunks,
            int sections,
            int paletteHits,
            boolean truncated) {
        Scan {
            cells = cells == null ? List.of() : List.copyOf(cells);
            entities = entities == null ? List.of() : List.copyOf(entities);
        }

        static Scan empty() {
            return new Scan(List.of(), List.of(), 0, 0, 0, false);
        }
    }

    private record SectionKey(int cx, int cz, int sy) {}

    static Scan scan(ClientLevel level, LocalPlayer player, Set<String> kinds, double radius) {
        if (level == null || player == null || kinds == null || kinds.isEmpty()) {
            return Scan.empty();
        }
        int horizontal = (int) Math.ceil(radius);
        int centerX = player.blockPosition().getX();
        int centerY = player.blockPosition().getY();
        int centerZ = player.blockPosition().getZ();
        int minSectionX = SectionPos.blockToSectionCoord(centerX - horizontal);
        int maxSectionX = SectionPos.blockToSectionCoord(centerX + horizontal);
        int minSectionZ = SectionPos.blockToSectionCoord(centerZ - horizontal);
        int maxSectionZ = SectionPos.blockToSectionCoord(centerZ + horizontal);
        int minSectionY = Math.max(
                level.getMinSection(), SectionPos.blockToSectionCoord(centerY - horizontal));
        int maxSectionY = Math.min(
                level.getMaxSection() - 1, SectionPos.blockToSectionCoord(centerY + horizontal));
        if (maxSectionY < minSectionY) {
            maxSectionY = minSectionY;
        }
        List<SectionKey> keys = new ArrayList<>();
        for (int sy = minSectionY; sy <= maxSectionY; sy++) {
            for (int cx = minSectionX; cx <= maxSectionX; cx++) {
                for (int cz = minSectionZ; cz <= maxSectionZ; cz++) {
                    keys.add(new SectionKey(cx, cz, sy));
                }
            }
        }
        keys.sort(Comparator
                .comparingDouble((SectionKey key) -> {
                    double dx = key.cx * 16 + 8 - player.getX();
                    double dy = key.sy * 16 + 8 - player.getY();
                    double dz = key.cz * 16 + 8 - player.getZ();
                    return dx * dx + dy * dy + dz * dz;
                })
                .thenComparingInt(SectionKey::sy)
                .thenComparingInt(SectionKey::cx)
                .thenComparingInt(SectionKey::cz));
        boolean truncated = keys.size() > MAX_SECTIONS;
        if (truncated) {
            keys = new ArrayList<>(keys.subList(0, MAX_SECTIONS));
        }

        Map<String, Integer> collected = new HashMap<>();
        List<LandmarkScanner.LandmarkCell> cells = new ArrayList<>();
        Set<Long> chunks = new HashSet<>();
        Map<net.minecraft.world.level.block.Block, String> idCache = new HashMap<>();
        int sections = 0;
        int paletteHits = 0;
        for (SectionKey key : keys) {
            ChunkAccess access = level.getChunk(key.cx, key.cz, ChunkStatus.FULL, false);
            if (!(access instanceof LevelChunk chunk)) {
                continue;
            }
            int index = chunk.getSectionIndexFromSectionY(key.sy);
            if (index < 0 || index >= chunk.getSections().length) {
                continue;
            }
            chunks.add(chunkKey(key.cx, key.cz));
            sections++;
            LevelChunkSection section = chunk.getSection(index);
            if (section.hasOnlyAir()) {
                continue;
            }
            if (!section.maybeHas(state -> LandmarkSignature.isInteresting(
                    blockId(state, idCache), kinds))) {
                continue;
            }
            paletteHits++;
            int baseY = key.sy * 16;
            for (int ly = 0; ly < 16; ly++) {
                int y = baseY + ly;
                if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) {
                    continue;
                }
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        BlockState state = section.getBlockState(lx, ly, lz);
                        String id = blockId(state, idCache);
                        for (String kind : kinds) {
                            String category = LandmarkSignature.category(kind, id);
                            if (category == null) {
                                continue;
                            }
                            int limit = LandmarkKind.CAVE.id().equals(kind)
                                    ? MAX_CAVE_CELLS
                                    : MAX_CELLS_PER_KIND;
                            int used = collected.getOrDefault(kind, 0);
                            if (used >= limit) {
                                truncated = true;
                                continue;
                            }
                            int x = key.cx * 16 + lx;
                            int z = key.cz * 16 + lz;
                            // Section padding may reach outside the requested
                            // box; keep only anchors the caller actually asked
                            // for so every signature landmark is in-radius.
                            if (Math.abs(x - centerX) > horizontal
                                    || Math.abs(y - centerY) > horizontal
                                    || Math.abs(z - centerZ) > horizontal) {
                                continue;
                            }
                            cells.add(new LandmarkScanner.LandmarkCell(
                                    x, y, z, id, stateOf(id, state)));
                            collected.put(kind, used + 1);
                        }
                    }
                }
            }
        }

        List<LandmarkScanner.LandmarkEntityFact> entities = new ArrayList<>();
        if (kinds.contains(LandmarkKind.VILLAGE.id())) {
            AABB area = player.getBoundingBox().inflate(radius, radius, radius);
            List<Villager> villagers = level.getEntitiesOfClass(
                    Villager.class,
                    area,
                    villager -> !villager.isRemoved()
                            && !villager.isSpectator()
                            && villager.isAlive());
            villagers.sort(Comparator.comparingDouble(villager -> villager.distanceToSqr(player)));
            for (Villager villager : villagers) {
                if (entities.size() >= MAX_VILLAGERS) {
                    truncated = true;
                    break;
                }
                var professionKey = BuiltInRegistries.VILLAGER_PROFESSION
                        .getKey(villager.getVillagerData().getProfession());
                String profession = professionKey == null ? null : professionKey.toString();
                entities.add(new LandmarkScanner.LandmarkEntityFact(
                        "minecraft:villager",
                        profession,
                        villager.blockPosition().getX(),
                        villager.blockPosition().getY(),
                        villager.blockPosition().getZ()));
            }
        }
        return new Scan(cells, entities, chunks.size(), sections, paletteHits, truncated);
    }

    private static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }

    private static String blockId(
            BlockState state, Map<net.minecraft.world.level.block.Block, String> cache) {
        return cache.computeIfAbsent(
                state.getBlock(), block -> BuiltInRegistries.BLOCK.getKey(block).toString());
    }

    /**
     * Stable synced blockstate state for the trial/vault/stronghold evidence.
     * No block-entity NBT is read: the trial-spawner and vault states are
     * vanilla blockstate properties, and an end-portal frame only needs its
     * eye bit.
     */
    private static String stateOf(String id, BlockState state) {
        if ("minecraft:trial_spawner".equals(id)
                && state.hasProperty(BlockStateProperties.TRIAL_SPAWNER_STATE)) {
            return state.getValue(BlockStateProperties.TRIAL_SPAWNER_STATE).getSerializedName();
        }
        if ("minecraft:vault".equals(id) && state.hasProperty(VaultBlock.STATE)) {
            return state.getValue(VaultBlock.STATE).getSerializedName();
        }
        if ("minecraft:end_portal_frame".equals(id)
                && state.hasProperty(EndPortalFrameBlock.HAS_EYE)) {
            return state.getValue(EndPortalFrameBlock.HAS_EYE) ? "eye" : "empty";
        }
        return null;
    }

    /**
     * Reads {@code minecraft:map_decorations} from the player inventory, armor,
     * offhand and (when a container screen is open) the foreign container
     * slots. Only the exploration-map decoration types mapped by
     * {@link LandmarkKind#mapDecorationKind(String)} are returned.
     */
    static List<LandmarkScanner.MapDecorationFact> mapDecorations(
            LocalPlayer player, Set<String> kinds) {
        List<ItemStack> stacks = new ArrayList<>();
        collect(stacks, player.getInventory().items);
        collect(stacks, player.getInventory().armor);
        collect(stacks, player.getInventory().offhand);
        AbstractContainerMenu menu = player.containerMenu;
        if (menu != null && menu != player.inventoryMenu) {
            for (Slot slot : menu.slots) {
                if (stacks.size() >= MAX_MAP_STACKS) {
                    break;
                }
                if (slot.container != player.getInventory()) {
                    stacks.add(slot.getItem());
                }
            }
        }
        List<LandmarkScanner.MapDecorationFact> facts = new ArrayList<>();
        for (ItemStack stack : stacks) {
            if (facts.size() >= MAX_MAP_DECORATIONS) {
                break;
            }
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            MapDecorations decorations = stack.get(DataComponents.MAP_DECORATIONS);
            if (decorations == null || decorations.decorations().isEmpty()) {
                continue;
            }
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            for (MapDecorations.Entry entry : decorations.decorations().values()) {
                if (facts.size() >= MAX_MAP_DECORATIONS) {
                    break;
                }
                String typeId = decorationTypeId(entry.type());
                LandmarkKind kind = LandmarkKind.mapDecorationKind(typeId);
                if (kind == null || !kinds.contains(kind.id())) {
                    continue;
                }
                int x = (int) Math.round(entry.x());
                int z = (int) Math.round(entry.z());
                facts.add(new LandmarkScanner.MapDecorationFact(
                        typeId, itemId, x, z, entry.rotation()));
            }
        }
        return facts;
    }

    private static void collect(List<ItemStack> target, List<ItemStack> source) {
        for (ItemStack stack : source) {
            if (target.size() >= MAX_MAP_STACKS) {
                return;
            }
            target.add(stack);
        }
    }

    /**
     * Registry id of the decoration type, e.g. {@code minecraft:mansion}. A
     * directly-created holder without a registry key falls back to the vanilla
     * texture id; that fallback will simply not map to a structure.
     */
    private static String decorationTypeId(Holder<MapDecorationType> holder) {
        if (holder == null) {
            return null;
        }
        return holder.unwrapKey()
                .map(key -> key.location().toString())
                .orElseGet(() -> holder.value().assetId().toString());
    }
}
