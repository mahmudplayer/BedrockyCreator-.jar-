package dev.bedrockui;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

final class ScreenOpener {
	private ScreenOpener() {}

	static void open(Minecraft mc, Screen screen) {
		Object[] targets = { mc.gui, mc };
		String[] names = { "setScreen", "setScreenAndShow" };
		for (Object t : targets) {
			for (String n : names) {
				for (Method m : t.getClass().getMethods()) {
					if (m.getName().equals(n) && m.getParameterCount() == 1
							&& m.getParameterTypes()[0].isAssignableFrom(screen.getClass())) {
						try {
							m.invoke(t, screen);
							return;
						} catch (InvocationTargetException e) {
							throw new RuntimeException(e.getCause());
						} catch (IllegalAccessException ignored) { }
					}
				}
			}
		}
		throw new IllegalStateException("No setScreen method found on Gui/Minecraft");
	}
}
