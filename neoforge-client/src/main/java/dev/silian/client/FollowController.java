package dev.silian.client;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

public final class FollowController {
    private static final double MAX_TARGET_RANGE = 32.0;
    private static final int MAX_OBSERVATION_PLAYERS = 16;
    /** Tab-list identity cap; independent of the 32-block nearby list. */
    private static final int MAX_ONLINE_PLAYERS = 128;
    private static final int STALL_TICKS = 80;
    private static final double MIN_MOVEMENT_SQUARED = 0.0025;
    private static final float MAX_TURN_DEGREES_PER_TICK = 10.0F;

    private final Minecraft minecraft;
    private final ClientLogger logger;
    private String state = "idle";
    private String target;
    private String error;
    private UUID targetUuid;
    private String correlationId;
    private double requestedDistance;
    private long endAtMs;
    private double bestDistance;
    private int ticksWithoutProgress;
    private Vec3 lastPosition;

    public FollowController(Minecraft minecraft, ClientLogger logger) {
        this.minecraft = minecraft;
        this.logger = logger;
    }

    public Observation observation() throws ClientException {
        LocalPlayer player = requirePlayer();
        List<Observation.NearbyPlayer> players = new ArrayList<>();
        for (AbstractClientPlayer other : minecraft.level.players()) {
            if (other == player) {
                continue;
            }
            double distance = player.distanceTo(other);
            if (distance <= MAX_TARGET_RANGE) {
                players.add(new Observation.NearbyPlayer(
                        other.getGameProfile().getName(),
                        other.getUUID(),
                        distance,
                        other.getX(),
                        other.getY(),
                        other.getZ()));
            }
        }
        players.sort(Comparator.comparingDouble(Observation.NearbyPlayer::distance)
                .thenComparing(Observation.NearbyPlayer::name, String.CASE_INSENSITIVE_ORDER));
        boolean truncated = false;
        if (players.size() > MAX_OBSERVATION_PLAYERS) {
            players = new ArrayList<>(players.subList(0, MAX_OBSERVATION_PLAYERS));
            truncated = true;
        }
        // The tab list is the authoritative online identity set. It is
        // independent of the 32-block follow observation range and of the
        // client entity-tracking range (default 48 for players), so a killer
        // who is online but out of view is no longer indistinguishable from an
        // offline player. No coordinates are exposed here.
        List<Observation.OnlinePlayer> online = new ArrayList<>();
        var connection = minecraft.getConnection();
        if (connection != null) {
            for (var info : connection.getOnlinePlayers()) {
                if (info == null || info.getProfile() == null) {
                    continue;
                }
                var profile = info.getProfile();
                if (profile.getId() == null || profile.getName() == null
                        || profile.getName().isBlank()
                        || profile.getId().equals(player.getUUID())) {
                    continue;
                }
                online.add(new Observation.OnlinePlayer(profile.getName(), profile.getId()));
            }
        }
        online.sort(Comparator.comparing(Observation.OnlinePlayer::name, String.CASE_INSENSITIVE_ORDER));
        if (online.size() > MAX_ONLINE_PLAYERS) {
            online = new ArrayList<>(online.subList(0, MAX_ONLINE_PLAYERS));
            truncated = true;
        }
        ItemStack selected = player.getInventory().getSelected();
        return new Observation(
                players,
                BuiltInRegistries.ITEM.getKey(selected.getItem()).toString(),
                selected.getCount(),
                minecraft.level.getDayTime(),
                minecraft.level.dimension().location().toString(),
                online,
                truncated);
    }

    public void start(String playerName, double distance, int durationMs, String correlationId) throws ClientException {
        LocalPlayer player = requirePlayer();
        if ("following".equals(state)) {
            throw new ClientException(409, "follow_already_active", "A follow action is already active");
        }
        if (!Double.isFinite(distance) || distance < 2.0 || distance > 8.0) {
            throw new ClientException(400, "invalid_follow_distance", "Follow distance must be between 2 and 8 blocks");
        }
        if (durationMs < 1000 || durationMs > 120000) {
            throw new ClientException(400, "invalid_follow_duration", "duration_ms must be between 1000 and 120000");
        }

        AbstractClientPlayer targetPlayer = findTarget(playerName);
        if (targetPlayer == null || player.distanceTo(targetPlayer) > MAX_TARGET_RANGE) {
            this.correlationId = correlationId;
            state = "target_not_found";
            target = playerName;
            error = "target_not_within_32_blocks";
            logger.log("INFO", "follow", correlationId, "follow", state, null, error, targetDetails(null));
            throw new ClientException(404, "target_not_found", "Target player is not within 32 blocks");
        }

        this.correlationId = correlationId;
        this.targetUuid = targetPlayer.getUUID();
        this.target = targetPlayer.getGameProfile().getName();
        this.requestedDistance = distance;
        this.endAtMs = System.currentTimeMillis() + durationMs;
        this.bestDistance = player.distanceTo(targetPlayer);
        this.lastPosition = player.position();
        this.ticksWithoutProgress = 0;
        this.error = null;
        this.state = "following";
        JsonObject details = targetDetails(targetPlayer);
        details.addProperty("start_distance", round(player.distanceTo(targetPlayer)));
        details.addProperty("player_tick_count", player.tickCount);
        details.addProperty("camera_is_player", minecraft.getCameraEntity() == player);
        logger.log("INFO", "follow", correlationId, "follow", "accepted", null, null, details);
    }

