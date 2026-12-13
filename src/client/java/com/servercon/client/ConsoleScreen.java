package com.servercon.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** A black rectangle with white text. Click the underlined-looking [links] to do things. */
public final class ConsoleScreen extends Screen {
	private static final int WHITE = 0xFFFFFFFF;
	private static final int BLACK = 0xFF000000;
	private static final int YELLOW = 0xFFFFFF55;
	private static final int GRAY = 0xFFAAAAAA;
	private static final int GREEN = 0xFF55FF55;

	private record Click(int x1, int y1, int x2, int y2, Runnable action) {
	}

	private enum Page {
		INFO, PLUGINS
	}

	private final List<Click> clicks = new ArrayList<>();
	private Page page = Page.INFO;
	private int pluginPage = 0;
	private String copiedKey = null;
	private long copiedAt = 0;
	private int lastMouseX = -1;
	private int lastMouseY = -1;

	public ConsoleScreen() {
		super(Component.literal("Console"));
		Minecraft mc = Minecraft.getInstance();
		if (Tracker.seed == null && !Tracker.seedFailed && !Tracker.seedPending) {
			Tracker.requestSeed(mc);
		}
	}

	// ------------------------------------------------------------------ drawing helpers

	private int textWidth(String s) {
		return this.font.width(Component.literal(s));
	}

	private void text(GuiGraphicsExtractor g, String s, int x, int y, int color) {
		g.text(this.font, s, x, y, color);
	}

	/** Draws a clickable piece of text. Returns its width. */
	private int link(GuiGraphicsExtractor g, String s, int x, int y, int mx, int my, int baseColor, Runnable action) {
		int w = textWidth(s);
		int h = this.font.lineHeight;
		boolean hover = mx >= x && mx <= x + w && my >= y && my <= y + h;
		text(g, s, x, y, hover ? YELLOW : baseColor);
		clicks.add(new Click(x, y, x + w, y + h, action));
		return w;
	}

	/** A line of text that copies copyValue when clicked, with a [Copy] link next to it. */
	private void copyRow(GuiGraphicsExtractor g, String line, String copyValue, String key, int x, int y, int mx, int my) {
		Runnable copy = () -> {
			GLFW.glfwSetClipboardString(Minecraft.getInstance().getWindow().handle(), copyValue);
			copiedKey = key;
			copiedAt = System.currentTimeMillis();
		};
		int w = link(g, line, x, y, mx, my, WHITE, copy);
		int cx = x + w + 8;
		cx += link(g, "[Copy]", cx, y, mx, my, GRAY, copy) + 8;
		if (key.equals(copiedKey) && System.currentTimeMillis() - copiedAt < 1500) {
			text(g, "Copied!", cx, y, GREEN);
		}
	}

	private List<String> wrap(String s, int maxWidth) {
		List<String> out = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		for (String word : s.split(" ")) {
			String test = cur.length() == 0 ? word : cur + " " + word;
			if (cur.length() > 0 && textWidth(test) > maxWidth) {
				out.add(cur.toString());
				cur = new StringBuilder(word);
			} else {
				cur = new StringBuilder(test);
			}
		}
		if (cur.length() > 0) out.add(cur.toString());
		return out;
	}

	private static String clock(long millis) {
		long s = millis / 1000;
		return String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
	}

	private static String blocks(double d) {
		return String.format(Locale.ROOT, "%,.0f", d);
	}

	// ------------------------------------------------------------------ main render

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		clicks.clear();
		lastMouseX = mouseX;
		lastMouseY = mouseY;
		Minecraft mc = Minecraft.getInstance();

		int left = 20;
		int top = 20;
		int right = this.width - 20;
		int bottom = this.height - 20;
		g.fill(left, top, right, bottom, BLACK);

		int x = left + 8;
		int y = top + 8;
		int lh = this.font.lineHeight + 3;

		// tabs
		int tx = x;
		tx += link(g, "[Info]", tx, y, mouseX, mouseY, page == Page.INFO ? GREEN : WHITE, () -> page = Page.INFO) + 8;
		tx += link(g, "[Plugins]", tx, y, mouseX, mouseY, page == Page.PLUGINS ? GREEN : WHITE, () -> {
			page = Page.PLUGINS;
			pluginPage = 0;
			if (Tracker.plugins == null) Tracker.requestPlugins(Minecraft.getInstance());
		}) + 8;
		String close = "[Close]";
		link(g, close, right - 8 - textWidth(close), y, mouseX, mouseY, WHITE, this::onClose);
		y += lh * 2;

