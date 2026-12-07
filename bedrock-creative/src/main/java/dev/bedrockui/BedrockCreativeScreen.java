package dev.bedrockui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.bedrockui.Catalog.Entry;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Bedrock tarzi yaratici envanter.
 * Sag ustte yalnizca 2 sekme bulunur: Katalog + Envanter (1) ve Sadece Envanter (2).
 */
public class BedrockCreativeScreen extends Screen {
	private static final int LW = 158, GAP = 2, RW = 186, PH = 174, C = 18, COLS = 7, ROWS = 7;
	private static final int SEARCH_TAB = Catalog.TABS.size();
	private static final ItemStack ICON_SEARCH = new ItemStack(Items.SPYGLASS);
	private static final String[] CAT_ICONS = {
		"icon_recipe_construction.png",
		"icon_recipe_equipment.png",
		"icon_recipe_item.png",
		"icon_recipe_nature.png",
		"magnifyingGlass.png"
	};
	private static final String[] MODE_ICONS = {
		"recipe_book_icon.png",
		"inventory_icon.png"
	};
	private static final Component[] MODE_TIPS = {
		Catalog.c("catalog_inv", "Catalog & Inventory"),
		Catalog.c("inventory_only", "Inventory")
	};

	private static int lastTab = SEARCH_TAB;
	// 1: Katalog + Envanter (varsayilan), 2: Sadece Envanter ortali
	private static int lastViewMode = 1;

	private final Minecraft mc = Minecraft.getInstance();
	private final LocalPlayer player;
	private final Set<Integer> dirty = new TreeSet<>();
	private final Map<String, Identifier> guiTex = new HashMap<>();

	// Surukleme ile esit dagitma durumu (yalnizca bos slotlar etkilenir)
	private boolean dragDistributing;
	private ItemStack dragSourceStack = ItemStack.EMPTY;
	private final LinkedHashSet<Integer> dragTargetSlots = new LinkedHashSet<>();
	private final Map<Integer, ItemStack> dragSnapshotSlots = new LinkedHashMap<>();

	private static final long OPEN_ANIM_NS = 400_000_000L; // 0.4 sn
	private long openStartNanos = System.nanoTime();
	private int lx, rx, ty, tab = lastTab, viewMode = lastViewMode, scroll, lastMx, lastMy;
	private boolean dragBar;
	private EditBox search;
	private List<Entry> view = List.of();
	private ItemStack carried = ItemStack.EMPTY;
	private List<ItemStack> popup;
	private int px, py, pw, ph, pCols, pScroll;

