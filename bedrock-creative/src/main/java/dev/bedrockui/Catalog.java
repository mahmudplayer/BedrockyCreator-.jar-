package dev.bedrockui;

import java.util.*;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Java yaratici sekmelerini Bedrock kategorilerine esler ve varyasyonlari gruplar. */
final class Catalog {
	private Catalog() {}

	/** variants.size()>1 ise "+" rozetli grup. recipe != null ise tarif kitabi girdisi. */
	record Entry(ItemStack icon, List<ItemStack> variants, Object recipe) {
		boolean grouped() { return variants.size() > 1; }
	}

	record Tab(Component name, Supplier<ItemStack> icon, Set<String> sources) {}

	static Component c(String k, String fallback) {
		return Component.translatableWithFallback("bedrockcreative." + k, fallback);
	}

	static final List<Tab> TABS = List.of(
		new Tab(c("construction", "Construction"), () -> new ItemStack(Items.BRICKS), Set.of("building_blocks", "colored_blocks")),
		new Tab(c("equipment", "Equipment"), () -> new ItemStack(Items.DIAMOND_SWORD), Set.of("combat", "tools_and_utilities")),
		new Tab(c("items", "Items"), () -> new ItemStack(Items.COMPASS), Set.of()), // geri kalan her sey
		new Tab(c("nature", "Nature"), () -> new ItemStack(Items.GRASS_BLOCK), Set.of("natural_blocks")));

	// Varyasyon sozlugu: adin herhangi bir yerinde gecen bu kelimeler cikarilip kalan "aile adi" gruplanir.
	private static final Set<String> VARIANTS = Set.of(
		"white", "orange", "magenta", "yellow", "lime", "pink", "gray", "cyan", "purple", "blue", "brown", "green", "red", "black",
		"oak", "spruce", "birch", "jungle", "acacia", "mangrove", "cherry", "bamboo", "crimson", "warped",
		"exposed", "weathered", "oxidized", "waxed");
	private static final Set<String> VARIANTS2 = Set.of("light_blue", "light_gray", "dark_oak", "pale_oak");

	private static final Map<Integer, List<Entry>> CACHE = new HashMap<>();
	private static List<Entry> searchCache;

	static void rebuild(Minecraft mc) {
		var p = mc.player;
		boolean perms = mc.options.operatorItemsTab().get() && p.canUseGameMasterBlocks();
		CreativeModeTabs.tryRebuildTabContents(p.connection.enabledFeatures(), perms, p.level().registryAccess());
		CACHE.clear();
		searchCache = null;
	}

	static List<Entry> tab(int i) {
		return CACHE.computeIfAbsent(i, k -> group(rawTab(TABS.get(k))));
	}

	static List<Entry> search() {
		if (searchCache == null) {
			LinkedHashMap<Integer, ItemStack> uniq = new LinkedHashMap<>();
			for (CreativeModeTab t : CreativeModeTabs.allTabs()) {
				for (ItemStack s : t.getDisplayItems()) {
					if (!s.isEmpty()) uniq.putIfAbsent(ItemStack.hashItemAndComponents(s), s);
				}
				for (ItemStack s : t.getSearchTabDisplayItems()) {
					if (!s.isEmpty()) uniq.putIfAbsent(ItemStack.hashItemAndComponents(s), s);
				}
			}
			for (var item : BuiltInRegistries.ITEM) {
				ItemStack st = new ItemStack(item);
				if (!st.isEmpty()) uniq.putIfAbsent(ItemStack.hashItemAndComponents(st), st);
			}
			List<Entry> out = new ArrayList<>(uniq.size());
			for (ItemStack s : uniq.values()) out.add(new Entry(s, List.of(s), null));
			searchCache = out;
		}
		return searchCache;
	}

	static List<Entry> filter(List<Entry> in, String q) {
		String ql = q.toLowerCase(Locale.ROOT).trim();
		String n = ql.replace(' ', '_');
		String sp = ql.replace('_', ' ');
		List<Entry> out = new ArrayList<>();
		for (Entry e : in) {
			String name = e.icon().getHoverName().getString().toLowerCase(Locale.ROOT);
			String path = BuiltInRegistries.ITEM.getKey(e.icon().getItem()).getPath().toLowerCase(Locale.ROOT);
			if (name.contains(ql) || name.contains(sp) || path.contains(n) || path.contains(ql)) out.add(e);
		}
		return out;
	}