		if (page == Page.INFO) {
			infoPage(g, mc, x, y, lh, mouseX, mouseY);
		} else {
			pluginsPage(g, mc, x, y, right - 8, bottom - 8, lh, mouseX, mouseY);
		}
	}

	private void infoPage(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int lh, int mx, int my) {
		// IP
		String ip = Tracker.serverIp(mc);
		if (ip != null) {
			copyRow(g, "IP: " + ip, ip, "ip", x, y, mx, my);
		} else {
			text(g, "IP: not on a multiplayer server", x, y, WHITE);
		}
		y += lh;

		// software
		String brand = Tracker.brand(mc);
		text(g, "Software: " + (brand == null ? "unknown" : brand), x, y, WHITE);
		y += lh;
		String version = Tracker.versionText(mc);
		if (version != null && !version.isBlank()) {
			text(g, "Server version: " + version, x, y, WHITE);
			y += lh;
		}

		// players
		Integer online = Tracker.playersOnline(mc);
		Integer max = Tracker.playersMax(mc);
		String players = online == null ? "unknown" : String.valueOf(online);
		if (max != null) players += " / " + max;
		text(g, "Players online: " + players, x, y, WHITE);
		y += lh;

		// TPS
		Double tps = Tracker.tps();
		text(g, "TPS: " + (tps == null ? "measuring..." : String.format(Locale.ROOT, "%.2f", tps)) + "  (estimated from the server's time updates)", x, y, WHITE);
		y += lh;

		// time
		text(g, "Connected for: " + clock(System.currentTimeMillis() - Tracker.joinedAtMs), x, y, WHITE);
		y += lh;
		Long ticks = Tracker.gameTime(mc);
		if (ticks != null) {
			long secs = ticks / 20;
			text(g, "World age: " + (secs / 86400) + "d " + ((secs / 3600) % 24) + "h " + ((secs / 60) % 60) + "m  (server uptime is not sent to clients)", x, y, WHITE);
			y += lh;
		}

		// seed
		if (Tracker.seed != null) {
			copyRow(g, "Seed: " + Tracker.seed, Tracker.seed, "seed", x, y, mx, my);
		} else if (Tracker.seedPending) {
			text(g, "Seed: asking the server...", x, y, GRAY);
		} else {
			int w = textWidth("Seed: not available (the server only tells ops)  ");
			text(g, "Seed: not available (the server only tells ops)  ", x, y, WHITE);
			link(g, "[Retry]", x + w, y, mx, my, GRAY, () -> Tracker.requestSeed(Minecraft.getInstance()));
		}
		y += lh;

		// world border
		double[] b = Tracker.border(mc);
		if (b == null) {
			text(g, "World border: unknown", x, y, WHITE);
			y += lh;
		} else {
			boolean none = b[0] >= 5.9e7;
			text(g, "World border: " + blocks(b[0]) + " x " + blocks(b[0]) + " blocks" + (none ? "  (default, effectively no border)" : ""), x, y, WHITE);
			y += lh;
			text(g, "Border center: " + blocks(b[1]) + ", " + blocks(b[2]) + "   radius: " + blocks(b[0] / 2), x, y, WHITE);
			y += lh;
			if (Math.abs(b[3] - b[0]) > 0.5) {
				text(g, "Border is moving to " + blocks(b[3]) + " blocks wide", x, y, YELLOW);
				y += lh;
			}
		}

		// ops
		text(g, "Opped players: the server never sends this list to clients", x, y, GRAY);
	}

	private void pluginsPage(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int rightEdge, int bottomEdge, int lh, int mx, int my) {
		int w = textWidth("[Refresh]");
		link(g, "[Refresh]", x, y, mx, my, WHITE, () -> {
			Tracker.plugins = null;
			pluginPage = 0;
			Tracker.requestPlugins(Minecraft.getInstance());
		});
		text(g, "  (runs /plugins and shows the answer)", x + w, y, GRAY);
		y += lh * 2;

		if (Tracker.pluginsPending || Tracker.plugins == null) {
			text(g, "Asking the server...", x, y, GRAY);
			return;
		}
		if (Tracker.pluginsFailed || Tracker.plugins.isEmpty()) {
			text(g, "The server did not answer /plugins (it may be hidden or blocked).", x, y, WHITE);
			return;
		}

		List<String> lines = new ArrayList<>();
		for (String raw : Tracker.plugins) {
			lines.addAll(wrap(raw, rightEdge - x));
		}

		int capacity = Math.max(1, (bottomEdge - y) / lh - 2);
		int pages = Math.max(1, (lines.size() + capacity - 1) / capacity);
		if (pluginPage >= pages) pluginPage = pages - 1;
		if (pluginPage < 0) pluginPage = 0;

		int from = pluginPage * capacity;
		for (int i = from; i < Math.min(lines.size(), from + capacity); i++) {
			text(g, lines.get(i), x, y, WHITE);
			y += lh;
		}

		if (pages > 1) {
			int py = bottomEdge - this.font.lineHeight;
			int px = x;
			px += link(g, "[Prev]", px, py, mx, my, WHITE, () -> pluginPage--) + 8;
			px += link(g, "[Next]", px, py, mx, my, WHITE, () -> pluginPage++) + 8;
			text(g, "page " + (pluginPage + 1) + " / " + pages, px, py, GRAY);
		}
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		// uses the mouse position from the last drawn frame
		int mx = lastMouseX;
		int my = lastMouseY;
		for (Click c : clicks) {
			if (mx >= c.x1() && mx <= c.x2() && my >= c.y1() && my <= c.y2()) {
				c.action().run();
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}
}
