package com.servercon.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.tree.CommandNode;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

/** Collects everything the console shows. All of it is client side. */
final class Tracker {
	private Tracker() {
	}

	// ---- per server session
	private static Object lastLevel;
	static long joinedAtMs;
	static boolean bootShown;       // the boot screen plays once per server

	static String seed;             // null = not known (yet)
	static boolean seedPending;
	static boolean seedFailed;

	static List<String> ops;        // null = not known
	static boolean opsPending;
	static boolean opsFailed;
	private static long opsDeadline;

	static boolean pluginsRequested;
	static List<String> cmdPlugins; // names from the /plugins reply
	static List<String> verPlugins; // names from tab-completing /version
	static boolean cmdDone;
	static boolean verDone;
	private static long verDeadline;

	// ---- TPS: game time against real time over the last 30 seconds
	private static final ArrayDeque<long[]> samples = new ArrayDeque<>();

	// ---- capturing the reply to a command we sent (one at a time, the rest wait in line)
	private static Capture capture;
	private static final ArrayDeque<Runnable> queue = new ArrayDeque<>();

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

	private static void resetSession(Minecraft mc) {
		joinedAtMs = System.currentTimeMillis();
		bootShown = false;
		seed = null;
		seedPending = false;
		seedFailed = false;
		ops = null;
		opsPending = false;
		opsFailed = false;
		pluginsRequested = false;
		cmdPlugins = null;
		verPlugins = null;
		cmdDone = false;
		verDone = false;
		samples.clear();
		capture = null;
		queue.clear();
	}

	static void tick(Minecraft mc) {
		if (mc.level == null) {
			lastLevel = null;
			return;
		}
		if (mc.level != lastLevel) {
			lastLevel = mc.level;
			resetSession(mc);
		}

		Object gt = Refl.call(mc.level, "getGameTime");
		if (gt instanceof Long g) {
			long now = System.nanoTime();
			samples.addLast(new long[] {now, g});
			while (samples.size() > 1 && now - samples.peekFirst()[0] > 30_000_000_000L) {
				samples.pollFirst();
			}
		}

		long nowMs = System.currentTimeMillis();
		Capture c = capture;
		if (c != null && nowMs > c.until) {
			finish(c);
		}
		if (opsPending && nowMs > opsDeadline) {
			opsPending = false;
			opsFailed = true;
		}
		if (!verDone && pluginsRequested && nowMs > verDeadline) {
			verDone = true;
		}
	}

	private static void finish(Capture c) {
		if (capture == c) capture = null;
		c.done.accept(c.lines);
		Runnable next = queue.poll();
		if (next != null) next.run();
	}

	/** Called for every system message the client receives. Returns false to hide it from chat. */
	static boolean onGameMessage(String text) {
		Capture c = capture;
		if (c == null) return true;
		if (System.currentTimeMillis() > c.until) return true;
		if (c.stopOnFirst) {
			// seed: only take the line that actually looks like the seed reply
			if (!text.toLowerCase(Locale.ROOT).contains("seed")) return true;
			c.lines.add(text);
			finish(c);
			return false;
		}
		for (String line : text.split("\n")) {
			if (!line.isBlank()) c.lines.add(line);
		}
		c.until = System.currentTimeMillis() + 500;
		return false;
	}

	/** Sends a command and collects the reply. If another command is being answered, this waits its turn. */
	private static void sendAndCapture(Minecraft mc, String command, boolean stopOnFirst, Consumer<List<String>> done) {
		Runnable start = () -> {
			ClientPacketListener connection = mc.getConnection();
			if (connection == null) {
				done.accept(new ArrayList<>());
				Runnable next = queue.poll();
				if (next != null) next.run();
				return;
			}
			capture = new Capture(done, stopOnFirst);
			connection.sendCommand(command);
		};
		if (capture == null) start.run();
		else queue.add(start);
	}

	// ------------------------------------------------------------------ seed

