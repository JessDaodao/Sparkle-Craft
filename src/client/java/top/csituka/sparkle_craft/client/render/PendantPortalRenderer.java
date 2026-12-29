package top.csituka.sparkle_craft.client.render;

import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import org.joml.Vector3f;
import top.csituka.sparkle_craft.client.PendantAnimation;
import top.csituka.sparkle_craft.client.portal.PortalWindows;
import top.csituka.sparkle_craft.portal.PendantPortalEntity;
import top.csituka.sparkle_craft.sparkle_craft;

public final class PendantPortalRenderer extends EntityRenderer<PendantPortalEntity> {
    private static final Identifier CORE = new Identifier(sparkle_craft.MOD_ID, "textures/item/triangle_pendant.png");
    private static final Identifier SURFACE = new Identifier(sparkle_craft.MOD_ID, "textures/entity/triangle_portal.png");
    private static final float HALF = PendantPortalEntity.WIDTH / 2;
    private static final float THIRD = PendantPortalEntity.HEIGHT / 3;

    public PendantPortalRenderer(EntityRendererFactory.Context context) {
        super(context);
    }

    @Override
    public Identifier getTexture(PendantPortalEntity entity) {
        return SURFACE;
    }

    @Override
    public void render(PendantPortalEntity portal, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        long closing = portal.closingAge();
        float age = portal.openingAge() + (closing < 0 ? tickDelta : -closing);
        Vector3f origin = portal.origin();
        if ((age < 0 && origin.lengthSquared() == 0) || closing >= PendantPortalEntity.CLOSE_TICKS) {
            return;
        }
        float flight = 1 + age / PendantPortalEntity.FLIGHT_TICKS;
        float travel = PendantAnimation.smooth(flight);
        float turn = PendantAnimation.smooth((flight - 0.5f) * 2);
        float expansion = PendantAnimation.easeOut(age / PendantPortalEntity.EXPAND_TICKS);
        float scale = MathHelper.lerp(expansion, 0.075f, 1);
        if (closing >= 0) {
            scale *= 1 - PendantAnimation.easeIn((closing + tickDelta) / PendantPortalEntity.CLOSE_TICKS);
        }
        matrices.push();
        matrices.translate(origin.x * (1 - travel), MathHelper.lerp(travel, origin.y, THIRD * 2),
                origin.z * (1 - travel));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-portal.facing()));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(180 * (1 - turn)));
        float inner = MathHelper.lerp(expansion, 0.95f, PendantPortalEntity.INNER_SCALE);
        boolean submitted = PortalWindows.submit(portal, matrices.peek().getPositionMatrix(), expansion > 0 ? scale * inner : 0);
        matrices.scale(scale, scale, scale);

        MatrixStack.Entry pose = matrices.peek();
        VertexConsumer core = consumers.getBuffer(RenderLayer.getEntityTranslucentEmissive(CORE));
        float depth = MathHelper.lerp(expansion, 0.22f, 0.023f);
        if (expansion < 1) {
            triangle(core, pose, depth, 11f / 16, 0.75f, 1 - expansion);
            triangle(core, pose, -depth, 11f / 16, 0.75f, 1 - expansion);
        }
        for (int i = 0; i < 3; i++) {
            edge(core, pose, 1, depth, 1, -depth, 2.5f, 12.5f);
            edge(core, pose, 1, depth, inner, depth, 3.5f, 13.5f);
            edge(core, pose, 1, -depth, inner, -depth, 3.5f, 13.5f);
            edge(core, pose, inner, depth, inner, -depth, 5.5f, 13.5f);
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(120));
        }
        if (expansion > 0 && !submitted && PortalWindows.needsMask(portal)) {
            VertexConsumer surface = consumers.getBuffer(RenderLayer.getEntityTranslucentEmissive(SURFACE));
            matrices.scale(inner, inner, 1);
            triangle(surface, matrices.peek(), 0, 1, 1, 1);
        }
        matrices.pop();
    }

    private static void triangle(VertexConsumer buffer, MatrixStack.Entry pose, float z, float u, float v, float alpha) {
        vertex(buffer, pose, -HALF, THIRD, z, 0, 0, alpha);
        vertex(buffer, pose, HALF, THIRD, z, u, 0, alpha);
        vertex(buffer, pose, 0, -2 * THIRD, z, u / 2, v, alpha);
        vertex(buffer, pose, 0, -2 * THIRD, z, u / 2, v, alpha);
    }

    private static void edge(VertexConsumer buffer, MatrixStack.Entry pose, float outer, float z1, float inner,
                             float z2, float u, float v) {
        vertex(buffer, pose, -HALF * outer, THIRD * outer, z1, u / 16, v / 16, 1);
        vertex(buffer, pose, HALF * outer, THIRD * outer, z1, u / 16, v / 16, 1);
        vertex(buffer, pose, HALF * inner, THIRD * inner, z2, u / 16, v / 16, 1);
        vertex(buffer, pose, -HALF * inner, THIRD * inner, z2, u / 16, v / 16, 1);
    }

    private static void vertex(VertexConsumer buffer, MatrixStack.Entry pose, float x, float y, float z,
                               float u, float v, float alpha) {
        buffer.vertex(pose.getPositionMatrix(), x, y, z).color(1f, 1f, 1f, alpha)
                .texture(u, v).overlay(OverlayTexture.DEFAULT_UV).light(LightmapTextureManager.MAX_LIGHT_COORDINATE)
                .normal(pose.getNormalMatrix(), 0, 0, 1).next();
    }
}
