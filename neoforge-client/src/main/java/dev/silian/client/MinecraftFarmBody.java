package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.ItemAbilities;

/**
 * Live client-thread farm reader/actor.
 *
 * <p>All block interactions are one vanilla {@code useItemOn} call with a real
 * {@link BlockHitResult} on the target block and a real hotbar/offhand hand
 * selection; entity feeding is one vanilla {@code interact} call. This mirrors
 * mineflayer's {@code activateBlock}/{@code activateEntity} packet path without
 * writing a custom packet or touching the world directly. The body never
 * navigates, opens a container, moves items between slots or scans past the
 * requested radius.
 *
 * <p>Reach and visibility reuse the existing {@link PlaceController#reachFor}
 * and {@link BlockSight} primitives. The click point is the centre of the
 * vanilla block shape, not a copied geometry table.
 */
final class MinecraftFarmBody implements FarmBody {
    private static final int VERTICAL_SCAN = 3;

    private final Minecraft minecraft;
    private final MinecraftNavBody navBody;
    private final InventoryBody inventoryBody;

    MinecraftFarmBody(Minecraft minecraft, MinecraftNavBody navBody, InventoryBody inventoryBody) {
        this.minecraft = minecraft;
        this.navBody = navBody;
        this.inventoryBody = inventoryBody;
    }

