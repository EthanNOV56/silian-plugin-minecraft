package dev.silian.client;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class MinecraftGatherBody implements BreakBody, PickupBody {
    private final Minecraft minecraft;
    private final MinecraftNavBody navBody;
    private final NavigationController navigation;
    private final MinecraftBlockBreaker breaker;

    MinecraftGatherBody(Minecraft minecraft, MinecraftNavBody navBody, NavigationController navigation) {
        this.minecraft = minecraft;
        this.navBody = navBody;
        this.navigation = navigation;
        this.breaker = new MinecraftBlockBreaker(minecraft);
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
        return navBody.captureSnapshot(maxDistance);
    }

    @Override
    public NavPlayerState playerState() throws ClientException {
        return navBody.playerState();
    }

    @Override
    public String cancellationReason() {
        if (minecraft.options.keyAttack.isDown()) {
            return "owner_input";
        }
        return navBody.cancellationReason();
    }

    @Override
    public String hazardReason() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return "disconnected";
        }
        String survival =
                SurvivalHazardPolicy.hazardReason(
                        player.getHealth(), player.getMaxHealth(), player.hurtTime);
        if (survival != null) {
            return survival;
        }
        if (!minecraft.level
                .getEntitiesOfClass(Monster.class, player.getBoundingBox().inflate(6.0), Monster::isAlive)
                .isEmpty()) {
            return "monster_nearby";
        }
        if (player.isInWater() || player.isInLava()) {
            return "dangerous";
        }
        return null;
    }

    @Override
    public double blockInteractionRange() {
        LocalPlayer player = minecraft.player;
        return player == null ? 0.0 : player.blockInteractionRange();
    }

    @Override
    public GatherTool selectTool(GatherBlock block) throws ClientException {
        LocalPlayer player = requirePlayer();
        BlockState state = stateAt(block);
        boolean requiresTool = state.requiresCorrectToolForDrops();
        List<GatherTool> tools = new ArrayList<>();
        GatherTool hand = null;
        GatherTool selectedFallback = null;
        int selectedSlot = player.getInventory().selected;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (slot == selectedSlot) {
                // Even a non-tool item in the selected slot breaks leaves by
                // hand speed.  A full hotbar must not become no_empty_slot.
                selectedFallback = GatherTool.empty(slot);
            }
            if (stack.isEmpty()) {
                if (hand == null) {
                    hand = GatherTool.empty(slot);
                }
                continue;
            }
            if (!stack.isCorrectToolForDrops(state)) {
                continue;
            }
            int maxDamage = stack.getMaxDamage();
            int remaining = maxDamage > 0 ? maxDamage - stack.getDamageValue() : Integer.MAX_VALUE;
            tools.add(new GatherTool(
                    slot,
                    BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                    stack.getDestroySpeed(state),
                    remaining,
                    false));
        }
        if (hand == null) {
            hand = selectedFallback;
        }
        GatherToolSelector.Selection selection =
                GatherToolSelector.select(tools, requiresTool ? null : hand, requiresTool);
        if (!selection.success()) {
            throw new ClientException(409, selection.error(), "No usable gather tool: " + selection.error());
        }
        GatherTool tool = selection.tool();
        if (tool.slot() != player.getInventory().selected) {
            player.getInventory().selected = tool.slot();
            player.connection.send(new ServerboundSetCarriedItemPacket(tool.slot()));
        }
        return tool;
    }

    @Override
    public String blockIdAt(GatherBlock block) throws ClientException {
        if (minecraft.level == null) {
            return null;
        }
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            return null;
        }
        return BuiltInRegistries.BLOCK
                .getKey(minecraft.level.getBlockState(pos).getBlock())
                .toString();
    }

    @Override
    public float destroySpeed(GatherBlock block) throws ClientException {
        requirePlayer();
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            throw new ClientException(409, "chunk_unloaded", "The target chunk is no longer loaded");
        }
        return minecraft.level.getBlockState(pos).getDestroySpeed(minecraft.level, pos);
    }

    @Override
    public double distanceFromEye(GatherBlock block) throws ClientException {
        LocalPlayer player = requirePlayer();
        return player.getEyePosition().distanceTo(Vec3.atCenterOf(positionOf(block)));
    }

    @Override
    public boolean hazardAdjacent(GatherBlock block) throws ClientException {
        requirePlayer();
        BlockPos pos = positionOf(block);
        for (Direction direction : Direction.values()) {
            BlockPos neighbour = pos.relative(direction);
            if (!minecraft.level.isLoaded(neighbour)) {
                continue;
            }
            String id = BuiltInRegistries.BLOCK
                    .getKey(minecraft.level.getBlockState(neighbour).getBlock())
                    .toString();
            if (id.contains("lava") || id.contains("fire")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Read-only reach query for the L2 primitive. It captures a small
     * target-centred snapshot and lets the pure planner choose a stand and an
     * exposed face. That chosen stand/face is then clipped from the stand's
     * eye height to the face centre against the real level; a miss, a wall or
     * any other block rejects the plan with {@code not_visible}. Exposed is not
     * visible: this closes the old "break through a wall because a face touches
     * air" hole. Aiming still happens later in the break session for a natural
     * first-person view. No navigation, break session, inventory or input state
     * is touched.
     */
    BlockReachResult blockReach(
            String expectedBlock, int x, int y, int z, boolean checkReturn) throws ClientException {
        requirePlayer();
        GatherBlock target = new GatherBlock(x, y, z);
        BlockPos pos = positionOf(target);
        NavSnapshot snapshot = navBody.captureBlockReachSnapshot(x, y, z);
        NavWorldSnapshot world = snapshot.world();
        boolean unbreakable = false;
        NavBlockKind kind = world.kindAt(x, y, z);
        if (world.isWithin(x, y, z) && kind != NavBlockKind.UNLOADED && kind != NavBlockKind.AIR) {
            BlockState state = minecraft.level.getBlockState(pos);
            unbreakable = state.getDestroySpeed(minecraft.level, pos) < 0.0F;
        }
        BlockReachResult result = BlockReachPlanner.plan(
                world,
                snapshot.player(),
                target,
                expectedBlock,
                BreakController.reachFor(blockInteractionRange()),
                unbreakable,
                checkReturn);
        if (!result.reachable() || result.stand() == null || result.face() == null) {
            return result;
        }
        // The pure planner cannot clip; the live boundary owns visibility. Do
        // not fabricate a different stand: an occluded planned stand/face is a
        // soft not_visible result and L1 must re-plan instead of x-ray mining.
        if (!standHasLineOfSight(result.stand(), pos, result.face())) {
            return BlockReachResult.unreachable(expectedBlock, target, "not_visible");
        }
        return result;
    }

    /**
     * Read-only stand lookup for {@code views.stand}. The snapshot is the
     * bounded point search cube (plus the player foot when {@code check_return}
     * runs); the pure {@link StandFinder} then chooses the nearest
     * original-world stand and optionally checks the return BFS. No target is
     * removed, no navigation/input/inventory is touched.
     */
    StandView standView(StatusQuery.Stand spec) throws ClientException {
        NavPlayerState player = navBody.playerState();
        StandFinder.SearchBox box = StandFinder.searchBox(player, spec);
        if (box == null) {
            return StandView.outOfRange();
        }
        NavSnapshot snapshot = navBody.captureStandSnapshot(box);
        return StandFinder.plan(snapshot.world(), snapshot.player(), spec);
    }

    /**
     * Multi-target reach: one scene-cube capture, bounded requested-point
     * enumeration and per-point reach planning, ranked by
     * {@link ReachCandidatesPlanner}. Every candidate stand/face is clipped
     * from the stand's eye height (foot + 1.62) to the face centre against the
     * real level; an occluded candidate is reported as {@code not_visible} and
     * filtered before ranking/truncation. An exposed face that merely touches
     * air is not automatically visible. No target is broken, no navigation or
     * input is started, and the real world/snapshot is never modified.
     */
    ReachCandidatesResult blockReachCandidates(
            List<String> targetIds,
            int maxCandidates,
            boolean checkReturn,
            String direction,
            double maxWalk)
            throws ClientException {
        requirePlayer();
        NavSnapshot snapshot = navBody.captureSceneCube(SceneProbe.DEFAULT_PERCEPTION_SIZE);
        return ReachCandidatesPlanner.plan(
                snapshot,
                targetIds,
                maxCandidates,
                checkReturn,
                BreakController.reachFor(blockInteractionRange()),
                target -> {
                    BlockPos pos = positionOf(target);
                    if (minecraft.level == null || !minecraft.level.isLoaded(pos)) {
                        return true;
                    }
                    BlockState state = minecraft.level.getBlockState(pos);
                    return state.getDestroySpeed(minecraft.level, pos) < 0.0F;
                },
                direction,
                maxWalk,
                candidate -> standHasLineOfSight(
                        candidate.stand(),
                        new BlockPos(candidate.x(), candidate.y(), candidate.z()),
                        candidate.face()));
    }

    /**
     * Live mining visibility gate for the break primitive. The ray starts at
     * the current player's eye and ends just inside the requested target face;
     * it uses {@code ClipContext.Block.OUTLINE} with fluids ignored (via
     * {@link BlockSight}) so walls, partial block shapes and other blocks are
     * respected. Only a hit on the target block counts as visible. This is not
     * an entity/attack ray: the player's own body and other entities are not
     * considered.
     */
    @Override
    public boolean hasLineOfSight(GatherBlock block, Direction face) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || block == null || face == null) {
            return false;
        }
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            return false;
        }
        return BlockSight.hasLineOfSight(minecraft.level, player, faceCenter(pos, face), pos);
    }

    /**
     * Visibility from a hypothetical reach stand. The eye is the stand's foot
     * position plus the shared {@link BlockReachPlanner#EYE_HEIGHT}; the real
     * player is still the clip viewer so vanilla outline semantics stay the
     * same. Used only by the read-only {@code views.reach} planning paths.
     */
    private boolean standHasLineOfSight(NavPoint stand, BlockPos pos, Direction face) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || stand == null || pos == null || face == null) {
            return false;
        }
        if (!minecraft.level.isLoaded(pos)) {
            return false;
        }
        Vec3 eye = new Vec3(
                stand.x() + 0.5, stand.y() + BlockReachPlanner.EYE_HEIGHT, stand.z() + 0.5);
        return BlockSight.hasLineOfSight(minecraft.level, player, eye, faceCenter(pos, face), pos);
    }

    @Override
    public List<Direction> exposedFaces(GatherBlock block) throws ClientException {
        LocalPlayer player = requirePlayer();
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            throw new ClientException(409, "chunk_unloaded", "The target chunk is no longer loaded");
        }
        Vec3 eye = player.getEyePosition();
        List<Direction> faces = new ArrayList<>(6);
        for (Direction direction : Direction.values()) {
            if (isOpenCell(pos.relative(direction))) {
                faces.add(direction);
            }
        }
        faces.sort(Comparator.comparingDouble(
                        (Direction direction) -> eye.distanceToSqr(faceCenter(pos, direction)))
                .thenComparing(direction -> direction.name()));
        return List.copyOf(faces);
    }

    @Override
    public Direction bestFace(GatherBlock block, boolean requireExposed) throws ClientException {
        List<Direction> exposed = exposedFaces(block);
        if (!exposed.isEmpty()) {
            return exposed.get(0);
        }
        if (requireExposed) {
            return null;
        }
        LocalPlayer player = requirePlayer();
        BlockPos pos = positionOf(block);
        Vec3 eye = player.getEyePosition();
        Direction best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (Direction direction : Direction.values()) {
            double distance = eye.distanceToSqr(faceCenter(pos, direction));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = direction;
            }
        }
        return best;
    }

    @Override
    public void aimAt(GatherBlock block, Direction face) throws ClientException {
        LocalPlayer player = requirePlayer();
        Vec3 target = faceCenter(positionOf(block), face);
        Vec3 eye = player.getEyePosition();
        double desiredYaw = PlayerAim.yawTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        double desiredPitch = PlayerAim.pitchTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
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
    public boolean aimReady(GatherBlock block, Direction face) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return false;
        }
        Vec3 target = faceCenter(positionOf(block), face);
        Vec3 eye = player.getEyePosition();
        double desiredYaw = PlayerAim.yawTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        double desiredPitch = PlayerAim.pitchTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        return PlayerAim.aimed(player.getYRot(), player.getXRot(), desiredYaw, desiredPitch);
    }

    @Override
    public double aimErrorDegrees(GatherBlock block, Direction face) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return 180.0;
        }
        Vec3 target = faceCenter(positionOf(block), face);
        Vec3 eye = player.getEyePosition();
        double desiredYaw = PlayerAim.yawTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        double desiredPitch = PlayerAim.pitchTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        return PlayerAim.errorDegrees(player.getYRot(), player.getXRot(), desiredYaw, desiredPitch);
    }

    @Override
    public void startBreak(GatherBlock block, Direction face) {
        breaker.send(GatherBreakAction.START, block, face);
    }

    @Override
    public void stopBreak(GatherBlock block, Direction face) {
        breaker.send(GatherBreakAction.STOP, block, face);
    }

    @Override
    public void abortBreak(GatherBlock block, Direction face) {
        breaker.send(GatherBreakAction.ABORT, block, face);
    }

    @Override
    public void swing(GatherBlock block) {
        breaker.send(GatherBreakAction.SWING, block, null);
    }

    @Override
    public void showBreakProgress(GatherBlock block, int stage) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return;
        }
        minecraft.level.destroyBlockProgress(
                player.getId(), positionOf(block), Math.max(0, Math.min(9, stage)));
    }

    @Override
    public void clearBreakProgress(GatherBlock block) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return;
        }
        minecraft.level.destroyBlockProgress(player.getId(), positionOf(block), -1);
    }

    @Override
    public boolean isAir(GatherBlock block) throws ClientException {
        BlockPos pos = positionOf(block);
        if (minecraft.level == null || !minecraft.level.isLoaded(pos)) {
            throw new ClientException(409, "chunk_unloaded", "The target chunk is no longer loaded");
        }
        return minecraft.level.getBlockState(pos).isAir();
    }

    @Override
    public int breakTicks(GatherBlock block, GatherTool tool) {
        BlockPos pos = positionOf(block);
        BlockState state = minecraft.level.getBlockState(pos);
        float hardness = state.getDestroySpeed(minecraft.level, pos);
        if (hardness < 0.0F) {
            return 10_000;
        }
        float speed = tool == null || tool.empty() ? 1.0F : Math.max(1.0F, tool.speed());
        return Math.max(1, (int) Math.ceil(hardness * 30.0F / speed));
    }

    @Override
    public List<UUID> scanDrops(List<GatherBlock> blocks, Set<String> dropItemIds) throws ClientException {
        if (minecraft.level == null) {
            throw new ClientException(409, "chunk_unloaded", "No level");
        }
        List<UUID> result = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (GatherBlock block : blocks) {
            AABB area = new AABB(
                    block.x() - 3.0, block.y() - 3.0, block.z() - 3.0,
                    block.x() + 4.0, block.y() + 4.0, block.z() + 4.0);
            collectDrops(area, dropItemIds, seen, result);
        }
        return result;
    }

    @Override
    public List<UUID> scanDropsNear(Set<String> dropItemIds, double radius) throws ClientException {
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null) {
            throw new ClientException(409, "chunk_unloaded", "No level");
        }
        List<UUID> result = new ArrayList<>();
        collectDrops(player.getBoundingBox().inflate(radius), dropItemIds, new HashSet<>(), result);
        return result;
    }

    @Override
    public List<UUID> scanDropsNear(String filter, double radius) throws ClientException {
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null) {
            throw new ClientException(409, "chunk_unloaded", "No level");
        }
        List<UUID> result = new ArrayList<>();
        Set<String> filterIds = filter == null ? null : Set.of(filter);
        collectDrops(player.getBoundingBox().inflate(radius), filterIds, new HashSet<>(), result);
        return result;
    }

    /**
     * Read-only nearby-drop scan used by {@code POST /v1/status} views.drops.
     * It mirrors {@link #scanDropsNear(String, double)} but returns only the
     * data the status view may expose (no UUID or entity reference) and
     * captures one client snapshot for every requested stand. Items are sorted
     * by distance, then coordinates, so truncation is stable. Optional
     * {@code check_return} adds the bounded return-path fact per item on the
     * same snapshot (no virtual block removal).
     */
    DropScan scanDrops(List<String> filter, double radius, int limit, boolean checkReturn)
            throws ClientException {
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null) {
            throw new ClientException(
                    409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        List<ItemEntity> matches = new ArrayList<>();
        for (ItemEntity item : minecraft.level.getEntitiesOfClass(
                ItemEntity.class, player.getBoundingBox().inflate(radius))) {
            if (item.getItem().isEmpty()) {
                continue;
            }
            String itemId = itemId(item);
            if (filter != null && !filter.contains(itemId)) {
                continue;
            }
            matches.add(item);
        }
        matches.sort(Comparator.comparingDouble((ItemEntity item) -> item.distanceToSqr(player))
                .thenComparingDouble(ItemEntity::getX)
                .thenComparingDouble(ItemEntity::getY)
                .thenComparingDouble(ItemEntity::getZ)
                .thenComparing(item -> item.getUUID().toString()));
        boolean truncated = matches.size() > limit;
        List<ItemEntity> selected =
                truncated ? new ArrayList<>(matches.subList(0, limit)) : matches;
        if (selected.isEmpty()) {
            return new DropScan(List.of(), truncated);
        }
        NavSnapshot snapshot = navBody.captureSnapshot(24);
        List<DropScanPlanner.Drop> drops = new ArrayList<>(selected.size());
        for (ItemEntity item : selected) {
            drops.add(new DropScanPlanner.Drop(
                    itemId(item),
                    item.getItem().getCount(),
                    item.getX(),
                    item.getY(),
                    item.getZ()));
        }
        List<DropsView.Item> items = DropScanPlanner.annotate(
                snapshot.world(), snapshot.player(), drops, radius, checkReturn);
        return new DropScan(items, truncated);
    }

    /**
     * Read-only pickup-candidate scan for {@code views.pickup_candidates}. One
     * bounded item scan plus one navigation snapshot for the returned items;
     * no player input, navigation, click or inventory mutation happens here.
     * The existing stand planner provides the walkable stand; capacity facts
     * come from the same rules the pickup primitive uses.
     */
    PickupCandidatesView pickupCandidates(List<String> filter, double radius, int limit)
            throws ClientException {
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null) {
            throw new ClientException(
                    409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        List<ItemEntity> matches = new ArrayList<>();
        for (ItemEntity item : minecraft.level.getEntitiesOfClass(
                ItemEntity.class, player.getBoundingBox().inflate(radius))) {
            if (item.getItem().isEmpty()) {
                continue;
            }
            String id = itemId(item);
            if (filter != null && !filter.contains(id)) {
                continue;
            }
            matches.add(item);
        }
        matches.sort(Comparator.comparingDouble((ItemEntity item) -> item.distanceToSqr(player))
                .thenComparingDouble(ItemEntity::getX)
                .thenComparingDouble(ItemEntity::getY)
                .thenComparingDouble(ItemEntity::getZ)
                .thenComparing(item -> item.getUUID().toString()));
        boolean truncated = matches.size() > limit;
        List<ItemEntity> selected = truncated ? new ArrayList<>(matches.subList(0, limit)) : matches;
        int freeSlots = freeInventorySlots();
        boolean inventoryFull = inventoryFull();
        if (selected.isEmpty()) {
            return PickupCandidatesView.empty(radius, filter, freeSlots, inventoryFull, false);
        }
        NavSnapshot snapshot = navBody.captureSnapshot(24);
        List<PickupCandidatesPlanner.Fact> facts = new ArrayList<>(selected.size());
        for (ItemEntity item : selected) {
            String id = itemId(item);
            boolean inRange = player.getBoundingBox()
                    .inflate(
                            GatherPickupReach.PICKUP_INFLATE_HORIZONTAL,
                            GatherPickupReach.PICKUP_INFLATE_VERTICAL,
                            GatherPickupReach.PICKUP_INFLATE_HORIZONTAL)
                    .intersects(item.getBoundingBox());
            NavPoint stand = GatherPickupPlanner.bestStand(
                    snapshot.world(),
                    snapshot.player(),
                    item.getX(),
                    item.getY(),
                    item.getZ(),
                    radius);
            facts.add(new PickupCandidatesPlanner.Fact(
                    id,
                    item.getItem().getCount(),
                    item.getX(),
                    item.getY(),
                    item.getZ(),
                    Math.sqrt(item.distanceToSqr(player)),
                    inRange,
                    canAcceptItem(id),
                    stand));
        }
        return PickupCandidatesPlanner.build(
                radius, filter, facts, freeSlots, inventoryFull, limit, truncated);
    }

    private static String itemId(ItemEntity item) {
        return BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).toString();
    }

    /**
     * Read-only nearby ore scan for {@code views.ores}. One bounded snapshot
     * with the M4b1a cell facts is captured around the player (plus the stand
     * scan halo); {@link OreFinder} then filters by the requested radius,
     * height, selector/tag list and limit. No navigation, break, pickup,
     * inventory or input state is touched.
     */
    OresView oresView(StatusQuery.Ores requested) throws ClientException {
        LocalPlayer player = requirePlayer();
        StatusQuery.Ores spec = requested == null ? new StatusQuery.Ores() : requested;
        int centerX = player.blockPosition().getX();
        int centerY = player.blockPosition().getY();
        int centerZ = player.blockPosition().getZ();
        int horizontal = (int) Math.ceil(spec.radius()) + 4;
        int minY = Math.max(minecraft.level.getMinBuildHeight(), centerY - spec.height() - 5);
        int maxY = Math.min(minecraft.level.getMaxBuildHeight() - 1, centerY + spec.height() + 3);
        if (maxY < minY) {
            maxY = minY;
        }
        NavSnapshot snapshot = navBody.captureFactsBox(
                centerX - horizontal,
                minY,
                centerZ - horizontal,
                horizontal * 2 + 1,
                maxY - minY + 1,
                horizontal * 2 + 1);
        return OreFinder.find(
                snapshot.world(),
                snapshot.player(),
                spec,
                MinecraftOreCatalog.matcher(spec.ores()),
                BreakController.reachFor(blockInteractionRange()),
                inventoryFull());
    }

    /**
     * Read-only {@code views.landmark} capture. The bounded section palette
     * scan, exploration-map component read and entity signatures run on the
     * client thread; the pure assembly in {@link LandmarkScanner} never touches
     * the world. Nothing here navigates, breaks, places or reads a seed.
     */
    LandmarkView landmarkView(StatusQuery.Landmark requested) throws ClientException {
        LocalPlayer player = requirePlayer();
        StatusQuery.Landmark spec = requested == null ? new StatusQuery.Landmark() : requested;
        Set<String> kinds = Set.copyOf(spec.kinds());
        NavPlayerState playerState = navBody.playerState();
        String dimension = minecraft.level.dimension().location().toString();
        List<LandmarkScanner.MapDecorationFact> mapDecorations =
                MinecraftLandmarkCapture.mapDecorations(player, kinds);
        MinecraftLandmarkCapture.Scan scan =
                MinecraftLandmarkCapture.scan(minecraft.level, player, kinds, spec.radius());
        List<Landmark> extras = new ArrayList<>();
        if (kinds.contains(LandmarkKind.TREE.id())) {
            Landmark tree = treeLandmark(dimension, spec.radius());
            if (tree != null) {
                extras.add(tree);
            }
        }
        if (kinds.contains(LandmarkKind.ORE.id())) {
            extras.addAll(oreLandmarks(dimension, spec));
        }
        LandmarkScanner.Result result = LandmarkScanner.scan(new LandmarkScanner.Input(
                playerState,
                spec.radius(),
                kinds,
                spec.max(),
                dimension,
                mapDecorations,
                scan.cells(),
                scan.entities(),
                extras));
        boolean scanTruncated = scan.truncated()
                || mapDecorations.size() >= MinecraftLandmarkCapture.MAX_MAP_DECORATIONS;
        return LandmarkView.from(
                spec,
                result,
                scan.chunks(),
                scan.sections(),
                scan.paletteHits(),
                scan.cells().size(),
                scan.entities().size(),
                mapDecorations.size(),
                scanTruncated);
    }

    /**
     * Tree landmarks keep the P0 {@link LandmarkFinder} rules unchanged
     * (cluster/canopy/stand/FOV/occlusion). The dense tree snapshot is capped
     * to {@link LandmarkScanner#MAX_DENSE_RADIUS}; a wider request still only
     * reports a tree P0 found inside that bound.
     */
    private Landmark treeLandmark(String dimension, double requestedRadius)
            throws ClientException {
        int radius = (int) Math.min(Math.ceil(requestedRadius), LandmarkScanner.MAX_DENSE_RADIUS);
        NavSnapshot snapshot = navBody.captureSceneSnapshot(radius);
        LandmarkFinder.TreeSearchResult found = LandmarkFinder.findTree(snapshot, radius);
        return found.target() == null
                ? null
                : LandmarkScanner.tree(found.target(), dimension, requestedRadius);
    }

    /**
     * Ore landmarks reuse the E2 {@link OresView} unchanged and convert its
     * bounded facts. The dense ore snapshot keeps the E2 radius/height caps;
     * sealed ores therefore report low confidence instead of a fake reach.
     */
    private List<Landmark> oreLandmarks(String dimension, StatusQuery.Landmark spec)
            throws ClientException {
        double radius = Math.min(spec.radius(), LandmarkScanner.MAX_ORE_RADIUS);
        int limit = Math.min(spec.max(), StatusQuery.Ores.MAX_LIMIT);
        OresView ores = oresView(new StatusQuery.Ores(
                radius, StatusQuery.Ores.MAX_HEIGHT, null, limit, false));
        return LandmarkScanner.ores(ores.items(), dimension, spec.radius());
    }

    /**
     * Read-only 1x2 tunnel geometry plan for
     * {@code POST /v1/mine/tunnel/plan}. The caller owns the direction/length;
     * this method only captures a bounded fact box around the claimed segment
     * and delegates to {@link MineTunnelPlanner}. It never starts a break,
     * navigation, placement or pickup.
     */
    MineTunnelPlan mineTunnelPlan(TunnelSpec spec) throws ClientException {
        LocalPlayer player = requirePlayer();
        int centerX = player.blockPosition().getX();
        int centerY = player.blockPosition().getY();
        int centerZ = player.blockPosition().getZ();
        int endX = centerX + spec.dx() * spec.length();
        int endZ = centerZ + spec.dz() * spec.length();
        int minX = Math.min(centerX, endX) - 4;
        int maxX = Math.max(centerX, endX) + 4;
        int minZ = Math.min(centerZ, endZ) - 4;
        int maxZ = Math.max(centerZ, endZ) + 4;
        int minY = Math.max(minecraft.level.getMinBuildHeight(), centerY - 5);
        int maxY = Math.min(minecraft.level.getMaxBuildHeight() - 1, centerY + 3);
        if (maxY < minY) {
            maxY = minY;
        }
        NavSnapshot snapshot = navBody.captureFactsBox(
                minX, minY, minZ, maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1);
        return MineTunnelPlanner.plan(
                snapshot, spec, BreakController.reachFor(blockInteractionRange()), inventoryFull());
    }

    private void collectDrops(
            AABB area, Set<String> dropItemIds, Set<UUID> seen, List<UUID> result) {
        for (ItemEntity item : minecraft.level.getEntitiesOfClass(ItemEntity.class, area)) {
            if (item.getItem().isEmpty()) {
                continue;
            }
            // A null set is the pickup wildcard (any dropped item); gather
            // always passes a concrete, non-null item-id set.
            if (dropItemIds != null) {
                String itemId = BuiltInRegistries.ITEM
                        .getKey(item.getItem().getItem())
                        .toString();
                if (!dropItemIds.contains(itemId)) {
                    continue;
                }
            }
            if (seen.add(item.getUUID())) {
                result.add(item.getUUID());
            }
        }
    }

    @Override
    public boolean dropExists(UUID uuid) {
        return findDrop(uuid) != null;
    }

    @Override
    public double dropDistance(UUID uuid) {
        ItemEntity item = findDrop(uuid);
        LocalPlayer player = minecraft.player;
        if (item == null || player == null) {
            return Double.POSITIVE_INFINITY;
        }
        return Math.sqrt(item.distanceToSqr(player));
    }

    @Override
    public boolean dropInPickupRange(UUID uuid) {
        ItemEntity item = findDrop(uuid);
        LocalPlayer player = minecraft.player;
        if (item == null || player == null) {
            return false;
        }
        return player.getBoundingBox()
                .inflate(
                        GatherPickupReach.PICKUP_INFLATE_HORIZONTAL,
                        GatherPickupReach.PICKUP_INFLATE_VERTICAL,
                        GatherPickupReach.PICKUP_INFLATE_HORIZONTAL)
                .intersects(item.getBoundingBox());
    }

    @Override
    public String dropItemId(UUID uuid) {
        ItemEntity item = findDrop(uuid);
        return item == null ? null : itemId(item);
    }

    /**
     * Whether the item can be accepted by at least one empty slot or an
     * existing non-full stack. Vanilla pickup merges partial stacks even when
     * every slot is occupied, so {@link #inventoryFull()} alone would abort a
     * legitimate pickup; unknown ids fail closed here and time out instead.
     */
    @Override
    public boolean canAcceptItem(String itemId) {
        LocalPlayer player = minecraft.player;
        if (player == null || itemId == null) {
            return false;
        }
        if (player.getInventory().getFreeSlot() != -1) {
            return true;
        }
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id == null) {
            return false;
        }
        Item item = BuiltInRegistries.ITEM.get(id);
        if (item == null || item == Items.AIR) {
            return false;
        }
        return hasMergeRoom(player.getInventory().items, item)
                || hasMergeRoom(player.getInventory().offhand, item);
    }

    @Override
    public int freeInventorySlots() {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return 0;
        }
        int free = 0;
        for (ItemStack stack : player.getInventory().items) {
            if (stack.isEmpty()) {
                free++;
            }
        }
        return free;
    }

    private static boolean hasMergeRoom(List<ItemStack> stacks, Item item) {
        for (ItemStack stack : stacks) {
            if (!stack.isEmpty() && stack.is(item) && stack.getCount() < stack.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public NavPoint safeStandNearDrop(UUID uuid, double pickupRadius) throws ClientException {
        List<NavPoint> stands = safeStandsNearDrop(uuid, pickupRadius, 1);
        return stands.isEmpty() ? null : stands.get(0);
    }

    @Override
    public List<NavPoint> safeStandsNearDrop(
            UUID uuid, double pickupRadius, int limit) throws ClientException {
        return safeStandsNearDrop(uuid, pickupRadius, limit, true);
    }

    @Override
    public List<NavPoint> safeStandsNearDrop(
            UUID uuid, double pickupRadius, int limit, boolean requirePickupReach)
            throws ClientException {
        ItemEntity item = findDrop(uuid);
        if (item == null) {
            return List.of();
        }
        NavSnapshot snapshot = navBody.captureSnapshot(24);
        return GatherPickupPlanner.bestStands(
                snapshot.world(),
                snapshot.player(),
                item.getX(),
                item.getY(),
                item.getZ(),
                pickupRadius,
                limit,
                requirePickupReach);
    }

    @Override
    public int inventoryCount() {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return 0;
        }
        int count = 0;
        for (ItemStack stack : player.getInventory().items) {
            count += stack.getCount();
        }
        return count;
    }

    @Override
    public int countItems(Set<String> itemIds) {
        LocalPlayer player = minecraft.player;
        if (player == null || itemIds.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (ItemStack stack : player.getInventory().items) {
            if (stack.isEmpty()) {
                continue;
            }
            if (itemIds.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())) {
                count += stack.getCount();
            }
        }
        for (ItemStack stack : player.getInventory().offhand) {
            if (stack.isEmpty()) {
                continue;
            }
            if (itemIds.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())) {
                count += stack.getCount();
            }
        }
        return count;
    }

    @Override
    public boolean inventoryFull() {
        LocalPlayer player = minecraft.player;
        return player != null && player.getInventory().getFreeSlot() == -1;
    }

    @Override
    public NavigationStatus navigatePoint(NavPoint point) throws ClientException {
        return navigation.start("point", 24, point);
    }

    @Override
    public NavigationStatus navigatePointExact(NavPoint point) throws ClientException {
        return navigation.start("point", 24, point, true);
    }

    @Override
    public NavigationStatus navigationStatus() {
        return navigation.status();
    }

    @Override
    public void stopNavigation() {
        navigation.stop();
    }

    @Override
    public void clearInput() {
        navBody.clearInput();
    }

    private LocalPlayer requirePlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || player.connection == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        return player;
    }

    private BlockState stateAt(GatherBlock block) throws ClientException {
        BlockPos pos = positionOf(block);
        if (minecraft.level == null || !minecraft.level.isLoaded(pos)) {
            throw new ClientException(409, "chunk_unloaded", "The target chunk is no longer loaded");
        }
        return minecraft.level.getBlockState(pos);
    }

    private boolean isOpenCell(BlockPos pos) {
        if (minecraft.level == null || !minecraft.level.isLoaded(pos)) {
            return false;
        }
        BlockState state = minecraft.level.getBlockState(pos);
        if (state.isAir()) {
            return true;
        }
        if (!state.getFluidState().isEmpty() || state.is(BlockTags.FIRE)) {
            return false;
        }
        return state.getCollisionShape(minecraft.level, pos).isEmpty();
    }

    private static Vec3 faceCenter(BlockPos pos, Direction face) {
        return new Vec3(
                pos.getX() + 0.5 + face.getStepX() * 0.5,
                pos.getY() + 0.5 + face.getStepY() * 0.5,
                pos.getZ() + 0.5 + face.getStepZ() * 0.5);
    }

    private static BlockPos positionOf(GatherBlock block) {
        return new BlockPos(block.x(), block.y(), block.z());
    }

    private ItemEntity findDrop(UUID uuid) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return null;
        }
        AABB area = player.getBoundingBox().inflate(64.0);
        for (ItemEntity item : minecraft.level.getEntitiesOfClass(ItemEntity.class, area)) {
            if (item.getUUID().equals(uuid)) {
                return item;
            }
        }
        return null;
    }
}