	static void requestSeed(Minecraft mc) {
		if (seedPending) return;
		seedFailed = false;

		// singleplayer: the game already knows the seed
		Object server = Refl.call(mc, "getSingleplayerServer");
		if (server != null) {
			Object level = Refl.call(server, "overworld");
			Object s = Refl.call(level, "getSeed");
			if (s instanceof Long l) {
				seed = String.valueOf(l);
				return;
			}
		}

		seedPending = true;
		sendAndCapture(mc, "seed", true, lines -> {
			seedPending = false;
			String found = null;
			Pattern p = Pattern.compile("(-?\\d{1,20})");
			for (String l : lines) {
				Matcher m = p.matcher(l);
				if (m.find()) found = m.group(1);
			}
			if (found == null) seedFailed = true;
			else seed = found;
		});
	}

	// ------------------------------------------------------------------ command tree helpers

	private static Object dispatcherOf(Minecraft mc) {
		Object conn = mc.getConnection();
		Object d = Refl.call(conn, "getCommands");
		if (d == null) d = Refl.field(conn, "commands");
		return d;
	}

	/** Asks the server what it would tab-complete after the given text, e.g. "deop ". Completes with null if nothing came back. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static CompletableFuture<List<String>> suggest(Minecraft mc, String input) {
		CompletableFuture<List<String>> out = new CompletableFuture<>();
		try {
			Object dispatcher = dispatcherOf(mc);
			Object source = Refl.call(mc.getConnection(), "getSuggestionsProvider");
			if (!(dispatcher instanceof CommandDispatcher d) || source == null) {
				out.complete(null);
				return out;
			}
			ParseResults parse = d.parse(input, source);
			CompletableFuture<Suggestions> f = d.getCompletionSuggestions(parse);
			f.whenComplete((s, err) -> {
				if (err != null || s == null) {
					out.complete(null);
					return;
				}
				List<String> names = new ArrayList<>();
				for (Suggestion sug : s.getList()) names.add(sug.getText());
				out.complete(names);
			});
		} catch (Throwable t) {
			out.complete(null);
		}
		return out;
	}

	/** Names in front of a ":" in the command list, like "luckperms" from luckperms:lp. These are the plugins that added commands. */
	@SuppressWarnings({"rawtypes"})
	private static List<String> namespaces(Minecraft mc) {
		List<String> out = new ArrayList<>();
		try {
			Object dispatcher = dispatcherOf(mc);
			if (!(dispatcher instanceof CommandDispatcher d)) return out;
			for (Object n : d.getRoot().getChildren()) {
				String name = ((CommandNode) n).getName();
				int i = name.indexOf(':');
				if (i > 0) {
					String ns = name.substring(0, i);
					if (!out.contains(ns)) out.add(ns);
				}
			}
		} catch (Throwable ignored) {
			// leave it empty
		}
		return out;
	}

	// ------------------------------------------------------------------ ops

	static void requestOps(Minecraft mc) {
		if (opsPending) return;
		opsPending = true;
		opsFailed = false;
		opsDeadline = System.currentTimeMillis() + 4000;
		suggest(mc, "deop ").thenAccept(list -> {
			if (!opsPending) return;
			opsPending = false;
			if (list == null || list.isEmpty()) {
				opsFailed = true;
				ops = null;
			} else {
				List<String> sorted = new ArrayList<>(list);
				sorted.sort(String.CASE_INSENSITIVE_ORDER);
				ops = sorted;
			}
		});
	}

	// ------------------------------------------------------------------ plugins

	private static final Set<String> NOT_PLUGINS = Set.of("minecraft", "bukkit", "spigot", "paper", "purpur", "folia", "pufferfish", "leaf");

