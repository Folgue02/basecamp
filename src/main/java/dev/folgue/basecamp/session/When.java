package dev.folgue.basecamp.session;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Ui;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * /when: plan the next play session. Times are typed and shown in each player's own time zone
 * (set in /settings), so "18:00" means the same moment for everyone.
 */
public final class When {
	public static final String DEFAULT_ZONE = "Europe/Madrid";
	/** How long after the start a session is still "now". */
	private static final long SESSION_LENGTH_MS = 60 * 60 * 1000;
	/** Arrivals are announced from this long before the start. */
	private static final long ARRIVAL_WINDOW_MS = 6 * 60 * 60 * 1000;
	/** The sidebar countdown appears this long before the start. */
	private static final long SIDEBAR_WINDOW_MS = 12 * 60 * 60 * 1000;

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("when")
			.executes(c -> panel(c.getSource()))
			.then(Commands.literal("help").executes(c -> help(c.getSource())))
			.then(Commands.literal("going").executes(c -> rsvp(c, true)))
			.then(Commands.literal("cant").executes(c -> rsvp(c, false)))
			.then(Commands.literal("cancel").executes(When::cancel))
			.then(Commands.literal("end").executes(c -> {
				Data.Recap r = Recaps.finish(c.getSource().getServer(), true);
				if (r == null) c.getSource().sendFailure(Component.literal("Nobody is playing, so there's no session to end."));
				return 1;
			}))
			.then(Commands.literal("recap").executes(c -> {
				ServerPlayer p = c.getSource().getPlayerOrException();
				Data.Recap r = Recaps.last();
				if (r == null) p.sendSystemMessage(Component.literal("↺ No session recorded yet. One is saved when everyone logs off.").withStyle(ChatFormatting.GRAY));
				else Recaps.show(p, r);
				return 1;
			}))
			.then(Commands.literal("timezone")
				.then(Commands.argument("zone", StringArgumentType.greedyString())
					.suggests((c, b) -> SharedSuggestionProvider.suggest(ZoneId.getAvailableZoneIds().stream().sorted().toList(), b))
					.executes(c -> setZone(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "zone")))))
			.then(Commands.argument("time", StringArgumentType.greedyString())
				.suggests((c, b) -> SharedSuggestionProvider.suggest(new String[] {"tomorrow 18:00", "sat 18:00", "in 2h", "today 21:30"}, b))
				.executes(c -> plan(c, StringArgumentType.getString(c, "time")))));
	}

	// ---- time zones and formatting ----

	public static ZoneId zone(ServerPlayer p) {
		String id = p == null ? DEFAULT_ZONE : Basecamp.data().prefs(p.getUUID().toString()).timezone;
		try {
			return ZoneId.of(id == null ? DEFAULT_ZONE : id);
		} catch (Exception e) {
			return ZoneId.of(DEFAULT_ZONE);
		}
	}

	private static ZonedDateTime at(long millis, ServerPlayer viewer) {
		return Instant.ofEpochMilli(millis).atZone(zone(viewer));
	}

	/** "Saturday 20 Dec, 18:00", "Today, 18:00" or "Tomorrow, 18:00" */
	public static String formatWhen(long millis, ServerPlayer viewer) {
		ZonedDateTime t = at(millis, viewer);
		LocalDate today = ZonedDateTime.now(t.getZone()).toLocalDate();
		String day;
		if (t.toLocalDate().equals(today)) day = "Today";
		else if (t.toLocalDate().equals(today.plusDays(1))) day = "Tomorrow";
		else if (t.toLocalDate().equals(today.minusDays(1))) day = "Yesterday";
		else day = t.format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.ENGLISH));
		return day + ", " + formatTime(millis, viewer);
	}

	/** "Sat 20 Dec" */
	public static String formatShort(long millis, ServerPlayer viewer) {
		return at(millis, viewer).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH));
	}

	/** "20 Dec 2026" */
	public static String formatDate(long millis, ServerPlayer viewer) {
		return at(millis, viewer).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH));
	}

	public static String formatTime(long millis, ServerPlayer viewer) {
		return at(millis, viewer).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH));
	}

	/** "2 days 4 h", "3 h 20 min", "45 min" */
	public static String duration(long ms) {
		long min = Math.max(0, ms) / 60000;
		long days = min / (60 * 24), hours = min / 60 % 24, mins = min % 60;
		if (days > 0) return days + (days == 1 ? " day" : " days") + (hours > 0 ? " " + hours + " h" : "");
		if (hours > 0) return hours + " h" + (mins > 0 ? " " + mins + " min" : "");
		return Math.max(mins, 1) + " min";
	}

	/** "in 2 days 4 h" or "started 10 min ago" */
	public static String relative(long millis) {
		long diff = millis - System.currentTimeMillis();
		return diff > 0 ? "in " + duration(diff) : "started " + duration(-diff) + " ago";
	}

	// ---- parsing ----

	private record Parsed(long at, String note, String error) {
	}

	private static final Map<String, DayOfWeek> DAYS = Map.ofEntries(
		Map.entry("mon", DayOfWeek.MONDAY), Map.entry("monday", DayOfWeek.MONDAY),
		Map.entry("tue", DayOfWeek.TUESDAY), Map.entry("tues", DayOfWeek.TUESDAY), Map.entry("tuesday", DayOfWeek.TUESDAY),
		Map.entry("wed", DayOfWeek.WEDNESDAY), Map.entry("wednesday", DayOfWeek.WEDNESDAY),
		Map.entry("thu", DayOfWeek.THURSDAY), Map.entry("thur", DayOfWeek.THURSDAY), Map.entry("thurs", DayOfWeek.THURSDAY), Map.entry("thursday", DayOfWeek.THURSDAY),
		Map.entry("fri", DayOfWeek.FRIDAY), Map.entry("friday", DayOfWeek.FRIDAY),
		Map.entry("sat", DayOfWeek.SATURDAY), Map.entry("saturday", DayOfWeek.SATURDAY),
		Map.entry("sun", DayOfWeek.SUNDAY), Map.entry("sunday", DayOfWeek.SUNDAY));

	private static final Pattern TIME = Pattern.compile("(\\d{1,2})(?:[:.h](\\d{2}))?h?(am|pm)?");
	private static final Pattern DATE = Pattern.compile("(\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?");
	private static final Pattern ISO = Pattern.compile("(\\d{4})-(\\d{1,2})-(\\d{1,2})");
	private static final Pattern DURATION = Pattern.compile("(?:(\\d+)d)?(?:(\\d+)h)?(?:(\\d+)m(?:in|ins)?)?");

	static Parsed parse(String input, ZoneId zone) {
		List<String> tokens = new ArrayList<>(Arrays.asList(input.trim().toLowerCase(Locale.ROOT).split("\\s+")));
		ZonedDateTime now = ZonedDateTime.now(zone);
		int i = 0;

		if (tokens.get(0).equals("in")) {
			long minutes = 0;
			i = 1;
			while (i < tokens.size()) {
				String t = tokens.get(i);
				// "3 hours", "30 minutes"
				if (t.matches("\\d+") && i + 1 < tokens.size() && tokens.get(i + 1).matches("h|hr|hrs|hours?|m|min|mins|minutes?|d|days?")) {
					long n = Long.parseLong(t);
					String unit = tokens.get(i + 1);
					minutes += unit.startsWith("d") ? n * 24 * 60 : unit.startsWith("h") ? n * 60 : n;
					i += 2;
					continue;
				}
				Matcher m = DURATION.matcher(t);
				if (!t.isEmpty() && m.matches() && (m.group(1) != null || m.group(2) != null || m.group(3) != null)) {
					if (m.group(1) != null) minutes += Long.parseLong(m.group(1)) * 24 * 60;
					if (m.group(2) != null) minutes += Long.parseLong(m.group(2)) * 60;
					if (m.group(3) != null) minutes += Long.parseLong(m.group(3));
					i++;
					continue;
				}
				break;
			}
			if (minutes <= 0) return new Parsed(0, null, "Say how long, like \"in 2h\" or \"in 1h30m\".");
			return check(now.plusMinutes(minutes).withSecond(0).withNano(0), now, tokens, i);
		}

		LocalDate date = null;
		LocalTime time = null;
		boolean weekday = false;
		// The day and the time can come in either order: "sat 18:00" or "18:00 sat"
		for (int round = 0; round < 2 && i < tokens.size(); round++) {
			String t = tokens.get(i);
			if (date == null) {
				LocalDate d = parseDay(t, now);
				if (d != null) {
					date = d;
					weekday = DAYS.containsKey(t);
					i++;
					continue;
				}
			}
			if (time == null) {
				String next = i + 1 < tokens.size() ? tokens.get(i + 1) : "";
				if (next.equals("am") || next.equals("pm")) {
					t = t + next;
					i++;
				}
				// After a day, a bare hour is fine: "sat 18"
				LocalTime lt = parseTime(t, date != null);
				if (lt != null) {
					time = lt;
					i++;
					continue;
				}
			}
			break;
		}
		if (time == null) {
			if (i < tokens.size() && (DATE.matcher(tokens.get(i)).matches() || ISO.matcher(tokens.get(i)).matches())) {
				return new Parsed(0, null, "That date doesn't exist.");
			}
			return new Parsed(0, null, "Add a time, like \"sat 18:00\", \"tomorrow 21:00\" or \"in 2h\".");
		}
		if (date == null) {
			date = now.toLocalDate();
			if (!date.atTime(time).atZone(zone).isAfter(now)) date = date.plusDays(1);
		} else if (weekday && !date.atTime(time).atZone(zone).isAfter(now)) {
			// "sat 18:00" on Saturday at 19:00 means next Saturday
			date = date.plusWeeks(1);
		}
		return check(date.atTime(time).atZone(zone), now, tokens, i);
	}

	private static Parsed check(ZonedDateTime when, ZonedDateTime now, List<String> tokens, int noteFrom) {
		if (!when.isAfter(now)) return new Parsed(0, null, "That time has already passed.");
		if (when.isAfter(now.plusDays(60))) return new Parsed(0, null, "That's more than 60 days away.");
		String note = String.join(" ", tokens.subList(noteFrom, tokens.size())).replace("\"", "").trim();
		if (note.length() > 60) note = note.substring(0, 60);
		return new Parsed(when.toInstant().toEpochMilli(), note.isEmpty() ? null : note, null);
	}

	private static LocalDate parseDay(String t, ZonedDateTime now) {
		LocalDate today = now.toLocalDate();
		switch (t) {
			case "today", "tonight" -> {
				return today;
			}
			case "tomorrow", "tmrw", "tmr" -> {
				return today.plusDays(1);
			}
			default -> {
			}
		}
		DayOfWeek dow = DAYS.get(t);
		if (dow != null) {
			int ahead = (dow.getValue() - today.getDayOfWeek().getValue() + 7) % 7;
			return today.plusDays(ahead);
		}
		try {
			Matcher m = DATE.matcher(t);
			if (m.matches()) {
				int year = m.group(3) == null ? today.getYear() : Integer.parseInt(m.group(3));
				if (year < 100) year += 2000;
				LocalDate d = LocalDate.of(year, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
				if (m.group(3) == null && d.isBefore(today)) d = d.plusYears(1);
				return d;
			}
			m = ISO.matcher(t);
			if (m.matches()) return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
		} catch (Exception ignored) {
			// 31/02 and the like
		}
		return null;
	}

	private static LocalTime parseTime(String t, boolean bareHourOk) {
		Matcher m = TIME.matcher(t);
		if (!m.matches()) return null;
		// A bare number is only a time with "h", ":" or am/pm ("18h", "6pm"), so notes like "2 hours" aren't times
		if (!bareHourOk && m.group(2) == null && m.group(3) == null && !t.endsWith("h")) return null;
		int h = Integer.parseInt(m.group(1));
		int min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
		if (m.group(3) != null) {
			if (h < 1 || h > 12) return null;
			if (m.group(3).equals("pm") && h != 12) h += 12;
			if (m.group(3).equals("am") && h == 12) h = 0;
		}
		if (h > 23 || min > 59) return null;
		return LocalTime.of(h, min);
	}

	// ---- commands ----

	private static Data data() {
		return Basecamp.data();
	}

	/** Sends a message built for each player (so times are in their zone), to those whose settings allow it. */
	private static void tell(MinecraftServer server, Predicate<Data.Prefs> wants, ServerPlayer except, Function<ServerPlayer, Component> message) {
		server.sendSystemMessage(message.apply(null));
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (p != except && wants.test(data().prefs(p.getUUID().toString()))) p.sendSystemMessage(message.apply(p));
		}
	}

	private static MutableComponent rsvpButtons() {
		return Component.literal("[I'm in]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
				.withClickEvent(new ClickEvent.RunCommand("/when going")))
			.append(Component.literal(" "))
			.append(Component.literal("[Can't]").withStyle(s -> s.withColor(ChatFormatting.RED)
				.withClickEvent(new ClickEvent.RunCommand("/when cant"))));
	}

	private static int plan(CommandContext<CommandSourceStack> c, String text) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		Parsed parsed = parse(text, zone(p));
		if (parsed.error() != null) {
			c.getSource().sendFailure(Component.literal(parsed.error() + " See /when help"));
			return 0;
		}
		boolean changed = data().session != null;
		Data.Session s = new Data.Session();
		s.at = parsed.at();
		s.note = parsed.note();
		s.createdBy = p.getPlainTextName();
		s.rsvp.put(p.getUUID().toString(), true);
		data().session = s;
		data().dirty = true;

		String name = p.getPlainTextName();
		tell(c.getSource().getServer(), prefs -> prefs.notifySession, p, viewer -> Component.literal("📅 ").withStyle(ChatFormatting.YELLOW)
			.append(Component.literal(name + (changed ? " moved the next session to " : " planned the next session: ")).withStyle(ChatFormatting.GRAY))
			.append(Component.literal(formatWhen(s.at, viewer)).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
			.append(Component.literal(" (" + relative(s.at) + ")").withStyle(ChatFormatting.GRAY))
			.append(Component.literal(s.note != null ? " · " + s.note : "").withStyle(ChatFormatting.YELLOW))
			.append(Component.literal("  "))
			.append(rsvpButtons()));
		return panel(c.getSource());
	}

	private static int rsvp(CommandContext<CommandSourceStack> c, boolean going) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		Data.Session s = data().session;
		if (s == null) {
			c.getSource().sendFailure(Component.literal("No session is planned. Plan one with /when <time>"));
			return 0;
		}
		Boolean before = s.rsvp.put(p.getUUID().toString(), going);
		data().dirty = true;
		if (before == null || before != going) {
			String name = p.getPlainTextName();
			tell(c.getSource().getServer(), prefs -> prefs.notifySession, p, viewer -> Component.literal("📅 " + name
				+ (going ? " is in for " : " can't make ") + formatWhen(s.at, viewer)).withStyle(going ? ChatFormatting.GREEN : ChatFormatting.GRAY));
		}
		return panel(c.getSource());
	}

	private static int cancel(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		Data.Session s = data().session;
		if (s == null) {
			c.getSource().sendFailure(Component.literal("No session is planned."));
			return 0;
		}
		data().session = null;
		data().dirty = true;
		String name = p.getPlainTextName();
		tell(c.getSource().getServer(), prefs -> prefs.notifySession, null, viewer -> Component.literal("📅 " + name + " cancelled the session of "
			+ formatWhen(s.at, viewer) + ".").withStyle(ChatFormatting.GRAY));
		return 1;
	}

	public static int setZone(ServerPlayer p, String id) {
		ZoneId zone;
		try {
			zone = ZoneId.of(id.trim());
		} catch (Exception e) {
			p.sendSystemMessage(Component.literal("Unknown time zone \"" + id + "\". Use a name like Europe/Madrid or America/New_York.").withStyle(ChatFormatting.RED));
			return 0;
		}
		data().prefs(p.getUUID().toString()).timezone = zone.getId();
		data().dirty = true;
		p.sendSystemMessage(Component.literal("📅 Time zone set to " + zone.getId() + ". It's "
			+ ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)) + " there now.").withStyle(ChatFormatting.GRAY));
		return 1;
	}

	private static int panel(CommandSourceStack src) {
		ServerPlayer p = src.getPlayer();
		Data.Session s = data().session;
		src.sendSystemMessage(Ui.header(Ui.Theme.SESSION, "📅", "Next Session"));
		if (s == null) {
			src.sendSystemMessage(Component.literal("Nothing planned yet. ").withStyle(ChatFormatting.GRAY)
				.append(Component.literal("[Plan one]").withStyle(st -> st.withColor(ChatFormatting.GREEN)
					.withClickEvent(new ClickEvent.SuggestCommand("/when "))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("For example: /when sat 18:00 nether fortress"))))));
		} else {
			src.sendSystemMessage(Component.literal(formatWhen(s.at, p)).withStyle(st -> st.withColor(ChatFormatting.WHITE).withBold(true)
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("In your time zone, " + zone(p).getId() + ". Change it in /settings"))))
				.append(Component.literal("  (" + relative(s.at) + ")").withStyle(ChatFormatting.GRAY)));
			src.sendSystemMessage(Component.literal(s.note != null ? "\"" + s.note + "\" · " : "").withStyle(ChatFormatting.YELLOW)
				.append(Component.literal("planned by " + s.createdBy).withStyle(ChatFormatting.DARK_GRAY)));

			MutableComponent who = Component.empty();
			long monthAgo = System.currentTimeMillis() - 30L * 24 * 3600 * 1000;
			for (Map.Entry<String, Data.PlayerInfo> e : data().players.entrySet()) {
				Data.PlayerInfo info = e.getValue();
				if (info.name == null || info.name.isEmpty()) continue;
				Boolean answer = s.rsvp.get(e.getKey());
				if (answer == null && info.lastSeen < monthAgo) continue;
				who.append(Component.literal(answer == null ? "? " : answer ? "✔ " : "✘ ")
					.withStyle(answer == null ? ChatFormatting.GRAY : answer ? ChatFormatting.GREEN : ChatFormatting.RED))
					.append(Component.literal(info.name + "   ").withStyle(ChatFormatting.WHITE));
			}
			src.sendSystemMessage(who.append(rsvpButtons()));
			src.sendSystemMessage(Component.literal("[Change time]").withStyle(st -> st.withColor(ChatFormatting.GOLD)
					.withClickEvent(new ClickEvent.SuggestCommand("/when ")))
				.append(Component.literal("  [Cancel]").withStyle(st -> st.withColor(ChatFormatting.DARK_RED)
					.withClickEvent(new ClickEvent.RunCommand("/when cancel")))));
		}
		Data.Recap last = Recaps.last();
		if (last != null && p != null) src.sendSystemMessage(Recaps.joinLine(p, last));
		src.sendSystemMessage(Ui.footer(Ui.Theme.SESSION));
		return 1;
	}

	private static int help(CommandSourceStack src) {
		src.sendSystemMessage(Ui.header(Ui.Theme.SESSION, "📅", "/when"));
		String[][] lines = {
			{"/when sat 18:00 <note>", "Plan the next session (also: tomorrow 21:00, in 2h, 20/12 18:00)"},
			{"/when", "See the plan and who's coming"},
			{"/when going  /when cant", "Say if you can make it"},
			{"/when cancel", "Cancel the plan"},
			{"/when recap", "What happened last session"},
			{"/when end", "End the current session now and show its recap"},
			{"/when timezone <zone>", "Your time zone, e.g. Europe/Madrid"},
		};
		for (String[] l : lines) {
			src.sendSystemMessage(Component.literal(l[0]).withStyle(st -> st.withColor(ChatFormatting.YELLOW)
					.withClickEvent(new ClickEvent.SuggestCommand(l[0].split("  ")[0].replace(" <note>", "").replace(" <zone>", " "))))
				.append(Component.literal("  " + l[1]).withStyle(ChatFormatting.GRAY)));
		}
		src.sendSystemMessage(Ui.footer(Ui.Theme.SESSION));
		return 1;
	}

	// ---- hooks ----

	/** Called once a second. */
	public static void tick(MinecraftServer server) {
		Data.Session s = data().session;
		if (s == null) return;
		long now = System.currentTimeMillis();
		if (now >= s.at && !s.startAnnounced) {
			s.startAnnounced = true;
			data().dirty = true;
			tell(server, prefs -> prefs.notifySession, null, viewer -> Component.literal("📅 ").withStyle(ChatFormatting.YELLOW)
				.append(Component.literal("Session time!").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
				.append(Component.literal(s.note != null ? " " + s.note : "").withStyle(ChatFormatting.WHITE)));
		}
		if (now >= s.at + SESSION_LENGTH_MS) {
			data().session = null;
			data().dirty = true;
		}
	}

	/** Tells the others someone arrived, on session day. */
	public static void onJoin(ServerPlayer p) {
		Data.Session s = data().session;
		if (s == null) return;
		long now = System.currentTimeMillis();
		if (now < s.at - ARRIVAL_WINDOW_MS || now > s.at + SESSION_LENGTH_MS) return;
		String name = p.getPlainTextName();
		tell(p.level().getServer(), prefs -> prefs.notifySession, p, viewer -> Component.literal("📅 " + name + " is here · session " + relative(s.at))
			.withStyle(ChatFormatting.YELLOW));
	}

	/** Lines for the join box. */
	public static List<Component> welcomeLines(ServerPlayer p, Data.Prefs prefs) {
		List<Component> out = new ArrayList<>();
		Data.Session s = data().session;
		if (prefs.joinSession && s != null) {
			MutableComponent line = Component.literal("📅 ").withStyle(ChatFormatting.YELLOW)
				.append(Component.literal("Next session ").withStyle(ChatFormatting.WHITE))
				.append(Component.literal(formatWhen(s.at, p) + " (" + relative(s.at) + ")").withStyle(ChatFormatting.GRAY))
				.append(Component.literal(s.note != null ? " · " + s.note : "").withStyle(ChatFormatting.YELLOW));
			if (!s.rsvp.containsKey(p.getUUID().toString())) line.append(Component.literal("  ")).append(rsvpButtons());
			else line.append(Component.literal("  [Details]").withStyle(st -> st.withColor(ChatFormatting.YELLOW)
				.withClickEvent(new ClickEvent.RunCommand("/when"))));
			out.add(line);
		}
		Data.Recap last = Recaps.last();
		if (prefs.joinRecap && last != null) out.add(Recaps.joinLine(p, last));
		return out;
	}

	/** The countdown line at the bottom of the sidebar, or null. */
	public static String sidebarLine(ServerPlayer p) {
		Data.Session s = data().session;
		if (s == null || !data().prefs(p.getUUID().toString()).sidebarSession) return null;
		long diff = s.at - System.currentTimeMillis();
		if (diff > SIDEBAR_WINDOW_MS) return null;
		if (diff <= 0) return "📅 Session now!";
		return "📅 Session in " + duration(diff);
	}

	private When() {
	}
}
