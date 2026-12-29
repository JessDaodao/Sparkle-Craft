package top.csituka.sparkle_craft.client.portal;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.gl.VertexBuffer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

final class PortalRenderState implements AutoCloseable {
    final int[] viewport = new int[4];
    private final int[] scissor = new int[4];
    private final float[] clearColor = new float[4];
    private final float[] shaderColor = RenderSystem.getShaderColor().clone();
    private final Matrix4f textureMatrix = new Matrix4f(RenderSystem.getTextureMatrix());
    private final int framebuffer = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
    private final int readBuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
    private final boolean scissoring = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
    private final boolean culling = GL11.glIsEnabled(GL11.GL_CULL_FACE);
    private final boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
    private final boolean depthWrite = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
    private final int depthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
    private final boolean blending = GL11.glIsEnabled(GL11.GL_BLEND);
    private final int src = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
    private final int dst = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
    private final int srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
    private final int dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
    private final int[] textures = new int[12];
    private final int activeTexture = GlStateManager._getActiveTexture();
    private final int[] bound = new int[5];
    private final ShaderProgram shader = RenderSystem.getShader();

    PortalRenderState() {
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clearColor);
        if (scissoring) {
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, scissor);
        }
        for (int i = 0; i < textures.length; i++) {
            textures[i] = RenderSystem.getShaderTexture(i);
        }
        for (int i = 0; i < bound.length; i++) {
            RenderSystem.activeTexture(GL13.GL_TEXTURE0 + i);
            bound[i] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        }
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
    }

    void restoreTarget() {
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        if (readBuffer != framebuffer) {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readBuffer);
        }
        RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        if (scissoring) {
            RenderSystem.enableScissor(scissor[0], scissor[1], scissor[2], scissor[3]);
        } else {
            RenderSystem.disableScissor();
        }
    }

    @Override
    public void close() {
        VertexBuffer.unbind();
        restoreTarget();
        RenderSystem.setShader(() -> shader);
        RenderSystem.clearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
        RenderSystem.setShaderColor(shaderColor[0], shaderColor[1], shaderColor[2], shaderColor[3]);
        RenderSystem.setTextureMatrix(textureMatrix);
        for (int i = 0; i < textures.length; i++) {
            RenderSystem.setShaderTexture(i, textures[i]);
        }
        for (int i = 0; i < bound.length; i++) {
            RenderSystem.activeTexture(GL13.GL_TEXTURE0 + i);
            RenderSystem.bindTexture(bound[i]);
        }
        RenderSystem.activeTexture(activeTexture);
        RenderSystem.depthMask(depthWrite);
        RenderSystem.depthFunc(depthFunc);
        if (depth) {
            RenderSystem.enableDepthTest();
        } else {
            RenderSystem.disableDepthTest();
        }
        if (culling) {
            RenderSystem.enableCull();
        } else {
            RenderSystem.disableCull();
        }
        RenderSystem.blendFuncSeparate(src, dst, srcAlpha, dstAlpha);
        if (blending) {
            RenderSystem.enableBlend();
        } else {
            RenderSystem.disableBlend();
        }
    }
}
