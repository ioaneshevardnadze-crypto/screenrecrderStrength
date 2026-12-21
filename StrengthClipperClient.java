package com.strengthclipper;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public class StrengthClipperClient implements ClientModInitializer {
    private static KeyBinding reg(String id, int key, KeyBinding.Category cat) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding(
            "key.strengthclipper." + id, InputUtil.Type.KEYSYM, key, cat));
    }

    @Override
    public void onInitializeClient() {
        Config.load();
        Recorder.init();

        KeyBinding.Category cat = KeyBinding.Category.create(Identifier.of("strengthclipper", "main"));
        KeyBinding rec = reg("toggle", GLFW.GLFW_KEY_F9, cat);
        KeyBinding c15 = reg("clip15", GLFW.GLFW_KEY_F6, cat);
        KeyBinding c30 = reg("clip30", GLFW.GLFW_KEY_F7, cat);
        KeyBinding c60 = reg("clip60", GLFW.GLFW_KEY_F8, cat);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (rec.wasPressed()) Recorder.toggleManual();
            while (c15.wasPressed()) Recorder.clip(15);
            while (c30.wasPressed()) Recorder.clip(30);
            while (c60.wasPressed()) Recorder.clip(60);
        });

        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            // The "S" button on the main menu (next to Mods) and on the pause menu.
            if (screen instanceof TitleScreen || screen instanceof GameMenuScreen) {
                int x = 6, y = 6;
                if (screen instanceof TitleScreen) {
                    for (ClickableWidget cw : Screens.getButtons(screen)) {
                        if (cw.getMessage().getString().equals("Mods")) {
                            x = cw.getX() + cw.getWidth() + 4 + 24;
                            y = cw.getY();
                            break;
                        }
                    }
                }
                ButtonWidget b = ButtonWidget.builder(
                    Text.literal("S").formatted(Formatting.RED, Formatting.BOLD),
                    btn -> client.setScreen(new RecorderScreen(screen))
                ).dimensions(x, y, 20, 20).build();
                Screens.getButtons(screen).add(b);
            }
            // Log when inventory / containers are opened and closed (the screen itself is in the video).
            if (screen instanceof HandledScreen<?>) {
                Recorder.mark("inventory/container opened");
                ScreenEvents.remove(screen).register(s -> Recorder.mark("inventory/container closed"));
            }
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> Recorder.onWorldJoin());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> Recorder.onWorldLeave());
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> Recorder.shutdown());
    }
}
