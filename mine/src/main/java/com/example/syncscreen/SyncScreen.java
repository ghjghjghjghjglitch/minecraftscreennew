package com.example.syncscreen;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.*;

@Mod("syncscreen")
public class SyncScreen {
    static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks("syncscreen");
    static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("syncscreen");
    static final DeferredRegister<BlockEntityType<?>> ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, "syncscreen");

    static final DeferredBlock<PanelBlock> PANEL = BLOCKS.register("panel",
        () -> new PanelBlock(BlockBehaviour.Properties.of().strength(1.5f).noOcclusion()
            .lightLevel(s -> s.getValue(PanelBlock.GLOW) * 6)));
    static final DeferredItem<?> PANEL_ITEM = ITEMS.registerSimpleBlockItem("panel", PANEL);
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PanelEntity>> PANEL_ENTITY =
        ENTITIES.register("panel", () -> BlockEntityType.Builder.of(PanelEntity::new, PANEL.get()).build(null));

    public SyncScreen(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) e.accept(PANEL_ITEM.get());
        });
        bus.addListener((RegisterPayloadHandlersEvent e) -> {
            var r = e.registrar("2");
            r.playToServer(Net.Action.TYPE, Net.Action.CODEC, (p, ctx) -> Server.action(p, ctx.player()));
            r.playToServer(Net.Upload.TYPE, Net.Upload.CODEC, (p, ctx) -> Server.upload(p, ctx.player()));
            r.playToClient(Net.Chunk.TYPE, Net.Chunk.CODEC, (p, ctx) -> ClientMedia.receive(p));
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> Server.sendDownloads(e.getServer()));
    }
}
