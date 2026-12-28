package top.csituka.sparkle_craft.client.render;

import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.BuiltinModelItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import software.bernie.geckolib.animatable.client.RenderProvider;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.GeoItemRenderer;
import top.csituka.sparkle_craft.item.ModItems;
import top.csituka.sparkle_craft.item.TrianglePendantItem;

public final class TrianglePendantRenderer extends GeoItemRenderer<TrianglePendantItem> implements RenderProvider {
    public TrianglePendantRenderer() {
        super(ModItems.TRIANGLE_PENDANT);
    }

    @Override
    public BuiltinModelItemRenderer getCustomRenderer() {
        return this;
    }

    @Override
    public void renderRecursively(MatrixStack matrices, TrianglePendantItem item, GeoBone bone, RenderLayer layer,
                                  VertexConsumerProvider consumers, VertexConsumer buffer, boolean reRender,
                                  float tickDelta, int light, int overlay, float red, float green, float blue, float alpha) {
        if ("enamel".equals(bone.getName()) && TrianglePendantItem.portalId(getCurrentItemStack()) != null) {
            return;
        }
        super.renderRecursively(matrices, item, bone, layer, consumers, buffer, reRender, tickDelta, light, overlay,
                red, green, blue, alpha);
    }
}
