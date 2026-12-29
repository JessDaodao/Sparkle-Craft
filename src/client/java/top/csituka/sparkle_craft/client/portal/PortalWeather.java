package top.csituka.sparkle_craft.client.portal;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.biome.Biome;

final class PortalWeather {
    private static final Identifier RAIN = new Identifier("textures/environment/rain.png");
    private static final Identifier SNOW = new Identifier("textures/environment/snow.png");
    private static final BufferBuilder DROPS = new BufferBuilder(16384);

    static void draw(ShaderProgram shader, PortalRegion region, PortalCamera camera, float delta) {
        float strength = region.world.getRainGradient(delta);
        if (strength <= 0 || !region.world.getDimension().hasSkyLight()) {
            return;
        }
        int radius = MinecraftClient.isFancyGraphicsOrBetter() ? 10 : 5;
        if (camera.eye.lengthSquared() > radius * radius * 4) {
            return;
        }
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        shader.chunkOffset.set(0f, 0f, 0f);
        shader.getUniform("Layer").set(PortalTerrain.Layer.TRANSLUCENT.ordinal());
        float time = (region.world.getTime() & 4095) + delta;
        try {
            drawType(shader, region, camera, radius, strength, time, false);
            drawType(shader, region, camera, radius, strength, time, true);
        } finally {
            if (DROPS.isBuilding()) {
                DROPS.end().release();
            }
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
        }
    }

    private static void drawType(ShaderProgram shader, PortalRegion region, PortalCamera camera, int radius,
                                 float strength, float time, boolean snow) {
        var eye = region.center.add(camera.eye.x, camera.eye.y, camera.eye.z);
        var center = BlockPos.ofFloored(eye);
        var pos = new BlockPos.Mutable();
        DROPS.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR_TEXTURE_LIGHT_NORMAL);
        for (int x = center.getX() - radius; x <= center.getX() + radius; x++) {
            for (int z = center.getZ() - radius; z <= center.getZ() + radius; z++) {
                float dx = (float) (x + 0.5 - eye.x);
                float dz = (float) (z + 0.5 - eye.z);
                float distance = MathHelper.sqrt(dx * dx + dz * dz);
                if (distance < 0.01f || distance >= radius) {
                    continue;
                }
                float px = (float) (x + 0.5 - region.center.x);
                float pz = (float) (z + 0.5 - region.center.z);
                float top = camera.eye.y + radius;
                pos.set(x, center.getY(), z);
                float bottom = Math.max(camera.eye.y - radius, (float) (region.precipitationHeight(pos) - region.center.y));
                if (bottom >= top || !camera.frustum.testAab(px - 0.5f, bottom, pz - 0.5f, px + 0.5f, top, pz + 0.5f)) {
                    continue;
                }
                pos.setY(Math.max(center.getY(), MathHelper.floor(bottom + region.center.y)));
                var type = region.biome(pos).getPrecipitation(pos);
                if (type != (snow ? Biome.Precipitation.SNOW : Biome.Precipitation.RAIN)) {
                    continue;
                }
                int light = WorldRenderer.getLightmapCoordinates(region, pos);
                float seed = (MathHelper.hashCode(x, 0, z) & 1023) / 1024f;
                float drift = snow ? 0.15f * MathHelper.sin(time * 0.027f + seed * 12) : 0;
                float fall = seed - time * (snow ? 0.0078125f : 0.125f);
                float alpha = strength * Math.min(1, (1 - distance / radius) * 2) * (snow ? 0.75f : 0.9f);
                float vx = dz * 0.5f / distance;
                float vz = -dx * 0.5f / distance;
                vertex(px - vx, top, pz - vz, drift, fall, alpha, light);
                vertex(px + vx, top, pz + vz, drift + 1, fall, alpha, light);
                vertex(px + vx, bottom, pz + vz, drift + 1, fall, alpha, light);
                vertex(px - vx, bottom, pz - vz, drift, fall, alpha, light);
            }
        }
        if (DROPS.isBatchEmpty()) {
            DROPS.endNullable();
            return;
        }
        shader.addSampler("Atlas", MinecraftClient.getInstance().getTextureManager().getTexture(snow ? SNOW : RAIN));
        shader.bind();
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            BufferRenderer.draw(DROPS.end());
        } finally {
            shader.unbind();
        }
    }

    private static void vertex(float x, float y, float z, float u, float fall, float alpha, int light) {
        DROPS.vertex(x, y, z).color(1f, 1f, 1f, alpha).texture(u, fall - y * 0.25f)
                .light(light).normal(0, 1, 0).next();
    }
}
