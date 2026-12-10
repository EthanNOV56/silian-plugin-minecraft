package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Client-thread Minecraft implementation of the L2 place gates. Supports are
 * real adjacent faces where the requested block's placement state can survive;
 * the click uses the real support shape (so slabs/stairs are not clicked below
 * their surface). Item selection is limited to the hotbar and offhand: the
 * primitive may switch the carried hotbar slot but never moves items.
 */
final class MinecraftPlaceBody implements PlaceBody {
    private static final Set<String> DANGEROUS_BLOCKS = Set.of(
            "minecraft:lava",
            "minecraft:fire",
            "minecraft:soul_fire",
            "minecraft:tnt",
            "minecraft:water");

    private final Minecraft minecraft;
    private final MinecraftNavBody navBody;

    MinecraftPlaceBody(Minecraft minecraft, MinecraftNavBody navBody) {
        this.minecraft = minecraft;
        this.navBody = navBody;
    }


    /**
     * Read-only {@code views.place} candidate query. Support/face enumeration,
     * collision, hazard and reach are the existing {@link PlacePlanner} rules;
     * line of sight reuses {@link #hasLineOfSight(PlaceSupport)} on the real
     * support shape, and each reported candidate gets the existing
     * {@link StandFinder} stand with the target/head cells excluded (they are
     * about to be occupied). No click, input, inventory change or navigation is
     * performed.
     */
    PlaceView placeView(StatusQuery.Place spec) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (spec == null) {
            throw new ClientException(400, "invalid_fields", "views.place requires place");
        }
        if (blockFor(spec.block()) == null
                || blockFor(spec.block()) == Blocks.AIR
                || itemForBlock(spec.block()) == null) {
            throw new ClientException(400, "invalid_block", "block must be a placeable block id");
        }
        if (spec.direction() == null
                || !StatusQuery.Place.DIRECTIONS.contains(spec.direction())) {
            throw new ClientException(
                    400, "invalid_direction", "direction must be front, back, left or right");
        }
        NavSnapshot snapshot = navBody.capturePlaceSnapshot();
        double reach = PlaceController.reachFor(blockInteractionRange());
        PlaceView planned = PlaceCandidatesPlanner.plan(
                snapshot,
                spec.block(),
                spec.direction(),
                spec.maxCandidates(),
                reach,
                this::hasLineOfSight);
        Item item = itemForBlock(spec.block());
        int slot = hotbarSlot(player, item);
        PlaceView.Hotbar hotbar = new PlaceView.Hotbar(
                spec.block(),
                slot < 0 ? null : slot,
                player.getOffhandItem().is(item),
                player.getInventory().selected);
        Vec3 eye = player.getEyePosition();
        List<PlaceView.Candidate> enriched = new ArrayList<>(planned.candidates().size());
        for (PlaceView.Candidate candidate : planned.candidates()) {
            NavPoint stand = null;
            if (candidate.support() != null) {
                StatusQuery.Stand standSpec = new StatusQuery.Stand(
                        candidate.x(), candidate.y(), candidate.z(), 4, false);
                StandFinder.SearchBox box = StandFinder.searchBox(navBody.playerState(), standSpec);
                if (box != null) {
                    NavSnapshot standSnapshot = navBody.captureStandSnapshot(box);
                    stand = StandFinder.plan(
                                    standSnapshot.world(),
                                    standSnapshot.player(),
                                    standSpec,
                                    Set.of(
                                            new NavPoint(candidate.x(), candidate.y(), candidate.z()),
                                            new NavPoint(candidate.x(), candidate.y() + 1, candidate.z())))
                            .stand();
                }
            }
            PlaceView.Candidate withStand = candidate.withStand(stand);
            if (withStand.support() == null || withStand.face() == null) {
                enriched.add(withStand);
                continue;
            }
            // Aim angles are L2 geometry too: reuse the exact production
            // PlayerAim math and the real support-shape click point. They are
            // advisory planning facts; the place primitive still re-aims.
            PlaceSupport shape = supportFor(new StationPlacement(
                    withStand.support().x(),
                    withStand.support().y(),
                    withStand.support().z(),
                    withStand.face(),
                    withStand.x(),
                    withStand.y(),
                    withStand.z()));
            enriched.add(withStand.withAim(
                    PlayerAim.yawTo(eye.x, eye.y, eye.z, shape.hitX(), shape.hitY(), shape.hitZ()),
                    PlayerAim.pitchTo(
                            eye.x, eye.y, eye.z, shape.hitX(), shape.hitY(), shape.hitZ())));
        }
        return new PlaceView(
                planned.block(),
                planned.direction(),
                planned.reach(),
                hotbar,
                enriched,
                planned.truncated());
    }

    /** Real-shape click candidate for the read-only LOS clip. */
    private PlaceSupport supportFor(StationPlacement placement) {
        BlockPos base = new BlockPos(placement.baseX(), placement.baseY(), placement.baseZ());
        BlockState state = minecraft.level.getBlockState(base);
        VoxelShape shape = state.getShape(minecraft.level, base);
        Vec3 hit = facePoint(base, placement.face(), shape);
        return new PlaceSupport(
                placement.baseX(),
                placement.baseY(),
                placement.baseZ(),
                placement.face(),
                placement.x(),
                placement.y(),
                placement.z(),
                hit.x,
                hit.y,
                hit.z);
    }

    private boolean hasLineOfSight(StationPlacement placement) {
        try {
            return hasLineOfSight(supportFor(placement));
        } catch (Throwable throwable) {
            return false;
        }
    }

    @Override
    public NavPlayerState playerState() throws ClientException {
        LocalPlayer player = requirePlayer();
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
                foot.getZ());
    }

    @Override
    public String cancellationReason() {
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
        if (player.isDeadOrDying()) {
            return "dead";
        }
        if (player.isSpectator()) {
            return "spectator";
        }
        if (minecraft.options.keyUse.isDown() || minecraft.options.keyAttack.isDown()) {
            return "owner_input";
        }
        return null;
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
    public boolean isLoaded(GatherBlock block) throws ClientException {
        requirePlayer();
        return minecraft.level.isLoaded(positionOf(block));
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
    public boolean isReplaceable(GatherBlock block) throws ClientException {
        requirePlayer();
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            throw new ClientException(400, "invalid_target", "The target block is missing or not loaded");
        }
        return replaceableInPlace(pos);
    }

    /**
     * B4b context-aware replaceability: vanilla {@code BlockPlaceContext} with
     * an empty hand, evaluated on the clicked cell itself. This is what makes a
     * one-layer snow bed replaceable while layers 2..8 are not, and it keeps a
     * double plant/waterlogged cell out of the executable target set (the
     * planner already rejects those with explicit reasons).
     */
    private boolean replaceableInPlace(BlockPos pos) {
        BlockState state = minecraft.level.getBlockState(pos);
        BlockHitResult hit = new BlockHitResult(
                Vec3.atCenterOf(pos), Direction.UP, pos, false);
        BlockPlaceContext context = new BlockPlaceContext(
                minecraft.player, InteractionHand.MAIN_HAND, ItemStack.EMPTY, hit);
        return state.canBeReplaced(context);
    }

    @Override
    public boolean withinWorldBorder(GatherBlock block) throws ClientException {
        requirePlayer();
        return minecraft.level.getWorldBorder().isWithinBounds(positionOf(block));
    }

    @Override
    public boolean canPlaceAgainst(GatherBlock base) throws ClientException {
        requirePlayer();
        BlockPos pos = positionOf(base);
        if (!minecraft.level.isLoaded(pos)) {
            return false;
        }
        return MinecraftPlacementFacts.isPlaceAgainst(
                minecraft.level.getBlockState(pos), minecraft.level, pos);
    }

    /**
     * B4b live placement blocker. The target, headroom and support are mapped
     * through {@link MinecraftPlacementFacts} to the same
     * {@link PlacementRules} truth table the planner uses, so a live rejection
     * carries {@code target_fluid_source}, {@code target_block_entity},
     * {@code support_not_full_block}, {@code support_outside_world_border},
     * {@code support_fluid_source} or another stable token instead of a generic
     * failure.
     */
    @Override
    public String placementBlocker(GatherBlock target, PlaceSupport support)
            throws ClientException {
        requirePlayer();
        BlockPos targetPos = positionOf(target);
        if (!minecraft.level.isLoaded(targetPos)) {
            return PlacementRules.TARGET_UNLOADED;
        }
        String targetReason = PlacementRules.targetRejection(
                cellFacts(targetPos, replaceableInPlace(targetPos)));
        if (targetReason != null) {
            return targetReason;
        }
        BlockPos above = targetPos.above();
        String aboveReason = PlacementRules.headroomRejection(
                cellFacts(above, replaceableInPlace(above)));
        if (aboveReason != null) {
            return aboveReason;
        }
        if (support != null) {
            String supportReason = PlacementRules.supportRejection(
                    cellFacts(new BlockPos(support.baseX(), support.baseY(), support.baseZ()), false));
            if (supportReason != null) {
                return supportReason;
            }
        }
        for (Direction direction : Direction.values()) {
            String fluidReason = PlacementRules.fluidRejection(
                    cellFacts(targetPos.relative(direction), false));
            if (fluidReason != null) {
                return fluidReason;
            }
        }
        return null;
    }

    private PlacementRules.CellFacts cellFacts(BlockPos pos, boolean replaceable) {
        if (!minecraft.level.isLoaded(pos)) {
            return PlacementRules.CellFacts.unloaded();
        }
        var border = minecraft.level.getWorldBorder();
        boolean outside = !border.isWithinBounds(pos);
        boolean margin = !outside && !MinecraftPlacementFacts.supportInsideBorder(
                border.getMinX(), border.getMaxX(), border.getMinZ(), border.getMaxZ(),
                pos.getX(), pos.getZ());
        return MinecraftPlacementFacts.cellFacts(
                minecraft.level.getBlockState(pos),
                minecraft.level,
                pos,
                outside,
                margin,
                replaceable);
    }

    @Override
    public boolean isPlaceableBlock(String blockId) throws ClientException {
        return itemForBlock(blockId) != null;
    }

    @Override
    public boolean itemAvailable(String blockId) throws ClientException {
        LocalPlayer player = requirePlayer();
        Item item = itemForBlock(blockId);
        if (item == null) {
            return false;
        }
        for (int slot = 0; slot < 9; slot++) {
            if (player.getInventory().getItem(slot).is(item)) {
                return true;
            }
        }
        return player.getOffhandItem().is(item);
    }

    @Override
    public List<PlaceSupport> supports(GatherBlock target, String blockId) throws ClientException {
        LocalPlayer player = requirePlayer();
        Block block = blockFor(blockId);
        Item item = itemForBlock(blockId);
        if (block == null || item == null) {
            return List.of();
        }
        BlockPos targetPos = positionOf(target);
        ItemStack stack = new ItemStack(item);
        List<PlaceSupport> result = new ArrayList<>(6);
        for (Direction direction : Direction.values()) {
            BlockPos base = targetPos.relative(direction);
            Direction face = direction.getOpposite();
            if (!minecraft.level.isLoaded(base)) {
                continue;
            }
            BlockState baseState = minecraft.level.getBlockState(base);
            if (baseState.isAir()) {
                continue;
            }
            // Do not click container-like supports: the use-item-on would open
            // their UI instead of placing the requested block.
            if (baseState.getMenuProvider(minecraft.level, base) != null) {
                continue;
            }
            VoxelShape shape = baseState.getShape(minecraft.level, base);
            if (shape.isEmpty()) {
                continue;
            }
            Vec3 hit = facePoint(base, face, shape);
            BlockHitResult hitResult = new BlockHitResult(hit, face, base, false);
            BlockPlaceContext context =
                    new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hitResult);
            // A replaceable support would be replaced itself instead of the
            // requested target cell.
            if (!context.getClickedPos().equals(targetPos)) {
                continue;
            }
            if (baseState.canBeReplaced(context)) {
                continue;
            }
            BlockState placed = block.getStateForPlacement(context);
            if (placed == null || placed.getBlock() != block) {
                continue;
            }
            if (!placed.canSurvive(minecraft.level, targetPos)) {
                continue;
            }
            result.add(new PlaceSupport(
                    base.getX(),
                    base.getY(),
                    base.getZ(),
                    face,
                    target.x(),
                    target.y(),
                    target.z(),
                    hit.x,
                    hit.y,
                    hit.z));
        }
        result.sort(Comparator.comparingDouble(this::eyeDistance)
                .thenComparing(candidate -> candidate.face() != Direction.UP));
        return List.copyOf(result);
    }

    @Override
    public boolean entityCollision(GatherBlock block) throws ClientException {
        requirePlayer();
        AABB box = new AABB(
                block.x(), block.y(), block.z(), block.x() + 1.0, block.y() + 1.0, block.z() + 1.0);
        for (Entity entity : minecraft.level.getEntities((Entity) null, box)) {
            if (!entity.isRemoved()
                    && entity.blocksBuilding
                    && entity.getBoundingBox().intersects(box)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean hazardNear(GatherBlock target, PlaceSupport support) throws ClientException {
        requirePlayer();
        BlockPos pos = positionOf(target);
        if (dangerousAt(pos)) {
            return true;
        }
        for (Direction direction : Direction.values()) {
            if (dangerousAt(pos.relative(direction))) {
                return true;
            }
        }
        if (support != null) {
            BlockPos base = new BlockPos(support.baseX(), support.baseY(), support.baseZ());
            for (Direction direction : Direction.values()) {
                BlockPos neighbour = base.relative(direction);
                if (!neighbour.equals(pos) && dangerousAt(neighbour)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public double distanceFromEye(PlaceSupport support) throws ClientException {
        LocalPlayer player = requirePlayer();
        return player.getEyePosition()
                .distanceTo(new Vec3(support.hitX(), support.hitY(), support.hitZ()));
    }

    @Override
    public boolean hasLineOfSight(PlaceSupport support) throws ClientException {
        LocalPlayer player = requirePlayer();
        Vec3 click = new Vec3(support.hitX(), support.hitY(), support.hitZ());
        HitResult hit = minecraft.level.clip(new ClipContext(
                player.getEyePosition(), click, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (!(hit instanceof BlockHitResult blockHit)) {
            return false;
        }
        // A replaceable block in the target cell (grass, snow, fluid) may be
        // the first outline hit; both the support and the target cell count.
        return blockHit.getBlockPos().equals(new BlockPos(support.baseX(), support.baseY(), support.baseZ()))
                || blockHit.getBlockPos().equals(new BlockPos(support.x(), support.y(), support.z()));
    }

    @Override
    public double blockInteractionRange() {
        LocalPlayer player = minecraft.player;
        return player == null ? 0.0 : player.blockInteractionRange();
    }

    @Override
    public boolean aim(PlaceSupport support) throws ClientException {
        LocalPlayer player = requirePlayer();
        Vec3 target = new Vec3(support.hitX(), support.hitY(), support.hitZ());
        Vec3 eye = player.getEyePosition();
        double desiredYaw = PlayerAim.yawTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        double desiredPitch = PlayerAim.pitchTo(eye.x, eye.y, eye.z, target.x, target.y, target.z);
        float yaw = PlayerAim.turnYaw(player.getYRot(), desiredYaw);
        float pitch = PlayerAim.turnPitch(player.getXRot(), desiredPitch);
        if (PlayerAim.aimed(yaw, pitch, desiredYaw, desiredPitch)
                && PlayerAim.aimed(player.getYRot(), player.getXRot(), desiredYaw, desiredPitch)) {
            return true;
        }
        if (yaw != player.getYRot() || pitch != player.getXRot()) {
            player.absRotateTo(yaw, pitch);
            player.setYHeadRot(yaw);
            player.setYBodyRot(yaw);
            if (player.connection != null) {
                player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround()));
            }
        }
        return PlayerAim.aimed(yaw, pitch, desiredYaw, desiredPitch);
    }

    @Override
    public void place(String blockId, PlaceSupport support) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        Item item = itemForBlock(blockId);
        if (item == null) {
            throw new ClientException(400, "item_unavailable", "The requested block has no placeable item");
        }
        InteractionHand hand;
        if (player.getMainHandItem().is(item)) {
            hand = InteractionHand.MAIN_HAND;
        } else if (player.getOffhandItem().is(item)) {
            hand = InteractionHand.OFF_HAND;
        } else {
            int slot = hotbarSlot(player, item);
            if (slot < 0) {
                throw new ClientException(400, "item_unavailable", "The block item is not in the hotbar or offhand");
            }
            // Only the carried slot changes; no item is moved between slots.
            player.getInventory().selected = slot;
            player.connection.send(new ServerboundSetCarriedItemPacket(slot));
            hand = InteractionHand.MAIN_HAND;
        }
        player.setShiftKeyDown(false);
        BlockHitResult hit = new BlockHitResult(
                new Vec3(support.hitX(), support.hitY(), support.hitZ()),
                support.face(),
                new BlockPos(support.baseX(), support.baseY(), support.baseZ()),
                false);
        minecraft.gameMode.useItemOn(player, hand, hit);
    }

    private Block blockFor(String blockId) {
        ResourceLocation id = ResourceLocation.tryParse(blockId);
        return id == null ? null : BuiltInRegistries.BLOCK.get(id);
    }

    private Item itemForBlock(String blockId) {
        Block block = blockFor(blockId);
        if (block == null || block == Blocks.AIR) {
            return null;
        }
        Item item = block.asItem();
        return item == Items.AIR ? null : item;
    }

    private static int hotbarSlot(LocalPlayer player, Item item) {
        for (int slot = 0; slot < 9; slot++) {
            if (player.getInventory().getItem(slot).is(item)) {
                return slot;
            }
        }
        return -1;
    }

    private boolean dangerousAt(BlockPos pos) {
        if (minecraft.level == null || !minecraft.level.isLoaded(pos)) {
            return false;
        }
        String id = BuiltInRegistries.BLOCK
                .getKey(minecraft.level.getBlockState(pos).getBlock())
                .toString();
        return DANGEROUS_BLOCKS.contains(id);
    }

    private double eyeDistance(PlaceSupport support) {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return Double.POSITIVE_INFINITY;
        }
        return player.getEyePosition()
                .distanceTo(new Vec3(support.hitX(), support.hitY(), support.hitZ()));
    }

    /**
     * Click point on the actual support shape. UP/DOWN use the real shape
     * top/bottom so slabs/stairs are clicked on their surface; side faces use
     * the shape centre.
     */
    private static Vec3 facePoint(BlockPos base, Direction face, VoxelShape shape) {
        AABB bounds = shape.bounds();
        double x = base.getX() + (bounds.minX + bounds.maxX) * 0.5;
        double y = base.getY() + (bounds.minY + bounds.maxY) * 0.5;
        double z = base.getZ() + (bounds.minZ + bounds.maxZ) * 0.5;
        return switch (face) {
            case UP -> new Vec3(x, base.getY() + bounds.maxY, z);
            case DOWN -> new Vec3(x, base.getY() + bounds.minY, z);
            case NORTH -> new Vec3(x, y, base.getZ() + bounds.minZ);
            case SOUTH -> new Vec3(x, y, base.getZ() + bounds.maxZ);
            case WEST -> new Vec3(base.getX() + bounds.minX, y, z);
            case EAST -> new Vec3(base.getX() + bounds.maxX, y, z);
        };
    }

    private static BlockPos positionOf(GatherBlock block) {
        return new BlockPos(block.x(), block.y(), block.z());
    }

    private LocalPlayer requirePlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        return player;
    }
}
