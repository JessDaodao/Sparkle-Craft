package top.csituka.sparkle_craft.client.mixin;

import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.csituka.sparkle_craft.client.portal.PortalLightmap;

@Mixin(LightmapTextureManager.class)
abstract class PortalLightmapMixin {
    @ModifyVariable(method = "update", at = @At("STORE"), ordinal = 0)
    private ClientWorld sparkleCraft$lightmapWorld(ClientWorld world) {
        return PortalLightmap.worldFor((LightmapTextureManager) (Object) this, world);
    }

    @Inject(method = "enable", at = @At("HEAD"), cancellable = true)
    private void sparkleCraft$usePortalLightmap(CallbackInfo ci) {
        if (PortalLightmap.enablePreview((LightmapTextureManager) (Object) this)) {
            ci.cancel();
        }
    }
}
