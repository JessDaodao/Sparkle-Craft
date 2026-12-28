package top.csituka.sparkle_craft.client.render;

import net.minecraft.client.render.item.BuiltinModelItemRenderer;
import software.bernie.geckolib.animatable.client.RenderProvider;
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
}
