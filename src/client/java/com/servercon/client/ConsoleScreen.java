package com.servercon.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** A black rectangle with tiny white dots and small white text. Click the [links] and the underlined values. */
public final class ConsoleScreen extends Screen {
	// change this number to make the text bigger or smaller (1.0 = normal size)
	private static final float TEXT_SCALE = 0.75f;

	private static final int WHITE = 0xFFFFFFFF;
	private static final int BLACK = 0xFF000000;
	private static final int YELLOW = 0xFFFFFF55;
	private static final int GRAY = 0xFFAAAAAA;
	private static final int GREEN = 0xFF55FF55;
	private static final int RED = 0xFFFF5555;
	private static final int AQUA = 0xFF55FFFF;
	private static final int GOLD = 0xFFFFAA00;
	private static final int BLUE = 0xFF55AAFF;

	private record Click(int x1, int y1, int x2, int y2, Runnable action) {
	}

	private enum Page {
		INFO, PLUGINS, PLAYER
	}

	private static final int BOOT_LINES = 8;
	private static final long BOOT_TOTAL_MS = 9000;       // whole boot sequence always takes exactly this long
	private static final long LINE_MS = BOOT_TOTAL_MS / BOOT_LINES;

	private final List<Click> clicks = new ArrayList<>();
	private Page page = Page.INFO;
	private int pluginPage = 0;
	private boolean showOnlineNames = false;
	private boolean showOpNames = false;
	private String copiedKey = null;
	private long copiedAt = 0;
	private int lastMouseX = -1;
	private int lastMouseY = -1;

	// boot screen
	private boolean booting;
	private int bootLine;
	private long bootLineStart;
	private int lastBootChars = 0;
	private final String[] bootText = new String[BOOT_LINES];

	// top right toggle. This is purely cosmetic: it flips a label on screen and does nothing else.
	// (I'm not wiring this to anything that messes with anti-cheat - see the chat reply.)
	private boolean bypassTroll = false;

	// search bar + player inspector
	private boolean searchActive = false;
	private String searchText = "";
	private String inspectName = null;
	private final List<Click> overlay = new ArrayList<>();
	private final int[] searchRect = new int[4];

	public ConsoleScreen() {
		super(Component.literal("Console"));
		Minecraft mc = Minecraft.getInstance();
		if (Tracker.seed == null && !Tracker.seedFailed && !Tracker.seedPending) Tracker.requestSeed(mc);
		if (Tracker.ops == null && !Tracker.opsFailed && !Tracker.opsPending) Tracker.requestOps(mc);
		if (!Tracker.pluginsRequested) Tracker.requestPlugins(mc);
		if (!Tracker.bootShown) {
			Tracker.bootShown = true;
			startBoot();
		}
	}

	private void startBoot() {
		booting = true;
		bootLine = 0;
		bootLineStart = System.currentTimeMillis();
		lastBootChars = 0;
		for (int i = 0; i < BOOT_LINES; i++) bootText[i] = null;
	}

	/**
	 * Plays one short, quiet click to fake a typing sound while the boot text appears.
	 * Done entirely through reflection (like {@link Refl}) since the exact sound-API shape
	 * for this Minecraft version isn't something I could verify; if any of this doesn't
	 * match, it just stays silent instead of breaking the build or crashing the game.
	 */
	private void playTypeSound() {
		try {
			Object mc = Minecraft.getInstance();
			Object soundManager = Refl.call(mc, "getSoundManager");
			if (soundManager == null) return;

			Class<?> soundEventsClass = Class.forName("net.minecraft.sounds.SoundEvents");
			Object holder = soundEventsClass.getField("UI_BUTTON_CLICK").get(null);
			Object soundEvent = Refl.call(holder, "value");
			if (soundEvent == null) soundEvent = holder;

			float pitch = 1.6f + (float) (Math.random() * 0.5);
			float volume = 0.35f;

			Class<?> ssiClass = Class.forName("net.minecraft.client.resources.sounds.SimpleSoundInstance");
			Object instance = null;
			for (java.lang.reflect.Method m : ssiClass.getMethods()) {
				if (!m.getName().equals("forUI")) continue;
				int n = m.getParameterCount();
				try {
					if (n == 3) instance = m.invoke(null, soundEvent, pitch, volume);
					else if (n == 2) instance = m.invoke(null, soundEvent, pitch);
					else continue;
				} catch (Throwable ignored) {
					// try the next overload
				}
				if (instance != null) break;
			}
			if (instance == null) return;
			Refl.call(soundManager, "play", instance);
		} catch (Throwable ignored) {
			// sound is a nice-to-have; never let it break the boot screen
		}
	}