    /**
     * Applies movement after {@code KeyboardInput.tick()} has run. Writing the
     * input directly is reliable even when a screen or key-conflict context
     * suppresses the physical key bindings.
     */
    public void applyMovementInput(Input input) {
        if (!"following".equals(state) || input == null) {
            return;
        }
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            clearInput(input);
            return;
        }
        AbstractClientPlayer targetPlayer = findTarget(targetUuid);
        if (targetPlayer == null) {
            clearInput(input);
            return;
        }
        double distance = player.distanceTo(targetPlayer);
        applyMovement(
                input,
                distance,
                requestedDistance,
                targetPlayer.getY() > player.getY() + 0.5,
                player.horizontalCollision,
                player.isInWater());
        // LocalPlayer.serverAiStep copies these only while the player owns the
        // camera. Keep them in sync here as a defensive fallback.
        player.xxa = input.leftImpulse;
        player.zza = input.forwardImpulse;
        player.setJumping(input.jumping);
    }

    static void applyMovement(
            Input input,
            double distance,
            double requestedDistance,
            boolean targetAbove,
            boolean horizontalCollision,
            boolean inWater) {
        if (!FollowMovement.shouldMove(distance, requestedDistance)) {
            clearInput(input);
            return;
        }
        input.up = true;
        input.down = false;
        input.left = false;
        input.right = false;
        input.forwardImpulse = 1.0F;
        input.leftImpulse = 0.0F;
        input.shiftKeyDown = false;
        input.jumping = FollowMovement.shouldJump(horizontalCollision, targetAbove, inWater);
    }

    public void onClientTick() {
        if (!"following".equals(state)) {
            return;
        }
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            transition("disconnected", "connection_lost");
            return;
        }
        AbstractClientPlayer targetPlayer = findTarget(targetUuid);
        if (targetPlayer == null) {
            transition("target_not_found", "target_disappeared");
            return;
        }
        double distance = player.distanceTo(targetPlayer);
        if (distance > MAX_TARGET_RANGE) {
            transition("target_not_found", "target_left_32_blocks");
            return;
        }
        if (System.currentTimeMillis() >= endAtMs) {
            transition("completed", "duration_elapsed");
            return;
        }

        turnTowards(player, targetPlayer);
        if (distance > requestedDistance + 0.25) {
            Vec3 position = player.position();
            boolean moved = lastPosition == null
                    || position.distanceToSqr(lastPosition) > MIN_MOVEMENT_SQUARED;
            if (distance < bestDistance - 0.05 || moved) {
                bestDistance = Math.min(bestDistance, distance);
                lastPosition = position;
                ticksWithoutProgress = 0;
            } else {
                ticksWithoutProgress++;
            }
            if (ticksWithoutProgress >= STALL_TICKS) {
                transition("blocked", "stalled_no_progress_for_80_ticks");
                return;
            }
        } else {
            bestDistance = distance;
            lastPosition = player.position();
            ticksWithoutProgress = 0;
        }
        logProgress(player, targetPlayer, distance);
    }

    public void stop() {
        if ("following".equals(state)) {
            transition("cancelled", "stop_requested");
        } else {
            clearInput();
        }
    }

    public void disconnect(String reason) {
        if ("following".equals(state)) {
            transition("disconnected", reason);
        } else {
            state = "disconnected";
            error = reason;
            clearInput();
        }
    }

    public void reset() {
        clearInput();
        state = "idle";
        target = null;
        error = null;
        targetUuid = null;
        correlationId = null;
        ticksWithoutProgress = 0;
        lastPosition = null;
    }

    public String state() {
        return state;
    }

    public String target() {
        return target;
    }

    public String error() {
        return error;
    }

    private LocalPlayer requirePlayer() throws ClientException {
        if (minecraft.player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        return minecraft.player;
    }

    private AbstractClientPlayer findTarget(String nameOrUuid) {
        if (minecraft.level == null || nameOrUuid == null) {
            return null;
        }
        String canonicalUuid = canonicalUuid(nameOrUuid);
        for (AbstractClientPlayer player : minecraft.level.players()) {
            if (player == minecraft.player) {
                continue;
            }
            if (player.getGameProfile().getName().equalsIgnoreCase(nameOrUuid)
                    || player.getUUID().toString().equalsIgnoreCase(canonicalUuid)) {
                return player;
            }
        }
        return null;
    }

    private AbstractClientPlayer findTarget(UUID uuid) {
        if (minecraft.level == null || uuid == null) {
            return null;
        }
        for (AbstractClientPlayer player : minecraft.level.players()) {
            if (player.getUUID().equals(uuid) && player != minecraft.player) {
                return player;
            }
        }
        return null;
    }

    private void turnTowards(LocalPlayer player, AbstractClientPlayer targetPlayer) {
        Vec3 targetPosition = targetPlayer.position().add(0.0, targetPlayer.getEyeHeight(), 0.0);
        Vec3 delta = targetPosition.subtract(player.getEyePosition());
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        float desiredYaw = (float) (Mth.atan2(delta.z, delta.x) * 180.0 / Math.PI - 90.0);
        float desiredPitch = (float) (-Mth.atan2(delta.y, horizontal) * 180.0 / Math.PI);
        float yaw = turn(player.getYRot(), desiredYaw);
        float pitch = turn(player.getXRot(), desiredPitch);
        player.absRotateTo(yaw, pitch);
        player.setYHeadRot(yaw);
        player.setYBodyRot(yaw);
        player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround()));
    }

    private static float turn(float current, float desired) {
        float delta = Mth.wrapDegrees(desired - current);
        return Mth.wrapDegrees(current + Mth.clamp(delta, -MAX_TURN_DEGREES_PER_TICK, MAX_TURN_DEGREES_PER_TICK));
    }

    private void clearInput() {
        LocalPlayer player = minecraft.player;
        if (player != null) {
            clearInput(player.input);
        }
    }

    private static void clearInput(Input input) {
        if (input == null) {
            return;
        }
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.forwardImpulse = 0.0F;
        input.leftImpulse = 0.0F;
        input.jumping = false;
        input.shiftKeyDown = false;
    }

    private void logProgress(LocalPlayer player, AbstractClientPlayer targetPlayer, double distance) {
        if (player.tickCount % 20 != 0) {
            return;
        }
        JsonObject details = targetDetails(targetPlayer);
        details.addProperty("distance", round(distance));
        details.addProperty("best_distance", round(bestDistance));
        details.addProperty("stalled_ticks", ticksWithoutProgress);
        details.addProperty("player_tick_count", player.tickCount);
        details.addProperty("player_x", round(player.getX()));
        details.addProperty("player_y", round(player.getY()));
        details.addProperty("player_z", round(player.getZ()));
        details.addProperty("camera_is_player", minecraft.getCameraEntity() == player);
        details.addProperty(
                "screen",
                minecraft.screen == null ? null : minecraft.screen.getClass().getSimpleName());
        details.addProperty("passenger", player.isPassenger());
        details.addProperty("on_ground", player.onGround());
        details.addProperty("horizontal_collision", player.horizontalCollision);
        details.addProperty("in_water", player.isInWater());
        details.addProperty(
                "input_type",
                player.input == null ? null : player.input.getClass().getSimpleName());
        details.addProperty("forward_impulse", player.input == null ? 0.0F : player.input.forwardImpulse);
        details.addProperty("jumping", player.input != null && player.input.jumping);
        details.addProperty("key_up_is_down", minecraft.options.keyUp.isDown());
        logger.log("INFO", "follow_progress", correlationId, "follow", "progress", null, null, details);
    }

    private void transition(String newState, String reason) {
        state = newState;
        error = reason;
        clearInput();
        AbstractClientPlayer targetPlayer = findTarget(targetUuid);
        logger.log("INFO", "follow", correlationId, "follow", newState, null, reason, targetDetails(targetPlayer));
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private JsonObject targetDetails(AbstractClientPlayer targetPlayer) {
        JsonObject details = new JsonObject();
        details.addProperty("follow_state", state);
        details.addProperty("follow_target", target);
        details.addProperty("follow_error", error);
        if (targetPlayer != null) {
            details.addProperty("target_x", Math.round(targetPlayer.getX() * 100.0) / 100.0);
            details.addProperty("target_y", Math.round(targetPlayer.getY() * 100.0) / 100.0);
            details.addProperty("target_z", Math.round(targetPlayer.getZ() * 100.0) / 100.0);
        }
        return details;
    }

    private static String canonicalUuid(String value) {
        try {
            return UUID.fromString(value).toString();
        } catch (IllegalArgumentException exception) {
            if (value.matches("[0-9a-fA-F]{32}")) {
                return value.toLowerCase().replaceFirst(
                        "(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})",
                        "$1-$2-$3-$4-$5");
            }
            return value;
        }
    }
}
