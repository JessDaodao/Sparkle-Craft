package top.csituka.sparkle_craft.client.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DownloadingTerrainScreen;
import net.minecraft.client.gui.screen.ProgressScreen;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.csituka.sparkle_craft.client.portal.PortalMovement;

@Mixin(MinecraftClient.class)
abstract class PortalWorldChangeMixin {
    @Inject(method = "reset", at = @At("HEAD"), cancellable = true)
    private void sparkleCraft$keepPortalView(Screen screen, CallbackInfo ci) {
        if (PortalMovement.switchingWorld() && screen instanceof ProgressScreen) {
            MinecraftClient.getInstance().getSoundManager().stopAll();
            ci.cancel();
        }
    }

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void sparkleCraft$skipTerrainScreen(Screen screen, CallbackInfo ci) {
        if (PortalMovement.switchingWorld() && screen instanceof DownloadingTerrainScreen) {
            ci.cancel();
        }
    }
}