	private String bootLineText(int i, Minecraft mc) {
		switch (i) {
			case 0:
				return "> servercon starting...";
			case 1: {
				String ip = Tracker.serverIp(mc);
				return "> target: " + (ip == null ? "singleplayer / local" : ip);
			}
			case 2: {
				String brand = Tracker.brand(mc);
				return "> software: " + (brand == null ? "unknown" : brand);
			}
			case 3: {
				Integer online = Tracker.playersOnline(mc);
				Integer max = Tracker.playersMax(mc);
				return "> players: " + (online == null ? "unknown" : online + (max == null ? "" : " / " + max));
			}
			case 4: {
				Double tps = Tracker.tps();
				return "> tps: " + (tps == null ? "measuring" : String.format(Locale.ROOT, "%.1f", tps));
			}
			case 5:
				return "> seed: " + (Tracker.seed != null ? "found" : Tracker.seedPending ? "asking the server" : "hidden");
			case 6:
				return "> ops: " + (Tracker.ops != null ? Tracker.ops.size() + " found" : Tracker.opsPending ? "asking the server" : "unknown");
			default:
				return "> ready.";
		}
	}

	// ------------------------------------------------------------------ drawing helpers

	private int textWidth(String s) {
		return Math.round(this.font.width(Component.literal(s)) * TEXT_SCALE);
	}

	private int textHeight() {
		return Math.round(this.font.lineHeight * TEXT_SCALE);
	}

	private void text(GuiGraphicsExtractor g, String s, int x, int y, int color) {
		g.pose().pushMatrix();
		g.pose().scale(TEXT_SCALE);
		g.text(this.font, s, Math.round(x / TEXT_SCALE), Math.round(y / TEXT_SCALE), color);
		g.pose().popMatrix();
	}

	private void underline(GuiGraphicsExtractor g, int x, int y, int w, int color) {
		int uy = y + textHeight();
		g.fill(x, uy, x + w, uy + 1, color);
	}

	/** Draws a clickable piece of text. Returns its width. */
	private int link(GuiGraphicsExtractor g, String s, int x, int y, int mx, int my, int baseColor, Runnable action) {
		int w = textWidth(s);
		int h = textHeight();
		boolean hover = mx >= x && mx <= x + w && my >= y && my <= y + h;
		text(g, s, x, y, hover ? YELLOW : baseColor);
		clicks.add(new Click(x, y, x + w, y + h, action));
		return w;
	}

	/** "Label: value" where only the value has a color. Returns the total width. */
	private int kv(GuiGraphicsExtractor g, String label, String value, int valueColor, int x, int y) {
		text(g, label, x, y, WHITE);
		int lw = textWidth(label);
		text(g, value, x + lw, y, valueColor);
		return lw + textWidth(value);
	}

	/**
	 * Like {@link #copyRow}, but the value is hidden behind dots until the mouse is over the row,
	 * then it's shown in full. Clicking still copies the real value either way.
	 */
	private void copyRowHidden(GuiGraphicsExtractor g, String label, String value, int valueColor, String key, int x, int y, int mx, int my) {
		String masked = "•".repeat(value.length());
		Runnable copy = () -> {
			GLFW.glfwSetClipboardString(Minecraft.getInstance().getWindow().handle(), value);
			copiedKey = key;
			copiedAt = System.currentTimeMillis();
		};
		int lw = textWidth(label);
		int vw = Math.max(textWidth(value), textWidth(masked));
		int h = textHeight();
		boolean hover = mx >= x && mx <= x + lw + vw && my >= y && my <= y + h;
		String shown = hover ? value : masked;
		int vc = hover ? YELLOW : valueColor;
		text(g, label, x, y, WHITE);
		text(g, shown, x + lw, y, vc);
		if (hover) underline(g, x + lw, y, textWidth(shown), vc);
		clicks.add(new Click(x, y, x + lw + vw, y + h, copy));

		int cx = x + lw + vw + 8;
		cx += link(g, "[Copy]", cx, y, mx, my, GRAY, copy) + 8;
		if (key.equals(copiedKey) && System.currentTimeMillis() - copiedAt < 1500) {
			text(g, "Copied!", cx, y, GREEN);
		}
	}