	static void requestPlugins(Minecraft mc) {
		if (pluginsRequested) return;
		pluginsRequested = true;
		cmdDone = false;
		verDone = false;
		cmdPlugins = null;
		verPlugins = null;
		verDeadline = System.currentTimeMillis() + 4000;

		suggest(mc, "version ").thenAccept(list -> {
			verPlugins = list;
			verDone = true;
		});

		sendAndCapture(mc, "plugins", false, lines -> {
			cmdPlugins = parsePluginLines(lines);
			cmdDone = true;
		});
	}

	static void refreshPlugins(Minecraft mc) {
		pluginsRequested = false;
		requestPlugins(mc);
	}

	static boolean pluginsLoading() {
		return pluginsRequested && !(cmdDone && verDone);
	}

	private static List<String> parsePluginLines(List<String> lines) {
		List<String> names = new ArrayList<>();
		Pattern header = Pattern.compile("^(?:Server )?Plugins?\\s*\\(\\d+\\)\\s*:?\\s*(.*)$", Pattern.CASE_INSENSITIVE);
		for (String raw : lines) {
			String line = raw.trim();
			if (line.startsWith("- ") || line.startsWith("\u2022")) line = line.substring(1).trim();
			if (line.isEmpty()) continue;
			Matcher m = header.matcher(line);
			if (m.matches()) {
				line = m.group(1).trim();
				if (line.isEmpty()) continue;
			} else if (line.endsWith(":")) {
				continue; // a heading such as "Paper Plugins:"
			}
			for (String part : line.split(",\\s*")) {
				String name = part.trim();
				if (!name.isEmpty() && name.length() < 64 && !name.contains(":")) names.add(name);
			}
		}
		return names;
	}

	/** Every plugin we could find, from all three sources, without duplicates. */
	static List<String> allPlugins(Minecraft mc) {
		Map<String, String> found = new TreeMap<>();
		for (String ns : namespaces(mc)) found.putIfAbsent(ns.toLowerCase(Locale.ROOT), ns);
		if (verPlugins != null) for (String n : verPlugins) found.put(n.toLowerCase(Locale.ROOT), n);
		if (cmdPlugins != null) for (String n : cmdPlugins) found.put(n.toLowerCase(Locale.ROOT), n);
		for (String bad : NOT_PLUGINS) found.remove(bad);
		return new ArrayList<>(found.values());
	}

	static int namespaceCount(Minecraft mc) {
		return namespaces(mc).size();
	}

	// ------------------------------------------------------------------ values for the screen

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

	private static Collection<?> onlineInfos(Minecraft mc) {
		Object list = Refl.call(mc.getConnection(), "getOnlinePlayers");
		if (list == null) list = Refl.call(mc.getConnection(), "getListedOnlinePlayers");
		return list instanceof Collection<?> c ? c : null;
	}

	static Integer playersOnline(Minecraft mc) {
		Collection<?> c = onlineInfos(mc);
		return c == null ? null : c.size();
	}

	static List<String> onlineNames(Minecraft mc) {
		List<String> names = new ArrayList<>();
		Collection<?> c = onlineInfos(mc);
		if (c == null) return names;
		for (Object info : c) {
			Object profile = Refl.call(info, "getProfile");
			if (profile == null) profile = Refl.call(info, "profile");
			Object name = Refl.call(profile, "name");
			if (name == null) name = Refl.call(profile, "getName");
			if (name instanceof String s) names.add(s);
		}
		names.sort(String.CASE_INSENSITIVE_ORDER);
		return names;
	}

	// ------------------------------------------------------------------ players

	record PlayerRow(String name, Integer ping) {
	}

	/** Everything the inspector shows. Position fields are null when the player is too far away to be loaded. */
	record PlayerView(String name, String uuid, Integer ping, String gamemode, double[] pos, Double distance, String direction) {
	}

	private static Object profileOf(Object info) {
		Object profile = Refl.call(info, "getProfile");
		if (profile == null) profile = Refl.call(info, "profile");
		return profile;
	}

