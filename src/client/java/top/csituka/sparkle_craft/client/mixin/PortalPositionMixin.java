package top.csituka.sparkle_craft.client.mixin;

import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.csituka.sparkle_craft.client.portal.PortalMovement;

@Mixin(ClientPlayNetworkHandler.class)
abstract class PortalPositionMixin {
    @Inject(method = "onPlayerRespawn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/MinecraftClient;joinWorld(Lnet/minecraft/client/world/ClientWorld;)V"))
    private void sparkleCraft$beginWorldChange(PlayerRespawnS2CPacket packet, CallbackInfo ci) {
        PortalMovement.beginRespawn(packet);
    }

    @Inject(method = "onPlayerRespawn", at = @At("RETURN"))
    private void sparkleCraft$endWorldChange(PlayerRespawnS2CPacket packet, CallbackInfo ci) {
        PortalMovement.finishRespawn();
    }

    @Inject(method = "onPlayerPositionLook", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/player/PlayerEntity;getVelocity()Lnet/minecraft/util/math/Vec3d;"))
    private void sparkleCraft$beforePosition(PlayerPositionLookS2CPacket packet, CallbackInfo ci) {
        PortalMovement.beforePosition(packet);
    }

    @Inject(method = "onPlayerPositionLook", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/ClientConnection;send(Lnet/minecraft/network/packet/Packet;)V", ordinal = 0))
    private void sparkleCraft$crossPortal(PlayerPositionLookS2CPacket packet, CallbackInfo ci) {
        PortalMovement.onPosition(packet);
    }
}
