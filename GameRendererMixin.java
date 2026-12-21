package com.strengthclipper.mixin;

import com.strengthclipper.Recorder;
import net.minecraft.client.render.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
    // Runs after world + hotbar + HUD + open screens (inventory, chat...) are drawn.
    @Inject(method = "render", at = @At("RETURN"))
    private void srs$capture(CallbackInfo ci) {
        Recorder.captureFrame();
    }
}
