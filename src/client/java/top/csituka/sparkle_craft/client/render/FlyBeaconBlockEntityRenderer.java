package top.csituka.sparkle_craft.client.render;

import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import software.bernie.geckolib.model.DefaultedBlockGeoModel;
import software.bernie.geckolib.renderer.GeoBlockRenderer;
import top.csituka.sparkle_craft.block.entity.FlyBeaconBlockEntity;
import top.csituka.sparkle_craft.sparkle_craft;

public final class FlyBeaconBlockEntityRenderer implements BlockEntityRenderer<FlyBeaconBlockEntity> {
    private final GeoBlockRenderer<FlyBeaconBlockEntity> crystal;

    public FlyBeaconBlockEntityRenderer(BlockEntityRendererFactory.Context context) {
        Identifier id = new Identifier(sparkle_craft.MOD_ID, "fly_beacon_crystal");
        crystal = new GeoBlockRenderer<>(new DefaultedBlockGeoModel<>(id));
    }

    @Override
    public void render(FlyBeaconBlockEntity beacon, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        if (beacon.isEnabled()) {
            crystal.render(beacon, tickDelta, matrices, consumers, LightmapTextureManager.MAX_LIGHT_COORDINATE, overlay);
        }
    }

    @Override
    public boolean rendersOutsideBoundingBox(FlyBeaconBlockEntity beacon) {
        return true;
    }
}