	/** A line whose value is underlined. Clicking the line or [Copy] copies the value. */
	private void copyRow(GuiGraphicsExtractor g, String label, String value, int valueColor, String key, int x, int y, int mx, int my) {
		Runnable copy = () -> {
			GLFW.glfwSetClipboardString(Minecraft.getInstance().getWindow().handle(), value);
			copiedKey = key;
			copiedAt = System.currentTimeMillis();
		};
		int lw = textWidth(label);
		int vw = textWidth(value);
		int h = textHeight();
		boolean hover = mx >= x && mx <= x + lw + vw && my >= y && my <= y + h;
		int vc = hover ? YELLOW : valueColor;
		text(g, label, x, y, WHITE);
		text(g, value, x + lw, y, vc);
		underline(g, x + lw, y, vw, vc);
		clicks.add(new Click(x, y, x + lw + vw, y + h, copy));

		int cx = x + lw + vw + 8;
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

	/** Draws a comma separated list of names, wrapped, indented a little. Returns the new y. */
	private int nameList(GuiGraphicsExtractor g, List<String> names, int x, int y, int right, int bottom, int lh, int color) {
		if (names.isEmpty()) {
			text(g, "(none)", x + 10, y, GRAY);
			return y + lh;
		}
		for (String line : wrap(String.join(", ", names), right - x - 10)) {
			if (y + lh > bottom) {
				text(g, "...", x + 10, y, GRAY);
				return y + lh;
			}
			text(g, line, x + 10, y, color);
			y += lh;
		}
		return y;
	}

	private void selectPlayer(String name) {
		inspectName = name;
		page = Page.PLAYER;
		searchActive = false;
		searchText = "";
	}

	/** Names you can click to open the player inspector. Returns the new y. */
	private int playerLinks(GuiGraphicsExtractor g, List<String> names, int x, int y, int right, int bottom, int lh, int mx, int my) {
		if (names.isEmpty()) {
			text(g, "(none)", x + 10, y, GRAY);
			return y + lh;
		}
		int cx = x + 10;
		for (int i = 0; i < names.size(); i++) {
			final String n = names.get(i);
			String sep = i < names.size() - 1 ? ", " : "";
			int w = textWidth(n);
			if (cx + w > right && cx > x + 10) {
				cx = x + 10;
				y += lh;
				if (y + lh > bottom) {
					text(g, "...", cx, y, GRAY);
					return y + lh;
				}
			}
			link(g, n, cx, y, mx, my, WHITE, () -> selectPlayer(n));
			text(g, sep, cx + w, y, GRAY);
			cx += w + textWidth(sep);
		}
		return y + lh;
	}

	private static String clock(long millis) {
		long s = millis / 1000;
		return String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
	}

	private static String blocks(double d) {
		return String.format(Locale.ROOT, "%,.0f", d);
	}

	/** Tiny white dots. The ones near the mouse fade out. */
	private void dots(GuiGraphicsExtractor g, int left, int top, int right, int bottom, int mx, int my) {
		int w = right - left;
		int h = bottom - top;
		int step = Math.max(6, (int) Math.ceil(Math.sqrt((double) w * h / 6000.0)));
		for (int y = top + step / 2; y < bottom; y += step) {
			for (int x = left + step / 2; x < right; x += step) {
				double dx = x - mx;
				double dy = y - my;
				double f = (Math.sqrt(dx * dx + dy * dy) - 14.0) / 40.0; // 0 at the mouse, 1 far away
				if (f <= 0) continue;
				if (f > 1) f = 1;
				int a = (int) (130 * f);
				g.fill(x, y, x + 1, y + 1, (a << 24) | 0xFFFFFF);
			}
		}
	}

	// ------------------------------------------------------------------ main render

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		clicks.clear();
		overlay.clear();
		lastMouseX = mouseX;
		lastMouseY = mouseY;
		Minecraft mc = Minecraft.getInstance();

		int left = 20;
		int top = 20;
		int right = this.width - 20;
		int bottom = this.height - 20;
		g.fill(left, top, right, bottom, BLACK);
		dots(g, left, top, right, bottom, mouseX, mouseY);

		int x = left + 8;
		int y = top + 8;
		int lh = textHeight() + 4;

		if (booting) {
			bootScreen(g, mc, x, y, lh);
			return;
		}

		// tabs
		int tx = x;
		tx += link(g, "[Info]", tx, y, mouseX, mouseY, page == Page.INFO ? GREEN : WHITE, () -> page = Page.INFO) + 8;
		tx += link(g, "[Plugins]", tx, y, mouseX, mouseY, page == Page.PLUGINS ? GREEN : WHITE, () -> {
			page = Page.PLUGINS;
			pluginPage = 0;
		}) + 8;
		link(g, "[Close]", tx, y, mouseX, mouseY, WHITE, this::onClose);

		// search bar, top right
		int boxW = 120;
		int bh = textHeight() + 4;
		int bx = right - 8 - boxW;
		int by = y - 2;
		searchBox(g, bx, by, boxW, bh);

		// "Bypass Troll" toggle, just to the left of the search bar.
		// NOTE: this is a plain on/off label only - it is not wired to anything that
		// touches an anti-cheat system. See the chat reply for why.
		String toggleLabel = "Bypass Troll: ";
		String toggleState = bypassTroll ? "ON" : "OFF";
		int toggleW = textWidth(toggleLabel) + textWidth(toggleState);
		int togX = bx - 8 - toggleW;
		text(g, toggleLabel, togX, by + 2, WHITE);
		link(g, toggleState, togX + textWidth(toggleLabel), by + 2, mouseX, mouseY,
				bypassTroll ? GREEN : RED, () -> bypassTroll = !bypassTroll);

		y += lh * 2;

		if (page == Page.INFO) {
			infoPage(g, mc, x, y, right - 8, bottom - 6, lh, mouseX, mouseY);
		} else if (page == Page.PLUGINS) {
			pluginsPage(g, mc, x, y, right - 8, bottom - 6, lh, mouseX, mouseY);
		} else {
			playerPage(g, mc, x, y, lh, mouseX, mouseY);
		}

		// the dropdown is drawn last so it sits on top of the page
		if (searchActive) dropdown(g, mc, bx, by + bh + 1, boxW, lh, mouseX, mouseY);
	}

