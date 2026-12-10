package dev.silian.client;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.InfestedBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class MinecraftNavBody implements NavBody {
    /**
     * Per-block immutable id/tree facts. Captures read the same block id tens of
     * thousands of times per snapshot; converting the registry key and running
     * the suffix checks per cell allocated several strings per cell. The cache
     * is keyed by {@link Block} (not BlockState) because the registry id is
     * state-independent. ConcurrentHashMap keeps the static cache safe if tests
     * or tooling touch it from more than one thread.
     */
    private static final Map<Block, BlockIdFacts> BLOCK_ID_FACTS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private record BlockIdFacts(String id, boolean log, boolean leaves) {}

    private final Minecraft minecraft;
    private final NavigationDiagnostics diagnostics;

    MinecraftNavBody(Minecraft minecraft) {
        this(minecraft, NavigationDiagnostics.NONE);
    }

    MinecraftNavBody(Minecraft minecraft, NavigationDiagnostics diagnostics) {
        this.minecraft = minecraft;
        this.diagnostics = diagnostics == null ? NavigationDiagnostics.NONE : diagnostics;
    }

    @Override
    public void executeOnClientThread(Runnable task) {
        if (minecraft.isSameThread()) {
            task.run();
        } else {
            minecraft.execute(task);
        }
    }

    @Override
    public NavSnapshot captureSnapshot(int maxDistance) throws ClientException {
        return captureSnapshot(maxDistance, false);
    }

    /**
     * M4b1a-capability-aware navigation capture. Only the future M4b1b wiring
     * passes {@code captureBlockOperationFacts=true}; every existing v1/v2
     * caller keeps the cheaper fact-free snapshot and therefore cannot plan a
     * MINE/PLACE edge by accident.
     */
    @Override
    public NavSnapshot captureSnapshot(int maxDistance, boolean captureBlockOperationFacts)
            throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.screen != null) {
            throw new ClientException(409, "screen_open", "Close the current screen before navigating");
        }
        NavSnapshot snapshot = captureSnapshotAround(player, maxDistance + 4, captureBlockOperationFacts);
        recordStartDiagnostics(player);
        return snapshot;
    }

    /**
     * M4b1b2 per-operation live-world refresh: facts included, but no owner
     * screen gate and no {@code navigation_start} diagnostic. The engine's
     * cancellation check already owns screen/input cancellation, and this call
     * happens before/after every MINE/PLACE rather than at navigation start.
     */
    @Override
    public NavSnapshot captureLiveSnapshot(int maxDistance) throws ClientException {
        LocalPlayer player = requirePlayer();
        return captureSnapshotAround(player, maxDistance + 4, true);
    }

    /**
     * M4b1b2 boxed live-world refresh for the remaining route. The box is
     * clamped to the level build limits and padded by two blocks so the route
     * anchor/target cells and their face neighbours are always loaded. It has
     * no screen gate and records no {@code navigation_start} diagnostic.
     */
    @Override
    public NavSnapshot captureLiveSnapshot(
            int minX, int minY, int minZ, int maxX, int maxY, int maxZ)
            throws ClientException {
        LocalPlayer player = requirePlayer();
        int pad = 2;
        int boxMinX = minX - pad;
        int boxMinZ = minZ - pad;
        int boxMaxX = maxX + pad;
        int boxMaxZ = maxZ + pad;
        int boxMinY = Math.max(minecraft.level.getMinBuildHeight(), minY - pad);
        int boxMaxY = Math.min(minecraft.level.getMaxBuildHeight() - 1, maxY + pad);
        return captureBox(
                player,
                boxMinX,
                boxMinY,
                boxMinZ,
                boxMaxX - boxMinX + 1,
                boxMaxY - boxMinY + 1,
                boxMaxZ - boxMinZ + 1,
                true);
    }

    /**
     * M3b combat navigation capture: same bounded scene scan, but it neither
     * records a {@code navigation_start} diagnostic nor requires the owner's
     * screen to be closed. The combat controller owns its own screen/cancel
     * gates and must not replace owner navigation status.
     */
    @Override
    public NavSnapshot captureCombatSnapshot(int maxDistance) throws ClientException {
        return captureSceneSnapshot(maxDistance);
    }

    /**
     * Read-only scene snapshot. Reuses the exact same scan/classification as
     * navigation but never records navigation_start and never requires the
     * owner's screen to be closed.
     */
    NavSnapshot captureSceneSnapshot(int radius) throws ClientException {
        LocalPlayer player = requirePlayer();
        return captureSnapshotAround(player, radius + 4, false);
    }

    /**
     * Scene-only cube snapshot: a player-centred {@code size x size x size}
     * scan with Y clamped to the level build limits. It deliberately does not
     * touch the screen, record navigation_start diagnostics or require the
     * navigation readiness gates used by {@link #captureSnapshot(int)}.
     */
    NavSnapshot captureSceneCube(int perceptionSize) throws ClientException {
        LocalPlayer player = requirePlayer();
        int size = SceneProbe.normalizePerceptionSize(perceptionSize);
        BlockPos center = player.blockPosition();
        int half = size / 2;
        int minX = center.getX() - half;
        int minZ = center.getZ() - half;
        int minY = Math.max(minecraft.level.getMinBuildHeight(), center.getY() - half);
        int maxY = Math.min(minecraft.level.getMaxBuildHeight() - 1, center.getY() + half);
        return captureBox(player, minX, minY, minZ, size, maxY - minY + 1, size, false);
    }

    /**
     * Read-only snapshot around a target block for reach planning: horizontal
     * +-4 and vertical -5..+3 cover every scanned stand, its head/support and
     * the one-cell danger halo. It never records diagnostics and never requires
     * the owner's screen to be closed.
     */
    NavSnapshot captureBlockReachSnapshot(int x, int y, int z) throws ClientException {
        LocalPlayer player = requirePlayer();
        int horizontal = BlockReachPlanner.HORIZONTAL_RADIUS + 1;
        int sizeY = BlockReachPlanner.VERTICAL_MAX - BlockReachPlanner.VERTICAL_MIN + 3;
        return captureBox(
                player,
                x - horizontal,
                y + BlockReachPlanner.VERTICAL_MIN - 1,
                z - horizontal,
                horizontal * 2 + 1,
                sizeY,
                horizontal * 2 + 1,
                false);
    }

    /**
     * Read-only snapshot for {@code views.place}: the place planner scans a
     * three-block foot radius plus the support/head/danger halo, so a five-block
     * horizontal and four-block vertical box around the player is sufficient.
     * It never records navigation diagnostics or requires the screen to close.
     */
    NavSnapshot capturePlaceSnapshot() throws ClientException {
        LocalPlayer player = requirePlayer();
        BlockPos center = player.blockPosition();
        int horizontal = 5;
        int minY = Math.max(minecraft.level.getMinBuildHeight(), center.getY() - 4);
        int maxY = Math.min(minecraft.level.getMaxBuildHeight() - 1, center.getY() + 4);
        return captureBox(
                player,
                center.getX() - horizontal,
                minY,
                center.getZ() - horizontal,
                horizontal * 2 + 1,
                maxY - minY + 1,
                horizontal * 2 + 1,
                false);
    }

    /**
     * Read-only bounded fact box for the ore and tunnel planners. The caller
     * already clamped and padded the box; this method adds the M4b1a cell
     * facts (full-block/falling/fluid/critical bits and normalized mining
     * speed) without the navigation screen gate or start diagnostics. It never
     * navigates, loads chunks or mutates the world.
     */
    NavSnapshot captureFactsBox(
            int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ) throws ClientException {
        LocalPlayer player = requirePlayer();
        return captureBox(player, minX, minY, minZ, sizeX, sizeY, sizeZ, true);
    }

    /**
     * Read-only snapshot for {@code views.stand}: exactly the bounded box
     * computed by {@link StandFinder#searchBox}. It never records navigation
     * diagnostics and never requires the owner's screen to be closed.
     */
    NavSnapshot captureStandSnapshot(StandFinder.SearchBox box) throws ClientException {
        LocalPlayer player = requirePlayer();
        return captureBox(
                player,
                box.minX(),
                box.minY(),
                box.minZ(),
                box.sizeX(),
                box.sizeY(),
                box.sizeZ(),
                false);
    }

    private NavSnapshot captureSnapshotAround(
            LocalPlayer player, int radius, boolean captureBlockOperationFacts) {
        BlockPos center = player.blockPosition();
        int minX = center.getX() - radius;
        int maxX = center.getX() + radius;
        int minZ = center.getZ() - radius;
        int maxZ = center.getZ() + radius;
        int minY = Math.max(minecraft.level.getMinBuildHeight(), center.getY() - 16);
        int maxY = Math.min(minecraft.level.getMaxBuildHeight() - 1, center.getY() + 16);
        return captureBox(
                player,
                minX,
                minY,
                minZ,
                maxX - minX + 1,
                maxY - minY + 1,
                maxZ - minZ + 1,
                captureBlockOperationFacts);
    }

    private NavSnapshot captureBox(
            LocalPlayer player,
            int minX,
            int minY,
            int minZ,
            int sizeX,
            int sizeY,
            int sizeZ,
            boolean captureBlockOperationFacts) {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(minX, minY, minZ, sizeX, sizeY, sizeZ);
        int maxX = minX + sizeX - 1;
        int maxY = minY + sizeY - 1;
        int maxZ = minZ + sizeZ - 1;
        ItemStack[] hotbar = null;
        Holder<Enchantment> efficiency = null;
        double baseEfficiency = 0.0;
        double selectedEfficiency = 0.0;
        Map<BlockState, Float> miningCache = new HashMap<>();
        Map<BlockState, Float> hardnessCache = new HashMap<>();
        List<int[]> beds = new ArrayList<>();
        NavPlaceInventory placeInventory = NavPlaceInventory.empty();
        if (captureBlockOperationFacts) {
            hotbar = captureHotbar(player);
            placeInventory = capturePlaceInventory(player);
            efficiency = efficiencyHolder();
            if (efficiency != null) {
                baseEfficiency = player.getAttributeValue(Attributes.MINING_EFFICIENCY);
                int selectedLevel = enchantLevel(
                        hotbar[player.getInventory().selected], efficiency);
                selectedEfficiency = (double) selectedLevel * selectedLevel;
            }
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    pos.set(x, y, z);
                    if (!minecraft.level.isLoaded(pos)) {
                        builder.set(x, y, z, NavBlockKind.UNLOADED, null);
                        continue;
                    }
                    BlockState state = minecraft.level.getBlockState(pos);
                    BlockIdFacts idFacts = blockIdFacts(state);
                    NavBlockKind kind = classify(state, minecraft.level, pos, idFacts);
                    builder.set(x, y, z, kind, idFacts.id());
                    int persistentLeaves = persistentLeavesFlag(state);
                    boolean outsideBorder = !insideBorder(x, z);
                    boolean borderMargin = !outsideBorder && !strictlyInsideBorder(x, z);
                    if (captureBlockOperationFacts) {
                        builder.facts(
                                x,
                                y,
                                z,
                                factsOf(state, pos, outsideBorder, borderMargin, hardnessCache)
                                        | persistentLeaves,
                                strVsBlockFor(
                                        kind,
                                        state,
                                        pos,
                                        hotbar,
                                        efficiency,
                                        baseEfficiency,
                                        selectedEfficiency,
                                        hardnessCache,
                                        miningCache));
                        if (state.is(BlockTags.BEDS)) {
                            beds.add(new int[] {x, y, z});
                        }
                    } else if (persistentLeaves != 0) {
                        // Tree navigation uses the cheap fact-free capture. Keep
                        // only the persistent-leaf bit so the canopy rule can
                        // honour the same policy as block-operation captures.
                        builder.flags(x, y, z, persistentLeaves);
                    }
                }
            }
        }
        NavPlayerState playerState = playerStateOf(player);
        if (!captureBlockOperationFacts) {
            return new NavSnapshot(builder.build(), playerState);
        }
        BlockPos spawn = minecraft.level.getSharedSpawnPos();
        BlockPos playerPos = player.blockPosition();
        NavHomeAnchor home = NavHomeAnchor.nearestBedOrSpawn(
                beds,
                playerPos.getX(),
                playerPos.getY(),
                playerPos.getZ(),
                spawn.getX(),
                spawn.getY(),
                spawn.getZ());
        AABB area = new AABB(minX, minY, minZ, maxX + 1.0, maxY + 1.0, maxZ + 1.0);
        List<Entity> nearby = minecraft.level.getEntitiesOfClass(
                Entity.class,
                area,
                entity -> NavEntityBoxes.shouldCapture(
                        entity == player, entity.isRemoved(), entity.isSpectator()));
        List<double[]> entityBoxes =
                new ArrayList<>(Math.min(nearby.size(), NavEntityBoxes.MAX_BOXES));
        for (Entity entity : nearby) {
            if (entityBoxes.size() >= NavEntityBoxes.MAX_BOXES) {
                break;
            }
            AABB box = entity.getBoundingBox();
            entityBoxes.add(new double[] {
                box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ
            });
        }
        return new NavSnapshot(
                builder.build(),
                playerState,
                home,
                NavEntityBoxes.of(entityBoxes),
                placeInventory.hasAnyBlockItem(),
                placeInventory);
    }

    /**
     * Reads the E1 inventory facts into the bounded hotbar/offhand view. Only
     * the nine hotbar slots and the offhand leave the client thread; no menu
     * slot geometry is copied. A missing player/connection fails closed to the
     * empty inventory instead of aborting the navigation capture.
     */
    private NavPlaceInventory capturePlaceInventory(LocalPlayer player) {
        try {
            return NavPlaceInventory.from(
                    new MinecraftInventoryBody(minecraft).snapshot(),
                    MinecraftNavBody::isBlockItemId);
        } catch (ClientException | RuntimeException exception) {
            return NavPlaceInventory.empty();
        }
    }

    private static boolean isBlockItemId(String itemId) {
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        return id != null && BuiltInRegistries.ITEM.get(id) instanceof BlockItem;
    }

    /** Inclusive world-border test used by the target cell. */
    private boolean insideBorder(int x, int z) {
        if (minecraft.level == null) {
            return false;
        }
        return minecraft.level.getWorldBorder().isWithinBounds(new BlockPos(x, 0, z));
    }

    /** Baritone's one-block-inside support margin. */
    private boolean strictlyInsideBorder(int x, int z) {
        if (minecraft.level == null) {
            return false;
        }
        var border = minecraft.level.getWorldBorder();
        return MinecraftPlacementFacts.supportInsideBorder(
                border.getMinX(), border.getMaxX(), border.getMinZ(), border.getMaxZ(), x, z);
    }

    /** Copies the nine hotbar stacks once per block-operation capture. */
    private static ItemStack[] captureHotbar(LocalPlayer player) {
        ItemStack[] hotbar = new ItemStack[9];
        for (int slot = 0; slot < hotbar.length; slot++) {
            hotbar[slot] = player.getInventory().getItem(slot);
        }
        return hotbar;
    }

    /** Resolves the 1.21 Efficiency enchantment holder once per capture. */
    private Holder<Enchantment> efficiencyHolder() {
        try {
            return minecraft.level
                    .registryAccess()
                    .registryOrThrow(Registries.ENCHANTMENT)
                    .getHolderOrThrow(Enchantments.EFFICIENCY);
        } catch (RuntimeException exception) {
            // A client without the vanilla enchantment registry cannot price
            // efficiency; fail closed to zero rather than aborting capture.
            return null;
        }
    }

    private static int enchantLevel(ItemStack stack, Holder<Enchantment> efficiency) {
        if (stack == null || stack.isEmpty() || efficiency == null) {
            return 0;
        }
        return stack.getEnchantmentLevel(efficiency);
    }

    /** Persistent (player-placed/sheared) leaves fact used by the tree canopy rule. */
    private static int persistentLeavesFlag(BlockState state) {
        return state.getBlock() instanceof LeavesBlock && state.getValue(LeavesBlock.PERSISTENT)
                ? NavCellFlags.PERSISTENT_LEAVES
                : 0;
    }

    /**
     * M4b1a bounded cell facts. Everything is sampled on the client thread once
     * per capture; the A* worker only reads the immutable bits.
     */
    private int factsOf(
            BlockState state,
            BlockPos pos,
            boolean outsideBorder,
            boolean borderMargin,
            Map<BlockState, Float> hardnessCache) {
        MinecraftPlacementFacts.Facts placement =
                MinecraftPlacementFacts.of(state, minecraft.level, pos, outsideBorder);
        boolean snowLayer = placement.snowLayer();
        int snowLayers = placement.snowLayers();
        boolean door = placement.door();
        DoorBlock doorBlock = door ? (DoorBlock) state.getBlock() : null;
        boolean woodenDoor = door && state.is(BlockTags.WOODEN_DOORS);
        boolean ironDoor = door && doorBlock.type() == BlockSetType.IRON;
        int flags = NavCellFlags.bits(
                placement.fluidSource(),
                placement.fluidFlowing(),
                NavCellFlags.replaceableForPlacement(
                        state.canBeReplaced(), snowLayer, snowLayers),
                placement.blockEntity(),
                placement.fullBlock(),
                door,
                door && state.getValue(DoorBlock.OPEN),
                woodenDoor,
                ironDoor,
                state.is(BlockTags.CLIMBABLE),
                state.getBlock() instanceof BedBlock,
                state.getBlock() instanceof SignBlock,
                placement.fallingBlock(),
                hardness(state, pos, hardnessCache) < 0.0F,
                state.is(BlockTags.ICE) || state.getBlock() instanceof InfestedBlock);
        return NavCellFlags.withPlacementFacts(
                flags,
                placement.placeAgainst(),
                placement.excludedShape(),
                placement.doublePlant(),
                placement.snowLayer(),
                placement.waterlogged(),
                outsideBorder,
                borderMargin);
    }

    /**
     * Best hotbar normalized Baritone {@code strVsBlock} for this block.
     *
     * <p>{@code strVsBlock = (toolSpeed + Efficiency) / hardness / (canHarvest ?
     * 30 : 100)}. Vanilla only adds the 1.21 {@code MINING_EFFICIENCY} attribute
     * when the raw tool speed exceeds 1.0; the attribute value is sampled once
     * per capture and its selected-tool contribution is replaced by each
     * candidate's own Efficiency level. Results are cached by {@link BlockState}
     * for the duration of the capture, and only mineable coarse kinds are
     * inspected. Every other cell keeps the fail-closed zero default.
     */
    private float strVsBlockFor(
            NavBlockKind kind,
            BlockState state,
            BlockPos pos,
            ItemStack[] hotbar,
            Holder<Enchantment> efficiency,
            double baseEfficiency,
            double selectedEfficiency,
            Map<BlockState, Float> hardnessCache,
            Map<BlockState, Float> cache) {
        if (kind != NavBlockKind.SOLID
                && kind != NavBlockKind.OBSTACLE
                && kind != NavBlockKind.LOG
                && kind != NavBlockKind.LEAVES) {
            return 0.0F;
        }
        Float cached = cache.get(state);
        if (cached != null) {
            return cached;
        }
        float hardness = hardness(state, pos, hardnessCache);
        boolean requiresCorrectTool = state.requiresCorrectToolForDrops();
        double best = NavMiningFacts.strVsBlock(
                hardness, 1.0F, 0.0, !requiresCorrectTool);
        for (ItemStack stack : hotbar) {
            float toolSpeed = stack.isEmpty() ? 1.0F : stack.getDestroySpeed(state);
            int level = enchantLevel(stack, efficiency);
            double candidateEfficiency = NavMiningFacts.candidateEfficiency(
                    baseEfficiency, selectedEfficiency, level, efficiency != null);
            boolean canHarvest =
                    !requiresCorrectTool || (!stack.isEmpty() && stack.isCorrectToolForDrops(state));
            best = Math.max(best, NavMiningFacts.strVsBlock(
                    hardness, toolSpeed, candidateEfficiency, canHarvest));
        }
        float value = (float) best;
        cache.put(state, value);
        return value;
    }

    /**
     * Caches vanilla destroy speed by block state for the capture duration.
     *
     * <p>Vanilla 1.21.1 destroy speed is state-constant on the supported block
     * surface. A modded position-dependent {@code getDestroySpeed} would be
     * approximated by the first sampled position; M4b1b's live revalidation
     * remains authoritative before execution.
     */
    private float hardness(
            BlockState state, BlockPos pos, Map<BlockState, Float> hardnessCache) {
        Float cached = hardnessCache.get(state);
        if (cached != null) {
            return cached;
        }
        float value = state.getDestroySpeed(minecraft.level, pos);
        hardnessCache.put(state, value);
        return value;
    }

    private void recordStartDiagnostics(LocalPlayer player) {
        try {
            BlockPos foot = player.blockPosition();
            BlockPos head = foot.above();
            BlockPos below = foot.below();
            JsonObject details = new JsonObject();
            details.addProperty("player_block_x", foot.getX());
            details.addProperty("player_block_y", foot.getY());
            details.addProperty("player_block_z", foot.getZ());
            details.addProperty("player_x", player.getX());
            details.addProperty("player_y", player.getY());
            details.addProperty("player_z", player.getZ());
            details.addProperty("on_ground", player.onGround());
            addBlockDetails(details, "foot", foot);
            addBlockDetails(details, "head", head);
            addBlockDetails(details, "below", below);
            details.addProperty("in_water", player.isInWater());
            details.addProperty("in_lava", player.isInLava());
            diagnostics.record(null, "navigation_start", details);
        } catch (Throwable ignored) {
            // Diagnostics must not affect navigation.
        }
    }

    private void addBlockDetails(JsonObject details, String prefix, BlockPos pos) {
        BlockState state = minecraft.level.getBlockState(pos);
        details.addProperty(prefix + "_block_id", idOf(state));
        details.addProperty(
                prefix + "_collision",
                state.getCollisionShape(minecraft.level, pos).toString());
        details.addProperty(prefix + "_water", state.getFluidState().is(FluidTags.WATER));
        details.addProperty(prefix + "_lava", state.getFluidState().is(FluidTags.LAVA));
    }

    @Override
    public NavPlayerState playerState() throws ClientException {
        return playerStateOf(requirePlayer());
    }

    @Override
    public String cancellationReason() {
        return cancellationReason(false);
    }

    /**
     * M2b2 context-aware cancellation. Only the v2 engine with
     * {@code allow_water=true} passes {@code allowWater=true}; v1 and the
     * default {@link #cancellationReason()} keep cancelling in water. Lava is
     * always terminal.
     */
    @Override
    public String cancellationReason(boolean allowWater) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return "disconnected";
        }
        if (minecraft.screen != null) {
            return "screen_open";
        }
        if (minecraft.isPaused()) {
            return "paused";
        }
        if (minecraft.options.autoJump().get()) {
            return "auto_jump_enabled";
        }
        if (player.isPassenger()) {
            return "vehicle";
        }
        if (player.getAbilities().flying || player.isFallFlying()) {
            return "flying";
        }
        String hazard = hazardReason(player.isInWater(), player.isInLava(), allowWater);
        if (hazard != null) {
            return hazard;
        }
        if (player.isDeadOrDying()) {
            return "dead";
        }
        if (player.isSpectator()) {
            return "spectator";
        }
        if (minecraft.options.keyUp.isDown()
                || minecraft.options.keyDown.isDown()
                || minecraft.options.keyLeft.isDown()
                || minecraft.options.keyRight.isDown()
                || minecraft.options.keyJump.isDown()
                || minecraft.options.keySprint.isDown()
                || minecraft.options.keyShift.isDown()) {
            return "owner_input";
        }
        return null;
    }

    /**
     * Pure water/lava cancellation rule. Water is terminal unless the v2 engine
     * explicitly allows swimming; lava is always terminal. Package-visible so
     * the rule can be tested without bootstrapping a client.
     */
    static String hazardReason(boolean inWater, boolean inLava, boolean allowWater) {
        if (inWater && !allowWater) {
            return "water";
        }
        if (inLava) {
            return "lava";
        }
        return null;
    }

    @Override
    public dev.silian.client.nav.NavPlayer navPlayer() throws ClientException {
        LocalPlayer player = requirePlayer();
        return new ClientNavPlayer(
                player.getX(),
                player.getY(),
                player.getZ(),
                player.onGround(),
                player.isInWater(),
                player.isInLava(),
                player.isSprinting(),
                player.isDeadOrDying(),
                minecraft.screen != null);
    }

    @Override
    public boolean horizontalCollision() {
        LocalPlayer player = minecraft.player;
        return player != null && player.horizontalCollision;
    }

    @Override
    public void applyInput(float forward, float left, boolean jumping) {
        applyInput(forward, left, jumping, false);
    }

    /**
     * v2 input writes the same navigation-owned fields as v1 plus the sprint
     * key intent. autoJump stays owned by the owner; navigation is cancelled
     * while it is enabled, so this method never enables it.
     */
    @Override
    public void applyInput(float forward, float left, boolean jumping, boolean sprint) {
        applyInput(forward, left, jumping, sprint, false);
    }

    /**
     * B4a live input with sneak. {@code input.shiftKeyDown} is the client
     * {@code isShiftKeyDown()} source and also enables vanilla edge protection
     * while the v2 backplace executor backs away from the gap; the entity shift
     * flag is kept in sync for pose/animation. All other keys are written as
     * before.
     */
    @Override
    public void applyInput(
            float forward, float left, boolean jumping, boolean sprint, boolean sneak) {
        LocalPlayer player = minecraft.player;
        if (player == null || player.input == null) {
            return;
        }
        Input input = player.input;
        input.up = forward > 0.0F;
        input.down = forward < 0.0F;
        input.left = left > 0.0F;
        input.right = left < 0.0F;
        input.forwardImpulse = clamp(forward);
        input.leftImpulse = clamp(left);
        input.jumping = jumping;
        input.shiftKeyDown = sneak;
        player.xxa = input.leftImpulse;
        player.zza = input.forwardImpulse;
        player.setJumping(jumping);
        player.setSprinting(sprint);
        player.setShiftKeyDown(sneak);
    }

    @Override
    public void lookToward(double x, double y, double z) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return;
        }
        // Never fight an owner screen or any condition that is about to cancel
        // navigation (owner input, paused, hazard, ...).
        if (minecraft.screen != null || cancellationReason() != null) {
            return;
        }
        Vec3 eye = player.getEyePosition();
        double dx = x - eye.x;
        double dz = z - eye.z;
        if (dx * dx + dz * dz < 1.0e-4) {
            // Looking straight up/down at a point under the player is undefined
            // and only produces a vertical snap; keep the current view.
            return;
        }
        double desiredYaw = PlayerAim.yawTo(eye.x, eye.y, eye.z, x, y, z);
        double desiredPitch = PlayerAim.pitchTo(eye.x, eye.y, eye.z, x, y, z);
        float yaw = PlayerAim.turnYaw(player.getYRot(), desiredYaw);
        float pitch = PlayerAim.turnPitch(player.getXRot(), desiredPitch);
        if (yaw == player.getYRot() && pitch == player.getXRot()) {
            return;
        }
        player.absRotateTo(yaw, pitch);
        player.setYHeadRot(yaw);
        player.setYBodyRot(yaw);
        player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround()));
    }

    @Override
    public void clearInput() {
        LocalPlayer player = minecraft.player;
        if (player == null || player.input == null) {
            return;
        }
        Input input = player.input;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.forwardImpulse = 0.0F;
        input.leftImpulse = 0.0F;
        input.jumping = false;
        input.shiftKeyDown = false;
        player.xxa = 0.0F;
        player.zza = 0.0F;
        player.setJumping(false);
        player.setSprinting(false);
        player.setShiftKeyDown(false);
    }

    @Override
    public boolean targetPresent(TreeTarget target) {
        if (target == null || !"tree".equals(target.kind())) {
            return target != null;
        }
        if (minecraft.level == null) {
            return false;
        }
        BlockState state = minecraft.level.getBlockState(
                new BlockPos(target.trunkX(), target.trunkY(), target.trunkZ()));
        return state.is(BlockTags.LOGS) || NavBlockId.isLog(idOf(state));
    }

    private LocalPlayer requirePlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        return player;
    }

    private NavPlayerState playerStateOf(LocalPlayer player) {
        BlockPos foot = player.blockPosition();
        return new NavPlayerState(
                player.getX(),
                player.getY(),
                player.getZ(),
                player.getYRot(),
                player.getXRot(),
                player.onGround(),
                foot.getX(),
                foot.getY(),
                foot.getZ(),
                player.isInWater(),
                player.onClimbable());
    }

    private NavBlockKind classify(BlockState state, BlockPos pos) {
        return classify(state, minecraft.level, pos);
    }

    /**
     * Classifies one block state for the immutable snapshot. Waterlogged blocks
     * with a collision shape become {@link NavBlockKind#WATER_SOLID} instead of
     * {@link NavBlockKind#WATER}, so the M2 adapter never mistakes a stair,
     * slab, chest or mangrove root for swimmable water. For v1 every predicate
     * of {@code WATER_SOLID} matches {@code WATER}, preserving existing
     * navigation/scene behaviour.
     *
     * <p>Package-visible and static so the classification can be reused and the
     * pure {@link #fluidKind(boolean, boolean, boolean)} rule can be tested
     * without bootstrapping NeoForge or starting a client.
     */
    static NavBlockKind classify(BlockState state, BlockGetter level, BlockPos pos) {
        return classify(state, level, pos, blockIdFacts(state));
    }

    private static NavBlockKind classify(
            BlockState state, BlockGetter level, BlockPos pos, BlockIdFacts idFacts) {
        VoxelShape collision = state.getCollisionShape(level, pos);
        boolean water = state.getFluidState().is(FluidTags.WATER) || state.is(Blocks.WATER);
        boolean lava = state.getFluidState().is(FluidTags.LAVA) || state.is(Blocks.LAVA);
        NavBlockKind fluid = fluidKind(water, lava, collision.isEmpty());
        if (fluid != null) {
            return fluid;
        }
        if (state.is(BlockTags.FIRE)) {
            return NavBlockKind.FIRE;
        }
        if (state.is(Blocks.CACTUS)) {
            return NavBlockKind.CACTUS;
        }
        if (state.is(Blocks.POWDER_SNOW)) {
            return NavBlockKind.POWDER_SNOW;
        }
        if (state.is(BlockTags.LOGS)
                || (idFacts.log() && state.isCollisionShapeFullBlock(level, pos))) {
            return NavBlockKind.LOG;
        }
        if (state.is(BlockTags.LEAVES) || idFacts.leaves()) {
            return NavBlockKind.LEAVES;
        }
        if (state.isAir()) {
            return NavBlockKind.AIR;
        }
        if (collision.isEmpty()) {
            return NavBlockKind.PASSABLE;
        }
        return state.isCollisionShapeFullBlock(level, pos)
                ? NavBlockKind.SOLID
                : NavBlockKind.OBSTACLE;
    }

    /**
     * Pure fluid-classification rule used by {@link #classify}. Water with a
     * collision shape (waterlogged stairs, slabs, mangrove roots, ...) is
     * {@code WATER_SOLID}, not swimmable {@code WATER}; lava is always
     * {@code LAVA}. Returns {@code null} for a non-fluid block.
     */
    static NavBlockKind fluidKind(boolean water, boolean lava, boolean emptyCollision) {
        if (water) {
            return emptyCollision ? NavBlockKind.WATER : NavBlockKind.WATER_SOLID;
        }
        if (lava) {
            return NavBlockKind.LAVA;
        }
        return null;
    }

    private static BlockIdFacts blockIdFacts(BlockState state) {
        return BLOCK_ID_FACTS.computeIfAbsent(state.getBlock(), block -> {
            String id = BuiltInRegistries.BLOCK.getKey(block).toString();
            return new BlockIdFacts(id, NavBlockId.isLog(id), NavBlockId.isLeaves(id));
        });
    }

    private static String idOf(BlockState state) {
        return blockIdFacts(state).id();
    }

    private static float clamp(float value) {
        if (value > 1.0F) {
            return 1.0F;
        }
        if (value < -1.0F) {
            return -1.0F;
        }
        return value;
    }
}
