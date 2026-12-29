package top.csituka.sparkle_craft.mixin;

import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.csituka.sparkle_craft.portal.PortalPassage;

@Mixin(ServerWorld.class)
abstract class PortalArrivalMixin {
    @Inject(method = "onPlayerTeleport", at = @At("HEAD"))
    private void sparkleCraft$prioritizeArrival(ServerPlayerEntity player, CallbackInfo ci) {
        PortalPassage.prepareArrival((ServerWorld) (Object) this, player);
    }
}