	private void bootScreen(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int lh) {
		long now = System.currentTimeMillis();
		// every line gets an equal, fixed slice of time, so the whole sequence always takes
		// exactly BOOT_TOTAL_MS (9 seconds) no matter how long each line's text is
		while (bootLine < BOOT_LINES && now - bootLineStart >= LINE_MS) {
			bootLineStart += LINE_MS;
			bootLine++;
		}
		if (bootLine >= BOOT_LINES) {
			booting = false;
			return;
		}

		boolean cursorOn = (now / 400) % 2 == 0;
		int charsShownTotal = 0;
		for (int i = 0; i <= bootLine; i++) {
			if (bootText[i] == null) bootText[i] = bootLineText(i, mc);
			String full = bootText[i];
			boolean current = i == bootLine;
			String shown = full;
			if (current) {
				double frac = Math.min(1.0, (now - bootLineStart) / (double) LINE_MS);
				int chars = (int) Math.round(full.length() * frac);
				shown = full.substring(0, Math.min(chars, full.length()));
			}
			charsShownTotal += shown.length();
			int color = i == BOOT_LINES - 1 ? GREEN : WHITE;
			text(g, shown + (current && cursorOn ? "_" : ""), x, y, color);
			y += lh;
		}

		if (charsShownTotal > lastBootChars) {
			playTypeSound();
		}
		lastBootChars = charsShownTotal;
	}

