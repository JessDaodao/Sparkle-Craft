package top.csituka.sparkle_craft.mixin;

import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.LightType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.csituka.sparkle_craft.portal.PortalViewStream;

@Mixin(ChunkHolder.class)
abstract class PortalChunkUpdateMixin {
    @Shadow @Final private HeightLimitView world;
    @Shadow @Final ChunkPos pos;

    @Inject(method = "markForBlockUpdate", at = @At("HEAD"))
    private void sparkleCraft$updatePortal(BlockPos block, CallbackInfo ci) {
        if (world instanceof ServerWorld serverWorld) {
            PortalViewStream.blockChanged(serverWorld, block);
        }
    }

    @Inject(method = "markForLightUpdate", at = @At("HEAD"))
    private void sparkleCraft$updatePortalLight(LightType type, int sectionY, CallbackInfo ci) {
        if (world instanceof ServerWorld serverWorld) {
            PortalViewStream.lightChanged(serverWorld, pos, type, sectionY);
        }
    }
}
