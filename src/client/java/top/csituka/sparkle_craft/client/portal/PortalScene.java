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
import top.csituka.sparkle_craft.portal.PendantPortalEntity;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.List;

final class PortalScene {
    private static final Identifier MASK = new Identifier(sparkle_craft.MOD_ID, "textures/entity/triangle_portal.png");
    private static final BufferBuilder QUAD = new BufferBuilder(256);
    private static ShaderProgram surface;
    private static ShaderProgram sky;
    private static ShaderProgram terrain;
    private static SimpleFramebuffer target;
    private static SimpleFramebuffer passageTarget;

    private record ReturnSurface(Matrix4f matrix, boolean rendered) {}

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
        releasePassage();
        delete(target);
        target = null;
    }

    static void releasePassage() {
        delete(passageTarget);
        passageTarget = null;
    }

    private static void delete(SimpleFramebuffer buffer) {
        if (buffer != null) {
            int previous = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
            buffer.delete();
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, previous);
        }
    }

    private static SimpleFramebuffer resize(SimpleFramebuffer buffer, int width, int height) {
        if (buffer == null) {
            return new SimpleFramebuffer(width, height, true, MinecraftClient.IS_SYSTEM_MAC);
        }
        if (buffer.textureWidth != width || buffer.textureHeight != height) {
            buffer.resize(width, height, MinecraftClient.IS_SYSTEM_MAC);
        }
        return buffer;
    }

    static void draw(WorldRenderContext context, PortalWindows.Surface window, PortalWindows.View view,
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
        float reveal = renderWindow(context, view, pose, bounds, width, height) ? view.reveal(context.tickDelta()) : 0;
        state.restoreTarget();
        drawSurface(matrix, window.size(), reveal, context.tickDelta());
    }

    private static boolean renderWindow(WorldRenderContext context, PortalWindows.View view, Matrix4f pose,
                                        PortalCamera.Bounds bounds, int width, int height) {
        if (view == null || !view.displayable()) {
            return false;
        }
        try {
            PortalCamera camera = new PortalCamera(pose, context.projectionMatrix(), view.region.yaw, bounds, width, height);
            target = resize(target, width, height);
            renderDestination(context, view, camera, bounds, target, null, null);
            return true;
        } catch (RuntimeException error) {
            view.fail(error);
            return false;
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
        Matrix4f returnPose = new Matrix4f(camera.view).rotateY((float) -Math.toRadians(passage.view.region.yaw));
        Matrix4f returnMatrix = new Matrix4f(camera.projection).mul(returnPose);
        PortalCamera.Bounds bounds = PortalCamera.Bounds.of(returnMatrix, PendantPortalEntity.INNER_SCALE, width, height);
        ReturnSurface window = null;
        if (bounds.width() > 0 && bounds.height() > 0) {
            boolean rendered = renderWindow(context, passage.reverse, returnPose, bounds, width, height);
            window = new ReturnSurface(returnMatrix, rendered);
        }
        passageTarget = resize(passageTarget, width, height);
        renderDestination(context, passage.view, camera, screen, passageTarget, passage, window);
        state.restoreTarget();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        surface.addSampler("Mask", passageTarget);
        surface.addSampler("Scene", passageTarget);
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
                                          PortalCamera.Bounds bounds, SimpleFramebuffer output, PortalHandoff passage,
                                          ReturnSurface window) {
        output.beginWrite(true);
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.enableScissor(bounds.x(), bounds.y(), bounds.width(), bounds.height());
        RenderSystem.depthMask(true);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, MinecraftClient.IS_SYSTEM_MAC);
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        Vector3f fog = view.sky.configure(sky, view.region, camera, context.tickDelta(), view.terrain.ready());
        QUAD.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION);
        QUAD.vertex(-1, -1, 0).next();
        QUAD.vertex(1, -1, 0).next();
        QUAD.vertex(1, 1, 0).next();
        QUAD.vertex(-1, 1, 0).next();
        drawQuad(sky, false);

        try {
            PortalLightmap.begin(view.region.world, context.tickDelta());
            drawWorld(context, view, camera, output, passage, window, fog);
        } finally {
            PortalLightmap.end();
        }
    }

    private static void drawWorld(WorldRenderContext context, PortalWindows.View view, PortalCamera camera,
                                  SimpleFramebuffer output, PortalHandoff passage, ReturnSurface window, Vector3f fog) {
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
        terrain.getUniform("CaveFog").set(view.sky.caveFog());
        terrain.getUniform("Range").set(PortalTerrain.RANGE);
        drawTerrain(meshes, false);
        if (window != null) {
            drawSurface(window.matrix(), PendantPortalEntity.INNER_SCALE, window.rendered() ? 1 : 0, context.tickDelta());
            RenderSystem.enableCull();
        }
        view.objects.draw(context, view, camera, output, fog, passage);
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

    private static void drawSurface(Matrix4f matrix, float size, float reveal, float delta) {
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
        surface.getUniform("Seconds").set(((PortalWindows.ticks % 72000) + delta) / 20);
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