    @Override
    public NavPlayerState playerState() throws ClientException {
        return navBody.playerState();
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
    public double blockInteractionRange() {
        LocalPlayer player = minecraft.player;
        return player == null ? 0.0 : player.blockInteractionRange();
    }

    @Override
    public double entityInteractionRange() {
        LocalPlayer player = minecraft.player;
        return player == null ? 0.0 : player.entityInteractionRange();
    }

    @Override
    public boolean inventoryFull() throws ClientException {
        return requirePlayer().getInventory().getFreeSlot() == -1;
    }

    @Override
    public boolean hasUsableItem(String itemId) throws ClientException {
        requirePlayer();
        if (itemFor(itemId) == null) {
            return false;
        }
        InventorySnapshot snapshot = inventoryBody.snapshot();
        for (int slot = 0; slot < 9; slot++) {
            if (itemId.equals(snapshot.hotbarSlot(slot).id())) {
                return true;
            }
        }
        return itemId.equals(snapshot.slot(40).id());
    }

    @Override
    public FarmScan scan(double requestedRadius) throws ClientException {
        LocalPlayer player = requirePlayer();
        double radius = Math.max(
                FarmPlanner.MIN_RADIUS, Math.min(FarmPlanner.MAX_RADIUS, requestedRadius));
        BlockPos foot = player.blockPosition();
        Vec3 eye = player.getEyePosition();
        double reach = PlaceController.reachFor(blockInteractionRange());
        int horizontal = (int) Math.ceil(radius);
        List<CropFact> crops = new ArrayList<>();
        List<SoilFact> soil = new ArrayList<>();
        List<WaterFact> water = new ArrayList<>();
        for (int dy = -VERTICAL_SCAN; dy <= VERTICAL_SCAN; dy++) {
            for (int dz = -horizontal; dz <= horizontal; dz++) {
                for (int dx = -horizontal; dx <= horizontal; dx++) {
                    BlockPos pos = foot.offset(dx, dy, dz);
                    if (!minecraft.level.isLoaded(pos)) {
                        continue;
                    }
                    if (eye.distanceTo(Vec3.atCenterOf(pos)) > radius + 1.0) {
                        continue;
                    }
                    BlockState state = minecraft.level.getBlockState(pos);
                    CropClass crop = cropClass(pos, state);
                    if (crop != null) {
                        double distance = eye.distanceTo(clickPoint(pos, state));
                        if (distance <= radius) {
                            SoilInfo soilInfo = soilInfo(pos.below());
                            crops.add(new CropFact(
                                    pos.getX(),
                                    pos.getY(),
                                    pos.getZ(),
                                    crop.block(),
                                    crop.age(),
                                    crop.maxAge(),
                                    crop.bonemealable(),
                                    crop.harvestMode(),
                                    soilInfo.block(),
                                    soilInfo.moisture(),
                                    soilInfo.hydrated(),
                                    soilInfo.waterDistance(),
                                    rawLight(pos),
                                    skyLight(pos),
                                    blockLight(pos),
                                    distance,
                                    distance <= reach,
                                    visible(player, pos, state)));
                        }
                    }
                    if (state.getBlock() instanceof FarmBlock) {
                        SoilInfo info = soilInfo(pos);
                        BlockPos above = pos.above();
                        BlockState aboveState = minecraft.level.isLoaded(above)
                                ? minecraft.level.getBlockState(above)
                                : null;
                        CropClass aboveCrop = aboveState == null ? null : cropClass(above, aboveState);
                        double distance = eye.distanceTo(clickPoint(pos, state));
                        if (distance <= radius) {
                            soil.add(new SoilFact(
                                    pos.getX(),
                                    pos.getY(),
                                    pos.getZ(),
                                    info.block(),
                                    info.moisture(),
                                    info.hydrated(),
                                    info.waterDistance(),
                                    aboveCrop == null ? null : aboveCrop.block(),
                                    rawLight(pos),
                                    distance));
                        }
                    }
                    FluidState fluid = state.getFluidState();
                    if (!fluid.isEmpty() && fluid.is(FluidTags.WATER)) {
                        double distance = eye.distanceTo(Vec3.atCenterOf(pos));
                        if (distance <= radius) {
                            water.add(new WaterFact(
                                    pos.getX(),
                                    pos.getY(),
                                    pos.getZ(),
                                    BuiltInRegistries.FLUID.getKey(fluid.getType()).toString(),
                                    distance));
                        }
                    }
                }
            }
        }
        crops.sort(Comparator.comparingDouble(CropFact::distance)
                .thenComparingInt(CropFact::y)
                .thenComparingInt(CropFact::x)
                .thenComparingInt(CropFact::z));
        soil.sort(Comparator.comparingDouble(SoilFact::distance)
                .thenComparingInt(SoilFact::y)
                .thenComparingInt(SoilFact::x)
                .thenComparingInt(SoilFact::z));
        water.sort(Comparator.comparingDouble(WaterFact::distance)
                .thenComparingInt(WaterFact::y)
                .thenComparingInt(WaterFact::x)
                .thenComparingInt(WaterFact::z));
        boolean truncated = crops.size() > FarmPlanner.MAX_CROPS
                || soil.size() > FarmPlanner.MAX_SOIL
                || water.size() > FarmPlanner.MAX_WATER;
        crops = cap(crops, FarmPlanner.MAX_CROPS);
        soil = cap(soil, FarmPlanner.MAX_SOIL);
        water = cap(water, FarmPlanner.MAX_WATER);
        List<AnimalFact> animals = scanAnimals(player, radius, eye, reach);
        if (animals.size() > FarmPlanner.MAX_ANIMALS) {
            truncated = true;
            animals = cap(animals, FarmPlanner.MAX_ANIMALS);
        }
        return new FarmScan(
                radius,
                rawLight(foot),
                skyLight(foot),
                blockLight(foot),
                crops,
                soil,
                water,
                animals,
                truncated);
    }

    @Override
    public BlockProbe probe(GatherBlock block) throws ClientException {
        LocalPlayer player = requirePlayer();
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            return BlockProbe.missing();
        }
        BlockState state = minecraft.level.getBlockState(pos);
        String blockId = blockId(state);
        CropClass crop = cropClass(pos, state);
        boolean farmland = state.getBlock() instanceof FarmBlock;
        int moisture = farmland ? state.getValue(FarmBlock.MOISTURE) : -1;
        WaterInfo ownWater = farmland ? waterNear(pos, state) : WaterInfo.NONE;
        SoilInfo soil = soilInfo(pos.below());
        double distance = player.getEyePosition().distanceTo(clickPoint(pos, state));
        return new BlockProbe(
                true,
                blockId,
                crop != null,
                crop == null ? -1 : crop.age(),
                crop == null ? -1 : crop.maxAge(),
                crop != null && crop.ready(),
                crop != null && crop.bonemealable(),
                crop == null ? null : crop.harvestMode(),
                farmland,
                moisture,
                ownWater.hydrated(),
                ownWater.waterDistance(),
                soil.block(),
                soil.moisture(),
                soil.hydrated(),
                soil.waterDistance(),
                minecraft.level.isLoaded(pos.above())
                        && minecraft.level.getBlockState(pos.above()).canBeReplaced(),
                rawLight(pos),
                skyLight(pos),
                blockLight(pos),
                distance,
                distance <= PlaceController.reachFor(blockInteractionRange()),
                visible(player, pos, state));
    }

