package top.csituka.sparkle_craft.mixin;

import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.csituka.sparkle_craft.portal.PortalViewStream;

@Mixin(ServerChunkManager.class)
abstract class PortalChunkUpdateMixin {
    @Inject(method = "markForUpdate", at = @At("HEAD"))
    private void sparkleCraft$updatePortal(BlockPos pos, CallbackInfo ci) {
        PortalViewStream.blockChanged((ServerChunkManager) (Object) this, pos);
    }
}
