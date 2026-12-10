package dev.silian.client;

import com.mojang.serialization.Dynamic;
import java.io.IOException;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.server.WorldStem;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.util.DirectoryLock;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;
import net.minecraft.world.level.validation.ContentValidationException;

/**
 * Minecraft adapter for the dedicated singleplayer opener. It only opens an
 * existing allowlisted world; it never creates, selects, deletes or resets a
 * world. The blocking part is strictly on the client thread.
 */
final class MinecraftWorldDriver implements WorldDriver {
    private final Minecraft minecraft;

    MinecraftWorldDriver(Minecraft minecraft) {
        this.minecraft = minecraft;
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
    public WorldGameState gameState() {
        boolean singleplayer = minecraft.hasSingleplayerServer() || minecraft.isLocalServer();
        boolean playerPresent = minecraft.player != null;
        boolean levelPresent = minecraft.level != null;
        boolean connectionPresent = minecraft.getConnection() != null;
        boolean connectingScreen = minecraft.screen instanceof ConnectScreen;
        boolean multiplayer = !singleplayer
                && (connectionPresent
                        || minecraft.getCurrentServer() != null
                        || playerPresent
                        || levelPresent
                        || connectingScreen);
        boolean published = minecraft.hasSingleplayerServer() && minecraft.getSingleplayerServer().isPublished();
        return new WorldGameState(
                playerPresent,
                levelPresent,
                connectionPresent,
                singleplayer,
                minecraft.isPaused(),
                published,
                minecraft.screen == null,
                StatusProjection.screenName(minecraft.screen),
                StatusProjection.mode(singleplayer, multiplayer),
                connectingScreen);
    }

    @Override
    public WorldPrepared prepare(String worldId) throws ClientException {
        Path world = WorldIds.resolveExisting(minecraft.getLevelSource().getBaseDir(), worldId);
        try {
            if (DirectoryLock.isLocked(world)) {
                throw new ClientException(423, "world_locked", "The singleplayer world is locked by another process");
            }
        } catch (OverlappingFileLockException exception) {
            throw new ClientException(409, "already_loaded", "This JVM already holds the singleplayer world lock");
        } catch (IOException exception) {
            throw new ClientException(423, "world_locked", "The singleplayer world lock could not be checked");
        }

        LevelStorageSource.LevelStorageAccess access;
        try {
            access = minecraft.getLevelSource().validateAndCreateAccess(worldId);
        } catch (OverlappingFileLockException exception) {
            throw new ClientException(409, "already_loaded", "This JVM already holds the singleplayer world lock");
        } catch (DirectoryLock.LockException exception) {
            throw new ClientException(423, "world_locked", "The singleplayer world is locked by another process");
        } catch (ContentValidationException exception) {
            throw new ClientException(403, "world_symlink_forbidden", "The singleplayer world contains a forbidden symlink");
        } catch (IOException exception) {
            throw new ClientException(500, "world_open_failed", "The singleplayer world access could not be created");
        }

        try {
            Dynamic<?> dataTag = access.getDataTag();
            LevelSummary summary = access.getSummary(dataTag);
            access.readAdditionalLevelSaveData(false);
            if (!summary.isCompatible() || summary.requiresManualConversion()) {
                throw new ClientException(422, "world_incompatible", "The singleplayer world is not compatible with this client");
            }
            return new MinecraftWorldPrepared(worldId, summary.getLevelName(), access, dataTag);
        } catch (ClientException exception) {
            access.safeClose();
            throw exception;
        } catch (IOException | RuntimeException exception) {
            access.safeClose();
            throw new ClientException(422, "world_corrupt", "The singleplayer world data is unreadable");
        }
    }

    @Override
    public void load(WorldPrepared prepared) throws ClientException {
        if (!(prepared instanceof MinecraftWorldPrepared minecraftPrepared)) {
            throw new ClientException(500, "world_open_failed", "The singleplayer world handle is invalid");
        }
        WorldGameState current = gameState();
        if (current.singleplayerLoaded()
                || current.playerPresent()
                || current.levelPresent()
                || current.connectionPresent()
                || current.connectingScreen()) {
            throw new ClientException(409, "world_busy", "A world became active before the singleplayer load started");
        }
        PackRepository packs;
        try {
            packs = ServerPacksSource.createPackRepository(minecraftPrepared.access);
        } catch (Throwable throwable) {
            minecraftPrepared.close();
            throw new ClientException(500, "world_open_failed", "The singleplayer world packs could not be prepared");
        }

        WorldStem stem = null;
        try {
            stem = minecraft.createWorldOpenFlows().loadWorldStem(minecraftPrepared.dataTag, false, packs);
            minecraft.doWorldLoad(minecraftPrepared.access, packs, stem, false);
            minecraftPrepared.transfer();
        } catch (Throwable throwable) {
            if (stem != null) {
                try {
                    stem.close();
                } catch (Throwable ignored) {
                    // Best-effort cleanup; the original failure is what matters.
                }
            }
            minecraftPrepared.close();
            throw new ClientException(500, "world_open_failed", "The singleplayer world could not be loaded");
        }
    }

    @Override
    public void close(WorldPrepared prepared) {
        if (prepared != null) {
            prepared.close();
        }
    }

    private static final class MinecraftWorldPrepared implements WorldPrepared {
        private final String id;
        private final String name;
        private final LevelStorageSource.LevelStorageAccess access;
        private final Dynamic<?> dataTag;
        private boolean owned = true;

        private MinecraftWorldPrepared(
                String id, String name, LevelStorageSource.LevelStorageAccess access, Dynamic<?> dataTag) {
            this.id = id;
            this.name = name;
            this.access = access;
            this.dataTag = dataTag;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String name() {
            return name;
        }

        private synchronized void transfer() {
            owned = false;
        }

        @Override
        public synchronized void close() {
            if (owned) {
                owned = false;
                access.safeClose();
            }
        }
    }
}
