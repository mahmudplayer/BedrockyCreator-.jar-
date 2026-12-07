package dev.bedrockui;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;

public class BedrockCreativeClient implements ClientModInitializer {
	private static boolean pending;

	@Override
	public void onInitializeClient() {
		// Vanilla yaratici ekran her acildiginda yakala...
		ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
			if (screen instanceof CreativeModeInventoryScreen) pending = true;
		});
		// ...ve ayni tick'in sonunda (tek kare bile gorunmeden) Bedrock ekraniyla degistir.
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (!pending) return;
			pending = false;
			if (mc.player == null) return;
			ScreenOpener.open(mc, new BedrockCreativeScreen(mc.player));
		});
	}
}
