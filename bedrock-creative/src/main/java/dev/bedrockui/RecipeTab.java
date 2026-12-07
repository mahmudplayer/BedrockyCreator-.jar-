package dev.bedrockui;

import dev.bedrockui.Catalog.Entry;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.ClientRecipeBook;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

/** Tarif kitabi sekmesi: sunucunun actigi (ClientRecipeBook) tarifleri listeler. */
final class RecipeTab {
	private RecipeTab() {}

	static List<Entry> collect(Minecraft mc) {
		List<Entry> out = new ArrayList<>();
		ClientRecipeBook book = mc.player.getRecipeBook();
		ContextMap ctx = SlotDisplayContext.fromLevel(mc.level);
		for (RecipeCollection col : book.getCollections()) {
			for (RecipeDisplayEntry e : col.getRecipes()) {
				ItemStack r = e.display().result().resolveForFirstStack(ctx);
				if (!r.isEmpty()) out.add(new Entry(r, List.of(r), e.id()));
			}
		}
		return out;
	}

	static void place(Minecraft mc, Object id, boolean max) {
		mc.gameMode.handlePlaceRecipe(0, (RecipeDisplayId) id, max);
	}
}
