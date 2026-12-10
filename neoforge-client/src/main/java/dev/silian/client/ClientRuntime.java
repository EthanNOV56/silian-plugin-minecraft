package dev.silian.client;

import com.google.gson.JsonObject;
import dev.silian.client.debug.DebugRuntimeInfo;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientChatEvent;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ClientRuntime {
    private static final Logger CONSOLE_LOGGER = LoggerFactory.getLogger(ClientRuntime.class);

    private final Minecraft minecraft;
    private final String modVersion;
    private final String runId = UUID.randomUUID().toString();
    private ClientLogger logger;
    private LocalPlayerController controller;
    private EventPushBus eventPushBus;
    private WsV2Server wsServer;
    private boolean closed;

    public ClientRuntime(Minecraft minecraft, String modVersion) {
        this.minecraft = minecraft;
        this.modVersion = modVersion;
    }

    public void start() {
        long started = System.nanoTime();
        String serverVersion = serverVersion();
        try {
            Path gameDirectory = minecraft.gameDirectory.toPath();
            logger = new ClientLogger(gameDirectory, runId, serverVersion);
            ClientConfig config = ClientConfig.load(gameDirectory.resolve("silian-client").resolve("config.json"));
            logger.addSecret(config.token());
            controller = new LocalPlayerController(minecraft, logger, debugRuntimeInfo(serverVersion));
            eventPushBus = new EventPushBus();
            controller.setEventPushBus(eventPushBus);
            JsonObject details = new JsonObject();
            details.addProperty("enabled", config.enabled());
            details.addProperty("listen_address", config.bindHost());
            details.addProperty("port", config.port());
            details.addProperty("protocol", "ws_v2");
            if (!config.enabled()) {
                logger.log("INFO", "ws_start", null, null, "disabled", elapsed(started), null, details);
                CONSOLE_LOGGER.info("Silian client L2 v2 WebSocket server is disabled");
                return;
            }
            wsServer = new WsV2Server(config, controller, logger, eventPushBus, modVersion, runId, serverVersion);
            wsServer.start();
            logger.log("INFO", "ws_start", null, null, "listening", elapsed(started), null, details);
            CONSOLE_LOGGER.info(
                    "Silian client L2 v2 WebSocket listening on ws://{}:{}/v2/ws with Bearer auth",
                    config.bindHost(),
                    wsServer.boundPort());
        } catch (Throwable throwable) {
            if (wsServer != null) {
                wsServer.close();
                wsServer = null;
            }
            if (logger != null) {
                logger.log(
                        "ERROR",
                        "ws_start",
                        null,
                        null,
                        "error",
                        elapsed(started),
                        ClientLogger.errorText(throwable),
                        null);
            }
            CONSOLE_LOGGER.error("Silian client L2 v2 WebSocket failed to start: {}", ClientLogger.errorText(throwable));
        }
    }

    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        long started = System.nanoTime();
        // Best-effort lifecycle signal before closing the WebSocket server.
        if (controller != null) {
            controller.publishStopping(ClientEvents.REASON_SHUTDOWN);
            controller.shutdownDebugRecorder();
        }
        if (wsServer != null) {
            wsServer.close();
            wsServer = null;
        }
        if (logger != null) {
            logger.log("INFO", "ws_stop", null, null, "stopped", elapsed(started), null, null);
        }
    }

    public void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        if (controller != null) {
            controller.onLoggingIn(event);
        }
    }

    public void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (controller != null) {
            controller.onLoggingOut(event);
        }
    }

    public void onClone(ClientPlayerNetworkEvent.Clone event) {
        if (controller != null) {
            controller.onClone();
        }
    }

    public void onClientTick() {
        if (controller != null) {
            controller.onClientTick();
        }
    }

    public void onMovementInput(MovementInputUpdateEvent event) {
        if (controller != null) {
            controller.onMovementInput(event);
        }
    }

    public void onRenderFramePre(RenderFrameEvent.Pre event) {
        if (controller != null) {
            controller.onRenderFramePre();
        }
    }

    public void onRenderFramePost(RenderFrameEvent.Post event) {
        if (controller != null) {
            controller.onRenderFramePost();
        }
    }

    public void onChatReceived(ClientChatReceivedEvent event) {
        if (controller != null) {
            controller.onChatReceived(event);
        }
    }

    public void onChat(ClientChatEvent event) {
        if (controller != null) {
            controller.onChat(event);
        }
    }

    private DebugRuntimeInfo debugRuntimeInfo(String serverVersion) {
        String minecraftVersion = SharedConstants.getCurrentVersion().getName();
        String neoForgeVersion = ModList.get()
                .getModContainerById("neoforge")
                .map(container -> container.getModInfo().getVersion().toString())
                .orElse("unknown");
        String jarName = "unknown";
        String jarSha256 = "unknown";
        try {
            Path[] jar = {null};
            ModList.get().forEachModFile(file -> {
                if (jar[0] != null) {
                    return;
                }
                for (var info : file.getModInfos()) {
                    if (SilianClientMod.MOD_ID.equals(info.getModId())) {
                        jar[0] = file.getFilePath();
                        return;
                    }
                }
            });
            if (jar[0] != null) {
                jarName = jar[0].getFileName().toString();
                jarSha256 = sha256(jar[0]);
            }
        } catch (Throwable ignored) {
            // Version/JAR metadata is best effort; recording still works.
        }
        return new DebugRuntimeInfo(
                modVersion,
                minecraftVersion,
                neoForgeVersion,
                serverVersion,
                runId,
                jarName,
                jarSha256);
    }

    private static String sha256(Path file) {
        try {
            if (Files.size(file) > 64L * 1024L * 1024L) {
                return "unknown";
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    digest.update(buffer, 0, read);
                }
            }
            StringBuilder builder = new StringBuilder(64);
            for (byte value : digest.digest()) {
                builder.append(Character.forDigit((value >>> 4) & 0xF, 16));
                builder.append(Character.forDigit(value & 0xF, 16));
            }
            return builder.toString();
        } catch (Exception exception) {
            return "unknown";
        }
    }

    private String serverVersion() {
        String neoForgeVersion = ModList.get()
                .getModContainerById("neoforge")
                .map(container -> container.getModInfo().getVersion().toString())
                .orElse("unknown");
        return "Minecraft " + SharedConstants.getCurrentVersion().getName() + " / NeoForge " + neoForgeVersion;
    }

    private static long elapsed(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
