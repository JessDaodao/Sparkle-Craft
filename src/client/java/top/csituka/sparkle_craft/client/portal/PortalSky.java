package top.csituka.sparkle_craft.client.portal;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.render.DimensionEffects;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.LightType;
import org.joml.Vector3f;
import top.csituka.sparkle_craft.portal.PortalViewStream;

final class PortalSky implements AutoCloseable {
    private static final Identifier SUN = new Identifier("textures/environment/sun.png");
    private static final Identifier MOON = new Identifier("textures/environment/moon_phases.png");
    private static final Identifier CLOUDS = new Identifier("textures/environment/clouds.png");
    private static final Identifier END = new Identifier("textures/environment/end_sky.png");
    private static final int SIZE = PortalViewStream.SIDE * 16;
    private final short[][] heights = new short[PortalViewStream.COLUMN_COUNT][];
    private NativeImageBackedTexture surface;
    private final Vector3f caveFog = new Vector3f();

    Vector3f configure(ShaderProgram shader, PortalRegion region, PortalCamera camera, float delta, boolean terrainReady) {
        var client = MinecraftClient.getInstance();
        var world = region.world;
        var dimension = world.getDimensionEffects();
        BlockPos center = BlockPos.ofFloored(region.center);
        var biome = region.biome(center);
        float angle = world.getSkyAngle(delta);
        float radians = angle * MathHelper.TAU;
        float sun = MathHelper.clamp(MathHelper.cos(radians) * 2 + 0.5f, 0, 1);
        float rain = world.getRainGradient(delta);
        float thunder = world.getThunderGradient(delta);
        Vector3f sky = Vec3d.unpackRgb(biome.getSkyColor()).toVector3f().mul(sun);
        desaturate(sky, rain, 0.6f);
        desaturate(sky, thunder, 0.2f);
        if (world.getLightningTicksLeft() > 0) {
            sky.lerp(new Vector3f(0.8f, 0.8f, 1), 0.45f * Math.min(1, world.getLightningTicksLeft() - delta));
        }
        Vector3f fog = dimension.adjustFogColor(Vec3d.unpackRgb(biome.getFogColor()), sun).toVector3f();
        if (dimension.getSkyType() == DimensionEffects.SkyType.NORMAL) {
            fog.lerp(sky, 0.22f);
        }
        fog.mul(1 - rain * 0.5f, 1 - rain * 0.5f, 1 - rain * 0.4f).mul(1 - thunder * 0.5f);

        var textures = client.getTextureManager();
        shader.addSampler("Sun", textures.getTexture(SUN));
        shader.addSampler("Moon", textures.getTexture(MOON));
        shader.addSampler("Clouds", textures.getTexture(CLOUDS));
        var endSky = textures.getTexture(END);
        shader.addSampler("EndSky", endSky);
        boolean hasSky = dimension.getSkyType() == DimensionEffects.SkyType.NORMAL && world.getDimension().hasSkyLight();
        float skyLight = hasSky ? region.getLightLevel(LightType.SKY, center) / 15f : 1f;
        caveFog.set(fog);
        if (hasSky) {
            caveFog.mul(0.025f).add(0.008f, 0.008f, 0.012f);
        }
        if (hasSky && terrainReady) {
            updateSurface(region, center.getY());
        }
        shader.addSampler("Surface", surface == null ? endSky : surface);
        shader.getUniform("CaveFog").set(caveFog);
        shader.getUniform("Boundary").set((float) (region.center.x - region.minX * 16),
                (float) (region.center.y - center.getY()), (float) (region.center.z - region.minZ * 16),
                surface == null ? 0f : PortalTerrain.RANGE);
        shader.getUniform("SkyLight").set(skyLight);
        shader.getUniform("InverseViewProjection").set(camera.inverse);
        shader.getUniform("Eye").set(camera.eye);
        shader.getUniform("SkyType").set(switch (dimension.getSkyType()) {
            case NORMAL -> 0;
            case NONE -> 1;
            case END -> 2;
        });
        shader.getUniform("SkyColor").set(sky);
        shader.getUniform("Horizon").set(fog);
        shader.getUniform("Celestial").set(-MathHelper.sin(radians), MathHelper.cos(radians), world.getMoonPhase(), 1 - rain);
        float[] sunset = dimension.getFogColorOverride(angle, delta);
        if (sunset == null) {
            shader.getUniform("Sunset").set(0f, 0f, 0f, 0f);
        } else {
            shader.getUniform("Sunset").set(sunset);
        }
        float clouds = dimension.getCloudsHeight();
        boolean renderClouds = Float.isFinite(clouds) && client.options.getCloudRenderModeValue() != CloudRenderMode.OFF;
        double drift = (world.getTime() + delta) * 0.03;
        shader.getUniform("CloudOffset").set((float) ((region.center.x + camera.eye.x + drift) % 3072),
                renderClouds ? (float) (clouds - region.center.y - camera.eye.y) : 0f,
                (float) ((region.center.z + camera.eye.z + 3.96) % 3072));
        shader.getUniform("CloudColor").set(world.getCloudsColor(delta).toVector3f());
        return fog;
    }

    Vector3f caveFog() {
        return caveFog;
    }

    private void updateSurface(PortalRegion region, int baseY) {
        if (surface == null) {
            surface = new NativeImageBackedTexture(SIZE, SIZE, true);
        }
        boolean changed = false;
        for (int i = 0; i < heights.length; i++) {
            var column = region.columns[i];
            if (column == null || heights[i] == column.top()) {
                continue;
            }
            heights[i] = column.top();
            int x = i % PortalViewStream.SIDE * 16;
            int z = i / PortalViewStream.SIDE * 16;
            for (int j = 0; j < heights[i].length; j++) {
                int height = MathHelper.clamp(heights[i][j] - baseY + 128, 0, 255);
                surface.getImage().setColor(x + (j & 15), z + (j >> 4), 0xFF000000 | height);
            }
            changed = true;
        }
        if (changed) {
            surface.upload();
        }
    }

    @Override
    public void close() {
        if (surface != null) {
            surface.close();
            surface = null;
        }
    }

    private static void desaturate(Vector3f color, float strength, float scale) {
        float gray = (color.x * 0.3f + color.y * 0.59f + color.z * 0.11f) * scale;
        color.lerp(new Vector3f(gray), strength * 0.75f);
    }
}
