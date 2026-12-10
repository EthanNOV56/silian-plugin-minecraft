package dev.silian.client;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientChatEvent;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = SilianClientMod.MOD_ID, dist = Dist.CLIENT)
public final class SilianClientMod {
    public static final String MOD_ID = "silian_client";

    private final String modVersion;
    private ClientRuntime runtime;

    public SilianClientMod(IEventBus modEventBus, ModContainer modContainer) {
        this.modVersion = modContainer.getModInfo().getVersion().toString();
        modEventBus.addListener(this::onClientSetup);
        NeoForge.EVENT_BUS.register(this);
        Runtime.getRuntime().addShutdownHook(new Thread(this::closeRuntime, "silian-client-shutdown"));
    }

    private void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            runtime = new ClientRuntime(Minecraft.getInstance(), modVersion);
            runtime.start();
        });
    }

    private void closeRuntime() {
        if (runtime != null) {
            runtime.close();
            runtime = null;
        }
    }

    @SubscribeEvent
    public void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        if (runtime != null) {
            runtime.onLoggingIn(event);
        }
    }

    @SubscribeEvent
    public void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (runtime != null) {
            runtime.onLoggingOut(event);
        }
    }

    @SubscribeEvent
    public void onClone(ClientPlayerNetworkEvent.Clone event) {
        if (runtime != null) {
            runtime.onClone(event);
        }
    }

    @SubscribeEvent
    public void onClientTick(ClientTickEvent.Post event) {
        if (runtime != null) {
            runtime.onClientTick();
        }
    }

    @SubscribeEvent
    public void onMovementInput(MovementInputUpdateEvent event) {
        if (runtime != null) {
            runtime.onMovementInput(event);
        }
    }

    @SubscribeEvent
    public void onRenderFramePre(RenderFrameEvent.Pre event) {
        if (runtime != null) {
            runtime.onRenderFramePre(event);
        }
    }

    @SubscribeEvent
    public void onRenderFramePost(RenderFrameEvent.Post event) {
        if (runtime != null) {
            runtime.onRenderFramePost(event);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onChatReceived(ClientChatReceivedEvent event) {
        if (runtime != null) {
            runtime.onChatReceived(event);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onChat(ClientChatEvent event) {
        if (runtime != null) {
            runtime.onChat(event);
        }
    }
}
