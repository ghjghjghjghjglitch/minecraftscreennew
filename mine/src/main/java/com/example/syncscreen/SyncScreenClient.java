package com.example.syncscreen;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = "syncscreen", dist = Dist.CLIENT)
public class SyncScreenClient {
    public SyncScreenClient(IEventBus bus) {
        bus.addListener((EntityRenderersEvent.RegisterRenderers e) ->
            e.registerBlockEntityRenderer(SyncScreen.PANEL_ENTITY.get(), ctx -> new PanelRenderer()));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> ClientMedia.tick());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> ClientMedia.clear());
    }
}
