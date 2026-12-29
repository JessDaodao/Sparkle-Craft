package top.csituka.sparkle_craft.mixin;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.csituka.sparkle_craft.portal.PortalViewStream;

@Mixin(ServerWorld.class)
abstract class PortalBlockBreakingMixin {
    @Inject(method = "setBlockBreakingInfo", at = @At("HEAD"))
    private void sparkleCraft$breaking(int entityId, BlockPos pos, int stage, CallbackInfo ci) {
        PortalViewStream.breaking((ServerWorld) (Object) this, entityId, pos, stage);
    }

    @Inject(method = "syncWorldEvent", at = @At("HEAD"))
    private void sparkleCraft$breakParticles(PlayerEntity player, int event, BlockPos pos, int data, CallbackInfo ci) {
        if (event == WorldEvents.BLOCK_BROKEN) {
            PortalViewStream.broken((ServerWorld) (Object) this, pos, data);
        }
    }
}