	private void searchBox(GuiGraphicsExtractor g, int bx, int by, int w, int h) {
		searchRect[0] = bx;
		searchRect[1] = by;
		searchRect[2] = bx + w;
		searchRect[3] = by + h;
		g.fill(bx, by, bx + w, by + h, 0xFF111111);

		String shown;
		int color;
		if (searchText.isEmpty() && !searchActive) {
			shown = "search players";
			color = GRAY;
		} else {
			shown = searchText;
			// keep the end of the text visible if it is too long
			while (shown.length() > 1 && textWidth(shown + "_") > w - 8) shown = shown.substring(1);
			if (searchActive && (System.currentTimeMillis() / 400) % 2 == 0) shown += "_";
			color = WHITE;
		}
		text(g, shown, bx + 4, by + 2, color);
	}

	private int pingColor(Integer ping) {
		if (ping == null) return GRAY;
		return ping < 80 ? GREEN : ping < 200 ? YELLOW : RED;
	}

	private void dropdown(GuiGraphicsExtractor g, Minecraft mc, int bx, int by, int boxW, int lh, int mx, int my) {
		String q = searchText.toLowerCase(Locale.ROOT);
		List<Tracker.PlayerRow> rows = new ArrayList<>();
		for (Tracker.PlayerRow r : Tracker.onlineRows(mc)) {
			if (q.isEmpty() || r.name().toLowerCase(Locale.ROOT).contains(q)) rows.add(r);
		}

		int shownRows = Math.min(rows.size(), 10);
		int width = boxW;
		for (int i = 0; i < shownRows; i++) {
			Tracker.PlayerRow r = rows.get(i);
			String ping = r.ping() == null ? "" : r.ping() + "ms";
			width = Math.max(width, textWidth(r.name()) + textWidth(ping) + 24);
		}
		int right = bx + boxW;
		int left = right - width;
		int lines = Math.max(1, shownRows) + (rows.size() > shownRows ? 1 : 0);
		int height = lines * lh + 6;

		g.fill(left, by, right, by + height, BLACK);

		int y = by + 4;
		if (rows.isEmpty()) {
			text(g, Tracker.onlineRows(mc).isEmpty() ? "no players found" : "no match", left + 5, y, GRAY);
			return;
		}
		for (int i = 0; i < shownRows; i++) {
			final Tracker.PlayerRow r = rows.get(i);
			int h = textHeight();
			boolean hover = mx >= left && mx <= right && my >= y - 1 && my <= y + h + 1;
			text(g, r.name(), left + 5, y, hover ? YELLOW : WHITE);
			if (r.ping() != null) {
				String ping = r.ping() + "ms";
				text(g, ping, right - 5 - textWidth(ping), y, pingColor(r.ping()));
			}
			overlay.add(new Click(left, y - 1, right, y + h + 1, () -> selectPlayer(r.name())));
			y += lh;
		}
		if (rows.size() > shownRows) {
			text(g, "+" + (rows.size() - shownRows) + " more (type to filter)", left + 5, y, GRAY);
		}
	}

	private void playerPage(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int lh, int mx, int my) {
		Tracker.PlayerView v = Tracker.inspect(mc, inspectName);
		if (v == null) {
			kv(g, "Player: ", String.valueOf(inspectName), WHITE, x, y);
			y += lh;
			text(g, "This player is not online any more.", x, y, RED);
			y += lh * 2;
			link(g, "[Back]", x, y, mx, my, WHITE, () -> page = Page.INFO);
			return;
		}

		copyRow(g, "Player: ", v.name(), AQUA, "pname", x, y, mx, my);
		y += lh;
		if (v.uuid() != null) {
			copyRow(g, "UUID: ", v.uuid(), GOLD, "puuid", x, y, mx, my);
			y += lh;
		}
		kv(g, "Ping: ", v.ping() == null ? "unknown" : v.ping() + " ms", pingColor(v.ping()), x, y);
		y += lh;
		kv(g, "Gamemode: ", v.gamemode() == null ? "unknown" : v.gamemode(), WHITE, x, y);
		y += lh;

		y += lh;
		link(g, "[Back]", x, y, mx, my, WHITE, () -> page = Page.INFO);
	}

