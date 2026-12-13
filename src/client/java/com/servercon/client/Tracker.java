package com.servercon.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

/** Collects everything the console shows. All of it is client side. */
final class Tracker {
	private Tracker() {
	}

	// ---- per server session
	private static Object lastLevel;
	static long joinedAtMs;
	static String seed;            // null = not known (yet)
	static boolean seedPending;
	static boolean seedFailed;
	static List<String> plugins;   // null = not loaded
	static boolean pluginsPending;
	static boolean pluginsFailed;

	// ---- TPS: game time against real time over the last 30 seconds
	private static final ArrayDeque<long[]> samples = new ArrayDeque<>();

	// ---- capturing the reply to a command we sent
	private static Capture capture;

	private static final class Capture {
		final List<String> lines = new ArrayList<>();
		final Consumer<List<String>> done;
		final boolean stopOnFirst;
		long until;

		Capture(Consumer<List<String>> done, boolean stopOnFirst) {
			this.done = done;
			this.stopOnFirst = stopOnFirst;
			this.until = System.currentTimeMillis() + 2500;
		}
	}

	static void tick(Minecraft mc) {
		if (mc.level == null) {
			lastLevel = null;
			return;
		}
		if (mc.level != lastLevel) {
			lastLevel = mc.level;
			joinedAtMs = System.currentTimeMillis();
			seed = null;
			seedPending = false;
			seedFailed = false;
			plugins = null;
			pluginsPending = false;
			pluginsFailed = false;
			samples.clear();
			capture = null;
		}

		Object gt = Refl.call(mc.level, "getGameTime");
		if (gt instanceof Long g) {
			long now = System.nanoTime();
			samples.addLast(new long[] {now, g});
			while (samples.size() > 1 && now - samples.peekFirst()[0] > 30_000_000_000L) {
				samples.pollFirst();
			}
		}

		Capture c = capture;
		if (c != null && System.currentTimeMillis() > c.until) {
			capture = null;
			c.done.accept(c.lines);
		}
	}

	/** Called for every system message the client receives. Returns false to hide it from chat. */
	static boolean onGameMessage(String text) {
		Capture c = capture;
		if (c == null) return true;
		if (System.currentTimeMillis() > c.until) return true;
		if (c.stopOnFirst) {
			// seed: only take the line that actually looks like the seed reply
			if (!text.toLowerCase().contains("seed")) return true;
			capture = null;
			c.lines.add(text);
			c.done.accept(c.lines);
			return false;
		}
		for (String line : text.split("\n")) {
			if (!line.isBlank()) c.lines.add(line);
		}
		c.until = System.currentTimeMillis() + 500;
		return false;
	}

	private static boolean send(Minecraft mc, String command) {
		ClientPacketListener connection = mc.getConnection();
		if (connection == null) return false;
		connection.sendCommand(command);
		return true;
	}

	static void requestSeed(Minecraft mc) {
		if (seedPending || capture != null) return;
		seedPending = true;
		seedFailed = false;
		capture = new Capture(lines -> {
			seedPending = false;
			String found = null;
			Pattern p = Pattern.compile("(-?\\d{1,20})");
			for (String l : lines) {
				Matcher m = p.matcher(l);
				if (m.find()) found = m.group(1);
			}
			if (found == null) seedFailed = true;
			else seed = found;
		}, true);
		if (!send(mc, "seed")) {
			capture = null;
			seedPending = false;
		}
	}

	static void requestPlugins(Minecraft mc) {
		if (pluginsPending || capture != null) return;
		pluginsPending = true;
		pluginsFailed = false;
		capture = new Capture(lines -> {
			pluginsPending = false;
			if (lines.isEmpty()) {
				pluginsFailed = true;
				plugins = new ArrayList<>();
			} else {
				plugins = new ArrayList<>(lines);
			}
		}, false);
		if (!send(mc, "plugins")) {
			capture = null;
			pluginsPending = false;
		}
	}

	// ---- values for the screen

	static Double tps() {
		if (samples.size() < 2) return null;
		long[] a = samples.peekFirst();
		long[] b = samples.peekLast();
		double seconds = (b[0] - a[0]) / 1_000_000_000.0;
		if (seconds < 5) return null;
		double v = (b[1] - a[1]) / seconds;
		return Math.max(0.0, Math.min(20.0, v));
	}

	static String serverIp(Minecraft mc) {
		Object sd = Refl.call(mc, "getCurrentServer");
		Object ip = Refl.field(sd, "ip");
		return ip instanceof String s ? s : null;
	}

	static String brand(Minecraft mc) {
		Object b = Refl.call(mc.getConnection(), "serverBrand");
		return b instanceof String s ? s : null;
	}

	static String versionText(Minecraft mc) {
		Object sd = Refl.call(mc, "getCurrentServer");
		return Refl.text(Refl.field(sd, "version"));
	}

	static Integer playersOnline(Minecraft mc) {
		Object list = Refl.call(mc.getConnection(), "getOnlinePlayers");
		if (list == null) list = Refl.call(mc.getConnection(), "getListedOnlinePlayers");
		return list instanceof Collection<?> c ? c.size() : null;
	}

	static Integer playersMax(Minecraft mc) {
		Object sd = Refl.call(mc, "getCurrentServer");
		Object players = Refl.field(sd, "players");
		Object max = Refl.call(players, "max");
		return max instanceof Integer i ? i : null;
	}

	static Long gameTime(Minecraft mc) {
		Object gt = Refl.call(mc.level, "getGameTime");
		return gt instanceof Long l ? l : null;
	}

	/** {size, centerX, centerZ, targetSize} or null. */
	static double[] border(Minecraft mc) {
		Object wb = Refl.call(mc.level, "getWorldBorder");
		if (wb == null) return null;
		Object size = Refl.call(wb, "getSize");
		Object cx = Refl.call(wb, "getCenterX");
		Object cz = Refl.call(wb, "getCenterZ");
		Object target = Refl.call(wb, "getLerpTarget");
		if (!(size instanceof Double s)) return null;
		double x = cx instanceof Double d ? d : 0;
		double z = cz instanceof Double d ? d : 0;
		double t = target instanceof Double d ? d : s;
		return new double[] {s, x, z, t};
	}
}
