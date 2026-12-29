package top.csituka.sparkle_craft.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import top.csituka.sparkle_craft.sparkle_craft;

public final class PendantBackground {
    private static ShaderProgram fluid;

    private PendantBackground() {}

    public static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> context.register(
                new Identifier(sparkle_craft.MOD_ID, "pendant_fluid"), VertexFormats.POSITION_TEXTURE, shader -> fluid = shader));
    }

    public static void draw(DrawContext context, long elapsed, float fade) {
        if (fluid == null) {
            return;
        }
        int width = context.getScaledWindowWidth();
        int height = context.getScaledWindowHeight();
        var matrix = context.getMatrices().peek().getPositionMatrix();
        context.setShaderColor(1, 1, 1, fade);
        ShaderProgram previousShader = RenderSystem.getShader();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            fluid.getUniform("Seconds").set(elapsed / 1000f);
            RenderSystem.setShader(() -> fluid);
            var buffer = Tessellator.getInstance().getBuffer();
            buffer.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE);
            buffer.vertex(matrix, 0, 0, 0).texture(0, 0).next();
            buffer.vertex(matrix, 0, height, 0).texture(0, 1).next();
            buffer.vertex(matrix, width, height, 0).texture(1, 1).next();
            buffer.vertex(matrix, width, 0, 0).texture(1, 0).next();
            BufferRenderer.drawWithGlobalProgram(buffer.end());
        } finally {
            RenderSystem.setShader(() -> previousShader);
            context.setShaderColor(1, 1, 1, 1);
            RenderSystem.disableBlend();
        }
    }
}
