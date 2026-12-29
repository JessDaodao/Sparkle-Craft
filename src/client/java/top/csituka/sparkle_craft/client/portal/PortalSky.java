package top.csituka.sparkle_craft.client.portal;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.render.DimensionEffects;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3f;

final class PortalSky {
    private static final Identifier SUN = new Identifier("textures/environment/sun.png");
    private static final Identifier MOON = new Identifier("textures/environment/moon_phases.png");
    private static final Identifier CLOUDS = new Identifier("textures/environment/clouds.png");
    private static final Identifier END = new Identifier("textures/environment/end_sky.png");

    static Vector3f configure(ShaderProgram shader, PortalRegion region, PortalCamera camera, float delta) {
        var client = MinecraftClient.getInstance();
        var world = region.world;
        var dimension = world.getDimensionEffects();
        var biome = region.biome(BlockPos.ofFloored(region.center));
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
        shader.addSampler("EndSky", textures.getTexture(END));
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

    private static void desaturate(Vector3f color, float strength, float scale) {
        float gray = (color.x * 0.3f + color.y * 0.59f + color.z * 0.11f) * scale;
        color.lerp(new Vector3f(gray), strength * 0.75f);
    }
}
