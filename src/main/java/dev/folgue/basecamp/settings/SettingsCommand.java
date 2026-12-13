package dev.folgue.basecamp.settings;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Ui;
import dev.folgue.basecamp.board.Sidebar;
import dev.folgue.basecamp.session.When;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/** /settings: everything that only affects you, on one clickable panel. */
public final class SettingsCommand {
	private static final int[] REMINDER_CHOICES = {0, 10, 20, 30, 60};

	private record Toggle(String id, String label, String hover, Function<Data.Prefs, Boolean> get, BiConsumer<Data.Prefs, Boolean> set) {
	}

	private static final Toggle[] JOIN = {
		new Toggle("mail", "Mail", "Unread mail when you join", p -> p.joinMail, (p, v) -> p.joinMail = v),
		new Toggle("todos", "To-dos", "Open tasks when you join", p -> p.joinTodos, (p, v) -> p.joinTodos = v),
		new Toggle("stats", "Stats", "How many boards you lead", p -> p.joinStats, (p, v) -> p.joinStats = v),
		new Toggle("session", "Next session", "The next planned session (/when)", p -> p.joinSession, (p, v) -> p.joinSession = v),
		new Toggle("recap", "Last session", "A summary of the last session", p -> p.joinRecap, (p, v) -> p.joinRecap = v),
	};

	private static final Toggle[] NOTIFY = {
		new Toggle("todo", "To-do updates", "Chat messages when someone adds, finishes or claims a task", p -> p.notifyTodo, (p, v) -> p.notifyTodo = v),
		new Toggle("waypoint", "Waypoint updates", "Chat messages when someone adds or removes a waypoint", p -> p.notifyWaypoint, (p, v) -> p.notifyWaypoint = v),
		new Toggle("readreceipts", "Read receipts", "A message when someone reads mail you sent", p -> p.readReceipts, (p, v) -> p.readReceipts = v),
		new Toggle("pinned", "Pinned by others", "A message when another player pins you to their screen", p -> p.notifyPinned, (p, v) -> p.notifyPinned = v),
		new Toggle("firsts", "Firsts", "When someone is the first on the server to do something (/firsts)", p -> p.notifyFirsts, (p, v) -> p.notifyFirsts = v),
		new Toggle("records", "Records", "When someone breaks a server record (/records)", p -> p.notifyRecords, (p, v) -> p.notifyRecords = v),
		new Toggle("deaths", "Death quips", "The extra line under death messages: a quip and how long they lived", p -> p.notifyDeaths, (p, v) -> p.notifyDeaths = v),
		new Toggle("session", "Session updates", "When the next session is planned, changed or starts, and who arrives on session day", p -> p.notifySession, (p, v) -> p.notifySession = v),
		new Toggle("countdown", "Session countdown", "A countdown at the bottom of your sidebar, up to 12 hours before a session", p -> p.sidebarSession, (p, v) -> p.sidebarSession = v),
	};

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		LiteralArgumentBuilder<CommandSourceStack> join = Commands.literal("join");
		for (Toggle t : JOIN) join.then(toggleNode(t));
		LiteralArgumentBuilder<CommandSourceStack> notify = Commands.literal("notify");
		for (Toggle t : NOTIFY) notify.then(toggleNode(t));