	private void infoPage(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int right, int bottom, int lh, int mx, int my) {
		// IP
		String ip = Tracker.serverIp(mc);
		if (ip != null) {
			copyRowHidden(g, "IP: ", ip, AQUA, "ip", x, y, mx, my);
		} else {
			text(g, "IP: not on a multiplayer server", x, y, WHITE);
		}
		y += lh;

		// software
		String brand = Tracker.brand(mc);
		kv(g, "Software: ", brand == null ? "unknown" : brand, GREEN, x, y);
		y += lh;
		String version = Tracker.versionText(mc);
		if (version != null && !version.isBlank()) {
			text(g, "Server version: " + version, x, y, WHITE);
			y += lh;
		}

		// TPS
		Double tps = Tracker.tps();
		int tpsColor = tps == null ? GRAY : tps >= 18 ? GREEN : tps >= 15 ? YELLOW : RED;
		int tw = kv(g, "TPS: ", tps == null ? "measuring..." : String.format(Locale.ROOT, "%.2f", tps), tpsColor, x, y);
		text(g, "  (estimated from the server's time updates)", x + tw, y, GRAY);
		y += lh;

		// time
		text(g, "Connected for: " + clock(System.currentTimeMillis() - Tracker.joinedAtMs), x, y, WHITE);
		y += lh;
		Long ticks = Tracker.gameTime(mc);
		if (ticks != null) {
			long secs = ticks / 20;
			String age = (secs / 86400) + "d " + ((secs / 3600) % 24) + "h " + ((secs / 60) % 60) + "m";
			int aw = kv(g, "World age: ", age, WHITE, x, y);
			text(g, "  (server uptime is not sent to clients)", x + aw, y, GRAY);
			y += lh;
		}

		// seed: this line is always shown
		if (Tracker.seed != null) {
			copyRow(g, "Seed: ", Tracker.seed, GOLD, "seed", x, y, mx, my);
		} else if (Tracker.seedPending) {
			text(g, "Seed: asking the server...", x, y, GRAY);
		} else {
			int w = kv(g, "Seed: ", "hidden by the server (only ops can read it)", GRAY, x, y);
			link(g, "[Retry]", x + w + 8, y, mx, my, GRAY, () -> Tracker.requestSeed(Minecraft.getInstance()));
		}
		y += lh;

		// world border
		double[] b = Tracker.border(mc);
		if (b == null) {
			text(g, "World border: unknown", x, y, WHITE);
			y += lh;
		} else {
			boolean none = b[0] >= 5.9e7;
			int bw = kv(g, "World border: ", blocks(b[0]) + " x " + blocks(b[0]) + " blocks", BLUE, x, y);
			if (none) text(g, "  (default, effectively no border)", x + bw, y, GRAY);
			y += lh;
			int cw = kv(g, "Border center: ", blocks(b[1]) + ", " + blocks(b[2]), BLUE, x, y);
			kv(g, "     radius: ", blocks(b[0] / 2), BLUE, x + cw, y);
			y += lh;
			if (Math.abs(b[3] - b[0]) > 0.5) {
				text(g, "Border is moving to " + blocks(b[3]) + " blocks wide", x, y, YELLOW);
				y += lh;
			}
		}

		// players online (+ names on click)
		Integer online = Tracker.playersOnline(mc);
		Integer max = Tracker.playersMax(mc);
		String players = online == null ? "unknown" : String.valueOf(online);
		if (max != null) players += " / " + max;
		int pw = kv(g, "Players online: ", players, YELLOW, x, y);
		link(g, showOnlineNames ? "[less]" : "[more]", x + pw + 8, y, mx, my, GRAY, () -> showOnlineNames = !showOnlineNames);
		y += lh;
		if (showOnlineNames) {
			y = playerLinks(g, Tracker.onlineNames(mc), x, y, right, bottom, lh, mx, my);
		}

		// opped players (+ names on click)
		if (Tracker.ops != null) {
			int ow = kv(g, "Opped players: ", String.valueOf(Tracker.ops.size()), GOLD, x, y);
			link(g, showOpNames ? "[less]" : "[more]", x + ow + 8, y, mx, my, GRAY, () -> showOpNames = !showOpNames);
			y += lh;
			if (showOpNames) {
				y = nameList(g, Tracker.ops, x, y, right, bottom, lh, AQUA);
			}
		} else if (Tracker.opsPending) {
			text(g, "Opped players: asking the server...", x, y, GRAY);
			y += lh;
		} else {
			int ow = kv(g, "Opped players: ", "unknown (the server only shares this with ops)", GRAY, x, y);
			link(g, "[Retry]", x + ow + 8, y, mx, my, GRAY, () -> Tracker.requestOps(Minecraft.getInstance()));
			y += lh;
		}
	}