    @Override
    public PlantCheck plantCheck(String seedItem, GatherBlock soilBlock) throws ClientException {
        LocalPlayer player = requirePlayer();
        ItemStack stack = stackFor(seedItem);
        BlockPos soilPos = positionOf(soilBlock);
        if (stack == null || !(stack.getItem() instanceof BlockItem blockItem)) {
            return PlantCheck.notSeed();
        }
        Block cropBlock = blockItem.getBlock();
        boolean seed = cropBlock instanceof CropBlock || cropBlock instanceof NetherWartBlock;
        if (!seed) {
            return PlantCheck.notSeed();
        }
        if (!minecraft.level.isLoaded(soilPos)) {
            return new PlantCheck(
                    false,
                    true,
                    blockId(cropBlock),
                    false,
                    false,
                    false,
                    false,
                    Double.POSITIVE_INFINITY,
                    false,
                    false);
        }
        BlockPos cropPos = soilPos.above();
        BlockState soilState = minecraft.level.getBlockState(soilPos);
        BlockState cropState = minecraft.level.getBlockState(cropPos);
        boolean support = cropBlock instanceof NetherWartBlock
                ? soilState.is(net.minecraft.world.level.block.Blocks.SOUL_SAND)
                : soilState.getBlock() instanceof FarmBlock;
        boolean space = cropState.canBeReplaced();
        boolean survives = cropBlock.defaultBlockState().canSurvive(minecraft.level, cropPos);
        boolean entityFree = !entityCollision(cropPos);
        double distance = player.getEyePosition().distanceTo(clickPoint(soilPos, soilState));
        return new PlantCheck(
                true,
                true,
                blockId(cropBlock),
                support,
                space,
                survives,
                entityFree,
                distance,
                distance <= PlaceController.reachFor(blockInteractionRange()),
                visible(player, soilPos, soilState));
    }

