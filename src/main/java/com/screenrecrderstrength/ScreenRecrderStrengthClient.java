package com.screenrecrderstrength;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public class ScreenRecrderStrengthClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        Config.load();

        KeyBinding toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding(
            "key.screenrecrderstrength.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F9,
            KeyBinding.Category.create(Identifier.of("screenrecrderstrength", "main"))));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggle.wasPressed()) Recorder.toggle();
        });

        // Log when inventory / containers are opened and closed (the screen itself is in the video).
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof HandledScreen<?>) {
                Recorder.mark("inventory/container opened");
                ScreenEvents.remove(screen).register(s -> Recorder.mark("inventory/container closed"));
            }
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> Recorder.stop());
    }
}