	public BedrockCreativeScreen(LocalPlayer player) {
		super(Component.empty());
		this.player = player;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	// ---------------------------------------------------------------- layout
	private AbstractContainerMenu menu() { return player.inventoryMenu; }
	private boolean showCatalog() { return viewMode == 1; }
	private boolean showInventory() { return true; }
	private boolean showSearch() { return showCatalog() && tab == SEARCH_TAB; }

	private int sx(int i) {
		if (i == 0) return rx + 160;
		if (i <= 4) return rx + 106 + ((i - 1) & 1) * 18;
		if (i <= 8) return rx + 8;
		if (i <= 35) return rx + 8 + ((i - 9) % 9) * 18;
		if (i <= 44) return rx + 8 + (i - 36) * 18;
		return rx + 84;
	}

	private int sy(int i) {
		if (i == 0) return ty + 31;
		if (i <= 2) return ty + 22;
		if (i <= 4) return ty + 40;
		if (i <= 8) return ty + 8 + (i - 5) * 18;
		if (i <= 35) return ty + 88 + ((i - 9) / 9) * 18;
		if (i <= 44) return ty + 148;
		return ty + 62;
	}

	// 5 sol sekme (4 kategori + arama): LW=158 icinde tasmasiz dizilim
	// 4 kategori (27px aralik) + arama (lx + LW - 30, 26px genislik): sag kenardan tasma yapmaz
	// Anchor tabanli sol sekme yerlesimi: sag tarafa dokunulmaz, sol/sag sinir anchor'ina gore tasma onlenir
	private int leftAnchorX() { return lx + 4; }
	private int searchAnchorX(int searchW) { return lx + LW - 4 - searchW; }
	private int tabWidthFor(int i) { return (i == SEARCH_TAB) ? 26 : 25; }

	private int ltx(int i) {
		int searchW = tabWidthFor(SEARCH_TAB);
		int sX = searchAnchorX(searchW);
		if (i == SEARCH_TAB) return sX;

		int catCount = SEARCH_TAB;
		int catW = tabWidthFor(0);
		int startX = leftAnchorX();
		int maxEndX = sX - 2; // Arama sekmesiyle arasinda en az 2px mesafe
		int totalCatW = catCount * catW;
		int availGapSpace = Math.max(0, maxEndX - startX - totalCatW);
		int gap = (catCount > 1) ? Math.min(2, availGapSpace / (catCount - 1)) : 0;
		int step = catW + gap;
		// Sigmazsa kategori sekmelerini sagdaki arama anchor'ina dogru esit boslukla yaklastir
		if (startX + catCount * catW + (catCount - 1) * gap > maxEndX) {
			gap = (catCount > 1) ? Math.max(0, (maxEndX - startX - totalCatW) / (catCount - 1)) : 0;
			step = catW + gap;
		}
		return startX + i * step;
	}

	// Sag ust kontrol grubu: [Mod1][Mod2]  [?][x] -> Uretim basligindan (ty+8) yukarida, tasma olmadan
	private int closeBtnX() { return rx + RW - 22; }
	private int helpBtnX() { return closeBtnX() - 15; }
	private int modeBtnX(int slotIdx) {
		return helpBtnX() - 6 - (2 - slotIdx) * 24;
	}
	private int modeBtnY() { return ty - 23; }

	private static boolean in(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	private int rowsTotal() { return (view.size() + COLS - 1) / COLS; }

	private int hoveredSlot(double mx, double my) {
		for (int i = 0; i <= 45; i++) if (in(mx, my, sx(i), sy(i), C, C)) return i;
		return -1;
	}

	private int hoveredCell(double mx, double my) {
		int gx = lx + 8, gy = ty + 40;
		if (!in(mx, my, gx, gy, COLS * C, ROWS * C)) return -1;
		int i = (((int) my - gy) / C + scroll) * COLS + ((int) mx - gx) / C;
		return i < view.size() ? i : -1;
	}

	private Identifier tex(String fileName) {
		if (guiTex.containsKey(fileName)) return guiTex.get(fileName);
		String resPath = "/assets/bedrockui/textures/gui/" + fileName;
		try (InputStream in = BedrockCreativeScreen.class.getResourceAsStream(resPath)) {
			if (in == null) {
				guiTex.put(fileName, null);
				return null;
			}
			NativeImage img = NativeImage.read(in);
			Identifier id = Identifier.fromNamespaceAndPath("bedrockui", "gui/" + fileName.replace(".png", ""));
			DynamicTexture dt = new DynamicTexture(() -> "bedrockui_gui", img);
			mc.getTextureManager().register(id, dt);
			guiTex.put(fileName, id);
			return id;
		} catch (Exception ignored) {
			guiTex.put(fileName, null);
			return null;
		}
	}

	// ---------------------------------------------------------------- lifecycle
	private int animOffsetY() {
		double elapsed = (double) (System.nanoTime() - openStartNanos);
		double t = Mth.clamp(elapsed / (double) OPEN_ANIM_NS, 0.0, 1.0);
		if (t >= 1.0) return 0;
		double eased = 1.0 - Math.pow(1.0 - t, 3.0);
		return (int) Math.round((1.0 - eased) * 34.0);
	}

	@Override
	protected void init() {
		player.containerMenu = player.inventoryMenu;
		tab = SEARCH_TAB;
		lastTab = SEARCH_TAB;
		ty = Math.max(32, (height - PH) / 2 + 12);
		if (viewMode == 2) {
			rx = Math.max(8, (width - RW) / 2);
			lx = -LW - 200;
		} else {
			viewMode = 1;
			lx = Math.max(8, (width - (LW + GAP + RW)) / 2);
			rx = lx + LW + GAP;
		}
		String old = search == null ? "" : search.getValue();
		search = new EditBox(font, lx + 9, ty + 22, LW - 18, 14, Component.translatable("itemGroup.search"));
		search.setMaxLength(50);
		search.setValue(old);
		search.setResponder(s -> refresh());
		addWidget(search);
		if (Catalog.tab(0).isEmpty() || (old.isEmpty() && view.isEmpty())) Catalog.rebuild(mc);
		refresh();
	}

	private void refresh() {
		popup = null;
		scroll = 0;
		String q = search == null ? "" : search.getValue().trim().toLowerCase(Locale.ROOT);
		List<Entry> base = tab == SEARCH_TAB ? Catalog.search() : Catalog.tab(tab);
		view = showSearch() && !q.isEmpty() ? Catalog.filter(base, q) : base;
	}

	@Override
	public void onClose() {
		lastTab = tab;
		lastViewMode = viewMode;
		cancelDragDistribution();
		player.closeContainer();
	}

	// ---------------------------------------------------------------- render
	private static void drawRoundedPanel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		g.fill(x + 3, y + h, x + w - 2, y + h + 2, 0x3A000000);

		for (int dy = 0; dy < h; dy++) {
			int cut = cornerCut(dy, h);
			int lx0 = x + cut;
			int rx1 = x + w - cut;
			if (lx0 >= rx1) continue;

			g.fill(lx0 - 1, y + dy, lx0, y + dy + 1, 0xFF1E1E1F);
			g.fill(rx1, y + dy, rx1 + 1, y + dy + 1, 0xFF1E1E1F);
			if (dy == 0 || dy == h - 1) {
				g.fill(lx0, y + dy, rx1, y + dy + 1, 0xFF1E1E1F);
			}

			int fillCol = (dy >= h - 6) ? 0xFFBBBBBB : 0xFFC6C6C6;
			g.fill(lx0, y + dy, rx1, y + dy + 1, fillCol);

			if (dy == 1) {
				g.fill(lx0, y + dy, rx1, y + dy + 1, 0xFFE4E4E4);
			} else if (dy > 1 && dy < h - 1) {
				g.fill(lx0, y + dy, lx0 + 1, y + dy + 1, 0xFFDCDCDC);
				g.fill(rx1 - 1, y + dy, rx1, y + dy + 1, 0xFF6A6A6A);
			}
			if (dy == h - 2) {
				g.fill(lx0, y + dy, rx1, y + dy + 1, 0xFF5A5A5A);
			}
		}
	}

	// Ust koseler piksel yuvarlatilmis, alt koseler duz (envanter ust kenariyla puruzsuz temas eder)
	private static int topOnlyCornerCut(int dy) {
		if (dy == 0) return 2;
		if (dy == 1) return 1;
		return 0;
	}

	private static void drawPixelRoundedDarkBar(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		for (int dy = 0; dy < h; dy++) {
			int cut = topOnlyCornerCut(dy);
			int lx0 = x + cut;
			int rx1 = x + w - cut;
			if (lx0 >= rx1) continue;

			g.fill(lx0 - 1, y + dy, lx0, y + dy + 1, 0xFF1E1E1F);
			g.fill(rx1, y + dy, rx1 + 1, y + dy + 1, 0xFF1E1E1F);
			if (dy == 0) {
				g.fill(lx0, y + dy, rx1, y + dy + 1, 0xFF1E1E1F);
			}

			int fill = (dy == 1) ? 0xFF6E6E6E : (dy >= h - 2 ? 0xFF454545 : 0xFF525252);
			g.fill(lx0, y + dy, rx1, y + dy + 1, fill);
		}
	}

	private static int cornerCut(int dy, int h) {
		int d = Math.min(dy, h - 1 - dy);
		if (d == 0) return 4;
		if (d == 1) return 3;
		if (d == 2) return 2;
		if (d == 3) return 1;
		return 0;
	}

	private void cell(GuiGraphicsExtractor g, int x, int y) {
		Identifier ic = tex("item_cell.png");
		if (ic != null) {
			g.blit(RenderPipelines.GUI_TEXTURED, ic, x, y, 0.0F, 0.0F, C, C, C, C);
			return;
		}
		g.fill(x, y, x + C, y + C, 0xFF8B8B8B);
		g.fill(x, y, x + C - 1, y + 1, 0xFF373737);
		g.fill(x, y, x + 1, y + C - 1, 0xFF373737);
		g.fill(x + 1, y + C - 1, x + C, y + C, 0xFFE8E8E8);
		g.fill(x + C - 1, y + 1, x + C, y + C, 0xFFE8E8E8);
	}

	private void tabBox(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean sel) {
		int topY = sel ? y - 1 : y + 1;
		int botY = y + h + (sel ? 1 : 0);
		int face = sel ? 0xFFC6C6C6 : 0xFF7D7D7D;
		int hi = sel ? 0xFFE2E2E2 : 0xFF9E9E9E;
		int lo = sel ? 0xFF8A8A8A : 0xFF474747;

		g.fill(x - 1, topY - 1, x + w + 1, botY + (sel ? 1 : 0), 0xFF1E1E1F);
		g.fill(x, topY, x + w, botY, face);
		g.fill(x, topY, x + w, topY + 1, hi);
		g.fill(x, topY, x + 1, botY, hi);
		g.fill(x + w - 1, topY, x + w, botY, lo);
		if (sel) {
			g.fill(x, botY - 1, x + w, botY + 2, 0xFFC6C6C6);
		} else {
			g.fill(x, botY - 1, x + w, botY, lo);
		}
	}

	private void drawRightTopBar(GuiGraphicsExtractor g, int dty, int mx, int my, Component[] tipOut) {
		int m0x = modeBtnX(0);
		int xEnd = closeBtnX() + 14;
		int barX = m0x - 4;
		int barW = (xEnd + 4) - barX;
		int barH = 22;
		int barY = dty - barH;

		drawPixelRoundedDarkBar(g, barX, barY, barW, barH);

		int[] modeVals = { 1, 2 };
		for (int sIdx = 0; sIdx < 2; sIdx++) {
			int mVal = modeVals[sIdx];
			boolean sel = viewMode == mVal;
			int x = modeBtnX(sIdx);
			int y = dty - 21;
			int w = 22;
			int h = 18;
			g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF1E1E1F);
			g.fill(x, y, x + w, y + h, sel ? 0xFFC6C6C6 : 0xFF7D7D7D);
			g.fill(x, y, x + w, y + 1, sel ? 0xFFE6E6E6 : 0xFF9E9E9E);
			g.fill(x, y, x + 1, y + h, sel ? 0xFFE0E0E0 : 0xFF969696);
			g.fill(x, y + h - 1, x + w, y + h, sel ? 0xFF767676 : 0xFF474747);
			g.fill(x + w - 1, y, x + w, y + h, sel ? 0xFF767676 : 0xFF474747);
			drawIconSprite(g, MODE_ICONS[sIdx], sIdx == 0 ? new ItemStack(Items.KNOWLEDGE_BOOK) : new ItemStack(Items.CHEST), x + 3, y + 1, 16);
			if (in(mx, my, x, ty - 21, w, h)) tipOut[0] = MODE_TIPS[sIdx];
		}

		int hx = helpBtnX(), xx = closeBtnX();
		boolean hHov = in(mx, my, hx, ty - 20, 14, 16);
		boolean xHov = in(mx, my, xx, ty - 20, 14, 16);
		if (hHov) g.fill(hx, dty - 20, hx + 14, dty - 4, 0x55FFFFFF);
		if (xHov) g.fill(xx, dty - 20, xx + 14, dty - 4, 0x55FFFFFF);
		g.text(font, "?", hx + 4, dty - 16, 0xFFEAEAEA, false);
		g.text(font, "x", xx + 4, dty - 16, 0xFFEAEAEA, false);
		if (hHov) tipOut[0] = Catalog.c("help", "Left-click: pick stack, Right-click: pick 1. Drag across empty slots to split.");
		if (xHov) tipOut[0] = Component.translatable("gui.back");
	}