	private static List<ItemStack> rawTab(Tab tab) {
		Set<String> claimed = new HashSet<>();
		for (Tab t : TABS) claimed.addAll(t.sources());
		LinkedHashMap<Integer, ItemStack> out = new LinkedHashMap<>();
		for (CreativeModeTab t : CreativeModeTabs.allTabs()) {
			if (t.getType() != CreativeModeTab.Type.CATEGORY) continue;
			var key = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(t);
			String path = key == null ? "" : key.getPath();
			boolean take = tab.sources().isEmpty() ? !claimed.contains(path) : tab.sources().contains(path);
			if (!take) continue;
			for (ItemStack s : t.getDisplayItems()) out.putIfAbsent(ItemStack.hashItemAndComponents(s), s);
		}
		return new ArrayList<>(out.values());
	}

	private static final String[][] ROLE_SUFFIXES = {
		{ "_pickaxe", "kazma", "pickaxe" },
		{ "_axe", "balta", "axe" },
		{ "_shovel", "kurek", "kürek", "shovel" },
		{ "_hoe", "capa", "çapa", "hoe" },
		{ "_sword", "kilic", "kılıç", "sword" },
		{ "_helmet", "kask", "helmet" },
		{ "_chestplate", "gogusluk", "göğüslük", "chestplate" },
		{ "_leggings", "pantolon", "leggings" },
		{ "_boots", "bot", "boots" }
	};

	private static final String[] FAMILY_SUFFIXES = {
		"_planks", "_log", "_stripped_log", "_wood", "_stripped_wood",
		"_slab", "_stairs", "_fence", "_fence_gate", "_door", "_trapdoor",
		"_button", "_pressure_plate", "_wall", "_leaves", "_sapling",
		"_sign", "_hanging_sign", "_boat", "_chest_boat",
		"_wool", "_carpet", "_concrete", "_concrete_powder", "_glazed_terracotta",
		"_terracotta", "_stained_glass", "_stained_glass_pane", "_candle",
		"_banner", "_bed", "_shulker_box"
	};



	private static List<Entry> group(List<ItemStack> raw) {
		Map<String, List<ItemStack>> groups = new LinkedHashMap<>();
		List<String> order = new ArrayList<>();
		for (ItemStack s : raw) {
			if (s == null || s.isEmpty()) continue;
			String key = groupKey(s);
			if (!groups.containsKey(key)) { groups.put(key, new ArrayList<>()); order.add(key); }
			List<ItemStack> bucket = groups.get(key);
			boolean dup = false;
			for (ItemStack ex : bucket) if (ItemStack.isSameItemSameComponents(ex, s)) { dup = true; break; }
			if (!dup) bucket.add(s);
		}
		List<Entry> out = new ArrayList<>(order.size());
		for (String k : order) {
			List<ItemStack> v = groups.get(k);
			out.add(new Entry(v.get(0), v, null));
		}
		return out;
	}

	private static String groupKey(ItemStack s) {
		String path = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath().toLowerCase(Locale.ROOT);
		String lowerName = s.getHoverName().getString().trim().toLowerCase(Locale.ROOT);
		String[] words = lowerName.split("\\s+");
		String lastWord = words.length > 0 ? words[words.length - 1] : lowerName;

		for (String[] role : ROLE_SUFFIXES) {
			if (path.endsWith(role[0])) return "role:" + role[0];
			for (int i = 1; i < role.length; i++) {
				if (lastWord.equals(role[i]) || lowerName.endsWith(" " + role[i])) {
					return "role:" + role[0];
				}
			}
		}

		for (String fam : FAMILY_SUFFIXES) {
			if (path.endsWith(fam)) {
				String prefix = path.substring(0, path.length() - fam.length());
				String basePrefix = stripWoodOrColorPrefix(prefix);
				return "fam:" + basePrefix + fam;
			}
		}

		return "item:" + path;
	}

	private static String stripWoodOrColorPrefix(String prefix) {
		String[] prefixes = {
			"oak_", "spruce_", "birch_", "jungle_", "acacia_", "dark_oak_",
			"mangrove_", "cherry_", "pale_oak_", "crimson_", "warped_", "bamboo_",
			"white_", "orange_", "magenta_", "light_blue_", "yellow_", "lime_",
			"pink_", "gray_", "light_gray_", "cyan_", "purple_", "blue_", "brown_", "green_", "red_", "black_"
		};
		for (String p : prefixes) {
			if (prefix.startsWith(p)) return prefix.substring(p.length());
		}
		return prefix;
	}
}
