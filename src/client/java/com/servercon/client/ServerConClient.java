package com.servercon.client;

import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.glfw.GLFW;

import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;

public class ServerConClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("servercon", "main"));

		// Default is the ` key. Change it in Options > Controls > Key Binds like any other key.
		KeyMapping openKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.servercon.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_GRAVE_ACCENT, category));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			Tracker.tick(client);

			while (openKey.consumeClick()) {
				if (client.player != null) {
					client.gui.setScreen(new ConsoleScreen());
				}
			}
		});

		// lets the console read the answer to /seed and /plugins (those lines are hidden from chat)
		ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
			if (overlay) return true;
			return Tracker.onGameMessage(message.getString());
		});
	}
}
