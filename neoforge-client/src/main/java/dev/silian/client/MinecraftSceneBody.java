package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ambient.AmbientCreature;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;

/**
 * Client-thread scene sampler. It captures a scene-only perception cube
 * (side {@link #PERCEPTION_SIZE}, without navigation_start diagnostics), reads
 * biome/weather/health/food and nearby living entities, then hands only
 * immutable summaries to {@link SceneProbe}.
 *
 * <p>This is strictly read-only: no input, camera, controller or persistent
 * state is modified, no block entity/chest contents are read and no world data
 * is written. Unloaded chunks are represented by UNLOADED cells and skipped.
 */
final class MinecraftSceneBody implements SceneBody {
    /** Perception cube side for scene block visibility; not an RPC option. */
    static final int PERCEPTION_SIZE = SceneProbe.DEFAULT_PERCEPTION_SIZE;

    private final Minecraft minecraft;
    private final MinecraftNavBody navBody;

    MinecraftSceneBody(Minecraft minecraft, MinecraftNavBody navBody) {
        this.minecraft = minecraft;
        this.navBody = navBody;
    }

    @Override
    public SceneSummary capture(int radius) throws ClientException {
        LocalPlayer player = readyPlayer();
        CubeCapture capture = captureCube(player);
        List<SceneProbe.EntitySample> entities = nearbyEntities(player, radius);
        return SceneProbe.summarize(
                capture.snapshot(),
                radius,
                PERCEPTION_SIZE,
                capture.dimension(),
                capture.biome(),
                capture.timeOfDay(),
                capture.weather(),
                capture.health(),
                capture.food(),
                entities);
    }

    /**
     * Raw read-only perception cube for offline fixtures. Uses the exact same
     * {@link NavSnapshot} scan as {@link #capture(int)} but skips the scene
     * summarizer, so one request performs one cube capture and no extra scan.
     */
    PerceptionSnapshot capturePerception() throws ClientException {
        CubeCapture capture = captureCube(readyPlayer());
        try {
            return PerceptionSnapshot.from(
                    capture.snapshot(),
                    PERCEPTION_SIZE,
                    capture.dimension(),
                    capture.biome(),
                    capture.timeOfDay(),
                    capture.weather(),
                    capture.health(),
                    capture.food());
        } catch (PerceptionSnapshotCodec.SnapshotTooLargeException exception) {
            throw new ClientException(
                    500,
                    "snapshot_too_large",
                    "The perception snapshot exceeds the 800 KB compressed limit");
        }
    }

    private LocalPlayer readyPlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(
                    409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        return player;
    }

    private CubeCapture captureCube(LocalPlayer player) throws ClientException {
        NavSnapshot snapshot = navBody.captureSceneCube(PERCEPTION_SIZE);
        String dimension = minecraft.level.dimension().location().toString();
        String biome = minecraft.level
                .getBiome(player.blockPosition())
                .unwrapKey()
                .map(key -> key.location().toString())
                .orElse("");
        return new CubeCapture(
                snapshot,
                dimension,
                biome,
                Math.floorMod(minecraft.level.getDayTime(), 24_000L),
                weather(),
                player.getHealth(),
                player.getFoodData().getFoodLevel());
    }

    private record CubeCapture(
            NavSnapshot snapshot,
            String dimension,
            String biome,
            long timeOfDay,
            String weather,
            double health,
            int food) {}

    private String weather() {
        if (minecraft.level.isThundering()) {
            return "thunder";
        }
        return minecraft.level.isRaining() ? "rain" : "clear";
    }

    private List<SceneProbe.EntitySample> nearbyEntities(LocalPlayer player, int radius) {
        List<Entity> nearby = minecraft.level.getEntities(
                player,
                player.getBoundingBox().inflate(radius),
                entity -> entity != player && entity.isAlive() && entity instanceof LivingEntity);
        List<SceneProbe.EntitySample> samples = new ArrayList<>(Math.min(nearby.size(), 16));
        for (Entity entity : nearby) {
            samples.add(new SceneProbe.EntitySample(
                    BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString(),
                    categoryOf(entity),
                    entity.getX(),
                    entity.getY(),
                    entity.getZ()));
        }
        return samples;
    }

    private static SceneProbe.EntityCategory categoryOf(Entity entity) {
        if (entity instanceof Player) {
            return SceneProbe.EntityCategory.PLAYER;
        }
        if (entity instanceof Enemy) {
            return SceneProbe.EntityCategory.HOSTILE;
        }
        if (entity instanceof Animal
                || entity instanceof AbstractVillager
                || entity instanceof WaterAnimal
                || entity instanceof AmbientCreature) {
            return SceneProbe.EntityCategory.PASSIVE;
        }
        return SceneProbe.EntityCategory.OTHER;
    }
}
