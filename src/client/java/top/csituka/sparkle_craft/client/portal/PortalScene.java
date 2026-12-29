package top.csituka.sparkle_craft.client.portal;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.List;

final class PortalScene {
    private static final Identifier MASK = new Identifier(sparkle_craft.MOD_ID, "textures/entity/triangle_portal.png");
    private static final BufferBuilder QUAD = new BufferBuilder(256);
    private static ShaderProgram surface;
    private static ShaderProgram sky;
    private static ShaderProgram terrain;
    private static SimpleFramebuffer target;

    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            context.register(new Identifier(sparkle_craft.MOD_ID, "portal_surface"), VertexFormats.POSITION_TEXTURE, shader -> {
                PortalWindows.clear(true);
                surface = shader;
            });
            context.register(new Identifier(sparkle_craft.MOD_ID, "portal_sky"), VertexFormats.POSITION, shader -> sky = shader);
            context.register(new Identifier(sparkle_craft.MOD_ID, "portal_terrain"), VertexFormats.POSITION_COLOR_TEXTURE_LIGHT_NORMAL,
                    shader -> terrain = shader);
        });
    }

    static boolean available() {
        return surface != null && sky != null && terrain != null;
    }

    static void release() {
        if (target != null) {
            int previous = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
            target.delete();
            target = null;
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, previous);
        }
    }

    static void draw(WorldRenderContext context, PortalWindows.Surface window, PortalWindows.View view, int ticks,
                     PortalRenderState state) {
        Matrix4f pose = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(window.pose());
        Matrix4f projection = context.projectionMatrix();
        Matrix4f matrix = new Matrix4f(projection).mul(pose);
        int width = state.viewport[2];
        int height = state.viewport[3];
        PortalCamera.Bounds bounds = PortalCamera.Bounds.of(matrix, window.size(), width, height);
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        float reveal = 0;
        boolean rendered = false;
        if (view != null && view.ready()) {
            try {
                PortalCamera camera = new PortalCamera(pose, projection, view.region.yaw, bounds, width, height);
                renderDestination(context, view, camera, bounds, width, height, null);
                reveal = view.reveal(context.tickDelta());
                rendered = true;
            } catch (RuntimeException error) {
                view.fail(error);
            } finally {
                state.restoreTarget();
            }
        }
        if (rendered || PortalWindows.needsMask(window.portal())) {
            drawSurface(matrix, window.size(), reveal, ((ticks % 72000) + context.tickDelta()) / 20);
        }
    }

    static void drawPassage(WorldRenderContext context, PortalHandoff passage, Matrix4f pose, float opacity,
                            PortalRenderState state) {
        int width = state.viewport[2];
        int height = state.viewport[3];
        if (width <= 0 || height <= 0) {
            return;
        }
        PortalCamera.Bounds screen = new PortalCamera.Bounds(0, 0, width, height);
        PortalCamera camera = new PortalCamera(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose),
                context.projectionMatrix(), screen);
        renderDestination(context, passage.view, camera, screen, width, height, passage);
        state.restoreTarget();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        surface.addSampler("Mask", target);
        surface.addSampler("Scene", target);
        surface.getUniform("PortalMatrix").set(new Matrix4f());
        surface.getUniform("Reveal").set(1f);
        surface.getUniform("Opacity").set(opacity);
        QUAD.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE);
        QUAD.vertex(-1, -1, 0).texture(0, 0).next();
        QUAD.vertex(1, -1, 0).texture(1, 0).next();
        QUAD.vertex(1, 1, 0).texture(1, 1).next();
        QUAD.vertex(-1, 1, 0).texture(0, 1).next();
        drawQuad(surface, opacity < 1);
    }

    private static void renderDestination(WorldRenderContext context, PortalWindows.View view, PortalCamera camera,
                                          PortalCamera.Bounds bounds, int width, int height, PortalHandoff passage) {
        if (target == null) {
            target = new SimpleFramebuffer(width, height, true, MinecraftClient.IS_SYSTEM_MAC);
        } else if (target.textureWidth != width || target.textureHeight != height) {
            target.resize(width, height, MinecraftClient.IS_SYSTEM_MAC);
        }
        target.beginWrite(true);
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.enableScissor(bounds.x(), bounds.y(), bounds.width(), bounds.height());
        RenderSystem.depthMask(true);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, MinecraftClient.IS_SYSTEM_MAC);
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        Vector3f fog = PortalSky.configure(sky, view.region, camera, context.tickDelta());
        QUAD.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION);
        QUAD.vertex(-1, -1, 0).next();
        QUAD.vertex(1, -1, 0).next();
        QUAD.vertex(1, 1, 0).next();
        QUAD.vertex(-1, 1, 0).next();
        drawQuad(sky, false);

        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.enableCull();
        List<PortalTerrain.Mesh> meshes = view.terrain.visible(camera.frustum, camera.eye);
        context.lightmapTextureManager().enable();
        terrain.addSampler("Atlas", MinecraftClient.getInstance().getTextureManager().getTexture(SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE));
        terrain.addSampler("Lightmap", RenderSystem.getShaderTexture(2));
        terrain.modelViewMat.set(camera.view);
        terrain.projectionMat.set(camera.projection);
        terrain.getUniform("Through").set(camera.through);
        terrain.getUniform("Horizon").set(fog);
        terrain.getUniform("Range").set(PortalTerrain.RANGE);
        drawTerrain(meshes, false);
        view.objects.draw(context, view, camera, target, fog, passage);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        drawTerrain(meshes, true);
        PortalWeather.draw(terrain, view.region, camera, context.tickDelta());
    }

    private static void drawTerrain(List<PortalTerrain.Mesh> meshes, boolean translucent) {
        var layer = terrain.getUniform("Layer");
        terrain.bind();
        try {
            if (translucent) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
            } else {
                RenderSystem.disableBlend();
            }
            PortalTerrain.Layer previous = null;
            for (PortalTerrain.Mesh mesh : meshes) {
                if ((mesh.layer() == PortalTerrain.Layer.TRANSLUCENT) != translucent) {
                    continue;
                }
                if (previous != mesh.layer()) {
                    previous = mesh.layer();
                    layer.set(previous.ordinal());
                    layer.upload();
                }
                terrain.chunkOffset.set(mesh.offset());
                terrain.chunkOffset.upload();
                mesh.vertices().bind();
                mesh.vertices().draw();
            }
        } finally {
            VertexBuffer.unbind();
            terrain.unbind();
        }
    }

    private static void drawSurface(Matrix4f matrix, float size, float reveal, float seconds) {
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        Object mask = reveal >= 1 ? target : MinecraftClient.getInstance().getTextureManager().getTexture(MASK);
        surface.addSampler("Mask", mask);
        surface.addSampler("Scene", reveal > 0 ? target : mask);
        surface.getUniform("PortalMatrix").set(matrix);
        surface.getUniform("Reveal").set(reveal);
        surface.getUniform("Opacity").set(1f);
        surface.getUniform("Seconds").set(seconds);
        float half = PortalCamera.HALF * size;
        float third = PortalCamera.THIRD * size;
        QUAD.begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_TEXTURE);
        QUAD.vertex(-half, third, 0).texture(0, 0).next();
        QUAD.vertex(half, third, 0).texture(1, 0).next();
        QUAD.vertex(0, -2 * third, 0).texture(0.5f, 1).next();
        drawQuad(surface, false);
    }

    private static void drawQuad(ShaderProgram program, boolean blend) {
        program.bind();
        try {
            if (blend) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
            } else {
                RenderSystem.disableBlend();
            }
            BufferRenderer.draw(QUAD.end());
        } finally {
            program.unbind();
        }
    }
}