	private static String nameOf(Object info) {
		Object profile = profileOf(info);
		Object name = Refl.call(profile, "name");
		if (name == null) name = Refl.call(profile, "getName");
		return name instanceof String s ? s : null;
	}

	private static String idOf(Object info) {
		Object profile = profileOf(info);
		Object id = Refl.call(profile, "id");
		if (id == null) id = Refl.call(profile, "getId");
		return id == null ? null : String.valueOf(id);
	}

	static List<PlayerRow> onlineRows(Minecraft mc) {
		List<PlayerRow> rows = new ArrayList<>();
		Collection<?> c = onlineInfos(mc);
		if (c == null) return rows;
		for (Object info : c) {
			String name = nameOf(info);
			if (name == null) continue;
			Object ping = Refl.call(info, "getLatency");
			rows.add(new PlayerRow(name, ping instanceof Integer i ? i : null));
		}
		rows.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name(), b.name()));
		return rows;
	}

	private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

	/** Looks one player up. Returns null if they are not online (any more). */
	static PlayerView inspect(Minecraft mc, String name) {
		Collection<?> infos = onlineInfos(mc);
		if (infos == null || name == null) return null;
		Object found = null;
		for (Object info : infos) {
			String n = nameOf(info);
			if (n != null && n.equalsIgnoreCase(name)) {
				found = info;
				break;
			}
		}
		if (found == null) return null;

		String realName = nameOf(found);
		String uuid = idOf(found);
		Object ping = Refl.call(found, "getLatency");
		Object gm = Refl.call(found, "getGameMode");
		String gamemode = gm == null ? null : gm instanceof Enum<?> e ? e.name().toLowerCase(Locale.ROOT) : String.valueOf(gm).toLowerCase(Locale.ROOT);

		double[] pos = null;
		Double distance = null;
		String direction = null;

		Object players = Refl.call(mc.level, "players");
		if (players instanceof List<?> list && uuid != null) {
			for (Object p : list) {
				Object id = Refl.call(p, "getUUID");
				if (id == null || !uuid.equalsIgnoreCase(String.valueOf(id))) continue;
				Object x = Refl.call(p, "getX");
				Object y = Refl.call(p, "getY");
				Object z = Refl.call(p, "getZ");
				if (x instanceof Double dx && y instanceof Double dy && z instanceof Double dz) {
					pos = new double[] {dx, dy, dz};
				}
				break;
			}
		}

		if (pos != null && mc.player != null) {
			Object mx = Refl.call(mc.player, "getX");
			Object my = Refl.call(mc.player, "getY");
			Object mz = Refl.call(mc.player, "getZ");
			Object yawObj = Refl.call(mc.player, "getYRot");
			if (mx instanceof Double ax && my instanceof Double ay && mz instanceof Double az) {
				double dx = pos[0] - ax;
				double dy = pos[1] - ay;
				double dz = pos[2] - az;
				distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
				if (Math.abs(dx) + Math.abs(dz) < 0.5) {
					direction = "right here";
				} else {
					double bearing = Math.toDegrees(Math.atan2(dx, -dz));      // 0 = north, 90 = east
					bearing = (bearing % 360 + 360) % 360;
					String compass = COMPASS[(int) Math.round(bearing / 45.0) % 8];
					direction = compass;
					if (yawObj instanceof Float yaw) {
						double facing = ((yaw + 180.0) % 360 + 360) % 360;   // yaw 0 = south
						double rel = ((bearing - facing + 540) % 360) - 180;  // -180..180, positive = to your right
						double abs = Math.abs(rel);
						String where;
						if (abs < 20) where = "straight ahead";
						else if (abs > 160) where = "behind you";
						else where = Math.round(abs) + " degrees to your " + (rel > 0 ? "right" : "left");
						direction = compass + "  (" + where + ")";
					}
				}
			}
		}

		return new PlayerView(realName, uuid, ping instanceof Integer i ? i : null, gamemode, pos, distance, direction);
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