	private void drawIconSprite(GuiGraphicsExtractor g, String fileName, ItemStack fallback, int x, int y, int size) {
		Identifier id = tex(fileName);
		if (id != null) {
			g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0.0F, 0.0F, size, size, size, size);
		} else if (fallback != null && !fallback.isEmpty()) {
			g.item(fallback, x, y);
		}
	}

	private static void drawSlotSilhouettes(GuiGraphicsExtractor g, int idx, int x, int y) {
		int col = 0x55262626;
		if (idx == 5) {
			g.fill(x + 5, y + 4, x + 13, y + 7, col);
			g.fill(x + 4, y + 7, x + 14, y + 12, col);
			g.fill(x + 6, y + 12, x + 12, y + 14, col);
		} else if (idx == 6) {
			g.fill(x + 3, y + 4, x + 15, y + 7, col);
			g.fill(x + 5, y + 7, x + 13, y + 14, col);
		} else if (idx == 7) {
			g.fill(x + 4, y + 4, x + 14, y + 8, col);
			g.fill(x + 4, y + 8, x + 8, y + 14, col);
			g.fill(x + 10, y + 8, x + 14, y + 14, col);
		} else if (idx == 8) {
			g.fill(x + 4, y + 9, x + 8, y + 14, col);
			g.fill(x + 10, y + 9, x + 14, y + 14, col);
		} else if (idx == 45) {
			g.fill(x + 4, y + 4, x + 14, y + 9, col);
			g.fill(x + 5, y + 9, x + 13, y + 12, col);
			g.fill(x + 7, y + 12, x + 11, y + 14, col);
		}
	}

	private void drawCarriedScaled(GuiGraphicsExtractor g, ItemStack stack, int mx, int my) {
		if (stack == null || stack.isEmpty()) return;
		float scale = 1.3F;
		int drawX = Math.round(mx - 8.0F * scale);
		int drawY = Math.round(my - 8.0F * scale);
		g.pose().pushMatrix();
		g.pose().scale(scale, scale);
		int sxScaled = Math.round(drawX / scale);
		int syScaled = Math.round(drawY / scale);
		g.item(stack, sxScaled, syScaled);
		g.itemDecorations(font, stack, sxScaled, syScaled);
		g.pose().popMatrix();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float pt) {
		super.extractRenderState(g, mx, my, pt);
		lastMx = mx;
		lastMy = my;
		Component[] tipHolder = new Component[1];
		int dy = animOffsetY();
		int dty = ty + dy;

		int roundedBottomY = dty + PH - cornerCut(PH - 1, PH);

		if (showCatalog() && showInventory()) {
			int bridgeTop = dty + 3;
			int bridgeLeft = lx + LW - 1;
			int bridgeRight = rx + 1;
			g.fill(bridgeLeft, bridgeTop, bridgeRight, roundedBottomY, 0xFF1E1E1F);
			g.fill(bridgeLeft, bridgeTop + 1, bridgeRight, roundedBottomY - 1, 0xFF3A3A3A);
			g.fill(bridgeLeft, bridgeTop + 2, bridgeRight, roundedBottomY - 2, 0xFF454545);
		}

		if (showCatalog()) {
			drawRoundedPanel(g, lx, dty, LW, PH);
			for (int i = 0; i <= SEARCH_TAB; i++) {
				boolean sel = tab == i;
				int x = ltx(i), y = dty - 22;
				int tw = tabWidthFor(i);
				tabBox(g, x, y, tw, 22, sel);
				drawIconSprite(g, CAT_ICONS[i], i == SEARCH_TAB ? ICON_SEARCH : Catalog.TABS.get(i).icon().get(), x + (tw - 16) / 2, y + (sel ? 2 : 3), 16);
				if (in(mx, my, x, ty - 22, tw, 22)) tipHolder[0] = i == SEARCH_TAB ? Component.translatable("itemGroup.search") : Catalog.TABS.get(i).name();
			}

			Component title = tab == SEARCH_TAB ? Catalog.c("all", "All items") : Catalog.TABS.get(tab).name();
			g.text(font, title, lx + LW - 9 - font.width(title), dty + 8, 0xFF282828, false);
			if (showSearch()) {
				g.fill(lx + 8, dty + 21, lx + LW - 8, dty + 37, 0xFF3A3A3A);
				g.fill(lx + 8, dty + 37, lx + LW - 8, dty + 38, 0xFFD8D8D8);
				int oldBoxY = search.getY();
				search.setY(dty + 22);
				search.extractRenderState(g, mx, my, pt);
				search.setY(oldBoxY);
			}

			int gx = lx + 8, gy = dty + 40, rows = rowsTotal(), maxScroll = Math.max(0, rows - ROWS);
			scroll = Mth.clamp(scroll, 0, maxScroll);
			g.fill(gx - 1, gy - 1, gx + COLS * C + 1, gy + ROWS * C + 1, 0xFF2A2A2A);
			int hc = (popup == null) ? hoveredCell(mx, my) : -1;
			for (int r = 0; r < ROWS; r++) {
				for (int c = 0; c < COLS; c++) {
					int x = gx + c * C, y = gy + r * C, idx = (r + scroll) * COLS + c;
					cell(g, x, y);
					if (idx >= view.size()) continue;
					Entry e = view.get(idx);
					g.item(e.icon(), x + 1, y + 1);
					if (e.grouped()) {
						g.fill(x + 11, y + 9, x + 17, y + 17, 0xCC161616);
						g.text(font, "+", x + 12, y + 9, 0xFFFFFFFF, true);
					}
					if (idx == hc) g.fill(x + 1, y + 1, x + C - 1, y + C - 1, 0x80FFFFFF);
				}
			}
			int sbx = lx + 8 + COLS * C + 4, sbh = ROWS * C;
			g.fill(sbx - 1, gy - 1, sbx + 9, gy + sbh + 1, 0xFF262626);
			g.fill(sbx, gy, sbx + 8, gy + sbh, 0xFF565656);
			int th = Math.max(14, sbh * ROWS / Math.max(rows, ROWS));
			int thy = gy + (maxScroll == 0 ? 0 : (sbh - th) * scroll / maxScroll);
			g.fill(sbx, thy, sbx + 8, thy + th, 0xFFE2E2E2);
			g.fill(sbx, thy, sbx + 8, thy + 1, 0xFFF4F4F4);
			g.fill(sbx, thy + th - 1, sbx + 8, thy + th, 0xFF7A7A7A);
		}

		drawRoundedPanel(g, rx, dty, RW, PH);
		drawRightTopBar(g, dty, mx, my, tipHolder);

		g.text(font, Component.translatable("container.crafting"), rx + 96, dty + 10, 0xFF282828, false);
		g.fill(rx + 29, dty + 9, rx + 83, dty + 81, 0xFF343434);
		g.fill(rx + 30, dty + 10, rx + 82, dty + 80, 0xFF080808);
		drawPlayer(g, rx + 30, dty + 10, rx + 82, dty + 80, mx, my);
		g.text(font, "→", rx + 144, dty + 37, 0xFF282828, true);

		int hs = (popup == null) ? hoveredSlot(mx, my) : -1;
		boolean hasCarried = !carried.isEmpty() || dragDistributing;
		for (int i = 0; i <= 45; i++) {
			int x = sx(i), y = sy(i) + dy;
			cell(g, x, y);
			drawSlotSilhouettes(g, i, x, y);
			ItemStack st = menu().getSlot(i).getItem();
			if (!st.isEmpty()) {
				g.item(st, x + 1, y + 1);
				g.itemDecorations(font, st, x + 1, y + 1);
			}
			if (dragDistributing && dragTargetSlots.contains(i)) {
				g.fill(x + 1, y + 1, x + C - 1, y + C - 1, 0x66A0E8FF);
				if (i == hs) g.fill(x + 1, y + 1, x + C - 1, y + C - 1, 0x99FFFFFF);
			} else if (i == hs) {
				g.fill(x + 1, y + 1, x + C - 1, y + C - 1, hasCarried ? 0x99FFF3B0 : 0x80FFFFFF);
				if (hasCarried) {
					g.fill(x + 1, y + 1, x + C - 1, y + 2, 0xCCFFFFFF);
					g.fill(x + 1, y + C - 2, x + C - 1, y + C - 1, 0xCCFFFFFF);
				}
			}
		}

		int hc = (showCatalog() && popup == null) ? hoveredCell(mx, my) : -1;

		ItemStack hover = ItemStack.EMPTY;
		if (popup != null) {
			drawRoundedPanel(g, px, py + dy, pw, ph);
			for (int r = 0; r < popupRows(); r++) {
				for (int c = 0; c < pCols; c++) {
					int idx = (r + pScroll) * pCols + c, x = px + 4 + c * C, y = py + 4 + r * C + dy;
					cell(g, x, y);
					if (idx >= popup.size()) continue;
					g.item(popup.get(idx), x + 1, y + 1);
					if (in(mx, my, x, y - dy, C, C)) {
						g.fill(x + 1, y + 1, x + C - 1, y + C - 1, 0x80FFFFFF);
						hover = popup.get(idx);
					}
				}
			}
		} else if (hc >= 0 && carried.isEmpty()) hover = view.get(hc).icon();
		else if (hs >= 0 && carried.isEmpty()) hover = menu().getSlot(hs).getItem();

		ItemStack cursorStack = dragDistributing ? dragSourceStack : carried;
		if (!cursorStack.isEmpty()) {
			drawCarriedScaled(g, cursorStack, mx, my);
		} else if (!hover.isEmpty()) g.setTooltipForNextFrame(font, hover, mx, my);
		else if (tipHolder[0] != null) g.setTooltipForNextFrame(font, tipHolder[0], mx, my);
	}

	private void drawPlayer(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int mx, int my) {
		try {
			for (Method m : InventoryScreen.class.getMethods()) {
				if (m.getName().endsWith("EntityInInventoryFollowsMouse") && m.getParameterCount() == 10) {
					m.invoke(null, g, x1, y1, x2, y2, 30, 0.0625F, (float) mx, (float) my, player);
					return;
				}
			}
		} catch (Throwable ignored) { }
	}

	private int popupRows() { return Math.min(5, (popup.size() + pCols - 1) / pCols); }

	private void openPopup(Entry e, int cellX, int cellY) {
		popup = e.variants();
		pCols = Math.min(COLS, popup.size());
		pw = pCols * C + 8;
		ph = popupRows() * C + 8;
		px = Mth.clamp(cellX - 4, lx + 2, lx + LW - pw - 2);
		py = cellY + C + 2 + ph <= ty + PH ? cellY + C + 2 : cellY - ph - 2;
		pScroll = 0;
	}

	// ---------------------------------------------------------------- surukleme ile esit dagitma (7)
	private void beginDragDistribution(int initialSlot) {
		if (carried.isEmpty() || carried.getCount() <= 1) return;
		dragDistributing = true;
		dragSourceStack = carried.copy();
		dragTargetSlots.clear();
		dragSnapshotSlots.clear();
		for (int i = 0; i <= 45; i++) {
			dragSnapshotSlots.put(i, menu().getSlot(i).getItem().copy());
		}
		if (initialSlot >= 0) tryAddDragSlot(initialSlot);
		recomputeDragDistribution();
	}

	private void tryAddDragSlot(int idx) {
		if (!dragDistributing || idx < 0 || idx > 45 || idx == 0) return;
		if (dragTargetSlots.contains(idx)) return;
		Slot s = menu().getSlot(idx);
		// Halihazirda dolu olan hucreler etkilenmez; yalnizca bos ve uygun hucrelere dagitilir
		ItemStack snap = dragSnapshotSlots.getOrDefault(idx, s.getItem());
		if (!snap.isEmpty() || !s.mayPlace(dragSourceStack)) return;
		dragTargetSlots.add(idx);
	}

	private void recomputeDragDistribution() {
		if (!dragDistributing) return;
		// Once anlik goruntuyu geri yukle
		for (Map.Entry<Integer, ItemStack> e : dragSnapshotSlots.entrySet()) {
			menu().getSlot(e.getKey()).set(e.getValue().copy());
		}
		int total = dragSourceStack.getCount();
		int n = dragTargetSlots.size();
		if (n <= 0) {
			carried = dragSourceStack.copy();
			return;
		}
		// Hucre sayisi arttikca toplam adet bolunur; her hucreye en az 1 adet dusecek sekilde sinirlanir
		int activeSlots = Math.min(n, total);
		int baseShare = total / activeSlots;
		int remainder = total % activeSlots;
		int idxInOrder = 0;
		for (int slotIdx : dragTargetSlots) {
			if (idxInOrder >= activeSlots) break;
			int share = baseShare + (idxInOrder < remainder ? 1 : 0);
			ItemStack part = dragSourceStack.copy();
			part.setCount(share);
			menu().getSlot(slotIdx).set(part);
			dirty.add(slotIdx);
			idxInOrder++;
		}
		int used = activeSlots * baseShare + Math.min(remainder, total);
		int leftOver = Math.max(0, total - used);
		carried = leftOver > 0 ? copyWithCount(dragSourceStack, leftOver) : ItemStack.EMPTY;
	}

	private void finishDragDistribution() {
		if (!dragDistributing) return;
		recomputeDragDistribution();
		flush();
		dragDistributing = false;
		dragSourceStack = ItemStack.EMPTY;
		dragTargetSlots.clear();
		dragSnapshotSlots.clear();
	}

	private void cancelDragDistribution() {
		if (!dragDistributing) return;
		for (Map.Entry<Integer, ItemStack> e : dragSnapshotSlots.entrySet()) {
			menu().getSlot(e.getKey()).set(e.getValue().copy());
		}
		carried = dragSourceStack.copy();
		dragDistributing = false;
		dragSourceStack = ItemStack.EMPTY;
		dragTargetSlots.clear();
		dragSnapshotSlots.clear();
	}

	private static ItemStack copyWithCount(ItemStack proto, int count) {
		ItemStack c = proto.copy();
		c.setCount(Math.max(0, Math.min(count, c.getMaxStackSize())));
		return c;
	}

	// ---------------------------------------------------------------- input
	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
		double mx = e.x(), my = e.y();
		int b = e.button();
		boolean left = b == InputConstants.MOUSE_BUTTON_LEFT, right = b == InputConstants.MOUSE_BUTTON_RIGHT;
		if (!left && !right) return super.mouseClicked(e, dbl);

		if (showSearch()) {
			boolean inside = in(mx, my, lx + 9, ty + 22, LW - 18, 14);
			search.setFocused(inside);
			if (inside) return super.mouseClicked(e, dbl);
		}

		// Popup tiklamasi: secilen varyasyonu envantere isinlamadan imlece al (sol: tam yigin, sag: 1 adet)
		if (popup != null) {
			if (in(mx, my, px, py, pw, ph)) {
				int c = ((int) mx - px - 4) / C, r = ((int) my - py - 4) / C, idx = (r + pScroll) * pCols + c;
				if (c >= 0 && r >= 0 && c < pCols && idx < popup.size()) {
					pickToCursor(popup.get(idx), right);
					popup = null;
				}
				return true;
			}
			popup = null;
		}

		// Kapat ve yardim butonlari
		if (in(mx, my, closeBtnX(), ty - 20, 14, 16)) { onClose(); return true; }
		if (in(mx, my, helpBtnX(), ty - 20, 14, 16)) { return true; }

		// Sag ustteki 2 mod sekmesi: 1 -> Katalog+Envanter, 2 -> Sadece Envanter
		int[] clickModes = { 1, 2 };
		for (int sIdx = 0; sIdx < 2; sIdx++) {
			if (!in(mx, my, modeBtnX(sIdx), ty - 21, 22, 18)) continue;
			viewMode = clickModes[sIdx];
			search.setValue("");
			init(width, height);
			return true;
		}

		// Katalog paneli etkileşimleri
		if (showCatalog()) {
			for (int i = 0; i <= SEARCH_TAB; i++) {
				if (in(mx, my, ltx(i), ty - 24, 28, 24)) {
					tab = i;
					search.setValue("");
					refresh();
					return true;
				}
			}

			int hc = hoveredCell(mx, my);
			if (hc >= 0) {
				if (!carried.isEmpty()) {
					carried = ItemStack.EMPTY;
					return true;
				}
				Entry en = view.get(hc);
				if (en.grouped()) {
					openPopup(en, lx + 8 + (hc % COLS) * C, ty + 40 + (hc / COLS - scroll) * C);
				} else {
					// Soldan alindigi gibi saga isinlanmaz; imlece alinir ve tek tikla istenen yere birakilir
					pickToCursor(en.icon(), right);
				}
				return true;
			}

			int sbx = lx + 8 + COLS * C + 4;
			if (in(mx, my, sbx, ty + 40, 8, ROWS * C)) {
				dragBar = true;
				dragTo(my);
				return true;
			}
			if (in(mx, my, lx, ty, LW, PH)) {
				carried = ItemStack.EMPTY;
				return true;
			}
		}

		// Sag panel slotlari: sol tikta cogul yigin tasiniyorsa surukleme ile bolme baslatilabilir
		int hs = hoveredSlot(mx, my);
		if (hs >= 0) {
			if (dbl && hs > 0 && !e.hasShiftDown()) {
				gatherMatchingStacks(hs, left);
				return true;
			}
			if (left && !carried.isEmpty() && carried.getCount() > 1 && hs > 0 && menu().getSlot(hs).getItem().isEmpty()) {
				beginDragDistribution(hs);
				return true;
			}
			clickSlot(hs, left, e.hasShiftDown());
			return true;
		}

		// Disari tikla: tasinan esyayi at
		boolean overAny = (showCatalog() && in(mx, my, lx, ty, LW, PH)) || (showInventory() && in(mx, my, rx, ty, RW, PH));
		if (!carried.isEmpty() && !overAny) {
			mc.gameMode.handleCreativeModeItemDrop(carried);
			carried = ItemStack.EMPTY;
			return true;
		}
		return super.mouseClicked(e, dbl);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
		if (dragBar) { dragTo(e.y()); return true; }
		if (dragDistributing && e.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			int hs = hoveredSlot(e.x(), e.y());
			if (hs >= 0) {
				tryAddDragSlot(hs);
				recomputeDragDistribution();
			}
			return true;
		}
		return super.mouseDragged(e, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent e) {
		dragBar = false;
		if (dragDistributing && e.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			finishDragDistribution();
			return true;
		}
		return super.mouseReleased(e);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		int dir = (int) -Math.signum(sy);
		if (popup != null && in(mx, my, px, py, pw, ph)) {
			int max = Math.max(0, (popup.size() + pCols - 1) / pCols - popupRows());
			pScroll = Mth.clamp(pScroll + dir, 0, max);
			return true;
		}
		if (showCatalog() && in(mx, my, lx, ty, LW, PH)) { scroll += dir; return true; }
		return super.mouseScrolled(mx, my, sx, sy);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		if (showSearch() && search.isFocused()) return super.keyPressed(e);
		if (mc.options.keyInventory.matches(e)) { onClose(); return true; }
		int hs = hoveredSlot(lastMx, lastMy);
		if (hs > 0) {
			for (int n = 0; n < 9; n++) if (mc.options.keyHotbarSlots[n].matches(e)) { swap(hs, 36 + n); return true; }
			if (mc.options.keyDrop.matches(e)) { drop(hs, e.hasControlDown()); return true; }
		}
		return super.keyPressed(e);
	}

	private void dragTo(double my) {
		int max = Math.max(0, rowsTotal() - ROWS);
		double f = (my - (ty + 40) - 7) / (double) (ROWS * C - 14);
		scroll = (int) Math.round(Mth.clamp(f, 0, 1) * max);
	}

	// ---------------------------------------------------------------- envanter islemleri
	private void pickToCursor(ItemStack proto, boolean one) {
		if (proto == null || proto.isEmpty()) return;
		ItemStack st = proto.copy();
		st.setCount(one ? 1 : st.getMaxStackSize());
		if (carried.isEmpty()) {
			carried = st;
		} else if (ItemStack.isSameItemSameComponents(carried, st)) {
			int add = Math.min(st.getCount(), carried.getMaxStackSize() - carried.getCount());
			if (add > 0) carried.grow(add);
		} else {
			carried = st;
		}
	}

	private void flush() {
		if (dirty.isEmpty()) return;
		for (int i : dirty) {
			if (i >= 1 && i <= 45) {
				Slot slot = menu().getSlot(i);
				ItemStack st = slot.getItem();
				ItemStack copy = st.isEmpty() ? ItemStack.EMPTY : st.copy();
				slot.setChanged();
				mc.gameMode.handleCreativeModeItemAdd(copy, i);
			}
		}
		dirty.clear();
	}

	private void moveInto(ItemStack st, int from, int to) {
		for (int i = from; i <= to && !st.isEmpty(); i++) {
			Slot s = menu().getSlot(i);
			ItemStack in = s.getItem();
			if (!in.isEmpty() && ItemStack.isSameItemSameComponents(in, st)) {
				int n = Math.min(st.getCount(), s.getMaxStackSize(in) - in.getCount());
				if (n > 0) { in.grow(n); st.shrink(n); s.set(in); dirty.add(i); }
			}
		}
		for (int i = from; i <= to && !st.isEmpty(); i++) {
			Slot s = menu().getSlot(i);
			if (s.getItem().isEmpty() && s.mayPlace(st)) {
				s.set(st.split(Math.min(st.getCount(), s.getMaxStackSize(st))));
				dirty.add(i);
			}
		}
	}

	private void gatherMatchingStacks(int clickedSlot, boolean left) {
		if (clickedSlot < 0 || clickedSlot > 45 || clickedSlot == 0) return;
		Slot target = menu().getSlot(clickedSlot);
		ItemStack anchor = carried.isEmpty() ? target.getItem() : carried;
		if (anchor == null || anchor.isEmpty()) return;

		int itemCap = anchor.getMaxStackSize();
		int slotCap = target.getMaxStackSize(anchor);
		int maxStack = Math.max(1, Math.min(itemCap, slotCap > 0 ? slotCap : itemCap));

		ItemStack collector = carried.isEmpty() ? anchor.copy() : carried.copy();
		if (collector.getCount() > maxStack) collector.setCount(maxStack);
		if (carried.isEmpty()) {
			target.set(ItemStack.EMPTY);
			dirty.add(clickedSlot);
		}

		// Once tiklanan yuvayi maksimum sinira tamamlamak icin diger slotlardan cek
		for (int i = 1; i <= 45 && collector.getCount() < maxStack; i++) {
			if (i == clickedSlot) continue;
			Slot s = menu().getSlot(i);
			ItemStack cur = s.getItem();
			if (cur.isEmpty() || !ItemStack.isSameItemSameComponents(cur, collector)) continue;
			int need = maxStack - collector.getCount();
			int take = Math.min(need, cur.getCount());
			if (take > 0) {
				cur.shrink(take);
				collector.grow(take);
				s.set(cur.isEmpty() ? ItemStack.EMPTY : cur);
				dirty.add(i);
			}
		}

		if (left) {
			// Sol cift tik: toplanan yigin imlecte tasinir (maxStack sinirinda)
			carried = collector;
		} else {
			// Sag cift tik: tiklanan yuvaya maxStack sinirina kadar topla, fazlasi imlecte kalsin
			int put = Math.min(maxStack, collector.getCount());
			ItemStack slotStack = collector.copy();
			slotStack.setCount(put);
			target.set(slotStack);
			dirty.add(clickedSlot);
			int rem = collector.getCount() - put;
			carried = rem > 0 ? copyWithCount(collector, rem) : ItemStack.EMPTY;
		}
		flush();
	}

	private void clickSlot(int idx, boolean left, boolean shift) {
		Slot s = menu().getSlot(idx);
		if (idx == 0) {
			if (carried.isEmpty() && s.hasItem()) {
				try {
					Object inputType = net.minecraft.world.inventory.ContainerInput.QUICK_MOVE;
					for (Method m : mc.gameMode.getClass().getMethods()) {
						if (m.getName().equals("handleInventoryMouseClick") && m.getParameterCount() == 5) {
							m.invoke(mc.gameMode, 0, 0, 0, inputType, player);
							break;
						}
					}
				} catch (Throwable ignored) { }
			}
			return;
		}
		ItemStack in = s.getItem();
		if (shift) {
			if (in.isEmpty()) return;
			ItemStack st = in.copy();
			if (idx >= 36 && idx <= 44) moveInto(st, 9, 35);
			else if (idx >= 9 && idx <= 35) { equip(st); moveInto(st, 36, 44); }
			else { moveInto(st, 9, 35); moveInto(st, 36, 44); }
			s.set(st.isEmpty() ? ItemStack.EMPTY : st);
			dirty.add(idx);
			flush();
			return;
		}
		int limit = carried.isEmpty() ? 0 : s.getMaxStackSize(carried);
		if (left) {
			if (carried.isEmpty()) { carried = in.copy(); s.set(ItemStack.EMPTY); }
			else if (in.isEmpty()) { if (s.mayPlace(carried)) { s.set(carried.split(Math.min(carried.getCount(), limit))); } }
			else if (ItemStack.isSameItemSameComponents(in, carried)) {
				int n = Math.min(carried.getCount(), limit - in.getCount());
				if (n > 0) { in.grow(n); carried.shrink(n); s.set(in); }
			} else if (s.mayPlace(carried) && carried.getCount() <= limit) { ItemStack t = in.copy(); s.set(carried); carried = t; }
		} else {
			if (carried.isEmpty()) { if (!in.isEmpty()) { carried = in.split((in.getCount() + 1) / 2); s.set(in); } }
			else if (s.mayPlace(carried) && in.isEmpty()) s.set(carried.split(1));
			else if (ItemStack.isSameItemSameComponents(in, carried) && in.getCount() < limit) { in.grow(1); carried.shrink(1); s.set(in); }
			else if (s.mayPlace(carried) && carried.getCount() <= limit) { ItemStack t = in.copy(); s.set(carried); carried = t; }
		}
		dirty.add(idx);
		flush();
	}

	private void equip(ItemStack st) {
		for (int i = 5; i <= 8 && !st.isEmpty(); i++) {
			Slot s = menu().getSlot(i);
			if (s.getItem().isEmpty() && s.mayPlace(st)) { s.set(st.split(1)); dirty.add(i); }
		}
	}

	private void swap(int a, int b) {
		if (a == 0 || a == b) return;
		Slot sa = menu().getSlot(a), sb = menu().getSlot(b);
		ItemStack x = sa.getItem().copy(), y = sb.getItem().copy();
		if ((!y.isEmpty() && !sa.mayPlace(y)) || (!x.isEmpty() && !sb.mayPlace(x))) return;
		sa.set(y);
		sb.set(x);
		dirty.add(a);
		dirty.add(b);
		flush();
	}

	private void drop(int idx, boolean all) {
		Slot s = menu().getSlot(idx);
		ItemStack in = s.getItem();
		if (in.isEmpty()) return;
		ItemStack d = in.split(all ? in.getCount() : 1);
		s.set(in);
		dirty.add(idx);
		flush();
		mc.gameMode.handleCreativeModeItemDrop(d);
	}
}