		d.register(Commands.literal("settings")
			.executes(c -> panel(c.getSource().getPlayerOrException()))
			.then(join)
			.then(notify)
			.then(Commands.literal("reminders")
				.then(Commands.literal("off").executes(c -> setReminder(c.getSource().getPlayerOrException(), 0)))
				.then(Commands.literal("on").executes(c -> setReminder(c.getSource().getPlayerOrException(), 30)))
				.then(Commands.argument("minutes", IntegerArgumentType.integer(5, 240))
					.suggests((c, b) -> SharedSuggestionProvider.suggest(new String[] {"10", "20", "30", "60"}, b))
					.executes(c -> setReminder(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "minutes")))))
			.then(Commands.literal("timezone")
				.then(Commands.argument("zone", StringArgumentType.greedyString())
					.suggests((c, b) -> SharedSuggestionProvider.suggest(ZoneId.getAvailableZoneIds().stream().sorted().toList(), b))
					.executes(c -> {
						ServerPlayer p = c.getSource().getPlayerOrException();
						return When.setZone(p, StringArgumentType.getString(c, "zone")) == 1 ? panel(p) : 0;
					})))
			.then(Commands.literal("preview").executes(c -> {
				ServerPlayer p = c.getSource().getPlayerOrException();
				Data.Prefs prefs = prefs(p);
				if (!prefs.joinMail && !prefs.joinTodos && !prefs.joinStats && !prefs.joinSession && !prefs.joinRecap) {
					p.sendSystemMessage(Component.literal("⚙ Your join message is turned off completely.").withStyle(ChatFormatting.GRAY));
				} else {
					Welcome.welcome(p, false);
				}
				return 1;
			})));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> toggleNode(Toggle t) {
		return Commands.literal(t.id())
			.executes(c -> change(c.getSource().getPlayerOrException(), t, null))
			.then(Commands.literal("on").executes(c -> change(c.getSource().getPlayerOrException(), t, true)))
			.then(Commands.literal("off").executes(c -> change(c.getSource().getPlayerOrException(), t, false)));
	}

	private static Data.Prefs prefs(ServerPlayer p) {
		return Basecamp.data().prefs(p.getUUID().toString());
	}

	private static int change(ServerPlayer p, Toggle t, Boolean value) {
		Data.Prefs prefs = prefs(p);
		t.set().accept(prefs, value != null ? value : !t.get().apply(prefs));
		Basecamp.data().dirty = true;
		return panel(p);
	}

	private static int setReminder(ServerPlayer p, int minutes) {
		prefs(p).reminderMinutes = minutes;
		Basecamp.data().dirty = true;
		Welcome.resetReminder(p);
		return panel(p);
	}

	// ---- the panel ----

	private static int panel(ServerPlayer p) {
		Data.Prefs prefs = prefs(p);
		p.sendSystemMessage(Ui.header(Ui.Theme.SETTINGS, "⚙", "Your Settings"));
		p.sendSystemMessage(Component.literal("Only you are affected. Click to change.").withStyle(ChatFormatting.DARK_GRAY));

		MutableComponent join = label("Join message");
		for (Toggle t : JOIN) join.append(" ").append(button(t, prefs, "/settings join "));
		join.append(Component.literal("  [Preview]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
			.withClickEvent(new ClickEvent.RunCommand("/settings preview"))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Show your join message now")))));
		p.sendSystemMessage(join);

		MutableComponent rem = label("To-do reminders");
		boolean custom = true;
		for (int m : REMINDER_CHOICES) if (m == prefs.reminderMinutes) custom = false;
		for (int m : REMINDER_CHOICES) {
			boolean selected = m == prefs.reminderMinutes;
			String text = m == 0 ? "Off" : m + "m";
			String cmd = "/settings reminders " + (m == 0 ? "off" : String.valueOf(m));
			rem.append(" ").append(Component.literal(selected ? "[" + text + "]" : text).withStyle(s -> s
				.withColor(selected ? ChatFormatting.GREEN : ChatFormatting.GRAY).withBold(selected)
				.withClickEvent(new ClickEvent.RunCommand(cmd))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(m == 0 ? "No reminders" : "Show open tasks every " + m + " minutes")))));
		}
		if (custom) rem.append(Component.literal(" [" + prefs.reminderMinutes + "m]").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
		rem.append(Component.literal(" …").withStyle(s -> s.withColor(ChatFormatting.DARK_GRAY)
			.withClickEvent(new ClickEvent.SuggestCommand("/settings reminders "))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Type any number of minutes (5-240)")))));
		p.sendSystemMessage(rem);

		MutableComponent notify = label("Notifications");
		for (Toggle t : NOTIFY) notify.append(" ").append(button(t, prefs, "/settings notify "));
		p.sendSystemMessage(notify);

		Data.BoardSettings board = Basecamp.data().boardPrefs(p.getUUID().toString());
		p.sendSystemMessage(label("Sidebar")
			.append(Component.literal(board.visible
				? " " + Sidebar.currentBoard(board).title() + (board.rotate ? ", rotating every " + board.rotateSeconds + "s" : "")
				: " hidden").withStyle(ChatFormatting.WHITE))
			.append(Component.literal("  [Change]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
				.withClickEvent(new ClickEvent.RunCommand("/board"))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Sidebar options are under /board"))))));

		ZoneId zone = When.zone(p);
		p.sendSystemMessage(label("Time zone")
			.append(Component.literal(" " + zone.getId() + " (" + ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("HH:mm")) + " now)").withStyle(ChatFormatting.WHITE))
			.append(Component.literal("  [Change]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
				.withClickEvent(new ClickEvent.SuggestCommand("/settings timezone "))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Session times (/when) are typed and shown in this zone"))))));

		String color = prefs.nameColor;
		ChatFormatting colorFmt = color != null ? ChatFormatting.valueOf(color.toUpperCase()) : ChatFormatting.WHITE;
		p.sendSystemMessage(label("Name color")
			.append(Component.literal(" " + p.getPlainTextName()).withStyle(colorFmt != null ? colorFmt : ChatFormatting.WHITE))
			.append(Component.literal("  [Change]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
				.withClickEvent(new ClickEvent.RunCommand("/color")))));

		Data.Pin pin = prefs.pin;
		MutableComponent pinLine = label("Pinned");
		if (pin == null) {
			pinLine.append(Component.literal(" nothing").withStyle(ChatFormatting.DARK_GRAY))
				.append(Component.literal("  [Pick a waypoint]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
					.withClickEvent(new ClickEvent.RunCommand("/waypoint list"))));
		} else {
			pinLine.append(Component.literal(" " + (pin.player != null ? "☺ " : "") + pin.label).withStyle(ChatFormatting.WHITE))
				.append(Component.literal("  [Unpin]").withStyle(s -> s.withColor(ChatFormatting.RED)
					.withClickEvent(new ClickEvent.RunCommand("/unpin"))));
		}
		p.sendSystemMessage(pinLine);

		p.sendSystemMessage(Ui.footer(Ui.Theme.SETTINGS));
		return 1;
	}

	private static MutableComponent label(String text) {
		return Component.literal(text + ":").withStyle(ChatFormatting.GRAY);
	}

	private static MutableComponent button(Toggle t, Data.Prefs prefs, String base) {
		boolean on = t.get().apply(prefs);
		return Component.literal((on ? "✔ " : "✘ ") + t.label()).withStyle(s -> s
			.withColor(on ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
			.withClickEvent(new ClickEvent.RunCommand(base + t.id() + (on ? " off" : " on")))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(t.hover() + "\n\nClick to turn " + (on ? "off" : "on")))));
	}

	private SettingsCommand() {
	}
}