    @Override
    public TillCheck tillCheck(String hoeItem, GatherBlock block) throws ClientException {
        LocalPlayer player = requirePlayer();
        ItemStack stack = stackFor(hoeItem);
        if (stack == null || !(stack.getItem() instanceof HoeItem)) {
            return TillCheck.notHoe();
        }
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            return new TillCheck(false, true, false, false, null, Double.POSITIVE_INFINITY, false, false);
        }
        BlockState state = minecraft.level.getBlockState(pos);
        BlockHitResult hit = new BlockHitResult(clickPoint(pos, state), Direction.UP, pos, false);
        UseOnContext context = new UseOnContext(
                minecraft.level, player, InteractionHand.MAIN_HAND, stack, hit);
        BlockState modified = state.getToolModifiedState(context, ItemAbilities.HOE_TILL, false);
        double distance = player.getEyePosition().distanceTo(clickPoint(pos, state));
        return new TillCheck(
                true,
                true,
                modified != null && !modified.isAir(),
                minecraft.level.getBlockState(pos.above()).isAir(),
                modified == null ? null : blockId(modified),
                distance,
                distance <= PlaceController.reachFor(blockInteractionRange()),
                visible(player, pos, state));
    }

    @Override
    public AnimalProbe probeAnimal(int entityId, String itemId) throws ClientException {
        LocalPlayer player = requirePlayer();
        Entity entity = minecraft.level.getEntity(entityId);
        if (entity == null || entity.isRemoved() || entity == player) {
            return AnimalProbe.missing();
        }
        boolean animal = entity instanceof Animal;
        ItemStack requested = itemId == null ? player.getMainHandItem() : stackFor(itemId);
        String item = itemId == null ? itemId(player.getMainHandItem()) : itemId;
        boolean food = animal && requested != null && !requested.isEmpty()
                && ((Animal) entity).isFood(requested);
        double distance = player.getEyePosition().distanceTo(entity.getBoundingBox().getCenter());
        if (!animal) {
            return new AnimalProbe(
                    true,
                    false,
                    entity.isAlive(),
                    entityId,
                    entityType(entity),
                    false,
                    0,
                    false,
                    false,
                    0,
                    false,
                    false,
                    item,
                    distance,
                    distance <= entityInteractionRange(),
                    player.hasLineOfSight(entity));
        }
        Animal animalEntity = (Animal) entity;
        int age = animalEntity.getAge();
        boolean baby = animalEntity.isBaby();
        boolean cooldown = age > 0;
        boolean inLove = animalEntity.isInLove();
        boolean breedable = !baby && age == 0 && animalEntity.canFallInLove();
        return new AnimalProbe(
                true,
                true,
                animalEntity.isAlive(),
                entityId,
                entityType(animalEntity),
                baby,
                age,
                cooldown,
                inLove,
                animalEntity.getInLoveTime(),
                breedable,
                food,
                item,
                distance,
                distance <= entityInteractionRange(),
                player.hasLineOfSight(animalEntity));
    }

    @Override
    public String useItemOnBlock(String itemId, GatherBlock block) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        InteractionHand hand = handFor(itemId);
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            throw new ClientException(400, "invalid_target", "The target block is not loaded");
        }
        BlockState state = minecraft.level.getBlockState(pos);
        BlockHitResult hit = new BlockHitResult(clickPoint(pos, state), Direction.UP, pos, false);
        InteractionResult result = minecraft.gameMode.useItemOn(player, hand, hit);
        if (result != null && result.consumesAction()) {
            player.swing(hand);
        }
        return resultName(result);
    }

    @Override
    public String useEmptyHandOnBlock(GatherBlock block) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        InteractionHand hand;
        if (player.getMainHandItem().isEmpty()) {
            hand = InteractionHand.MAIN_HAND;
        } else if (player.getOffhandItem().isEmpty()) {
            hand = InteractionHand.OFF_HAND;
        } else {
            int empty = emptyHotbarSlot(player);
            if (empty < 0) {
                throw new ClientException(409, "inventory_full", "No empty hand slot for a block harvest");
            }
            inventoryBody.selectHotbar(empty);
            hand = InteractionHand.MAIN_HAND;
        }
        BlockPos pos = positionOf(block);
        if (!minecraft.level.isLoaded(pos)) {
            throw new ClientException(400, "invalid_target", "The target block is not loaded");
        }
        BlockState state = minecraft.level.getBlockState(pos);
        BlockHitResult hit = new BlockHitResult(clickPoint(pos, state), Direction.UP, pos, false);
        InteractionResult result = minecraft.gameMode.useItemOn(player, hand, hit);
        if (result != null && result.consumesAction()) {
            player.swing(hand);
        }
        return resultName(result);
    }

    @Override
    public String interactEntity(String itemId, int entityId) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        Entity entity = minecraft.level.getEntity(entityId);
        if (entity == null || entity.isRemoved()) {
            throw new ClientException(400, "not_breedable", "The animal is no longer present");
        }
        InteractionHand hand = handFor(itemId);
        InteractionResult result = minecraft.gameMode.interact(player, entity, hand);
        return resultName(result);
    }

    private List<AnimalFact> scanAnimals(
            LocalPlayer player, double radius, Vec3 eye, double blockReach) {
        List<AnimalFact> animals = new ArrayList<>();
        String held = itemId(player.getMainHandItem());
        for (Animal animal : minecraft.level.getEntitiesOfClass(
                Animal.class, player.getBoundingBox().inflate(radius))) {
            if (animal.isRemoved() || !animal.isAlive()) {
                continue;
            }
            double distance = eye.distanceTo(animal.getBoundingBox().getCenter());
            if (distance > radius) {
                continue;
            }
            ItemStack heldStack = player.getMainHandItem();
            boolean canFeed = !heldStack.isEmpty()
                    && animal.isFood(heldStack)
                    && !animal.isBaby()
                    && animal.getAge() == 0
                    && animal.canFallInLove();
            int age = animal.getAge();
            animals.add(new AnimalFact(
                    animal.getId(),
                    entityType(animal),
                    animal.isBaby(),
                    age,
                    age > 0,
                    animal.isInLove(),
                    animal.getInLoveTime(),
                    !animal.isBaby() && age == 0 && animal.canFallInLove(),
                    canFeed,
                    held,
                    distance,
                    distance <= entityInteractionRange(),
                    player.hasLineOfSight(animal)));
        }
        animals.sort(Comparator.comparingDouble(AnimalFact::distance)
                .thenComparingInt(AnimalFact::entityId));
        return animals;
    }

    private CropClass cropClass(BlockPos pos, BlockState state) {
        Block block = state.getBlock();
        if (block instanceof CropBlock crop) {
            int age = crop.getAge(state);
            int maxAge = crop.getMaxAge();
            boolean ready = crop.isMaxAge(state);
            if (!ready && age >= Math.max(0, maxAge - 1)) {
                Block terminal = crop.getStateForAge(maxAge).getBlock();
                ready = terminal != crop;
            }
            boolean bonemeal = !ready
                    && crop.isValidBonemealTarget(minecraft.level, pos, state);
            return new CropClass(blockId(block), age, maxAge, ready, bonemeal, FarmPlanner.HARVEST_BREAK);
        }
        if (block instanceof NetherWartBlock) {
            int age = state.getValue(NetherWartBlock.AGE);
            return new CropClass(
                    blockId(block), age, 3, age >= 3, false, FarmPlanner.HARVEST_BREAK);
        }
        if (block instanceof CocoaBlock) {
            int age = state.getValue(CocoaBlock.AGE);
            boolean ready = age >= 2;
            boolean bonemeal = !ready
                    && ((BonemealableBlock) block)
                            .isValidBonemealTarget(minecraft.level, pos, state);
            return new CropClass(
                    blockId(block), age, 2, ready, bonemeal, FarmPlanner.HARVEST_BREAK);
        }
        if (block instanceof SweetBerryBushBlock) {
            int age = state.getValue(SweetBerryBushBlock.AGE);
            boolean ready = age >= 2;
            boolean bonemeal = age < 3
                    && ((BonemealableBlock) block)
                            .isValidBonemealTarget(minecraft.level, pos, state);
            return new CropClass(
                    blockId(block), age, 3, ready, bonemeal, FarmPlanner.HARVEST_USE);
        }
        return null;
    }

    private SoilInfo soilInfo(BlockPos pos) {
        if (!minecraft.level.isLoaded(pos)) {
            return new SoilInfo(null, -1, false, -1.0);
        }
        BlockState state = minecraft.level.getBlockState(pos);
        if (!(state.getBlock() instanceof FarmBlock)) {
            return new SoilInfo(blockId(state), -1, false, -1.0);
        }
        WaterInfo water = waterNear(pos, state);
        return new SoilInfo(
                blockId(state),
                state.getValue(FarmBlock.MOISTURE),
                water.hydrated(),
                water.waterDistance());
    }

    /**
     * Vanilla farmland hydration scan: the -4..4 by -4..4 by +0..1 box and the
     * rain-on-top fallback. No custom arithmetics beyond the vanilla bounds.
     */
    private WaterInfo waterNear(BlockPos pos, BlockState state) {
        double best = -1.0;
        Vec3 center = Vec3.atCenterOf(pos);
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = 0; dy <= 1; dy++) {
                    BlockPos waterPos = pos.offset(dx, dy, dz);
                    if (!minecraft.level.isLoaded(waterPos)) {
                        continue;
                    }
                    FluidState fluid = minecraft.level.getFluidState(waterPos);
                    if (fluid.isEmpty() || !state.canBeHydrated(minecraft.level, pos, fluid, waterPos)) {
                        continue;
                    }
                    double distance = center.distanceTo(Vec3.atCenterOf(waterPos));
                    if (best < 0 || distance < best) {
                        best = distance;
                    }
                }
            }
        }
        boolean raining = minecraft.level.isRainingAt(pos.above());
        return new WaterInfo(best >= 0 || raining, best);
    }

    private boolean visible(LocalPlayer player, BlockPos pos, BlockState state) {
        return BlockSight.hasLineOfSight(
                minecraft.level, player, clickPoint(pos, state), pos);
    }

    private Vec3 clickPoint(BlockPos pos, BlockState state) {
        VoxelShape shape = state.getShape(minecraft.level, pos);
        AABB bounds = shape.isEmpty() ? new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0) : shape.bounds();
        return new Vec3(
                pos.getX() + (bounds.minX + bounds.maxX) * 0.5,
                pos.getY() + (bounds.minY + bounds.maxY) * 0.5,
                pos.getZ() + (bounds.minZ + bounds.maxZ) * 0.5);
    }

    private boolean entityCollision(BlockPos pos) {
        AABB box = new AABB(pos);
        for (Entity entity : minecraft.level.getEntities((Entity) null, box)) {
            if (!entity.isRemoved()
                    && entity.blocksBuilding
                    && entity.getBoundingBox().intersects(box)) {
                return true;
            }
        }
        return false;
    }

    private InteractionHand handFor(String itemId) throws ClientException {
        LocalPlayer player = requirePlayer();
        Item item = itemFor(itemId);
        if (item == null) {
            throw new ClientException(400, "item_unavailable", "The item is not a registered item");
        }
        if (player.getMainHandItem().is(item)) {
            return InteractionHand.MAIN_HAND;
        }
        if (player.getOffhandItem().is(item)) {
            return InteractionHand.OFF_HAND;
        }
        InventorySnapshot snapshot = inventoryBody.snapshot();
        for (int slot = 0; slot < 9; slot++) {
            if (itemId.equals(snapshot.hotbarSlot(slot).id())) {
                inventoryBody.selectHotbar(slot);
                return InteractionHand.MAIN_HAND;
            }
        }
        throw new ClientException(400, "item_unavailable", "The item is not in the hotbar or offhand");
    }

    private static int emptyHotbarSlot(LocalPlayer player) {
        for (int slot = 0; slot < 9; slot++) {
            if (player.getInventory().getItem(slot).isEmpty()) {
                return slot;
            }
        }
        return -1;
    }

    private ItemStack stackFor(String itemId) {
        Item item = itemFor(itemId);
        return item == null ? null : new ItemStack(item);
    }

    private Item itemFor(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return null;
        }
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id == null) {
            return null;
        }
        Item item = BuiltInRegistries.ITEM.get(id);
        return item == null || item == Items.AIR ? null : item;
    }

    private int rawLight(BlockPos pos) {
        return minecraft.level.getRawBrightness(pos, 0);
    }

    private int skyLight(BlockPos pos) {
        return minecraft.level.getBrightness(LightLayer.SKY, pos);
    }

    private int blockLight(BlockPos pos) {
        return minecraft.level.getBrightness(LightLayer.BLOCK, pos);
    }

    private static String blockId(BlockState state) {
        return blockId(state.getBlock());
    }

    private static String blockId(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    private static String entityType(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    private static String itemId(ItemStack stack) {
        return stack == null || stack.isEmpty()
                ? null
                : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static String resultName(InteractionResult result) {
        if (result == null || result == InteractionResult.FAIL) {
            return "fail";
        }
        return result.consumesAction() ? "success" : "pass";
    }

    private static BlockPos positionOf(GatherBlock block) {
        return new BlockPos(block.x(), block.y(), block.z());
    }

    private static <T> List<T> cap(List<T> values, int limit) {
        return values.size() <= limit ? values : new ArrayList<>(values.subList(0, limit));
    }

    private LocalPlayer requirePlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        return player;
    }

    private record CropClass(
            String block,
            int age,
            int maxAge,
            boolean ready,
            boolean bonemealable,
            String harvestMode) {}

    private record SoilInfo(String block, int moisture, boolean hydrated, double waterDistance) {}

    private record WaterInfo(boolean hydrated, double waterDistance) {
        static final WaterInfo NONE = new WaterInfo(false, -1.0);
    }
}
