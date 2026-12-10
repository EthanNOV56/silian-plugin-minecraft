package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Shared client-thread block-station operations for craft and smelt: finding an
 * already placed station block and opening it with a normal use-item
 * interaction. The controller owns crafting/smelting only; this body never
 * places a station block and never moves inventory items.
 */
final class MinecraftStationBody {
    static final double NEARBY_RADIUS = 4.5;
    /** Stand search radius for one reported station (bounded BFS snapshot). */
    static final int STATION_STAND_DISTANCE = 4;

    private final Minecraft minecraft;
    private final MinecraftNavBody navBody;

    MinecraftStationBody(Minecraft minecraft, MinecraftNavBody navBody) {
        this.minecraft = minecraft;
        this.navBody = navBody;
    }

    LocalPlayer requirePlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        return player;
    }

    String cancellationReason(boolean expectScreen, Predicate<Screen> ownScreen) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return "disconnected";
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
        Screen screen = minecraft.screen;
        if (screen != null && !ownScreen.test(screen)) {
            return "screen_open";
        }
        if (expectScreen && screen == null) {
            return "screen_closed";
        }
        return null;
    }

    String hazardReason() {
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

    void clearInput() {
        navBody.clearInput();
    }

    /**
     * Read-only scan for the nearest loaded station block with line of sight.
     * Returns null when the player has no usable station in interaction range;
     * callers must fail rather than trying to place one.
     */
    StationPlacement findExistingStation(String blockItemId) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return null;
        }
        return scanExistingStation(player, blockItemId);
    }

    private StationPlacement scanExistingStation(LocalPlayer player, String blockItemId) {
        BlockPos center = player.blockPosition();
        StationPlacement best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (BlockPos pos : BlockPos.betweenClosed(
                center.getX() - 5, center.getY() - 5, center.getZ() - 5,
                center.getX() + 5, center.getY() + 5, center.getZ() + 5)) {
            if (!minecraft.level.isLoaded(pos)) {
                continue;
            }
            BlockState state = minecraft.level.getBlockState(pos);
            if (!blockItemId.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())) {
                continue;
            }
            double distance = player.distanceToSqr(Vec3.atCenterOf(pos));
            if (distance > NEARBY_RADIUS * NEARBY_RADIUS || distance >= bestDistance) {
                continue;
            }
            if (!hasLineOfSight(player, Vec3.atCenterOf(pos), pos)) {
                continue;
            }
            bestDistance = distance;
            best = new StationPlacement(pos.getX(), pos.getY(), pos.getZ(), Direction.UP,
                    pos.getX(), pos.getY(), pos.getZ());
        }
        return best;
    }


    /**
     * Read-only {@code views.stations} scan. It reuses the exact distance and
     * line-of-sight rule of {@link #scanExistingStation}: player-to-block-centre
     * Euclidean distance with {@link #NEARBY_RADIUS}, and
     * {@link BlockSight#hasLineOfSight}. Stands and exposed faces reuse
     * {@link StandFinder} and {@link BlockReachPlanner}; the optional return
     * check reuses {@link ReachReturnPath} through {@link StandFinder}. No
     * container contents, input, inventory or world state is touched.
     */
    StationsView stationsView(StatusQuery.Stations spec) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (spec == null) {
            throw new ClientException(400, "invalid_fields", "views.stations requires stations");
        }
        Set<String> types = spec.types() == null
                ? StationCatalog.SUPPORTED_SET
                : Set.copyOf(spec.types());
        int range = (int) Math.ceil(spec.radius());
        BlockPos center = player.blockPosition();
        int minY = Math.max(minecraft.level.getMinBuildHeight(), center.getY() - range);
        int maxY = Math.min(minecraft.level.getMaxBuildHeight() - 1, center.getY() + range);
        List<StationViewPlanner.Fact> facts = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(
                center.getX() - range,
                minY,
                center.getZ() - range,
                center.getX() + range,
                maxY,
                center.getZ() + range)) {
            if (!minecraft.level.isLoaded(pos)) {
                continue;
            }
            BlockState state = minecraft.level.getBlockState(pos);
            String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            if (!types.contains(id)) {
                continue;
            }
            double distance = Math.sqrt(player.distanceToSqr(Vec3.atCenterOf(pos)));
            if (distance > spec.radius()) {
                continue;
            }
            boolean hasLos = hasLineOfSight(player, Vec3.atCenterOf(pos), pos);
            facts.add(new StationViewPlanner.Fact(
                    id,
                    pos.getX(),
                    pos.getY(),
                    pos.getZ(),
                    distance,
                    true,
                    hasLos,
                    null,
                    null,
                    null));
        }
        StationViewPlanner.Selection selection = StationViewPlanner.select(facts);
        List<StationViewPlanner.Fact> enriched = new ArrayList<>(selection.facts().size());
        for (StationViewPlanner.Fact fact : selection.facts()) {
            NavPoint stand = null;
            Direction face = null;
            Boolean returnable = null;
            StatusQuery.Stand standSpec = new StatusQuery.Stand(
                    fact.x(),
                    fact.y(),
                    fact.z(),
                    STATION_STAND_DISTANCE,
                    spec.checkReturn());
            StandFinder.SearchBox box = StandFinder.searchBox(navBody.playerState(), standSpec);
            if (box != null) {
                NavSnapshot snapshot = navBody.captureStandSnapshot(box);
                StandView standView = StandFinder.plan(snapshot.world(), snapshot.player(), standSpec);
                stand = standView.stand();
                if (spec.checkReturn()) {
                    returnable = standView.returnable();
                }
                face = BlockReachPlanner.nearestExposedFace(
                        snapshot.world(),
                        snapshot.player(),
                        new GatherBlock(fact.x(), fact.y(), fact.z()));
            }
            enriched.add(fact.withStand(stand, face, returnable));
        }
        return StationViewPlanner.build(spec.radius(), enriched, selection.truncated());
    }

    private boolean hasLineOfSight(LocalPlayer player, Vec3 target, BlockPos expectedHit) {
        return BlockSight.hasLineOfSight(minecraft.level, player, target, expectedHit);
    }

    boolean aimStation(StationPlacement placement) {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return false;
        }
        return aimAt(player, Vec3.atCenterOf(new BlockPos(placement.x(), placement.y(), placement.z())));
    }

    void openStation(StationPlacement placement) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        player.setShiftKeyDown(false);
        BlockPos pos = new BlockPos(placement.x(), placement.y(), placement.z());
        BlockHitResult result = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        minecraft.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, result);
    }

    private boolean aimAt(LocalPlayer player, Vec3 target) {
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

    static String itemId(ItemStack stack) {
        return stack.isEmpty()
                ? null
                : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }
}
