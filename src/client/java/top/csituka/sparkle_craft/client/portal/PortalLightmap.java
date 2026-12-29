package top.csituka.sparkle_craft.client.portal;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.RegistryKey;
import net.minecraft.world.World;

public final class PortalLightmap {
    private static LightmapTextureManager lightmap;
    private static ClientWorld preview;
    private static RegistryKey<World> dimension;
    private static int updated;

    static void begin(ClientWorld world, float delta) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (world.getRegistryKey() == client.world.getRegistryKey()) {
            return;
        }
        if (lightmap == null) {
            lightmap = new LightmapTextureManager(client.gameRenderer, client);
        }
        preview = world;
        if (dimension != world.getRegistryKey() || updated != PortalWindows.ticks) {
            lightmap.tick();
            lightmap.update(delta);
            dimension = world.getRegistryKey();
            updated = PortalWindows.ticks;
        }
    }

    public static ClientWorld worldFor(LightmapTextureManager manager, ClientWorld live) {
        return manager == lightmap && preview != null ? preview : live;
    }

    public static boolean enablePreview(LightmapTextureManager manager) {
        if (preview == null || manager == lightmap) {
            return false;
        }
        lightmap.enable();
        return true;
    }

    static void end() {
        preview = null;
    }

    static void close() {
        if (lightmap != null) {
            lightmap.close();
            lightmap = null;
            dimension = null;
        }
    }
}
