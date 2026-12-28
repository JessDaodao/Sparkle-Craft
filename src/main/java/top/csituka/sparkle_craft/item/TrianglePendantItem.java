package top.csituka.sparkle_craft.item;

import net.minecraft.item.Item;
import software.bernie.geckolib.animatable.GeoItem;
import software.bernie.geckolib.animatable.client.RenderProvider;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.function.Consumer;
import java.util.function.Supplier;

public final class TrianglePendantItem extends Item implements GeoItem {
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private final Supplier<Object> renderProvider = GeoItem.makeRenderer(this);
    private Supplier<RenderProvider> renderProviderFactory;

    public TrianglePendantItem(Settings settings) {
        super(settings);
    }

    public void setRenderProviderFactory(Supplier<RenderProvider> factory) {
        this.renderProviderFactory = factory;
    }

    @Override
    public void createRenderer(Consumer<Object> consumer) {
        consumer.accept(renderProviderFactory.get());
    }

    @Override
    public Supplier<Object> getRenderProvider() {
        return renderProvider;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }
}
