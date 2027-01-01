package com.mitc.client;

import com.mitc.Mitc;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.common.NeoForge;

/** 客户端专用入口：氦闪演出全屏叠加层（B4）与推进器光效（engine_thruster）。 */
@Mod(value = Mitc.MODID, dist = Dist.CLIENT)
public class MitcClient {
    public MitcClient(IEventBus modEventBus, ModContainer modContainer) {
        modEventBus.addListener(MitcClient::onRegisterGuiLayers);
        NeoForge.EVENT_BUS.addListener(MitcClient::onLoggingOut);
        NeoForge.EVENT_BUS.addListener(ClientThruster::onClientTick);
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(Mitc.MODID, "flash_overlay"), new FlashOverlay());
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientFlash.reset();
        ClientThruster.reset();
    }
}
