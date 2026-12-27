package io.github.sakuralan.mixin;

import io.github.sakuralan.client.SakuraClient;
import io.github.sakuralan.client.SakuraScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

@Mixin(PauseScreen.class)
abstract class PauseScreenMixin {
    @Inject(method = "createPauseMenu", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/layouts/GridLayout;arrangeElements()V"), locals = LocalCapture.CAPTURE_FAILHARD)
    private void sakuraLan$addButton(CallbackInfo callback, GridLayout layout, GridLayout.RowHelper rows) {
        Minecraft client = Minecraft.getInstance();
        if (!SakuraClient.available(client)) return;
        rows.addChild(Button.builder(Component.translatable("sakura_lan.title"), button -> {
            var session = SakuraClient.session(client);
            if (session != null) client.gui.setScreen(new SakuraScreen((PauseScreen) (Object) this, session));
        }).width(204).build(), 2);
    }
}
