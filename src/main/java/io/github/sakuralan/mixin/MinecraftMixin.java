package io.github.sakuralan.mixin;

import io.github.sakuralan.client.SakuraClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void sakuraLan$tick(CallbackInfo callback) {
        SakuraClient.tick((Minecraft) (Object) this);
    }

    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At("HEAD"))
    private void sakuraLan$disconnect(Screen screen, boolean transferring, boolean enteringRealm, CallbackInfo callback) {
        SakuraClient.leaveWorld();
    }

    @Inject(method = "stop", at = @At("HEAD"))
    private void sakuraLan$stop(CallbackInfo callback) {
        SakuraClient.stop();
    }
}
