package top.csituka.sparkle_craft.item;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;
import software.bernie.geckolib.animatable.GeoItem;
import software.bernie.geckolib.animatable.client.RenderProvider;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;
import top.csituka.sparkle_craft.portal.PendantPortalEntity;
import top.csituka.sparkle_craft.portal.PendantTravel;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class TrianglePendantItem extends Item implements GeoItem {
    private static final String PORTAL = "SparklePortal";
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private final Supplier<Object> renderProvider = GeoItem.makeRenderer(this);
    private Supplier<RenderProvider> renderProviderFactory;

    public TrianglePendantItem(Settings settings) {
        super(settings);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        if (user instanceof ServerPlayerEntity player) {
            PendantTravel.use(player, hand);
        }
        return TypedActionResult.success(user.getStackInHand(hand), world.isClient);
    }

    public static UUID portalId(ItemStack stack) {
        var nbt = stack.getNbt();
        return nbt != null && nbt.containsUuid(PORTAL) ? nbt.getUuid(PORTAL) : null;
    }

    public static void releaseCore(ItemStack stack, UUID id) {
        stack.getOrCreateNbt().putUuid(PORTAL, id);
    }

    public static void restoreCore(ItemStack stack) {
        stack.removeSubNbt(PORTAL);
    }

    @Override
    public void inventoryTick(ItemStack stack, World world, Entity holder, int slot, boolean selected) {
        if (world instanceof ServerWorld serverWorld) {
            UUID id = portalId(stack);
            if (id != null && (!(serverWorld.getEntity(id) instanceof PendantPortalEntity portal)
                    || !portal.belongsTo(holder))) {
                restoreCore(stack);
            }
        }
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
