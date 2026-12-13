package dev.folgue.basecamp.settings;

import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Ui;
import dev.folgue.basecamp.board.Boards;
import dev.folgue.basecamp.session.When;
import dev.folgue.basecamp.todo.TodoCommand;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** The "Welcome back" box shown on join, and the timed to-do reminders. Both follow each player's /settings. */
public final class Welcome {
	/** Seconds until the welcome box is shown (a short delay so it lands after the normal join messages). */
	private static final Map<UUID, Integer> pendingWelcome = new HashMap<>();
	/** Seconds since the last reminder (or since joining). */
	private static final Map<UUID, Integer> sinceReminder = new HashMap<>();
	/** Players joining for the first time get "Welcome" instead of "Welcome back". */
	private static final Map<UUID, Boolean> firstJoin = new HashMap<>();

	public static void onJoin(ServerPlayer p, boolean first) {
		pendingWelcome.put(p.getUUID(), 2);
		sinceReminder.put(p.getUUID(), 0);
		firstJoin.put(p.getUUID(), first);
	}

	public static void onDisconnect(ServerPlayer p) {
		pendingWelcome.remove(p.getUUID());
		sinceReminder.remove(p.getUUID());
		firstJoin.remove(p.getUUID());
	}

	/** Called once a second. */
	public static void tick(MinecraftServer server) {
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			UUID id = p.getUUID();
			Integer wait = pendingWelcome.get(id);
			if (wait != null) {
				if (wait <= 1) {
					pendingWelcome.remove(id);
					welcome(p, Boolean.TRUE.equals(firstJoin.remove(id)));
				} else {
					pendingWelcome.put(id, wait - 1);
				}
			}

			Data.Prefs prefs = Basecamp.data().prefs(id.toString());
			if (prefs.reminderMinutes <= 0) {
				sinceReminder.put(id, 0);
				continue;
			}
			int t = sinceReminder.merge(id, 1, Integer::sum);
			if (t >= prefs.reminderMinutes * 60) {
				sinceReminder.put(id, 0);
				remind(p, prefs);
			}
		}
	}

	/** Restart the reminder countdown (after changing the frequency). */
	public static void resetReminder(ServerPlayer p) {
		sinceReminder.put(p.getUUID(), 0);
	}

	// ---- welcome box ----

	public static void welcome(ServerPlayer p, boolean first) {
		Data data = Basecamp.data();
		Data.Prefs prefs = data.prefs(p.getUUID().toString());
		List<Component> body = new ArrayList<>();
		String me = p.getPlainTextName();

		if (prefs.joinMail) {
			String uuid = p.getUUID().toString();
			long unread = data.mail.stream().filter(m -> m.to.equals(uuid) && !m.read).count();
			if (unread > 0) {
				body.add(Component.literal("✉ ").withStyle(ChatFormatting.AQUA)
					.append(Component.literal(unread + " unread mail" + (unread == 1 ? "" : "s")).withStyle(ChatFormatting.WHITE))
					.append(Component.literal("  [Read]").withStyle(s -> s.withColor(ChatFormatting.GREEN).withBold(true)
						.withClickEvent(new ClickEvent.RunCommand("/mail read")))));
			}
		}

		if (prefs.joinTodos) body.addAll(todoSection(me, 6, false));

		if (prefs.joinStats) body.add(statsLine(p));

		body.addAll(When.welcomeLines(p, prefs));

		if (body.isEmpty()) return;
		p.sendSystemMessage(Ui.header(Ui.Theme.WELCOME, "☀", (first ? "Welcome, " : "Welcome back, ") + me));
		for (Component c : body) p.sendSystemMessage(c);
		p.sendSystemMessage(Component.literal("Change what shows here: ").withStyle(ChatFormatting.DARK_GRAY)
			.append(Component.literal("/settings").withStyle(s -> s.withColor(ChatFormatting.GRAY).withUnderlined(true)
				.withClickEvent(new ClickEvent.RunCommand("/settings")))));
		p.sendSystemMessage(Ui.footer(Ui.Theme.WELCOME));
	}

	/** Open tasks, the player's own claimed ones first. */
	private static List<Component> todoSection(String me, int max, boolean reminder) {
		List<Component> out = new ArrayList<>();
		List<Data.Task> open = new ArrayList<>(Basecamp.data().tasks.stream().filter(t -> !t.done).toList());
		open.sort((a, b) -> {
			boolean am = me.equalsIgnoreCase(a.claimedBy), bm = me.equalsIgnoreCase(b.claimedBy);
			if (am != bm) return am ? -1 : 1;
			return Long.compare(a.id, b.id);
		});
		if (open.isEmpty()) {
			if (!reminder) {
				out.add(Component.literal("☑ ").withStyle(ChatFormatting.BLUE)
					.append(Component.literal("Nothing on the to-do list. ").withStyle(ChatFormatting.GRAY))
					.append(Component.literal("[Add a task]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
						.withClickEvent(new ClickEvent.SuggestCommand("/todo add general ")))));
			}
			return out;
		}
		if (!reminder) {
			out.add(Component.literal("☑ ").withStyle(ChatFormatting.BLUE)
				.append(Component.literal("To-Do").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
				.append(Component.literal("  " + open.size() + " open").withStyle(ChatFormatting.GRAY))
				.append(Component.literal("  [View all]").withStyle(s -> s.withColor(ChatFormatting.BLUE)
					.withClickEvent(new ClickEvent.RunCommand("/todo")))));
		}
		for (int i = 0; i < Math.min(max, open.size()); i++) {
			Data.Task t = open.get(i);
			out.add(Component.literal("").append(Component.literal("#" + t.tag + " ").withStyle(s -> s.withColor(TodoCommand.tagColor(t.tag))
					.withClickEvent(new ClickEvent.RunCommand("/todo list " + t.tag))))
				.append(TodoCommand.row(t, me)));
		}
		if (open.size() > max) {
			out.add(Component.literal("  …and " + (open.size() - max) + " more  ").withStyle(ChatFormatting.DARK_GRAY)
				.append(Component.literal("[View all]").withStyle(s -> s.withColor(ChatFormatting.BLUE)
					.withClickEvent(new ClickEvent.RunCommand("/todo")))));
		}
		return out;
	}

	/** "You lead 3 of 11 boards: Ore Score, Deaths, …" */
	private static Component statsLine(ServerPlayer p) {
		Data data = Basecamp.data();
		Data.PlayerInfo info = data.player(p.getUUID().toString());
		List<String> leading = new ArrayList<>();
		for (Boards.Board b : Boards.ALL.values()) {
			long mine = info.values.getOrDefault(b.id(), 0L);
			if (mine <= 0) continue;
			boolean top = true;
			for (Data.PlayerInfo other : data.players.values()) {
				if (other != info && other.values.getOrDefault(b.id(), 0L) > mine) {
					top = false;
					break;
				}
			}
			if (top) leading.add(b.title());
		}
		MutableComponent line = Component.literal("★ ").withStyle(ChatFormatting.LIGHT_PURPLE);
		if (leading.isEmpty()) {
			line.append(Component.literal("You're not #1 on any board yet").withStyle(ChatFormatting.GRAY));
		} else {
			line.append(Component.literal("You lead " + leading.size() + " of " + Boards.ALL.size() + " boards").withStyle(s -> s
				.withColor(ChatFormatting.WHITE)
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(String.join("\n", leading))))));
		}
		return line.append(Component.literal("  [My stats]").withStyle(s -> s.withColor(ChatFormatting.LIGHT_PURPLE)
			.withClickEvent(new ClickEvent.RunCommand("/stats"))));
	}

	// ---- reminders ----

	private static void remind(ServerPlayer p, Data.Prefs prefs) {
		String me = p.getPlainTextName();
		List<Component> rows = todoSection(me, 5, true);
		if (rows.isEmpty()) return;
		long open = Basecamp.data().tasks.stream().filter(t -> !t.done).count();
		p.sendSystemMessage(Ui.header(Ui.Theme.TODO, "☑", "Reminder: " + open + " open task" + (open == 1 ? "" : "s")));
		for (Component c : rows) p.sendSystemMessage(c);
		p.sendSystemMessage(Component.literal("Every " + prefs.reminderMinutes + " min. ").withStyle(ChatFormatting.DARK_GRAY)
			.append(Component.literal("[Change]").withStyle(s -> s.withColor(ChatFormatting.GRAY)
				.withClickEvent(new ClickEvent.RunCommand("/settings"))))
			.append(Component.literal(" [Turn off]").withStyle(s -> s.withColor(ChatFormatting.GRAY)
				.withClickEvent(new ClickEvent.RunCommand("/settings reminders off")))));
		p.sendSystemMessage(Ui.footer(Ui.Theme.TODO));
	}

	private Welcome() {
	}
}
