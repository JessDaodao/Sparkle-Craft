package top.csituka.sparkle_craft.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import top.csituka.sparkle_craft.sparkle_craft;

public final class PendantBackground {
    private static final Identifier NEBULA = new Identifier(sparkle_craft.MOD_ID, "textures/gui/pendant_nebula.png");
    private static ShaderProgram fluid;

    private PendantBackground() {}

    public static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> context.register(
                new Identifier(sparkle_craft.MOD_ID, "pendant_fluid"), VertexFormats.POSITION_TEXTURE, shader -> fluid = shader));
    }

    public static void draw(DrawContext context, long elapsed, float fade) {
        int width = context.getScaledWindowWidth();
        int height = context.getScaledWindowHeight();
        var matrix = context.getMatrices().peek().getPositionMatrix();
        context.setShaderColor(1, 1, 1, fade);
        ShaderProgram previousShader = RenderSystem.getShader();
        int previousTexture = RenderSystem.getShaderTexture(0);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            RenderSystem.setShaderTexture(0, NEBULA);
            if (fluid == null) {
                RenderSystem.setShader(GameRenderer::getPositionTexProgram);
            } else {
                fluid.getUniform("Seconds").set(elapsed / 1000f);
                RenderSystem.setShader(() -> fluid);
            }
            var buffer = Tessellator.getInstance().getBuffer();
            buffer.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE);
            buffer.vertex(matrix, 0, 0, 0).texture(0, 0).next();
            buffer.vertex(matrix, 0, height, 0).texture(0, 1).next();
            buffer.vertex(matrix, width, height, 0).texture(1, 1).next();
            buffer.vertex(matrix, width, 0, 0).texture(1, 0).next();
            BufferRenderer.drawWithGlobalProgram(buffer.end());
        } finally {
            RenderSystem.setShader(() -> previousShader);
            RenderSystem.setShaderTexture(0, previousTexture);
            context.setShaderColor(1, 1, 1, 1);
            RenderSystem.disableBlend();
        }
    }
}