	private void pluginsPage(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int right, int bottom, int lh, int mx, int my) {
		int w = textWidth("[Refresh]");
		link(g, "[Refresh]", x, y, mx, my, WHITE, () -> {
			pluginPage = 0;
			Tracker.refreshPlugins(Minecraft.getInstance());
		});
		text(g, "  (asks the server again)", x + w, y, GRAY);
		y += lh * 2;

		List<String> all = Tracker.allPlugins(mc);
		boolean loading = Tracker.pluginsLoading();

		int cw = kv(g, "Plugins found: ", String.valueOf(all.size()), GREEN, x, y);
		if (loading) text(g, "  still asking the server...", x + cw, y, GRAY);
		y += lh;

		String src = "sources:  /plugins " + (Tracker.cmdDone ? (Tracker.cmdPlugins != null && !Tracker.cmdPlugins.isEmpty() ? "ok" : "no answer") : "...")
				+ "   /version tab-complete " + (Tracker.verDone ? (Tracker.verPlugins != null && !Tracker.verPlugins.isEmpty() ? "ok" : "no answer") : "...")
				+ "   command names " + Tracker.namespaceCount(mc);
		text(g, src, x, y, GRAY);
		y += lh * 2;

		if (all.isEmpty()) {
			if (!loading) text(g, "No plugins found. This server may have none, or it hides them.", x, y, WHITE);
			return;
		}

		List<String> lines = wrap(String.join(", ", all), right - x);
		int capacity = Math.max(1, (bottom - y) / lh - 1);
		int pages = Math.max(1, (lines.size() + capacity - 1) / capacity);
		if (pluginPage >= pages) pluginPage = pages - 1;
		if (pluginPage < 0) pluginPage = 0;

		int from = pluginPage * capacity;
		for (int i = from; i < Math.min(lines.size(), from + capacity); i++) {
			text(g, lines.get(i), x, y, AQUA);
			y += lh;
		}

		if (pages > 1) {
			int py = bottom - textHeight();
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

		if (booting) {
			// the boot sequence can't be skipped - swallow the click and do nothing
			return true;
		}

		// the open dropdown is on top of everything else
		for (Click c : overlay) {
			if (mx >= c.x1() && mx <= c.x2() && my >= c.y1() && my <= c.y2()) {
				c.action().run();
				return true;
			}
		}

		// the search bar
		if (mx >= searchRect[0] && mx <= searchRect[2] && my >= searchRect[1] && my <= searchRect[3]) {
			searchActive = true;
			return true;
		}
		searchActive = false;

		for (Click c : clicks) {
			if (mx >= c.x1() && mx <= c.x2() && my >= c.y1() && my <= c.y2()) {
				c.action().run();
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (searchActive) {
			Object s = Refl.call(event, "codepointAsString");
			if (s instanceof String str && !str.isEmpty() && searchText.length() < 24) {
				searchText += str;
			}
			return true;
		}
		return super.charTyped(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		Object k = Refl.call(event, "key");
		int key = k instanceof Integer i ? i : -1;

		if (booting) {
			// the boot sequence can't be skipped, not even with Escape
			return true;
		}

		if (searchActive) {
			if (key == GLFW.GLFW_KEY_ESCAPE) {
				searchActive = false;
				return true;
			}
			if (key == GLFW.GLFW_KEY_BACKSPACE) {
				if (!searchText.isEmpty()) searchText = searchText.substring(0, searchText.length() - 1);
				return true;
			}
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				String q = searchText.toLowerCase(Locale.ROOT);
				for (Tracker.PlayerRow r : Tracker.onlineRows(Minecraft.getInstance())) {
					if (q.isEmpty() || r.name().toLowerCase(Locale.ROOT).contains(q)) {
						selectPlayer(r.name());
						break;
					}
				}
				return true;
			}
			return true; // while typing, keep the other keys from doing anything
		}
		return super.keyPressed(event);
	}
}
