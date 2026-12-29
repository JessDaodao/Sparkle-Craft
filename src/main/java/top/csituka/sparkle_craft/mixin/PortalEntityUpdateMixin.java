package top.csituka.sparkle_craft.mixin;

import net.minecraft.entity.Entity;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.csituka.sparkle_craft.portal.PortalViewStream;

@Mixin(targets = "net.minecraft.server.world.ThreadedAnvilChunkStorage$EntityTracker")
abstract class PortalEntityUpdateMixin {
    @Shadow @Final Entity entity;

    @Inject(method = "sendToOtherNearbyPlayers", at = @At("HEAD"))
    private void sparkleCraft$updateEntity(Packet<?> packet, CallbackInfo ci) {
        PortalViewStream.entityChanged(entity, packet);
    }
}
