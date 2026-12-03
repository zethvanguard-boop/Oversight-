package com.firefragments;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public class FireFragmentsClient implements ClientModInitializer {
    private static KeyBinding cycleKey;
    private boolean wasRightClickDown = false;

    @Override
    public void onInitializeClient() {
        // Binds ability switcher to Left Alt by default
        cycleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
            "key.firefragments.cycle",
            InputUtil.Type.KEYSYM,
            GLFW.GLFW_KEY_LEFT_ALT,
            "category.firefragments"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null) return;

            while (cycleKey.wasPressed()) {
                ClientPlayNetworking.send(FireFragmentsMod.CYCLE_PACKET, PacketByteBufs.create());
            }

            // Detect Right Click when holding nothing to cast ability
            boolean isRightClickDown = client.options.useKey.isPressed();
            if (isRightClickDown && !wasRightClickDown && client.player.getMainHandStack().isEmpty()) {
                ClientPlayNetworking.send(FireFragmentsMod.CAST_PACKET, PacketByteBufs.create());
            }
            wasRightClickDown = isRightClickDown;
        });
    }
                                                  }
