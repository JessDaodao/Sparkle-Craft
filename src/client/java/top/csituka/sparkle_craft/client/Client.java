package top.csituka.sparkle_craft.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.gui.screen.ingame.HandledScreens;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactories;
import top.csituka.sparkle_craft.block.ModBlocks;
import top.csituka.sparkle_craft.block.entity.ModBlockEntities;
import top.csituka.sparkle_craft.client.portal.PortalWindows;
import top.csituka.sparkle_craft.client.render.FlyBeaconBarrierRenderer;
import top.csituka.sparkle_craft.client.render.FlyBeaconBlockEntityRenderer;
import top.csituka.sparkle_craft.client.render.ManaPipeBlockEntityRenderer;
import top.csituka.sparkle_craft.client.render.ManaTankBlockEntityRenderer;
import top.csituka.sparkle_craft.client.render.PendantBackground;
import top.csituka.sparkle_craft.client.render.PendantPortalRenderer;
import top.csituka.sparkle_craft.client.render.TrianglePendantRenderer;
import top.csituka.sparkle_craft.client.screen.CrystalManaExtractorScreen;
import top.csituka.sparkle_craft.client.screen.FlyBeaconScreen;
import top.csituka.sparkle_craft.client.screen.ManaTankScreen;
import top.csituka.sparkle_craft.client.screen.PendantScreen;
import top.csituka.sparkle_craft.item.ModItems;
import top.csituka.sparkle_craft.portal.PendantTravel;
import top.csituka.sparkle_craft.portal.PendantWaypoint;
import top.csituka.sparkle_craft.screen.ModScreenHandlers;

public class Client implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        ModItems.TRIANGLE_PENDANT.setRenderProviderFactory(TrianglePendantRenderer::new);
        EntityRendererRegistry.register(PendantTravel.PORTAL, PendantPortalRenderer::new);
        PendantBackground.register();
        PortalWindows.register();
        ClientPlayNetworking.registerGlobalReceiver(PendantTravel.OPEN, (client, handler, buf, sender) -> {
            int token = buf.readInt();
            var dimensions = buf.readList(PendantTravel.Destinations::read);
            client.execute(() -> {
                if (client.world != null && client.getNetworkHandler() == handler && !dimensions.isEmpty()) {
                    client.setScreen(new PendantScreen(token, dimensions));
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(PendantTravel.WAYPOINTS, (client, handler, buf, sender) -> {
            int token = buf.readInt();
            int dimension = buf.readVarInt();
            var points = PendantWaypoint.readList(buf);
            client.execute(() -> {
                if (client.getNetworkHandler() == handler && client.currentScreen instanceof PendantScreen screen) {
                    screen.updateWaypoints(token, dimension, points);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(PendantTravel.RESULT, (client, handler, buf, sender) -> {
            int token = buf.readInt();
            var result = buf.readEnumConstant(PendantTravel.Result.class);
            client.execute(() -> {
                if (client.getNetworkHandler() == handler && client.currentScreen instanceof PendantScreen screen) {
                    screen.handleResult(token, result);
                }
            });
        });
        HandledScreens.register(ModScreenHandlers.CRYSTAL_MANA_EXTRACTOR, CrystalManaExtractorScreen::new);
        HandledScreens.register(ModScreenHandlers.FLY_BEACON, FlyBeaconScreen::new);
        HandledScreens.register(ModScreenHandlers.MANA_TANK, ManaTankScreen::new);
        BlockRenderLayerMap.INSTANCE.putBlock(ModBlocks.MANA_PIPE, RenderLayer.getTranslucent());
        BlockRenderLayerMap.INSTANCE.putBlock(ModBlocks.MANA_TANK, RenderLayer.getTranslucent());
        BlockRenderLayerMap.INSTANCE.putBlock(ModBlocks.LARGE_MANA_TANK,
                RenderLayer.getTranslucent());
        BlockEntityRendererFactories.register(ModBlockEntities.MANA_PIPE,
                ManaPipeBlockEntityRenderer::new);
        BlockEntityRendererFactories.register(ModBlockEntities.MANA_TANK,
                ManaTankBlockEntityRenderer::new);
        BlockEntityRendererFactories.register(ModBlockEntities.LARGE_MANA_TANK,
                ManaTankBlockEntityRenderer::new);
        BlockEntityRendererFactories.register(ModBlockEntities.FLY_BEACON,
                FlyBeaconBlockEntityRenderer::new);
        FlyBeaconBarrierRenderer.register();
    }
}
